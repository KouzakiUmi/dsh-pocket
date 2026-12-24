// Android preset library uses the shared native settings page and action
// panel. Dart retains imports, selection/default writes, child routes, export,
// delete confirmation and every stale callback fence. Non-Android keeps the
// complete original Flutter list.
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
import 'package:dsh_app/ui/bots/bot_format.dart' show shortTime;
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_app/ui/tavern/native_tavern_preset_page.dart';
import 'package:dsh_app/ui/tavern/native_tavern_presets_page.dart';
import 'package:dsh_app/ui/tavern/tavern_chat_files.dart';
import 'package:dsh_app/ui/tavern/tavern_presets_page.dart';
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

const _source = '﻿{\r\n  "temperature": 1.3, "openai_max_context": 32768\r\n}\r\n';

TavernChatFile _file(String name, String text) => TavernChatFile(
  fileName: name,
  bytes: Uint8List.fromList([
    if (text.startsWith('﻿')) ...[0xEF, 0xBB, 0xBF],
    ...utf8.encode(text.startsWith('﻿') ? text.substring(1) : text),
  ]),
);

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
  Stream<List<TavernPresetSummary>> watchPresets() =>
      fail ? Stream<List<TavernPresetSummary>>.error(StateError('preset list failed')) : super.watchPresets();
}

class _WriteFailing extends PreviewTavern {
  _WriteFailing() : super(tick: Duration.zero);

  bool failDefault = false;
  bool failDelete = false;
  bool failExport = false;

  @override
  Future<void> setDefaultPreset(String? presetId) {
    if (failDefault) return Future.error(StateError('default refused'));
    return super.setDefaultPreset(presetId);
  }

  @override
  Future<void> deletePreset(String presetId) {
    if (failDelete) return Future.error(StateError('delete refused'));
    return super.deletePreset(presetId);
  }

  @override
  Future<String> exportPreset(String presetId) {
    if (failExport) return Future.error(StateError('export refused'));
    return super.exportPreset(presetId);
  }
}

class _Counting extends PreviewTavern {
  _Counting() : super(tick: Duration.zero);

  int selections = 0;

  @override
  Future<TavernPresetSelection> presetSelection({String? chatId}) {
    selections++;
    return super.presetSelection(chatId: chatId);
  }
}

class _IssuesImport extends PreviewTavern {
  _IssuesImport() : super(tick: Duration.zero);

  @override
  Future<TavernPresetImportResult> importPreset(String text, {String? fileName}) async {
    final result = await super.importPreset(text, fileName: fileName);
    return TavernPresetImportResult(result.preset, [
      const TavernPresetIssue(path: 'temperature', code: 'notice', message: 'kept for compatibility'),
    ]);
  }
}

class _Envelope extends PreviewTavern {
  _Envelope() : super(tick: Duration.zero);

  List<TavernPresetSummary> _summaries(List<TavernPresetSummary> presets) => [
    for (final preset in presets)
      TavernPresetSummary(
        id: preset.id,
        name: preset.name,
        createdAt: preset.createdAt,
        updatedAt: preset.updatedAt,
        hasEnvelope: true,
      ),
  ];

  @override
  Stream<List<TavernPresetSummary>> watchPresets() async* {
    yield* super.watchPresets().map(_summaries);
  }

  @override
  Future<List<TavernPresetSummary>> listPresets() async => _summaries(await super.listPresets());
}

class _TwoImports extends PreviewTavern {
  _TwoImports() : super(tick: Duration.zero);

  final second = Completer<void>();
  int calls = 0;

  @override
  Future<TavernPresetImportResult> importPreset(String text, {String? fileName}) async {
    calls++;
    if (calls == 2) await second.future;
    return super.importPreset(text, fileName: fileName);
  }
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

class _GatedDefault extends PreviewTavern {
  _GatedDefault() : super(tick: Duration.zero);

  final gate = Completer<void>();
  int calls = 0;

  @override
  Future<void> setDefaultPreset(String? presetId) async {
    calls++;
    await gate.future;
    await super.setDefaultPreset(presetId);
  }
}

class _GatedExport extends PreviewTavern {
  _GatedExport() : super(tick: Duration.zero);

  final gate = Completer<void>();
  int calls = 0;

  @override
  Future<String> exportPreset(String presetId) async {
    calls++;
    await gate.future;
    return super.exportPreset(presetId);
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
  final home = pushRoute ? _Opener(page: const TavernPresetsPage()) : const TavernPresetsPage();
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
  if (imported) {
    await tester.runAsync(() => tavern.importPreset(_source, fileName: '社区预设.json'));
  }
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

/// The shared NativePageViews flush advances 1.2s, longer than a brief notice.
/// Emit the same row call directly when the test must still see that notice.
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

Future<void> _pickAction(WidgetTester tester, NativePageViews views, String item, String action) async {
  await _tap(tester, views, item);
  expect(find.byType(NativeActionPanel), findsOneWidget);
  await views.actionPick(action);
  await _settle(tester);
}

Future<void> _openPushed(WidgetTester tester) async {
  await tester.tap(find.text('open-page'));
  await _settle(tester);
}

Future<List<TavernPresetSummary>> _presets(WidgetTester tester, PreviewTavern tavern) async =>
    (await tester.runAsync(() => tavern.listPresets()))!;

void main() {
  final zh = lookupL10n(AppLocale.zhCN);

  group('native rendering and imports', () {
    testWidgets('Android renders the title, import action, SillyTavern default and empty state', (tester) async {
      final result = await _open(tester);
      expect(find.byType(NativeTavernPresetsPage), findsOneWidget);
      expect(find.byType(NativeSettingsPage), findsOneWidget);
      expect(result.views.settings!['title'], zh.tavernPresets);
      expect(result.views.settingsRow('tavern-presets-import')['title'], zh.tavernPresetImport);
      expect(result.views.settingsRow('tavern-presets-st')['value'], isTrue);
      expect(result.views.settingsRow('tavern-presets-st')['detail'], zh.tavernPresetStDefaultNote);
      expect(result.views.settingsRow('tavern-presets-empty')['detail'], zh.tavernPresetsEmptyMessage);
      expect(result.views.settingsRows.map((row) => row['id']), isNot(contains('preset-0')));
    });

    testWidgets('import keeps BOM/source/name, reports the result and invalidates selection', (tester) async {
      final tavern = _Counting();
      final result = await _open(tester, using: tavern, picked: [_file('社区预设.json', _source)]);
      final before = tavern.selections;
      await _tapBrief(tester, result.views, 'tavern-presets-import');
      final presets = await _presets(tester, tavern);
      expect(presets.single.name, '社区预设');
      expect((await tester.runAsync(() => tavern.preset(presets.single.id)))!.sourceText, _source);
      expect(tavern.selections, greaterThan(before));
      expect(find.text('已导入「社区预设」'), findsOneWidget);
      expect(result.views.settingsRow('tavern-presets-item-0')['title'], '社区预设');
      expect(() => result.views.settingsRow('tavern-presets-empty'), throwsA(isA<StateError>()));
    });

    testWidgets('each file gets its own result text, including import issues and failures', (tester) async {
      final issues = _IssuesImport();
      final opened = await _open(tester, using: issues, picked: [_file('带提示.json', _source)]);
      await _tapBrief(tester, opened.views, 'tavern-presets-import');
      expect(find.text('已导入「带提示」，有 1 处提示'), findsOneWidget);

      final failing = PreviewTavern(tick: Duration.zero);
      final refused = await _open(tester, using: failing, picked: [_file('笔记.txt', '这不是预设')]);
      await _tapBrief(tester, refused.views, 'tavern-presets-import');
      expect(await _presets(tester, failing), isEmpty);
      expect(find.textContaining('没能导入'), findsOneWidget);
    });

    testWidgets('multiple picked files import in order and each result is announced', (tester) async {
      final tavern = _TwoImports();
      final result = await _open(tester, using: tavern, picked: [_file('甲.json', _source), _file('乙.json', _source)]);
      await _tapBrief(tester, result.views, 'tavern-presets-import');
      expect(tavern.calls, 2);
      expect(find.text('已导入「甲」'), findsOneWidget);
      expect(find.text('已导入「乙」'), findsNothing);
      tavern.second.complete();
      await _settleBrief(tester);
      expect(find.text('已导入「乙」'), findsOneWidget);
      expect(await _presets(tester, tavern), hasLength(2));
    });

    testWidgets('a preset list error retries in place and then renders the list', (tester) async {
      final tavern = _ReadFailing();
      final result = await _open(tester, using: tavern);
      expect(result.views.settingsRow('tavern-presets-loading')['detail'], contains('preset list failed'));
      tavern.fail = false;
      await _tap(tester, result.views, 'tavern-presets-refresh');
      expect(result.views.settingsRow('tavern-presets-st')['value'], isTrue);
      expect(result.views.settingsRow('tavern-presets-empty')['detail'], zh.tavernPresetsEmptyMessage);
    });
  });

  group('defaults and item actions', () {
    testWidgets('an item becomes the default, can be unset, and SillyTavern can be restored', (tester) async {
      final tavern = _Envelope();
      final result = await _open(tester, using: tavern, imported: true);
      final preset = (await _presets(tester, tavern)).single;
      final id = preset.id;
      expect(result.views.settingsRow('tavern-presets-item-0')['detail'], contains(shortTime(preset.updatedAt)));
      await _pickAction(tester, result.views, 'tavern-presets-item-0', zh.tavernPresetSetDefault);
      expect((await tester.runAsync(() => tavern.presetSelection()))!.defaultPresetId, id);
      expect(result.views.settingsRow('tavern-presets-st')['value'], isFalse);
      expect(result.views.settingsRow('tavern-presets-item-0')['detail'], contains(zh.tavernPresetDefault));
      expect(result.views.settingsRow('tavern-presets-item-0')['detail'], contains(zh.tavernPresetEnvelope));

      await _tap(tester, result.views, 'tavern-presets-st');
      expect((await tester.runAsync(() => tavern.presetSelection()))!.defaultPresetId, isNull);
      expect(result.views.settingsRow('tavern-presets-st')['value'], isTrue);

      await _pickAction(tester, result.views, 'tavern-presets-item-0', zh.tavernPresetSetDefault);
      await _pickAction(tester, result.views, 'tavern-presets-item-0', zh.tavernPresetUnsetDefault);
      expect((await tester.runAsync(() => tavern.presetSelection()))!.defaultPresetId, isNull);
    });

    testWidgets('item actions keep their original order and open the editor and report helpers', (tester) async {
      final tavern = _Asked();
      final result = await _open(tester, using: tavern, imported: true);
      final id = (await _presets(tester, tavern)).single.id;
      await _tap(tester, result.views, 'tavern-presets-item-0');
      expect(result.views.actionRows().map((row) => row['label']), [
        zh.tavernPresetSetDefault,
        zh.tavernPresetEdit,
        zh.tavernReport,
        zh.tavernPresetExport,
        zh.tavernPresetDelete,
      ]);
      await result.views.actionPick(zh.tavernPresetEdit);
      await _settle(tester);
      expect(find.byType(NativeTavernPresetPage), findsOneWidget);
      Navigator.of(tester.element(find.byType(NativeTavernPresetPage))).pop();
      await _settle(tester);

      await _pickAction(tester, result.views, 'tavern-presets-item-0', zh.tavernReport);
      expect(find.byType(TavernImportReportPage), findsOneWidget);
      expect(tavern.asked, contains((TavernImportKind.preset, id)));
    });

    testWidgets('export hands over the exact source under the preset file name', (tester) async {
      final tavern = PreviewTavern(tick: Duration.zero);
      final result = await _open(tester, using: tavern, imported: true);
      await _pickAction(tester, result.views, 'tavern-presets-item-0', zh.tavernPresetExport);
      expect(result.shared.single.single.fileName, '社区预设.json');
      expect(utf8.decode(result.shared.single.single.bytes), _source);
    });

    testWidgets('delete cancellation keeps the preset; confirmation removes it', (tester) async {
      final tavern = PreviewTavern(tick: Duration.zero);
      final result = await _open(tester, using: tavern, imported: true);
      final id = (await _presets(tester, tavern)).single.id;
      await _pickAction(tester, result.views, 'tavern-presets-item-0', zh.tavernPresetDelete);
      expect(find.text('删除预设「社区预设」？'), findsOneWidget);
      expect(result.views.settingsRow('tavern-presets-item-0')['enabled'], isFalse);
      await _invoke(_actions(tester), 'tavern-presets-item-0');
      await _settle(tester);
      expect(find.byType(AlertDialog), findsOneWidget);
      await tester.tap(find.widgetWithText(TextButton, zh.commonCancel));
      await _settle(tester);
      expect((await _presets(tester, tavern)).single.id, id);
      expect(result.views.settingsRow('tavern-presets-item-0')['enabled'], isTrue);

      await _pickAction(tester, result.views, 'tavern-presets-item-0', zh.tavernPresetDelete);
      await tester.tap(find.widgetWithText(TextButton, zh.commonDelete));
      await _settle(tester);
      expect(await _presets(tester, tavern), isEmpty);
      expect(result.views.settingsRow('tavern-presets-empty')['detail'], zh.tavernPresetsEmptyMessage);
    });

    testWidgets('default, export and delete errors stay on the native page with the original failure text', (
      tester,
    ) async {
      final tavern = _WriteFailing()..failDefault = true;
      var result = await _open(tester, using: tavern, imported: true);
      await _pickAction(tester, result.views, 'tavern-presets-item-0', zh.tavernPresetSetDefault);
      expect(result.views.settingsRow('tavern-presets-error-row')['title'], zh.commonSaveFailed);
      expect(result.views.settingsRow('tavern-presets-error-row')['detail'], 'default refused');
      expect(result.views.settingsRow('tavern-presets-item-0')['enabled'], isTrue);

      tavern.failDefault = false;
      tavern.failExport = true;
      result = await _open(tester, using: tavern);
      await _pickAction(tester, result.views, 'tavern-presets-item-0', zh.tavernPresetExport);
      expect(result.views.settingsRow('tavern-presets-error-row')['detail'], 'export refused');
      expect(result.shared, isEmpty);

      tavern.failExport = false;
      tavern.failDelete = true;
      result = await _open(tester, using: tavern);
      await _pickAction(tester, result.views, 'tavern-presets-item-0', zh.tavernPresetDelete);
      await tester.tap(find.widgetWithText(TextButton, zh.commonDelete));
      await _settle(tester);
      expect(result.views.settingsRow('tavern-presets-error-row')['detail'], 'delete refused');
      expect(await _presets(tester, tavern), hasLength(1));
    });
  });

  group('stale ownership and busy operations', () {
    testWidgets('host A-B-A retires old import and item closures', (tester) async {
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
      await _invoke(old, 'tavern-presets-import');
      await _invoke(old, 'tavern-presets-item-0');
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
      await _invoke(old, 'tavern-presets-item-0');
      await _settle(tester);
      expect(find.byType(NativeActionPanel), findsNothing);
    });

    testWidgets('a changed preset retires old rows and closes an old action sheet', (tester) async {
      final tavern = PreviewTavern(tick: Duration.zero);
      final result = await _open(tester, using: tavern, imported: true);
      final id = (await _presets(tester, tavern)).single.id;
      final old = _actions(tester);
      await _tap(tester, result.views, 'tavern-presets-item-0');
      final channel = result.views.actionChannel;
      final revision = result.views.action!['revision'] as int;
      await tester.runAsync(() => tavern.updatePreset(id, {'temperature': 1.2}));
      await _settle(tester);
      expect(find.byType(NativeActionPanel), findsNothing);
      await result.views.actionPick(zh.tavernPresetEdit, channel: channel, revision: revision);
      await _settle(tester);
      expect(find.byType(NativeTavernPresetPage), findsNothing);
      await _invoke(old, 'tavern-presets-item-0');
      await _settle(tester);
      expect(find.byType(NativeActionPanel), findsNothing);
    });

    testWidgets('a changed selection retires the previous default-action closure', (tester) async {
      final tavern = PreviewTavern(tick: Duration.zero);
      final result = await _open(tester, using: tavern, imported: true);
      final old = _actions(tester);
      await _pickAction(tester, result.views, 'tavern-presets-item-0', zh.tavernPresetSetDefault);
      await _invoke(old, 'tavern-presets-item-0');
      await _settle(tester);
      expect(find.byType(NativeActionPanel), findsNothing);
      expect(result.views.settingsRow('tavern-presets-item-0')['detail'], contains(zh.tavernPresetDefault));
    });

    testWidgets('busy rejects a second import and disables every mutation row', (tester) async {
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
      await _tap(tester, result.views, 'tavern-presets-import');
      expect(calls, 1);
      expect(result.views.settingsRow('tavern-presets-import')['enabled'], isFalse);
      expect(result.views.settingsRow('tavern-presets-st')['enabled'], isFalse);
      expect(result.views.settingsRow('tavern-presets-busy')['title'], zh.commonInProgress);
      await _invoke(old, 'tavern-presets-import');
      expect(calls, 1);
      picked.complete([]);
      await _settle(tester);
      expect(result.views.settingsRow('tavern-presets-import')['enabled'], isTrue);
    });

    testWidgets('busy rejects duplicate default writes', (tester) async {
      final tavern = _GatedDefault();
      final result = await _open(tester, using: tavern, imported: true);
      final old = _actions(tester);
      await _pickAction(tester, result.views, 'tavern-presets-item-0', zh.tavernPresetSetDefault);
      expect(tavern.calls, 1);
      expect(result.views.settingsRow('tavern-presets-item-0')['enabled'], isFalse);
      await _invoke(old, 'tavern-presets-item-0');
      await _settle(tester);
      expect(find.byType(NativeActionPanel), findsNothing);
      expect(tavern.calls, 1);
      tavern.gate.complete();
      await _settle(tester);
      expect(result.views.settingsRow('tavern-presets-item-0')['enabled'], isTrue);
    });

    testWidgets('a late export receipt after a host round trip neither shares nor reports an old error', (
      tester,
    ) async {
      final tavern = _GatedExport();
      final result = await _open(tester, using: tavern, imported: true);
      final old = _actions(tester);
      await _pickAction(tester, result.views, 'tavern-presets-item-0', zh.tavernPresetExport);
      expect(tavern.calls, 1);
      expect(result.views.settingsRow('tavern-presets-item-0')['enabled'], isFalse);
      await _invoke(old, 'tavern-presets-item-0');
      await _settle(tester);
      expect(find.byType(NativeActionPanel), findsNothing);
      expect(tavern.calls, 1);
      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      result.host.switchTo(HostRef.local);
      await _settle(tester);
      tavern.gate.complete();
      await _settle(tester);
      expect(result.shared, isEmpty);
      expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-presets-error-row'), isFalse);
    });

    testWidgets('returning from an unrelated route retires a pending export', (tester) async {
      final tavern = _GatedExport();
      final result = await _open(tester, using: tavern, imported: true);
      await _pickAction(tester, result.views, 'tavern-presets-item-0', zh.tavernPresetExport);
      final navigator = Navigator.of(tester.element(find.byType(NativeTavernPresetsPage)));
      final covered = navigator.push<void>(
        MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('cover'))),
      );
      await _settle(tester);
      navigator.pop();
      await covered;
      await _settle(tester);
      tavern.gate.complete();
      await _settle(tester);
      expect(result.shared, isEmpty);
      expect(result.views.settingsRow('tavern-presets-item-0')['enabled'], isTrue);
    });

    testWidgets('a host change closes an old delete confirmation without deleting the preset', (tester) async {
      final tavern = PreviewTavern(tick: Duration.zero);
      final result = await _open(tester, using: tavern, imported: true);
      await _pickAction(tester, result.views, 'tavern-presets-item-0', zh.tavernPresetDelete);
      expect(find.byType(AlertDialog), findsOneWidget);
      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      expect(find.byType(AlertDialog), findsNothing);
      expect(await _presets(tester, tavern), hasLength(1));
      expect(result.views.settingsRow('tavern-presets-item-0')['enabled'], isTrue);
    });

    testWidgets('unmount ignores a late picker result and cannot import into a replacement page', (tester) async {
      final picked = Completer<List<TavernChatFile>>();
      final tavern = PreviewTavern(tick: Duration.zero);
      final result = await _open(tester, using: tavern, picker: () => picked.future, pushRoute: true);
      await _openPushed(tester);
      await _tap(tester, result.views, 'tavern-presets-import');
      await result.views.settingsBack();
      await _settle(tester);
      expect(find.byType(NativeTavernPresetsPage), findsNothing);
      picked.complete([_file('迟到.json', _source)]);
      await _settle(tester);
      expect(await _presets(tester, tavern), isEmpty);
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
      expect(retry.views.settings!['title'], zh.tavernPresets);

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
      final id = (await _presets(tester, tavern)).single.id;
      expect(find.byType(TavernPresetsPage), findsOneWidget);
      expect(find.byType(NativeTavernPresetsPage), findsNothing);
      expect(result.views.settings, isNull);
      expect(find.byKey(const ValueKey('tavern-preset-import')), findsOneWidget);
      expect(find.byKey(const ValueKey('tavern-preset-st')), findsOneWidget);
      expect(find.byKey(ValueKey('tavern-preset-$id')), findsOneWidget);
      expect(find.text('社区预设'), findsWidgets);
    });
  });
}
