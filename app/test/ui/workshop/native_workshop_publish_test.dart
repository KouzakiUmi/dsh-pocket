// Android publish navigation keeps the real workshop controllers and fakes.
// Native settings rows are driven through their actual platform channel; the
// complex form/source/disclosure/sign-in/review/recovery flows stay Flutter.
import 'dart:async';
import 'dart:typed_data';

import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/workshop_account_state.dart';
import 'package:dsh_app/state/workshop_auth_state.dart';
import 'package:dsh_app/state/workshop_dependencies.dart';
import 'package:dsh_app/state/workshop_preferences.dart';
import 'package:dsh_app/state/workshop_publish_sources.dart';
import 'package:dsh_app/state/workshop_publish_state.dart';
import 'package:dsh_app/ui/common/discard_guard.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_app/ui/workshop/native_workshop_publish_page.dart';
import 'package:dsh_app/ui/workshop/workshop_auto_cover.dart';
import 'package:dsh_app/ui/workshop/workshop_publish_form.dart';
import 'package:dsh_app/ui/workshop/workshop_publish_page.dart';
import 'package:dsh_app/ui/workshop/workshop_publish_preview.dart';
import 'package:dsh_app/workshop/workshop_models.dart';
import 'package:dsh_app/workshop/workshop_preview.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/legacy.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';

import '../../shell/golden_harness.dart' show goldenApp;
import '../../state/workshop_auth_test_support.dart';
import '../../state/workshop_publish_test_support.dart';
import '../../support/native_page_views.dart';
import '../../workshop/support.dart' show workshopCaps, workshopPng;

class _World {
  _World({WorkshopAccountState? account, this.recovery}) : account = account ?? authSignedIn() {
    accountController = AuthAccountController(this.account);
  }

  final events = <String>[];
  final WorkshopAccountState account;
  late final AuthAccountController accountController;
  final WorkshopPendingAbandonRange? recovery;
  late final PublishPreferences preferences = recovery == null
      ? PublishPreferences(events)
      : _RecoveryPreferences(events, recovery!);
  _RecoveryPreferences get journal => preferences as _RecoveryPreferences;
  Future<Uint8List?> Function()? pickCover;
  ValueChanged<Uint8List?>? finishAutoCover;
  bool generateCover = false;
  late final client = PublishClient(events);
  late final drafts = PublishDrafts(events);
  List<WorkshopPublishSource> sources = [publishSource];
  Future<WorkshopPublishSources> Function()? loadSources;
  Map<String, WorkshopException> issues = {};
  WorkshopPublishController Function()? publisher;
  int ids = 0;

  void capabilities({bool uploads = true, bool companion = true, List<String>? previews}) =>
      client.value = WorkshopCapabilities.fromJson({
        ...workshopCaps(uploads: uploads, companion: companion, account: authAccount.toString()),
        'kinds': ['pet', 'companion', 'theme'],
        if (previews != null)
          'preview': {
            'schema': 1,
            'format': 'png',
            'maxWidth': workshopPreviewSide,
            'maxHeight': workshopPreviewSide,
            'maxPixels': workshopPreviewPixels,
            'maxBytes': workshopPreviewBytes,
            'sources': previews,
          },
      });

  List<Override> get overrides => [
    workshopAccountProvider.overrideWith(() => accountController),
    workshopClientProvider.overrideWith((ref) async => client),
    workshopPreferencesProvider.overrideWithValue(preferences),
    workshopPrepareDraftProvider.overrideWithValue(drafts.prepare),
    workshopRestoreDraftProvider.overrideWithValue(drafts.restore),
    workshopRequestIdProvider.overrideWithValue(() => (++ids).toRadixString(16).padLeft(32, '0')),
    workshopSourcesLoaderProvider.overrideWithValue(
      loadSources ?? (() async => WorkshopPublishSources(values: sources, issues: issues)),
    ),
    workshopAutoCoverBuilderProvider.overrideWithValue((source, onResult) {
      if (generateCover) {
        finishAutoCover = onResult;
      } else {
        WidgetsBinding.instance.addPostFrameCallback((_) => onResult(null));
      }
      return const SizedBox.shrink();
    }),
    workshopCoverPickerProvider.overrideWithValue(() async => pickCover == null ? null : await pickCover!()),
    if (publisher case final publisher?) workshopPublishProvider.overrideWith(publisher),
  ];
}

class _RecoverySnapshot implements WorkshopPendingRecoverySnapshot {
  const _RecoverySnapshot(this.scope, this.range);
  final String scope;
  @override
  final WorkshopPendingAbandonRange range;
}

class _RecoveryPreferences extends PublishPreferences implements WorkshopPendingRecoveryStore {
  _RecoveryPreferences(super.events, this.range);
  final WorkshopPendingAbandonRange range;
  final abandoned = <WorkshopPendingRecoverySnapshot>[];
  Future<void> Function()? abandoning;

  @override
  Future<WorkshopPendingRecoverySnapshot> pendingRecovery(String scope) async => _RecoverySnapshot(scope, range);

  @override
  Future<void> abandonPendingRecovery(WorkshopPendingRecoverySnapshot snapshot) async {
    if (abandoning != null) await abandoning!();
    abandoned.add(snapshot);
    if (range == WorkshopPendingAbandonRange.allLocalAccounts) {
      pending.clear();
    } else {
      pending.remove((snapshot as _RecoverySnapshot).scope);
    }
    reading = null;
    clearing = null;
  }
}

class _Host extends ActiveHostController {
  _Host(this.host);
  HostRef host;
  @override
  HostRef build() => host;
  void switchTo(HostRef next) => state = next;
}

final _connectionState = StateProvider<AsyncValue<HostConnection?>>((ref) => const AsyncData(null));

class _Opener extends StatelessWidget {
  const _Opener({this.onReturn});
  final ValueChanged<bool?>? onReturn;
  @override
  Widget build(BuildContext context) => Scaffold(
    body: Center(
      child: TextButton(
        onPressed: () async {
          final openMine = await WorkshopPublishPage.open(context);
          onReturn?.call(openMine);
        },
        child: const Text('open'),
      ),
    ),
  );
}

Future<void> _settle(WidgetTester tester, [int frames = 8]) async {
  for (var i = 0; i < frames; i++) {
    await tester.pump(const Duration(milliseconds: 100));
  }
}

Future<({NativePageViews views, _Host host, ProviderContainer container})> _open(
  WidgetTester tester,
  _World world, {
  String os = 'android',
  bool failNative = false,
  ValueChanged<bool?>? onReturn,
}) async {
  final views = NativePageViews(tester)..failSettings = failNative;
  final host = _Host(HostRef.local);
  tester.view.devicePixelRatio = 1;
  tester.view.physicalSize = const Size(390, 1800);
  addTearDown(tester.view.reset);
  await tester.pumpWidget(
    goldenApp(
      home: _Opener(onReturn: onReturn),
      brightness: Brightness.light,
      overrides: [
        operatingSystemProvider.overrideWithValue(os),
        activeHostProvider.overrideWith(() => host),
        activeConnectionProvider.overrideWith((ref) => ref.watch(_connectionState)),
        _connectionState.overrideWith((ref) => const AsyncData(null)),
        ...world.overrides,
      ],
    ),
  );
  await tester.tap(find.text('open'));
  await _settle(tester);
  final container = ProviderScope.containerOf(tester.element(find.byType(WorkshopPublishPage)), listen: false);
  return (views: views, host: host, container: container);
}

Map<String, Object?> _row(NativePageViews views, String id) => views.settingsRow(id);

Future<void> _tap(WidgetTester tester, NativePageViews views, String id, [Object? value = true]) async {
  await views.settingsTap(id, value: value);
  await _settle(tester);
}

Finder _field(String name) => find.byKey(ValueKey('workshop-publish-$name'));

Future<void> _tapVisible(WidgetTester tester, Finder finder) async {
  await tester.ensureVisible(finder);
  await tester.pump();
  await tester.tap(finder);
  await _settle(tester);
}

Future<void> _pickCat(WidgetTester tester, NativePageViews views) async {
  await _tap(tester, views, 'workshop-action-sources');
  await _tapVisible(tester, find.text('Cat'));
  expect(_row(views, 'workshop-step-form')['title'], 'Cat');
}

Future<void> _fillForm(WidgetTester tester) async {
  await tester.enterText(_field('title-zh'), '小猫');
  await tester.enterText(_field('id'), 'cat');
  await tester.enterText(_field('author'), 'Author');
  await tester.enterText(_field('source'), 'https://source.example/cat');
  await tester.pump();
  await _tapVisible(tester, find.text('CC0-1.0'));
}

Future<void> _toReview(WidgetTester tester, NativePageViews views) async {
  await _pickCat(tester, views);
  await _tap(tester, views, 'workshop-action-form');
  expect(find.byType(WorkshopPublishForm), findsOneWidget);
  await _fillForm(tester);
  await tester.tap(find.text('下一步'));
  await _settle(tester);
  expect(find.byType(WorkshopPublishForm), findsNothing);
  expect(_row(views, 'workshop-action-submit')['title'], '投稿');
  expect(_row(views, 'workshop-action-rights')['value'], false);
}

Future<void> _toUnknown(WidgetTester tester, _World world, NativePageViews views) async {
  world.client.creating = (_) async => throw const WorkshopException('workshop_timeout', resultUnknown: true);
  await _toReview(tester, views);
  await _tap(tester, views, 'workshop-action-submit');
  expect(_row(views, 'workshop-step-unfinished')['title'], '不确定有没有交上去');
}

void _expectStableIds(NativePageViews views) {
  expect(views.settingsRows.map((row) => row['id']), everyElement(startsWith('workshop-')));
  final model = views.settings.toString();
  expect(model, isNot(contains('private-test-exports')));
  expect(model, isNot(contains('TEST_ONLY_KEY')));
  expect(model, isNot(contains('requestId')));
}

void main() {
  testWidgets('Android dispatches to native rows; non-Android keeps the Flutter page', (tester) async {
    final world = _World();
    final result = await _open(tester, world);
    expect(find.byType(NativeWorkshopPublishPage), findsOneWidget);
    expect(find.byType(NativeSettingsPage), findsOneWidget);
    expect(find.byType(WorkshopPublishForm), findsNothing);
    expect(result.views.settings!['title'], '投稿');
    expect(_row(result.views, 'workshop-step-sources')['title'], '选一个要投稿的');
    _expectStableIds(result.views);

    await tester.pumpWidget(const SizedBox.shrink());
    final other = await _open(tester, _World(), os: 'ohos');
    expect(find.byType(NativeWorkshopPublishPage), findsNothing);
    expect(find.byType(NativeSettingsPage), findsNothing);
    expect(find.text('Cat'), findsOneWidget);
    expect(other.views.settings, isNull);
  });

  testWidgets('loading, unreachable retry, closed and profile keep their original gates', (tester) async {
    final gate = Completer<WorkshopCapabilities>();
    final world = _World()..client.readCapabilities = () => gate.future;
    final loading = await _open(tester, world);
    expect(_row(loading.views, 'workshop-step-loading')['kind'], 'info');
    gate.complete(world.client.value);
    await _settle(tester);
    expect(_row(loading.views, 'workshop-step-sources')['title'], '选一个要投稿的');

    await tester.pumpWidget(const SizedBox.shrink());
    final broken = _World()..client.readCapabilities = () async => throw const WorkshopException('workshop_network');
    final unreachable = await _open(tester, broken);
    expect(_row(unreachable.views, 'workshop-step-unreachable')['detail'], '网络不通，稍后再试。');
    broken.client.readCapabilities = null;
    await _tap(tester, unreachable.views, 'workshop-action-retry');
    expect(_row(unreachable.views, 'workshop-step-sources')['title'], '选一个要投稿的');

    await tester.pumpWidget(const SizedBox.shrink());
    final closed = _World(account: authSignedOut)..capabilities(uploads: false);
    final closedResult = await _open(tester, closed);
    expect(_row(closedResult.views, 'workshop-step-closed')['title'], '工坊暂时不接收投稿');
    expect(closedResult.views.settingsRows.any((row) => row['id'] == 'workshop-action-sign-in'), isFalse);

    await tester.pumpWidget(const SizedBox.shrink());
    final profileWorld = _World(account: authSignedIn(userId: null));
    final profile = await _open(tester, profileWorld);
    expect(_row(profile.views, 'workshop-step-profile')['title'], '还没读到 GitHub 账号资料');
    expect(profile.container.read(workshopPublishProvider).pendingChecked, isFalse);
    await _tap(tester, profile.views, 'workshop-action-profile-retry');
    expect(profileWorld.client.capabilityReads, 2);
  });

  testWidgets('sign-in opens the original sheet and disclosure accepts the exact offer', (tester) async {
    final signedOut = _World(account: authSignedOut);
    final first = await _open(tester, signedOut);
    expect(_row(first.views, 'workshop-step-sign-in')['title'], '先登录 GitHub 账号');
    await _tap(tester, first.views, 'workshop-action-sign-in');
    expect(find.text('TEST-CODE'), findsOneWidget);
    await tester.pumpWidget(const SizedBox.shrink());

    final world = _World()..preferences.accepted.clear();
    final second = await _open(tester, world);
    expect(_row(second.views, 'workshop-step-disclosure')['title'], '让工坊核对你的 GitHub 身份');
    expect(world.preferences.reads, 0);
    await _tap(tester, second.views, 'workshop-action-disclosure');
    expect(find.text(authWorker.host), findsOneWidget);
    expect(find.text(authAccount.host), findsOneWidget);
    await tester.tap(find.text('同意并继续'));
    await _settle(tester);
    expect(world.preferences.writes, 1);
    expect(world.events, ['read-pending']);
    expect(_row(second.views, 'workshop-step-sources')['title'], '选一个要投稿的');
  });

  testWidgets('a failed pending check is asked once and retries without starting a submission', (tester) async {
    final world = _World()..preferences.reading = (_) async => throw const WorkshopException('workshop_preferences');
    final result = await _open(tester, world);
    expect(_row(result.views, 'workshop-step-check-failed')['detail'], '为防止重复投稿，需先读出上次记录才能继续。');
    expect(world.preferences.reads, 1);
    world.preferences.reading = null;
    await _tap(tester, result.views, 'workshop-action-check-retry');
    expect(world.preferences.reads, 2);
    expect(_row(result.views, 'workshop-step-sources')['title'], '选一个要投稿的');
    expect(world.client.creates, isEmpty);
  });

  testWidgets('a disclosure accepted during refresh is refused and the current offer is shown again', (tester) async {
    final world = _World()..preferences.accepted.clear();
    final result = await _open(tester, world);
    final gate = Completer<WorkshopCapabilities>();
    world.client.readCapabilities = () => gate.future;
    final refresh = result.container.read(workshopAccessProvider.notifier).refresh();
    await tester.pump();
    await _tap(tester, result.views, 'workshop-action-disclosure');
    await tester.tap(find.text('同意并继续'));
    await _settle(tester);
    expect(world.preferences.writes, 0);
    expect(_row(result.views, 'workshop-disclosure-stale')['title'], '地址刚刚有变化，请按现在显示的重新确认。');
    gate.complete(world.client.value);
    await refresh;
    await _settle(tester);
    await _tap(tester, result.views, 'workshop-action-disclosure');
    await tester.tap(find.text('同意并继续'));
    await _settle(tester);
    expect(world.preferences.writes, 1);
  });

  testWidgets('source, Flutter form, native review and rights use the same controller', (tester) async {
    final world = _World();
    final result = await _open(tester, world);
    await _toReview(tester, result.views);
    expect(result.container.read(workshopPublishProvider).preparedMetadata?.id, 'cat');
    expect(world.client.creates, isEmpty);
    await _tap(tester, result.views, 'workshop-action-rights', true);
    expect(result.container.read(workshopPublishProvider).input.rightsConfirmed, isTrue);
    await _tap(tester, result.views, 'workshop-action-edit');
    await _tap(tester, result.views, 'workshop-action-form');
    await tester.tap(find.text('下一步'));
    await _settle(tester);
    expect(find.byType(WorkshopPublishForm), findsNothing);
    expect(_row(result.views, 'workshop-action-submit')['title'], '投稿');
    await _tap(tester, result.views, 'workshop-action-review');
    expect(find.text('小猫'), findsOneWidget);
    expect(find.byKey(const ValueKey('workshop-publish-rights')), findsOneWidget);
  });

  testWidgets('send is busy once, succeeds, and back to mine returns true', (tester) async {
    final world = _World();
    final gate = Completer<WorkshopSubmission>();
    world.client.creating = (_) => gate.future;
    bool? returned;
    final result = await _open(tester, world, onReturn: (value) => returned = value);
    await _toReview(tester, result.views);
    await _tap(tester, result.views, 'workshop-action-rights', true);
    final oldSubmit = tester
        .widget<NativeSettingsPage>(find.byType(NativeSettingsPage))
        .data
        .actions['workshop-action-submit']!;
    await _tap(tester, result.views, 'workshop-action-submit');
    expect(_row(result.views, 'workshop-step-sending')['kind'], 'info');
    await oldSubmit(true);
    await _settle(tester);
    expect(world.client.creates, hasLength(1));
    final metadata = world.client.creates.single.metadata;
    gate.complete(publishResult(metadata, status: WorkshopSubmissionStatus.pending));
    await _settle(tester);
    expect(_row(result.views, 'workshop-step-result')['title'], '已交给工坊，等待审核');
    await _tap(tester, result.views, 'workshop-action-back-mine');
    expect(returned, isTrue);
    expect(find.byType(WorkshopPublishPage), findsNothing);
    await tester.tap(find.text('open'));
    await _settle(tester);
    expect(_row(result.views, 'workshop-step-sources')['title'], '选一个要投稿的');
    expect(world.client.creates, hasLength(1));
  });

  testWidgets('unknown and failed submissions only recheck the same request id', (tester) async {
    final world = _World();
    final result = await _open(tester, world);
    await _toUnknown(tester, world, result.views);
    final request = world.client.creates.single.requestId;
    expect(_row(result.views, 'workshop-action-resume')['title'], '查看结果');
    world.client.creating = null;
    await _tap(tester, result.views, 'workshop-action-resume');
    expect(world.client.creates, hasLength(2));
    expect(world.client.creates.last.requestId, request);
    expect(_row(result.views, 'workshop-step-result')['title'], '已交给工坊，等待审核');

    await tester.pumpWidget(const SizedBox.shrink());
    final failedWorld = _World();
    failedWorld.client.creating = (_) async => throw const WorkshopException('workshop_network');
    final failed = await _open(tester, failedWorld);
    await _toReview(tester, failed.views);
    await _tap(tester, failed.views, 'workshop-action-rights', true);
    await _tap(tester, failed.views, 'workshop-action-submit');
    final first = failedWorld.client.creates.single.requestId;
    expect(_row(failed.views, 'workshop-step-unfinished')['title'], '有一份投稿还没结束');
    failedWorld.client.creating = null;
    await _tap(tester, failed.views, 'workshop-action-resume');
    expect(failedWorld.client.creates.last.requestId, first);
  });

  testWidgets('an unsent record can be edited and rights can be restored before continuing', (tester) async {
    final world = _World();
    world.preferences.saving = (_, _) async => throw const WorkshopException('workshop_preferences');
    final result = await _open(tester, world);
    await _toReview(tester, result.views);
    await _tap(tester, result.views, 'workshop-action-rights', true);
    await _tap(tester, result.views, 'workshop-action-submit');
    expect(_row(result.views, 'workshop-action-edit-unsent')['title'], '回去修改');
    expect(world.client.creates, isEmpty);
    await _tap(tester, result.views, 'workshop-action-edit-unsent');
    expect(_row(result.views, 'workshop-step-form')['title'], 'Cat');

    await _tap(tester, result.views, 'workshop-action-form');
    await tester.tap(find.text('下一步'));
    await _settle(tester);
    expect(_row(result.views, 'workshop-action-rights')['value'], false);
    await _tap(tester, result.views, 'workshop-action-rights', true);
    expect(result.container.read(workshopPublishProvider).input.rightsConfirmed, isTrue);
  });

  testWidgets('rejected result can start again with the old details carried into a new form', (tester) async {
    final world = _World();
    world.client.creating = (call) async => publishResult(call.metadata, status: WorkshopSubmissionStatus.rejected);
    final result = await _open(tester, world);
    await _toReview(tester, result.views);
    await _tap(tester, result.views, 'workshop-action-rights', true);
    await _tap(tester, result.views, 'workshop-action-submit');
    expect(_row(result.views, 'workshop-step-result')['title'], '这份投稿没有通过审核');
    expect(_row(result.views, 'workshop-action-send-again')['title'], '重新投稿');
    await _tap(tester, result.views, 'workshop-action-send-again');
    expect(_row(result.views, 'workshop-step-form')['title'], 'Cat');
    expect(result.container.read(workshopPublishProvider).input.rightsConfirmed, isFalse);
    await _tap(tester, result.views, 'workshop-action-form');
    expect(tester.widget<TextField>(_field('title-zh')).controller!.text, '小猫');
    expect(tester.widget<TextField>(_field('id')).controller!.text, 'cat');
  });

  testWidgets('a confirmed result keeps cleanup retry separate and sends nothing', (tester) async {
    final world = _World();
    world.drafts.cleanup = (_) async => throw const WorkshopException('workshop_draft_cleanup');
    final result = await _open(tester, world);
    await _toReview(tester, result.views);
    await _tap(tester, result.views, 'workshop-action-rights', true);
    await _tap(tester, result.views, 'workshop-action-submit');
    expect(_row(result.views, 'workshop-step-result')['title'], '已交给工坊，等待审核');
    expect(_row(result.views, 'workshop-result-cleanup-error')['title'], '本机临时文件未能清理。');
    world.drafts.cleanup = null;
    await _tap(tester, result.views, 'workshop-action-cleanup');
    expect(result.views.settingsRows.any((row) => row['id'] == 'workshop-result-cleanup-error'), isFalse);
    expect(world.client.creates, hasLength(1));
  });

  testWidgets('a blocked local finish retries the known result without another create', (tester) async {
    final world = _World();
    world.preferences.clearing = (_, _) async => throw const WorkshopException('workshop_preferences');
    final result = await _open(tester, world);
    await _toReview(tester, result.views);
    await _tap(tester, result.views, 'workshop-action-rights', true);
    await _tap(tester, result.views, 'workshop-action-submit');
    expect(_row(result.views, 'workshop-result-record-error')['title'], '结果已经确认，但本机的投稿记录没能清掉。');
    expect(result.container.read(workshopPublishProvider).hasPending, isTrue);
    world.preferences.clearing = null;
    await _tap(tester, result.views, 'workshop-action-clear-record');
    expect(result.container.read(workshopPublishProvider).hasPending, isFalse);
    expect(result.views.settingsRows.any((row) => row['id'] == 'workshop-result-record-error'), isFalse);
    expect(world.client.creates, hasLength(1));
  });

  testWidgets('letting go asks first, removes only the local record and never claims cancellation', (tester) async {
    final world = _World(recovery: WorkshopPendingAbandonRange.currentAccount);
    final result = await _open(tester, world);
    await _toUnknown(tester, world, result.views);
    await _tap(tester, result.views, 'workshop-action-let-go');
    expect(find.byType(AlertDialog), findsOneWidget);
    expect(find.textContaining('工坊不会收到取消'), findsOneWidget);
    await tester.tap(find.text('放下记录'));
    await _settle(tester);
    expect(world.journal.abandoned, hasLength(1));
    expect(result.container.read(workshopPublishProvider).hasPending, isFalse);
    expect(_row(result.views, 'workshop-step-form')['title'], 'Cat');
    expect(result.views.settings.toString(), isNot(contains('已取消')));
    expect(world.client.creates, hasLength(1));
  });

  testWidgets('the Flutter form keeps DiscardGuard and auto-cover late results are ignored', (tester) async {
    final world = _World()
      ..capabilities(previews: ['pet-idle'])
      ..generateCover = true;
    final result = await _open(tester, world);
    await _pickCat(tester, result.views);
    expect(find.byType(DiscardGuard), findsNothing);
    final staleCover = world.finishAutoCover!;
    await _tap(tester, result.views, 'workshop-action-form');
    await tester.enterText(_field('author'), 'Someone');
    await tester.pump();
    expect(find.byType(DiscardGuard), findsOneWidget);
    await tester.tap(find.byTooltip('返回'));
    await _settle(tester);
    expect(find.text('放弃修改？'), findsOneWidget);
    await tester.tap(find.text('继续编辑'));
    await _settle(tester);
    expect(find.byType(WorkshopPublishForm), findsOneWidget);

    await tester.tap(find.byTooltip('返回'));
    await _settle(tester);
    await tester.tap(find.text('放弃'));
    await _settle(tester);
    staleCover(workshopPng);
    await _settle(tester);
    expect(_row(result.views, 'workshop-cover-generating'), isNotNull);
  });

  testWidgets('an accepted auto-cover updates the open Flutter form and native summary', (tester) async {
    final world = _World()
      ..capabilities(previews: ['pet-idle'])
      ..generateCover = true;
    final result = await _open(tester, world);
    await _pickCat(tester, result.views);
    await _tap(tester, result.views, 'workshop-action-form');
    expect(tester.widget<WorkshopPublishForm>(find.byType(WorkshopPublishForm)).generatingCover, isTrue);
    world.finishAutoCover!(workshopPng);
    await _settle(tester);
    final form = tester.widget<WorkshopPublishForm>(find.byType(WorkshopPublishForm));
    expect(form.generatingCover, isFalse);
    expect(form.cover?.bytes, isNotNull);
    expect(result.views.settingsRows.any((row) => row['id'] == 'workshop-cover-generating'), isFalse);
  });

  testWidgets('host and connection A-B-A retire old row callbacks and native channels', (tester) async {
    final world = _World();
    final result = await _open(tester, world);
    final oldAction = tester
        .widget<NativeSettingsPage>(find.byType(NativeSettingsPage))
        .data
        .actions['workshop-action-sources']!;
    final oldChannel = result.views.settingsChannel!;
    final oldEpoch = result.views.settings!['viewEpoch'] as int;
    result.host.switchTo(const HostRef.ssh('b'));
    await _settle(tester);
    result.host.switchTo(HostRef.local);
    await _settle(tester);
    await oldAction(true);
    expect(find.text('Cat'), findsNothing);
    await _tap(tester, result.views, 'workshop-action-sources');
    expect(find.text('Cat'), findsOneWidget);
    Navigator.of(tester.element(find.text('Cat'))).pop();
    await _settle(tester);

    final connection = result.container.read(_connectionState.notifier);
    connection.state = const AsyncLoading();
    await _settle(tester);
    connection.state = const AsyncData(null);
    await _settle(tester);
    await result.views.settingsTap('workshop-action-sources', channel: oldChannel, epoch: oldEpoch);
    expect(find.text('Cat'), findsNothing);
    await _tap(tester, result.views, 'workshop-action-sources');
    expect(find.text('Cat'), findsOneWidget);
  });

  testWidgets('an account session change closes the old form and resets its source and draft', (tester) async {
    final world = _World();
    final result = await _open(tester, world);
    await _pickCat(tester, result.views);
    await _tap(tester, result.views, 'workshop-action-form');
    await tester.enterText(_field('author'), 'Old account draft');
    world.accountController.emit(authSignedIn(userId: 43));
    await _settle(tester);
    expect(find.byType(WorkshopPublishForm), findsNothing);
    expect(result.container.read(workshopPublishProvider).source, isNull);
    expect(_row(result.views, 'workshop-step-sources')['title'], '选一个要投稿的');
  });

  testWidgets('an old request completing after an account switch cannot update or pop the new page', (tester) async {
    final world = _World();
    final gate = Completer<WorkshopSubmission>();
    world.client.creating = (_) => gate.future;
    final result = await _open(tester, world);
    await _toReview(tester, result.views);
    await _tap(tester, result.views, 'workshop-action-rights', true);
    await _tap(tester, result.views, 'workshop-action-submit');
    final navigator = Navigator.of(tester.element(find.byType(WorkshopPublishPage)));
    unawaited(navigator.push(MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('new route')))));
    await _settle(tester);
    world.accountController.emit(authSignedIn(userId: 43));
    await _settle(tester);
    gate.complete(publishResult(world.client.creates.single.metadata, status: WorkshopSubmissionStatus.pending));
    await _settle(tester);
    expect(find.text('new route'), findsOneWidget);
    Navigator.of(tester.element(find.text('new route'))).pop();
    await _settle(tester);
    expect(find.byType(WorkshopPublishPage), findsOneWidget);
    expect(result.container.read(workshopPublishProvider).result, isNull);
    expect(result.views.settingsRows.any((row) => row['id'] == 'workshop-step-result'), isFalse);
    expect(world.client.creates, hasLength(1));
  });

  testWidgets('native render failure retries in place or cancels with the original return semantics', (tester) async {
    final world = _World();
    final failed = await _open(tester, world, failNative: true);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    expect(find.byType(WorkshopPublishForm), findsNothing);
    failed.views.failSettings = false;
    await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
    await _settle(tester);
    expect(failed.views.settings!['title'], '投稿');

    await tester.pumpWidget(const SizedBox.shrink());
    bool? returned;
    final cancelled = await _open(tester, _World(), failNative: true, onReturn: (value) => returned = value);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    await tester.tap(find.text('取消'));
    await _settle(tester);
    expect(find.byType(WorkshopPublishPage), findsNothing);
    expect(returned, isNull);
    expect(cancelled.views.settings, isNull);
  });
}
