// Android skill detail, editor and replay-script pages: native row models,
// real channel calls, dialogs and stale-owner fences.
import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/phone/phone_skill.dart';
import 'package:dsh_app/runtime/runtime_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/phone_skills_state.dart';
import 'package:dsh_app/ui/phone/phone_skill_detail_page.dart';
import 'package:dsh_app/ui/phone/phone_skill_script_page.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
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

const _name = 'phone-wechat-voice';
const _sections = {
  'entry': '打开微信',
  'steps': '1. 进入对话\n2. 按住说话',
  'pitfalls': '- 松手太快会取消',
  'success': '对话里出现语音条',
  'handoff': '找不到联系人时',
};
const _script = {
  'version': 1,
  'revision': 7,
  'screen': 'main',
  'parameters': [
    {'name': 'query', 'label': '搜索词'},
  ],
  'apps': [
    {'package': 'example.app', 'version': 3, 'signature': 'known'},
  ],
  'steps': [
    {
      'do': 'type',
      'on': {'view_id': 'example:id/query'},
      'text': {'parameter': 'query'},
      'expect': {
        'exists': {'text': '搜索'},
      },
    },
  ],
};

Map<String, Object?> _skill({
  String display = '微信发语音',
  String state = 'active',
  int uses = 12,
  List<int> history = const [],
  bool script = true,
  bool sections = true,
}) => {
  'name': _name,
  'display': display,
  'description': '在微信里给某人发语音消息',
  'whenToUse': '用户要在微信里发语音时',
  'apps': ['com.tencent.mm'],
  'source': 'learned',
  'state': state,
  'uses': uses,
  'recent': ['ok', 'miss', 'void'],
  'updatedAt': 100,
  'history': history,
  if (sections) 'sections': _sections,
  if (script) 'script': _script,
};

Map<String, Object?> _draft() => {
  'id': 'd1',
  'name': _name,
  'display': '微信发语音',
  'description': '在微信里给某人发语音消息',
  'whenToUse': '用户要在微信里发语音时',
  'apps': ['com.tencent.mm'],
  'kind': 'new',
  'sections': _sections,
  'body': 'full draft',
  'from': {'sessionId': 'session-A', 'taskId': 7},
  'createdAt': 101,
};

Map<String, Object?> _listing(Map<String, Object?> skill, {bool draft = false}) => {
  'learn': true,
  'skills': [skill],
  'drafts': [if (draft) _draft()],
  'legacy': <Object?>[],
  'archived': <String>[],
};

class _Host extends ActiveHostController {
  _Host(this.host);
  HostRef host;
  @override
  HostRef build() => host;
  void switchTo(HostRef next) => state = next;
}

final _connectionProvider = StateProvider<AsyncValue<HostConnection?>>((ref) => const AsyncData(null));

class _Native extends FakePhoneNative {
  Future<Map<String, Object?>>? rename;
  Future<Map<String, Object?>>? remove;
  Future<Map<String, Object?>>? save;
  Future<Map<String, Object?>>? getSkill;
  Map<String, Object?> current = _skill();
  bool deleted = false;

  @override
  void install() {
    super.install();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(phoneMethods, (
      call,
    ) async {
      calls.add(call);
      return switch (call.method) {
        'skills.list' =>
          results['skills.list'] ??
              {
                ..._listing(current, draft: drafts.isNotEmpty),
                'skills': [if (!deleted) current],
              },
        'skills.get' => await (getSkill ?? Future.value(results['skills.get'] ?? current)),
        'skills.save' => await (save ?? Future.value(results[call.method] ?? current)),
        'skills.accept' || 'skills.restore' => results[call.method] ?? current,
        'skills.delete' => results[call.method] ?? (deleted = true, <String, Object?>{}).$2,
        'skills.renameScriptParameter' => await _renameParameter(call),
        'skills.removeScript' => await _removeScript(),
        'appInfo' => <String, Object?>{},
        _ => throw MissingPluginException(call.method),
      };
    });
  }

  Future<Map<String, Object?>> _removeScript() async {
    final reply = await (remove ?? Future.value(current));
    if (reply.containsKey('error')) return reply;
    current = Map.of(current)..remove('script');
    return current;
  }

  Future<Map<String, Object?>> _renameParameter(MethodCall call) async {
    final reply = await (rename ?? Future.value(current));
    if (reply.containsKey('error')) return reply;
    final args = call.arguments as Map;
    final next = args['newName'] as String;
    final old = args['parameter'] as String;
    current = {
      ...current,
      'script': {
        ..._script,
        'parameters': [
          for (final p in _script['parameters'] as List) {...(p as Map), 'name': p['name'] == old ? next : p['name']},
        ],
        'steps': [
          for (final step in _script['steps'] as List)
            {
              ...(step as Map),
              'text': (step['text'] as Map)['parameter'] == old ? {'parameter': next} : step['text'],
            },
        ],
      },
    };
    return current;
  }
}

Future<void> _settle(WidgetTester tester, [int frames = 10]) async {
  for (var i = 0; i < frames; i++) {
    await tester.pump(const Duration(milliseconds: 100));
  }
}

Future<({_Native native, NativePageViews views})> _pump(
  WidgetTester tester,
  Widget page, {
  _Native? native,
  _Host? host,
  String os = 'android',
  bool push = true,
  bool failNative = false,
}) async {
  await tester.pumpWidget(const SizedBox.shrink());
  final views = NativePageViews(tester)..failSettings = failNative;
  tester.view.devicePixelRatio = 2;
  tester.view.physicalSize = const Size(780, 2600);
  tester.view.padding = const FakeViewPadding(top: 48, bottom: 32);
  tester.view.viewPadding = const FakeViewPadding(top: 48, bottom: 32);
  addTearDown(tester.view.reset);
  final fake = native ?? _Native();
  fake.install();
  final runtime = PhoneTestRuntime(LocalRuntimeState(loaded: true, status: runningRuntime));
  await tester.pumpWidget(
    goldenApp(
      home: push
          ? Builder(
              builder: (context) => Scaffold(
                body: TextButton(
                  key: const ValueKey('open-page'),
                  onPressed: () => Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => page)),
                  child: const Text('open'),
                ),
              ),
            )
          : page,
      brightness: Brightness.light,
      overrides: [
        localRuntimeProvider.overrideWith(() => runtime),
        activeHostProvider.overrideWith(() => host ?? _Host(HostRef.local)),
        hostsProvider.overrideWith(FixedHosts.new),
        activeConnectionProvider.overrideWith((ref) => ref.watch(_connectionProvider)),
        operatingSystemProvider.overrideWithValue(os),
      ],
    ),
  );
  await _settle(tester);
  if (push) {
    await tester.tap(find.byKey(const ValueKey('open-page')));
    await _settle(tester);
  }
  return (native: fake, views: views);
}

Map<String, Object?> _row(NativePageViews views, String id) => views.settingsRow(id);
Map<String, FutureOr<void> Function(Object?)> _actions(WidgetTester tester) =>
    Map.of(tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).data.actions);

ProviderContainer _container(WidgetTester tester) =>
    ProviderScope.containerOf(tester.element(find.byType(MaterialApp)), listen: false);

Future<void> _tap(WidgetTester tester, NativePageViews views, String id) async {
  await views.settingsTap(id);
  await _settle(tester);
}

/// Keeps short save/accept notices visible instead of settling past them.
Future<void> _tapNow(WidgetTester tester, NativePageViews views, String id) async {
  final channel = views.settingsChannel!;
  await tester.binding.defaultBinaryMessenger.handlePlatformMessage(
    channel.name,
    channel.codec.encodeMethodCall(
      MethodCall('row', {'viewEpoch': views.settings!['viewEpoch'], 'id': id, 'value': true}),
    ),
    (_) {},
  );
  await tester.pump();
  await tester.pump();
}

Future<void> _edit(WidgetTester tester, NativePageViews views, String id, String text) async {
  await _tap(tester, views, id);
  expect(find.byType(TextField), findsOneWidget);
  await tester.enterText(find.byType(TextField), text);
  await tester.tap(find.widgetWithText(FilledButton, '保存'));
  await _settle(tester);
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  final zh = lookupL10n(AppLocale.zhCN);
  setUp(() => SharedPreferences.setMockInitialValues({}));

  testWidgets('detail renders status, recent outcomes, all five sections and every original action', (tester) async {
    final opened = await _pump(
      tester,
      const PhoneSkillDetailPage(name: _name),
      native: _Native()..current = _skill(history: [99]),
    );
    final views = opened.views;
    expect(views.settings!['title'], '微信发语音');
    expect(_row(views, 'phone-skill-detail-description')['detail'], zh.phoneSkillStateActive(12));
    expect(_row(views, 'phone-skill-detail-recent')['title'], contains(zh.phoneSkillRecentOk));
    expect(
      views.settingsGroups.singleWhere((g) => g['id'] == 'phone-skill-detail-when')['title'],
      zh.phoneSkillFieldWhen,
    );
    expect(_row(views, 'phone-skill-detail-when-text')['title'], '用户要在微信里发语音时');
    for (final (index, title) in [
      zh.phoneSkillSectionEntry,
      zh.phoneSkillSectionSteps,
      zh.phoneSkillSectionPitfalls,
      zh.phoneSkillSectionSuccess,
      zh.phoneSkillSectionHandoff,
    ].indexed) {
      expect(views.settingsGroups.singleWhere((g) => g['id'] == 'phone-skill-detail-section-$index')['title'], title);
      expect(_row(views, 'phone-skill-detail-section-text-$index')['title'], _sections.values.elementAt(index));
    }
    expect(_row(views, 'phone-skill-detail-script')['title'], zh.phoneSkillScriptTitle);
    expect(_row(views, 'phone-skill-detail-edit')['enabled'], isTrue);
    expect(_row(views, 'phone-skill-detail-use')['enabled'], isTrue);
    expect(_row(views, 'phone-skill-detail-restore')['enabled'], isTrue);
    expect(_row(views, 'phone-skill-detail-delete')['tint'], isA<int>());
    expect(_row(views, 'phone-skill-detail-description')['detail'], isNot(contains('query')));
  });

  testWidgets('detail loading, missing and error keep retry semantics in place', (tester) async {
    final read = Completer<Map<String, Object?>>();
    final native = _Native()..getSkill = read.future;
    final opened = await _pump(tester, const PhoneSkillDetailPage(name: _name), native: native);
    expect(_row(opened.views, 'phone-skill-detail-loading')['title'], zh.phoneNotReadyYet);
    read.complete({'error': 'missing', 'detail': 'gone'});
    await _settle(tester);
    expect(_row(opened.views, 'phone-skill-detail-error')['title'], zh.phoneSkillErrorUnavailable);
    native.getSkill = null;
    await _tap(tester, opened.views, 'phone-skill-detail-retry');
    expect(_row(opened.views, 'phone-skill-detail-description')['title'], contains('微信'));
  });

  testWidgets('detail delete confirms, refuses repeats and pops only after the skill is gone', (tester) async {
    final native = _Native();
    final opened = await _pump(tester, const PhoneSkillDetailPage(name: _name), native: native);
    await _tap(tester, opened.views, 'phone-skill-detail-delete');
    expect(find.text(zh.phoneSkillDeleteTitle('微信发语音')), findsOneWidget);
    await tester.tap(find.widgetWithText(TextButton, zh.commonCancel));
    await _settle(tester);
    expect(native.callsOf('skills.delete'), isEmpty);
    await _tap(tester, opened.views, 'phone-skill-detail-delete');
    await tester.tap(find.widgetWithText(TextButton, zh.commonDelete));
    await _settle(tester);
    expect(native.callsOf('skills.delete').single.arguments, {'name': _name});
    expect(find.byType(PhoneSkillDetailPage), findsNothing);
    expect(find.byKey(const ValueKey('open-page')), findsOneWidget);
  });

  testWidgets('detail opens native editor and script, refreshing when each child returns', (tester) async {
    final native = _Native();
    final opened = await _pump(tester, const PhoneSkillDetailPage(name: _name), native: native);
    final gets = native.callsOf('skills.get').length;
    await _tap(tester, opened.views, 'phone-skill-detail-edit');
    expect(find.byType(NativeSettingsPage), findsOneWidget);
    expect(_row(opened.views, 'phone-skill-edit-display')['detail'], '微信发语音');
    await _edit(tester, opened.views, 'phone-skill-edit-section-0', '编辑后返回');
    await _tap(tester, opened.views, 'phone-skill-edit-save');
    expect(find.byType(PhoneSkillDetailPage), findsOneWidget);
    expect(native.callsOf('skills.get').length, greaterThan(gets));
    await _tap(tester, opened.views, 'phone-skill-detail-script');
    expect(_row(opened.views, 'phone-skill-script-parameter-0')['title'], '〔query〕');
    Navigator.of(tester.element(find.byType(PhoneSkillScriptPage))).pop();
    await _settle(tester);
  });

  testWidgets('detail host round-trip retires old rows and a pending restore cannot notify the new target', (
    tester,
  ) async {
    final host = _Host(HostRef.local);
    final native = _Native()..current = _skill(history: [99]);
    final opened = await _pump(
      tester,
      const PhoneSkillDetailPage(name: _name),
      native: native,
      host: host,
    );
    final old = _actions(tester);
    host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    host.switchTo(HostRef.local);
    await _settle(tester);
    await old['phone-skill-detail-use']!(true);
    await old['phone-skill-detail-restore']!(true);
    expect(native.callsOf('skills.restore'), isEmpty);

    final beforeCover = _actions(tester);
    final cover = Navigator.of(tester.element(find.byType(NativeSettingsPage)))
        .push(MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('cover'))));
    await _settle(tester);
    Navigator.of(tester.element(find.text('cover'))).pop();
    await cover;
    await _settle(tester);
    await beforeCover['phone-skill-detail-restore']!(true);
    expect(native.callsOf('skills.restore'), isEmpty);

    final restore = Completer<Map<String, Object?>>();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(phoneMethods, (
      call,
    ) async {
      native.calls.add(call);
      if (call.method == 'skills.restore') return restore.future;
      if (call.method == 'skills.list') return _listing(native.current);
      if (call.method == 'skills.get') return native.current;
      if (call.method == 'appInfo') return <String, Object?>{};
      throw MissingPluginException(call.method);
    });
    await _tap(tester, opened.views, 'phone-skill-detail-restore');
    expect(native.callsOf('skills.restore'), hasLength(1));
    expect(_row(opened.views, 'phone-skill-detail-restore')['enabled'], isFalse);
    await opened.views.settingsTap('phone-skill-detail-restore');
    expect(native.callsOf('skills.restore'), hasLength(1));
    host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    restore.complete(native.current);
    await _settle(tester);
    expect(find.text(zh.phoneSkillRestored), findsNothing);
  });

  testWidgets('skill editor initializes all fields, edits multiline and saves only trimmed changes', (tester) async {
    final native = _Native();
    final skill = PhoneSkill.fromMap(_skill());
    final opened = await _pump(tester, PhoneSkillEditPage.skill(skill: skill), native: native);
    expect(opened.views.settings!['title'], '微信发语音');
    expect(_row(opened.views, 'phone-skill-edit-display')['detail'], skill.display);
    expect(_row(opened.views, 'phone-skill-edit-description')['detail'], skill.description);
    expect(_row(opened.views, 'phone-skill-edit-when')['detail'], skill.whenToUse);
    for (final (index, text) in _sections.values.indexed) {
      expect(_row(opened.views, 'phone-skill-edit-section-$index')['detail'], text);
    }
    await _edit(tester, opened.views, 'phone-skill-edit-section-1', '  第一行\n第二行  ');
    expect(_row(opened.views, 'phone-skill-edit-section-1')['detail'], '第一行\n第二行');
    await _tapNow(tester, opened.views, 'phone-skill-edit-save');
    expect(native.callsOf('skills.save').single.arguments, {
      'name': _name,
      'sectionEdits': {'steps': '第一行\n第二行'},
    });
    expect(find.text(zh.phoneSkillSaved), findsOneWidget);
    await _settle(tester);
    expect(find.byType(PhoneSkillEditPage), findsNothing);
  });

  testWidgets('draft editor keeps five-section order, accepts all fields and carries a conflict fingerprint', (
    tester,
  ) async {
    final native = _Native()..drafts['d1'] = _draft();
    final draft = PhoneSkillDraft.fromMap(_draft());
    var handled = 0;
    final opened = await _pump(
      tester,
      PhoneSkillEditPage.draft(draft: draft, onHandled: () => handled++),
      native: native,
    );
    expect(_ids(opened.views), isNot(contains('phone-skill-edit-display')));
    expect(_row(opened.views, 'phone-skill-edit-save')['title'], zh.phoneSkillAccept);
    native.results['skills.accept'] = {'error': 'io', 'detail': 'gone', 'acceptedFingerprint': 'version-a'};
    await _tap(tester, opened.views, 'phone-skill-edit-save');
    expect(_row(opened.views, 'phone-skill-edit-error')['title'], zh.phoneSkillErrorUnavailable);
    expect(tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage)).targetRow, 'phone-skill-edit-error');
    expect(_row(opened.views, 'phone-skill-edit-save')['enabled'], isTrue);
    native.results.remove('skills.accept');
    await _tapNow(tester, opened.views, 'phone-skill-edit-save');
    expect(native.callsOf('skills.accept').last.arguments, {
      'draftId': 'd1',
      'edited': _sections,
      'acceptedFingerprint': 'version-a',
    });
    expect(find.text(zh.phoneSkillAccepted('微信发语音')), findsOneWidget);
    await _settle(tester);
    expect(handled, 1);
  });

  testWidgets('editor save succeeds only for its current connection and listing snapshot', (tester) async {
    final native = _Native();
    final opened = await _pump(tester, PhoneSkillEditPage.skill(skill: PhoneSkill.fromMap(_skill())), native: native);
    await _edit(tester, opened.views, 'phone-skill-edit-section-0', '新起点');
    final old = _actions(tester);
    await _container(tester).read(phoneSkillsProvider.notifier).reload();
    await _settle(tester);
    await old['phone-skill-edit-save']!(true);
    expect(native.callsOf('skills.save'), isEmpty);
    final current = _actions(tester);
    _container(tester).read(_connectionProvider.notifier).state = AsyncData<HostConnection?>(fakeConnection);
    await _settle(tester);
    await current['phone-skill-edit-save']!(true);
    expect(native.callsOf('skills.save'), isEmpty);
  });

  testWidgets('dirty editor asks before leaving and keeps edits when the person stays', (tester) async {
    final opened = await _pump(tester, PhoneSkillEditPage.skill(skill: PhoneSkill.fromMap(_skill())));
    await _edit(tester, opened.views, 'phone-skill-edit-section-0', '未保存内容');
    await opened.views.settingsBack();
    await _settle(tester);
    expect(find.text(zh.botsDiscardTitle), findsOneWidget);
    await tester.tap(find.widgetWithText(TextButton, zh.botsKeepEditing));
    await _settle(tester);
    expect(_row(opened.views, 'phone-skill-edit-section-0')['detail'], '未保存内容');
    await opened.views.settingsBack();
    await tester.tap(find.widgetWithText(FilledButton, zh.botsDiscard));
    await _settle(tester);
    expect(find.byKey(const ValueKey('open-page')), findsOneWidget);
  });

  testWidgets('busy editor refuses duplicate saves and a host round-trip ignores its late result', (tester) async {
    final host = _Host(HostRef.local);
    final native = _Native();
    final opened = await _pump(
      tester,
      PhoneSkillEditPage.skill(skill: PhoneSkill.fromMap(_skill())),
      native: native,
      host: host,
    );
    await _edit(tester, opened.views, 'phone-skill-edit-section-0', '新内容');
    final save = Completer<Map<String, Object?>>();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(phoneMethods, (
      call,
    ) async {
      native.calls.add(call);
      if (call.method == 'skills.save') return save.future;
      if (call.method == 'skills.list') return _listing(native.current);
      if (call.method == 'appInfo') return <String, Object?>{};
      throw MissingPluginException(call.method);
    });
    final old = _actions(tester);
    await _tap(tester, opened.views, 'phone-skill-edit-save');
    expect(_row(opened.views, 'phone-skill-edit-save')['enabled'], isFalse);
    await old['phone-skill-edit-save']!(true);
    expect(native.callsOf('skills.save'), hasLength(1));
    host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    host.switchTo(HostRef.local);
    await _settle(tester);
    save.complete(native.current);
    await _settle(tester);
    expect(find.text(zh.phoneSkillSaved), findsNothing);
    expect(find.byType(PhoneSkillEditPage), findsOneWidget);
  });

  testWidgets('editor keeps a later dialog edit made while its first save is pending', (tester) async {
    final native = _Native();
    final opened = await _pump(tester, PhoneSkillEditPage.skill(skill: PhoneSkill.fromMap(_skill())), native: native);
    await _edit(tester, opened.views, 'phone-skill-edit-section-0', '第一次');
    final write = Completer<Map<String, Object?>>();
    native.save = write.future;
    await _tap(tester, opened.views, 'phone-skill-edit-save');
    await _edit(tester, opened.views, 'phone-skill-edit-section-0', '第二次');
    expect(_row(opened.views, 'phone-skill-edit-save')['enabled'], isFalse);
    expect(native.callsOf('skills.save').single.arguments, {
      'name': _name,
      'sectionEdits': {'entry': '第一次'},
    });
    write.complete(native.current);
    await _settle(tester);
    expect(find.byType(PhoneSkillEditPage), findsOneWidget);
    expect(_row(opened.views, 'phone-skill-edit-section-0')['detail'], '第二次');
    expect(_row(opened.views, 'phone-skill-edit-save')['enabled'], isTrue);
    await _tap(tester, opened.views, 'phone-skill-edit-save');
    expect(native.callsOf('skills.save'), hasLength(2));
    expect(native.callsOf('skills.save').last.arguments, {
      'name': _name,
      'sectionEdits': {'entry': '第二次'},
    });
    expect(find.byType(PhoneSkillEditPage), findsNothing);
  });

  testWidgets('own save readback preserves the open edit but a later unrelated reload retires it', (tester) async {
    final write = Completer<Map<String, Object?>>();
    final native = _Native()..save = write.future;
    final opened = await _pump(tester, PhoneSkillEditPage.skill(skill: PhoneSkill.fromMap(_skill())), native: native);
    await _edit(tester, opened.views, 'phone-skill-edit-section-0', '已提交');
    await _tap(tester, opened.views, 'phone-skill-edit-save');
    await _tap(tester, opened.views, 'phone-skill-edit-section-1');
    await tester.enterText(find.byType(TextField), '新步骤');
    write.complete(native.current);
    await _settle(tester);
    expect(find.byType(AlertDialog), findsOneWidget);
    await tester.tap(find.widgetWithText(FilledButton, zh.commonSave));
    await _settle(tester);
    expect(_row(opened.views, 'phone-skill-edit-section-1')['detail'], '新步骤');
    await _tap(tester, opened.views, 'phone-skill-edit-section-1');
    await tester.enterText(find.byType(TextField), '过期编辑');
    await _container(tester).read(phoneSkillsProvider.notifier).reload();
    await _settle(tester);
    await tester.tap(find.widgetWithText(FilledButton, zh.commonSave));
    await _settle(tester);
    expect(_row(opened.views, 'phone-skill-edit-section-1')['detail'], '新步骤');
    await _tap(tester, opened.views, 'phone-skill-edit-save');
    expect(native.callsOf('skills.save').last.arguments, {
      'name': _name,
      'sectionEdits': {'steps': '新步骤'},
    });
  });

  testWidgets('script renders readable steps, renames the captured parameter and removes after confirmation', (
    tester,
  ) async {
    final native = _Native();
    final opened = await _pump(tester, const PhoneSkillScriptPage(name: _name), native: native);
    expect(
      _row(opened.views, 'phone-skill-script-step-0')['title'],
      '1. ${zh.phoneSkillStepType(zh.phoneSkillTargetAny, '〔query〕')}',
    );
    expect(
      _row(opened.views, 'phone-skill-script-expect-0')['title'],
      zh.phoneSkillStepExpect(zh.phoneSkillConditionExists(zh.phoneSkillQuoted('搜索'))),
    );
    expect(_row(opened.views, 'phone-skill-script-note-text')['title'], zh.phoneSkillScriptNote);
    await _tap(tester, opened.views, 'phone-skill-script-parameter-0');
    await tester.enterText(find.byType(TextField), ' term ');
    await tester.tap(find.widgetWithText(FilledButton, zh.commonSave));
    await _settle(tester);
    expect(native.callsOf('skills.renameScriptParameter').single.arguments, {
      'name': _name,
      'parameter': 'query',
      'newName': 'term',
      'expectedTarget': {
        'label': '搜索词',
        'screen': 'main',
        'apps': ['example.app'],
        'steps': [
          // This step's expectation is displayed, but does not use query.
          {
            'do': 'type',
            'on': {'view_id': 'example:id/query'},
            'text': {'parameter': 'query'},
          },
        ],
      },
    });
    expect(find.text(zh.phoneSkillScriptRenamed), findsOneWidget);
    expect(_row(opened.views, 'phone-skill-script-step-0')['title'], contains('〔term〕'));
    await _tap(tester, opened.views, 'phone-skill-script-remove');
    await tester.tap(find.widgetWithText(TextButton, zh.commonCancel));
    await _settle(tester);
    expect(native.callsOf('skills.removeScript'), isEmpty);
    await _tap(tester, opened.views, 'phone-skill-script-remove');
    await tester.tap(find.widgetWithText(TextButton, zh.phoneSkillScriptRemoveConfirm));
    await _settle(tester);
    expect(native.callsOf('skills.removeScript').single.arguments, {'name': _name});
    expect(native.current.containsKey('script'), isFalse);
    expect(find.text(zh.phoneSkillScriptRemoved), findsOneWidget);
    expect(find.byKey(const ValueKey('open-page')), findsOneWidget);
  });

  testWidgets('script retries failed reads, distinguishes a gone script and ignores a stale host dialog', (
    tester,
  ) async {
    final host = _Host(HostRef.local);
    final native = _Native()..results['skills.get'] = {'error': 'io', 'detail': 'failed'};
    final opened = await _pump(
      tester,
      const PhoneSkillScriptPage(name: _name),
      native: native,
      host: host,
    );
    expect(_row(opened.views, 'phone-skill-script-error')['title'], zh.phoneSkillErrorUnavailable);
    native.results.remove('skills.get');
    await _tap(tester, opened.views, 'phone-skill-script-retry');
    expect(_row(opened.views, 'phone-skill-script-parameter-0')['title'], '〔query〕');
    final old = _actions(tester);
    await _tap(tester, opened.views, 'phone-skill-script-parameter-0');
    host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    host.switchTo(HostRef.local);
    await _settle(tester);
    await tester.enterText(find.byType(TextField), 'old-dialog');
    await tester.tap(find.widgetWithText(FilledButton, zh.commonSave));
    await _settle(tester);
    expect(native.callsOf('skills.renameScriptParameter'), isEmpty);
    await old['phone-skill-script-parameter-0']!(true);
    expect(native.callsOf('skills.renameScriptParameter'), isEmpty);
    native.results['skills.get'] = _skill(script: false);
    _container(tester).invalidate(phoneSkillDetailProvider(_name));
    await _settle(tester);
    expect(_row(opened.views, 'phone-skill-script-gone')['title'], zh.phoneSkillScriptGone);
  });

  testWidgets('script rename stays busy through write and readback and rejects an old row callback', (tester) async {
    final native = _Native();
    final opened = await _pump(tester, const PhoneSkillScriptPage(name: _name), native: native);
    final write = Completer<Map<String, Object?>>();
    final readback = Completer<Map<String, Object?>>();
    native.rename = write.future;
    final old = _actions(tester);
    await _tap(tester, opened.views, 'phone-skill-script-parameter-0');
    await tester.enterText(find.byType(TextField), 'term');
    await tester.tap(find.widgetWithText(FilledButton, zh.commonSave));
    await _settle(tester);
    expect(native.callsOf('skills.renameScriptParameter'), hasLength(1));
    expect(_row(opened.views, 'phone-skill-script-parameter-0')['enabled'], isFalse);
    await old['phone-skill-script-parameter-0']!(true);
    expect(native.callsOf('skills.renameScriptParameter'), hasLength(1));
    final gets = native.callsOf('skills.get').length;
    native.getSkill = readback.future;
    write.complete(native.current);
    await _settle(tester);
    expect(native.callsOf('skills.get').length, greaterThan(gets));
    final duringReadback = _actions(tester);
    expect(duringReadback.containsKey('phone-skill-script-parameter-0'), isFalse);
    expect(duringReadback.containsKey('phone-skill-script-remove'), isFalse);
    await old['phone-skill-script-remove']!(true);
    expect(find.byType(AlertDialog), findsNothing);
    readback.complete(native.current);
    await _settle(tester);
    expect(_row(opened.views, 'phone-skill-script-parameter-0')['title'], '〔term〕');
    expect(_row(opened.views, 'phone-skill-script-parameter-0')['enabled'], isTrue);
    expect(native.callsOf('skills.renameScriptParameter'), hasLength(1));
    expect(native.callsOf('skills.removeScript'), isEmpty);
  });

  testWidgets('script rename and removal failures keep their original error text and allow retry', (tester) async {
    final native = _Native();
    final opened = await _pump(tester, const PhoneSkillScriptPage(name: _name), native: native);
    native.rename = Future.value({'error': 'invalid', 'detail': 'bad name'});
    await _tap(tester, opened.views, 'phone-skill-script-parameter-0');
    await tester.enterText(find.byType(TextField), 'bad');
    await tester.tap(find.widgetWithText(FilledButton, zh.commonSave));
    await _settle(tester);
    expect(find.text(zh.phoneSkillErrorInvalid), findsOneWidget);
    expect(_row(opened.views, 'phone-skill-script-parameter-0')['enabled'], isTrue);
    native.remove = Future.value({'error': 'io', 'detail': 'failed'});
    await _tap(tester, opened.views, 'phone-skill-script-remove');
    await tester.tap(find.widgetWithText(TextButton, zh.phoneSkillScriptRemoveConfirm));
    await _settle(tester);
    expect(find.text(zh.phoneSkillErrorUnavailable), findsOneWidget);
    expect(find.byType(PhoneSkillScriptPage), findsOneWidget);
    expect(_row(opened.views, 'phone-skill-script-remove')['enabled'], isTrue);
    native.remove = null;
    await _tap(tester, opened.views, 'phone-skill-script-remove');
    await tester.tap(find.widgetWithText(TextButton, zh.phoneSkillScriptRemoveConfirm));
    await _settle(tester);
    expect(native.callsOf('skills.removeScript'), hasLength(2));
    expect(find.byKey(const ValueKey('open-page')), findsOneWidget);
  });

  for (final (label, page) in [
    ('detail', const PhoneSkillDetailPage(name: _name)),
    ('editor', PhoneSkillEditPage.skill(skill: PhoneSkill.fromMap(_skill()))),
    ('script', const PhoneSkillScriptPage(name: _name)),
  ]) {
    testWidgets('$label native failure retries in place and cancel returns to the previous route', (tester) async {
      final opened = await _pump(tester, page, failNative: true);
      expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
      expect(find.byKey(const ValueKey('native-settings-page-retry')), findsOneWidget);
      opened.views.failSettings = false;
      await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
      await _settle(tester);
      expect(find.byKey(const ValueKey('native-settings-page-error')), findsNothing);
      expect(opened.views.settingsRows, isNotEmpty);
      expect(find.byType(NativeSettingsPage), findsOneWidget);
      // Cancel belongs to the failed surface, not the recovered native view.
      await _pump(tester, page, failNative: true);
      expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
      await tester.tap(find.widgetWithText(TextButton, zh.commonCancel));
      await _settle(tester);
      expect(find.byKey(const ValueKey('open-page')), findsOneWidget);
    });
  }

  testWidgets('non-Android keeps all three original Flutter pages and keys', (tester) async {
    await _pump(tester, const PhoneSkillDetailPage(name: _name), os: 'linux');
    expect(find.byType(NativeSettingsPage), findsNothing);
    expect(find.byKey(const ValueKey('phone-skill-edit')), findsOneWidget);
    await _pump(tester, PhoneSkillEditPage.skill(skill: PhoneSkill.fromMap(_skill())), os: 'linux');
    expect(find.byType(NativeSettingsPage), findsNothing);
    expect(find.byKey(const ValueKey('phone-skill-save')), findsOneWidget);
    await _pump(tester, const PhoneSkillScriptPage(name: _name), os: 'linux');
    expect(find.byType(NativeSettingsPage), findsNothing);
    expect(find.byKey(const ValueKey('phone-skill-script-remove')), findsOneWidget);
  });
}

List<String> _ids(NativePageViews views) => [for (final row in views.settingsRows) row['id'] as String];
