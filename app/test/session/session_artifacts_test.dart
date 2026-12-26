import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/artifact_files.dart';
import 'package:dsh_app/state/artifacts.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/settings_state.dart';
import 'package:dsh_app/ui/chat/widgets/artifact_card.dart';
import 'package:dsh_app/ui/session/session_artifacts.dart';
import 'package:dsh_app/ui/shell/page_frame.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart' show loadTestFonts;
import '../engine_settings/support.dart' as engine;
import '../shell/golden_harness.dart' show FakeSettings, loadGoldenFonts;

class _Files extends ArtifactFiles {
  _Files(HostConnection connection)
    : super(connection: connection, channel: const FilesChannel(), operatingSystem: 'linux');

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
const _groups = [
  TurnArtifacts(turn: 1, endSeq: 10, files: [_pdf]),
  TurnArtifacts(turn: 2, endSeq: 20, files: [_pdf]),
  TurnArtifacts(turn: 3, endSeq: 30, files: [_image]),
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

  setUpAll(loadGoldenFonts);
  setUpAll(loadTestFonts);
  setUp(() {
    SharedPreferences.setMockInitialValues({});
  });
  tearDown(() {
    AppLocale.use(AppLocale.zhCN);
  });

  testWidgets('Linux lists each file once and opens the file menu', (tester) async {
    final host = _host('a');
    addTearDown(host.client.close);
    await _pump(tester, const SessionArtifactsPage(sessionId: 's1'), [
      operatingSystemProvider.overrideWithValue('linux'),
      activeConnectionProvider.overrideWith((ref) => AsyncData(host)),
      artifactFilesProvider.overrideWithValue(_Files(host)),
      sessionArtifactsProvider('s1').overrideWithValue(_groups),
      settingsProvider.overrideWith(() => FakeSettings(AppSettings(loaded: true))),
    ]);

    expect(find.byType(AppPage), findsOneWidget);
    expect(latestArtifacts(_groups), [_image, _pdf]);
    expect(find.byType(ArtifactTile), findsNWidgets(3));
    await tester.tap(find.byTooltip(zh.chatMoreActions).first);
    await engine.flush(tester);
    expect(find.text(zh.chatSaveToDownloads), findsOneWidget);
  });
}
