// The project's star count on GitHub, for the foot of 来过的日子, asked only
// when the calendar opens: nothing is sent while nobody looks.

import 'dart:convert';

import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:http/http.dart' as http;

import '../update/update_config.dart' show projectRepo;

/// Null until a count has come.
final githubStarsProvider = NotifierProvider<GithubStars, int?>(GithubStars.new);

class GithubStars extends Notifier<int?> {
  DateTime? _asked;

  @override
  int? build() => null;

  /// Asks at most once in ten minutes, answered or not. Offline, or with
  /// neither in reach, the last count stays.
  Future<void> refresh() async {
    final now = DateTime.now();
    final asked = _asked;
    if (asked != null && now.difference(asked) < const Duration(minutes: 10)) return;
    _asked = now;
    final stars = await _count();
    if (stars != null && ref.mounted) state = stars;
  }

  static Future<int?> _count() async {
    try {
      final url = Uri.https('api.github.com', '/repos/$projectRepo');
      final response = await http.get(url).timeout(const Duration(seconds: 10));
      if (response.statusCode != 200) return null;
      final stars = (jsonDecode(response.body) as Map<String, Object?>)['stargazers_count'];
      return stars is int && stars >= 0 ? stars : null;
    } on Object {
      return null;
    }
  }
}
