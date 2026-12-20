import 'dart:io';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/runtime/runtime_state.dart';
import 'package:dsh_app/state/settings_state.dart';
import 'package:dsh_app/state/update_state.dart';
import 'package:dsh_app/ui/settings/settings_widgets.dart' show SettingsSection;
import 'package:dsh_app/ui/update/update_tiles.dart';
import 'package:dsh_app/update/checker.dart';
import 'package:dsh_app/update/installer.dart';
import 'package:dsh_app/update/release.dart';
import 'package:dsh_app/update/update_config.dart';
import 'package:dsh_app/update/version.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../shell/golden_harness.dart';
import 'support.dart';

const _api = 'https://api.github.com/repos/$updateRepo/releases/latest';
const _manifest = 'https://github.com/$updateRepo/releases/latest/download/$updateManifestName';
const _mirror = UpdateMirror(id: 'm1', label: 'mirror.example', prefix: 'https://mirror.example/');
const _mirrorManifest = 'https://mirror.example/$_manifest';
const _fallbackSources = UpdateSources(mirrors: [UpdateMirror.github, _mirror]);

final _current = AppVersion.tryParse('1.9.2+12141233')!;
final _cachedRelease = parseUpdateManifest({
  'schema': 1,
  'version': '1.9.3+12141234',
  'tag': 'v1.9.3+12141234',
  'notes': '- Update test',
  'assets': {
    'arm64': {
      'name': 'dsh-pocket-1.9.3-arm64.apk',
      'url': 'https://github.com/$updateRepo/releases/download/v1.9.3%2B12141234/dsh-pocket-1.9.3-arm64.apk',
      'size': 1024,
      'sha256': '0' * 64,
    },
  },
});

class _FakeUpdate extends AppUpdateController {
  _FakeUpdate(this.initial, {UpdateCheckPhase? checkResult, this.checkFailure})
    : checkResult = checkResult ?? initial.check;

  final AppUpdateState initial;
  final UpdateCheckPhase checkResult;
  final CheckFailure? checkFailure;
  final calls = <String>[];

  @override
  AppUpdateState build() => initial;

  @override
  Future<void> get ready async {}

  @override
  Future<UpdateCheckPhase> check() async {
    calls.add('check');
    state = state.copyWith(check: checkResult, checkFailure: () => checkFailure);
    return checkResult;
  }

  @override
  Future<void> startDownload() async {
    calls.add('startDownload');
  }
}

Future<ProviderContainer> _controllerContainer({required FakeHttp http, UpdateSources? sources}) async {
  SharedPreferences.setMockInitialValues({});
  final dir = Directory.systemTemp.createTempSync('rate-limit-ui');
  addTearDown(() {
    if (dir.existsSync()) dir.deleteSync(recursive: true);
  });
  final installer = FakeInstaller(
    app: InstalledApp(versionName: _current.name, versionCode: _current.build ?? 1, abi: 'arm64'),
  );
  final container = ProviderContainer(
    overrides: [
      updateHttpProvider.overrideWithValue(http),
      if (sources != null) updateSourcesProvider.overrideWithValue(sources),
      updateInstallerProvider.overrideWithValue(installer),
      updateFlavorNameProvider.overrideWithValue('arm64'),
      updateDirectoryProvider.overrideWithValue(() async => dir),
    ],
  );
  addTearDown(container.dispose);
  await container.read(appUpdateProvider.notifier).ready;
  return container;
}

Future<_FakeUpdate> _pumpTiles(WidgetTester tester, _FakeUpdate update) async {
  usePhoneSurface(tester);
  await tester.pumpWidget(
    goldenApp(
      home: Scaffold(
        body: ListView(
          children: const [
            SettingsSection(children: [AppUpdateTiles()]),
          ],
        ),
      ),
      brightness: Brightness.light,
      overrides: [
        localRuntimeProvider.overrideWith(
          () => FakeRuntime(const LocalRuntimeState(loaded: true, status: runningStatus)),
        ),
        settingsProvider.overrideWith(() => FakeSettings(const AppSettings(loaded: true))),
        appUpdateProvider.overrideWith(() => update),
      ],
    ),
  );
  await tester.pump();
  return update;
}

void main() {
  group('update check failures', () {
    test('403 quota exhausted with failing fallback reports rateLimited', () async {
      final http = FakeHttp({
        _manifest: (_, _) => textResponse('bad gateway', status: 502),
        _api: (_, _) => textResponse(
          '{"message":"API rate limit exceeded"}',
          status: 403,
          headers: const {'x-ratelimit-remaining': '0'},
        ),
      });
      final container = await _controllerContainer(http: http, sources: _fallbackSources);
      final phase = await container.read(appUpdateProvider.notifier).check();
      expect(phase, UpdateCheckPhase.unavailable);
      expect(container.read(appUpdateProvider).checkFailure, CheckFailure.rateLimited);
      expect(http.urls, [_manifest, _api, _mirrorManifest]);
    });

    test('unreachable endpoints report network failure', () async {
      final http = FakeHttp();
      final container = await _controllerContainer(http: http, sources: _fallbackSources);
      final phase = await container.read(appUpdateProvider.notifier).check();
      expect(phase, UpdateCheckPhase.unavailable);
      expect(container.read(appUpdateProvider).checkFailure, CheckFailure.network);
      expect(http.urls, [_manifest, _api, _mirrorManifest]);
    });

    test('public Root default source reports rateLimited on 403 quota exhaustion', () async {
      final http = FakeHttp({
        _api: (_, _) => textResponse(
          '{"message":"API rate limit exceeded"}',
          status: 403,
          headers: const {'x-ratelimit-remaining': '0'},
        ),
      });
      final container = await _controllerContainer(http: http);
      final sources = container.read(updateSourcesProvider);
      if (publicRootUpdates) {
        expect(sources.githubApkOnly, isTrue);
      }
      final phase = await container.read(appUpdateProvider.notifier).check();
      expect(phase, UpdateCheckPhase.unavailable);
      expect(container.read(appUpdateProvider).checkFailure, CheckFailure.rateLimited);
      if (publicRootUpdates) {
        expect(http.urls, [_api, githubReleasesPage.toString()]);
      }
    });
  });

  group('rate limit UI', () {
    final idle = AppUpdateState(loaded: true, current: _current, flavor: ApkFlavor.arm64);
    final cachedOffer = AppUpdateState(
      loaded: true,
      current: _current,
      flavor: ApkFlavor.arm64,
      check: UpdateCheckPhase.available,
      latest: _cachedRelease,
      total: 1024,
    );

    testWidgets('rateLimited shows updateRateLimited in SnackBar and updateRateLimitedShort on tile', (tester) async {
      final update = await _pumpTiles(
        tester,
        _FakeUpdate(idle, checkResult: UpdateCheckPhase.unavailable, checkFailure: CheckFailure.rateLimited),
      );
      await tester.tap(find.text(appL10n.updateCheck));
      await tester.pump();
      expect(update.calls, ['check']);
      expect(find.text(appL10n.updateRateLimited), findsOneWidget);
      expect(find.text(appL10n.updateRateLimitedShort), findsOneWidget);
      expect(find.text(appL10n.updateCheckUnavailable), findsNothing);
      expect(find.text(appL10n.updateTileUnavailable), findsNothing);
      expect(find.byType(AlertDialog), findsNothing);
      expect(find.byType(BottomSheet), findsNothing);
    });

    testWidgets('network error keeps updateCheckUnavailable and updateTileUnavailable', (tester) async {
      final update = await _pumpTiles(
        tester,
        _FakeUpdate(idle, checkResult: UpdateCheckPhase.unavailable, checkFailure: CheckFailure.network),
      );
      await tester.tap(find.text(appL10n.updateCheck));
      await tester.pump();
      expect(update.calls, ['check']);
      expect(find.text(appL10n.updateCheckUnavailable), findsOneWidget);
      expect(find.text(appL10n.updateTileUnavailable), findsOneWidget);
      expect(find.text(appL10n.updateRateLimited), findsNothing);
      expect(find.text(appL10n.updateRateLimitedShort), findsNothing);
    });

    testWidgets('cached offer refresh failure distinguishes rateLimited from network in sheet title', (tester) async {
      final limited = await _pumpTiles(
        tester,
        _FakeUpdate(cachedOffer, checkResult: UpdateCheckPhase.available, checkFailure: CheckFailure.rateLimited),
      );
      await tester.tap(find.text(appL10n.updateCheck));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 600));
      expect(limited.calls, ['check']);
      expect(find.text(appL10n.updateRateLimitedShort), findsOneWidget);
      expect(find.text(appL10n.updateTileUnavailable), findsNothing);
      expect(find.text(appL10n.updateNewVersionFound), findsNothing);
      await tester.tap(find.text(appL10n.updateUpdateNow));
      expect(limited.calls, ['check', 'startDownload']);

      await tester.pumpWidget(const SizedBox());
      final network = await _pumpTiles(
        tester,
        _FakeUpdate(cachedOffer, checkResult: UpdateCheckPhase.available, checkFailure: CheckFailure.network),
      );
      await tester.tap(find.text(appL10n.updateCheck));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 600));
      expect(network.calls, ['check']);
      expect(find.text(appL10n.updateTileUnavailable), findsOneWidget);
      expect(find.text(appL10n.updateRateLimitedShort), findsNothing);
      expect(find.text(appL10n.updateNewVersionFound), findsNothing);
    });
  });
}
