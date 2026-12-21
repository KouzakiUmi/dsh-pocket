import 'dart:async';

import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/state/session_search.dart';
import 'package:dsh_app/ui/shell/session_search_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../shell/golden_harness.dart';
import 'session_search_widget_test.dart' as widget show searchOverrides, settleSearch;
import 'support.dart';

class _ControlledSearch extends FakeContentSearch {
  _ControlledSearch()
    : super(results: const {'登录': (items: loginHits, hasMore: false), '深色': (items: <ContentHit>[], hasMore: false)});

  final gates = <String, Completer<void>>{};

  @override
  Future<({List<ContentHit> items, bool hasMore})> search(String query) async {
    calls.add(query);
    await gates[query]?.future;
    return results[query] ?? (items: const <ContentHit>[], hasMore: false);
  }
}

void main() {
  late List<Map> renders;
  late List<MethodChannel> channels;
  late bool failRender;
  final messenger = TestWidgetsFlutterBinding.ensureInitialized().defaultBinaryMessenger;

  setUp(() {
    SharedPreferences.setMockInitialValues({});
    renders = [];
    channels = [];
    failRender = false;
    messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
      if (call.method == 'resize') return call.arguments;
      if (call.method != 'create') return null;
      final args = call.arguments as Map;
      expect(args['viewType'], 'dsh/native/session_search');
      final created = MethodChannel('dsh/native/session_search/${args['id']}');
      channels.add(created);
      messenger.setMockMethodCallHandler(created, (call) async {
        expect(call.method, 'render');
        if (failRender) throw PlatformException(code: 'render_failed');
        renders.add(call.arguments as Map);
        return null;
      });
      return 800 + (args['id'] as int);
    });
    addTearDown(() {
      messenger.setMockMethodCallHandler(SystemChannels.platform_views, null);
      for (final channel in channels) {
        messenger.setMockMethodCallHandler(channel, null);
      }
    });
  });

  Map model() => renders.last;

  Future<void> open(
    WidgetTester tester,
    FakeContentSearch backend, {
    bool archivedOnly = false,
    String os = 'android',
    ValueChanged<String?>? onPicked,
  }) async {
    usePhoneSurface(tester);
    await tester.pumpWidget(
      goldenApp(
        brightness: Brightness.light,
        home: Builder(
          builder: (context) => Scaffold(
            body: Center(
              child: TextButton(
                onPressed: () async {
                  final selected = await showSessionSearch(context, archivedOnly: archivedOnly);
                  onPicked?.call(selected);
                },
                child: const Text('open'),
              ),
            ),
          ),
        ),
        overrides: [...widget.searchOverrides(backend), operatingSystemProvider.overrideWithValue(os)],
      ),
    );
    await tester.tap(find.text('open'));
    await tester.pumpAndSettle();
  }

  Future<void> emit(WidgetTester tester, String method, Map args, {bool pump = true}) async {
    final channel = channels.last;
    await messenger.handlePlatformMessage(
      channel.name,
      channel.codec.encodeMethodCall(MethodCall(method, args)),
      (_) {},
    );
    if (pump) await tester.pump();
  }

  Future<void> input(WidgetTester tester, int seq, String query, {int composingStart = -1, int composingEnd = -1}) =>
      emit(tester, 'input', {
        'viewEpoch': model()['viewEpoch'],
        'inputSeq': seq,
        'query': query,
        'composingStart': composingStart,
        'composingEnd': composingEnd,
      });

  List<Map> rows() => (model()['rows'] as List).cast<Map>();

  void expectModel() {
    for (final key in ['viewEpoch', 'revision', 'inputSeq']) {
      expect(model()[key], isA<int>(), reason: key);
    }
    for (final key in ['hint', 'backLabel', 'clearLabel', 'archivedLabel', 'query']) {
      expect(model()[key], isA<String>(), reason: key);
    }
    expect(model()['archivedOnly'], isA<bool>());
    for (final key in ['bg', 'fg', 'muted', 'accent', 'card', 'divider', 'selectedFill']) {
      expect(model()[key], isA<int>(), reason: key);
    }
    for (final key in ['notice', 'detail', 'footer', 'retryLabel']) {
      if (model()[key] != null) expect(model()[key], isA<String>(), reason: key);
    }
    if (model()['loading'] != null) expect(model()['loading'], isA<bool>());
    for (final row in rows()) {
      for (final key in ['title', 'date', 'semantics']) {
        expect(row[key], isA<String>(), reason: key);
      }
      for (final key in ['archived', 'current', 'running']) {
        expect(row[key], isA<bool>(), reason: key);
      }
      expect(row.containsKey('sessionId'), isFalse);
      for (final key in ['titleRanges', 'excerptRanges']) {
        final ranges = (row[key] as List?)?.cast<int>() ?? const <int>[];
        expect(ranges.length.isEven, isTrue);
        for (var i = 0; i < ranges.length; i += 2) {
          expect(ranges[i], greaterThanOrEqualTo(0));
          expect(ranges[i + 1], greaterThanOrEqualTo(ranges[i]));
        }
      }
    }
  }

  int rowIndex(String title) => rows().indexWhere((row) => row['title'] == title);

  Future<void> pick(WidgetTester tester, int index, {int? revision, int? inputSeq}) => emit(tester, 'pick', {
    'viewEpoch': model()['viewEpoch'],
    'revision': revision ?? model()['revision'],
    'inputSeq': inputSeq ?? model()['inputSeq'],
    'index': index,
  });

  testWidgets('Android renders title hits, delayed content and UTF16 ranges without session ids', (tester) async {
    final gate = Completer<void>();
    final backend = FakeContentSearch(results: const {'登录': (items: loginHits, hasMore: false)})..gate = gate;
    await open(tester, backend);
    expect(find.byType(AndroidView), findsOneWidget);
    expect(model()['inputSeq'], 0);
    expect(model()['query'], isEmpty);
    expectModel();

    await input(tester, 1, '登录');
    expect(rows(), hasLength(3));
    expect(model()['loading'], isTrue);
    await widget.settleSearch(tester);
    expect(backend.calls, ['登录']);
    expect(rows(), hasLength(3));
    expectModel();
    final title = rows()[rowIndex('修复登录按钮重复提交')];
    expect(title['titleRanges'], [2, 4]);
    expect(title['running'], isTrue);
    expect(rows()[rowIndex('旧版登录接口迁移笔记')]['archived'], isTrue);

    gate.complete();
    await tester.pump();
    await tester.pump();
    expect(rows(), hasLength(4));
    final content = rows()[rowIndex('Retrofit 拦截器加 token 刷新')];
    expect(content['excerpt'], contains('跳回「登录」页'));
    expect((content['excerptRanges'] as List), isNotEmpty);
    expect(model()['inputSeq'], 1);
    expectModel();
  });

  testWidgets('IME composition does not search and input sequence advances on commit and clear', (tester) async {
    final backend = FakeContentSearch();
    await open(tester, backend);
    await input(tester, 1, 'denglu', composingStart: 0, composingEnd: 6);
    await tester.pump(const Duration(milliseconds: 600));
    expect(backend.calls, isEmpty);
    expect(model()['inputSeq'], 1);
    expect(model()['query'], 'denglu');

    await input(tester, 2, '登录');
    await widget.settleSearch(tester);
    expect(backend.calls, ['登录']);
    await input(tester, 1, 'old');
    await input(tester, 3, '登录', composingStart: 1, composingEnd: 3);
    await input(tester, 4, '😀' * 101);
    expect(model()['query'], '登录');
    expect(model()['inputSeq'], 2);
    expect(rows(), hasLength(3));
    await input(tester, 3, '');
    expect(model()['inputSeq'], 3);
    expect(model()['query'], isEmpty);
    expect(rows(), isEmpty);
  });

  testWidgets('stale results and stale, out-of-range or duplicate picks cannot open a session', (tester) async {
    final backend = _ControlledSearch();
    backend.gates['登录'] = Completer<void>();
    String? picked;
    await open(tester, backend, onPicked: (id) => picked = id);
    await input(tester, 1, '登录');
    await widget.settleSearch(tester);
    expect(backend.calls, ['登录']);

    await input(tester, 2, '深色');
    await widget.settleSearch(tester);
    expect(backend.calls, ['登录', '深色']);
    expect(rowIndex('给设置页加深色模式'), greaterThanOrEqualTo(0));
    backend.gates['登录']!.complete();
    await tester.pump();
    expect(rowIndex('给设置页加深色模式'), greaterThanOrEqualTo(0));
    expect(rowIndex('修复登录按钮重复提交'), -1);

    final currentRevision = model()['revision'] as int;
    final currentIndex = rowIndex('给设置页加深色模式');
    for (final call in [
      () => pick(tester, currentIndex, revision: currentRevision - 1),
      () => pick(tester, currentIndex, inputSeq: 1),
      () => pick(tester, -1),
      () => pick(tester, 999),
    ]) {
      await call();
    }
    expect(find.byType(SessionSearchPage), findsOneWidget);
    expect(picked, isNull);
    await pick(tester, currentIndex);
    await tester.pumpAndSettle();
    expect(picked, 's3');
    expect(find.byType(SessionSearchPage), findsNothing);
    await pick(tester, currentIndex);
    expect(picked, 's3');
  });

  testWidgets('archived browsing stays archived, clears back to the list and honors back epoch', (tester) async {
    final backend = FakeContentSearch(results: const {'登录': (items: loginHits, hasMore: false)});
    String? picked = 'sentinel';
    await open(tester, backend, archivedOnly: true, onPicked: (id) => picked = id);
    expect(model()['archivedOnly'], isTrue);
    expect(rows(), hasLength(1));
    expect(rows().single['archived'], isTrue);
    expect(backend.calls, isEmpty);
    await input(tester, 1, '登录');
    await widget.settleSearch(tester);
    expect(rows(), hasLength(1));
    expect(rows().single['title'], '旧版登录接口迁移笔记');
    expect(rowIndex('修复登录按钮重复提交'), -1);
    await input(tester, 2, '');
    expect(rows(), hasLength(1));

    await emit(tester, 'back', {'viewEpoch': 0});
    expect(find.byType(SessionSearchPage), findsOneWidget);
    await emit(tester, 'back', {'viewEpoch': model()['viewEpoch']});
    await tester.pumpAndSettle();
    expect(find.byType(SessionSearchPage), findsNothing);
    expect(picked, isNull);
  });

  testWidgets('failed content search retries within its view epoch and refreshes results', (tester) async {
    final backend = FakeContentSearch(
      results: const {'登录': (items: loginHits, hasMore: false)},
      error: const DshTransportException('socket closed'),
    );
    await open(tester, backend);
    await input(tester, 1, '登录');
    await widget.settleSearch(tester);
    expect(model()['retryLabel'], isNotNull);
    expect(rows(), hasLength(3));
    final oldEpoch = model()['viewEpoch'] as int;
    backend.error = null;
    await emit(tester, 'retry', {
      'viewEpoch': model()['viewEpoch'],
      'revision': model()['revision'],
      'inputSeq': model()['inputSeq'],
    });
    await tester.pump();
    await tester.pump();
    expect(model()['viewEpoch'], oldEpoch);
    expect(model()['retryLabel'], isNull);
    expect(rows(), hasLength(4));
    expectModel();
  });

  testWidgets('failed native panel retries with a new epoch and acknowledges no stale input', (tester) async {
    final backend = FakeContentSearch();
    await open(tester, backend);
    await input(tester, 1, '登录');
    await widget.settleSearch(tester);
    final oldEpoch = model()['viewEpoch'] as int;
    failRender = true;
    await input(tester, 2, '深色');
    await tester.pumpAndSettle();
    expect(find.byType(TextField), findsNothing);
    expect(find.byKey(const ValueKey('native-session-search-retry')), findsOneWidget);
    failRender = false;
    await tester.tap(find.byKey(const ValueKey('native-session-search-retry')));
    await tester.pumpAndSettle();
    expect(model()['viewEpoch'], greaterThan(oldEpoch));
    expect(model()['inputSeq'], 0);
    expect(model()['query'], '深色');
    await emit(tester, 'input', {
      'viewEpoch': oldEpoch,
      'inputSeq': 3,
      'query': '登录',
      'composingStart': -1,
      'composingEnd': -1,
    });
    expect(model()['query'], '深色');
    expect(model()['inputSeq'], 0);
    await pick(tester, 0, revision: 1, inputSeq: 2);
    expect(find.byType(SessionSearchPage), findsOneWidget);
  });

  testWidgets('non-Android keeps the existing Flutter search page', (tester) async {
    final backend = FakeContentSearch(results: const {'登录': (items: loginHits, hasMore: false)});
    await open(tester, backend, os: 'ohos');
    expect(find.byType(AndroidView), findsNothing);
    expect(find.byType(TextField), findsOneWidget);
    await tester.enterText(find.byType(TextField), '登录');
    await widget.settleSearch(tester);
    expect(find.byType(SearchResultTile), findsNWidgets(4));
  });
}
