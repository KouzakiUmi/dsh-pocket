// Android global regex library uses the shared native settings page and action
// panel. Dart retains imports, notices, display-rule invalidation, child routes,
// export/delete/toggle writes and every stale callback fence. Non-Android keeps
// the complete original Flutter list.
import 'dart:async';
import 'dart:convert';
import 'dart:typed_data';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/read_list_identity.dart';
import 'package:dsh_app/tavern/tavern_preview.dart';
import 'package:dsh_app/tavern/tavern_provider.dart';
import 'package:dsh_app/ui/common/native_action_panel.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_app/ui/tavern/native_tavern_regex_page.dart';
import 'package:dsh_app/ui/tavern/tavern_chat_files.dart';
import 'package:dsh_app/ui/tavern/tavern_regex_edit_page.dart';
import 'package:dsh_app/ui/tavern/tavern_regex_page.dart';
import 'package:dsh_app/ui/tavern/tavern_regex_test_page.dart';
import 'package:dsh_app/ui/tavern/tavern_report_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:dsh_tavern/dsh_tavern.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/legacy.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../engine_settings/support.dart' as engine;
import '../shell/golden_harness.dart' show goldenApp;
import '../support/native_page_views.dart';

const _source = '''[
  {"scriptName":"去掉思考","findRegex":"/<think>[\\\\s\\\\S]*?<\\\\/think>/g","replaceString":"","disabled":false},
  {"scriptName":"状态栏","findRegex":"/<status>(.*?)<\\\\/status>/s","replaceString":"","disabled":false}
]''';

TavernChatFile _file(String name, String text) =>
    TavernChatFile(fileName: name, bytes: Uint8List.fromList(utf8.encode(text)));

class _Host extends ActiveHostController {
  _Host(this.host);

  HostRef host;

  @override
  HostRef build() => host;

  void switchTo(HostRef next) => state = next;
}

final _connectionStateProvider = StateProvider<AsyncValue<HostConnection?>>((ref) => const AsyncData(null));
final _liveConnectionProvider = StateProvider<HostConnection?>((ref) => null);

class _Opener extends StatefulWidget {
  const _Opener({required this.page});

  final Widget page;

  @override
  State<_Opener> createState() => _OpenerState();
}

class _OpenerState extends State<_Opener> {
  bool returned = false;

  @override
  Widget build(BuildContext context) => Scaffold(
    body: Center(
      child: TextButton(
        onPressed: () async {
          returned = false;
          await Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => widget.page));
          if (mounted) setState(() => returned = true);
        },
        child: const Text('open-page'),
      ),
    ),
  );
}

class _ReadFailing extends PreviewTavern {
  _ReadFailing() : super(tick: Duration.zero);

  bool fail = true;

  @override
  Future<List<TavernRegexScript>> listRegexScripts() =>
      fail ? Future.error(StateError('regex list failed')) : super.listRegexScripts();
}

class _WriteFailing extends PreviewTavern {
  _WriteFailing() : super(tick: Duration.zero);

  bool failToggle = false;
  bool failDelete = false;
  bool failExport = false;

  @override
  Future<TavernRegexScript> setRegexEnabled(String id, bool enabled) {
    if (failToggle) return Future.error(StateError('toggle refused'));
    return super.setRegexEnabled(id, enabled);
  }

  @override
  Future<void> deleteRegex(String id) {
    if (failDelete) return Future.error(StateError('delete refused'));
    return super.deleteRegex(id);
  }

  @override
  Future<String> exportRegex({String? regexId}) {
    if (failExport) return Future.error(StateError('export refused'));
    return super.exportRegex(regexId: regexId);
  }
}

class _Incompatible extends PreviewTavern {
  _Incompatible() : super(tick: Duration.zero);

  @override
  Future<List<TavernRegexScript>> listRegexScripts() async => [
    for (final script in await super.listRegexScripts())
      TavernRegexScript(
        id: script.id,
        sourceText: script.sourceText,
        raw: {...script.raw, 'disabled': true},
        importedAt: script.importedAt,
        diagnostics: const [
          TavernRegexDiagnostic(
            path: r'$.findRegex',
            status: TavernRegexCompatibility.incompatible,
            code: 'invalid-script',
            message: 'bad',
          ),
        ],
        importReport: script.importReport,
      ),
  ];
}

class _Asked extends PreviewTavern {
  _Asked() : super(tick: Duration.zero);

  final asked = <(TavernImportKind, String)>[];

  @override
  Future<TavernImportReport?> readImportReport(TavernImportKind kind, String assetId) async {
    asked.add((kind, assetId));
    return null;
  }
}

class _GatedToggle extends PreviewTavern {
  _GatedToggle() : super(tick: Duration.zero);

  final gate = Completer<void>();
  var calls = 0;

  @override
  Future<TavernRegexScript> setRegexEnabled(String id, bool enabled) async {
    calls++;
    await gate.future;
    return super.setRegexEnabled(id, enabled);
  }
}

class _GatedExport extends PreviewTavern {
  _GatedExport() : super(tick: Duration.zero);

  final gate = Completer<void>();
  var calls = 0;

  @override
  Future<String> exportRegex({String? regexId}) async {
    calls++;
    await gate.future;
    return super.exportRegex(regexId: regexId);
  }
}

typedef _Pumped = ({NativePageViews views, _Host host, List<List<TavernChatFile>> shared});

Future<void> _settle(WidgetTester tester, [int frames = 8]) async {
  for (var i = 0; i < frames; i++) {
    await tester.pump(const Duration(milliseconds: 100));
  }
}

Future<_Pumped> _pump(
  WidgetTester tester, {
  required PreviewTavern tavern,
  List<TavernChatFile> picked = const [],
  Future<List<TavernChatFile>> Function()? picker,
  String os = 'android',
  bool pushRoute = false,
  bool failNative = false,
  List<Override> extra = const [],
}) async {
  SharedPreferences.setMockInitialValues({});
  await tester.pumpWidget(const SizedBox.shrink());
  final views = NativePageViews(tester)..failSettings = failNative;
  tester.view.devicePixelRatio = 2;
  tester.view.physicalSize = const Size(780, 2400);
  tester.view.padding = const FakeViewPadding(top: 48, bottom: 32);
  addTearDown(tester.view.reset);
  final host = _Host(HostRef.local);
  final shared = <List<TavernChatFile>>[];
  final home = pushRoute ? _Opener(page: const TavernRegexPage()) : const TavernRegexPage();
  await tester.pumpWidget(
    goldenApp(
      home: home,
      brightness: Brightness.light,
      overrides: [
        operatingSystemProvider.overrideWithValue(os),
        activeHostProvider.overrideWith(() => host),
        activeConnectionProvider.overrideWith((ref) => ref.watch(_connectionStateProvider)),
        _connectionStateProvider.overrideWith((ref) => const AsyncData(null)),
        readListLiveConnectionProvider.overrideWith((ref) => ref.watch(_liveConnectionProvider)),
        _liveConnectionProvider.overrideWith((ref) => null),
        tavernProvider.overrideWith((ref) => tavern),
        tavernChatPickerProvider.overrideWithValue(picker ?? () async => picked),
        tavernChatSinkProvider.overrideWithValue((files) async => shared.add(files)),
        ...extra,
      ],
    ),
  );
  await _settle(tester);
  return (views: views, host: host, shared: shared);
}

Future<_Pumped> _open(
  WidgetTester tester, {
  PreviewTavern? using,
  bool imported = false,
  List<TavernChatFile> picked = const [],
  Future<List<TavernChatFile>> Function()? picker,
  String os = 'android',
  bool pushRoute = false,
  bool failNative = false,
}) async {
  final tavern = using ?? PreviewTavern(tick: Duration.zero);
  if (imported) await tester.runAsync(() => tavern.importRegexScripts(_source));
  return _pump(
    tester,
    tavern: tavern,
    picked: picked,
    picker: picker,
    os: os,
    pushRoute: pushRoute,
    failNative: failNative,
  );
}

ProviderContainer _container(WidgetTester tester) =>
    ProviderScope.containerOf(tester.element(find.byType(MaterialApp)), listen: false);

Map<String, FutureOr<void> Function(Object?)> _actions(WidgetTester tester) =>
    Map<String, FutureOr<void> Function(Object?)>.of(
      tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage, skipOffstage: false)).data.actions,
    );

Future<void> _tap(WidgetTester tester, NativePageViews views, String id, [Object? value = true]) async {
  await views.settingsTap(id, value: value);
  await _settle(tester);
}

Future<void> _settleBrief(WidgetTester tester) async {
  for (var i = 0; i < 8; i++) {
    await tester.pump(const Duration(milliseconds: 50));
  }
}

/// NativePageViews.flush advances longer than a brief notice; emit the same row
/// call directly when the test must still see that notice.
Future<void> _tapBrief(WidgetTester tester, NativePageViews views, String id) async {
  final channel = views.settingsChannel!;
  final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  await messenger.handlePlatformMessage(
    channel.name,
    channel.codec.encodeMethodCall(
      MethodCall('row', {'viewEpoch': views.settings!['viewEpoch'], 'id': id, 'value': true}),
    ),
    (_) {},
  );
  await _settleBrief(tester);
}

Future<void> _invoke(Map<String, FutureOr<void> Function(Object?)> actions, String id, [Object? value = true]) async {
  await Future<void>.sync(() => actions[id]!(value));
}

Future<void> _pickAction(WidgetTester tester, NativePageViews views, String action) async {
  await _tap(tester, views, 'tavern-regex-script-0');
  expect(find.byType(NativeActionPanel), findsOneWidget);
  await views.actionPick(action);
  await _settle(tester);
}

Future<void> _openPushed(WidgetTester tester) async {
  await tester.tap(find.text('open-page'));
  await _settle(tester);
}

Future<List<TavernRegexScript>> _scripts(WidgetTester tester, PreviewTavern tavern) async =>
    (await tester.runAsync(() => tavern.listRegexScripts()))!;

void main() {
  final zh = lookupL10n(AppLocale.zhCN);

  group('native rendering and imports', () {
    testWidgets('Android renders the title, import action and empty state', (tester) async {
      final result = await _open(tester);
      expect(find.byType(NativeTavernRegexPage), findsOneWidget);
      expect(find.byType(NativeSettingsPage), findsOneWidget);
      expect(result.views.settings!['title'], zh.tavernRegex);
      expect(result.views.settingsRow('tavern-regex-import')['title'], zh.tavernRegexImport);
      expect(result.views.settingsRow('tavern-regex-empty')['title'], zh.tavernRegexEmpty);
      expect(result.views.settingsRow('tavern-regex-empty')['detail'], zh.tavernRegexEmptyMessage);
      expect(result.views.settingsRows.map((row) => row['id']), isNot(contains('tavern-regex-script-0')));
    });

    testWidgets('import announces each result, refreshes the list and invalidates display rules', (tester) async {
      final tavern = PreviewTavern(tick: Duration.zero);
      final result = await _open(tester, using: tavern, picked: [_file('regex.json', _source)]);
      final invalidations = <Object>[];
      final sub = _container(tester).listen(tavernDisplayRulesProvider, (_, next) => invalidations.add(next));
      addTearDown(sub.close);
      await _tapBrief(tester, result.views, 'tavern-regex-import');
      final scripts = await _scripts(tester, tavern);
      expect(scripts.map((script) => script.name), ['去掉思考', '状态栏']);
      expect(invalidations, isNotEmpty);
      expect(find.text('导入了 2 条正则'), findsOneWidget);
      expect(result.views.settingsRow('tavern-regex-script-0')['title'], '去掉思考');
      expect(result.views.settingsRow('tavern-regex-script-0')['detail'], contains('<think>'));
      expect(result.views.settingsRow('tavern-regex-script-0')['detail'], contains(zh.tavernRegexOn));
      expect(() => result.views.settingsRow('tavern-regex-empty'), throwsA(isA<StateError>()));
    });

    testWidgets('an incompatible disabled script says so instead of showing its pattern', (tester) async {
      final result = await _open(tester, using: _Incompatible(), imported: true);
      final detail = result.views.settingsRow('tavern-regex-script-0')['detail'] as String;
      expect(detail, contains(zh.tavernRegexIncompatible));
      expect(detail, contains(zh.tavernRegexOff));
      expect(detail, isNot(contains('<think>')));
    });

    testWidgets('a non-regex file keeps the original failure notice', (tester) async {
      final tavern = PreviewTavern(tick: Duration.zero);
      final result = await _open(tester, using: tavern, picked: [_file('note.txt', '不是 JSON')]);
      await _tapBrief(tester, result.views, 'tavern-regex-import');
      expect(await _scripts(tester, tavern), isEmpty);
      expect(find.textContaining('没能导入'), findsOneWidget);
    });

    testWidgets('a list error retries in place and then renders the scripts', (tester) async {
      final tavern = _ReadFailing();
      final result = await _open(tester, using: tavern);
      expect(result.views.settingsRow('tavern-regex-loading')['detail'], contains('regex list failed'));
      tavern.fail = false;
      await _tap(tester, result.views, 'tavern-regex-refresh');
      expect(result.views.settingsRow('tavern-regex-empty')['detail'], zh.tavernRegexEmptyMessage);
    });
  });

  group('script actions', () {
    testWidgets('actions keep their original order and open edit, test and report helpers', (tester) async {
      final tavern = _Asked();
      final result = await _open(tester, using: tavern, imported: true);
      final id = (await _scripts(tester, tavern)).first.id;
      await _tap(tester, result.views, 'tavern-regex-script-0');
      expect(result.views.actionRows().map((row) => row['label']), [
        zh.tavernRegexDisable,
        zh.tavernRegexEdit,
        zh.tavernRegexTest,
        zh.tavernReport,
        zh.tavernRegexExport,
        zh.tavernRegexDelete,
      ]);
      await result.views.actionPick(zh.tavernRegexEdit);
      await _settle(tester);
      expect(find.byType(TavernRegexEditPage), findsOneWidget);
      Navigator.of(tester.element(find.byType(TavernRegexEditPage))).pop();
      await _settle(tester);

      await _pickAction(tester, result.views, zh.tavernRegexTest);
      expect(find.byType(TavernRegexTestPage), findsOneWidget);
      Navigator.of(tester.element(find.byType(TavernRegexTestPage))).pop();
      await _settle(tester);

      await _pickAction(tester, result.views, zh.tavernReport);
      expect(find.byType(TavernImportReportPage), findsOneWidget);
      expect(tavern.asked, contains((TavernImportKind.regex, id)));
    });

    testWidgets('toggle changes the script and invalidates display rules', (tester) async {
      final tavern = PreviewTavern(tick: Duration.zero);
      final result = await _open(tester, using: tavern, imported: true);
      final invalidations = <Object>[];
      final sub = _container(tester).listen(tavernDisplayRulesProvider, (_, next) => invalidations.add(next));
      addTearDown(sub.close);
      await _pickAction(tester, result.views, zh.tavernRegexDisable);
      expect((await _scripts(tester, tavern)).first.enabled, isFalse);
      expect(invalidations, isNotEmpty);
      expect(result.views.settingsRow('tavern-regex-script-0')['detail'], contains(zh.tavernRegexOff));
    });

    testWidgets('export hands over the exact source under the script file name', (tester) async {
      final tavern = PreviewTavern(tick: Duration.zero);
      final result = await _open(tester, using: tavern, imported: true);
      await _pickAction(tester, result.views, zh.tavernRegexExport);
      expect(result.shared.single.single.fileName, '去掉思考.json');
      expect(utf8.decode(result.shared.single.single.bytes), contains('<think>'));
    });

    testWidgets('delete cancellation keeps the script; confirmation removes it', (tester) async {
      final tavern = PreviewTavern(tick: Duration.zero);
      final result = await _open(tester, using: tavern, imported: true);
      final id = (await _scripts(tester, tavern)).first.id;
      final old = _actions(tester);
      await _pickAction(tester, result.views, zh.tavernRegexDelete);
      expect(find.text('删除正则「去掉思考」？'), findsOneWidget);
      expect(result.views.settingsRow('tavern-regex-script-0')['enabled'], isFalse);
      await _invoke(old, 'tavern-regex-script-0');
      await _settle(tester);
      expect(find.byType(AlertDialog), findsOneWidget);
      await tester.tap(find.widgetWithText(TextButton, zh.commonCancel));
      await _settle(tester);
      expect((await _scripts(tester, tavern)).first.id, id);
      expect(result.views.settingsRow('tavern-regex-script-0')['enabled'], isTrue);

      await _pickAction(tester, result.views, zh.tavernRegexDelete);
      await tester.tap(find.widgetWithText(TextButton, zh.commonDelete));
      await _settle(tester);
      expect((await _scripts(tester, tavern)).map((script) => script.name), ['状态栏']);
    });

    testWidgets('toggle, export and delete failures stay on the native page with the original failure text', (
      tester,
    ) async {
      final tavern = _WriteFailing()..failToggle = true;
      var result = await _open(tester, using: tavern, imported: true);
      await _pickAction(tester, result.views, zh.tavernRegexDisable);
      expect(result.views.settingsRow('tavern-regex-error-row')['title'], zh.commonSaveFailed);
      expect(result.views.settingsRow('tavern-regex-error-row')['detail'], 'toggle refused');
      expect(result.views.settingsRow('tavern-regex-script-0')['enabled'], isTrue);

      tavern.failToggle = false;
      tavern.failExport = true;
      result = await _open(tester, using: tavern);
      await _pickAction(tester, result.views, zh.tavernRegexExport);
      expect(result.views.settingsRow('tavern-regex-error-row')['detail'], 'export refused');
      expect(result.shared, isEmpty);

      tavern.failExport = false;
      tavern.failDelete = true;
      result = await _open(tester, using: tavern);
      await _pickAction(tester, result.views, zh.tavernRegexDelete);
      await tester.tap(find.widgetWithText(TextButton, zh.commonDelete));
      await _settle(tester);
      expect(result.views.settingsRow('tavern-regex-error-row')['detail'], 'delete refused');
      expect(await _scripts(tester, tavern), hasLength(2));
    });
  });

  group('stale ownership and busy operations', () {
    testWidgets('host A-B-A retires old import and script closures', (tester) async {
      var picks = 0;
      final result = await _open(
        tester,
        imported: true,
        picker: () async {
          picks++;
          return [];
        },
      );
      final old = _actions(tester);
      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      result.host.switchTo(HostRef.local);
      await _settle(tester);
      await _invoke(old, 'tavern-regex-import');
      await _invoke(old, 'tavern-regex-script-0');
      await _settle(tester);
      expect(picks, 0);
      expect(find.byType(NativeActionPanel), findsNothing);
    });

    testWidgets('connection A-B-A retires callbacks even when no client remains', (tester) async {
      final result = await _open(tester, imported: true);
      final old = _actions(tester);
      final carrier = engine.FakeSettingsHost();
      final client = DshClient.withCarrier(carrier);
      addTearDown(client.close);
      await tester.runAsync(() => client.mux.ready());
      _container(tester).read(_connectionStateProvider.notifier).state = AsyncData(
        HostConnection(client: client, isLocal: true),
      );
      await _settle(tester);
      _container(tester).read(_connectionStateProvider.notifier).state = const AsyncData(null);
      await _settle(tester);
      await _invoke(old, 'tavern-regex-script-0');
      await _settle(tester);
      expect(find.byType(NativeActionPanel), findsNothing);
    });

    testWidgets('a changed script retires old rows and closes an old action sheet', (tester) async {
      final tavern = PreviewTavern(tick: Duration.zero);
      final result = await _open(tester, using: tavern, imported: true);
      final script = (await _scripts(tester, tavern)).first;
      final old = _actions(tester);
      await _tap(tester, result.views, 'tavern-regex-script-0');
      final channel = result.views.actionChannel;
      final revision = result.views.action!['revision'] as int;
      await tester.runAsync(() => tavern.updateRegexScript(script.id, {'scriptName': '新名字'}));
      _container(tester).invalidate(tavernRegexProvider);
      await _settle(tester);
      expect(find.byType(NativeActionPanel), findsNothing);
      await result.views.actionPick(zh.tavernRegexEdit, channel: channel, revision: revision);
      await _settle(tester);
      expect(find.byType(TavernRegexEditPage), findsNothing);
      await _invoke(old, 'tavern-regex-script-0');
      await _settle(tester);
      expect(find.byType(NativeActionPanel), findsNothing);
    });

    testWidgets('returning from an unrelated route retires closures captured after a child page', (tester) async {
      final result = await _open(tester, imported: true);
      await _pickAction(tester, result.views, zh.tavernRegexTest);
      Navigator.of(tester.element(find.byType(TavernRegexTestPage))).pop();
      await _settle(tester);
      final old = _actions(tester);
      final navigator = Navigator.of(tester.element(find.byType(NativeTavernRegexPage)));
      final covered = navigator.push<void>(
        MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('cover'))),
      );
      await _settle(tester);
      navigator.pop();
      await covered;
      await _settle(tester);
      await _invoke(old, 'tavern-regex-script-0');
      await _settle(tester);
      expect(find.byType(NativeActionPanel), findsNothing);
    });

    testWidgets('busy rejects a second import and disables mutations', (tester) async {
      final picked = Completer<List<TavernChatFile>>();
      var calls = 0;
      final result = await _open(
        tester,
        picker: () {
          calls++;
          return picked.future;
        },
      );
      final old = _actions(tester);
      await _tap(tester, result.views, 'tavern-regex-import');
      expect(calls, 1);
      expect(result.views.settingsRow('tavern-regex-import')['enabled'], isFalse);
      expect(result.views.settingsRow('tavern-regex-busy')['title'], zh.commonInProgress);
      await _invoke(old, 'tavern-regex-import');
      expect(calls, 1);
      picked.complete([]);
      await _settle(tester);
      expect(result.views.settingsRow('tavern-regex-import')['enabled'], isTrue);
    });

    testWidgets('busy rejects a duplicate toggle', (tester) async {
      final tavern = _GatedToggle();
      final result = await _open(tester, using: tavern, imported: true);
      final old = _actions(tester);
      await _pickAction(tester, result.views, zh.tavernRegexDisable);
      expect(tavern.calls, 1);
      expect(result.views.settingsRow('tavern-regex-script-0')['enabled'], isFalse);
      await _invoke(old, 'tavern-regex-script-0');
      await _settle(tester);
      expect(find.byType(NativeActionPanel), findsNothing);
      expect(tavern.calls, 1);
      tavern.gate.complete();
      await _settle(tester);
      expect(result.views.settingsRow('tavern-regex-script-0')['enabled'], isTrue);
    });

    testWidgets('busy rejects a duplicate export', (tester) async {
      final tavern = _GatedExport();
      final result = await _open(tester, using: tavern, imported: true);
      final old = _actions(tester);
      await _pickAction(tester, result.views, zh.tavernRegexExport);
      expect(tavern.calls, 1);
      expect(result.views.settingsRow('tavern-regex-script-0')['enabled'], isFalse);
      await _invoke(old, 'tavern-regex-script-0');
      await _settle(tester);
      expect(find.byType(NativeActionPanel), findsNothing);
      expect(tavern.calls, 1);
      tavern.gate.complete();
      await _settle(tester);
      expect(result.shared, hasLength(1));
    });

    testWidgets('busy rejects a duplicate delete confirmation', (tester) async {
      final result = await _open(tester, imported: true);
      final old = _actions(tester);
      await _pickAction(tester, result.views, zh.tavernRegexDelete);
      expect(find.byType(AlertDialog), findsOneWidget);
      expect(result.views.settingsRow('tavern-regex-script-0')['enabled'], isFalse);
      await _invoke(old, 'tavern-regex-script-0');
      await _settle(tester);
      expect(find.byType(AlertDialog), findsOneWidget);
      await tester.tap(find.widgetWithText(TextButton, zh.commonCancel));
      await _settle(tester);
      expect(result.views.settingsRow('tavern-regex-script-0')['enabled'], isTrue);
    });

    testWidgets('a late export receipt after a host round trip neither shares nor reports an old error', (
      tester,
    ) async {
      final tavern = _GatedExport();
      final result = await _open(tester, using: tavern, imported: true);
      await _pickAction(tester, result.views, zh.tavernRegexExport);
      expect(tavern.calls, 1);
      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      result.host.switchTo(HostRef.local);
      await _settle(tester);
      tavern.gate.complete();
      await _settle(tester);
      expect(result.shared, isEmpty);
      expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-regex-error-row'), isFalse);
    });

    testWidgets('a host change closes an old delete confirmation without deleting the script', (tester) async {
      final tavern = PreviewTavern(tick: Duration.zero);
      final result = await _open(tester, using: tavern, imported: true);
      await _pickAction(tester, result.views, zh.tavernRegexDelete);
      expect(find.byType(AlertDialog), findsOneWidget);
      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      expect(find.byType(AlertDialog), findsNothing);
      expect(await _scripts(tester, tavern), hasLength(2));
      expect(result.views.settingsRow('tavern-regex-script-0')['enabled'], isTrue);
    });

    testWidgets('unmount ignores a late picker result and cannot import into a replacement page', (tester) async {
      final picked = Completer<List<TavernChatFile>>();
      final tavern = PreviewTavern(tick: Duration.zero);
      final result = await _open(tester, using: tavern, picker: () => picked.future, pushRoute: true);
      await _openPushed(tester);
      await _tap(tester, result.views, 'tavern-regex-import');
      await result.views.settingsBack();
      await _settle(tester);
      expect(find.byType(NativeTavernRegexPage), findsNothing);
      picked.complete([_file('迟到.json', _source)]);
      await _settle(tester);
      expect(await _scripts(tester, tavern), isEmpty);
      expect(find.byType(SnackBar), findsNothing);
    });
  });

  group('native failure and other platforms', () {
    testWidgets('native render failure retries in place or cancels back to the opener', (tester) async {
      final retry = await _open(tester, pushRoute: true, failNative: true);
      await _openPushed(tester);
      expect(retry.views.settings, isNull);
      expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
      retry.views.failSettings = false;
      await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
      await _settle(tester);
      expect(retry.views.settings!['title'], zh.tavernRegex);

      final cancel = await _open(tester, pushRoute: true, failNative: true);
      await _openPushed(tester);
      await tester.tap(find.text(zh.commonCancel));
      await _settle(tester);
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
      expect(cancel.views.settings, isNull);
    });

    testWidgets('non-Android keeps the complete Flutter page and no native viewport', (tester) async {
      final tavern = PreviewTavern(tick: Duration.zero);
      final result = await _open(tester, using: tavern, imported: true, os: 'linux');
      final id = (await _scripts(tester, tavern)).first.id;
      expect(find.byType(TavernRegexPage), findsOneWidget);
      expect(find.byType(NativeTavernRegexPage), findsNothing);
      expect(result.views.settings, isNull);
      expect(find.byKey(const ValueKey('tavern-regex-import')), findsOneWidget);
      expect(find.byKey(ValueKey('tavern-regex-$id')), findsOneWidget);
      expect(find.text('去掉思考'), findsWidgets);
    });
  });
}
