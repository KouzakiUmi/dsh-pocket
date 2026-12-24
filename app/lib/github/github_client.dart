import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';

import '../update/update_http.dart';

/// Stable GitHub API/device-flow errors. Never retain a response body, token,
/// request URL or local path in an exception.
class GitHubException implements Exception {
  const GitHubException(this.code, {this.status});
  final String code;
  final int? status;
  @override
  String toString() => 'GitHubException($code)';
}

Never githubInvalid([String code = 'github_bad_response']) => throw GitHubException(code);

bool githubText(Object? value, int cap) =>
    value is String &&
    value.trim().isNotEmpty &&
    value.runes.length <= cap &&
    !value.runes.any((r) => r < 32 || r >= 0xd800 && r <= 0xdfff);

Map<String, Object?> githubMap(Object? value) {
  if (value is! Map<String, Object?>) githubInvalid();
  return value;
}

/// Decodes one bounded JSON response. Oversized or malformed responses are
/// discarded when possible and always become the same stable error.
Future<Object?> githubResponseJson(UpdateHttpResponse response, {int maxBytes = 1024 * 1024}) async {
  if (response.contentLength != null && response.contentLength! > maxBytes) {
    await response.discard();
    githubInvalid();
  }
  final bytes = BytesBuilder(copy: false);
  await for (final chunk in response.body.timeout(const Duration(seconds: 30))) {
    if (bytes.length + chunk.length > maxBytes) {
      githubInvalid();
    }
    bytes.add(chunk);
  }
  try {
    return jsonDecode(utf8.decode(bytes.takeBytes()));
  } on FormatException {
    githubInvalid();
  }
}

GitHubException githubTransportError(Object error) {
  if (error is GitHubException) return error;
  if (error is TimeoutException) return const GitHubException('github_timeout');
  if (error is SocketException || error is HttpException) return const GitHubException('github_network');
  if (error is FileSystemException) return const GitHubException('github_storage');
  return const GitHubException('github_bad_response');
}
