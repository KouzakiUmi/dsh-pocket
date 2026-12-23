import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/agents_state.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/models_state.dart';
import 'package:dsh_app/state/personal_model_window.dart';
import 'package:dsh_app/state/read_list_identity.dart';
import 'package:dsh_app/state/sessions_state.dart';
import 'package:dsh_app/ui/chat/model_sheet.dart';
import 'package:dsh_app/ui/chat/personal_model_footer.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/harness.dart';

const _choices = [
  {'id': 'standard', 'tokens': 272000},
  {'id': 'extended', 'tokens': 500000},
  {'id': 'default', 'tokens': 272000}, // May come AFTER its fixed tier on an older host.
  {'id': 'maximum', 'tokens': 872000},
];

class _Wire extends DshCarrier {
  late final client = DshClient.withCarrier(this);
  final writes = <Map<String, Object?>>[];
  bool enabled = false;
  bool supported = true;
  bool hasHistory = true;
  bool ignoreWrite = false;
  Completer<RpcResult>? block;
  bool showChoices = false, ignoreWindow = false, oneSize = false;
  int windowReads = 0, windowRevision = 1, modeReads = 0;
  String windowId = 'standard';
  final windowWrites = <Map<String, Object?>>[];
  Completer<void>? holdWrite, holdRead;
  Map<String, Object?> view(Map<String, Object?> args) => {
    'provider': args['provider'],
    'model': args['model'],
    'image': true,
    'tokens': switch (windowId) {
      'extended' => 500000,
      'maximum' => 872000,
      _ => 272000,
    },
    if (showChoices) ...{
      'choices': oneSize ? [_choices[0], _choices[2]] : _choices,
      'current': windowId,
      'revision': 'r$windowRevision',
      'scope': 'paired-routes',
    },
  };
  @override
  String get kind => 'memory';
  @override
  DshTracer? get tracer => null;
  @override
  bool allowsEndpoint(String ep) =>
      supported &&
      ['agentTeams/setEnabled', 'session/projections', 'appAuth/modelWindow', 'appAuth/selectModelWindow'].contains(ep);
  @override
  Future<RpcResult> call(String ep, Map<String, Object?> args, {Duration? timeout}) async {
    if (!allowsEndpoint(ep)) throw StateError('unexpected $ep');
    if (ep == 'appAuth/modelWindow') {
      windowReads++;
      await holdRead?.future;
      return RpcOk(view(args));
    }
    if (ep == 'appAuth/selectModelWindow') {
      windowWrites.add(Map.of(args));
      await holdWrite?.future;
      if (!ignoreWindow) {
        windowId = args['choice'] as String;
        windowRevision++;
      }
      return RpcOk(view(args));
    }
    if (ep == 'agentTeams/setEnabled') {
      writes.add(args);
      if (!ignoreWrite) enabled = args['enabled'] as bool;
      return const RpcOk(null);
    }
    modeReads++;
    if (block != null) return block!.future;
    return RpcOk({
      'kind': 'sequenced',
      'asOfSeq': 2,
      'values': {
        'agentTeam': {'enabled': enabled, 'tasks': []},
        'modelSelection': {
          'lastUsed': hasHistory ? {'provider': 'p', 'model': 'm'} : null,
        },
      },
    });
  }

  @override
  Future<DshMuxLink> openLink(MuxOptions options) => throw StateError('no subscriptions');
  @override
  Future<void> close() async {}
}

Future<ProviderContainer> _open(
  WidgetTester t,
  _Wire w, {
  bool child = false,
  bool hasSession = true,
  ValueNotifier<ModelInfo>? route,
  Object Function()? generation,
  DshClient Function()? host,
}) async {
  final h = ChatHarness(session: 's'), scope = generation?.call() ?? Object();
  Widget footer(ModelInfo model) => PersonalModelFooter(scope: scope, sessionId: hasSession ? 's' : null, model: model);
  await t.pumpWidget(
    testApp(
      Scaffold(
        body: route == null
            ? footer(const ModelInfo(provider: 'p', id: 'm', name: 'M'))
            : ValueListenableBuilder<ModelInfo>(valueListenable: route, builder: (_, model, _) => footer(model)),
      ),
      overrides: [
        ...h.overrides,
        modelSelectionScopeProvider.overrideWith((_) => generation?.call() ?? scope),
        readListLiveConnectionProvider.overrideWith(
          (_) => HostConnection(client: host?.call() ?? w.client, isLocal: true),
        ),
        hostSessionsProvider.overrideWithValue({
          's': SessionSummary.fromJson({
            'sessionId': 's',
            'origin': child ? 'subagent' : 'root',
            'updatedAt': 1,
            'running': false,
            'blank': false,
            'agentAvailable': true,
          }),
        }),
      ],
    ),
  );
  await pumpFrames(t, 4);
  return ProviderScope.containerOf(t.element(find.byType(MaterialApp)), listen: false);
}

ChoiceChip _chip(WidgetTester t, String size) => t.widget<ChoiceChip>(find.widgetWithText(ChoiceChip, size));

void main() {
  test('wrong route data and malformed option ids cannot make a selector', () {
    expect(PersonalWindow.parse({'provider': 'old', 'model': 'm', 'tokens': 500000}, 'p', 'm').tokens, isNull);
    expect(
      PersonalWindow.parse(
        {
          'provider': 'p',
          'model': 'm',
          'tokens': 500000,
          'choices': [
            {'id': 'x', 'tokens': 1},
            {'id': 'x', 'tokens': 2},
          ],
        },
        'p',
        'm',
      ).choices,
      isEmpty,
    );
  });
  testWidgets('delayed confirmed write keeps the same row through a live catalog refresh with no extra read', (
    t,
  ) async {
    final w = _Wire()..showChoices = true;
    const catalog = ModelCatalog(
      defaultSelection: ModelSelection(provider: 'p', model: 'm'),
      routableProviders: ['p'],
      groups: [
        ProviderGroup('p', 'P', [ModelInfo(provider: 'p', id: 'm', name: 'M')]),
      ],
      failures: [],
    );
    final h = ChatHarness(catalog: catalog);
    await t.pumpWidget(
      testApp(
        Builder(
          builder: (context) => Scaffold(
            body: TextButton(
              onPressed: () => showModelSheet(context, current: catalog.defaultSelection, onSelected: (_) {}),
              child: const Text('open'),
            ),
          ),
        ),
        overrides: [
          ...h.overrides,
          modelSelectionScopeProvider.overrideWithValue(Object()),
          readListLiveConnectionProvider.overrideWithValue(HostConnection(client: w.client, isLocal: true)),
        ],
      ),
    );
    await t.tap(find.text('open'));
    await pumpFrames(t, 6);
    final c = ProviderScope.containerOf(t.element(find.byType(MaterialApp)), listen: false);
    final footer = find.byType(PersonalModelFooter), oldFooter = t.element(footer);
    final row = find.descendant(of: footer, matching: find.byType(Wrap));
    final chips = find.descendant(of: footer, matching: find.byType(ChoiceChip));
    final box = t.getRect(row);
    void held() {
      expect(t.element(footer), same(oldFooter));
      expect(t.getRect(row), box);
      expect(chips, findsNWidgets(3));
      expect(_chip(t, '272K').selected, isTrue);
      expect(_chip(t, '500K').selected, isFalse);
      expect(_chip(t, '872K').selected, isFalse);
      expect(_chip(t, '500K').onSelected, isNull);
      expect(w.windowReads, 1);
      expect(w.windowWrites.length, 1);
    }

    expect(find.textContaining('272K'), findsOneWidget);
    expect(find.text(appL10n.pickerDefaultWindow('272K')), findsNothing);
    w.holdWrite = Completer<void>();
    final click = _chip(t, '500K').onSelected!;
    click(true);
    click(true); // Before even the first disabled frame is drawn.
    await t.pump();
    held();
    h.catalogHold = Completer<void>();
    c.invalidate(modelCatalogProvider);
    await pumpFrames(t, 2);
    expect(c.read(modelListViewProvider).readOnly, isTrue);
    held();
    w.holdWrite!.complete();
    await pumpFrames(t, 3);
    expect(_chip(t, '500K').selected, isTrue);
    expect(_chip(t, '500K').onSelected, isNull); // Catalog still refreshing, no new write.
    h.catalogHold!.complete();
    await pumpFrames(t, 3);
    expect(t.element(footer), same(oldFooter));
    expect(_chip(t, '500K').selected, isTrue);
    expect(_chip(t, '500K').onSelected, isNotNull);
    expect(w.windowReads, 1);
    expect(w.windowWrites.single, {'provider': 'p', 'model': 'm', 'choice': 'extended', 'revision': 'r1'});
  });
  testWidgets('tapping a checked equal-valued fixed tier restores inheritance exactly once', (t) async {
    final w = _Wire()..showChoices = true;
    await _open(t, w);
    expect(_chip(t, '272K').selected, isTrue);
    await t.tap(find.widgetWithText(ChoiceChip, '272K'));
    await pumpFrames(t, 3);
    await t.tap(find.widgetWithText(ChoiceChip, '272K'));
    await pumpFrames(t, 3);
    expect(w.windowWrites.single['choice'], 'default');
    expect(w.windowReads, 1);
    expect(w.modeReads, 1);
    expect(w.writes, isEmpty);
  });
  testWidgets('failed confirmation keeps the last state; only a manual read reconciles it', (t) async {
    final w = _Wire()
      ..showChoices = true
      ..ignoreWindow = true;
    await _open(t, w);
    await t.tap(find.text('500K'));
    await pumpFrames(t, 4);
    expect(find.text(appL10n.pickerVerifyAgain), findsOneWidget);
    expect(_chip(t, '272K').selected, isTrue);
    expect(_chip(t, '500K').selected, isFalse);
    expect(_chip(t, '500K').onSelected, isNull);
    expect(w.windowReads, 1);
    w.holdRead = Completer<void>();
    w.windowId = 'separate'; // Two routes disagree even if the effective size equals one chip.
    await t.tap(find.text(appL10n.pickerVerifyAgain));
    await pumpFrames(t, 2);
    expect(_chip(t, '272K').selected, isTrue);
    expect(w.windowReads, 2);
    w.holdRead!.complete();
    await pumpFrames(t, 3);
    expect(t.widgetList<ChoiceChip>(find.byType(ChoiceChip)).where((c) => c.selected), isEmpty);
    expect(find.textContaining('272K'), findsOneWidget);
    expect(find.text(appL10n.pickerVerifyAgain), findsNothing);
    expect(w.windowWrites.length, 1);
    expect(w.writes, isEmpty);
    expect(w.modeReads, 1);
  });
  testWidgets('one distinct size is information only, despite two wire commands', (t) async {
    final w = _Wire()
      ..showChoices = true
      ..oneSize = true;
    await _open(t, w, hasSession: false);
    expect(find.byType(ChoiceChip), findsNothing);
    expect(find.textContaining('272K'), findsOneWidget);
    expect(w.windowWrites, isEmpty);
  });
  testWidgets('a superseded model never keeps the old chips or adopts its delayed confirmation', (t) async {
    final a = _Wire()..showChoices = true;
    final route = ValueNotifier(const ModelInfo(provider: 'p', id: 'm', name: 'M'));
    addTearDown(route.dispose);
    await _open(t, a, hasSession: false, route: route);
    a.holdWrite = Completer<void>();
    await t.tap(find.text('500K'));
    await t.pump();
    final height = t.getSize(find.byType(PersonalModelFooter)).height;
    expect(height, greaterThan(0));
    a.holdRead = Completer<void>();
    route.value = const ModelInfo(provider: 'p', id: 'm2', name: 'M2');
    await pumpFrames(t, 2);
    expect(find.byType(ChoiceChip), findsNothing);
    expect(t.getSize(find.byType(PersonalModelFooter)).height, height);
    a.holdWrite!.complete();
    await pumpFrames(t, 2);
    expect(find.byType(ChoiceChip), findsNothing);
    a.windowId = 'maximum';
    a.holdRead!.complete();
    await pumpFrames(t, 3);
    expect(_chip(t, '872K').selected, isTrue);
    expect(_chip(t, '500K').selected, isFalse);
    expect(a.windowReads, 2);
    expect(a.windowWrites.single['model'], 'm');
  });
  for (final replaceHost in [false, true]) {
    testWidgets('retiring the ${replaceHost ? 'host' : 'generation'} fences even a successful old reply', (t) async {
      final a = _Wire()..showChoices = true;
      var generation = Object();
      var host = a.client;
      final c = await _open(t, a, hasSession: false, generation: () => generation, host: () => host);
      a.holdWrite = Completer<void>();
      await t.tap(find.text('500K'));
      await t.pump();
      final b = _Wire()
        ..showChoices = true
        ..windowId = 'maximum'
        ..holdRead = Completer<void>();
      if (replaceHost) {
        host = b.client;
        c.invalidate(readListLiveConnectionProvider);
      } else {
        generation = Object();
        c.invalidate(modelSelectionScopeProvider);
      }
      await pumpFrames(t, 2);
      expect(find.byType(ChoiceChip), findsNothing);
      a.holdWrite!.complete();
      await pumpFrames(t, 2);
      expect(find.byType(ChoiceChip), findsNothing);
      b.holdRead!.complete();
      await pumpFrames(t, 2);
      if (replaceHost) {
        expect(_chip(t, '872K').selected, isTrue);
      } else {
        expect(find.byType(ChoiceChip), findsNothing);
      }
      expect(a.windowWrites.length, 1);
      expect(b.windowWrites, isEmpty);
      expect(find.text(appL10n.pickerVerifyAgain), findsNothing);
    });
  }
  testWidgets('root toggle writes the exact endpoint once; disabling after use asks first', (t) async {
    final w = _Wire();
    await _open(t, w);
    expect(find.textContaining('272K'), findsOneWidget);
    expect(w.writes, isEmpty);
    await t.tap(find.byType(SwitchListTile));
    await pumpFrames(t, 5);
    expect(w.writes, [
      {'agentId': 's', 'enabled': true},
    ]);
    await t.tap(find.byType(SwitchListTile));
    await pumpFrames(t, 5);
    expect(find.byType(AlertDialog), findsOneWidget);
    await t.tap(find.text(appL10n.commonCancel));
    await pumpFrames(t, 5);
    expect(w.writes.length, 1);
    await t.tap(find.byType(SwitchListTile));
    await pumpFrames(t, 4);
    await t.tap(find.widgetWithText(TextButton, appL10n.pickerTeamDisable));
    await pumpFrames(t, 5);
    expect(w.writes.last, {'agentId': 's', 'enabled': false});
    expect(w.writes.length, 2);
  });
  testWidgets('non-authoritative ACK never becomes a checked switch', (t) async {
    final w = _Wire()..ignoreWrite = true;
    await _open(t, w);
    await t.tap(find.byType(SwitchListTile));
    await pumpFrames(t, 5);
    expect(t.widget<SwitchListTile>(find.byType(SwitchListTile)).value, isFalse);
    expect(find.text(appL10n.pickerVerifyAgain), findsOneWidget);
    expect(w.writes.length, 1);
  });
  for (final kind in ['child', 'no session', 'unsupported']) {
    testWidgets('$kind has no team write control', (t) async {
      final w = _Wire()..supported = kind != 'unsupported';
      await _open(t, w, child: kind == 'child', hasSession: kind != 'no session');
      expect(find.byType(SwitchListTile), findsNothing);
      expect(w.writes, isEmpty);
    });
  }
  testWidgets('leaving and returning to the same chat cannot authorize an earlier preflight', (t) async {
    final w = _Wire();
    final c = await _open(t, w);
    w.block = Completer<RpcResult>();
    await t.tap(find.byType(SwitchListTile));
    await t.pump();
    final current = c.read(currentSessionProvider.notifier);
    current.select('other');
    current.select('s');
    w.block!.complete(
      const RpcOk({
        'kind': 'sequenced',
        'asOfSeq': 2,
        'values': {
          'agentTeam': {'enabled': false},
          'modelSelection': {'lastUsed': null},
        },
      }),
    );
    await pumpFrames(t, 4);
    expect(w.writes, isEmpty);
  });
  testWidgets('switching conversations fences an in-flight preflight; no stale write', (t) async {
    final w = _Wire();
    final c = await _open(t, w);
    w.block = Completer<RpcResult>();
    await t.tap(find.byType(SwitchListTile));
    await t.pump();
    c.read(currentSessionProvider.notifier).select('other');
    await t.pump();
    w.block!.complete(
      const RpcOk({
        'kind': 'sequenced',
        'values': {
          'agentTeam': {'enabled': false},
          'modelSelection': {'lastUsed': null},
        },
      }),
    );
    await pumpFrames(t, 4);
    expect(w.writes, isEmpty);
  });
}
