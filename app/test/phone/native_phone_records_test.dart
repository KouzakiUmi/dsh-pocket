// ignore_for_file: depend_on_referenced_packages

import 'dart:async';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/phone/trace/phone_trace.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/artifacts.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/phone_state.dart';
import 'package:dsh_app/ui/common/native_panel_host.dart';
import 'package:dsh_app/ui/phone/action_log_page.dart';
import 'package:dsh_app/ui/phone/native_phone_records.dart';
import 'package:dsh_app/ui/phone/trace/phone_trace_page.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart';
import 'package:flutter_localizations/flutter_localizations.dart';
import 'package:flutter_test/flutter_test.dart';

import '../support/test_fonts.dart';
import 'support.dart';

class _Offline extends LocalConnectionController {
  @override
  Future<HostConnection?> build() async => null;
}

const _sampleTraceId = '00000000-0000-0000-0000-000000000001-1';
const _sampleTraceId2 = '00000000-0000-0000-0000-000000000002-1';

Widget _app(Widget child, {List<Override> overrides = const []}) => ProviderScope(
  overrides: overrides,
  child: MaterialApp(
    theme: withTestFonts(buildLightTheme()),
    locale: AppLocale.zhCN,
    supportedLocales: AppLocale.supported,
    localizationsDelegates: const [L10n.delegate, ...GlobalMaterialLocalizations.delegates],
    home: child,
  ),
);

void main() {
  testWidgets('nativePhoneRecordsModel encodes fixed keys, caps at 200 rows and is codec-safe', (tester) async {
    await tester.pumpWidget(
      _app(
        Builder(
          builder: (context) {
            final rows = List.generate(
              230,
              (i) => <String, Object>{
                'title': 'Row $i',
                'detail': 'Detail $i',
                'decision': i.isEven ? 'OK' : 'NO',
                'tone': i.isEven ? 0xFF16A34A : 0xFFDC2626,
              },
            );
            final model = nativePhoneRecordsModel(
              context: context,
              mode: 'traces',
              revision: 4,
              status: 'ready',
              subtitle: 'sub',
              empty: 'empty',
              emptyHint: 'hint',
              failed: 'failed',
              retry: 'retry',
              copy: 'copy',
              save: 'save',
              busy: 2,
              rows: rows,
            );
            expect(model['mode'], 'traces');
            expect(model['revision'], 4);
            expect(model['status'], 'ready');
            expect(model['busy'], 2);
            expect((model['rows'] as List), hasLength(nativePhoneRecordsMaxRows));
            expect(
              const StandardMessageCodec().decodeMessage(const StandardMessageCodec().encodeMessage(model)),
              model,
            );

            final actions = phoneActionRecordsModel(
              context: context,
              log: [
                PhoneLogEntry(
                  tool: 'tap',
                  summary: 'Tap OK',
                  app: 'Maps',
                  decision: PhoneDecision.allowed,
                  time: DateTime(2026, 12, 21, 14, 30),
                ),
              ],
              revision: 1,
              status: 'ready',
            );
            expect(actions['mode'], 'actions');
            expect(((actions['rows'] as List).single as Map)['title'], 'Tap OK');

            final traces = phoneTraceRecordsModel(
              context: context,
              entries: const [
                PhoneTraceEntry(
                  traceId: _sampleTraceId,
                  taskId: 1,
                  startMs: 100,
                  endMs: 220,
                  completed: true,
                  callCount: 3,
                  callsTruncated: false,
                  waitsTruncated: false,
                ),
                PhoneTraceEntry(
                  traceId: _sampleTraceId2,
                  taskId: 2,
                  startMs: 300,
                  endMs: null,
                  completed: false,
                  callCount: 1,
                  callsTruncated: false,
                  waitsTruncated: false,
                ),
              ],
              revision: 2,
              status: 'ready',
              exportingTraceId: _sampleTraceId2,
            );
            expect(traces['mode'], 'traces');
            expect(traces['busy'], 1);
            return const SizedBox.shrink();
          },
        ),
      ),
    );
  });

  testWidgets('NativePanelHost retries after failure, resizes height and ignores stale callbacks', (tester) async {
    final messenger = tester.binding.defaultBinaryMessenger;
    final channels = <MethodChannel>[];
    final renders = <Map<Object?, Object?>>[];
    final actions = <MethodCall>[];
    final heights = <double>[];
    var failRender = true;
    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final id = (call.arguments as Map)['id'];
      final channel = MethodChannel('dsh/native/test_panel/$id');
      channels.add(channel);
      messenger.setMockMethodCallHandler(channel, (request) async {
        if (request.method == 'render') {
          renders.add((request.arguments as Map).cast<Object?, Object?>());
          if (failRender) throw PlatformException(code: 'render_failed');
        }
        return null;
      });
      return 10 + channels.length;
    });
    addTearDown(() {
      messenger.setMockMethodCallHandler(SystemChannels.platform_views, null);
      for (final channel in channels) {
        messenger.setMockMethodCallHandler(channel, null);
      }
    });

    await tester.pumpWidget(
      _app(
        Scaffold(
          body: NativePanelHost(
            viewType: 'dsh/native/test_panel',
            initialHeight: 560,
            onMeasuredHeight: heights.add,
            autoResize: true,
            retryKey: const ValueKey('test-retry'),
            model: const {'revision': 1},
            onAction: (call) async => actions.add(call),
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byKey(const ValueKey('test-retry')), findsOneWidget);

    failRender = false;
    await tester.tap(find.byKey(const ValueKey('test-retry')));
    await tester.pumpAndSettle();
    expect(channels, hasLength(2));
    expect(find.byType(AndroidView), findsOneWidget);

    // Late callbacks from the retired channel must be ignored.
    await messenger.handlePlatformMessage(
      channels.first.name,
      channels.first.codec.encodeMethodCall(const MethodCall('height', 900.0)),
      (_) {},
    );
    await messenger.handlePlatformMessage(
      channels.first.name,
      channels.first.codec.encodeMethodCall(const MethodCall('retry', 1)),
      (_) {},
    );
    await tester.pump();
    final boxBefore = tester.widget<SizedBox>(
      find.ancestor(of: find.byType(AndroidView), matching: find.byType(SizedBox)).first,
    );
    expect(boxBefore.height, 560.0);
    expect(heights, isEmpty);
    await messenger.handlePlatformMessage(
      channels.last.name,
      channels.last.codec.encodeMethodCall(const MethodCall('height', 560.0)),
      (_) {},
    );
    expect(heights, [560.0], reason: 'An exact estimate is still a measured size');
    expect(actions, isEmpty);

    await messenger.handlePlatformMessage(
      channels.last.name,
      channels.last.codec.encodeMethodCall(const MethodCall('height', 720.0)),
      (_) {},
    );
    await messenger.handlePlatformMessage(
      channels.last.name,
      channels.last.codec.encodeMethodCall(const MethodCall('retry', 1)),
      (_) {},
    );
    await tester.pump();
    final boxAfter = tester.widget<SizedBox>(
      find.ancestor(of: find.byType(AndroidView), matching: find.byType(SizedBox)).first,
    );
    expect(boxAfter.height, 720.0);
    expect(heights, [560.0, 720.0]);
    expect(actions.single.method, 'retry');
  });

  testWidgets('Android PhoneActionLogPage renders native records without Flutter fallback', (tester) async {
    final messenger = tester.binding.defaultBinaryMessenger;
    final channels = <MethodChannel>[];
    final renders = <Map<Object?, Object?>>[];
    var failRender = true;
    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final id = (call.arguments as Map)['id'];
      final channel = MethodChannel('$nativePhoneRecordsViewType/$id');
      channels.add(channel);
      messenger.setMockMethodCallHandler(channel, (request) async {
        if (request.method == 'render') {
          renders.add((request.arguments as Map).cast<Object?, Object?>());
          if (failRender) throw PlatformException(code: 'boom');
        }
        return null;
      });
      return 30 + channels.length;
    });
    addTearDown(() {
      messenger.setMockMethodCallHandler(SystemChannels.platform_views, null);
      for (final channel in channels) {
        messenger.setMockMethodCallHandler(channel, null);
      }
    });

    final native = FakePhoneNative()..install();
    await tester.pumpWidget(
      _app(const PhoneActionLogPage(), overrides: [operatingSystemProvider.overrideWithValue('android')]),
    );
    await tester.pumpAndSettle();
    expect(find.byType(ActionLogRow), findsNothing);
    expect(find.byKey(const ValueKey('native-phone-records-retry')), findsOneWidget);
    expect(native.callsOf('actionLog').last.arguments, {'limit': PhoneActionLogPage.limit});

    failRender = false;
    await tester.tap(find.byKey(const ValueKey('native-phone-records-retry')));
    await tester.pumpAndSettle();
    expect(find.byType(AndroidView), findsOneWidget);
    expect(renders.last['mode'], 'actions');
    expect(renders.last['status'], 'ready');
    expect((renders.last['rows'] as List), hasLength(4));

    final container = ProviderScope.containerOf(tester.element(find.byType(PhoneActionLogPage)), listen: false);
    messenger.setMockMethodCallHandler(phoneMethods, (call) async => throw PlatformException(code: 'offline'));
    await container.read(phoneProvider.notifier).refreshLog();
    await tester.pumpAndSettle();
    expect(renders.last['status'], 'error');
    expect(container.read(phoneProvider).log, hasLength(4));

    messenger.setMockMethodCallHandler(phoneMethods, (call) async => []);
    await messenger.handlePlatformMessage(
      channels.last.name,
      channels.last.codec.encodeMethodCall(MethodCall('retry', renders.last['revision'])),
      (_) {},
    );
    await tester.pumpAndSettle();
    expect(renders.last['status'], 'empty');
    expect(container.read(phoneProvider).log, isEmpty);
  });

  testWidgets('Android PhoneTracePage handles native copy/save, busy index, stale guard and retry', (tester) async {
    final messenger = tester.binding.defaultBinaryMessenger;
    final channels = <MethodChannel>[];
    final renders = <Map<Object?, Object?>>[];
    const traceChannel = MethodChannel('dsh/phone/trace');
    var listCount = 0;
    var holdRead = Completer<Map<Object?, Object?>>();
    final copied = <String>[];
    const trace = {
      'schema_version': 1,
      'source': 'runtime_counter',
      'session_id': 'PRIVATE-SESSION',
      'trace_id': _sampleTraceId,
      'task_id': 1,
      'start_ms': 100,
      'end_ms': 145,
      'completed': true,
      'call_count': 0,
      'calls_truncated': false,
      'waits_truncated': false,
      'calls': [],
      'user_waits': [],
    };
    messenger.setMockMethodCallHandler(SystemChannels.platform, (call) async {
      if (call.method == 'Clipboard.setData') copied.add((call.arguments as Map)['text'] as String);
      return null;
    });
    addTearDown(() => messenger.setMockMethodCallHandler(SystemChannels.platform, null));
    messenger.setMockMethodCallHandler(traceChannel, (call) async {
      if (call.method == 'list') {
        listCount++;
        if (listCount == 1) throw PlatformException(code: 'load_error');
        return [trace];
      }
      if (call.method == 'read') return holdRead.future;
      return null;
    });
    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final id = (call.arguments as Map)['id'];
      final channel = MethodChannel('$nativePhoneRecordsViewType/$id');
      channels.add(channel);
      messenger.setMockMethodCallHandler(channel, (request) async {
        if (request.method == 'render') {
          renders.add((request.arguments as Map).cast<Object?, Object?>());
        }
        return null;
      });
      return 50 + channels.length;
    });
    addTearDown(() {
      messenger.setMockMethodCallHandler(traceChannel, null);
      messenger.setMockMethodCallHandler(SystemChannels.platform_views, null);
      for (final channel in channels) {
        messenger.setMockMethodCallHandler(channel, null);
      }
    });

    await tester.pumpWidget(
      _app(
        const PhoneTracePage(),
        overrides: [
          operatingSystemProvider.overrideWithValue('android'),
          localConnectionProvider.overrideWith(_Offline.new),
          filesChannelProvider.overrideWithValue(const FilesChannel()),
        ],
      ),
    );
    await tester.pumpAndSettle();
    expect(renders.last['status'], 'error');
    final errorRevision = renders.last['revision'] as int;

    // Retry from native error state reloads the list.
    await messenger.handlePlatformMessage(
      channels.last.name,
      channels.last.codec.encodeMethodCall(MethodCall('retry', errorRevision)),
      (_) {},
    );
    await tester.pumpAndSettle();
    expect(renders.last['status'], 'ready');
    expect((renders.last['rows'] as List), hasLength(1));

    final readyRevision = renders.last['revision'] as int;
    // Stale revision and out-of-bounds indices are ignored.
    await messenger.handlePlatformMessage(
      channels.last.name,
      channels.last.codec.encodeMethodCall(MethodCall('copy', {'revision': readyRevision - 1, 'index': 0})),
      (_) {},
    );
    await messenger.handlePlatformMessage(
      channels.last.name,
      channels.last.codec.encodeMethodCall(MethodCall('copy', {'revision': readyRevision, 'index': 5})),
      (_) {},
    );
    await tester.pump();
    expect(renders.last['busy'], -1);

    // The method reply waits for the read, so inspect busy state before awaiting it.
    Future<void> sendAction(String method, Object? revision) => messenger.handlePlatformMessage(
      channels.last.name,
      channels.last.codec.encodeMethodCall(MethodCall(method, {'revision': revision, 'index': 0})),
      (_) {},
    );

    final copying = sendAction('copy', readyRevision);
    await tester.pump();
    expect(renders.last['busy'], 0);
    await sendAction('save', renders.last['revision']);
    holdRead.complete(trace);
    await copying;
    await tester.pumpAndSettle();
    expect(renders.last['busy'], -1);
    expect(copied.single, contains(_sampleTraceId));
    expect(copied.single, isNot(contains('PRIVATE-SESSION')));

    holdRead = Completer<Map<Object?, Object?>>();
    final lateCopy = sendAction('copy', renders.last['revision']);
    await tester.pump();
    expect(renders.last['busy'], 0);
    await tester.pumpWidget(const SizedBox.shrink());
    holdRead.complete(trace);
    await lateCopy;
    expect(copied, hasLength(1));
  });

  testWidgets('nativePhoneRecordsModel omits theme fields without a pack and encodes them with one', (tester) async {
    const pack = ThemePack(
      id: 'phone-theme',
      name: 'Phone Theme',
      palette: ThemePaletteSpec(
        dark: ThemeColorOverrides(
          primary: 0xFF33AA77,
          onPrimary: 0xFF0A1F16,
          cardFill: 0xFF1A2B24,
          hairline: 0xFF55BB88,
        ),
      ),
      shapes: ThemeShapeSpec(cornerStyle: ThemeCornerStyle.bevel, cardRadius: 12),
      typography: ThemeTypographySpec(uiFont: 'serif'),
    );

    Map<String, Object> capture(BuildContext context) => phoneActionRecordsModel(
      context: context,
      log: [
        PhoneLogEntry(
          tool: 'tap',
          summary: 'Tap OK',
          app: 'Maps',
          decision: PhoneDecision.allowed,
          time: DateTime(2026, 12, 21, 14, 30),
        ),
        PhoneLogEntry(
          tool: 'tap',
          summary: 'Tap Blocked',
          app: 'Maps',
          decision: PhoneDecision.blocked,
          time: DateTime(2026, 12, 21, 14, 31),
        ),
      ],
      revision: 1,
      status: 'ready',
    );

    late Map<String, Object> plain;
    await tester.pumpWidget(
      _app(
        Builder(
          builder: (context) {
            plain = capture(context);
            return const SizedBox.shrink();
          },
        ),
      ),
    );
    expect(plain.containsKey('cardStyle'), isFalse);
    expect(plain.containsKey('onAccent'), isFalse);
    expect(plain.containsKey('themeFont'), isFalse);
    expect(plain.containsKey('family'), isFalse);

    late Map<String, Object> themed;
    late Map<String, Object> themedTraces;
    late DshColors semantic;
    await tester.pumpWidget(
      MaterialApp(
        theme: withTestFonts(buildDarkTheme(themePack: pack)),
        themeAnimationDuration: Duration.zero,
        locale: AppLocale.zhCN,
        supportedLocales: AppLocale.supported,
        localizationsDelegates: const [L10n.delegate, ...GlobalMaterialLocalizations.delegates],
        home: Builder(
          builder: (context) {
            semantic = DshColors.of(context);
            themed = capture(context);
            themedTraces = phoneTraceRecordsModel(
              context: context,
              entries: const [
                PhoneTraceEntry(
                  traceId: _sampleTraceId,
                  taskId: 1,
                  startMs: 100,
                  endMs: 220,
                  completed: true,
                  callCount: 3,
                  callsTruncated: false,
                  waitsTruncated: false,
                ),
              ],
              revision: 2,
              status: 'ready',
            );
            return const SizedBox.shrink();
          },
        ),
      ),
    );
    final cardStyle = themed['cardStyle']! as Map<String, Object>;
    expect(cardStyle['shape'], 'bevel');
    expect(cardStyle['radius']! as num, greaterThan(0));
    expect(cardStyle['stroke'], isA<int>());
    expect(cardStyle['rim'], isA<int>());
    expect(cardStyle['width']! as num, greaterThanOrEqualTo(0.5));
    expect(themed['card'], 0xFF1A2B24);
    expect(themed['onAccent'], 0xFF0A1F16);
    expect(themed['family'], 'serif');
    expect(themedTraces['cardStyle'], cardStyle);
    expect(themedTraces['onAccent'], 0xFF0A1F16);
    expect(themedTraces['family'], 'serif');
    expect(
      const StandardMessageCodec().decodeMessage(const StandardMessageCodec().encodeMessage(themed)),
      themed,
    );
    final rows = themed['rows']! as List<Map<String, Object>>;
    expect(rows[0]['tone'], semantic.success.toARGB32());
    expect(rows[1]['tone'], semantic.danger.toARGB32());
  });
}
