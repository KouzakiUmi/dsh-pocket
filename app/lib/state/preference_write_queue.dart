import 'package:shared_preferences/shared_preferences.dart';

/// One queue per preference so unrelated controls can save independently.
class PreferenceWriteQueue {
  Future<void> _tail = Future.value();

  Future<void> save(Future<bool> Function(SharedPreferences prefs) write) {
    final result = _tail.then((_) async {
      await write(await SharedPreferences.getInstance());
    });
    // Report errors to this caller without blocking the next choice.
    _tail = result.catchError((Object _) {});
    return result;
  }
}
