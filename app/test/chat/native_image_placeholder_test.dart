import 'dart:async';

import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/artifact_files.dart';
import 'package:dsh_app/state/artifacts.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/ui/chat/render/markdown_image.dart';
import 'package:dsh_app/ui/common/native_panel_host.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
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

void main() {
  setUpAll(loadTestFonts);
  final bus = TestWidgetsFlutterBinding.ensureInitialized().defaultBinaryMessenger;
  final channels = <MethodChannel>[];
  final models = <MethodChannel, Map>{};
  final requests = <Completer<http.Response>>[];
  late ValueNotifier<({String? url, double width, double? hint})> scene;

  setUp(() {
    scene = ValueNotifier((url: _url, width: 300.0, hint: null));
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
  });

  Future<void> mount(WidgetTester tester) async {
    usePhoneView(tester);
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: SingleChildScrollView(
            child: ValueListenableBuilder(
              valueListenable: scene,
              builder: (context, value, _) => Align(
                alignment: Alignment.topLeft,
                child: SizedBox(
                  width: value.width,
                  child: value.url == null
                      ? const SizedBox.shrink()
                      : MarkdownImage(url: value.url!, width: value.hint, height: value.hint),
                ),
              ),
            ),
          ),
        ),
        overrides: [
          operatingSystemProvider.overrideWithValue('android'),
          artifactFilesProvider.overrideWith((ref) => ref.watch(_filesProvider)),
          engineImageReaderProvider.overrideWith((ref) => CachedImageReader(_MemoryReader())),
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

  Future<void> show(WidgetTester tester, String? url, {double width = 300, double? hint}) async {
    scene.value = (url: url, width: width, hint: hint);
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
    await show(tester, first);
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
