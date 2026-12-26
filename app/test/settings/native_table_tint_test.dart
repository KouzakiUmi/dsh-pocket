import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/table_tint_state.dart';
import 'package:dsh_app/ui/chat/render/markdown_body.dart';
import 'package:dsh_app/ui/settings/table_tint_section.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

const _viewType = 'dsh/native/table_tint';
const _errorKey = ValueKey('native-table-tint-error');
const _retryKey = ValueKey('native-table-tint-retry');

class _NativeTint {
  _NativeTint(this.messenger) {
    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final arguments = call.arguments as Map;
      expect(arguments['viewType'], _viewType);
      final channel = MethodChannel('$_viewType/${arguments['id']}');
      channels.add(channel);
      messenger.setMockMethodCallHandler(channel, (request) async {
        if (request.method == 'render') {
          renders.add((request.arguments as Map).cast<Object?, Object?>());
          if (failRender) throw PlatformException(code: 'render_failed');
        }
        return null;
      });
      return 910 + channels.length;
    });
  }

  final TestDefaultBinaryMessenger messenger;
  final channels = <MethodChannel>[];
  final renders = <Map<Object?, Object?>>[];
  bool failRender = false;

  Future<void> emit(WidgetTester tester, int epoch, int seq, String id, {MethodChannel? channel}) async {
    final target = channel ?? channels.last;
    await messenger.handlePlatformMessage(
      target.name,
      target.codec.encodeMethodCall(MethodCall('select', {'viewEpoch': epoch, 'seq': seq, 'id': id})),
      (_) {},
    );
    await tester.pump();
  }

  void dispose() {
    for (final channel in [SystemChannels.platform_views, ...channels]) {
      messenger.setMockMethodCallHandler(channel, null);
    }
  }
}

Future<ProviderContainer> _pump(
  WidgetTester tester, {
  String platform = 'android',
  ThemeData? theme,
  Widget child = const TableTintSection(),
}) async {
  await tester.pumpWidget(
    ProviderScope(
      overrides: [operatingSystemProvider.overrideWithValue(platform)],
      child: MaterialApp(
        locale: AppLocale.zhCN,
        localizationsDelegates: L10n.localizationsDelegates,
        supportedLocales: AppLocale.supported,
        theme: theme ?? buildLightTheme(),
        builder: (context, child) =>
            MediaQuery(data: MediaQuery.of(context).copyWith(disableAnimations: true), child: child!),
        home: Scaffold(body: SingleChildScrollView(child: child)),
      ),
    ),
  );
  await tester.pumpAndSettle();
  return ProviderScope.containerOf(tester.element(find.byType(TableTintSection)), listen: false);
}

Future<String?> _stored() async => (await SharedPreferences.getInstance()).getString(TableTintController.key);

void main() {
  setUp(() => SharedPreferences.setMockInitialValues({}));

  testWidgets('restores the saved tint and acknowledges a first tap on the selected row', (tester) async {
    SharedPreferences.setMockInitialValues({TableTintController.key: 'fill'});
    final native = _NativeTint(tester.binding.defaultBinaryMessenger);
    addTearDown(native.dispose);
    final container = await _pump(tester);
    expect(native.renders.last['selected'], 'fill');
    expect(container.read(tableTintProvider), TableTint.fill);
    await native.emit(tester, 1, 1, 'fill');
    expect(native.renders.last['revision'], 1);
    await native.emit(tester, 1, 2, 'none');
    expect(await _stored(), 'none');

    await tester.pumpWidget(const SizedBox.shrink());
    await (await SharedPreferences.getInstance()).reload();
    final reopened = await _pump(tester);
    expect(reopened.read(tableTintProvider), TableTint.none);
    expect(native.renders.last['selected'], 'none');
    expect(native.renders.last['revision'], 0);
  });

  testWidgets('Android model carries theme ARGB previews and selections persist', (tester) async {
    final native = _NativeTint(tester.binding.defaultBinaryMessenger);
    addTearDown(native.dispose);
    final container = await _pump(tester);
    expect(find.byType(AndroidView), findsOneWidget);
    expect(find.byKey(const ValueKey('table-tint-follow')), findsNothing);

    final context = tester.element(find.byType(TableTintSection));
    final l10n = context.l10n;
    final colors = Theme.of(context).colorScheme;
    final header = DshColors.of(context).codeWellHeader.toARGB32();
    final stripe = colors.onSurface.withValues(alpha: 0.05).toARGB32();
    final model = native.renders.last;
    expect(model, {
      'viewEpoch': 1,
      'revision': 0,
      'selected': 'follow',
      'rows': [
        for (final tint in TableTint.values)
          {
            'id': tint.name,
            'title': switch (tint) {
              TableTint.follow => l10n.hubTableTintFollow,
              TableTint.fill => l10n.hubTableTintFill,
              TableTint.none => l10n.hubTableTintNone,
            },
            'detail': switch (tint) {
              TableTint.follow => l10n.hubTableTintFollowHint,
              TableTint.fill => l10n.hubTableTintFillHint,
              TableTint.none => l10n.hubTableTintNoneHint,
            },
            'header': tint == TableTint.none ? 0 : header,
            'stripe': tint == TableTint.fill ? stripe : null,
          },
      ],
      'fg': colors.onSurface.toARGB32(),
      'muted': colors.onSurfaceVariant.toARGB32(),
      'accent': colors.primary.toARGB32(),
      'divider': colors.outlineVariant.toARGB32(),
    });
    expect(const StandardMessageCodec().decodeMessage(const StandardMessageCodec().encodeMessage(model)), model);

    await tester.binding.defaultBinaryMessenger.handlePlatformMessage(
      native.channels.single.name,
      native.channels.single.codec.encodeMethodCall(const MethodCall('height', 287.0)),
      (_) {},
    );
    await tester.pump();
    final box = tester.widget<SizedBox>(
      find.ancestor(of: find.byType(AndroidView), matching: find.byType(SizedBox)).first,
    );
    expect(box.height, 287.0);

    await native.emit(tester, 1, 1, 'fill');
    expect(native.renders.last['revision'], 1);
    expect(native.renders.last['selected'], 'fill');
    expect(container.read(tableTintProvider), TableTint.fill);
    expect(await _stored(), 'fill');

    await native.emit(tester, 1, 2, 'none');
    expect(native.renders.last['revision'], 2);
    expect(native.renders.last['selected'], 'none');
    expect(container.read(tableTintProvider), TableTint.none);
    expect(await _stored(), 'none');

    // A repeated or gapped action cannot overwrite the last confirmed choice.
    await native.emit(tester, 1, 2, 'follow');
    await native.emit(tester, 1, 4, 'follow');
    expect(native.renders.last['revision'], 2);
    expect(container.read(tableTintProvider), TableTint.none);
    await native.emit(tester, 1, 3, 'follow');
    expect(native.renders.last['revision'], 3);
    expect(container.read(tableTintProvider), TableTint.follow);
    expect(await _stored(), 'follow');
  });

  testWidgets('native previews match a mounted reply table as tint changes over dark wallpaper', (tester) async {
    final native = _NativeTint(tester.binding.defaultBinaryMessenger);
    addTearDown(native.dispose);
    final theme = buildDarkTheme();
    final surfaces = theme.extension<DshSurfaces>()!.forWallpaper(Brightness.dark);
    await _pump(
      tester,
      theme: theme.copyWith(
        extensions: [
          for (final extension in theme.extensions.values)
            if (extension is DshSurfaces) surfaces else extension,
        ],
      ),
      child: const Column(
        children: [
          TableTintSection(),
          MarkdownBody(text: '| A | B |\n| --- | --- |\n| a | b |\n| c | d |', selectable: false),
        ],
      ),
    );

    void checkReply(String id) {
      final model = native.renders.last;
      expect(model['selected'], id);
      final preview = (model['rows'] as List).cast<Map>().singleWhere((row) => row['id'] == id);
      final rows = tester.widget<Table>(find.byType(Table)).children;
      expect(rows, hasLength(3));
      int? color(int index) => (rows[index].decoration as BoxDecoration?)?.color?.toARGB32();
      expect(color(0), preview['header']);
      expect(color(1), isNull);
      expect(color(2), preview['stripe']);
    }

    checkReply('follow');
    await native.emit(tester, 1, 1, 'fill');
    checkReply('fill');
    await native.emit(tester, 1, 2, 'none');
    checkReply('none');
    await native.emit(tester, 1, 3, 'follow');
    checkReply('follow');
  });

  testWidgets('render retry isolates retired, stale, unknown and gapped actions', (tester) async {
    final native = _NativeTint(tester.binding.defaultBinaryMessenger)..failRender = true;
    addTearDown(native.dispose);
    final container = await _pump(tester);
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byKey(_errorKey), findsOneWidget);
    expect(find.byKey(_retryKey), findsOneWidget);
    await native.emit(tester, 1, 1, 'fill', channel: native.channels.first);
    expect(container.read(tableTintProvider), TableTint.follow);

    native.failRender = false;
    await tester.tap(find.byKey(_retryKey));
    await tester.pumpAndSettle();
    expect(native.channels, hasLength(2));
    expect(native.renders.last['viewEpoch'], 2);
    expect(native.renders.last['revision'], 0);

    await native.emit(tester, 2, 1, 'fill', channel: native.channels.first);
    await native.emit(tester, 1, 1, 'fill');
    await native.emit(tester, 2, 1, 'missing');
    await native.emit(tester, 2, 3, 'none');
    expect(native.renders.last['revision'], 0);
    expect(container.read(tableTintProvider), TableTint.follow);
    expect(await _stored(), isNull);

    await native.emit(tester, 2, 1, 'fill');
    expect(native.renders.last['revision'], 1);
    expect(container.read(tableTintProvider), TableTint.fill);
    await native.emit(tester, 2, 1, 'none');
    await native.emit(tester, 2, 3, 'none');
    expect(native.renders.last['revision'], 1);
    expect(container.read(tableTintProvider), TableTint.fill);

    await native.emit(tester, 2, 2, 'none');
    expect(native.renders.last['revision'], 2);
    expect(container.read(tableTintProvider), TableTint.none);
    expect(await _stored(), 'none');
  });

  testWidgets('covered selections are dropped and route recovery starts a fresh revision', (tester) async {
    final native = _NativeTint(tester.binding.defaultBinaryMessenger);
    addTearDown(native.dispose);
    final container = await _pump(tester);
    await native.emit(tester, 1, 1, 'fill');
    expect(container.read(tableTintProvider), TableTint.fill);
    final channels = native.channels.length;

    final navigator = Navigator.of(tester.element(find.byType(TableTintSection)));
    unawaited(navigator.push(MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('覆盖页面')))));
    await tester.pumpAndSettle();
    await native.emit(tester, 1, 2, 'none');
    expect(find.text('覆盖页面'), findsOneWidget);
    expect(native.renders.last['revision'], 1);
    expect(container.read(tableTintProvider), TableTint.fill);

    navigator.pop();
    await tester.pumpAndSettle();
    expect(native.channels, hasLength(channels));
    expect(native.renders.last['viewEpoch'], 2);
    expect(native.renders.last['revision'], 0);
    expect(native.renders.last['selected'], 'fill');
    await native.emit(tester, 1, 2, 'none');
    expect(native.renders.last['revision'], 0);
    expect(container.read(tableTintProvider), TableTint.fill);

    await native.emit(tester, 2, 1, 'none');
    expect(native.renders.last['revision'], 1);
    expect(container.read(tableTintProvider), TableTint.none);
    expect(await _stored(), 'none');
  });

  testWidgets('non-Android keeps the original three settings rows and saves', (tester) async {
    final native = _NativeTint(tester.binding.defaultBinaryMessenger);
    addTearDown(native.dispose);
    final container = await _pump(tester, platform: 'ohos');
    expect(native.channels, isEmpty);
    expect(find.byType(AndroidView), findsNothing);
    for (final tint in TableTint.values) {
      expect(find.byKey(ValueKey('table-tint-${tint.name}')), findsOneWidget);
    }

    await tester.tap(find.byKey(const ValueKey('table-tint-fill')));
    await tester.pumpAndSettle();
    expect(container.read(tableTintProvider), TableTint.fill);
    expect(await _stored(), 'fill');
    await tester.tap(find.byKey(const ValueKey('table-tint-none')));
    await tester.pumpAndSettle();
    expect(container.read(tableTintProvider), TableTint.none);
    expect(await _stored(), 'none');
  });
}
