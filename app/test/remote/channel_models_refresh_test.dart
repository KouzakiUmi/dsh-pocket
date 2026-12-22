import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/model_channels_state.dart';
import 'package:dsh_app/ui/remote/channels/channel_bits.dart';
import 'package:dsh_app/ui/remote/channels/channel_draft.dart';
import 'package:dsh_app/ui/remote/channels/channel_form_models.dart';
import 'package:dsh_app/ui/providers/provider_form_page.dart' show ModelPickerSheet;
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import '../chat/support/harness.dart' show loadTestFonts, testApp, usePhoneView;

const _channel = ModelChannel(
  id: 'channel',
  name: 'Channel',
  endpoints: {'openai': 'https://old.example.com/v1'},
  models: ['manual-model'],
  headers: {'X-Source': 'old'},
  transport: 'gateway',
);

class _ListCall {
  _ListCall(this.endpoints, this.key, this.channelId, this.authHeader, this.headers);

  final Map<String, String> endpoints;
  final String? key;
  final String? channelId;
  final String? authHeader;
  final Map<String, String>? headers;
  final completer = Completer<List<String>>();
}

class _ProbeCall {
  _ProbeCall(this.protocol, this.baseUrl, this.key, this.headers);

  final String? protocol;
  final String? baseUrl;
  final String? key;
  final Map<String, String>? headers;
  final completer = Completer<ModelChannelTestResult>();
}

class _Actions extends ModelChannelActions {
  _Actions(super.ref);

  final lists = <_ListCall>[];
  final probes = <_ProbeCall>[];

  @override
  Future<List<String>> models(
    Map<String, String> endpoints, {
    String? key,
    String? channelId,
    String? authHeader,
    Map<String, String>? headers,
  }) {
    final call = _ListCall(Map.of(endpoints), key, channelId, authHeader, headers == null ? null : Map.of(headers));
    lists.add(call);
    return call.completer.future;
  }

  @override
  Future<ModelChannelTestResult> test({
    String? channelId,
    String? protocol,
    String? baseUrl,
    String? key,
    String? model,
    String? authHeader,
    Map<String, String>? headers,
  }) {
    final call = _ProbeCall(protocol, baseUrl, key, headers == null ? null : Map.of(headers));
    probes.add(call);
    return call.completer.future;
  }
}

Future<_Actions> _pump(WidgetTester tester, ChannelDraft draft) async {
  usePhoneView(tester);
  await tester.pumpWidget(
    testApp(
      Scaffold(
        body: SingleChildScrollView(
          child: ChannelModelsSection(draft: draft, enabled: true, onModelsEdited: () {}),
        ),
      ),
      overrides: [modelChannelActionsProvider.overrideWith((ref) => _Actions(ref))],
    ),
  );
  await _settle(tester);
  final actions = ProviderScope.containerOf(
    tester.element(find.byType(ChannelModelsSection)),
  ).read(modelChannelActionsProvider) as _Actions;
  addTearDown(draft.dispose);
  return actions;
}

Future<void> _settle(WidgetTester tester) async {
  await tester.pump();
  await tester.pump(const Duration(milliseconds: 400));
}

Future<void> _reveal(WidgetTester tester, Finder finder) async {
  await tester.ensureVisible(finder);
  await tester.pump();
}

Future<void> _closePicker(WidgetTester tester) async {
  Navigator.of(tester.element(find.byType(ModelPickerSheet))).pop();
  await _settle(tester);
}

void main() {
  final l10n = lookupL10n(AppLocale.zhCN);

  setUpAll(loadTestFonts);

  test('source revision is monotonic for source fields and quiet for manual model edits', () {
    final draft = ChannelDraft(_channel);
    addTearDown(draft.dispose);
    draft.key.text = 'sk-old';
    var revision = draft.modelSourceRevision;

    draft.name.text = 'Renamed';
    draft.edit(() => draft.models = ['manual-model', 'typed-model']);
    expect(draft.modelSourceRevision, revision);

    void expectChanged(String reason) {
      expect(draft.modelSourceRevision, greaterThan(revision), reason: reason);
      revision = draft.modelSourceRevision;
    }

    draft.edit(() => draft.endpoints.single.url.text = 'https://new.example.com/v1');
    expectChanged('address');
    draft.edit(() => draft.endpoints.single.protocol = 'anthropic');
    expectChanged('protocol');
    draft.edit(() => draft.key.text = 'sk-new');
    expectChanged('key');
    draft.edit(() => draft.headers.single.value.text = 'new');
    expectChanged('header');
    draft.edit(() => draft.authHeader = 'x-api-key');
    expectChanged('auth header');

    draft.edit(() => draft.endpoints.single.url.text = 'https://old.example.com/v1');
    expectChanged('returning to an old address is still a new source');
  });

  for (final entry in <String, void Function(ChannelDraft)>{
    'address': (draft) => draft.edit(() => draft.endpoints.single.url.text = 'https://new.example.com/v1'),
    'protocol': (draft) => draft.edit(() => draft.endpoints.single.protocol = 'anthropic'),
    'key': (draft) => draft.edit(() => draft.key.text = 'sk-new'),
    'header': (draft) => draft.edit(() => draft.headers.single.value.text = 'new'),
  }.entries) {
    testWidgets('${entry.key} edits retire old listings and probes without clearing manual input', (tester) async {
      final draft = ChannelDraft(_channel)..key.text = 'sk-old';
      final actions = await _pump(tester, draft);
      await tester.enterText(find.byKey(const ValueKey('channel-model-typed')), 'unsubmitted-model');

      await _reveal(tester, find.byKey(const ValueKey('channel-models-fetch')));
      await tester.tap(find.byKey(const ValueKey('channel-models-fetch')));
      await _settle(tester);
      actions.lists.single.completer.complete(['old-listed']);
      await _settle(tester);
      expect(find.byType(ModelPickerSheet), findsOneWidget);
      await _closePicker(tester);

      await _reveal(tester, find.byKey(const ValueKey('channel-probe')));
      await tester.tap(find.byKey(const ValueKey('channel-probe')));
      await _settle(tester);
      const oldResult = ModelChannelTestResult(ok: true, latencyMs: 111, method: 'models', modelCount: 1);
      actions.probes.single.completer.complete(oldResult);
      await _settle(tester);
      expect(find.text(channelProbeLine(l10n, oldResult)), findsOneWidget);

      entry.value(draft);
      await _settle(tester);
      expect(find.text(l10n.channelProbeIdle), findsOneWidget);
      expect(find.text(channelProbeLine(l10n, oldResult)), findsNothing);
      expect(find.byKey(const ValueKey('channel-model-manual-model')), findsOneWidget);
      expect(
        tester.widget<TextField>(find.byKey(const ValueKey('channel-model-typed'))).controller!.text,
        'unsubmitted-model',
      );

      await _reveal(tester, find.text(l10n.modelChannelModelsChoose));
      await tester.tap(find.text(l10n.modelChannelModelsChoose));
      await _settle(tester);
      expect(find.descendant(of: find.byType(ModelPickerSheet), matching: find.text('manual-model')), findsOneWidget);
      expect(find.text('old-listed'), findsNothing);
      await _closePicker(tester);
    });
  }

  testWidgets('a late model list from the previous key cannot open or replace the current list', (tester) async {
    final draft = ChannelDraft(_channel)..key.text = 'sk-old';
    final actions = await _pump(tester, draft);

    await _reveal(tester, find.byKey(const ValueKey('channel-models-fetch')));
    await tester.tap(find.byKey(const ValueKey('channel-models-fetch')));
    await _settle(tester);
    final oldCall = actions.lists.single;
    expect(oldCall.key, 'sk-old');

    draft.key.text = 'sk-new';
    await _settle(tester);
    oldCall.completer.complete(['old-listed']);
    await _settle(tester);
    expect(find.byType(ModelPickerSheet), findsNothing);
    expect(find.text('old-listed'), findsNothing);
    expect(find.text(l10n.engineProviderFetchingModels), findsNothing);

    await tester.tap(find.byKey(const ValueKey('channel-models-fetch')));
    await _settle(tester);
    final newCall = actions.lists.last;
    expect(newCall.key, 'sk-new');
    newCall.completer.complete(['new-listed']);
    await _settle(tester);
    expect(find.text('new-listed'), findsOneWidget);
    expect(find.text('old-listed'), findsNothing);
    await _closePicker(tester);
  });

  testWidgets('a late probe from the previous protocol cannot replace the current probe line', (tester) async {
    final draft = ChannelDraft(_channel)..key.text = 'sk-old';
    final actions = await _pump(tester, draft);

    await _reveal(tester, find.byKey(const ValueKey('channel-probe')));
    await tester.tap(find.byKey(const ValueKey('channel-probe')));
    await _settle(tester);
    final oldCall = actions.probes.single;
    expect(oldCall.protocol, 'openai');

    draft.edit(() => draft.endpoints.single.protocol = 'anthropic');
    await _settle(tester);
    const oldResult = ModelChannelTestResult(ok: true, latencyMs: 111, method: 'models', modelCount: 1);
    oldCall.completer.complete(oldResult);
    await _settle(tester);
    expect(find.text(l10n.channelProbeIdle), findsOneWidget);
    expect(find.text(channelProbeLine(l10n, oldResult)), findsNothing);

    await tester.tap(find.byKey(const ValueKey('channel-probe')));
    await _settle(tester);
    final newCall = actions.probes.last;
    expect(newCall.protocol, 'anthropic');
    const newResult = ModelChannelTestResult(ok: true, latencyMs: 222, method: 'models', modelCount: 2);
    newCall.completer.complete(newResult);
    await _settle(tester);
    expect(find.text(channelProbeLine(l10n, newResult)), findsOneWidget);
  });

  testWidgets('a selection returned after a header change cannot write the old source models', (tester) async {
    final draft = ChannelDraft(_channel)..key.text = 'sk-old';
    final actions = await _pump(tester, draft);

    await _reveal(tester, find.byKey(const ValueKey('channel-models-fetch')));
    await tester.tap(find.byKey(const ValueKey('channel-models-fetch')));
    await _settle(tester);
    actions.lists.single.completer.complete(['old-listed']);
    await _settle(tester);
    await tester.tap(find.text('old-listed'));

    draft.edit(() => draft.headers.single.value.text = 'new');
    await _settle(tester);
    await tester.tap(find.descendant(of: find.byType(ModelPickerSheet), matching: find.byType(FilledButton)));
    await _settle(tester);

    expect(draft.models, ['manual-model']);
    expect(find.byKey(const ValueKey('channel-model-old-listed')), findsNothing);
  });

  testWidgets('a picker result cannot overwrite models edited by hand while it was open', (tester) async {
    final draft = ChannelDraft(_channel)..key.text = 'sk-old';
    final actions = await _pump(tester, draft);

    await _reveal(tester, find.byKey(const ValueKey('channel-models-fetch')));
    await tester.tap(find.byKey(const ValueKey('channel-models-fetch')));
    await _settle(tester);
    actions.lists.single.completer.complete(['old-listed']);
    await _settle(tester);
    await tester.tap(find.text('old-listed'));

    draft.edit(() => draft.models = [...draft.models, 'late-manual']);
    await _settle(tester);
    await tester.tap(find.descendant(of: find.byType(ModelPickerSheet), matching: find.byType(FilledButton)));
    await _settle(tester);

    expect(draft.models, ['manual-model', 'late-manual']);
    expect(find.byKey(const ValueKey('channel-model-old-listed')), findsNothing);
  });
}
