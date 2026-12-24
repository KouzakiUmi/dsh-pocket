import 'dart:async';
import 'dart:io';

import '../update/update_http.dart';
import 'github_client.dart' show githubInvalid;

/// No-redirect transport shared by GitHub's OAuth and API endpoints. A test can
/// replace it without opening a network connection.
abstract class GitHubHttp implements UpdateHttp {
  Future<UpdateHttpResponse> request(
    String method,
    Uri url, {
    Map<String, String> headers = const {},
    List<int>? body,
    Duration timeout = const Duration(seconds: 30),
  });
  @override
  Future<UpdateHttpResponse> get(
    Uri url, {
    Map<String, String> headers = const {},
    Duration timeout = const Duration(seconds: 15),
  }) => request('GET', url, headers: headers, timeout: timeout);
  void close() {}
}

bool _isGitHubUrl(Uri url) =>
    url.scheme == 'https' &&
    !url.hasPort &&
    url.userInfo.isEmpty &&
    !url.hasFragment &&
    (url.host == 'github.com' || url.host == 'api.github.com');

/// One transport per GitHub origin. Only github.com and api.github.com are
/// accepted; redirects are returned to the caller rather than followed.
class IoGitHubHttp extends GitHubHttp {
  IoGitHubHttp(Uri origin, {HttpClient? client})
    : origin = _checkedOrigin(origin),
      _client = (client ?? HttpClient())
        ..connectionTimeout = const Duration(seconds: 10)
        ..idleTimeout = const Duration(seconds: 5)
        ..autoUncompress = false
        ..userAgent = 'dsh-app-github';

  static Uri _checkedOrigin(Uri value) {
    if (!_isGitHubUrl(value) || value.hasQuery || value.path.isNotEmpty && value.path != '/') {
      githubInvalid('github_untrusted_origin');
    }
    return Uri.https(value.host, '/');
  }

  final Uri origin;
  final HttpClient _client;

  @override
  Future<UpdateHttpResponse> request(
    String method,
    Uri url, {
    Map<String, String> headers = const {},
    List<int>? body,
    Duration timeout = const Duration(seconds: 30),
  }) => _request(method, url, headers: headers, body: body, timeout: timeout);

  Future<UpdateHttpResponse> _request(
    String method,
    Uri url, {
    required Map<String, String> headers,
    List<int>? body,
    required Duration timeout,
  }) async {
    if (!_isGitHubUrl(url) || url.origin != origin.origin || url.userInfo.isNotEmpty || url.hasFragment) {
      githubInvalid('github_untrusted_origin');
    }
    var abandoned = false;
    HttpClientRequest? request;
    try {
      final opened = await _client
          .openUrl(method, url)
          .then((value) {
            // Future.timeout does not cancel openUrl. A late connection must not
            // keep an abandoned request/socket alive after the caller has failed.
            if (abandoned) value.abort();
            return value;
          })
          .timeout(
            timeout,
            onTimeout: () {
              abandoned = true;
              throw TimeoutException('github_timeout');
            },
          );
      request = opened;
      opened.followRedirects = false;
      opened.headers.set('accept-encoding', 'identity');
      headers.forEach(opened.headers.set);
      Future<HttpClientResponse> send() async {
        final payload = body;
        if (payload != null) {
          opened.contentLength = payload.length;
          opened.add(payload);
        }
        return await opened.close();
      }

      // One budget covers the complete request body and response headers.
      final response = await send().timeout(
        timeout,
        onTimeout: () {
          abandoned = true;
          throw TimeoutException('github_timeout');
        },
      );
      final responseHeaders = <String, String>{};
      response.headers.forEach((name, values) => responseHeaders[name.toLowerCase()] = values.join(', '));
      return UpdateHttpResponse(
        status: response.statusCode,
        headers: responseHeaders,
        contentLength: response.contentLength >= 0 ? response.contentLength : null,
        body: response,
      );
    } on Object {
      abandoned = true;
      request?.abort();
      rethrow;
    }
  }

  @override
  void close() => _client.close(force: true);
}
