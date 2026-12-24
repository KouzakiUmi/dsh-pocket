// Android import-report regressions through the real native settings channel.
// Dart owns the report snapshot, checks, invalidation and stale-result fences.
import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/read_list_identity.dart';
import 'package:dsh_app/tavern/tavern_preview.dart';
import 'package:dsh_app/tavern/tavern_provider.dart';
import 'package:dsh_app/ui/bots/bot_format.dart' show shortTime;
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_app/ui/tavern/native_tavern_report_page.dart';
import 'package:dsh_app/ui/tavern/tavern_report_page.dart';
import 'package:dsh_app/ui/theme/app_icons.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:dsh_tavern/dsh_tavern.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/legacy.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../engine_settings/support.dart' as engine;
import '../shell/golden_harness.dart' show goldenApp;
import '../support/native_page_views.dart';
import 'tavern_report_test.dart' show ReportedTavern, reportFixture;

const _asset = 'sample-innkeeper';
const _page = TavernImportReportPage(kind: TavernImportKind.character, assetId: _asset, name: '林晚');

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
    body: TextButton(
      onPressed: () async {
        returned = false;
        await Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => widget.page));
        if (mounted) setState(() => returned = true);
      },
      child: const Text('open-page'),
    ),
  );
}

class _GatedRead extends ReportedTavern {
  _GatedRead() : super();

  final gate = Completer<TavernImportReport?>();

  @override
  Future<TavernImportReport?> readImportReport(TavernImportKind kind, String assetId) => gate.future;
}

class _ReadFailing extends ReportedTavern {
  _ReadFailing() : super(filed: reportFixture());

  bool fail = true;
  var reads = 0;

  @override
  Future<TavernImportReport?> readImportReport(TavernImportKind kind, String assetId) async {
    reads++;
    if (fail) throw StateError('report read failed');
    return super.readImportReport(kind, assetId);
  }
}

class _Gated extends ReportedTavern {
  _Gated({super.filed});

  final calls = <(TavernImportKind, String)>[];
  final pending = <Completer<TavernImportReport>>[];

  @override
  Future<TavernImportReport> recheckImport(TavernImportKind kind, String assetId) {
    checks++;
    calls.add((kind, assetId));
    final gate = Completer<TavernImportReport>();
    pending.add(gate);
    return gate.future.then((report) {
      filed = report;
      return report;
    });
  }
}

class _CheckFailing extends ReportedTavern {
  _CheckFailing({super.filed});

  bool fail = true;

  @override
  Future<TavernImportReport> recheckImport(TavernImportKind kind, String assetId) {
    if (fail) {
      checks++;
      return Future.error(StateError('check failed'));
    }
    return super.recheckImport(kind, assetId);
  }
}

class _Assets extends PreviewTavern {
  _Assets(this.reports) : super(tick: Duration.zero);

  final Map<(TavernImportKind, String), TavernImportReport?> reports;
  final reads = <(TavernImportKind, String)>[];
  final pending = <({TavernImportKind kind, String assetId, Completer<TavernImportReport> gate})>[];
  var checks = 0;

  @override
  Future<TavernImportReport?> readImportReport(TavernImportKind kind, String assetId) async {
    reads.add((kind, assetId));
    return reports[(kind, assetId)];
  }

  @override
  Future<TavernImportReport> recheckImport(TavernImportKind kind, String assetId) {
    checks++;
    final gate = Completer<TavernImportReport>();
    pending.add((kind: kind, assetId: assetId, gate: gate));
    return gate.future;
  }
}

typedef _Pumped = ({NativePageViews views, _Host host});

Future<void> _settle(WidgetTester tester, [int frames = 8]) async {
  for (var i = 0; i < frames; i++) {
    await tester.pump(const Duration(milliseconds: 100));
  }
}

Future<_Pumped> _pump(
  WidgetTester tester, {
  required Widget page,
  PreviewTavern? tavern,
  String os = 'android',
  bool pushRoute = false,
  bool failNative = false,
  String locale = 'zh',
}) async {
  SharedPreferences.setMockInitialValues({});
  await tester.pumpWidget(const SizedBox.shrink());
  final views = NativePageViews(tester)..failSettings = failNative;
  tester.view.devicePixelRatio = 2;
  tester.view.physicalSize = const Size(780, 2400);
  tester.view.padding = const FakeViewPadding(top: 48, bottom: 32);
  addTearDown(tester.view.reset);
  final host = _Host(HostRef.local);
  final home = pushRoute ? _Opener(page: page) : page;
  await tester.pumpWidget(
    goldenApp(
      home: Builder(
        builder: (context) => Localizations.override(
          context: context,
          locale: locale == 'en' ? AppLocale.en : AppLocale.zhCN,
          child: home,
        ),
      ),
      brightness: Brightness.light,
      overrides: [
        operatingSystemProvider.overrideWithValue(os),
        activeHostProvider.overrideWith(() => host),
        activeConnectionProvider.overrideWith((ref) => ref.watch(_connectionStateProvider)),
        _connectionStateProvider.overrideWith((ref) => const AsyncData(null)),
        readListLiveConnectionProvider.overrideWith((ref) => ref.watch(_liveConnectionProvider)),
        _liveConnectionProvider.overrideWith((ref) => null),
        tavernProvider.overrideWith((ref) => tavern ?? ReportedTavern()),
      ],
    ),
  );
  await _settle(tester);
  return (views: views, host: host);
}

Future<_Pumped> _open(
  WidgetTester tester, {
  PreviewTavern? tavern,
  String os = 'android',
  bool pushRoute = false,
  bool failNative = false,
  String locale = 'zh',
}) => _pump(tester, page: _page, tavern: tavern, os: os, pushRoute: pushRoute, failNative: failNative, locale: locale);

Future<void> _openPushed(WidgetTester tester) async {
  await tester.tap(find.text('open-page'));
  await _settle(tester);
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

Future<void> _invoke(Map<String, FutureOr<void> Function(Object?)> actions, String id, [Object? value = true]) async {
  await Future<void>.sync(() => actions[id]!(value));
}

void main() {
  final zh = lookupL10n(AppLocale.zhCN);
  final en = lookupL10n(AppLocale.en);

  setUp(() => SharedPreferences.setMockInitialValues({}));

  testWidgets('native title and empty report keep the original check text and arguments', (tester) async {
    final tavern = ReportedTavern();
    final result = await _open(tester, tavern: tavern);
    expect(find.byType(TavernImportReportPage), findsOneWidget);
    expect(find.byType(NativeTavernReportPage), findsOneWidget);
    expect(result.views.settings!['title'], '${zh.tavernReport} · 林晚');
    expect(result.views.settingsRow('tavern-report-none')['title'], zh.tavernReportNone);
    expect(result.views.settingsRow('tavern-report-none')['detail'], zh.tavernReportNoneMessage);
    expect(result.views.settingsRow('tavern-report-none')['icon'], AppIcons.article.codePoint);
    expect(result.views.settingsRow('tavern-report-check')['title'], zh.tavernReportCheckNow);
    expect(result.views.settingsRows.map((row) => row['id']), everyElement(isNot(contains(_asset))));

    await _tap(tester, result.views, 'tavern-report-check');
    expect(tavern.checks, 1);
    expect(result.views.settingsRow('tavern-report-verdict')['title'], zh.tavernVerdictPartial);
  });

  testWidgets('loading keeps the progress row until the first report arrives', (tester) async {
    final tavern = _GatedRead();
    final result = await _open(tester, tavern: tavern);
    expect(result.views.settingsRow('tavern-report-loading')['title'], zh.tavernReport);
    expect(result.views.settingsRow('tavern-report-loading')['detail'], zh.commonInProgress);
    expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-report-none'), isFalse);

    tavern.gate.complete(reportFixture());
    await _settle(tester);
    expect(result.views.settingsRow('tavern-report-verdict')['title'], zh.tavernVerdictPartial);
  });

  testWidgets('a report read error retries in place and then renders the report', (tester) async {
    final tavern = _ReadFailing();
    final result = await _open(tester, tavern: tavern);
    expect(result.views.settingsRow('tavern-report-error')['title'], zh.commonFailedTryAgain);
    expect(result.views.settingsRow('tavern-report-error')['detail'], 'report read failed');
    expect(result.views.settingsRow('tavern-report-retry')['title'], zh.commonRetry);

    tavern.fail = false;
    await _tap(tester, result.views, 'tavern-report-retry');
    expect(result.views.settingsRow('tavern-report-verdict')['title'], zh.tavernVerdictPartial);
  });

  testWidgets('verdict text, icon and tint keep all three original colors', (tester) async {
    final cases = [
      (TavernImportVerdict.usable, zh.tavernVerdictUsable, AppIcons.success, (DshColors colors) => colors.success),
      (TavernImportVerdict.partial, zh.tavernVerdictPartial, AppIcons.warning, (DshColors colors) => colors.warning),
      (
        TavernImportVerdict.preserveOnly,
        zh.tavernVerdictPreserve,
        AppIcons.info,
        (DshColors colors) => colors.textTertiary,
      ),
    ];
    for (final (verdict, text, icon, color) in cases) {
      final result = await _open(
        tester,
        tavern: ReportedTavern(filed: reportFixture(verdict: verdict)),
      );
      final colors = DshColors.of(tester.element(find.byType(NativeTavernReportPage)));
      final row = result.views.settingsRow('tavern-report-verdict');
      expect(row['title'], text);
      expect(row['icon'], icon.codePoint);
      expect(row['tint'], color(colors).toARGB32());
    }
  });

  testWidgets('checked time and render level keep the original combined detail', (tester) async {
    final checkedAt = DateTime(2026, 12, 24, 12, 34);
    final result = await _open(
      tester,
      tavern: ReportedTavern(filed: reportFixture(checkedAt: checkedAt, renderLevel: 2)),
    );
    expect(
      result.views.settingsRow('tavern-report-verdict')['detail'],
      [zh.tavernReportChecked(shortTime(checkedAt)), zh.tavernReportRender2].join(' · '),
    );
  });

  testWidgets('a stale report checks again and clears the stale row', (tester) async {
    final tavern = ReportedTavern(filed: reportFixture(stale: true));
    final result = await _open(tester, tavern: tavern);
    expect(result.views.settingsRow('tavern-report-stale')['title'], zh.tavernReportStale);
    expect(result.views.settingsRow('tavern-report-stale')['detail'], zh.tavernReportRecheck);

    await _tap(tester, result.views, 'tavern-report-stale');
    expect(tavern.checks, 1);
    expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-report-stale'), isFalse);
  });

  testWidgets('counts filter zero values and keep Chinese and English names', (tester) async {
    final counts = {'entriesStored': 37, 'helperScripts': 2, 'regexIncompatible': 1, 'scripts': 0, 'customCounter': 4};
    final tavern = ReportedTavern(filed: reportFixture(counts: counts));
    final chinese = await _open(tester, tavern: tavern);
    expect(
      chinese.views.settingsGroups.singleWhere((group) => group['id'] == 'tavern-report-counts')['title'],
      zh.tavernReportCounts,
    );
    expect(chinese.views.settingsRow('tavern-report-count-0')['title'], '世界书条目');
    expect(chinese.views.settingsRow('tavern-report-count-0')['detail'], '37');
    expect(chinese.views.settingsRow('tavern-report-count-1')['title'], '酒馆助手脚本');
    expect(chinese.views.settingsRow('tavern-report-count-2')['title'], '不兼容的正则');
    expect(chinese.views.settingsRow('tavern-report-count-3')['title'], 'customCounter');
    expect(chinese.views.settingsRows.any((row) => row['title'] == '脚本'), isFalse);

    final english = await _open(tester, tavern: tavern, locale: 'en');
    expect(english.views.settingsRow('tavern-report-count-0')['title'], 'Lorebook entries');
    expect(english.views.settingsRow('tavern-report-count-1')['title'], 'Helper scripts');
    expect(english.views.settingsRow('tavern-report-count-2')['title'], 'Regex that will not run');
    expect(english.views.settingsRow('tavern-report-count-3')['title'], 'customCounter');
    expect(english.views.settingsRow('tavern-report-verdict')['title'], en.tavernVerdictPartial);
  });

  testWidgets('findings keep kind icons, messages, mono paths and the empty state', (tester) async {
    const longPath = r'$.data.extensions.tavern_helper.scripts[0].very.long.path.that.must.stay.mono';
    final findings = [
      const TavernImportFinding(path: longPath, code: 'bad', message: '无效内容', kind: TavernImportFindingKind.invalid),
      const TavernImportFinding(
        path: r'$.scripts[0]',
        code: 'unsupported',
        message: '保留但不执行',
        kind: TavernImportFindingKind.unsupported,
      ),
      const TavernImportFinding(
        path: r'$.decorators[0]',
        code: 'conditional',
        message: '有条件执行',
        kind: TavernImportFindingKind.conditional,
      ),
    ];
    final result = await _open(
      tester,
      tavern: ReportedTavern(filed: reportFixture(findings: findings)),
    );
    expect(result.views.settingsRow('tavern-report-finding-0')['title'], '无效内容');
    expect(result.views.settingsRow('tavern-report-finding-0')['detail'], longPath);
    expect(result.views.settingsRow('tavern-report-finding-0')['icon'], AppIcons.error.codePoint);
    expect(result.views.settingsRow('tavern-report-finding-0')['mono'], isTrue);
    expect(result.views.settingsRow('tavern-report-finding-1')['icon'], AppIcons.remove.codePoint);
    expect(result.views.settingsRow('tavern-report-finding-2')['icon'], AppIcons.info.codePoint);
    expect(result.views.settingsRows.map((row) => row['id']), everyElement(isNot(contains('无效内容'))));

    final empty = await _open(
      tester,
      tavern: ReportedTavern(filed: reportFixture(findings: const [])),
    );
    expect(empty.views.settingsRow('tavern-report-clean')['title'], zh.tavernReportNoFindings);
    expect(empty.views.settingsRows.any((row) => row['id'] == 'tavern-report-finding-0'), isFalse);
  });

  testWidgets('busy rejects a duplicate check and a failed check keeps its original error', (tester) async {
    final tavern = _Gated();
    final result = await _open(tester, tavern: tavern);
    final old = _actions(tester);
    await _tap(tester, result.views, 'tavern-report-check');
    expect(tavern.calls, [(TavernImportKind.character, _asset)]);
    expect(result.views.settingsRow('tavern-report-busy')['title'], zh.commonInProgress);
    expect(result.views.settingsRow('tavern-report-check')['enabled'], isFalse);
    await _invoke(old, 'tavern-report-check');
    expect(tavern.calls, hasLength(1));
    tavern.pending.single.completeError(StateError('check failed'));
    await _settle(tester);
    expect(result.views.settingsRow('tavern-report-check-error')['detail'], 'check failed');
    expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-report-busy'), isFalse);
  });

  testWidgets('asset A-B-A retires old callbacks and drops the first recheck receipt', (tester) async {
    final selected = ValueNotifier<String>(_asset);
    addTearDown(selected.dispose);
    final tavern = _Assets({
      (TavernImportKind.character, _asset): reportFixture(stale: true),
      (TavernImportKind.character, 'sample-navigator'): reportFixture(verdict: TavernImportVerdict.usable),
    });
    final result = await _pump(
      tester,
      tavern: tavern,
      page: ValueListenableBuilder<String>(
        valueListenable: selected,
        builder: (_, assetId, _) =>
            TavernImportReportPage(kind: TavernImportKind.character, assetId: assetId, name: assetId),
      ),
    );
    final old = _actions(tester);
    await _tap(tester, result.views, 'tavern-report-stale');
    expect(tavern.checks, 1);

    selected.value = 'sample-navigator';
    await _settle(tester);
    selected.value = _asset;
    await _settle(tester);
    await _invoke(old, 'tavern-report-stale');
    await _settle(tester);
    expect(tavern.checks, 1);

    final reads = tavern.reads.where((key) => key.$2 == _asset).length;
    tavern.pending.single.gate.complete(reportFixture(verdict: TavernImportVerdict.usable));
    await _settle(tester);
    expect(tavern.reads.where((key) => key.$2 == _asset).length, reads);
    expect(result.views.settingsRow('tavern-report-verdict')['title'], zh.tavernVerdictPartial);
    expect(result.views.settingsRow('tavern-report-stale')['title'], zh.tavernReportStale);
  });

  testWidgets('host A-B-A retires old check and retry callbacks', (tester) async {
    final tavern = _Gated(filed: reportFixture(stale: true));
    final result = await _open(tester, tavern: tavern);
    final old = _actions(tester);
    await _tap(tester, result.views, 'tavern-report-stale');
    result.host.switchTo(const HostRef.ssh('other'));
    await _settle(tester);
    result.host.switchTo(HostRef.local);
    await _settle(tester);
    await _invoke(old, 'tavern-report-stale');
    await _settle(tester);
    expect(tavern.checks, 1);
    tavern.pending.single.complete(reportFixture(verdict: TavernImportVerdict.usable));
    await _settle(tester);
    expect(result.views.settingsRow('tavern-report-verdict')['title'], zh.tavernVerdictPartial);
  });

  testWidgets('connection A-B-A retires old callbacks even when no client remains', (tester) async {
    final tavern = _ReadFailing();
    final result = await _open(tester, tavern: tavern);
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
    final reads = tavern.reads;
    await _invoke(old, 'tavern-report-retry');
    await _settle(tester);
    expect(tavern.reads, reads);
    expect(result.views.settingsRow('tavern-report-error')['detail'], 'report read failed');
  });

  testWidgets('a late recheck error cannot clear or replace a newer page operation', (tester) async {
    final tavern = _Gated(filed: reportFixture(stale: true));
    final result = await _open(tester, tavern: tavern, pushRoute: true);
    await _openPushed(tester);
    await _tap(tester, result.views, 'tavern-report-stale');
    await result.views.settingsBack();
    await _settle(tester);
    expect(find.byType(NativeTavernReportPage), findsNothing);

    await _openPushed(tester);
    await _tap(tester, result.views, 'tavern-report-stale');
    expect(tavern.checks, 2);
    tavern.pending[0].completeError(StateError('old check failed'));
    await _settle(tester);
    expect(find.byType(NativeTavernReportPage), findsOneWidget);
    expect(result.views.settingsRow('tavern-report-busy')['title'], zh.commonInProgress);
    expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-report-check-error'), isFalse);

    tavern.pending[1].complete(reportFixture());
    await _settle(tester);
    expect(result.views.settingsRow('tavern-report-verdict')['title'], zh.tavernVerdictPartial);
    expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-report-busy'), isFalse);
  });

  testWidgets('a failed recheck stays on the page and can be retried', (tester) async {
    final tavern = _CheckFailing(filed: reportFixture(stale: true));
    final result = await _open(tester, tavern: tavern);
    await _tap(tester, result.views, 'tavern-report-stale');
    expect(result.views.settingsRow('tavern-report-check-error')['detail'], 'check failed');
    expect(result.views.settingsRow('tavern-report-stale')['title'], zh.tavernReportStale);

    tavern.fail = false;
    await _tap(tester, result.views, 'tavern-report-stale');
    expect(tavern.checks, 2);
    expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-report-check-error'), isFalse);
    expect(result.views.settingsRows.any((row) => row['id'] == 'tavern-report-stale'), isFalse);
  });

  testWidgets('native render failure retries in place or cancels without a Flutter fallback', (tester) async {
    final retry = await _open(tester, pushRoute: true, failNative: true);
    await _openPushed(tester);
    expect(retry.views.settings, isNull);
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    expect(find.byType(NativeTavernReportPage), findsOneWidget);
    expect(find.byKey(const ValueKey('tavern-report-none')), findsNothing);
    retry.views.failSettings = false;
    await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
    await _settle(tester);
    expect(retry.views.settings!['title'], '${zh.tavernReport} · 林晚');

    final cancel = await _open(tester, pushRoute: true, failNative: true);
    await _openPushed(tester);
    await tester.tap(find.text(zh.commonCancel));
    await _settle(tester);
    expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
    expect(cancel.views.settings, isNull);
    expect(find.byType(NativeTavernReportPage), findsNothing);
  });

  testWidgets('non-Android keeps the complete Flutter page and no native viewport', (tester) async {
    final result = await _open(
      tester,
      tavern: ReportedTavern(filed: reportFixture()),
      os: 'linux',
    );
    expect(find.byType(TavernImportReportPage), findsOneWidget);
    expect(find.byType(NativeTavernReportPage), findsNothing);
    expect(result.views.settings, isNull);
    expect(find.byKey(const ValueKey('tavern-report-verdict')), findsOneWidget);
    expect(find.text('部分能用'), findsOneWidget);
    expect(find.text('世界书条目'), findsOneWidget);
    expect(find.textContaining('不提供助手脚本执行环境'), findsOneWidget);
  });
}
