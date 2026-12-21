import 'dart:async';
import 'dart:ui' show Brightness, Color;

import 'package:dsh_app/state/table_tint_state.dart';
import 'package:dsh_app/ui/theme/table_tint.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:shared_preferences_platform_interface/shared_preferences_platform_interface.dart';

class _SlowStore extends InMemorySharedPreferencesStore {
  _SlowStore() : super.withData({});

  final release = Completer<void>();
  int writes = 0;

  @override
  Future<bool> setValue(String type, String key, Object value) async {
    if (++writes == 1) await release.future;
    return super.setValue(type, key, value);
  }
}

void main() {
  // 三档只差在两个填充上：表头永远给一个色（透明也算），隔行给不给。
  const header = Color(0xFF112233);
  const stripe = Color(0x0A000000);

  group('tableTintFills', () {
    test('follow keeps the header fill and draws no stripes', () {
      final fills = tableTintFills(TableTint.follow, headerColor: header, stripeColor: stripe);
      expect(fills.header, header);
      expect(fills.stripe, isNull);
    });

    test('fill paints both the header and the stripes', () {
      final fills = tableTintFills(TableTint.fill, headerColor: header, stripeColor: stripe);
      expect(fills.header, header);
      expect(fills.stripe, stripe);
    });

    test('none is transparent, not null', () {
      // TableStyle 把 null 当成"用主题默认值"，所以"不铺"必须是显式透明。
      final fills = tableTintFills(TableTint.none, headerColor: header, stripeColor: stripe);
      expect(fills.header, transparentFill);
      expect(fills.header.a, 0);
      expect(fills.stripe, isNull);
    });
  });

  test('theme fills match reply contrast with and without a wallpaper', () {
    for (final theme in [buildLightTheme(), buildDarkTheme()]) {
      final dark = theme.brightness == Brightness.dark;
      final ink = theme.colorScheme.onSurface;
      final surfaces = theme.extension<DshSurfaces>()!;
      final wallpaper = theme.copyWith(
        extensions: [theme.extension<DshColors>()!, surfaces.forWallpaper(theme.brightness)],
      );
      final plain = tableTintColors(theme, TableTint.fill);
      final guarded = tableTintColors(wallpaper, TableTint.fill);
      expect(plain.header, theme.extension<DshColors>()!.codeWellHeader);
      expect(guarded.header, ink.withValues(alpha: dark ? 0.10 : 0.08));
      expect(plain.stripe, ink.withValues(alpha: dark ? 0.06 : 0.05));
      expect(guarded.stripe, plain.stripe);
      expect(tableTintColors(wallpaper, TableTint.none).header, transparentFill);
    }
  });

  group('TableTint storage', () {
    setUp(() => SharedPreferences.setMockInitialValues({}));

    test('an explicit choice during startup wins over a pending stored value', () async {
      SharedPreferences.setMockInitialValues({TableTintController.key: 'fill'});
      final container = ProviderContainer();
      addTearDown(container.dispose);
      expect(container.read(tableTintProvider), TableTint.follow);
      await container.read(tableTintProvider.notifier).set(TableTint.follow);
      await pumpEventQueue();
      expect(container.read(tableTintProvider), TableTint.follow);
      expect((await SharedPreferences.getInstance()).getString(TableTintController.key), 'follow');
    });

    test('rapid changes keep the last tint even when the first write is slow', () async {
      final previous = SharedPreferencesStorePlatform.instance;
      final store = _SlowStore();
      SharedPreferencesStorePlatform.instance = store;
      addTearDown(() {
        if (!store.release.isCompleted) store.release.complete();
        SharedPreferencesStorePlatform.instance = previous;
      });
      final container = ProviderContainer();
      addTearDown(container.dispose);
      final controller = container.read(tableTintProvider.notifier);
      await pumpEventQueue();
      final first = controller.set(TableTint.fill);
      await pumpEventQueue();
      expect(store.writes, 1);
      final second = controller.set(TableTint.none);
      await pumpEventQueue();
      expect(container.read(tableTintProvider), TableTint.none);
      store.release.complete();
      await Future.wait([first, second]);
      expect((await store.getAll())['flutter.${TableTintController.key}'], 'none');
    });

    test('every value round-trips through its stored name', () {
      for (final tint in TableTint.values) {
        expect(TableTint.values.asNameMap()[tint.name], tint);
      }
    });

    test('an unknown stored name falls back to follow', () {
      expect(TableTint.values.asNameMap()['nope'] ?? TableTint.follow, TableTint.follow);
    });
  });
}
