import 'dart:async';

import 'package:dsh_app/state/agent_backend_state.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/connection_state.dart';
import 'package:dsh_app/state/draft_store.dart';
import 'package:dsh_app/state/hosts_state.dart';
import 'package:dsh_app/ui/chat/agent/agent_handoff_sheet.dart';
import 'package:dsh_app/ui/common/native_action_panel.dart';
import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart';

const _privateText = 'private handoff body';
const _handoff = AgentHandoff(goal: _privateText, changedFiles: ['/private/source.dart']);

class _Chat extends AgentChatController {
  final requests = <Completer<AgentHandoff>>[];
  bool failSynchronously = false;
  int _conversation = 0;

  @override
  AgentChatView build() =>
      AgentChatView(backendId: ref.watch(agentBackendChoiceProvider) ?? '', conversation: ++_conversation);

  @override
  Future<AgentHandoff> handoff() {
    if (failSynchronously) throw StateError('source session unavailable');
    final request = Completer<AgentHandoff>();
    requests.add(request);
    return request.future;
  }

  void change({String backend = 'claude'}) => state = AgentChatView(backendId: backend, conversation: ++_conversation);
}

class _Choice extends AgentBackendChoiceController {
  int calls = 0;
  bool fail = false;
  Completer<void>? pending;

  @override
  String? build() => 'claude';

  @override
  Future<void> select(String? backendId, {bool Function()? beforeSelect}) async {
    calls++;
    await pending?.future;
    if (fail) throw StateError('switch failed');
    if (beforeSelect?.call() == false) return;
    state = backendId;
  }
}

class _Disabled extends DisabledAgentBackends {
  @override
  Future<Set<String>> build() async => {'disabled'};

  void disableCodex() => state = const AsyncData({'disabled', 'codex'});
}

class _Host extends ActiveHostController {
  @override
  HostRef build() => HostRef.local;

  @override
  void select(HostRef host) => state = host;
}

class _Link extends Notifier<HostConnection?> {
  @override
  HostConnection? build() => fakeConnection;

  void disconnect() => state = null;
}

final _linkProvider = NotifierProvider<_Link, HostConnection?>(_Link.new);

AgentBackendInfo _backend(String id, {bool installed = true, bool stale = false, String? installVersion}) =>
    AgentBackendInfo(
      id: id,
      label: id,
      acp: false,
      installed: installed,
      stale: stale,
      installVersion: installVersion,
      hint: '/private/backend-config',
      version: '1.0',
    );

void main() {
  setUpAll(loadTestFonts);
  setUp(() => SharedPreferences.setMockInitialValues({}));

  late _Chat chat;
  late _Choice choice;
  late ProviderContainer container;
  late MethodChannel channel;
  late Map model;
  late L10n l10n;
  late bool failRender;

  Future<void> open(WidgetTester tester, {bool android = true}) async {
    usePhoneView(tester);
    chat = _Chat();
    choice = _Choice();
    failRender = false;
    final messenger = tester.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      expect(args['viewType'], 'dsh/native/action_panel');
      final current = channel = MethodChannel("dsh/native/action_panel/${args['id']}");
      messenger.setMockMethodCallHandler(current, (call) async {
        expect(call.method, 'render');
        if (failRender) throw PlatformException(code: 'render-failed');
        model = call.arguments as Map;
        return null;
      });
      addTearDown(() => messenger.setMockMethodCallHandler(current, null));
      return 100 + (args['id'] as int);
    });
    addTearDown(() => messenger.setMockMethodCallHandler(SystemChannels.platform_views, null));
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: Builder(
            builder: (context) => TextButton(
              onPressed: () => unawaited(showAgentHandoffSheet(context)),
              child: const Text('open handoff'),
            ),
          ),
        ),
        overrides: [
          operatingSystemProvider.overrideWithValue(android ? 'android' : 'linux'),
          activeHostProvider.overrideWith(_Host.new),
          activeConnectionProvider.overrideWith((ref) => AsyncData(ref.watch(_linkProvider))),
          agentChatProvider.overrideWith(() => chat),
          agentBackendChoiceProvider.overrideWith(() => choice),
          disabledAgentBackendsProvider.overrideWith(_Disabled.new),
          agentBackendsProvider.overrideWith(
            (ref) async => AgentBackendsSnapshot(
              live: const [],
              backends: [
                _backend('claude'),
                _backend('codex'),
                _backend('pi'),
                _backend('disabled'),
                _backend('missing', installed: false),
                _backend('stale', stale: true),
                _backend('installing', installVersion: '2.0'),
              ],
            ),
          ),
        ],
      ),
    );
    final context = tester.element(find.text('open handoff'));
    container = ProviderScope.containerOf(context);
    l10n = context.l10n;
    await tester.tap(find.text('open handoff'));
    await tester.pumpAndSettle();
  }

  Future<void> event(WidgetTester tester, MethodChannel target, Map payload) => tester.binding.defaultBinaryMessenger
      .handlePlatformMessage(target.name, target.codec.encodeMethodCall(MethodCall('pick', payload)), (_) {});

  Map pickArgs([int index = 0]) => {'revision': model['revision'], 'group': 0, 'index': index};

  String? draft([String backend = 'codex']) =>
      container.read(draftStoreProvider).drafts['agent:local.local:$backend:new']?.text;

  Future<void> pick(WidgetTester tester, [int index = 0]) async {
    await event(tester, channel, pickArgs(index));
    await tester.pump();
  }

  Future<void> finishPreview(WidgetTester tester, [AgentHandoff handoff = _handoff]) async {
    chat.requests.last.complete(handoff);
    await tester.pumpAndSettle();
  }

  testWidgets('Android exposes only eligible labels and versions; preview stays local and selection is single use', (
    tester,
  ) async {
    await open(tester);
    expect(find.byType(AndroidView), findsOneWidget);
    container.read(draftStoreProvider.notifier).save('agent:local.local:claude:new', 'source draft', const []);
    final rows = (model['groups'] as List).single['rows'] as List;
    expect(rows.map((row) => row['label']), ['codex', 'pi']);
    expect(rows.every((row) => row['hint'] == '1.0'), isTrue);
    expect(model.toString(), isNot(contains('/private')));
    expect(model.toString(), isNot(contains(_privateText)));
    await event(tester, channel, {'revision': (model['revision'] as int) - 1, 'group': 0, 'index': 0});
    await event(tester, channel, {'revision': model['revision'], 'group': -1, 'index': 0});
    expect(chat.requests, isEmpty);
    final oldChannel = channel;
    final oldArgs = pickArgs();
    final oldTap = tester.widget<NativeActionPanel>(find.byType(NativeActionPanel)).groups.single.rows.first.onTap!;
    await event(tester, oldChannel, oldArgs);
    await event(tester, oldChannel, oldArgs);
    await tester.pump();
    expect(chat.requests, hasLength(1));
    expect(choice.calls, 0);
    expect(draft(), isNull);
    await finishPreview(tester);
    expect(find.byType(AndroidView), findsNothing);
    expect(tester.widget<SelectableText>(find.byType(SelectableText)).data, contains(_privateText));
    expect(model.toString(), isNot(contains(_privateText)));
    await tester.tap(find.text(l10n.agentHandoffBack));
    await tester.pumpAndSettle();
    expect(channel.name, isNot(oldChannel.name));
    oldTap();
    await event(tester, oldChannel, oldArgs);
    expect(chat.requests, hasLength(1));
    await pick(tester, 1);
    expect(chat.requests, hasLength(2));
    await finishPreview(tester);
    await tester.tap(find.text(l10n.agentHandoffStart('pi')));
    await tester.pumpAndSettle();
    expect(choice.calls, 1);
    expect(container.read(agentBackendChoiceProvider), 'pi');
    expect(draft('pi'), contains(_privateText));
    expect(draft('claude'), 'source draft');
    expect(find.text(l10n.agentHandoffTo('pi')), findsNothing);
  });

  testWidgets('a tall native target list scrolls inside the available sheet height', (tester) async {
    await open(tester);
    await tester.binding.defaultBinaryMessenger.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(const MethodCall('height', 1800)),
      (_) {},
    );
    await tester.pumpAndSettle();
    expect(tester.takeException(), isNull);
    expect(tester.getSize(find.byType(AndroidView)).height, lessThan(844));
  });

  testWidgets('back cancels a pending preview, late results stay retired, and a failed preview can retry', (
    tester,
  ) async {
    await open(tester);
    await pick(tester);
    final first = chat.requests.single;
    await tester.tap(find.text(l10n.agentHandoffBack));
    await tester.pumpAndSettle();
    await pick(tester, 1);
    first.complete(const AgentHandoff(goal: 'old request'));
    await tester.pump();
    expect(find.byType(SelectableText), findsNothing);
    chat.requests.last.completeError(StateError('preview failed'));
    await tester.pumpAndSettle();
    expect(find.text(l10n.agentHandoffFailed), findsOneWidget);
    expect(find.text(l10n.agentHandoffBack), findsOneWidget);
    final retry = tester.widget<TextButton>(find.widgetWithText(TextButton, l10n.commonRetry)).onPressed!;
    retry();
    retry();
    await tester.pump();
    expect(chat.requests, hasLength(3));
    await finishPreview(tester);
    expect(tester.widget<SelectableText>(find.byType(SelectableText)).data, isNot(contains('old request')));
    expect(choice.calls, 0);
  });

  for (final scope in ['conversation', 'backend', 'host', 'connection']) {
    testWidgets('$scope changes retire native callbacks even if the source is later restored', (tester) async {
      await open(tester);
      final oldChannel = channel;
      final oldArgs = pickArgs();
      final oldTap = tester.widget<NativeActionPanel>(find.byType(NativeActionPanel)).groups.single.rows.first.onTap!;
      switch (scope) {
        case 'host':
          container.read(activeHostProvider.notifier).select(const HostRef.ssh('other'));
          container.read(activeHostProvider.notifier).select(HostRef.local);
        case 'connection':
          container.read(_linkProvider.notifier).disconnect();
        case 'backend':
          chat.change(backend: 'pi');
        default:
          chat.change();
      }
      oldTap();
      await event(tester, oldChannel, oldArgs);
      await tester.pumpAndSettle();
      expect(chat.requests, isEmpty);
      expect(choice.calls, 0);
      expect(find.byType(AndroidView), findsNothing);
      expect(find.text(l10n.agentHandoffFailed), findsOneWidget);
      await tester.tap(find.text(l10n.commonCancel));
      await tester.pumpAndSettle();
      expect(find.text('open handoff'), findsOneWidget);
    });
  }

  testWidgets('synchronous handoff failure is shown and can retry without leaking an error', (tester) async {
    await open(tester);
    chat.failSynchronously = true;
    await pick(tester);
    await tester.pumpAndSettle();
    expect(tester.takeException(), isNull);
    expect(find.text(l10n.agentHandoffFailed), findsOneWidget);
    chat.failSynchronously = false;
    await tester.tap(find.text(l10n.commonRetry));
    await tester.pump();
    await finishPreview(tester);
    expect(find.byType(SelectableText), findsOneWidget);
  });

  testWidgets('changing the source during a pending preview discards late content', (tester) async {
    await open(tester);
    await pick(tester);
    chat.change();
    chat.requests.single.complete(_handoff);
    await tester.pumpAndSettle();
    expect(find.byType(SelectableText), findsNothing);
    expect(find.text(l10n.agentHandoffFailed), findsOneWidget);
    expect(draft(), isNull);
    expect(choice.calls, 0);
  });

  testWidgets('continue is single flight; its completion cannot pop a route opened above the sheet', (tester) async {
    await open(tester);
    await pick(tester);
    await finishPreview(tester);
    choice.pending = Completer<void>();
    final start = tester.widget<FilledButton>(find.byType(FilledButton)).onPressed!;
    start();
    start();
    await tester.pump();
    expect(choice.calls, 1);
    final context = tester.element(find.text(l10n.agentHandoffTo('codex')));
    unawaited(
      Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('other page')))),
    );
    await tester.pumpAndSettle();
    choice.pending!.complete();
    await tester.pumpAndSettle();
    expect(find.text('other page'), findsOneWidget);
    expect(draft(), isNull);
    expect(container.read(agentBackendChoiceProvider), 'claude');
    Navigator.of(tester.element(find.text('other page'))).pop();
    await tester.pumpAndSettle();
    expect(find.text(l10n.agentHandoffTo('codex')), findsOneWidget);
  });

  testWidgets('completion after dismissing the sheet leaves the underlying page open', (tester) async {
    await open(tester);
    await pick(tester);
    await finishPreview(tester);
    choice.pending = Completer<void>();
    await tester.tap(find.text(l10n.agentHandoffStart('codex')));
    await tester.pump();
    Navigator.of(tester.element(find.byType(SelectableText))).pop();
    await tester.pumpAndSettle();
    choice.pending!.complete();
    await tester.pumpAndSettle();
    expect(find.text('open handoff'), findsOneWidget);
    expect(draft(), isNull);
    expect(container.read(agentBackendChoiceProvider), 'claude');
    expect(tester.takeException(), isNull);
  });

  testWidgets('failed continuation keeps preview and can retry, while newly disabled targets cannot continue', (
    tester,
  ) async {
    await open(tester);
    await pick(tester);
    await finishPreview(tester);
    choice.fail = true;
    await tester.tap(find.text(l10n.agentHandoffStart('codex')));
    await tester.pumpAndSettle();
    expect(choice.calls, 1);
    expect(draft(), isNull);
    expect(find.text(l10n.agentHandoffFailed), findsOneWidget);
    expect(find.byType(SelectableText), findsOneWidget);
    final disabled = container.read(disabledAgentBackendsProvider.notifier) as _Disabled;
    disabled.disableCodex();
    await tester.tap(find.text(l10n.agentHandoffStart('codex')));
    await tester.pumpAndSettle();
    expect(choice.calls, 1);
    container.invalidate(disabledAgentBackendsProvider);
    await tester.pumpAndSettle();
    choice.fail = false;
    await tester.tap(find.text(l10n.agentHandoffStart('codex')));
    await tester.pumpAndSettle();
    expect(choice.calls, 2);
    expect(_privateText.allMatches(draft()!), hasLength(1));
    expect(find.text(l10n.agentHandoffTo('codex')), findsNothing);
  });

  testWidgets('native render failure offers retry and cancellation without Flutter target rows', (tester) async {
    await open(tester);
    failRender = true;
    container.invalidate(agentBackendsProvider);
    await tester.pumpAndSettle();
    expect(find.byKey(const ValueKey('native-action-retry')), findsOneWidget);
    expect(find.text('codex'), findsNothing);
    expect(find.text(l10n.commonCancel), findsOneWidget);
    failRender = false;
    await tester.tap(find.byKey(const ValueKey('native-action-retry')));
    await tester.pumpAndSettle();
    expect(find.byType(AndroidView), findsOneWidget);
    await pick(tester);
    expect(chat.requests, hasLength(1));
    await finishPreview(tester);
  });

  testWidgets('non Android retains Flutter selection and cancelling never creates a draft', (tester) async {
    await open(tester, android: false);
    expect(find.byType(AndroidView), findsNothing);
    expect(find.text('codex'), findsOneWidget);
    await tester.tap(find.text('codex'));
    await tester.pump();
    await finishPreview(tester);
    Navigator.of(tester.element(find.byType(SelectableText))).pop();
    await tester.pumpAndSettle();
    expect(draft(), isNull);
    expect(choice.calls, 0);
  });
}
