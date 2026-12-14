import 'dart:convert';

import 'package:dsh_app/state/github_stars_state.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';

/// Refreshes once with [answer] standing in for the network; returns the URLs requested.
Future<List<String>> _refresh(ProviderContainer container, http.Response Function(Uri url) answer) async {
  final asked = <String>[];
  await http.runWithClient(
    () => container.read(githubStarsProvider.notifier).refresh(),
    () => MockClient((request) async {
      asked.add(request.url.toString());
      return answer(request.url);
    }),
  );
  return asked;
}

void main() {
  test('fetches the Pocket source repository star count without consulting the upstream share host', () async {
    final container = ProviderContainer();
    addTearDown(container.dispose);
    final asked = await _refresh(container, (_) => http.Response(jsonEncode({'stargazers_count': 42}), 200));
    expect(container.read(githubStarsProvider), 42);
    expect(asked, ['https://api.github.com/repos/KouzakiUmi/dsh-pocket']);
  });

  test('asks at most once in ten minutes, answered or not', () async {
    final container = ProviderContainer();
    addTearDown(container.dispose);
    expect(await _refresh(container, (_) => http.Response('', 503)), hasLength(1));
    expect(container.read(githubStarsProvider), isNull);
    expect(await _refresh(container, (_) => http.Response(jsonEncode({'stars': 1}), 200)), isEmpty);
  });
}
