import 'dart:convert';
import 'dart:io';

import 'package:crypto/crypto.dart';
import 'package:dsh_app/state/app_info.dart';
import 'package:dsh_app/state/update_state.dart';
import 'package:dsh_app/update/checker.dart';
import 'package:dsh_app/update/installer.dart';
import 'package:dsh_app/update/release.dart';
import 'package:dsh_app/update/update_config.dart';
import 'package:dsh_app/update/update_http.dart';
import 'package:dsh_app/update/version.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'support.dart';

const _api = 'https://api.github.com/repos/$updateRepo/releases/latest';
const _tag = 'v1.9.2+12141234';
const _name = 'dsh-pocket-1.9.2-arm64.apk';
const _url = 'https://github.com/$updateRepo/releases/download/v1.9.2%2B12141234/$_name';
const _bytes = [80, 75, 3, 4];
final _digest = sha256.convert(_bytes).toString();

Map<String, Object?> _asset() => {
  'name': _name,
  'browser_download_url': _url,
  'size': _bytes.length,
  'digest': 'sha256:$_digest',
};

Map<String, Object?> _release() => {
  'tag_name': _tag,
  'draft': false,
  'prerelease': false,
  'assets': [_asset()],
};

void main() {
  test('one anonymous API request yields a complete offer with an exact build and download URL', () async {
    final wire = FakeHttp({_api: (_, _) => textResponse(jsonEncode(_release()))});
    final sources = publicRootUpdates ? defaultUpdateSources() : const UpdateSources.githubApk();
    final result = await UpdateChecker(http: wire, sources: sources).check(preferred: 'manifest:ghfast');
    expect(wire.urls, [_api]);
    expect(wire.requests.single.$2, isNot(contains('authorization')));
    final offer = parseUpdateManifest((result as CheckFound).release.toManifestJson());
    expect(offer.version.isNewerThan(const AppVersion(1, 9, 2, build: 12141233)), isTrue);
    expect(offer.version.isNewerThan(const AppVersion(1, 9, 2, build: 12141234)), isFalse);
    expect(offer.apks.keys, [ApkFlavor.arm64]);
    final apk = offer.apkFor(ApkFlavor.arm64)!;
    expect(apk.url.toString(), _url);
    expect(apk.sha256, _digest);
    expect(apk.size, _bytes.length);
    expect(sources.downloadUrls([apk.url]).single.headers, isEmpty);
    final plain = _url.replaceFirst('%2B', '+');
    final release = _release()
      ..['assets'] = [
        {..._asset(), 'browser_download_url': plain},
      ];
    expect(parseGithubRelease(release, apkOnly: true).apkFor(ApkFlavor.arm64)!.url.toString(), plain);
  });

  test('bad tags and incomplete, ambiguous or foreign assets cannot fall back to mirrors or sums', () async {
    for (final change in <Map<String, Object?>>[
      {'draft': true},
      {'prerelease': true},
      {'tag_name': 'v1.9.2'},
      {'tag_name': 'v1.9.2+0'},
      {'tag_name': 'v1.9.2-beta.1+12141234'},
      {'tag_name': 'v1.9.2+12141235'},
      {'assets': []},
      {
        'assets': [_asset(), _asset()],
      },
      for (final asset in <Map<String, Object?>>[
        {'name': 'dsh-go-1.9.2-arm64.apk'},
        {'name': 'dsh-pocket-1.9.1-arm64.apk'},
        {'name': 'dsh-pocket-1.9.2-x64.apk'},
        {'size': 0},
        {'size': 1.5},
        {'digest': null},
        {'digest': _digest},
        {'digest': 'sha256:invalid'},
        {'browser_download_url': _url.replaceFirst('github.com', 'github.com.example.org')},
        {'browser_download_url': _url.replaceFirst(updateRepo, 'another/owner')},
        {'browser_download_url': _url.replaceFirst('https:', 'http:')},
        {'browser_download_url': '$_url?token=not-allowed'},
      ])
        {
          'assets': [
            {..._asset(), ...asset},
          ],
        },
    ]) {
      final wire = FakeHttp({
        _api: (_, _) => textResponse(jsonEncode({..._release(), ...change})),
      });
      final result = await UpdateChecker(http: wire, sources: const UpdateSources.githubApk()).check();
      expect((result as CheckFailed).failure, CheckFailure.badResponse, reason: '$change');
      expect(wire.urls, [_api]);
    }
  });

  if (!publicRootUpdates) return;

  test('public Root checks only the APK repository without opening private secure storage', () {
    final c = ProviderContainer(
      overrides: [privateUpdateStorageProvider.overrideWith((_) => throw StateError('must not read credentials'))],
    );
    addTearDown(c.dispose);
    expect(updateRepo, projectRepo);
    expect(AppInfo.name, 'DSH Pocket');
    expect(AppInfo.officialRepoUrl, 'https://github.com/KouzakiUmi/dsh-pocket');
    expect(AppInfo.officialWebsiteUrl, 'https://github.com/KouzakiUmi/dsh-pocket/releases/latest');
    expect(projectRepo, 'KouzakiUmi/dsh-pocket');
    expect(c.read(updateHttpProvider), isA<IoUpdateHttp>());
    final sources = c.read(updateSourcesProvider);
    expect(sources.githubApkOnly, isTrue);
    expect(sources.channel, isNull);
    expect(sources.metadataEndpoints().single.url.toString(), _api);
  });

  test('previous repository caches do not mask the public offer and APK checks stay in force', () async {
    final now = DateTime(2026, 12, 14);
    SharedPreferences.setMockInitialValues({
      'update_public_apk_latest': jsonEncode({'version': '5.0.0', 'assets': {}}),
      'update_public_apk_last_checked': now.millisecondsSinceEpoch,
      'update_public_apk_last_attempt': now.millisecondsSinceEpoch,
      'update_latest': jsonEncode({'version': '5.0.0', 'assets': {}}),
      'update_last_checked': now.millisecondsSinceEpoch,
      'update_last_attempt': now.millisecondsSinceEpoch,
    });
    final dir = Directory.systemTemp.createTempSync('public-apk');
    addTearDown(() => dir.deleteSync(recursive: true));
    final wire = FakeHttp({_api: (_, _) => textResponse(jsonEncode(_release())), _url: fileRoute(_bytes)});
    final installer = FakeInstaller(
      app: const InstalledApp(versionName: '1.9.2', versionCode: 12141233, abi: 'arm64'),
    );
    final c = ProviderContainer(
      overrides: [
        updateHttpProvider.overrideWithValue(wire),
        updateInstallerProvider.overrideWithValue(installer),
        updateClockProvider.overrideWithValue(() => now),
        updateFlavorNameProvider.overrideWithValue('arm64'),
        updateDirectoryProvider.overrideWithValue(() async => dir),
      ],
    );
    addTearDown(c.dispose);
    final controller = c.read(appUpdateProvider.notifier);
    await controller.ready;
    expect(c.read(appUpdateProvider).latest, isNull);
    expect(await controller.autoCheckIfDue(), isTrue);
    await controller.startDownload();
    expect(c.read(appUpdateProvider).task, UpdateTaskPhase.ready);
    expect(wire.urls, [_api, _url]);
    expect(wire.requests.every((r) => !r.$2.containsKey('authorization')), isTrue);

    installer.inspection = const ApkInspection(valid: true, signatureMatches: false);
    await controller.install();
    expect(c.read(appUpdateProvider).problem, UpdateProblem.signature);
    installer.inspection = const ApkInspection(valid: true, signatureMatches: true, versionCode: 12141235);
    await controller.install();
    expect(c.read(appUpdateProvider).problem, UpdateProblem.checksum);
    wire.routes[_url] = fileRoute([80, 75, 3, 5]);
    await controller.startDownload();
    expect(c.read(appUpdateProvider).problem, UpdateProblem.checksum);
    expect(installer.installed, isEmpty);
  });
}
