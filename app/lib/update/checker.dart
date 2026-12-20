import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'release.dart';
import 'update_config.dart';
import 'update_http.dart';
import 'version.dart';

/// Why no endpoint could say what the latest release is.
enum CheckFailure {
  /// No connection, DNS, timeout, TLS.
  network,

  /// GitHub API rate limit (403/429 with the limit spent).
  rateLimited,

  /// 404 everywhere: no release yet, or the repository is private.
  noRelease,

  /// The private channel needs a valid repository credential.
  accessDenied,

  /// Answered, but not with a usable release.
  badResponse,
}

sealed class CheckResult {
  const CheckResult();
}

final class CheckFound extends CheckResult {
  const CheckFound(this.release, this.endpoint);

  final ReleaseInfo release;

  /// The endpoint that reported the selected release.
  final UpdateEndpoint endpoint;
}

final class CheckFailed extends CheckResult {
  const CheckFailed(this.failure, {this.attempts = const []});

  final CheckFailure failure;

  /// Endpoint id → what went wrong, in order.
  final List<(String, CheckFailure)> attempts;
}

/// Finds the newest release reported by the available metadata endpoints.
class UpdateChecker {
  const UpdateChecker({required this.http, required this.sources, this.userAgent});

  final UpdateHttp http;
  final UpdateSources sources;

  /// Sent to the beta channel only ([updaterUserAgent]); the other sources
  /// get the plain [updaterAgent].
  final String? userAgent;

  static const _timeout = Duration(seconds: 12);

  Future<CheckResult> check({String? preferred, AppVersion? installed}) async {
    final endpoints = sources.metadataEndpoints(preferred: preferred);
    final attempts = <(String, CheckFailure)>[];
    CheckFound? latest;

    void collect(UpdateEndpoint endpoint, Object outcome) {
      switch (outcome) {
        case ReleaseInfo release:
          if (latest == null || release.version.isNewerThan(latest!.release.version)) {
            latest = CheckFound(release, endpoint);
          }
        case CheckFailure failure:
          attempts.add((endpoint.id, failure));
      }
    }

    // Compare official manifests in parallel. A stale but reachable source
    // must not hide a newer release from another official source.
    final official = endpoints.where((e) => e.kind == EndpointKind.manifest && !e.isAccelerator).toList();
    final results = await Future.wait(official.map(_try));
    for (var i = 0; i < official.length; i++) {
      collect(official[i], results[i]);
    }
    // The API and the direct GitHub manifest point to the same release. Only
    // spend API quota when GitHub's manifest was unavailable.
    final githubAnswered = official.indexWhere((e) => e.mirrorId == UpdateMirror.github.id);
    if (githubAnswered < 0 || results[githubAnswered] is! ReleaseInfo) {
      for (final endpoint in endpoints.where((e) => e.kind == EndpointKind.githubApi)) {
        collect(endpoint, await _try(endpoint));
      }
    }
    // Only a failed transport or exhausted quota can trigger discovery.
    // Never try to replace a malformed API offer or a private channel.
    if (publicRootUpdates &&
        sources.githubApkOnly &&
        latest == null &&
        attempts.any((a) => a.$2 == CheckFailure.rateLimited || a.$2 == CheckFailure.network)) {
      final fallback = UpdateEndpoint(
        id: 'github:latest',
        kind: EndpointKind.githubApi,
        url: githubReleasesPage,
        mirrorId: UpdateMirror.github.id,
      );
      const budget = Duration(seconds: 8);
      collect(
        fallback,
        await _publicFallback(installed, budget).timeout(budget, onTimeout: () => CheckFailure.network),
      );
    }
    // Unofficial mirrors keep checks working when all official routes fail,
    // but cannot override a release established by an official source.
    if (latest == null) {
      final mirrors = endpoints.where((e) => e.isAccelerator).toList();
      final results = await Future.wait(mirrors.map(_try));
      for (var i = 0; i < mirrors.length; i++) {
        collect(mirrors[i], results[i]);
      }
    }
    final result = latest;
    if (result == null) return CheckFailed(_summarize(attempts.map((a) => a.$2)), attempts: attempts);
    if (!sources.githubApkOnly || installed == null || !result.release.version.isNewerThan(installed)) return result;
    final enriched = await _pocketDelta(result.release);
    return CheckFound(enriched, result.endpoint);
  }

  /// GitHub's web redirect selects the stable tag independently of API quota.
  /// It can confirm the installed version, but cannot authorize a download.
  Future<Object> _publicFallback(AppVersion? installed, Duration budget) async {
    final elapsed = Stopwatch()..start();
    Duration remaining() => budget - elapsed.elapsed;
    const headers = {'cache-control': 'no-cache'};
    try {
      final page = await http.get(githubReleasesPage, headers: headers, timeout: budget);
      unawaited(page.discard());
      final location = page.headers['location'];
      const prefix = 'https://github.com/$publicApkRepo/releases/tag/';
      if (page.status != HttpStatus.found || location == null || !location.startsWith(prefix)) {
        return CheckFailure.badResponse;
      }
      final tag = location.substring(prefix.length).replaceFirst('%2B', '+');
      final version = AppVersion.tryParse(tag);
      if (version == null || tag != 'v$version' || version.isPreRelease || (version.build ?? 0) <= 0) {
        return CheckFailure.badResponse;
      }
      if (version == installed) {
        return ReleaseInfo(version: version, tag: tag, apks: const {});
      }
      if (installed != null && !version.isNewerThan(installed)) return CheckFailure.badResponse;
      if (remaining() <= Duration.zero) return CheckFailure.network;
      final snapshot = await http.get(
        pocketDeltaAsset(tag, pocketReleaseSnapshotName),
        headers: const {...headers, 'accept': 'application/json'},
        timeout: remaining(),
      );
      if (snapshot.status != HttpStatus.ok || remaining() <= Duration.zero) {
        unawaited(snapshot.discard());
        return CheckFailure.badResponse;
      }
      final json = await _readJson(snapshot, remaining(), 512 * 1024);
      final release = parseGithubRelease(json, apkOnly: true);
      return release.tag == tag ? release : CheckFailure.badResponse;
    } on FormatException {
      return CheckFailure.badResponse;
    } on TypeError {
      return CheckFailure.badResponse;
    } on Object {
      return CheckFailure.network;
    }
  }

  /// Check only the exact companion asset for the trusted stable tag. It is
  /// optional (including old releases) and must not slow down checks much.
  Future<ReleaseInfo> _pocketDelta(ReleaseInfo stable) async {
    const budget = Duration(seconds: 3);
    try {
      Future<ReleaseInfo> read() async {
        final time = Stopwatch()..start();
        final response = await http.get(
          pocketDeltaAsset(stable.tag, pocketDeltaManifestName),
          headers: const {'accept': 'application/json'},
          timeout: budget,
        );
        if (response.status != HttpStatus.ok || time.elapsed >= budget) {
          unawaited(response.discard());
          return stable;
        }
        return stable.withPocketDeltaManifest(await _readJson(response, budget - time.elapsed, 16 * 1024));
      }

      return await read().timeout(budget);
    } on Object {
      return stable;
    }
  }

  // One deadline for the entire body, even if a peer keeps trickling bytes.
  static Future<Object?> _readJson(UpdateHttpResponse response, Duration budget, int limit) async {
    final body = StreamIterator(response.body);
    Future<Object?> read() async {
      final bytes = <int>[];
      while (await body.moveNext()) {
        if (body.current.length > limit - bytes.length) throw const FormatException('Oversized update metadata');
        bytes.addAll(body.current);
      }
      return jsonDecode(utf8.decode(bytes));
    }

    try {
      return await read().timeout(budget);
    } finally {
      unawaited(body.cancel().catchError((Object _) {}));
    }
  }

  /// Rate limiting wins (it tells the person "later" for sure); 404 only
  /// when every endpoint said so; otherwise network unless something answered
  /// with garbage.
  static CheckFailure _summarize(Iterable<CheckFailure> failures) {
    final all = failures.toSet();
    if (all.contains(CheckFailure.rateLimited)) return CheckFailure.rateLimited;
    if (all.length == 1 && all.single == CheckFailure.noRelease) return CheckFailure.noRelease;
    if (all.contains(CheckFailure.accessDenied)) return CheckFailure.accessDenied;
    if (all.contains(CheckFailure.badResponse)) return CheckFailure.badResponse;
    if (all.isEmpty) return CheckFailure.noRelease;
    return CheckFailure.network;
  }

  Future<Object> _try(UpdateEndpoint endpoint) async {
    final UpdateHttpResponse response;
    try {
      response = await http.get(
        endpoint.url,
        headers: {
          ...endpoint.kind == EndpointKind.githubApi
              ? const {'accept': 'application/vnd.github+json', 'x-github-api-version': '2022-11-28'}
              : const {'accept': 'application/json'},
          'cache-control': 'no-cache',
          ...endpoint.headers,
          if (userAgent case final agent? when endpoint.id == UpdateChannel.endpointId) 'user-agent': agent,
        },
        timeout: _timeout,
      );
    } on Object {
      // SocketException, TimeoutException, HandshakeException, HttpException…
      return CheckFailure.network;
    }
    if (response.status != HttpStatus.ok) {
      await response.discard();
      return switch (response.status) {
        429 => CheckFailure.rateLimited,
        403
            when response.headers['x-ratelimit-remaining'] == '0' ||
                (endpoint.kind == EndpointKind.githubApi && response.headers.containsKey('retry-after')) =>
          CheckFailure.rateLimited,
        401 || 403 when privateUpdates => CheckFailure.accessDenied,
        404 => CheckFailure.noRelease,
        >= 500 => CheckFailure.network,
        _ => CheckFailure.badResponse,
      };
    }
    final String body;
    try {
      body = await response.text(timeout: _timeout);
    } on Object {
      return CheckFailure.network;
    }
    try {
      final json = jsonDecode(body);
      return switch (endpoint.kind) {
        EndpointKind.githubApi => parseGithubRelease(json, apkOnly: sources.githubApkOnly),
        EndpointKind.manifest => parseUpdateManifest(json, base: endpoint.url),
      };
    } on Object {
      // FormatException, or a TypeError from a field of the wrong type. Some
      // mirrors answer 200 with an HTML error page.
      return CheckFailure.badResponse;
    }
  }
}
