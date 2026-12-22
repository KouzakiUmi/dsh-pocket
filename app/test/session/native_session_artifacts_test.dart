import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/artifact_files.dart';
import 'package:dsh_app/state/artifacts.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/settings_state.dart';
import 'package:dsh_app/ui/chat/artifact_preview.dart';
import 'package:dsh_app/ui/chat/widgets/artifact_card.dart';
import 'package:dsh_app/ui/common/empty_view.dart';
import 'package:dsh_app/ui/common/native_action_panel.dart';
import 'package:dsh_app/ui/session/session_artifacts.dart';
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_app/ui/share/share_panel.dart';
import 'package:dsh_app/ui/shell/page_frame.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/legacy.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart' show loadTestFonts, mockClipboard;
import '../engine_settings/support.dart' as engine;
import '../shell/golden_harness.dart' show FakeSettings, loadGoldenFonts;

final _connection = StateProvider<AsyncValue<HostConnection?>>((ref) => const AsyncData(null));

List<Map<String, Object?>> _maps(Object? value) => [
  for (final item in value as List? ?? const []) Map<String, Object?>.from(item as Map),
];

/// The existing settings page and action panel, on their real channels. Tests
/// emit the same row/pick calls as Kotlin, including stale view revisions.
class _NativeViews {
  _NativeViews(this.tester) {
    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      final type = args['viewType'];
      expect(type, anyOf('dsh/native/settings_page', 'dsh/native/action_panel'));
      final channel = MethodChannel('$type/${args['id']}');
      messenger.setMockMethodCallHandler(channel, (render) async {
        expect(render.method, 'render');
        final model = Map<String, Object?>.from(render.arguments as Map);
        if (type == 'dsh/native/settings_page') {
          if (failSettings) throw PlatformException(code: 'render_failure');
          settings = model;
          settingsChannel = channel;
        } else {
          if (failAction) throw PlatformException(code: 'render_failure');
          action = model;
          actionChannel = channel;
        }
        return null;
      });
      addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
      return args['id'];
    });
    addTearDown(() => messenger.setMockMethodCallHandler(SystemChannels.platform_views, null));
  }

  final WidgetTester tester;
  final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  bool failSettings = false;
  bool failAction = false;
  Map<String, Object?>? settings;
  Map<String, Object?>? action;
  MethodChannel? settingsChannel;
  MethodChannel? actionChannel;

  List<Map<String, Object?>> get settingsGroups => _maps(settings?['groups']);
  List<Map<String, Object?>> get settingsRows => [for (final group in settingsGroups) ..._maps(group['rows'])];

  Map<String, Object?> fileRow(String name) =>
      settingsRows.firstWhere((row) => row['title'] == name && !('${row['id']}'.endsWith('-actions')));

  String moreId(String name) => '${fileRow(name)['id']}-actions';

  List<Map<String, Object?>> actionRows() => [for (final group in _maps(action?['groups'])) ..._maps(group['rows'])];

  Future<void> _emit(MethodChannel channel, String method, Map<String, Object?> args) async {
    await messenger.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(MethodCall(method, args)),
      (_) {},
    );
    await engine.flush(tester);
  }

  Future<void> settingsTap(String id, {MethodChannel? channel, int? epoch, Object? value = true}) async {
    final target = channel ?? settingsChannel;
    expect(target, isNotNull);
    await _emit(target!, 'row', {'viewEpoch': epoch ?? settings!['viewEpoch'], 'id': id, 'value': value});
  }

  Future<void> actionPick(String label, {MethodChannel? channel, int? revision}) async {
    final target = channel ?? actionChannel;
    expect(target, isNotNull);
    final rows = actionRows();
    final index = rows.indexWhere((row) => row['label'] == label);
    expect(index, greaterThanOrEqualTo(0), reason: 'No native action labelled $label in $rows');
    await _emit(target!, 'pick', {'revision': revision ?? action!['revision'], 'group': 0, 'index': index});
  }
}

class _Files extends ArtifactFiles {
  _Files(HostConnection? connection, {this.fetch = true})
    : super(connection: connection, channel: const FilesChannel(), operatingSystem: 'android');

  bool fetch;
  final opens = <Map<String, Object?>>[];
  final saves = <Artifact>[];
  final materialized = <Artifact>[];
  Future<void>? saveGate;
  Object? saveError;
  File? preview;

  @override
  bool get canFetch => fetch;

  @override
  bool get canConvertOffice => false;

  @override
  Future<void> open(
    String sessionId,
    Artifact artifact, {
    bool chooser = false,
    void Function(double?)? onProgress,
  }) async {
    opens.add({'sessionId': sessionId, 'artifact': artifact, 'chooser': chooser});
    onProgress?.call(null);
  }

  @override
  Future<String> saveToDownloads(String sessionId, Artifact artifact, {void Function(double?)? onProgress}) async {
    saves.add(artifact);
    onProgress?.call(0.4);
    await saveGate;
    if (saveError case final error?) throw error;
    return 'Download/DSH-Go/${artifact.name}';
  }

  @override
  Future<File> materialize(
    String sessionId,
    Artifact artifact, {
    void Function(double?)? onProgress,
    int maxBytes = maxRemoteArtifactBytes,
    bool asked = false,
  }) async {
    materialized.add(artifact);
    onProgress?.call(1);
    return preview!;
  }

  @override
  Future<ImageProvider?> thumbnail(String sessionId, String path, {int? turn}) async => null;
}

HostConnection _host(String hostId) => HostConnection(
  client: DshClient(DshConnection(Uri.parse('http://127.0.0.1:9/$hostId'))),
  isLocal: true,
  hostId: hostId,
);

const _pdf = Artifact(
  path: '/root/workspace/out/report.pdf',
  origin: ArtifactOrigin.delivered,
  turn: 2,
  description: '2026 Q3 销售汇总',
);
const _image = Artifact(path: '/root/workspace/out/chart.png', origin: ArtifactOrigin.written, turn: 1);
const _download = Artifact(path: '/sdcard/Download/already.pdf', origin: ArtifactOrigin.linked, turn: 1);
const _archive = Artifact(path: '/root/workspace/out/data.bin', origin: ArtifactOrigin.delivered, turn: 2);
const _groups = [
  TurnArtifacts(turn: 1, endSeq: 10, files: [_pdf]),
  TurnArtifacts(turn: 2, endSeq: 20, files: [_pdf]),
  TurnArtifacts(turn: 3, endSeq: 30, files: [_image]),
];

List<Override> _overrides(
  _Files files, {
  String os = 'android',
  List<TurnArtifacts> groups = _groups,
  StateProvider<AsyncValue<HostConnection?>>? connection,
  bool overrideFiles = true,
}) => [
  operatingSystemProvider.overrideWithValue(os),
  activeConnectionProvider.overrideWith((ref) => ref.watch(connection ?? _connection)),
  if (overrideFiles) artifactFilesProvider.overrideWithValue(files),
  sessionArtifactsProvider('s1').overrideWithValue(groups),
  settingsProvider.overrideWith(() => FakeSettings(AppSettings(loaded: true))),
];

List<Override> _hostOverrides(
  _Files files,
  _Files other,
  StateProvider<AsyncValue<HostConnection?>> connection,
  List<TurnArtifacts> groups,
) => [
  operatingSystemProvider.overrideWithValue('android'),
  activeConnectionProvider.overrideWith((ref) => ref.watch(connection)),
  artifactFilesProvider.overrideWith(
    (ref) => ref.watch(activeConnectionProvider).value?.client == files.connection?.client ? files : other,
  ),
  sessionArtifactsProvider('s1').overrideWithValue(groups),
  settingsProvider.overrideWith(() => FakeSettings(AppSettings(loaded: true))),
];

Future<void> _pump(WidgetTester tester, Widget page, List<Override> overrides) async {
  await engine.pumpPage(tester, page, overrides: overrides, height: 1000);
  addTearDown(() async {
    await tester.pumpWidget(const SizedBox.shrink());
    await tester.pump();
  });
}

void main() {
  final zh = lookupL10n(AppLocale.zhCN);
  late Directory temporary;

  setUpAll(loadGoldenFonts);
  setUpAll(loadTestFonts);
  setUp(() {
    SharedPreferences.setMockInitialValues({});
    temporary = Directory.systemTemp.createTempSync('native-artifacts-test-');
    final png = base64Decode(
      'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=',
    );
    File('${temporary.path}/chart.png').writeAsBytesSync(png);
  });
  tearDown(() {
    AppLocale.use(AppLocale.zhCN);
    temporary.deleteSync(recursive: true);
  });

  testWidgets('Android owns the full page and preserves newest-first turn grouping and deduplication', (tester) async {
    final views = _NativeViews(tester);
    final files = _Files(_host('a'))..preview = File('${temporary.path}/chart.png');
    await _pump(tester, const SessionArtifactsPage(sessionId: 's1'), _overrides(files));

    expect(find.byType(NativeSettingsPage), findsOneWidget);
    expect(find.byType(AndroidView), findsOneWidget);
    expect(find.byType(AppPage), findsNothing);
    expect(find.byType(ArtifactTile), findsNothing);
    expect(views.settings!['title'], zh.featuresArtifactsTitle);
    expect(views.settings!['subtitle'], zh.featuresArtifactsTotal(2), reason: 'the repeated path counts once');
    expect(views.settingsGroups.map((group) => group['title']), [
      zh.featuresArtifactsGeneratedTurn(3),
      zh.featuresArtifactsDeliveredTurn(2),
      zh.featuresArtifactsDeliveredTurn(1),
    ]);
    expect(views.settingsRows.map((row) => row['title']), [
      _image.name,
      zh.chatMoreActions,
      _pdf.name,
      zh.chatMoreActions,
      _pdf.name,
      zh.chatMoreActions,
    ]);
    expect(views.fileRow(_pdf.name)['detail'], _pdf.description);
    expect(views.fileRow(_image.name)['detail'], contains(_image.typeLabel));
    final ids = views.settingsRows.map((row) => row['id']).toList();
    expect(ids.toSet(), hasLength(ids.length));
  });

  testWidgets('native file actions reject malformed taps and stale rows at the same position', (tester) async {
    final views = _NativeViews(tester);
    final files = _Files(_host('a'));
    final groups = StateProvider<List<TurnArtifacts>>(
      (_) => const [
        TurnArtifacts(turn: 2, endSeq: 20, files: [_pdf]),
      ],
    );
    await _pump(tester, const SessionArtifactsPage(sessionId: 's1'), [
      operatingSystemProvider.overrideWithValue('android'),
      activeConnectionProvider.overrideWith((ref) => ref.watch(_connection)),
      artifactFilesProvider.overrideWithValue(files),
      sessionArtifactsProvider('s1').overrideWith((ref) => ref.watch(groups)),
      settingsProvider.overrideWith(() => FakeSettings(AppSettings(loaded: true))),
    ]);
    final container = ProviderScope.containerOf(tester.element(find.byType(SessionArtifactsPage)));
    final epoch = views.settings!['viewEpoch'] as int;
    final id = views.fileRow(_pdf.name)['id'] as String;
    await views.settingsTap('$id-actions', value: false);
    expect(views.action, isNull);
    container.read(groups.notifier).state = const [
      TurnArtifacts(turn: 2, endSeq: 20, files: [_archive]),
    ];
    await engine.flush(tester);
    expect(views.fileRow(_archive.name)['id'], id);
    await views.settingsTap(id, epoch: epoch);
    await views.settingsTap(id, value: 1);
    expect(files.opens, isEmpty);
    await views.settingsTap(id);
    expect(files.opens.single['artifact'], _archive);
  });

  testWidgets('Android empty state is a native info row', (tester) async {
    final views = _NativeViews(tester);
    final files = _Files(_host('a'));
    await _pump(tester, const SessionArtifactsPage(sessionId: 's1'), _overrides(files, groups: const []));

    expect(views.settings!['subtitle'], zh.featuresArtifactsNoFiles);
    expect(views.settingsRows.single['id'], 'artifacts-empty');
    expect(views.settingsRows.single['title'], zh.featuresArtifactsEmpty);
    expect(views.settingsRows.single['detail'], zh.featuresArtifactsEmptyHint);
    expect(find.byType(EmptyView), findsNothing);
  });

  testWidgets('Android preview keeps the turn image snapshot and the native menu keeps sharing', (tester) async {
    final views = _NativeViews(tester);
    final files = _Files(_host('a'))..preview = File('${temporary.path}/chart.png');
    await _pump(
      tester,
      const SessionArtifactsPage(sessionId: 's1'),
      _overrides(
        files,
        groups: [
          const TurnArtifacts(turn: 3, endSeq: 30, files: [_image]),
        ],
      ),
    );

    await views.settingsTap(views.fileRow(_image.name)['id'] as String);
    expect(find.byType(ArtifactPreviewPage), findsOneWidget);
    expect(files.materialized.single.snapshotImage, isTrue);
    expect(files.materialized.single.turn, _image.turn);
    Navigator.of(tester.element(find.byType(ArtifactPreviewPage))).pop();
    await engine.flush(tester);

    await views.settingsTap(views.moreId(_image.name));
    expect(find.byType(NativeActionPanel), findsOneWidget);
    expect(views.action!['detail'], contains(_image.path));
    expect(
      views.actionRows().map((row) => row['label']),
      containsAll([
        zh.chatPreview,
        zh.commonOpen,
        zh.commonOpenWith,
        zh.commonShare,
        zh.chatSaveToDownloads,
        zh.chatCopyPath,
      ]),
    );
    await views.actionPick(zh.commonShare);
    expect(find.byType(SharePanel), findsOneWidget);
  });

  testWidgets('Android primary rows open externally and the native menu keeps open-with and copy', (tester) async {
    mockClipboard(tester);
    final views = _NativeViews(tester);
    final files = _Files(_host('a'));
    await _pump(
      tester,
      const SessionArtifactsPage(sessionId: 's1'),
      _overrides(
        files,
        groups: [
          const TurnArtifacts(turn: 2, endSeq: 20, files: [_archive]),
        ],
      ),
    );

    await views.settingsTap(views.fileRow(_archive.name)['id'] as String);
    expect(files.opens.single['chooser'], isFalse);
    expect(files.opens.single['artifact'], _archive);

    await views.settingsTap(views.moreId(_archive.name));
    await views.actionPick(zh.commonOpenWith);
    expect(files.opens.last['chooser'], isTrue);

    await views.settingsTap(views.moreId(_archive.name));
    await views.actionPick(zh.chatCopyPath);
    expect(find.text(zh.chatPathCopied), findsOneWidget);
  });

  testWidgets('Android save progress and success stay on the native row', (tester) async {
    final views = _NativeViews(tester);
    final gate = Completer<void>();
    final files = _Files(_host('a'))..saveGate = gate.future;
    await _pump(
      tester,
      const SessionArtifactsPage(sessionId: 's1'),
      _overrides(
        files,
        groups: [
          const TurnArtifacts(turn: 2, endSeq: 20, files: [_pdf]),
        ],
      ),
    );

    await views.settingsTap(views.moreId(_pdf.name));
    await views.actionPick(zh.chatSaveToDownloads);
    expect(files.saves.single.path, _pdf.path);
    expect(views.fileRow(_pdf.name)['detail'], zh.chatDownloadingPercent(40));
    expect(views.fileRow(_pdf.name)['enabled'], isFalse);

    gate.complete();
    await engine.flush(tester);
    expect(views.fileRow(_pdf.name)['detail'], zh.chatSavedToDownloadsPath('DSH-Go/report.pdf'));
    expect(views.fileRow(_pdf.name)['enabled'], isTrue);
    await tester.pump(const Duration(seconds: 5));
    await engine.flush(tester);
    expect(views.fileRow(_pdf.name)['detail'], _pdf.description);
  });

  testWidgets('Android save errors remain visible until a native retry succeeds', (tester) async {
    final views = _NativeViews(tester);
    final files = _Files(_host('a'))..saveError = PlatformException(code: 'missing');
    await _pump(
      tester,
      const SessionArtifactsPage(sessionId: 's1'),
      _overrides(
        files,
        groups: [
          const TurnArtifacts(turn: 2, endSeq: 20, files: [_pdf]),
        ],
      ),
    );

    await views.settingsTap(views.moreId(_pdf.name));
    await views.actionPick(zh.chatSaveToDownloads);
    expect(views.fileRow(_pdf.name)['detail'], zh.stateFileMissing);
    expect(views.fileRow(_pdf.name)['enabled'], isTrue);

    files.saveError = null;
    await views.settingsTap(views.moreId(_pdf.name));
    await views.actionPick(zh.chatSaveToDownloads);
    expect(files.saves, hasLength(2));
    expect(views.fileRow(_pdf.name)['detail'], zh.chatSavedToDownloadsPath('DSH-Go/report.pdf'));
  });

  testWidgets('Android native menus keep copy-only and already-downloaded rules', (tester) async {
    final views = _NativeViews(tester);
    final files = _Files(_host('a'), fetch: false);
    await _pump(
      tester,
      const SessionArtifactsPage(sessionId: 's1'),
      _overrides(
        files,
        groups: [
          const TurnArtifacts(turn: 1, endSeq: 10, files: [_download]),
        ],
      ),
    );

    await views.settingsTap(views.moreId(_download.name));
    expect(views.actionRows().map((row) => row['label']), [zh.chatCopyPath]);
    expect(views.action!['detail'], contains(zh.chatArtifactCopyPathOnly));
    Navigator.of(tester.element(find.byType(NativeActionPanel))).pop();
    await engine.flush(tester);

    files.fetch = true;
    // The same path on a new Host gets a fresh native snapshot.
    await _pump(
      tester,
      const SessionArtifactsPage(sessionId: 's1'),
      _overrides(
        files,
        groups: [
          const TurnArtifacts(turn: 1, endSeq: 10, files: [_download]),
        ],
      ),
    );
    await views.settingsTap(views.moreId(_download.name));
    expect(views.action!['detail'], contains(zh.chatAlreadyInDownloads));
    expect(views.actionRows().map((row) => row['label']), isNot(contains(zh.chatSaveToDownloads)));
  });

  testWidgets('a Host switch retires the old page epoch and ignores an old save completion', (tester) async {
    final views = _NativeViews(tester);
    final a = _host('a');
    final b = _host('b');
    final gateA = Completer<void>();
    final filesA = _Files(a)..saveGate = gateA.future;
    final filesB = _Files(b);
    final connection = _connection;
    await _pump(tester, const SessionArtifactsPage(sessionId: 's1'), [
      ..._hostOverrides(filesA, filesB, connection, [
        const TurnArtifacts(turn: 2, endSeq: 20, files: [_pdf]),
      ]),
    ]);
    final container = ProviderScope.containerOf(tester.element(find.byType(SessionArtifactsPage)));
    container.read(connection.notifier).state = AsyncData(a);
    await engine.flush(tester);

    await views.settingsTap(views.moreId(_pdf.name));
    await views.actionPick(zh.chatSaveToDownloads);
    final oldChannel = views.settingsChannel!;
    final oldEpoch = views.settings!['viewEpoch'] as int;
    expect(filesA.saves, hasLength(1));

    container.read(connection.notifier).state = AsyncData(b);
    await engine.flush(tester);
    expect(views.fileRow(_pdf.name)['detail'], _pdf.description);
    await views.settingsTap(views.moreId(_pdf.name), channel: oldChannel, epoch: oldEpoch);
    gateA.complete();
    await engine.flush(tester);
    expect(filesB.saves, isEmpty);
    expect(views.fileRow(_pdf.name)['detail'], _pdf.description);

    await views.settingsTap(views.moreId(_pdf.name));
    await views.actionPick(zh.chatSaveToDownloads);
    expect(filesB.saves.single.path, _pdf.path);
  });

  testWidgets('a stale native menu revision cannot save on the next Host', (tester) async {
    final views = _NativeViews(tester);
    final a = _host('a');
    final b = _host('b');
    final filesA = _Files(a);
    final filesB = _Files(b);
    final connection = _connection;
    await _pump(tester, const SessionArtifactsPage(sessionId: 's1'), [
      ..._hostOverrides(filesA, filesB, connection, [
        const TurnArtifacts(turn: 2, endSeq: 20, files: [_pdf]),
      ]),
    ]);
    final container = ProviderScope.containerOf(tester.element(find.byType(SessionArtifactsPage)));
    container.read(connection.notifier).state = AsyncData(a);
    await engine.flush(tester);
    await views.settingsTap(views.moreId(_pdf.name));
    final oldChannel = views.actionChannel!;
    final oldRevision = views.action!['revision'] as int;

    container.read(connection.notifier).state = AsyncData(b);
    await engine.flush(tester);
    expect(views.action!['revision'], greaterThan(oldRevision));
    await views.actionPick(zh.chatSaveToDownloads, channel: oldChannel, revision: oldRevision);
    expect(filesA.saves, isEmpty);
    expect(filesB.saves, isEmpty);
    // The sheet was opened on A; even a B-model pick is discarded by its
    // original owner. A freshly opened B menu can act.
    await views.actionPick(zh.chatSaveToDownloads);
    expect(filesA.saves, isEmpty);
    expect(filesB.saves, isEmpty);
    await views.settingsTap(views.moreId(_pdf.name));
    await views.actionPick(zh.chatSaveToDownloads);
    expect(filesB.saves.single.path, _pdf.path);
  });

  testWidgets('native page and action failures expose retry without Flutter fallbacks', (tester) async {
    final views = _NativeViews(tester)..failSettings = true;
    final files = _Files(_host('a'));
    await _pump(
      tester,
      const SessionArtifactsPage(sessionId: 's1'),
      _overrides(
        files,
        groups: [
          const TurnArtifacts(turn: 2, endSeq: 20, files: [_pdf]),
        ],
      ),
    );
    expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
    expect(find.byType(ArtifactTile), findsNothing);

    views.failSettings = false;
    await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
    await engine.flush(tester);
    expect(views.fileRow(_pdf.name)['title'], _pdf.name);

    views.failAction = true;
    await views.settingsTap(views.moreId(_pdf.name));
    expect(find.byKey(const ValueKey('native-action-retry')), findsOneWidget);
    expect(find.text(zh.chatSaveToDownloads), findsNothing);
    views.failAction = false;
    await tester.tap(find.byKey(const ValueKey('native-action-retry')));
    await engine.flush(tester);
    expect(views.actionRows().map((row) => row['label']), contains(zh.chatSaveToDownloads));
  });

  testWidgets('non-Android keeps the Flutter full page and file menu', (tester) async {
    final views = _NativeViews(tester);
    final files = _Files(_host('a'));
    await _pump(tester, const SessionArtifactsPage(sessionId: 's1'), _overrides(files, os: 'linux'));

    expect(find.byType(AppPage), findsOneWidget);
    expect(find.byType(ArtifactTile), findsWidgets);
    expect(find.byType(NativeSettingsPage), findsNothing);
    await tester.tap(find.byTooltip(zh.chatMoreActions).first);
    await engine.flush(tester);
    expect(find.text(zh.chatSaveToDownloads), findsOneWidget);
    expect(views.action, isNull);
  });

  testWidgets('Android inline artifact rows hide stale work and allow the next Host to act', (tester) async {
    final views = _NativeViews(tester);
    final a = _host('a');
    final b = _host('b');
    final gateA = Completer<void>();
    final filesA = _Files(a)..saveGate = gateA.future;
    final filesB = _Files(b);
    final connection = _connection;
    await _pump(
      tester,
      const Scaffold(
        body: ArtifactTile(sessionId: 's1', artifact: _pdf),
      ),
      _hostOverrides(filesA, filesB, connection, const []),
    );
    final container = ProviderScope.containerOf(tester.element(find.byType(ArtifactTile)));
    container.read(connection.notifier).state = AsyncData(a);
    await engine.flush(tester);

    await tester.tap(find.byTooltip(zh.chatMoreActions));
    await engine.flush(tester);
    await views.actionPick(zh.chatSaveToDownloads);
    expect(find.text(zh.chatSavingToDownloads), findsOneWidget);

    container.read(connection.notifier).state = AsyncData(b);
    await engine.flush(tester);
    expect(find.text(_pdf.description!), findsOneWidget);
    gateA.complete();
    await engine.flush(tester);
    expect(find.text(_pdf.description!), findsOneWidget);
    expect(filesB.saves, isEmpty);

    await tester.tap(find.byTooltip(zh.chatMoreActions));
    await engine.flush(tester);
    await views.actionPick(zh.chatSaveToDownloads);
    expect(filesB.saves.single.path, _pdf.path);
  });

  testWidgets('Android inline artifact rows open the shared native menu', (tester) async {
    final views = _NativeViews(tester);
    final files = _Files(_host('a'));
    await _pump(
      tester,
      const Scaffold(
        body: ArtifactTile(sessionId: 's1', artifact: _pdf),
      ),
      _overrides(files),
    );

    await tester.tap(find.byTooltip(zh.chatMoreActions));
    await engine.flush(tester);
    expect(find.byType(NativeActionPanel), findsOneWidget);
    expect(views.actionRows().map((row) => row['label']), contains(zh.commonShare));
    expect(find.text(zh.commonShare), findsNothing);
  });
}
