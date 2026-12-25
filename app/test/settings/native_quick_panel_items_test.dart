import 'dart:async';

import 'package:dsh_app/feel/feel.dart';
import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/drawer_destination.dart';
import 'package:dsh_app/state/quick_panel_state.dart';
import 'package:dsh_app/ui/common/sheet_title_bar.dart';
import 'package:dsh_app/ui/settings/quick_panel_items_sheet.dart';
import 'package:dsh_app/ui/shell/quick_panel.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../support/haptics.dart';

const _viewType = 'dsh/native/quick_panel_items';
const _retryKey = ValueKey('native-quick-panel-items-retry');
const _openKey = ValueKey('open-quick-panel-items');

class _Home extends StatelessWidget {
  const _Home();

  @override
  Widget build(BuildContext context) => Scaffold(
    body: Center(
      child: FilledButton(
        key: _openKey,
        onPressed: () => unawaited(showQuickPanelItems(context)),
        child: const Text('open'),
      ),
    ),
  );
}

class _NativeItems {
  _NativeItems(this.messenger) {
    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final arguments = call.arguments as Map;
      expect(arguments['viewType'], _viewType);
      final channel = MethodChannel('$_viewType/${arguments['id']}');
      channels.add(channel);
      messenger.setMockMethodCallHandler(channel, (request) async {
        if (request.method == 'render') {
          renders.add((request.arguments as Map).cast<Object?, Object?>());
          if (renderGate case final gate?) await gate.future;
          if (failRender) throw PlatformException(code: 'render_failed');
        }
        return null;
      });
      return 710 + channels.length;
    });
  }

  final TestDefaultBinaryMessenger messenger;
  final channels = <MethodChannel>[];
  final renders = <Map<Object?, Object?>>[];
  bool failRender = false;
  Completer<void>? renderGate;

  Future<void> send(String method, Object? arguments, {MethodChannel? channel}) {
    final target = channel ?? channels.last;
    return messenger.handlePlatformMessage(
      target.name,
      target.codec.encodeMethodCall(MethodCall(method, arguments)),
      (_) {},
    );
  }

  Future<void> emit(WidgetTester tester, String method, Object? arguments, {MethodChannel? channel}) async {
    await send(method, arguments, channel: channel);
    await tester.pump();
  }

  void dispose() {
    for (final channel in [SystemChannels.platform_views, ...channels]) {
      messenger.setMockMethodCallHandler(channel, null);
    }
  }
}

Map<String, Object> _toggle(int epoch, int seq, String id, bool checked) => {
  'viewEpoch': epoch,
  'seq': seq,
  'id': id,
  'checked': checked,
};

Map<String, Object> _move(int epoch, int seq, String id, int to) => {
  'viewEpoch': epoch,
  'seq': seq,
  'id': id,
  'to': to,
};

Future<ProviderContainer> _pump(WidgetTester tester, {List<String>? stored}) async {
  SharedPreferences.setMockInitialValues({QuickPanelController.itemsKey: ?stored});
  await tester.pumpWidget(
    ProviderScope(
      overrides: [operatingSystemProvider.overrideWithValue('android')],
      child: MaterialApp(
        locale: AppLocale.zhCN,
        localizationsDelegates: L10n.localizationsDelegates,
        supportedLocales: AppLocale.supported,
        theme: buildLightTheme(),
        builder: (context, child) =>
            MediaQuery(data: MediaQuery.of(context).copyWith(disableAnimations: true), child: child!),
        home: const _Home(),
      ),
    ),
  );
  await tester.pumpAndSettle();
  final container = ProviderScope.containerOf(tester.element(find.byType(_Home)), listen: false);
  return container;
}

Future<void> _open(WidgetTester tester) async {
  await tester.tap(find.byKey(_openKey));
  await tester.pumpAndSettle();
}

List<Map<Object?, Object?>> _rows(Map<Object?, Object?> model) => (model['rows'] as List).cast<Map<Object?, Object?>>();

List<String> _ids(Map<Object?, Object?> model) => _rows(model).map((row) => row['id'] as String).toList();

Future<List<String>?> _stored() async =>
    (await SharedPreferences.getInstance()).getStringList(QuickPanelController.itemsKey);

void main() {
  setUp(Feel.debugReset);
  tearDown(Feel.debugReset);

  testWidgets('real entry sends all rows and rapidly applies checked order, including an empty selection', (
    tester,
  ) async {
    final native = _NativeItems(tester.binding.defaultBinaryMessenger);
    addTearDown(native.dispose);
    final felt = recordHaptics(tester);
    final container = await _pump(tester);
    await _open(tester);
    expect(find.byType(AndroidView), findsOneWidget);
    expect(find.byType(ReorderableListView), findsNothing);

    final context = tester.element(find.byType(_Home));
    final l10n = context.l10n;
    final colors = Theme.of(context).colorScheme;
    final model = native.renders.single;
    expect(model, {
      'viewEpoch': 1,
      'revision': 0,
      'rows': [
        for (final (index, id) in [
          'plugins',
          'engine',
          'settings',
          'web',
          'remote',
          'settingsSearch',
          'features',
        ].indexed)
          {'id': id, 'label': DrawerDestination.values.asNameMap()[id]!.label(l10n), 'checked': index < 3},
      ],
      'dragLabel': l10n.shellDragToReorder,
      'moveUp': isNotEmpty,
      'moveDown': isNotEmpty,
      'fg': colors.onSurface.toARGB32(),
      'muted': colors.onSurfaceVariant.toARGB32(),
      'card': colors.surfaceContainerLowest.toARGB32(),
      'accent': colors.primary.toARGB32(),
      'divider': colors.outlineVariant.toARGB32(),
    });
    expect(const StandardMessageCodec().decodeMessage(const StandardMessageCodec().encodeMessage(model)), model);

    await native.emit(tester, 'height', 377.0);
    final box = tester.widget<SizedBox>(
      find.ancestor(of: find.byType(AndroidView), matching: find.byType(SizedBox)).first,
    );
    expect(box.height, 377.0);

    // Drag feedback is not an edit and does not consume the first sequence number.
    await native.emit(tester, 'dragStart', {'viewEpoch': 1, 'id': 'web'});
    expect(felt, ['HapticFeedbackType.mediumImpact']);
    expect(native.renders.last['revision'], 0);
    expect(await _stored(), isNull);

    // Queued native actions are applied in sequence without waiting for a frame between them.
    final rapid = Future.wait([
      native.send('toggle', _toggle(1, 1, 'remote', true)),
      native.send('toggle', _toggle(1, 2, 'engine', false)),
      native.send('move', _move(1, 3, 'remote', 1)),
    ]);
    await tester.pump();
    await rapid;
    await tester.pumpAndSettle();
    expect(native.renders.last['revision'], 3);
    expect(_ids(native.renders.last), ['plugins', 'remote', 'engine', 'settings', 'web', 'settingsSearch', 'features']);
    expect(await _stored(), ['plugins', 'remote', 'settings']);

    // Moving an unselected row does not store it until it is checked at its new position.
    await native.emit(tester, 'move', _move(1, 4, 'web', 0));
    expect(await _stored(), ['plugins', 'remote', 'settings']);
    await native.emit(tester, 'toggle', _toggle(1, 5, 'web', true));
    expect(native.renders.last['revision'], 5);
    expect(await _stored(), ['web', 'plugins', 'remote', 'settings']);

    final clear = Future.wait([
      for (final (seq, id) in ['web', 'plugins', 'remote', 'settings'].indexed)
        native.send('toggle', _toggle(1, seq + 6, id, false)),
    ]);
    await tester.pump();
    await clear;
    await tester.pumpAndSettle();
    expect(native.renders.last['revision'], 9);
    expect(_rows(native.renders.last).every((row) => row['checked'] == false), isTrue);
    expect(container.read(quickPanelProvider).items, isEmpty);
    expect(container.read(quickPanelProvider).available, isFalse);
    expect(await _stored(), isEmpty);
  });

  testWidgets('a stalled render times out into retry and retry keeps the same edits usable', (tester) async {
    final native = _NativeItems(tester.binding.defaultBinaryMessenger);
    addTearDown(native.dispose);
    await _pump(tester);
    await _open(tester);

    final pending = Completer<void>();
    native.renderGate = pending;
    await native.emit(tester, 'toggle', _toggle(1, 1, 'remote', true));
    expect(native.renders.last['revision'], 1);

    await tester.pump(const Duration(seconds: 4));
    await tester.pumpAndSettle();
    expect(find.byKey(_retryKey), findsOneWidget);
    expect(find.byType(AndroidView), findsNothing);
    expect(native.channels, hasLength(1));
    pending.complete();
    await tester.pumpAndSettle();

    await tester.tap(find.byKey(_retryKey));
    await tester.pumpAndSettle();
    expect(native.channels, hasLength(2));
    expect(native.renders.last['viewEpoch'], 2);
    expect(native.renders.last['revision'], 0);
    expect(_rows(native.renders.last).singleWhere((row) => row['id'] == 'remote')['checked'], isTrue);
    await native.emit(tester, 'toggle', _toggle(2, 1, 'engine', false));
    expect(await _stored(), ['plugins', 'settings', 'remote']);
  });

  testWidgets('retry starts a new generation and rejects retired, duplicate, gapped and malformed actions', (
    tester,
  ) async {
    final native = _NativeItems(tester.binding.defaultBinaryMessenger)..failRender = true;
    addTearDown(native.dispose);
    await _pump(tester);
    await _open(tester);
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byType(ReorderableListView), findsNothing);
    expect(find.byKey(_retryKey), findsOneWidget);

    native.failRender = false;
    await tester.tap(find.byKey(_retryKey));
    await tester.pumpAndSettle();
    expect(native.channels, hasLength(2));
    expect(native.renders.last['viewEpoch'], 2);
    expect(native.renders.last['revision'], 0);

    // The retired channel is inert even if it claims the new epoch.
    await native.emit(tester, 'toggle', _toggle(2, 1, 'remote', true), channel: native.channels.first);
    expect(native.renders.last['revision'], 0);
    expect(await _stored(), isNull);

    // None of these may consume sequence 1 in the new generation.
    await native.emit(tester, 'toggle', _toggle(1, 1, 'remote', true));
    await native.emit(tester, 'toggle', _toggle(2, 1, 'missing', true));
    await native.emit(tester, 'toggle', {'viewEpoch': 2, 'seq': 1, 'id': 'remote', 'checked': 'yes'});
    await native.emit(tester, 'move', _move(2, 1, 'remote', 7));
    await native.emit(tester, 'move', _move(2, 1, 'remote', -1));
    expect(native.renders.last['revision'], 0);
    expect(await _stored(), isNull);

    await native.emit(tester, 'toggle', _toggle(2, 1, 'remote', true));
    expect(native.renders.last['revision'], 1);
    await native.emit(tester, 'toggle', _toggle(2, 1, 'engine', false));
    await native.emit(tester, 'move', _move(2, 3, 'remote', 0));
    expect(native.renders.last['revision'], 1);
    expect(await _stored(), ['plugins', 'engine', 'settings', 'remote']);

    await native.emit(tester, 'move', _move(2, 2, 'remote', 0));
    expect(native.renders.last['revision'], 2);
    expect(_ids(native.renders.last).first, 'remote');
    expect(await _stored(), ['remote', 'plugins', 'engine', 'settings']);
  });

  testWidgets('cold open and mid-edit retry preserve the stored order and unchecked row positions', (tester) async {
    final native = _NativeItems(tester.binding.defaultBinaryMessenger);
    addTearDown(native.dispose);
    await _pump(tester, stored: ['features', 'gone', 'web', 'features']);
    await _open(tester);
    expect(_ids(native.renders.single).take(2), ['features', 'web']);
    expect(await _stored(), ['features', 'gone', 'web', 'features']);

    await native.emit(tester, 'move', _move(1, 1, 'remote', 0));
    expect(await _stored(), ['features', 'web']);
    native.failRender = true;
    await native.emit(tester, 'toggle', _toggle(1, 2, 'features', false));
    await tester.pumpAndSettle();
    expect(find.byKey(_retryKey), findsOneWidget);
    expect(await _stored(), ['web']);

    native.failRender = false;
    await tester.tap(find.byKey(_retryKey));
    await tester.pumpAndSettle();
    final current = native.renders.last;
    expect(current['viewEpoch'], 2);
    expect(current['revision'], 0);
    expect(_ids(current).take(3), ['remote', 'features', 'web']);
    expect(_rows(current).take(3).map((row) => row['checked']), [false, false, true]);
    await native.emit(tester, 'toggle', _toggle(2, 1, 'remote', true));
    expect(await _stored(), ['remote', 'web']);
  });

  testWidgets('covered edits are dropped and route recovery re-arms sequence before gesture dismissal', (tester) async {
    final native = _NativeItems(tester.binding.defaultBinaryMessenger);
    addTearDown(native.dispose);
    await _pump(tester);
    await _open(tester);
    await native.emit(tester, 'toggle', _toggle(1, 1, 'remote', true));
    expect(await _stored(), ['plugins', 'engine', 'settings', 'remote']);
    final channelCount = native.channels.length;

    final navigator = Navigator.of(tester.element(find.byType(_Home)));
    unawaited(navigator.push(MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('覆盖页面')))));
    await tester.pumpAndSettle();
    await native.emit(tester, 'toggle', _toggle(1, 2, 'engine', false));
    await tester.pumpAndSettle();
    expect(find.text('覆盖页面'), findsOneWidget);
    expect(native.renders.last['revision'], 1);
    expect(await _stored(), ['plugins', 'engine', 'settings', 'remote']);

    navigator.pop();
    await tester.pumpAndSettle();
    expect(native.channels, hasLength(channelCount));
    expect(native.renders.last['viewEpoch'], 2);
    expect(native.renders.last['revision'], 0);
    await native.emit(tester, 'toggle', _toggle(1, 2, 'engine', false));
    expect(native.renders.last['revision'], 0);
    expect(await _stored(), ['plugins', 'engine', 'settings', 'remote']);

    await native.emit(tester, 'toggle', _toggle(2, 1, 'engine', false));
    expect(native.renders.last['revision'], 1);
    expect(await _stored(), ['plugins', 'settings', 'remote']);

    // The outer Flutter sheet still owns title, frame and drag-to-dismiss.
    await tester.fling(find.byType(SheetTitleBar), const Offset(0, 240), 1500);
    await tester.pumpAndSettle();
    expect(find.byType(AndroidView), findsNothing);
    expect(await _stored(), ['plugins', 'settings', 'remote']);
  });
}
