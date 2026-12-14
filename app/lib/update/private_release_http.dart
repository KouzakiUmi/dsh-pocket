import 'dart:convert';
import 'dart:io';

import 'update_config.dart';
import 'update_http.dart';

bool isPrivateReleaseRepo(String repo) =>
    RegExp(r'^[a-zA-Z0-9][a-zA-Z0-9-]*/[a-zA-Z0-9_][a-zA-Z0-9._-]*$').hasMatch(repo) &&
    repo.toLowerCase() != publicApkRepo.toLowerCase();

/// Resolve stable URLs at download time. Tokens and signed CDN URLs must
/// never become part of a cached offer.
class PrivateReleaseHttp implements UpdateHttp {
  PrivateReleaseHttp(this.readToken, {UpdateHttp? transport})
    : _transport = transport ?? IoUpdateHttp(followRedirects: false);

  final Future<String?> Function() readToken;
  final UpdateHttp _transport;
  static const _api = 'https://api.github.com/repos/$updateRepo/releases';
  static final _filename = RegExp(r'^[a-zA-Z0-9][a-zA-Z0-9_.+-]*$');

  @override
  Future<UpdateHttpResponse> get(
    Uri url, {
    Map<String, String> headers = const {},
    Duration timeout = const Duration(seconds: 15),
  }) async {
    if (!privateUpdates || !isPrivateReleaseRepo(updateRepo)) {
      throw const HttpException('Private updates require a configured GitHub repository');
    }
    final latest = url == githubLatestAsset(updateManifestName);
    final parts = url.pathSegments;
    final tagged =
        parts.length == 6 &&
        _filename.hasMatch(parts[4]) &&
        _filename.hasMatch(parts[5]) &&
        url == githubReleaseAsset(parts[4], parts[5]);
    if (!latest && !tagged) throw const HttpException('Unexpected private update URL');

    final token = (await readToken())?.trim();
    if (token == null || token.isEmpty) {
      return UpdateHttpResponse(status: HttpStatus.unauthorized, body: const Stream.empty());
    }
    final apiHeaders = {
      'authorization': 'Bearer $token',
      'x-github-api-version': '2022-11-28',
      'accept': 'application/vnd.github+json',
      'cache-control': 'no-cache',
    };
    final tagPath = latest ? '' : Uri.encodeComponent(parts[4]);
    final release = await _transport.get(
      latest ? githubLatestApi : Uri.parse('$_api/tags/$tagPath'),
      headers: apiHeaders,
      timeout: timeout,
    );
    if (release.status != HttpStatus.ok) return release;
    final meta = jsonDecode(await release.text(timeout: timeout)) as Map;
    final tag = meta['tag_name'];
    if (tag is! String ||
        !_filename.hasMatch(tag) ||
        (!latest && tag != parts[4]) ||
        meta['draft'] != false ||
        meta['prerelease'] != false) {
      throw const FormatException('Invalid private release');
    }
    final name = latest ? updateManifestName : parts[5];
    final asset = (meta['assets'] as List).whereType<Map>().where((a) => a['name'] == name).singleOrNull;
    final id = asset?['id'];
    if (id is! int || id <= 0) {
      return UpdateHttpResponse(status: HttpStatus.notFound, body: const Stream.empty());
    }
    final download = {'accept': 'application/octet-stream', 'accept-encoding': 'identity', 'range': ?headers['range']};
    final response = await _transport.get(
      Uri.parse('$_api/assets/$id'),
      headers: {...apiHeaders, ...download},
      timeout: timeout,
    );
    if (response.status != HttpStatus.found) return response;
    await response.discard();
    // GitHub can stream the asset or redirect it. Only the API request
    // carries credentials, even if the redirect also belongs to GitHub.
    final cdn = Uri.tryParse(response.headers['location'] ?? '');
    if (cdn == null ||
        cdn.scheme != 'https' ||
        cdn.port != 443 ||
        cdn.userInfo.isNotEmpty ||
        !cdn.host.endsWith('.githubusercontent.com')) {
      throw const HttpException('Invalid release asset redirect');
    }
    return _transport.get(cdn, headers: download, timeout: timeout);
  }
}
