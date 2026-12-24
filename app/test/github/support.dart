import 'dart:async';
import 'dart:convert';

import 'package:dsh_app/github/github_http.dart';
import 'package:dsh_app/state/github_account_state.dart';
import 'package:dsh_app/update/update_http.dart';
import 'package:flutter_test/flutter_test.dart';

typedef GitHubTestRoute = FutureOr<UpdateHttpResponse> Function(
  String method,
  Uri url,
  Map<String, String> headers,
  List<int>? body,
);

class FakeGitHubHttp extends GitHubHttp {
  FakeGitHubHttp(this.route);
  GitHubTestRoute route;
  final requests = <({String method, Uri url, Map<String, String> headers, List<int>? body})>[];

  @override
  Future<UpdateHttpResponse> request(
    String method,
    Uri url, {
    Map<String, String> headers = const {},
    List<int>? body,
    Duration timeout = const Duration(seconds: 30),
  }) async {
    requests.add((method: method, url: url, headers: Map.of(headers), body: body == null ? null : List.of(body)));
    return route(method, url, headers, body);
  }
}

UpdateHttpResponse githubJsonResponse(Object? json, {int status = 200, Map<String, String> headers = const {}}) {
  final bytes = utf8.encode(jsonEncode(json));
  return UpdateHttpResponse(status: status, contentLength: bytes.length, headers: headers, body: Stream.value(bytes));
}

const githubSignedOut = GitHubAccountState(phase: GitHubAccountPhase.signedOut);

GitHubAccountState githubSignedIn({GitHubAccountCredential? credential, int userId = 42}) => GitHubAccountState(
  phase: GitHubAccountPhase.signedIn,
  credential: credential ?? const GitHubAccountCredential('TEST_ONLY_KEY_A'),
  id: userId,
  login: userId == null ? null : 'test-user',
);

/// Holds a fixed account state instead of reading secure storage or GitHub.
class GitHubTestAccountController extends GitHubAccountController {
  GitHubTestAccountController(this.initial, {super.storageKey = 'test.github.account'});
  final GitHubAccountState initial;
  int signInStarts = 0;

  @override
  GitHubAccountState build() => initial;

  void emit(GitHubAccountState value) => state = value;

  @override
  Future<void> startSignIn() async {
    signInStarts++;
    state = const GitHubAccountState(
      phase: GitHubAccountPhase.awaitingCode,
      userCode: 'TEST-CODE',
      verificationUri: Uri.parse('https://github.com/login/device'),
    );
  }

  @override
  Future<GitHubAccountCredential?> ensureFresh({bool force = false, bool validate = false}) async =>
      state.phase == GitHubAccountPhase.signedIn ? state.credential : null;
}

class TestTimer implements Timer {
  TestTimer(this.delay, this.callback);
  final Duration delay;
  final void Function() callback;
  bool _active = true;

  @override
  void cancel() => _active = false;
  @override
  bool get isActive => _active;
  @override
  int get tick => 0;

  void fire() {
    if (!_active) return;
    _active = false;
    callback();
  }
}

class TestTimers {
  final scheduled = <TestTimer>[];

  Timer call(Duration delay, void Function() callback) {
    final timer = TestTimer(delay, callback);
    scheduled.add(timer);
    return timer;
  }

  List<TestTimer> get active => scheduled.where((timer) => timer.isActive).toList();

  Future<void> fireNext() async {
    active.first.fire();
    await pumpEventQueue(times: 50);
  }
}
