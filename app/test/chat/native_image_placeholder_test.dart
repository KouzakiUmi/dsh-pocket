import 'dart:async';

import 'package:dsh_app/platform/native_panel.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/artifact_files.dart';
import 'package:dsh_app/state/artifacts.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/ui/chat/render/markdown_image.dart';
import 'package:dsh_app/ui/common/native_panel_host.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/scheduler.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';

import 'support/harness.dart';

const _type = 'dsh/native/message_image';
const _url = 'https://images.example/chart.png';
const _engine = 'http://127.0.0.1:3080';

ArtifactFiles _files() => ArtifactFiles(
  connection: HostConnection(
    client: DshClient.withCarrier(DshHttpCarrier(DshConnection(Uri.parse(_engine)))),
    isLocal: true,
  ),
  channel: const FilesChannel(),
);

class _Files extends Notifier<ArtifactFiles> {
  @override
  ArtifactFiles build() => _files();

  void reconnect() => state = _files();
}

final _filesProvider = NotifierProvider<_Files, ArtifactFiles>(_Files.new);

class _MemoryReader implements WorkspaceImageReader {
  @override
  Future<LoadedImage> read(String sessionId, String path) async => RasterImage(MemoryImage(Uint8List(1)));
}

class _PendingReader implements WorkspaceImageReader {
  final reads = <Completer<LoadedImage>>[];

  @override
  Future<LoadedImage> read(String sessionId, String path) {
    final read = Completer<LoadedImage>();
    reads.add(read);
    return read.future;
  }
}

void main() {
  setUpAll(loadTestFonts);
  final bus = TestWidgetsFlutterBinding.ensureInitialized().defaultBinaryMessenger;
  final channels = <MethodChannel>[];
  final models = <MethodChannel, Map>{};
  final requests = <Completer<http.Response>>[];
  late ValueNotifier<({String? url, double width, double? hint, double? hintHeight})> scene;
  final notifiedHeights = <double>[];
  final notificationPhases = <SchedulerPhase>[];
  late WorkspaceImageReader reader;

  setUp(() {
    scene = ValueNotifier((url: _url, width: 300.0, hint: null, hintHeight: null));
    reader = _MemoryReader();
    bus.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      expect(args['viewType'], _type);
      final channel = MethodChannel('$_type/${args['id']}');
      channels.add(channel);
      bus.setMockMethodCallHandler(channel, (call) async {
        expect(call.method, 'render');
        models[channel] = call.arguments as Map;
        return null;
      });
      return args['id'];
    });
  });

  tearDown(() {
    bus.setMockMethodCallHandler(SystemChannels.platform_views, null);
    for (final channel in channels) {
      bus.setMockMethodCallHandler(channel, null);
    }
    scene.dispose();
    channels.clear();
    models.clear();
    requests.clear();
    notifiedHeights.clear();
    notificationPhases.clear();
  });

  Future<void> mount(WidgetTester tester, {String platform = 'android'}) async {
    usePhoneView(tester);
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: NotificationListener<NativePanelResizeNotification>(
            onNotification: (_) {
              notificationPhases.add(WidgetsBinding.instance.schedulerPhase);
              final image = find.byType(MarkdownImage);
              if (image.evaluate().isNotEmpty) notifiedHeights.add(tester.getSize(image).height);
              return false;
            },
            child: SingleChildScrollView(
              child: ValueListenableBuilder(
                valueListenable: scene,
                builder: (context, value, _) => Align(
                  alignment: Alignment.topLeft,
                  child: SizedBox(
                    width: value.width,
                    child: value.url == null
                        ? const SizedBox.shrink()
                        : MarkdownImage(url: value.url!, width: value.hint, height: value.hintHeight ?? value.hint),
                  ),
                ),
              ),
            ),
          ),
        ),
        overrides: [
          operatingSystemProvider.overrideWithValue(platform),
          artifactFilesProvider.overrideWith((ref) => ref.watch(_filesProvider)),
          engineImageReaderProvider.overrideWith((ref) => CachedImageReader(reader)),
          markdownImageClientProvider.overrideWithValue(
            () => MockClient((_) {
              final request = Completer<http.Response>();
              requests.add(request);
              return request.future;
            }),
          ),
        ],
      ),
    );
    await tester.pump();
  }

  Future<void> show(WidgetTester tester, String? url, {double width = 300, double? hint, double? hintHeight}) async {
    scene.value = (url: url, width: width, hint: hint, hintHeight: hintHeight);
    await tester.pump();
    await tester.pump();
  }

  Future<void> load(WidgetTester tester) async {
    requests.last.complete(http.Response.bytes([1, 2, 3], 200));
    await pumpFrames(tester);
    expect(find.byType(NativePanelHost), findsOneWidget);
  }

  Future<void> height(WidgetTester tester, double value, {MethodChannel? channel}) async {
    final target = channel ?? channels.last;
    await bus.handlePlatformMessage(target.name, target.codec.encodeMethodCall(MethodCall('height', value)), (_) {});
    await tester.pump();
  }

  double tileHeight(WidgetTester tester) => tester.getSize(find.byType(MarkdownImage)).height;

  Future<void> finish(WidgetTester tester) async {
    await tester.pumpWidget(const SizedBox.shrink());
    for (final request in requests) {
      if (!request.isCompleted) request.complete(http.Response.bytes([1], 200));
    }
    await tester.pump();
  }

  for (final dimensions in [
    (width: 200.0, hint: 600.0, height: 300.0, expected: 100.0),
    (width: 300.0, hint: 100.0, height: 800.0, expected: 480.0),
    (width: 200.0, hint: 600.0, height: 1800.0, expected: 480.0),
  ]) {
    testWidgets('first load preserves constrained WxH height $dimensions', (tester) async {
      await mount(tester);
      await show(tester, null);
      await show(tester, _url, width: dimensions.width, hint: dimensions.hint, hintHeight: dimensions.height);
      expect(tileHeight(tester), dimensions.expected);
      await load(tester);
      expect(tester.widget<NativePanelHost>(find.byType(NativePanelHost)).initialHeight, dimensions.expected);
      expect(tileHeight(tester), dimensions.expected);
      expect(notificationPhases, isNot(contains(SchedulerPhase.persistentCallbacks)));
      await finish(tester);
    });
  }

  testWidgets('download error and retry notify with the old layout before replacement', (tester) async {
    await mount(tester);
    expect(notifiedHeights, isEmpty);
    requests.last.complete(http.Response('failed', 500));
    await tester.pump();
    await tester.pump();
    expect(notifiedHeights, [225]);
    final failedHeight = tileHeight(tester);
    final retry = tester
        .widget<GestureDetector>(
          find.ancestor(of: find.textContaining('重试').last, matching: find.byType(GestureDetector)).first,
        )
        .onTap!;
    await tester.tap(find.textContaining('重试').last);
    expect(notifiedHeights.last, failedHeight);
    await tester.pump();
    await tester.pump();
    expect(tileHeight(tester), 225);
    expect(requests, hasLength(2));
    expect(notificationPhases, isNot(contains(SchedulerPhase.persistentCallbacks)));
    final count = notifiedHeights.length;
    retry(); // This attempt has already been retried.
    await tester.pump();
    expect(notifiedHeights, hasLength(count));
    expect(requests, hasLength(2));
    await show(tester, 'https://images.example/replaced.png');
    retry(); // The element now belongs to a different source.
    await tester.pump();
    expect(notifiedHeights, hasLength(count));
    expect(requests, hasLength(3));
    await show(tester, null);
    retry(); // A retained action from a removed tile must be inert.
    expect(notifiedHeights, hasLength(count));
    expect(tester.takeException(), isNull);
    await finish(tester);
  });

  testWidgets('measured height outranks explicit hint after recreation', (tester) async {
    await mount(tester);
    await show(tester, null);
    await show(tester, _url, width: 200, hint: 600, hintHeight: 300);
    await load(tester);
    await height(tester, 67);
    await show(tester, null);
    await show(tester, _url, width: 200, hint: 600, hintHeight: 300);
    expect(tileHeight(tester), 67);
    await load(tester);
    expect(tester.widget<NativePanelHost>(find.byType(NativePanelHost)).initialHeight, 67);
    await finish(tester);
  });

  testWidgets('decode error notifies once and rejects stale or duplicate callbacks', (tester) async {
    await mount(tester);
    await load(tester);
    final channel = channels.last;
    final revision = models[channel]!['revision'] as int;
    notifiedHeights.clear();
    Future<void> error(int value) async {
      await bus.handlePlatformMessage(
        channel.name,
        channel.codec.encodeMethodCall(MethodCall('error', {'revision': value})),
        (_) {},
      );
      await tester.pump();
    }

    await error(revision - 1);
    expect(notifiedHeights, isEmpty);
    await error(revision);
    expect(notifiedHeights, [225]);
    await error(revision);
    expect(notifiedHeights, hasLength(1));
    final failedHeight = tileHeight(tester);
    await tester.tap(find.textContaining('重试').last);
    expect(notifiedHeights.last, failedHeight);
    await tester.pump();
    await tester.pump();
    await error(revision);
    expect(notifiedHeights, hasLength(2));
    expect(tester.takeException(), isNull);
    await finish(tester);
  });

  testWidgets('late failed download for an unmounted source emits no resize', (tester) async {
    await mount(tester);
    final old = requests.last;
    await show(tester, 'https://images.example/new.png');
    old.complete(http.Response('failed', 500));
    await tester.pump();
    expect(notifiedHeights, isEmpty);
    expect(tester.takeException(), isNull);
    await finish(tester);
  });

  for (final platform in ['android', 'linux']) {
    testWidgets('engine failure and retry notify only on Android ($platform)', (tester) async {
      final pending = _PendingReader();
      reader = pending;
      await mount(tester, platform: platform);
      await show(tester, '$_engine/api/image.png');
      pending.reads.single.completeError(const ArtifactError('offline'));
      await tester.pump();
      await tester.pump();
      expect(notifiedHeights, platform == 'android' ? [225] : isEmpty);
      await tester.tap(find.textContaining('重试').last);
      await tester.pump();
      await tester.pump();
      expect(notifiedHeights.length, platform == 'android' ? 2 : 0);
      await show(tester, null);
      pending.reads.last.completeError(const ArtifactError('offline'));
      await tester.pump();
      expect(notifiedHeights.length, platform == 'android' ? 2 : 0);
      expect(notificationPhases, isNot(contains(SchedulerPhase.persistentCallbacks)));
      expect(tester.takeException(), isNull);
      await finish(tester);
    });
  }

  testWidgets('recreated image retains measured height while downloading and creating native view', (tester) async {
    await mount(tester);
    await load(tester);
    await height(tester, 117);
    expect(tileHeight(tester), 117);
    final retired = channels.last;
    await show(tester, null);
    await height(tester, 400, channel: retired);
    await show(tester, _url);
    expect(tileHeight(tester), 117);
    expect(find.byType(NativePanelHost), findsNothing);
    await load(tester);
    expect(tester.widget<NativePanelHost>(find.byType(NativePanelHost)).initialHeight, 117);
    expect(tileHeight(tester), 117);
    expect(requests, hasLength(2)); // Dimensions never replace the image read.
    expect(tester.takeException(), isNull);
    await finish(tester);
  });

  testWidgets('sources, available width and explicit size constraints have separate measurements', (tester) async {
    await mount(tester);
    await load(tester);
    await height(tester, 111);
    final retired = channels.last;
    await show(tester, _url, width: 200);
    await height(tester, 333, channel: retired);
    await height(tester, 83);
    expect(models[channels.last]!['maxWidth'], 200);
    await show(tester, null);
    await show(tester, _url, width: 200);
    expect(tileHeight(tester), 83);
    await show(tester, null);
    await show(tester, _url);
    expect(tileHeight(tester), 111);
    await show(tester, null);
    await show(tester, 'https://images.example/other.png');
    expect(tileHeight(tester), 225);
    await show(tester, null);
    await show(tester, _url, hint: 100);
    expect(tileHeight(tester), 100);
    await finish(tester);
  });

  testWidgets('replacement connection cannot inherit dimensions from the previous client', (tester) async {
    await mount(tester);
    await load(tester);
    await height(tester, 91);
    final container = ProviderScope.containerOf(tester.element(find.byType(MarkdownImage)));
    await show(tester, null);
    container.read(_filesProvider.notifier).reconnect();
    await tester.pump();
    await show(tester, _url);
    expect(tileHeight(tester), 225);
    await finish(tester);
  });

  testWidgets('non-finite and oversized measurements do not replace the last usable dimensions', (tester) async {
    await mount(tester);
    await load(tester);
    await height(tester, 96);
    await height(tester, double.nan);
    await height(tester, double.infinity);
    await height(tester, 900);
    await show(tester, null);
    await show(tester, _url);
    expect(tileHeight(tester), 96);
    await finish(tester);
  });

  testWidgets('a late download for a removed source cannot seed another tile', (tester) async {
    await mount(tester);
    final oldRequest = requests.last;
    await show(tester, 'https://images.example/replacement.png');
    oldRequest.complete(http.Response.bytes([1], 200));
    await tester.pump();
    expect(find.byType(NativePanelHost), findsNothing);
    await load(tester);
    await height(tester, 72);
    await show(tester, null);
    await show(tester, _url);
    expect(tileHeight(tester), 225);
    await finish(tester);
  });

  testWidgets('data images reuse sizes only for the same decoded source', (tester) async {
    const first = 'data:image/png;base64,AQID';
    const second = 'data:image/png;base64,BAUG';
    await mount(tester);
    scene.value = (url: first, width: 300, hint: null, hintHeight: null);
    await tester.pump();
    expect(find.byType(NativePanelHost), findsOneWidget);
    expect(notifiedHeights, isEmpty);
    await pumpFrames(tester);
    await height(tester, 137);
    await show(tester, second);
    await pumpFrames(tester);
    expect(tileHeight(tester), 225);
    await show(tester, first);
    await pumpFrames(tester);
    expect(tileHeight(tester), 137);
    await finish(tester);
  });

  testWidgets('dimension cache evicts the oldest source after 256 measured entries', (tester) async {
    await mount(tester);
    await load(tester);
    await height(tester, 71);
    for (var i = 0; i < 256; i++) {
      await show(tester, 'https://images.example/chart-$i.png');
      await load(tester);
      await height(tester, 85);
    }
    await show(tester, null);
    await show(tester, _url);
    expect(tileHeight(tester), 225);
    await show(tester, null);
    await show(tester, 'https://images.example/chart-255.png');
    expect(tileHeight(tester), 85);
    await finish(tester);
  });

  testWidgets('inline emoji neither reads nor writes block-image height cache', (tester) async {
    const emoji = '$_engine/api/dsh-emoji/assets/pack/1/face.png';
    await mount(tester);
    await show(tester, emoji, hint: 100); // Explicit dimensions opt out of emoji sizing.
    await pumpFrames(tester);
    await height(tester, 79);
    await show(tester, null);
    await show(tester, emoji);
    await pumpFrames(tester);
    final host = tester.widget<NativePanelHost>(find.byType(NativePanelHost));
    final side = models[channels.last]!['maxHeight'] as double;
    expect(host.initialHeight, side);
    expect(side, isNot(79));
    await height(tester, 13);
    await show(tester, null);
    await show(tester, emoji);
    await pumpFrames(tester);
    expect(tester.widget<NativePanelHost>(find.byType(NativePanelHost)).initialHeight, side);
    expect(tester.takeException(), isNull);
    await finish(tester);
  });
}
