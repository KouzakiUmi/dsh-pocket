import 'package:flutter/widgets.dart';

/// Process-lifetime memory-pressure wiring for native chat caches. Callbacks
/// only clear module-level caches; they never retain a State or BuildContext.
final _cacheClears = <VoidCallback>{};
final _pressureObserver = _NativeCachePressure();
bool _watching = false;

void watchNativeChatCacheMemory(VoidCallback clear) {
  _cacheClears.add(clear);
  if (_watching) return;
  _watching = true;
  WidgetsBinding.instance.addObserver(_pressureObserver);
}

final class _NativeCachePressure extends WidgetsBindingObserver {
  @override
  void didHaveMemoryPressure() {
    for (final clear in _cacheClears.toList(growable: false)) {
      clear();
    }
  }
}
