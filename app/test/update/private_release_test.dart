import 'dart:convert';
import 'dart:io';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/secrets/secure_storage.dart';
import 'package:dsh_app/state/update_state.dart';
import 'package:dsh_app/ui/update/update_tiles.dart';
import 'package:dsh_app/update/checker.dart';
import 'package:dsh_app/update/private_release_http.dart';
import 'package:dsh_app/update/release.dart';
import 'package:dsh_app/update/update_config.dart';
import 'package:dsh_app/update/version.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../shell/golden_harness.dart';
import 'support.dart';

const _api = 'https://api.github.com/repos/$updateRepo/releases';
const _tag = 'v1.8.2+12140001';
const _name = 'dsh-go-1.8.2-arm64.apk';
const _cdn = 'https://release-assets.githubusercontent.com/github-production-release-asset/file?sig=temporary';
const _token = 'test_only';

String _release({String tag = _tag}) => jsonEncode({
  'tag_name': tag,
  'draft': false,
  'prerelease': false,
  'assets': [
    {'name': updateManifestName, 'id': 1},
    {'name': _name, 'id': 2},
    {'name': 'from.dshdelta', 'id': 3},
  ],
});

PrivateReleaseHttp _http(FakeHttp wire) => PrivateReleaseHttp(() async => _token, transport: wire);

class _Storage extends AppSecureStorage {
  String? saved;
  @override
  Future<String?> read({required String key}) async => saved;
  @override
  Future<void> write({required String key, required String? value}) async {
    expect(key, privateUpdateAccessKey);
    saved = value;
  }

  @override
  Future<void> delete({required String key}) async => saved = null;
}

class _Update extends AppUpdateController {
  int checks = 0;
  @override
  AppUpdateState build() => const AppUpdateState(current: AppVersion(1, 8, 2), loaded: true);
  @override
  Future<void> get ready async {}
  @override
  Future<UpdateCheckPhase> check() async {
    checks++;
    return UpdateCheckPhase.idle;
  }
}

void main() {
  test('private distribution accepts only a GitHub owner/repository, never a URL or public APK repository', () {
    expect(isPrivateReleaseRepo('example/private-releases'), isTrue);
    for (final repo in [
      '',
      'https://example.org/user/repo',
      'a/..',
      'a/b/c',
      'a/b?x',
      'a/b#x',
      'a/%2f',
      publicApkRepo,
    ]) {
      expect(isPrivateReleaseRepo(repo), isFalse, reason: repo);
    }
  });
  if (privateUpdates) {
    _privateChannelTests();
  } else {
    test('ordinary and public builds never hand credentials to the release transport', () async {
      final wire = FakeHttp();
      final private = PrivateReleaseHttp(() async => fail('unexpected token read'), transport: wire);
      await expectLater(private.get(githubLatestAsset(updateManifestName)), throwsA(isA<HttpException>()));
      expect(wire.requests, isEmpty);
    });
  }
  _settingsTests();
}

void _privateChannelTests() {
  const lookup = '$_api/tags/v1.8.2%2B12140001';
  test('same-name release and delta survive the offer cache without credentials or CDN URLs', () async {
    final wire = FakeHttp({
      '$_api/latest': (_, _) => textResponse(_release()),
      '$_api/assets/1': (_, _) => textResponse('', status: 302, headers: {'location': _cdn}),
      _cdn: (_, _) => textResponse(
        jsonEncode({
          'schema': 1,
          'version': _tag.substring(1),
          'tag': _tag,
          'assets': {
            'arm64': {'name': _name, 'size': 200, 'sha256': 'a' * 64},
          },
          'patches': {
            'arm64': [
              {'name': 'from.dshdelta', 'from': 'b' * 64, 'sha256': 'c' * 64, 'size': 30},
            ],
          },
        }),
      ),
      lookup: (_, _) => textResponse(_release()),
      '$_api/assets/3': (_, _) => textResponse('delta'),
    });
    final http = _http(wire);
    final result = await UpdateChecker(http: http, sources: const UpdateSources(useGithubApi: false)).check();
    expect(result, isA<CheckFound>());
    final cached = jsonEncode((result as CheckFound).release.toManifestJson());
    expect(cached, isNot(contains(_token)));
    expect(cached, isNot(contains('temporary')));
    final offer = parseUpdateManifest(jsonDecode(cached));
    expect(offer.version.isNewerThan(const AppVersion(1, 8, 2, build: 12132143)), isTrue);
    expect(offer.version.isNewerThan(const AppVersion(1, 8, 2, build: 12140001)), isFalse);
    final apk = offer.apkFor(ApkFlavor.arm64)!;
    expect(apk.url, githubReleaseAsset(_tag, _name));
    final patch = offer.patchFor(ApkFlavor.arm64, 'b' * 64)!;
    expect(await (await http.get(apk.url.resolve(patch.name))).text(), 'delta');
    for (final (url, headers) in wire.requests) {
      expect(headers['authorization'], url.host == 'api.github.com' ? 'Bearer $_token' : null);
    }
  });

  for (final redirect in [true, false]) {
    test('resumed APK keeps Range with redirect=$redirect, without forwarding credentials', () async {
      final wire = FakeHttp({
        lookup: (_, _) => textResponse(_release()),
        '$_api/assets/2': redirect
            ? (_, _) => textResponse('', status: 302, headers: {'location': _cdn})
            : fileRoute([1, 2, 3]),
        _cdn: fileRoute([1, 2, 3]),
      });
      final response = await _http(wire)
          .get(githubReleaseAsset(_tag, _name), headers: {'range': 'bytes=1-', 'cookie': 'never'});
      expect(response.status, 206);
      expect(await response.body.expand((b) => b).toList(), [2, 3]);
      expect(wire.requests.first.$2, isNot(contains('range')));
      expect(wire.requests.last.$2['range'], 'bytes=1-');
      expect(wire.requests.last.$2, isNot(contains('cookie')));
      if (redirect) expect(wire.requests.last.$2, isNot(contains('authorization')));
    });
  }

  test('without access there is no network request, including mirrors', () async {
    final wire = FakeHttp();
    final sources = defaultUpdateSources();
    expect(sources.metadataEndpoints().length, 1);
    expect(updateRepo, const String.fromEnvironment('DSH_PRIVATE_UPDATE_REPO'));
    final result = await UpdateChecker(
      http: PrivateReleaseHttp(() async => null, transport: wire),
      sources: sources,
    ).check();
    expect(result, isA<CheckFailed>());
    expect((result as CheckFailed).failure, CheckFailure.accessDenied);
    expect(wire.requests, isEmpty);
  });

  test('foreign, malformed and non-HTTPS URLs cannot choose a credential destination', () async {
    final wire = FakeHttp();
    for (final url in [
      Uri.parse('https://github.com/other/repo/releases/download/$_tag/$_name'),
      githubReleaseAsset(_tag, _name).replace(scheme: 'http'),
      githubReleaseAsset(_tag, _name).replace(query: 'a=b'),
      githubReleaseAsset(_tag, _name).replace(userInfo: 'test'),
      githubReleaseAsset(_tag, 'aaa%2Fbbb'),
      githubLatestApi,
    ]) {
      await expectLater(_http(wire).get(url), throwsA(isA<HttpException>()));
    }
    expect(wire.requests, isEmpty);
  });

  test('unexpected redirect target or tag fails before a second origin is contacted', () async {
    for (final url in [
      'http://release-assets.githubusercontent.com/x',
      'https://githubusercontent.com.evil.example/x',
      'https://a@a.githubusercontent.com/x',
      'https://a.githubusercontent.com:8443/x',
    ]) {
      final wire = FakeHttp({
        lookup: (_, _) => textResponse(_release()),
        '$_api/assets/2': (_, _) => textResponse('', status: 302, headers: {'location': url}),
      });
      await expectLater(_http(wire).get(githubReleaseAsset(_tag, _name)), throwsA(isA<HttpException>()));
      expect(wire.requests.length, 2);
    }
    final wire = FakeHttp({lookup: (_, _) => textResponse(_release(tag: 'v1.8.1'))});
    await expectLater(_http(wire).get(githubReleaseAsset(_tag, _name)), throwsFormatException);
    expect(wire.requests.length, 1);
  });
}

void _settingsTests() {
  testWidgets('About saves once, checks immediately and clears without echoing the old token', (tester) async {
    final storage = _Storage();
    final controller = _Update();
    usePhoneSurface(tester);
    await tester.pumpWidget(
      goldenApp(
        home: const Scaffold(body: SingleChildScrollView(child: AppUpdateTiles())),
        brightness: Brightness.light,
        overrides: [
          appUpdateProvider.overrideWith(() => controller),
          privateUpdateStorageProvider.overrideWithValue(storage),
        ],
      ),
    );
    await tester.pumpAndSettle();
    final access = find.text(appL10n.privateUpdateAccess);
    if (!privateUpdates) {
      expect(access, findsNothing);
      return;
    }
    await tester.tap(access);
    await tester.pumpAndSettle();
    final input = find.byType(TextField);
    expect(tester.widget<TextField>(input).obscureText, isTrue);
    await tester.enterText(input, _token);
    await tester.tap(find.text(appL10n.commonSave));
    await tester.pumpAndSettle();
    expect(storage.saved, _token);
    expect(controller.checks, 1);
    await tester.tap(access);
    await tester.pumpAndSettle();
    expect(tester.widget<TextField>(input).controller!.text, isEmpty);
    await tester.tap(find.text(appL10n.commonClear));
    await tester.pumpAndSettle();
    expect(storage.saved, isNull);
    expect(controller.checks, 1);
  });
}
