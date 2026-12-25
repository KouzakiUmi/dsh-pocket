// Android 手机技能 uses the shared native settings page. Dart keeps the
// listing, import, learning switch, draft actions and stale-callback fences.
import 'dart:async';
import 'dart:convert';
import 'dart:typed_data';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/runtime/runtime_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/phone_skills_state.dart';
import 'package:dsh_app/state/phone_state.dart';
import 'package:dsh_app/state/sessions_state.dart';
import 'package:dsh_app/ui/common/native_action_panel.dart';
import 'package:dsh_app/ui/common/native_panel_host.dart';
import 'package:dsh_app/ui/phone/phone_skill_detail_page.dart';
import 'package:dsh_app/ui/phone/phone_skills_page.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_app/ui/theme/app_icons.dart';
import 'package:file_picker/file_picker.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/legacy.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart' show fakeConnection;
import '../shell/golden_harness.dart' show goldenApp;
import '../support/native_page_views.dart';
import 'support.dart';

const _sections = {
  'entry': '打开微信',
  'steps': '1. 进入对话\n2. 按住说话',
  'pitfalls': '- 松手太快会取消',
  'success': '对话里出现语音条',
  'handoff': '找不到联系人时',
};

Map<String, Object?> _skill({
  String name = 'phone-wechat-voice',
  String display = '微信发语音',
  String state = 'trial',
  int uses = 0,
}) => {
  'name': name,
  'display': display,
  'description': '在微信里给某人发语音消息',
  'whenToUse': '用户要在微信里发语音时',
  'apps': ['com.tencent.mm'],
  'source': 'learned',
  'state': state,
  'uses': uses,
  'recent': <String>[],
  'updatedAt': 100,
  'sections': _sections,
  'history': <int>[],
};

Map<String, Object?> _draft({
  String id = 'd1',
  String session = 'session-A',
  int createdAt = 101,
  String kind = 'new',
  String? target,
  List<Map<String, Object?>>? diff,
}) => {
  'id': id,
  'name': 'phone-wechat-voice',
  'display': '微信发语音',
  'description': '在微信里给某人发语音消息',
  'whenToUse': '用户要在微信里发语音时',
  'apps': ['com.tencent.mm'],
  'kind': kind,
  if (target != null) 'target': target,
  if (diff != null) 'diff': diff,
  'sections': _sections,
  'body': 'full draft',
  'from': {'sessionId': session, 'taskId': 7},
  'createdAt': createdAt,
};

const _markdown = '# 阅读列表\r\n原始文件内容\r\n';
const _preview = <String, Object?>{
  'name': 'phone-reading-list',
  'display': '查看阅读列表',
  'description': '查找想读的文章。',
  'whenToUse': '要查看收藏的文章时。',
  'apps': ['com.example.reader'],
  'sections': _sections,
};
const _saved = <String, Object?>{
  ..._preview,
  'source': 'written',
  'state': 'trial',
  'uses': 0,
  'recent': <Object?>[],
  'updatedAt': 101,
};

class _Host extends ActiveHostController {
  _Host(this.host);

  HostRef host;

  @override
  HostRef build() => host;

  void switchTo(HostRef next) => state = next;
}

final _testConnectionProvider = StateProvider<AsyncValue<HostConnection?>>(
  (ref) => const AsyncData<HostConnection?>(null),
);

ProviderContainer _container(WidgetTester tester) =>
    ProviderScope.containerOf(tester.element(find.byType(MaterialApp)), listen: false);

Future<void> _settle(WidgetTester tester, [int frames = 8]) async {
  for (var i = 0; i < frames; i++) {
    await tester.pump(const Duration(milliseconds: 100));
  }
}

Future<NativePageViews> _pump(
  WidgetTester tester, {
  FakePhoneNative? native,
  _Host? host,
  String os = 'android',
  bool drafts = false,
  bool failNative = false,
  bool pushRoute = false,
}) async {
  await tester.pumpWidget(const SizedBox.shrink());
  final views = NativePageViews(tester)..failSettings = failNative;
  tester.view.devicePixelRatio = 2;
  tester.view.physicalSize = const Size(780, 2400);
  tester.view.padding = const FakeViewPadding(top: 48, bottom: 32);
  tester.view.viewPadding = const FakeViewPadding(top: 48, bottom: 32);
  addTearDown(tester.view.reset);
  final fake = native ?? FakePhoneNative();
  fake.install();
  final runtime = PhoneTestRuntime(LocalRuntimeState(loaded: true, status: runningRuntime));
  await tester.pumpWidget(
    goldenApp(
      home: pushRoute
          ? Builder(
              builder: (context) => Scaffold(
                body: Center(
                  child: FilledButton(
                    key: const ValueKey('open-skills'),
                    onPressed: () =>
                        Navigator.of(context)
                            .push(MaterialPageRoute<void>(builder: (_) => PhoneSkillsPage(drafts: drafts))),
                    child: const Text('open'),
                  ),
                ),
              ),
            )
          : PhoneSkillsPage(drafts: drafts),
      brightness: Brightness.light,
      overrides: [
        localRuntimeProvider.overrideWith(() => runtime),
        activeHostProvider.overrideWith(() => host ?? _Host(HostRef.local)),
        hostsProvider.overrideWith(FixedHosts.new),
        activeConnectionProvider.overrideWith((ref) => ref.watch(_testConnectionProvider)),
        operatingSystemProvider.overrideWithValue(os),
      ],
    ),
  );
  await _settle(tester, 10);
  return views;
}

List<Object?> _ids(NativePageViews views) => [for (final row in views.settingsRows) row['id']];

Map<String, FutureOr<void> Function(Object?)> _actions(WidgetTester tester) =>
    Map.of(tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data.actions);

Future<void> _tap(WidgetTester tester, NativePageViews views, String id, {Object? value = true}) async {
  await views.settingsTap(id, value: value);
  await _settle(tester);
}

/// Keeps short import errors visible instead of settling past their SnackBar.
Future<void> _tapImport(WidgetTester tester, NativePageViews views) async {
  final channel = views.settingsChannel!;
  await tester.binding.defaultBinaryMessenger.handlePlatformMessage(
    channel.name,
    channel.codec.encodeMethodCall(
      MethodCall('row', {'viewEpoch': views.settings!['viewEpoch'], 'id': 'phone-skills-import', 'value': true}),
    ),
    (_) {},
  );
  await tester.pump();
  await tester.pump(const Duration(milliseconds: 100));
}

Future<void> _openPanel(WidgetTester tester, NativePageViews views, String id) async {
  await _tap(tester, views, id);
  expect(find.byType(NativeActionPanel), findsOneWidget);
}

Map<String, Object?> _row(NativePageViews views, String id) => views.settingsRow(id);

final class _PickedMarkdown extends PlatformFile {
  _PickedMarkdown(this.chunks, {this.name = 'reading.MD', this.reportedLength, this.readError});

  factory _PickedMarkdown.text([String text = _markdown]) => _PickedMarkdown([Uint8List.fromList(utf8.encode(text))]);

  final List<Uint8List> chunks;
  final int? reportedLength;
  final Object? readError;
  int opens = 0;
  int emitted = 0;
  bool closed = false;

  @override
  final String name;
  @override
  Uri get uri => Uri.parse('memory:reading');
  @override
  Never get xFile => throw UnsupportedError('Use the file stream');
  @override
  int? lengthSync() => reportedLength;
  @override
  Future<int?> length() => throw UnsupportedError('Use picker metadata');
  @override
  Future<Uint8List> readAsBytes() => throw UnsupportedError('Whole-file reads are not allowed');
  @override
  Stream<Uint8List> readAsByteStream() async* {
    opens++;
    try {
      if (readError case final error?) throw error;
      for (final chunk in chunks) {
        emitted++;
        yield chunk;
      }
    } finally {
      closed = true;
    }
  }
}

class _Picker extends FilePickerPlatform {
  _Picker(this.selected);
  final PlatformFile? selected;

  @override
  Future<PlatformFile?> pickFile({
    String? dialogTitle,
    String? initialDirectory,
    FileType type = FileType.any,
    List<String>? allowedExtensions,
    Function(FilePickerStatus)? onFileLoading,
    int compressionQuality = 0,
    AndroidOptions androidOptions = const AndroidOptions(),
    DarwinOptions darwinOptions = const DarwinOptions(),
    WindowsOptions windowsOptions = const WindowsOptions(),
    LinuxOptions linuxOptions = const LinuxOptions(),
    WebOptions webOptions = const WebOptions(),
  }) async {
    expect(type, FileType.any);
    expect(allowedExtensions, isNull);
    return selected;
  }
}

Future<({FakePhoneNative native, NativePageViews views})> _openImport(
  WidgetTester tester,
  _PickedMarkdown? file, {
  FakePhoneNative? native,
}) async {
  final original = FilePickerPlatform.instance;
  FilePickerPlatform.instance = _Picker(file);
  addTearDown(() => FilePickerPlatform.instance = original);
  final fake = native ?? (FakePhoneNative()..results['skills.previewImport'] = _preview);
  final views = await _pump(tester, native: fake);
  await _tapImport(tester, views);
  return (native: fake, views: views);
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  final zh = lookupL10n(AppLocale.zhCN);

  setUp(() => SharedPreferences.setMockInitialValues({}));

  testWidgets('native page renders learning, import, counted tabs, sorted skills and legacy rows', (tester) async {
    final native = FakePhoneNative()
      ..skills['phone-z'] = _skill(name: 'phone-z', display: 'Z', state: 'active', uses: 2)
      ..skills['phone-a'] = _skill(name: 'phone-a', display: 'A', state: 'active', uses: 2)
      ..skills['phone-t'] = _skill(name: 'phone-t', display: 'T', state: 'trial', uses: 99)
      ..skills['phone-s'] = _skill(name: 'phone-s', display: 'S', state: 'suspended', uses: 100)
      ..legacy['old-skill'] = {'name': 'old-skill', 'path': '/old'}
      ..drafts['d1'] = _draft();
    final views = await _pump(tester, native: native);

    expect(find.byType(NativeSettingsPage), findsOneWidget);
    expect(views.settings!['title'], zh.phoneSkillsTitle);
    final learn = _row(views, 'phone-skills-learn');
    expect(learn['kind'], 'toggle');
    expect(learn['title'], zh.phoneSkillsLearn);
    expect(learn['detail'], zh.phoneSkillsLearnHint);
    expect(learn['value'], isTrue);
    expect(learn['awaitConfirmation'], isTrue);
    expect(learn['icon'], AppIcons.skill.codePoint);
    final import = _row(views, 'phone-skills-import');
    expect(import['title'], zh.phoneSkillImport);
    expect(import['detail'], zh.phoneSkillImportHint);
    expect(import['enabled'], isTrue);
    expect(_row(views, 'phone-skills-tab')['title'], '${zh.phoneSkillsTabMine} · ${zh.phoneSkillsTabDrafts(1)}');
    expect(_row(views, 'phone-skills-tab')['detail'], zh.phoneSkillsTabMine);

    final skillRows = [
      for (final row in views.settingsRows)
        if ('${row['id']}'.startsWith('phone-skills-skill-') && !'${row['id']}'.contains('-actions-')) row,
    ];
    expect(skillRows.map((row) => row['id']), [
      'phone-skills-skill-0',
      'phone-skills-skill-1',
      'phone-skills-skill-2',
      'phone-skills-skill-3',
    ]);
    expect(skillRows.map((row) => row['title']), ['A', 'Z', 'T', 'S']);
    expect(skillRows[0]['detail'], zh.phoneSkillStateActive(2));
    expect(skillRows[3]['detail'], zh.phoneSkillStateSuspended);
    expect(
      views.settingsGroups.singleWhere((group) => group['id'] == 'phone-skills-legacy')['title'],
      zh.phoneSkillLegacyTitle,
    );
    expect(_row(views, 'phone-skills-legacy-0')['title'], 'old-skill');
    expect(_row(views, 'phone-skills-legacy-hint')['title'], zh.phoneSkillLegacyHint);
    expect(_row(views, 'phone-skills-footnote')['title'], zh.phoneSkillsFootnote);
  });

  testWidgets('empty mine and drafts keep their original explanations', (tester) async {
    final views = await _pump(tester);
    expect(_row(views, 'phone-skills-empty')['title'], zh.phoneSkillsEmpty);
    await _openPanel(tester, views, 'phone-skills-tab');
    await views.actionPick(zh.phoneSkillsTabDraftsNone);
    await _settle(tester);
    expect(_row(views, 'phone-skills-drafts-empty')['title'], zh.phoneSkillsDraftsEmpty);
  });

  testWidgets('a failed first listing offers a native retry and recovers in place', (tester) async {
    final native = FakePhoneNative()..results['skills.list'] = {'error': 'io', 'detail': 'Cannot read skills.'};
    final views = await _pump(tester, native: native);
    expect(_row(views, 'phone-skills-error')['title'], zh.phoneSkillErrorUnavailable);
    expect(_row(views, 'phone-skills-retry')['title'], zh.commonRetry);
    native.results.remove('skills.list');
    await _tap(tester, views, 'phone-skills-retry');
    expect(_row(views, 'phone-skills-learn')['title'], zh.phoneSkillsLearn);
  });

  testWidgets('tab panel switches both ways and keeps the draft count', (tester) async {
    final native = FakePhoneNative()
      ..drafts['d1'] = _draft()
      ..drafts['d2'] = _draft(id: 'd2', createdAt: 200);
    final views = await _pump(tester, native: native);
    await _openPanel(tester, views, 'phone-skills-tab');
    expect(views.actionRows().map((row) => row['label']), [zh.phoneSkillsTabMine, zh.phoneSkillsTabDrafts(2)]);
    await views.actionPick(zh.phoneSkillsTabDrafts(2));
    await _settle(tester);
    expect(_row(views, 'phone-skills-tab')['detail'], zh.phoneSkillsTabDrafts(2));
    expect(_row(views, 'phone-skills-draft-0')['detail'], '微信发语音');
    await _openPanel(tester, views, 'phone-skills-tab');
    await views.actionPick(zh.phoneSkillsTabMine);
    await _settle(tester);
    expect(_row(views, 'phone-skills-tab')['detail'], zh.phoneSkillsTabMine);
  });

  testWidgets('learning switch writes native state and reports a refused write', (tester) async {
    final native = FakePhoneNative();
    final views = await _pump(tester, native: native);
    await _tap(tester, views, 'phone-skills-learn', value: false);
    expect(native.callsOf('skills.setLearn').single.arguments, {'on': false});
    expect(native.learn, isFalse);
    expect(_row(views, 'phone-skills-learn')['value'], isFalse);
    expect(_row(views, 'phone-skills-learn')['detail'], zh.phoneSkillsLearnOffHint);

    native.results['skills.setLearn'] = {'error': 'io', 'detail': 'Storage unavailable.'};
    await _tap(tester, views, 'phone-skills-learn', value: true);
    expect(find.text(zh.phoneSkillErrorUnavailable), findsOneWidget);
    expect(_row(views, 'phone-skills-learn')['value'], isFalse);
  });

  testWidgets('import previews once, confirms the original snapshot and returns to mine', (tester) async {
    final file = _PickedMarkdown.text();
    final native = FakePhoneNative()
      ..results['skills.previewImport'] = _preview
      ..results['skills.importMarkdown'] = _saved;
    final opened = await _openImport(tester, file, native: native);
    expect(native.callsOf('skills.previewImport').single.arguments, {'markdown': _markdown});
    expect(find.text(zh.phoneSkillImportPreview), findsOneWidget);
    expect(find.text(_saved['display']! as String), findsOneWidget);
    file.chunks[0] = Uint8List.fromList(utf8.encode('changed after preview'));
    await tester.tap(find.text(zh.phoneSkillImportConfirm));
    await _settle(tester, 12);
    expect(file.opens, 1);
    expect(native.callsOf('skills.importMarkdown').single.arguments, {'markdown': _markdown});
    expect(find.text(zh.phoneSkillImportDone), findsOneWidget);
    expect(_row(opened.views, 'phone-skills-tab')['detail'], zh.phoneSkillsTabMine);
    expect(_row(opened.views, 'phone-skills-skill-0')['title'], _saved['display']);
  });

  for (final (file, notice) in [
    (_PickedMarkdown([Uint8List(1)], name: 'reading.txt'), zh.phoneSkillImportExtension),
    (
      _PickedMarkdown([
        Uint8List.fromList([0xff]),
      ]),
      zh.phoneSkillImportEncoding,
    ),
    (_PickedMarkdown([Uint8List(96 * 1024), Uint8List(1)], reportedLength: 1), zh.phoneSkillImportFileTooLarge),
    (_PickedMarkdown.text('😀' * (16 * 1024 + 1)), zh.phoneSkillImportTextTooLong),
    (_PickedMarkdown([], readError: StateError('unreadable')), zh.phoneSkillImportReadFailed),
  ]) {
    testWidgets('local import rejection: $notice', (tester) async {
      final opened = await _openImport(tester, file);
      final native = opened.native;
      expect(find.text(notice), findsOneWidget);
      expect(native.callsOf('skills.previewImport'), isEmpty);
      expect(native.callsOf('skills.importMarkdown'), isEmpty);
    });
  }

  for (final (code, notice) in [
    ('invalid', zh.phoneSkillImportInvalid),
    ('duplicate', zh.phoneSkillImportDuplicate),
    ('io', zh.phoneSkillImportCheckList),
  ]) {
    testWidgets('native import rejection: $code', (tester) async {
      final native = FakePhoneNative()
        ..results['skills.previewImport'] = _preview
        ..results['skills.importMarkdown'] = {'error': code, 'detail': 'failed'};
      await _openImport(tester, _PickedMarkdown.text(), native: native);
      await tester.tap(find.text(zh.phoneSkillImportConfirm));
      await _settle(tester, 12);
      expect(native.callsOf('skills.importMarkdown'), hasLength(1));
      expect(find.text(notice), findsOneWidget);
      expect(find.text(zh.phoneSkillImportDone), findsNothing);
    });
  }

  testWidgets('import busy rejects a repeated row callback before preview returns', (tester) async {
    final original = FilePickerPlatform.instance;
    FilePickerPlatform.instance = _Picker(_PickedMarkdown.text());
    addTearDown(() => FilePickerPlatform.instance = original);
    final native = FakePhoneNative();
    final views = await _pump(tester, native: native);
    final gate = Completer<Map<String, Object?>>();
    var previews = 0;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(phoneMethods, (
      call,
    ) async {
      if (call.method == 'skills.previewImport') {
        previews++;
        return gate.future;
      }
      if (call.method == 'skills.list') {
        return {'learn': true, 'skills': [], 'drafts': [], 'legacy': [], 'archived': []};
      }
      if (call.method == 'appInfo') return <String, Object?>{};
      throw MissingPluginException(call.method);
    });
    await _tap(tester, views, 'phone-skills-import');
    expect(previews, 1);
    expect(_row(views, 'phone-skills-import')['enabled'], isFalse);
    await views.settingsTap('phone-skills-import');
    await _settle(tester);
    expect(previews, 1);
    gate.complete(_preview);
    await _settle(tester, 12);
    expect(find.text(zh.phoneSkillImportPreview), findsOneWidget);
    await tester.tap(find.widgetWithText(TextButton, zh.commonClose));
    await _settle(tester);
    expect(_row(views, 'phone-skills-import')['enabled'], isTrue);
  });

  testWidgets('an import preview that lands after a host switch is ignored', (tester) async {
    final original = FilePickerPlatform.instance;
    FilePickerPlatform.instance = _Picker(_PickedMarkdown.text());
    addTearDown(() => FilePickerPlatform.instance = original);
    final host = _Host(HostRef.local);
    final native = FakePhoneNative();
    final views = await _pump(tester, native: native, host: host);
    final gate = Completer<Map<String, Object?>>();
    var previews = 0;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(phoneMethods, (
      call,
    ) async {
      if (call.method == 'skills.previewImport') {
        previews++;
        return gate.future;
      }
      if (call.method == 'skills.list') {
        return {'learn': true, 'skills': [], 'drafts': [], 'legacy': [], 'archived': []};
      }
      if (call.method == 'appInfo') return <String, Object?>{};
      throw MissingPluginException(call.method);
    });
    await _tap(tester, views, 'phone-skills-import');
    host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    gate.complete(_preview);
    await _settle(tester, 12);
    expect(previews, 1);
    expect(find.text(zh.phoneSkillImportPreview), findsNothing);
    expect(_row(views, 'phone-skills-import')['enabled'], isTrue);
  });

  testWidgets('skill row opens detail; its panel enables, disables and deletes with confirmation', (tester) async {
    final name = 'phone-wechat-voice';
    final native = FakePhoneNative()
      ..skills[name] = _skill(state: 'active')
      ..results['skills.setEnabled'] = _skill(state: 'suspended');
    final views = await _pump(tester, native: native);
    await _tap(tester, views, 'phone-skills-skill-0');
    expect(find.byType(PhoneSkillDetailPage), findsOneWidget);
    Navigator.of(tester.element(find.byType(PhoneSkillDetailPage))).pop();
    await _settle(tester);

    await _openPanel(tester, views, 'phone-skills-skill-actions-0');
    await views.actionPick(zh.phoneDisabled);
    await _settle(tester);
    expect(native.callsOf('skills.setEnabled').single.arguments, {'name': name, 'on': false});
    expect(_row(views, 'phone-skills-skill-0')['detail'], zh.phoneSkillStateSuspended);

    native.results['skills.setEnabled'] = _skill(state: 'active');
    await _openPanel(tester, views, 'phone-skills-skill-actions-0');
    await views.actionPick(zh.phoneSkillTurnOn);
    await _settle(tester);
    expect(native.callsOf('skills.setEnabled').last.arguments, {'name': name, 'on': true});

    await _openPanel(tester, views, 'phone-skills-skill-actions-0');
    await views.actionPick(zh.phoneSkillDelete);
    await _settle(tester);
    expect(find.text(zh.phoneSkillDeleteTitle('微信发语音')), findsOneWidget);
    expect(find.text(zh.phoneSkillDeleteBody), findsOneWidget);
    await tester.tap(find.widgetWithText(TextButton, zh.commonDelete));
    await _settle(tester, 12);
    expect(native.callsOf('skills.delete').single.arguments, {'name': name});
    expect(_row(views, 'phone-skills-empty')['title'], zh.phoneSkillsEmpty);
  });

  testWidgets('legacy deletion uses the same confirmation and cancellation', (tester) async {
    final native = FakePhoneNative()..legacy['old-skill'] = {'name': 'old-skill', 'path': '/old'};
    final views = await _pump(tester, native: native);
    await _tap(tester, views, 'phone-skills-legacy-0');
    expect(find.text(zh.phoneSkillDeleteTitle('old-skill')), findsOneWidget);
    await tester.tap(find.widgetWithText(TextButton, zh.commonCancel));
    await _settle(tester);
    expect(native.callsOf('skills.delete'), isEmpty);
    await _tap(tester, views, 'phone-skills-legacy-0');
    await tester.tap(find.widgetWithText(TextButton, zh.commonDelete));
    await _settle(tester, 12);
    expect(native.callsOf('skills.delete').single.arguments, {'name': 'old-skill'});
    expect(_ids(views), isNot(contains('phone-skills-legacy-0')));
  });

  testWidgets('drafts sort newest first, filter hidden ids and show update diffs', (tester) async {
    final native = FakePhoneNative()
      ..skills['phone-wechat-voice'] = _skill(display: '已存在的技能')
      ..drafts['d1'] = _draft(createdAt: 100)
      ..drafts['d2'] = _draft(
        id: 'd2',
        createdAt: 200,
        kind: 'update',
        target: 'phone-wechat-voice',
        diff: [
          {'text': 'same', 'op': ' '},
          {'text': 'new entry', 'op': '+'},
          {'text': 'old entry', 'op': '-'},
        ],
      );
    final views = await _pump(tester, native: native, drafts: true);
    expect(_row(views, 'phone-skills-draft-0')['title'], zh.phoneSkillUpdateTitle('已存在的技能'));
    expect(_row(views, 'phone-skills-draft-1')['title'], zh.phoneSkillLearnedTitle);
    expect(_row(views, 'phone-skills-draft-diff-0-0')['title'], '+ new entry');
    expect(_row(views, 'phone-skills-draft-diff-0-1')['title'], '− old entry');
    expect(_row(views, 'phone-skills-draft-diff-0-0')['tint'], isA<int>());
    expect(_row(views, 'phone-skills-draft-diff-0-1')['tint'], isA<int>());

    _container(tester).read(hiddenSkillDraftsProvider.notifier).hide('d2');
    await _settle(tester);
    expect(_row(views, 'phone-skills-draft-0')['title'], zh.phoneSkillLearnedTitle);
    expect(_ids(views), isNot(contains('phone-skills-draft-diff-0-0')));
    _container(tester).read(hiddenSkillDraftsProvider.notifier).hide('d1');
    await _settle(tester);
    expect(_row(views, 'phone-skills-drafts-empty')['title'], zh.phoneSkillsDraftsEmpty);
  });

  testWidgets('draft accept, edit return and source chat actions stay wired', (tester) async {
    final native = FakePhoneNative()
      ..drafts['d1'] = _draft()
      ..results['skills.accept'] = _skill();
    final views = await _pump(tester, native: native, drafts: true, pushRoute: true);
    await tester.tap(find.byKey(const ValueKey('open-skills')));
    await _settle(tester, 10);

    await _openPanel(tester, views, 'phone-skills-draft-0');
    await views.actionPick(zh.phoneSkillEditDraft);
    await _settle(tester);
    expect(find.byType(PhoneSkillEditPage), findsOneWidget);
    Navigator.of(tester.element(find.byType(PhoneSkillEditPage))).pop();
    await _settle(tester);
    expect(find.byType(PhoneSkillsPage), findsOneWidget);

    await _openPanel(tester, views, 'phone-skills-draft-0');
    await views.actionPick(zh.phoneSkillOpenSource);
    await _settle(tester, 12);
    expect(find.byKey(const ValueKey('open-skills')), findsOneWidget);
    expect(_container(tester).read(activeHostProvider), HostRef.local);
    expect(_container(tester).read(currentSessionProvider), 'session-A');

    await tester.tap(find.byKey(const ValueKey('open-skills')));
    await _settle(tester, 10);
    await _openPanel(tester, views, 'phone-skills-draft-0');
    await views.actionPick(zh.phoneSkillAccept);
    await _settle(tester, 12);
    expect(native.callsOf('skills.accept').single.arguments, {'draftId': 'd1'});
    expect(find.text(zh.phoneSkillAccepted('微信发语音')), findsOneWidget);
    expect(_row(views, 'phone-skills-drafts-empty')['title'], zh.phoneSkillsDraftsEmpty);
  });

  testWidgets('draft discard hides immediately, supports undo and writes once after the window', (tester) async {
    final native = FakePhoneNative()..drafts['d1'] = _draft();
    final views = await _pump(tester, native: native, drafts: true);
    await _openPanel(tester, views, 'phone-skills-draft-0');
    await views.actionPick(zh.phoneSkillDiscard);
    await _settle(tester);
    expect(_container(tester).read(hiddenSkillDraftsProvider), {'d1'});
    expect(native.callsOf('skills.discard'), isEmpty);
    expect(_row(views, 'phone-skills-drafts-empty')['title'], zh.phoneSkillsDraftsEmpty);
    await tester.tap(find.text(zh.phoneSkillUndo));
    await tester.pump(const Duration(seconds: 6));
    await _settle(tester);
    expect(native.callsOf('skills.discard'), isEmpty);
    expect(_row(views, 'phone-skills-draft-0')['detail'], '微信发语音');

    final beforeDiscard = _actions(tester);
    await _openPanel(tester, views, 'phone-skills-draft-0');
    await views.actionPick(zh.phoneSkillDiscard);
    await _settle(tester);
    await beforeDiscard['phone-skills-draft-0']!(true);
    await _settle(tester);
    expect(find.byType(NativeActionPanel), findsNothing);
    await tester.pump(const Duration(seconds: 6));
    await _settle(tester, 12);
    expect(native.callsOf('skills.discard').single.arguments, {'draftId': 'd1'});
    expect(native.drafts, isEmpty);
  });

  testWidgets('busy draft accept refuses a repeated stale row callback', (tester) async {
    final native = FakePhoneNative()..drafts['d1'] = _draft();
    final views = await _pump(tester, native: native, drafts: true);
    final gate = Completer<Map<String, Object?>>();
    var accepts = 0;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(phoneMethods, (
      call,
    ) async {
      if (call.method == 'skills.accept') {
        accepts++;
        return gate.future;
      }
      if (call.method == 'skills.list') {
        return {
          'learn': true,
          'skills': [_skill()],
          'drafts': [],
          'legacy': [],
          'archived': [],
        };
      }
      if (call.method == 'appInfo') return <String, Object?>{};
      throw MissingPluginException(call.method);
    });
    final before = _actions(tester);
    await _openPanel(tester, views, 'phone-skills-draft-0');
    await views.actionPick(zh.phoneSkillAccept);
    await _settle(tester);
    expect(accepts, 1);
    expect(_row(views, 'phone-skills-draft-0')['enabled'], isFalse);
    await before['phone-skills-draft-0']!(true);
    await _settle(tester);
    expect(accepts, 1);
    gate.complete(_skill());
    await _settle(tester, 12);
    expect(_row(views, 'phone-skills-drafts-empty')['title'], zh.phoneSkillsDraftsEmpty);
  });

  testWidgets('host round-trips, connection changes, listing snapshots and covered routes retire old callbacks', (
    tester,
  ) async {
    final host = _Host(HostRef.local);
    final native = FakePhoneNative()..skills['phone-wechat-voice'] = _skill();
    final views = await _pump(tester, native: native, host: host);
    final first = _actions(tester);
    host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    await first['phone-skills-skill-0']!(true);
    host.switchTo(HostRef.local);
    await _settle(tester);
    await first['phone-skills-skill-0']!(true);
    await _settle(tester);
    expect(find.byType(PhoneSkillDetailPage), findsNothing);

    final second = _actions(tester);
    final connection = fakeConnection;
    _container(tester).read(_testConnectionProvider.notifier).state = AsyncData<HostConnection?>(connection);
    await _settle(tester);
    await second['phone-skills-skill-0']!(true);
    await _settle(tester);
    expect(find.byType(PhoneSkillDetailPage), findsNothing);

    final third = _actions(tester);
    native.skills['phone-wechat-voice'] = _skill(display: '新名称');
    await _container(tester).read(phoneSkillsProvider.notifier).reload();
    await _settle(tester);
    await third['phone-skills-skill-0']!(true);
    await _settle(tester);
    expect(find.byType(PhoneSkillDetailPage), findsNothing);

    final fourth = _actions(tester);
    final cover = Navigator.of(tester.element(find.byType(NativeSettingsPage)))
        .push(MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('cover'))));
    await _settle(tester);
    await fourth['phone-skills-skill-0']!(true);
    await _settle(tester);
    expect(find.byType(PhoneSkillDetailPage), findsNothing);
    Navigator.of(tester.element(find.text('cover'))).pop();
    await cover;
    await _settle(tester);
    await _tap(tester, views, 'phone-skills-skill-0');
    expect(find.byType(PhoneSkillDetailPage), findsOneWidget);
  });

  testWidgets('an accept result that lands after a host switch does not notify the new page', (tester) async {
    final host = _Host(HostRef.local);
    final native = FakePhoneNative()..drafts['d1'] = _draft();
    final views = await _pump(tester, native: native, host: host, drafts: true);
    final gate = Completer<Map<String, Object?>>();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(phoneMethods, (
      call,
    ) async {
      if (call.method == 'skills.accept') return gate.future;
      if (call.method == 'skills.list') {
        return {
          'learn': true,
          'skills': [_skill()],
          'drafts': [],
          'legacy': [],
          'archived': [],
        };
      }
      if (call.method == 'appInfo') return <String, Object?>{};
      throw MissingPluginException(call.method);
    });
    await _openPanel(tester, views, 'phone-skills-draft-0');
    await views.actionPick(zh.phoneSkillAccept);
    await _settle(tester);
    host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    gate.complete(_skill());
    await _settle(tester, 12);
    expect(find.text(zh.phoneSkillAccepted('微信发语音')), findsNothing);
  });

  testWidgets('native view failure retries in place and cancel returns from a pushed route', (tester) async {
    final views = await _pump(tester, failNative: true, pushRoute: true);
    await tester.tap(find.byKey(const ValueKey('open-skills')));
    await _settle(tester, 10);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    expect(find.byKey(const ValueKey('native-settings-page-retry')), findsOneWidget);
    expect(find.text(zh.commonCancel), findsOneWidget);
    expect(find.byKey(const ValueKey('phone-skills-learn')), findsNothing);
    views.failSettings = false;
    await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
    await _settle(tester, 10);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsNothing);
    expect(views.settings!['title'], zh.phoneSkillsTitle);

    await _pump(tester, failNative: true, pushRoute: true);
    await tester.tap(find.byKey(const ValueKey('open-skills')));
    await _settle(tester, 10);
    await tester.tap(find.text(zh.commonCancel));
    await _settle(tester, 10);
    expect(find.byType(NativeSettingsPage), findsNothing);
    expect(find.byKey(const ValueKey('open-skills')), findsOneWidget);
  });

  testWidgets('non-Android keeps the original Flutter page and keys', (tester) async {
    await _pump(tester, os: 'linux');
    expect(find.byType(NativeSettingsPage), findsNothing);
    expect(find.byType(NativePanelHost), findsNothing);
    expect(find.byKey(const ValueKey('phone-skills-learn')), findsOneWidget);
    expect(find.byKey(const ValueKey('phone-skills-import')), findsOneWidget);
    expect(find.text(zh.phoneSkillsTitle), findsWidgets);
  });
}
