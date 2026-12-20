import 'dart:async';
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
const _deltaUrlPrefix = 'https://github.com/$updateRepo/releases/download/delta-$_tag/';
const _manifest = '${_deltaUrlPrefix}pocket-delta.json';
const _current = AppVersion(1, 9, 2, build: 12141233);
final _base = [80, 75, 3, 4, ...List<int>.filled(4096, 17)];
final _bytes = [..._base, 255];
final _baseDigest = sha256.convert(_base).toString();
final _patch = deltaPatch(_base, _bytes, [
  deltaCopy(0, _base.length),
  deltaData([255]),
  deltaEnd,
]);
final _patchName = 'dsh-pocket-from-$_baseDigest-arm64.dshdelta';
final _patchUrl = '$_deltaUrlPrefix$_patchName';

Map<String, Object?> _patchEntry() => {
  'name': _patchName,
  'from': _baseDigest,
  'sha256': sha256.convert(_patch).toString(),
  'size': _patch.length,
};

Map<String, Object?> _deltaManifest() => {
  'schema': 1,
  'tag': _tag,
  'sha256': _digest,
  'patches': [_patchEntry()],
};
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

  test('a bound sidecar adds exact-base patches and round trips through the cache', () async {
    final wire = FakeHttp({
      _api: (_, _) => textResponse(jsonEncode(_release())),
      _manifest: (_, _) => textResponse(jsonEncode(_deltaManifest())),
    });
    final checker = UpdateChecker(http: wire, sources: const UpdateSources.githubApk());
    final result = await checker.check(installed: _current) as CheckFound;
    expect(wire.urls, [_api, _manifest]);
    expect(wire.requests.every((r) => !r.$2.containsKey('authorization')), isTrue);
    final offer = parseUpdateManifest(result.release.toManifestJson());
    expect(offer.apkFor(ApkFlavor.arm64)!.url.toString(), _url);
    expect(offer.apkFor(ApkFlavor.arm64)!.sha256, _digest);
    expect(offer.patchFor(ApkFlavor.arm64, _baseDigest)?.name, _patchName);
    expect(offer.patchFor(ApkFlavor.arm64, 'a' * 64), isNull);

    wire.requests.clear();
    await checker.check(installed: offer.version);
    expect(wire.urls, [_api], reason: 'already up to date needs no sidecar');
  });

  test('missing, non-JSON or oversized sidecar does not stop full APK updates', () async {
    for (final response in [
      () => textResponse('not found', status: 404),
      () => textResponse('<html>unavailable</html>'),
      () => textResponse('${' ' * (16 * 1024)}${jsonEncode(_deltaManifest())}'),
    ]) {
      final wire = FakeHttp({_api: (_, _) => textResponse(jsonEncode(_release())), _manifest: (_, _) => response()});
      final checker = UpdateChecker(http: wire, sources: const UpdateSources.githubApk());
      final result = await checker.check(installed: _current) as CheckFound;
      expect(result.release.patches, isEmpty);
      expect(result.release.apkFor(ApkFlavor.arm64)!.sha256, _digest);
    }
  });

  test('invalid sidecar contents leave the whole APK offer untouched', () async {
    for (final bad in [
      {'tag': 'v1.9.1+12141234'},
      {'sha256': 'a' * 64},
      {'schema': 2},
      {
        'patches': [_patchEntry(), _patchEntry()],
      },
      for (final patch in [
        {'size': 0},
        {'size': _bytes.length},
        {'name': '../dsh-pocket.dshdelta'},
        {'name': 'another-version.dshdelta'},
        {'from': 'a' * 64},
      ])
        {
          'patches': [
            {..._patchEntry(), ...patch},
          ],
        },
    ]) {
      final wire = FakeHttp({
        _api: (_, _) => textResponse(jsonEncode(_release())),
        _manifest: (_, _) => textResponse(jsonEncode({..._deltaManifest(), ...bad})),
      });
      final checker = UpdateChecker(http: wire, sources: const UpdateSources.githubApk());
      final result = await checker.check(installed: _current) as CheckFound;
      expect(result.release.patches, isEmpty, reason: '$bad');
      expect(result.release.apkFor(ApkFlavor.arm64)!.sha256, _digest);
    }
  });

  for (final usable in [true, false]) {
    test('public updater installs the rebuilt APK or falls back unchanged (valid patch: $usable)', () async {
      SharedPreferences.setMockInitialValues({});
      final dir = Directory.systemTemp.createTempSync('public-pocket-delta');
      addTearDown(() => dir.deleteSync(recursive: true));
      final base = File('${dir.path}/base.apk')..writeAsBytesSync(_base);
      final downloads = Directory('${dir.path}/downloads');
      final wire = FakeHttp({
        _api: (_, _) => textResponse(jsonEncode(_release())),
        _manifest: (_, _) => textResponse(jsonEncode(_deltaManifest())),
        _patchUrl: fileRoute(usable ? _patch : ([_patch.first ^ 1, ..._patch.skip(1)])),
        _url: fileRoute(_bytes),
      });
      final installer = FakeInstaller(
        app: InstalledApp(versionName: '1.9.2', versionCode: 12141233, abi: 'arm64', apkPath: base.path),
      );
      final c = ProviderContainer(
        overrides: [
          updateHttpProvider.overrideWithValue(wire),
          updateSourcesProvider.overrideWithValue(const UpdateSources.githubApk()),
          updateInstallerProvider.overrideWithValue(installer),
          updateFlavorNameProvider.overrideWithValue('arm64'),
          updateDirectoryProvider.overrideWithValue(() async => downloads),
        ],
      );
      addTearDown(c.dispose);
      final controller = c.read(appUpdateProvider.notifier);
      await controller.ready;
      expect(await controller.check(), UpdateCheckPhase.available);
      expect(c.read(appUpdateProvider).downloadSize, _patch.length);
      await controller.startDownload();
      expect(c.read(appUpdateProvider).task, UpdateTaskPhase.ready);
      expect(wire.urls, [_api, _manifest, _patchUrl, if (!usable) _url]);
      final rebuilt = File('${downloads.path}/$_name');
      expect(rebuilt.readAsBytesSync(), _bytes);
      installer.inspection = const ApkInspection(valid: true, signatureMatches: true, versionCode: 12141234);
      await controller.install();
      expect(installer.installed, [rebuilt.path]);
      expect(installer.calls, containsAllInOrder(['inspect', 'install']));
    });
  }

  if (!publicRootUpdates) return;

  const latest = 'https://github.com/$publicApkRepo/releases/latest';
  const tagPage = 'https://github.com/$publicApkRepo/releases/tag/$_tag';
  const snapshot = 'https://github.com/$updateRepo/releases/download/metadata-$_tag/pocket-release.json';

  UpdateHttpResponse limited() => textResponse('', status: 403, headers: {'x-ratelimit-remaining': '0'});
  UpdateHttpResponse redirect(String location) => textResponse('', status: 302, headers: {'location': location});

  test('a rate-limited current build needs only the canonical GitHub latest redirect', () async {
    final installed = AppVersion.tryParse(_tag)!;
    for (final url in [tagPage, tagPage.replaceFirst('+', '%2B')]) {
      final wire = FakeHttp({_api: (_, _) => limited(), latest: (_, _) => redirect(url)});
      final result = await UpdateChecker(http: wire, sources: defaultUpdateSources()).check(installed: installed);
      expect((result as CheckFound).release.version, installed);
      expect(result.release.apks, isEmpty);
      expect(wire.urls, [_api, latest]);
    }
  });

  test('only an exact stable snapshot can supply an APK when the API is unavailable', () async {
    for (final status in [403, 429, 503]) {
      final wire = FakeHttp({
        _api: (_, _) => status == 403 ? limited() : textResponse('', status: status),
        latest: (_, _) => redirect(tagPage),
        snapshot: (_, _) => textResponse(jsonEncode({..._release(), 'body': 'Notes'})),
        _manifest: (_, _) => textResponse(jsonEncode(_deltaManifest())),
      });
      final result = await UpdateChecker(http: wire, sources: defaultUpdateSources()).check(installed: _current);
      final release = (result as CheckFound).release;
      expect(release.notes, 'Notes');
      expect(release.apkFor(ApkFlavor.arm64)?.sha256, _digest);
      expect(release.apkFor(ApkFlavor.arm64)?.url.toString(), _url);
      expect(release.patchFor(ApkFlavor.arm64, _baseDigest)?.name, _patchName);
      expect(wire.urls, [_api, latest, snapshot, _manifest]);
      expect(wire.requests.every((r) => !r.$2.containsKey('authorization')), isTrue);
    }
  });

  test('secondary throttling uses the same bounded fallback and cancels a trickling body', () async {
    final body = StreamController<List<int>>();
    final wire = FakeHttp({
      _api: (_, _) => textResponse('', status: 403, headers: {'retry-after': '60'}),
      latest: (_, _) => redirect(tagPage),
      snapshot: (_, _) => UpdateHttpResponse(status: 200, body: body.stream),
    });
    final trickle = Timer.periodic(const Duration(milliseconds: 250), (_) => body.add([32]));
    try {
      final result = await UpdateChecker(
        http: wire,
        sources: defaultUpdateSources(),
      ).check(installed: _current).timeout(const Duration(seconds: 12));
      expect(wire.urls, [_api, latest, snapshot]);
      expect((result as CheckFailed).failure, CheckFailure.rateLimited);
      await Future<void>.delayed(const Duration(milliseconds: 50));
      expect(body.hasListener, isFalse);
    } finally {
      trickle.cancel();
      unawaited(body.close());
    }
  });

  test('foreign, ambiguous or nonstable redirects never select a release', () async {
    for (final url in [
      tagPage.replaceFirst('github.com', 'github.com.example.org'),
      tagPage.replaceFirst(publicApkRepo, 'someone/else'),
      tagPage.replaceFirst('https:', 'http:'),
      '$tagPage?x=1',
      '$tagPage#frag',
      tagPage.replaceFirst('+', '-beta+'),
      tagPage.replaceFirst('+', '%252B'),
      tagPage.split('+').first,
      tagPage.replaceFirst('12141234', '0'),
      tagPage.replaceFirst('12141234', '12141000'),
    ]) {
      final wire = FakeHttp({_api: (_, _) => limited(), latest: (_, _) => redirect(url)});
      final result = await UpdateChecker(http: wire, sources: defaultUpdateSources()).check(installed: _current);
      expect((result as CheckFailed).failure, CheckFailure.rateLimited, reason: url);
      expect(wire.urls, [_api, latest]);
    }
  });

  test('missing, mismatched or invalid snapshots retain the limit failure and never offer an APK', () async {
    for (final response in [
      () => textResponse('missing', status: 404),
      () => textResponse('not json'),
      () => textResponse(jsonEncode({..._release(), 'draft': true})),
      () => textResponse(jsonEncode({..._release(), 'prerelease': true})),
      () => textResponse(jsonEncode(_release()).replaceAll('12141234', '12141235')),
      () => textResponse(jsonEncode(_release()).replaceFirst(_digest, 'bad')),
      () => textResponse(jsonEncode(_release()).replaceFirst('github.com', 'foreign.example')),
      () => textResponse(
        jsonEncode({
          ..._release(),
          'assets': [_asset(), _asset()],
        }),
      ),
    ]) {
      final wire = FakeHttp({
        _api: (_, _) => limited(),
        latest: (_, _) => redirect(tagPage),
        snapshot: (_, _) => response(),
      });
      final result = await UpdateChecker(http: wire, sources: defaultUpdateSources()).check(installed: _current);
      expect((result as CheckFailed).failure, CheckFailure.rateLimited);
      expect(wire.urls, [_api, latest, snapshot]);
    }
  });

  test('rate-limited snapshot offer persists across restart, survives missing snapshot, and clears on 200', () async {
    SharedPreferences.setMockInitialValues({});
    final dir = Directory.systemTemp.createTempSync('snapshot-persist');
    addTearDown(() => dir.deleteSync(recursive: true));
    final wire = FakeHttp({
      _api: (_, _) => limited(),
      latest: (_, _) => redirect(tagPage),
      snapshot: (_, _) => textResponse(jsonEncode({..._release(), 'body': 'Fallback notes'})),
      _manifest: (_, _) => textResponse('', status: 404),
    });
    final installer = FakeInstaller(
      app: const InstalledApp(versionName: '1.9.2', versionCode: 12141233, abi: 'arm64'),
    );

    Future<ProviderContainer> open() async {
      final c = ProviderContainer(
        overrides: [
          updateHttpProvider.overrideWithValue(wire),
          updateInstallerProvider.overrideWithValue(installer),
          updateFlavorNameProvider.overrideWithValue('arm64'),
          updateDirectoryProvider.overrideWithValue(() async => dir),
        ],
      );
      await c.read(appUpdateProvider.notifier).ready;
      return c;
    }

    var c = await open();
    expect(await c.read(appUpdateProvider.notifier).check(), UpdateCheckPhase.available);
    expect(c.read(appUpdateProvider).checkFailure, isNull);
    expect(c.read(appUpdateProvider).asset?.size, _bytes.length);
    expect(c.read(appUpdateProvider).asset?.sha256, _digest);
    expect(c.read(appUpdateProvider).asset?.url.toString(), _url);
    expect(c.read(appUpdateProvider).latest?.notes, 'Fallback notes');
    expect(wire.urls, [_api, latest, snapshot, _manifest]);
    expect(wire.requests.every((r) => !r.$2.containsKey('authorization')), isTrue);
    c.dispose();

    wire.requests.clear();
    c = await open();
    addTearDown(c.dispose);
    expect(wire.requests, isEmpty);
    expect(c.read(appUpdateProvider).check, UpdateCheckPhase.available);
    expect(c.read(appUpdateProvider).checkFailure, isNull);
    expect(c.read(appUpdateProvider).asset?.url.toString(), _url);
    expect(c.read(appUpdateProvider).asset?.sha256, _digest);
    expect(c.read(appUpdateProvider).asset?.size, _bytes.length);
    expect(c.read(appUpdateProvider).latest?.notes, 'Fallback notes');

    wire.routes[snapshot] = (_, _) => textResponse('missing', status: 404);
    final controller = c.read(appUpdateProvider.notifier);
    expect(await controller.check(), UpdateCheckPhase.available);
    expect(c.read(appUpdateProvider).checkFailure, CheckFailure.rateLimited);
    expect(c.read(appUpdateProvider).asset?.url.toString(), _url);
    expect(c.read(appUpdateProvider).asset?.sha256, _digest);
    expect(c.read(appUpdateProvider).asset?.size, _bytes.length);
    expect(c.read(appUpdateProvider).latest?.notes, 'Fallback notes');
    expect(wire.urls, [_api, latest, snapshot]);

    wire.requests.clear();
    wire.routes[_api] = (_, _) => textResponse(jsonEncode({..._release(), 'body': 'Recovered notes'}));
    expect(await controller.check(), UpdateCheckPhase.available);
    expect(c.read(appUpdateProvider).checkFailure, isNull);
    expect(c.read(appUpdateProvider).asset?.url.toString(), _url);
    expect(c.read(appUpdateProvider).asset?.sha256, _digest);
    expect(c.read(appUpdateProvider).latest?.notes, 'Recovered notes');
    expect(wire.urls, [_api, _manifest]);
    expect(wire.requests.every((r) => !r.$2.containsKey('authorization')), isTrue);
  });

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
    expect((c.read(updateHttpProvider) as IoUpdateHttp).noRedirectFor, githubReleasesPage);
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
    expect(wire.urls, [_api, _manifest, _url]);
    expect(wire.requests.every((r) => !r.$2.containsKey('authorization')), isTrue);

    installer.inspection = const ApkInspection(valid: true, signatureMatches: false);
    await controller.install();
    expect(c.read(appUpdateProvider).problem, UpdateProblem.signature);
    installer.inspection = const ApkInspection(valid: true, signatureMatches: true, versionCode: 12141235);
    await controller.install();
    expect(c.read(appUpdateProvider).problem, UpdateProblem.checksum);
    wire.routes[_url] = fileRoute([..._bytes]..[3] ^= 1);
    await controller.startDownload();
    expect(c.read(appUpdateProvider).problem, UpdateProblem.checksum);
    expect(installer.installed, isEmpty);
  });
}
