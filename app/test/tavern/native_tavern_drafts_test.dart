// Android drafts use the shared native settings viewport. Dart retains the
// list/filter, target names, file recognition, creation/seed calls, notices,
// invalidation, child routes and every stale callback fence. Non-Android keeps
// the complete original Flutter page.
import 'dart:async';
import 'dart:convert';
import 'dart:typed_data';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/state/read_list_identity.dart';
import 'package:dsh_app/tavern/tavern_authoring.dart';
import 'package:dsh_app/tavern/tavern_preview.dart';
import 'package:dsh_app/tavern/tavern_provider.dart';
import 'package:dsh_app/ui/bots/bot_format.dart' show shortTime;
import 'package:dsh_app/ui/settings/native_settings_page.dart';
import 'package:dsh_app/ui/tavern/native_tavern_drafts_page.dart';
import 'package:dsh_app/ui/tavern/tavern_chat_files.dart';
import 'package:dsh_app/ui/tavern/tavern_draft_page.dart';
import 'package:dsh_app/ui/tavern/tavern_drafts_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:dsh_tavern/dsh_tavern.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../engine_settings/support.dart' as engine;
import '../shell/golden_harness.dart' show goldenApp;
import '../support/native_page_views.dart';

const _lin = TavernAuthoringTarget(kind: TavernAuthoringTargetKind.character, id: 'sample-innkeeper');
const _star = TavernAuthoringTarget(kind: TavernAuthoringTargetKind.character, id: 'sample-navigator');
const _book = TavernAuthoringTarget(kind: TavernAuthoringTargetKind.lorebook, id: 'book-1');

TavernAuthoringDraftSummary _summary(String id, List<TavernAuthoringTarget> targets, [DateTime? at]) =>
    TavernAuthoringDraftSummary(
      id: id,
      draftRevision: 1,
      targets: targets,
      updatedAt: at ?? DateTime.utc(2026, 12, 1, 10),
    );

class _Drafts extends PreviewTavern {
  _Drafts() : super(tick: Duration.zero) {
    characters = const [
      TavernCharacter(id: 'sample-innkeeper', name: '林晚'),
      TavernCharacter(id: 'sample-navigator', name: '星图'),
    ];
  }

  var rows = <TavernAuthoringDraftSummary>[];
  var books = [const TavernLorebookSummary(id: 'book-1', name: '雨镇设定', entryCount: 3)];
  var listCalls = 0;
  bool failRead = false;
  Completer<List<TavernAuthoringDraftSummary>>? listGate;
  Completer<TavernAuthoringDraft>? createGate;
  Completer<TavernAuthoringDraft>? seedGate;
  TavernAuthoringException? createError;
  TavernAuthoringException? seedError;
  final created = <List<TavernAuthoringTarget>>[];
  final seeded = <TavernAuthoringSeedInput>[];
  late List<TavernCharacter> characters;
  final characterChanges = StreamController<List<TavernCharacter>>.broadcast();

  @override
  Stream<List<TavernCharacter>> watchCharacters() async* {
    yield characters;
    yield* characterChanges.stream;
  }

  @override
  Future<List<TavernAuthoringDraftSummary>> listAuthoringDrafts() async {
    listCalls++;
    if (listGate case final gate?) await gate.future;
    if (failRead) throw StateError('draft list failed');
    return rows;
  }

  @override
  Future<List<TavernLorebookSummary>> listLorebooks() async => books;

  TavernAuthoringDraft _draft(TavernAuthoringDraftSummary summary) => TavernAuthoringDraft(
    id: summary.id,
    draftRevision: summary.draftRevision,
    sources: [
      for (final target in summary.targets)
        TavernAuthoringSource(
          target: target,
          sourceFormat: 'chara_card_v3',
          base: const {
            'spec': 'chara_card_v3',
            'data': {'name': '林晚'},
          },
        ),
    ],
    changes: const [],
    createdAt: summary.updatedAt,
    updatedAt: summary.updatedAt,
  );

  @override
  Future<TavernAuthoringDraft?> readAuthoringDraft(String draftId) async {
    final row = rows.where((row) => row.id == draftId).firstOrNull;
    return row == null ? null : _draft(row);
  }

  @override
  Future<List<TavernAuthoringRunSummary>> listAuthoringRuns({
    String? draftId,
    int limit = 30,
    String? beforeRunId,
  }) async => const [];

  @override
  Future<TavernAuthoringDraft> createAuthoringDraft(List<TavernAuthoringTarget> targets) async {
    created.add(targets);
    if (createGate case final gate?) await gate.future;
    if (createError case final error?) throw error;
    final row = _summary('created-${created.length}', targets);
    rows = [row, ...rows];
    return _draft(row);
  }

  @override
  Future<TavernAuthoringDraft> createAuthoringSeed(TavernAuthoringSeedInput input) async {
    seeded.add(input);
    if (seedGate case final gate?) await gate.future;
    if (seedError case final error?) throw error;
    final target = TavernAuthoringTarget(
      kind: input.kind,
      id: input.kind == TavernAuthoringTargetKind.character ? 'seeded-card' : 'seeded-book',
    );
    final row = _summary('seeded-${seeded.length}', [target]);
    rows = [row, ...rows];
    return _draft(row);
  }
}

class _Host extends ActiveHostController {
  _Host(this.host);

  HostRef host;

  @override
  HostRef build() => host;

  void switchTo(HostRef next) => state = next;
}

final _tavernStateProvider = StateProvider<Tavern?>((ref) => null);
final _connectionStateProvider = StateProvider<AsyncValue<HostConnection?>>((ref) => const AsyncData(null));
final _liveConnectionProvider = StateProvider<HostConnection?>((ref) => null);

class _Opener extends StatefulWidget {
  const _Opener({required this.page});

  final Widget page;

  @override
  State<_Opener> createState() => _OpenerState();
}

class _OpenerState extends State<_Opener> {
  bool returned = false;

  @override
  Widget build(BuildContext context) => Scaffold(
    body: Center(
      child: TextButton(
        onPressed: () async {
          returned = false;
          await Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => widget.page));
          if (mounted) setState(() => returned = true);
        },
        child: const Text('open-page'),
      ),
    ),
  );
}

typedef _Pumped = ({NativePageViews views, _Host host});

Future<void> _settle(WidgetTester tester, [int frames = 8]) async {
  for (var i = 0; i < frames; i++) {
    await tester.pump(const Duration(milliseconds: 100));
  }
}

Future<void> _settleBrief(WidgetTester tester) async {
  for (var i = 0; i < 8; i++) {
    await tester.pump(const Duration(milliseconds: 50));
  }
}

Future<_Pumped> _open(
  WidgetTester tester, {
  _Drafts? using,
  String? characterId,
  List<TavernChatFile> picked = const [],
  Future<List<TavernChatFile>> Function()? picker,
  String os = 'android',
  bool pushRoute = false,
  bool failNative = false,
}) async {
  final tavern = using ?? _Drafts();
  SharedPreferences.setMockInitialValues({});
  await tester.pumpWidget(const SizedBox.shrink());
  final views = NativePageViews(tester)..failSettings = failNative;
  tester.view.devicePixelRatio = 2;
  tester.view.physicalSize = const Size(780, 2400);
  tester.view.padding = const FakeViewPadding(top: 48, bottom: 32);
  addTearDown(tester.view.reset);
  final host = _Host(HostRef.local);
  final page = TavernDraftsPage(characterId: characterId);
  final home = pushRoute ? _Opener(page: page) : page;
  await tester.pumpWidget(
    goldenApp(
      home: home,
      brightness: Brightness.light,
      overrides: [
        operatingSystemProvider.overrideWithValue(os),
        activeHostProvider.overrideWith(() => host),
        activeConnectionProvider.overrideWith((ref) => ref.watch(_connectionStateProvider)),
        _connectionStateProvider.overrideWith((ref) => const AsyncData(null)),
        readListLiveConnectionProvider.overrideWith((ref) => ref.watch(_liveConnectionProvider)),
        _liveConnectionProvider.overrideWith((ref) => null),
        _tavernStateProvider.overrideWith((ref) => tavern),
        tavernProvider.overrideWith((ref) => ref.watch(_tavernStateProvider)!),
        tavernChatPickerProvider.overrideWithValue(picker ?? () async => picked),
      ],
    ),
  );
  await _settle(tester);
  return (views: views, host: host);
}

TavernChatFile _file(String name, String text) =>
    TavernChatFile(fileName: name, bytes: Uint8List.fromList(utf8.encode(text)));

ProviderContainer _container(WidgetTester tester) =>
    ProviderScope.containerOf(tester.element(find.byType(MaterialApp)), listen: false);

Map<String, FutureOr<void> Function(Object?)> _actions(WidgetTester tester) =>
    Map<String, FutureOr<void> Function(Object?)>.of(
      tester.widget<NativeSettingsPage>(find.byType(NativeSettingsPage, skipOffstage: false)).data.actions,
    );

Future<void> _invoke(Map<String, FutureOr<void> Function(Object?)> actions, String id, [Object? value = true]) async {
  await Future<void>.sync(() => actions[id]!(value));
}

Future<void> _tap(WidgetTester tester, NativePageViews views, String id, [Object? value = true]) async {
  await views.settingsTap(id, value: value);
  await _settle(tester);
}

Future<void> _tapBrief(WidgetTester tester, NativePageViews views, String id) async {
  final channel = views.settingsChannel!;
  final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  await messenger.handlePlatformMessage(
    channel.name,
    channel.codec.encodeMethodCall(
      MethodCall('row', {'viewEpoch': views.settings!['viewEpoch'], 'id': id, 'value': true}),
    ),
    (_) {},
  );
  await _settleBrief(tester);
}

Future<void> _openPushed(WidgetTester tester) async {
  await tester.tap(find.text('open-page'));
  await _settle(tester);
}

void main() {
  final zh = lookupL10n(AppLocale.zhCN);

  group('native rendering', () {
    testWidgets('Android renders title, subtitle, file action, empty state and stable row ids', (tester) async {
      final result = await _open(tester);
      expect(find.byType(NativeTavernDraftsPage), findsOneWidget);
      expect(find.byType(NativeSettingsPage), findsOneWidget);
      expect(result.views.settings!['title'], zh.tavernDrafts);
      expect(result.views.settings!['subtitle'], zh.tavernDraftsSubtitle);
      expect(result.views.settingsRow('tavern-drafts-from-file')['title'], zh.tavernDraftFromFile);
      expect(result.views.settingsRow('tavern-drafts-empty')['title'], zh.tavernDraftsEmpty);
      expect(result.views.settingsRow('tavern-drafts-empty')['detail'], zh.tavernDraftsEmptyAll);
      expect(result.views.settingsRow('tavern-drafts-empty-action')['title'], zh.tavernDraftFromFile);
      expect(() => result.views.settingsRow('tavern-drafts-new'), throwsA(isA<StateError>()));

      final own = await _open(tester, characterId: 'sample-innkeeper');
      expect(own.views.settingsRow('tavern-drafts-empty')['detail'], zh.tavernDraftsEmptyOwn);
      expect(own.views.settingsRow('tavern-drafts-new')['title'], zh.tavernDraftNew);
      expect(own.views.settingsRow('tavern-drafts-empty-action')['title'], zh.tavernDraftNew);
    });

    testWidgets('character filtering, resolved target names, update times and new-draft action', (tester) async {
      final lin = _summary('secret-draft-id', [_lin, _book]);
      final star = _summary('other', [_star]);
      final tavern = _Drafts()..rows = [lin, star];
      final all = await _open(tester, using: tavern);
      expect(all.views.settingsRow('tavern-draft-0')['title'], '林晚、雨镇设定');
      expect(all.views.settingsRow('tavern-draft-0')['detail'], shortTime(lin.updatedAt.toLocal()));
      expect(all.views.settingsRow('tavern-draft-1')['title'], '星图');
      expect(all.views.settingsRows.map((row) => row['id']), isNot(contains('secret-draft-id')));
      expect(all.views.settingsRows.map((row) => row['id']), isNot(contains('sample-innkeeper')));

      final own = await _open(tester, using: tavern, characterId: 'sample-innkeeper');
      expect(own.views.settingsRow('tavern-drafts-new')['title'], zh.tavernDraftNew);
      expect(own.views.settingsRow('tavern-draft-0')['title'], '林晚、雨镇设定');
      expect(() => own.views.settingsRow('tavern-draft-1'), throwsA(isA<StateError>()));
    });

    testWidgets('missing targets use the original kind names', (tester) async {
      final tavern = _Drafts()
        ..rows = [
          _summary('missing-character', [
            const TavernAuthoringTarget(kind: TavernAuthoringTargetKind.character, id: 'gone'),
          ]),
          _summary('missing-book', [const TavernAuthoringTarget(kind: TavernAuthoringTargetKind.lorebook, id: 'gone')]),
          _summary('regex', [const TavernAuthoringTarget(kind: TavernAuthoringTargetKind.regexLibrary, id: 'global')]),
          _summary('preset', [const TavernAuthoringTarget(kind: TavernAuthoringTargetKind.preset, id: 'p')]),
        ];
      final result = await _open(tester, using: tavern);
      expect(result.views.settingsRow('tavern-draft-0')['title'], zh.tavernDraftKindCharacter);
      expect(result.views.settingsRow('tavern-draft-1')['title'], zh.tavernLorebook);
      expect(result.views.settingsRow('tavern-draft-2')['title'], zh.tavernRegex);
      expect(result.views.settingsRow('tavern-draft-3')['title'], zh.tavernDraftKindPreset);
    });

    testWidgets('loading waits in place, and a list error retries with its original text', (tester) async {
      final gate = Completer<List<TavernAuthoringDraftSummary>>();
      final tavern = _Drafts()..listGate = gate;
      final result = await _open(tester, using: tavern);
      expect(result.views.settingsRow('tavern-drafts-loading')['title'], zh.commonInProgress);
      gate.complete([]);
      await _settle(tester);
      expect(result.views.settingsRow('tavern-drafts-empty')['detail'], zh.tavernDraftsEmptyAll);

      tavern.failRead = true;
      _container(tester).invalidate(tavernDraftsProvider);
      await _settle(tester);
      expect(result.views.settingsRow('tavern-drafts-empty')['detail'], contains('draft list failed'));
      expect(result.views.settingsRow('tavern-drafts-empty')['detailColor'], isNotNull);
      tavern.failRead = false;
      await _tap(tester, result.views, 'tavern-drafts-refresh');
      expect(result.views.settingsRow('tavern-drafts-empty')['detail'], zh.tavernDraftsEmptyAll);
    });
  });

  group('creation and file seeds', () {
    testWidgets('new draft uses the character target, opens it and invalidates after returning', (tester) async {
      final tavern = _Drafts();
      final result = await _open(tester, using: tavern, characterId: 'sample-innkeeper');
      await _tap(tester, result.views, 'tavern-drafts-new');
      expect(tavern.created.single.single.physicalResourceId, _lin.physicalResourceId);
      expect(find.byType(TavernDraftPage), findsOneWidget);
      expect(tester.widget<TavernDraftPage>(find.byType(TavernDraftPage)).draftId, 'created-1');
      final before = tavern.listCalls;
      Navigator.of(tester.element(find.byType(TavernDraftPage))).pop();
      await _settle(tester);
      expect(tavern.listCalls, greaterThan(before));
      expect(result.views.settingsRow('tavern-draft-0')['title'], zh.tavernDraftKindCharacter);
    });

    testWidgets('card and lorebook files are recognized and seeded without importing', (tester) async {
      final card = _file('card.json', '{"spec":"chara_card_v3","data":{"name":"新卡"}}');
      final tavern = _Drafts();
      final result = await _open(tester, using: tavern, picked: [card]);
      await _tap(tester, result.views, 'tavern-drafts-from-file');
      expect(tavern.seeded.single.kind, TavernAuthoringTargetKind.character);
      expect(tavern.seeded.single.fileName, card.fileName);
      expect(tavern.seeded.single.bytes, card.bytes);
      expect(find.byType(TavernDraftPage), findsOneWidget);
      Navigator.of(tester.element(find.byType(TavernDraftPage))).pop();
      await _settle(tester);

      final book = _file('book.json', '{"spec":"lorebook_v3","entries":{}}');
      final next = await _open(tester, using: tavern, picked: [book]);
      await _tap(tester, next.views, 'tavern-drafts-from-file');
      expect(tavern.seeded.last.kind, TavernAuthoringTargetKind.lorebook);
      expect(tavern.seeded.last.fileName, book.fileName);
      expect(find.byType(TavernDraftPage), findsOneWidget);
    });

    testWidgets('unsupported and empty file choices do not create a seed', (tester) async {
      final tavern = _Drafts();
      final unsupported = _file('preset.json', '{"prompts":[]}');
      final result = await _open(tester, using: tavern, picked: [unsupported]);
      await _tapBrief(tester, result.views, 'tavern-drafts-from-file');
      expect(tavern.seeded, isEmpty);
      expect(find.text(zh.tavernDraftSeedUnsupported(unsupported.fileName)), findsOneWidget);
      expect(result.views.settingsRow('tavern-drafts-from-file')['enabled'], isTrue);

      final empty = await _open(tester, using: tavern, picked: []);
      await _tap(tester, empty.views, 'tavern-drafts-from-file');
      expect(tavern.seeded, isEmpty);
      expect(find.byType(TavernDraftPage), findsNothing);
    });

    testWidgets('create, seed and picker errors keep the original notices and release busy', (tester) async {
      final createTavern = _Drafts()..createError = const TavernAuthoringException('create_failed', 'cannot create');
      final create = await _open(tester, using: createTavern, characterId: 'sample-innkeeper');
      await _tapBrief(tester, create.views, 'tavern-drafts-new');
      expect(find.text('cannot create'), findsOneWidget);
      expect(create.views.settingsRow('tavern-drafts-new')['enabled'], isTrue);

      final file = _file('card.json', '{"spec":"chara_card_v3"}');
      final seedTavern = _Drafts()..seedError = const TavernAuthoringException('seed_failed', 'bad seed');
      final seed = await _open(tester, using: seedTavern, picked: [file]);
      await _tapBrief(tester, seed.views, 'tavern-drafts-from-file');
      expect(find.text(zh.tavernImportFileFailed(file.fileName, 'bad seed')), findsOneWidget);
      expect(seed.views.settingsRow('tavern-drafts-from-file')['enabled'], isTrue);

      final picker = await _open(tester, picker: () async => throw StateError('picker failed\ninternal'));
      await _tapBrief(tester, picker.views, 'tavern-drafts-from-file');
      expect(find.text(zh.tavernImportChatsFailed('picker failed')), findsOneWidget);
      expect(picker.views.settingsRow('tavern-drafts-from-file')['enabled'], isTrue);
    });

    testWidgets('busy rejects duplicate create and import callbacks', (tester) async {
      final createGate = Completer<TavernAuthoringDraft>();
      final createTavern = _Drafts()..createGate = createGate;
      final create = await _open(tester, using: createTavern, characterId: 'sample-innkeeper');
      final oldCreate = _actions(tester);
      await _tap(tester, create.views, 'tavern-drafts-new');
      expect(createTavern.created, hasLength(1));
      expect(create.views.settingsRow('tavern-drafts-new')['enabled'], isFalse);
      expect(create.views.settingsRow('tavern-drafts-busy')['title'], zh.commonInProgress);
      await _invoke(oldCreate, 'tavern-drafts-new');
      expect(createTavern.created, hasLength(1));
      createGate.complete(createTavern._draft(_summary('late-created', [_lin])));
      await _settle(tester);

      final picked = Completer<List<TavernChatFile>>();
      var picks = 0;
      final import = await _open(
        tester,
        picker: () {
          picks++;
          return picked.future;
        },
      );
      final oldImport = _actions(tester);
      await _tap(tester, import.views, 'tavern-drafts-from-file');
      expect(picks, 1);
      expect(import.views.settingsRow('tavern-drafts-from-file')['enabled'], isFalse);
      await _invoke(oldImport, 'tavern-drafts-from-file');
      expect(picks, 1);
      picked.complete([]);
      await _settle(tester);
      expect(import.views.settingsRow('tavern-drafts-from-file')['enabled'], isTrue);
    });
  });

  group('stale ownership', () {
    testWidgets('host A-B-A retires old new, import and draft closures', (tester) async {
      var picks = 0;
      final tavern = _Drafts()
        ..rows = [
          _summary('draft', [_lin]),
        ];
      final result = await _open(
        tester,
        using: tavern,
        characterId: 'sample-innkeeper',
        picker: () async {
          picks++;
          return [];
        },
      );
      final old = _actions(tester);
      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      result.host.switchTo(HostRef.local);
      await _settle(tester);
      await _invoke(old, 'tavern-drafts-new');
      await _invoke(old, 'tavern-draft-0');
      await _settle(tester);
      expect(tavern.created, isEmpty);
      expect(find.byType(TavernDraftPage), findsNothing);

      final global = await _open(
        tester,
        using: tavern,
        picker: () async {
          picks++;
          return [];
        },
      );
      final oldImport = _actions(tester);
      global.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      global.host.switchTo(HostRef.local);
      await _settle(tester);
      await _invoke(oldImport, 'tavern-drafts-from-file');
      expect(picks, 0);
    });

    testWidgets('connection and tavern A-B-A retire callbacks even when the first object returns', (tester) async {
      final tavern = _Drafts()
        ..rows = [
          _summary('draft', [_lin]),
        ];
      final result = await _open(tester, using: tavern, characterId: 'sample-innkeeper');
      final old = _actions(tester);
      final carrier = engine.FakeSettingsHost();
      final client = DshClient.withCarrier(carrier);
      addTearDown(client.close);
      await tester.runAsync(() => client.mux.ready());
      final container = _container(tester);
      container.read(_connectionStateProvider.notifier).state = AsyncData(
        HostConnection(client: client, isLocal: true),
      );
      await _settle(tester);
      container.read(_connectionStateProvider.notifier).state = const AsyncData(null);
      await _settle(tester);
      container.read(_tavernStateProvider.notifier).state = _Drafts();
      await _settle(tester);
      container.read(_tavernStateProvider.notifier).state = tavern;
      await _settle(tester);
      await _invoke(old, 'tavern-drafts-new');
      await _invoke(old, 'tavern-draft-0');
      await _settle(tester);
      expect(tavern.created, isEmpty);
      expect(find.byType(TavernDraftPage), findsNothing);
    });

    testWidgets('draft and character changes retire old row closures, including an A-B-A list', (tester) async {
      final tavern = _Drafts()
        ..rows = [
          _summary('draft', [_lin]),
        ];
      final result = await _open(tester, using: tavern);
      final old = _actions(tester);
      tavern.rows = [
        _summary('replacement', [_lin]),
      ];
      _container(tester).invalidate(tavernDraftsProvider);
      await _settle(tester);
      await _invoke(old, 'tavern-draft-0');
      tavern.rows = [
        _summary('draft', [_lin]),
      ];
      _container(tester).invalidate(tavernDraftsProvider);
      await _settle(tester);
      await _invoke(old, 'tavern-draft-0');
      expect(find.byType(TavernDraftPage), findsNothing);

      final beforeCharacters = _actions(tester);
      tavern.characters = const [TavernCharacter(id: 'sample-innkeeper', name: '林晚改名')];
      tavern.characterChanges.add(tavern.characters);
      await _settle(tester);
      expect(result.views.settingsRow('tavern-draft-0')['title'], '林晚改名');
      await _invoke(beforeCharacters, 'tavern-draft-0');
      expect(find.byType(TavernDraftPage), findsNothing);
    });

    testWidgets('late create and picker results after a host round trip do not open or seed', (tester) async {
      final gate = Completer<TavernAuthoringDraft>();
      final tavern = _Drafts()..createGate = gate;
      final create = await _open(tester, using: tavern, characterId: 'sample-innkeeper');
      await _tap(tester, create.views, 'tavern-drafts-new');
      create.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      create.host.switchTo(HostRef.local);
      await _settle(tester);
      gate.complete(tavern._draft(_summary('late-created', [_lin])));
      await _settle(tester);
      expect(find.byType(TavernDraftPage), findsNothing);

      final picked = Completer<List<TavernChatFile>>();
      final importTavern = _Drafts();
      final import = await _open(tester, using: importTavern, picker: () => picked.future);
      await _tap(tester, import.views, 'tavern-drafts-from-file');
      import.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      import.host.switchTo(HostRef.local);
      await _settle(tester);
      picked.complete([_file('card.json', '{"spec":"chara_card_v3"}')]);
      await _settle(tester);
      expect(importTavern.seeded, isEmpty);
      expect(find.byType(TavernDraftPage), findsNothing);
    });

    testWidgets('late failures after host or unrelated-route changes show no old notice', (tester) async {
      final gate = Completer<TavernAuthoringDraft>();
      final tavern = _Drafts()
        ..createGate = gate
        ..createError = const TavernAuthoringException('late', 'late create failure');
      final result = await _open(tester, using: tavern, characterId: 'sample-innkeeper');
      await _tap(tester, result.views, 'tavern-drafts-new');
      result.host.switchTo(const HostRef.ssh('other'));
      await _settle(tester);
      result.host.switchTo(HostRef.local);
      await _settle(tester);
      gate.completeError(tavern.createError!);
      await _settle(tester);
      expect(find.textContaining('late create failure'), findsNothing);

      final seedGate = Completer<TavernAuthoringDraft>();
      final seedTavern = _Drafts()
        ..seedGate = seedGate
        ..seedError = const TavernAuthoringException('late', 'late seed failure');
      final seed = await _open(tester, using: seedTavern, picked: [_file('card.json', '{"spec":"chara_card_v3"}')]);
      await _tap(tester, seed.views, 'tavern-drafts-from-file');
      final navigator = Navigator.of(tester.element(find.byType(NativeTavernDraftsPage)));
      final covered = navigator.push<void>(
        MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('cover'))),
      );
      await _settle(tester);
      navigator.pop();
      await covered;
      await _settle(tester);
      seedGate.completeError(seedTavern.seedError!);
      await _settle(tester);
      expect(find.textContaining('late seed failure'), findsNothing);
      expect(seed.views.settingsRow('tavern-drafts-from-file')['enabled'], isTrue);
    });

    testWidgets('returning from a draft invalidates it and retires the row closure that opened it', (tester) async {
      final tavern = _Drafts()
        ..rows = [
          _summary('draft', [_lin]),
        ];
      final result = await _open(tester, using: tavern);
      final old = _actions(tester);
      final before = tavern.listCalls;
      await _tap(tester, result.views, 'tavern-draft-0');
      expect(find.byType(TavernDraftPage), findsOneWidget);
      Navigator.of(tester.element(find.byType(TavernDraftPage))).pop();
      await _settle(tester);
      expect(tavern.listCalls, greaterThan(before));
      await _invoke(old, 'tavern-draft-0');
      await _settle(tester);
      expect(find.byType(TavernDraftPage), findsNothing);
    });

    testWidgets('unmount ignores a late picker result and cannot seed into a replacement page', (tester) async {
      final picked = Completer<List<TavernChatFile>>();
      final tavern = _Drafts();
      final result = await _open(tester, using: tavern, picker: () => picked.future, pushRoute: true);
      await _openPushed(tester);
      await _tap(tester, result.views, 'tavern-drafts-from-file');
      await result.views.settingsBack();
      await _settle(tester);
      expect(find.byType(NativeTavernDraftsPage), findsNothing);
      picked.complete([_file('card.json', '{"spec":"chara_card_v3"}')]);
      await _settle(tester);
      expect(tavern.seeded, isEmpty);
      expect(find.byType(SnackBar), findsNothing);
    });
  });

  group('native failure and other platforms', () {
    testWidgets('native render failure retries in place or cancels back to the opener', (tester) async {
      final retry = await _open(tester, pushRoute: true, failNative: true);
      await _openPushed(tester);
      expect(retry.views.settings, isNull);
      expect(find.byKey(const ValueKey('native-settings-page-error')), findsOneWidget);
      retry.views.failSettings = false;
      await tester.tap(find.byKey(const ValueKey('native-settings-page-retry')));
      await _settle(tester);
      expect(retry.views.settings!['title'], zh.tavernDrafts);

      final cancel = await _open(tester, pushRoute: true, failNative: true);
      await _openPushed(tester);
      await tester.tap(find.text(zh.commonCancel));
      await _settle(tester);
      expect(tester.state<_OpenerState>(find.byType(_Opener, skipOffstage: false)).returned, isTrue);
      expect(cancel.views.settings, isNull);
    });

    testWidgets('non-Android keeps the complete Flutter page and no native viewport', (tester) async {
      final tavern = _Drafts()
        ..rows = [
          _summary('draft', [_lin]),
        ];
      final result = await _open(tester, using: tavern, characterId: 'sample-innkeeper', os: 'linux');
      expect(find.byType(TavernDraftsPage), findsOneWidget);
      expect(find.byType(NativeTavernDraftsPage), findsNothing);
      expect(result.views.settings, isNull);
      expect(find.byKey(const ValueKey('tavern-drafts-new')), findsOneWidget);
      expect(find.byKey(const ValueKey('tavern-drafts')), findsOneWidget);
      expect(find.byKey(const ValueKey('tavern-draft-draft')), findsOneWidget);
    });
  });
}
