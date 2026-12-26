import 'dart:async';
import 'dart:io';

import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/share_code/guest_fs.dart';
import 'package:dsh_app/share_code/share_import.dart';
import 'package:dsh_app/share_code/share_models.dart';
import 'package:dsh_app/state/android_features.dart';
import 'package:dsh_app/ui/settings/native_reply_prefs.dart';
import 'package:dsh_app/ui/settings/reply_prefs_page.dart';
import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import '../shell/golden_harness.dart';
import 'support/fake_engine.dart';
import 'support/sheet_support.dart';

void main() {
  test('personal preferences round-trip, replace on import, and delete when cleared', () async {
    final fs = tempGuest();
    addTearDown(() => fs.root.parent.deleteSync(recursive: true));
    writeGuest(fs, '/root/.dsh/AGENTS.md', '$managedAgentsMarker -->\nmanaged');
    const text = '回答用中文。\n保留空行。\n';
    await fs.writeImportedAgentsMd(text);
    expect(await fs.readImportedAgentsMd(), text);
    expect(await fs.readUserAgentsMd(), text);
    final plan = await planImport(
      const ProfileShare(agentsMd: '另一份偏好'),
      localTarget(DshClient.withCarrier(FakeEngine())),
      net: FakeShareNet(),
      fs: fs,
    );
    expect(plan.changes.single.detail, '替换现有内容');
    expect(plan.defaultSelection, isEmpty);
    await fs.deleteImportedAgentsMd();
    expect(fs.file(GuestFs.importedAgentsMd).existsSync(), isFalse);
    expect(await fs.readUserAgentsMd(), isNull);
  });

  testWidgets('save is disabled until edited, saves exactly and returns', (tester) async {
    final fs = tempGuest();
    addTearDown(() => fs.root.parent.deleteSync(recursive: true));
    await tester.pumpWidget(
      goldenApp(
        brightness: Brightness.light,
        overrides: [guestFsProvider.overrideWith((ref) async => fs)],
        home: Builder(
          builder: (context) => Scaffold(
            body: TextButton(
              onPressed: () =>
                  Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => const ReplyPrefsPage())),
              child: const Text('打开偏好'),
            ),
          ),
        ),
      ),
    );
    await tester.tap(find.text('打开偏好'));
    await tester.pumpAndSettle();
    final save = find.byKey(const ValueKey('reply-prefs-save'));
    expect(tester.widget<FilledButton>(save).onPressed, isNull);
    await tester.enterText(find.byKey(const ValueKey('reply-prefs-input')), '用中文回答。');
    await tester.pump();
    expect(tester.widget<FilledButton>(save).onPressed, isNotNull);
    await tester.tap(save);
    await tester.pumpAndSettle();
    expect(find.byType(ReplyPrefsPage), findsNothing);
    expect(await fs.readImportedAgentsMd(), '用中文回答。');
    expect(find.text('已保存'), findsOneWidget);
  });

  for (final text in ['', '用中文回答。\n我主要写 Flutter。']) {
    GuestFs? fs;
    goldenBoth(
      'reply_prefs_${text.isEmpty ? 'empty' : 'filled'}',
      () => const ReplyPrefsPage(),
      overrides: () {
        fs = tempGuest();
        if (text.isNotEmpty) writeGuest(fs!, GuestFs.importedAgentsMd, text);
        addTearDown(() => fs!.root.parent.deleteSync(recursive: true));
        return [guestFsProvider.overrideWith((ref) async => fs)];
      },
    );
  }

  group('Android native ReplyPrefsPage', () {
    Future<void> emit(WidgetTester tester, MethodChannel channel, MethodCall call) async {
      await tester.binding.defaultBinaryMessenger.handlePlatformMessage(
        channel.name,
        channel.codec.encodeMethodCall(call),
        (_) {},
      );
      await tester.pump();
    }

    Future<void> openPage(
      WidgetTester tester, {
      required Future<GuestFs?> Function() loadFs,
      Size size = const Size(390, 844),
      double scale = 1.0,
      double viewInsetBottom = 0.0,
    }) async {
      tester.view.devicePixelRatio = 2;
      tester.view.physicalSize = size * 2;
      tester.view.viewInsets = FakeViewPadding(bottom: viewInsetBottom * 2);
      tester.platformDispatcher.textScaleFactorTestValue = scale;
      addTearDown(tester.view.reset);
      addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
      await tester.pumpWidget(
        goldenApp(
          brightness: Brightness.light,
          overrides: [
            operatingSystemProvider.overrideWithValue('android'),
            guestFsProvider.overrideWith((ref) => loadFs()),
          ],
          home: Builder(
            builder: (context) => Scaffold(
              body: TextButton(
                onPressed: () =>
                    Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => const ReplyPrefsPage())),
                child: const Text('打开偏好'),
              ),
            ),
          ),
        ),
      );
      await tester.tap(find.text('打开偏好'));
      await tester.pumpAndSettle();
    }

    testWidgets('uses AndroidView with no Flutter editor fallback, writes verbatim, and deletes when blank', (
      tester,
    ) async {
      final fs = tempGuest();
      addTearDown(() => fs.root.parent.deleteSync(recursive: true));
      final messenger = tester.binding.defaultBinaryMessenger;
      final channels = <MethodChannel>[];
      final renders = <Map<Object?, Object?>>[];
      messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
        if (call.method == 'resize') return call.arguments;
        if (call.method != 'create') return null;
        expect((call.arguments as Map)['viewType'], nativeReplyPrefsViewType);
        final channel = MethodChannel('$nativeReplyPrefsViewType/${call.arguments['id']}');
        channels.add(channel);
        messenger.setMockMethodCallHandler(channel, (request) async {
          expect(request.method, 'render');
          renders.add((request.arguments as Map).cast<Object?, Object?>());
          return null;
        });
        return 201;
      });
      addTearDown(() {
        for (final channel in [SystemChannels.platform_views, ...channels]) {
          messenger.setMockMethodCallHandler(channel, null);
        }
      });

      await openPage(tester, loadFs: () async => fs, size: const Size(320, 640), scale: 2.0, viewInsetBottom: 240);
      expect(find.byType(AndroidView), findsOneWidget);
      expect(find.byType(TextField), findsNothing);
      expect(find.byType(FilledButton), findsNothing);
      expect(renders.last['loaded'], isTrue);
      expect(renders.last['maxChars'], ProfileShare.maxAgentsMdChars);
      expect(
        const StandardMessageCodec().decodeMessage(const StandardMessageCodec().encodeMessage(renders.last)),
        renders.last,
      );

      // Non-empty text preserves leading/trailing whitespace and blank lines.
      const verbatim = '  回答用中文。\n\n保留首尾空白  ';
      await emit(
        tester,
        channels.single,
        const MethodCall('save', {'viewEpoch': 1, 'text': verbatim, 'editSeq': 1, 'saveSeq': 1}),
      );
      await tester.pumpAndSettle();
      expect(find.byType(ReplyPrefsPage), findsNothing);
      expect(await fs.readImportedAgentsMd(), verbatim);
      expect(find.text(appL10n.commonSaved), findsOneWidget);

      // Whitespace-only save deletes the file instead of keeping an empty one.
      await tester.tap(find.text('打开偏好'));
      await tester.pumpAndSettle();
      expect(renders.last['savedText'], verbatim);
      await emit(
        tester,
        channels.last,
        const MethodCall('save', {'viewEpoch': 1, 'text': '   \n\t ', 'editSeq': 1, 'saveSeq': 1}),
      );
      await tester.pumpAndSettle();
      expect(find.byType(ReplyPrefsPage), findsNothing);
      expect(fs.file(GuestFs.importedAgentsMd).existsSync(), isFalse);
      expect(await fs.readImportedAgentsMd(), isNull);
    });

    testWidgets('save runs strictly once while saving, rejects oversize text, and stays open on failure', (
      tester,
    ) async {
      final fs = _ControlledGuestFs(tempGuest().root);
      addTearDown(() => fs.root.parent.deleteSync(recursive: true));
      final messenger = tester.binding.defaultBinaryMessenger;
      final channels = <MethodChannel>[];
      final renders = <Map<Object?, Object?>>[];
      messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
        if (call.method == 'resize') return call.arguments;
        if (call.method != 'create') return null;
        final channel = MethodChannel('$nativeReplyPrefsViewType/${call.arguments['id']}');
        channels.add(channel);
        messenger.setMockMethodCallHandler(channel, (request) async {
          if (request.method == 'render') {
            renders.add((request.arguments as Map).cast<Object?, Object?>());
          }
          return null;
        });
        return 210;
      });
      addTearDown(() {
        for (final channel in [SystemChannels.platform_views, ...channels]) {
          messenger.setMockMethodCallHandler(channel, null);
        }
      });

      await openPage(tester, loadFs: () async => fs);

      // 65535 * 'a' + '🌙' is 65536 grapheme clusters (65537 UTF-16 units): MUST succeed!
      final atGraphemeLimit = '${'a' * 65535}🌙';
      await emit(
        tester,
        channels.single,
        MethodCall('save', {'viewEpoch': 1, 'text': atGraphemeLimit, 'editSeq': 1, 'saveSeq': 1}),
      );
      await tester.pumpAndSettle();
      expect(find.byType(ReplyPrefsPage), findsNothing);
      expect(await fs.readImportedAgentsMd(), atGraphemeLimit);

      // Re-open and test oversize grapheme count (65537 grapheme clusters): MUST fail!
      await tester.tap(find.text('打开偏好'));
      await tester.pumpAndSettle();
      await emit(
        tester,
        channels.last,
        MethodCall('save', {
          'viewEpoch': 1,
          'text': '${'a' * 65536}🌙',
          'editSeq': 1,
          'saveSeq': 1,
        }),
      );
      expect(fs.writeCalls, 1);
      expect(find.byType(ReplyPrefsPage), findsOneWidget);
      expect(renders.last['error'], appL10n.commonSaveFailed);
      expect(renders.last['ackSaveSeq'], 1);

      // Start one save and send duplicate submit while in flight.
      fs.nextWrite = Completer<void>();
      await emit(
        tester,
        channels.last,
        const MethodCall('save', {'viewEpoch': 1, 'text': '第一次保存', 'editSeq': 2, 'saveSeq': 2}),
      );
      await emit(
        tester,
        channels.last,
        const MethodCall('save', {'viewEpoch': 1, 'text': '重复提交', 'editSeq': 3, 'saveSeq': 3}),
      );
      expect(fs.writeCalls, 2);
      expect(renders.last['saving'], isTrue);
      expect(find.byType(ReplyPrefsPage), findsOneWidget);

      // Write failure keeps page open, displays error, and unlocks saving.
      fs.nextWrite!.completeError(const FileSystemException('disk full'));
      await tester.pumpAndSettle();
      expect(find.byType(ReplyPrefsPage), findsOneWidget);
      expect(renders.last['saving'], isFalse);
      expect(renders.last['error'], appL10n.commonSaveFailed);
      expect(renders.last['ackSaveSeq'], 2);

      // Succeeding save pops the page and persists the text.
      fs.nextWrite = null;
      await emit(
        tester,
        channels.last,
        const MethodCall('save', {'viewEpoch': 1, 'text': '最终文本', 'editSeq': 4, 'saveSeq': 4}),
      );
      await tester.pumpAndSettle();
      expect(fs.writeCalls, 3);
      expect(find.byType(ReplyPrefsPage), findsNothing);
      expect(await fs.readImportedAgentsMd(), '最终文本');
    });

    testWidgets('stale editSeq save does not overwrite newer draft and unlocks native', (tester) async {
      final fs = _ControlledGuestFs(tempGuest().root);
      addTearDown(() => fs.root.parent.deleteSync(recursive: true));
      final messenger = tester.binding.defaultBinaryMessenger;
      final channels = <MethodChannel>[];
      final renders = <Map<Object?, Object?>>[];
      messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
        if (call.method == 'resize') return call.arguments;
        if (call.method != 'create') return null;
        final channel = MethodChannel('$nativeReplyPrefsViewType/${call.arguments['id']}');
        channels.add(channel);
        messenger.setMockMethodCallHandler(channel, (request) async {
          if (request.method == 'render') {
            renders.add((request.arguments as Map).cast<Object?, Object?>());
          }
          return null;
        });
        return 215;
      });
      addTearDown(() {
        for (final channel in [SystemChannels.platform_views, ...channels]) {
          messenger.setMockMethodCallHandler(channel, null);
        }
      });

      await openPage(tester, loadFs: () async => fs);
      await emit(
        tester,
        channels.single,
        const MethodCall('draftChanged', {'viewEpoch': 1, 'text': '新草稿', 'editSeq': 2}),
      );
      // Delayed save with editSeq=1 must NOT overwrite '新草稿' or write to disk.
      await emit(
        tester,
        channels.single,
        const MethodCall('save', {'viewEpoch': 1, 'text': '旧草稿', 'editSeq': 1, 'saveSeq': 1}),
      );
      expect(fs.writeCalls, 0);
      expect(renders.last['text'], '新草稿');
      expect(renders.last['ackSaveSeq'], 1);

      // Save carrying an even newer editSeq=3 (without prior draftChanged) succeeds.
      await emit(
        tester,
        channels.single,
        const MethodCall('save', {'viewEpoch': 1, 'text': '最新草稿', 'editSeq': 3, 'saveSeq': 2}),
      );
      await tester.pumpAndSettle();
      expect(fs.writeCalls, 1);
      expect(await fs.readImportedAgentsMd(), '最新草稿');
      expect(find.byType(ReplyPrefsPage), findsNothing);
    });

    testWidgets('load failure exposes retryLoad that invalidates provider and keeps draft', (tester) async {
      final fs = _ControlledGuestFs(tempGuest().root);
      addTearDown(() => fs.root.parent.deleteSync(recursive: true));
      writeGuest(fs, GuestFs.importedAgentsMd, '恢复后的内容');
      var attempts = 0;
      fs.failRead = true;

      final messenger = tester.binding.defaultBinaryMessenger;
      final channels = <MethodChannel>[];
      final renders = <Map<Object?, Object?>>[];
      messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
        if (call.method == 'resize') return call.arguments;
        if (call.method != 'create') return null;
        final channel = MethodChannel('$nativeReplyPrefsViewType/${call.arguments['id']}');
        channels.add(channel);
        messenger.setMockMethodCallHandler(channel, (request) async {
          if (request.method == 'render') {
            renders.add((request.arguments as Map).cast<Object?, Object?>());
          }
          return null;
        });
        return 216;
      });
      addTearDown(() {
        for (final channel in [SystemChannels.platform_views, ...channels]) {
          messenger.setMockMethodCallHandler(channel, null);
        }
      });

      await openPage(
        tester,
        loadFs: () async {
          attempts++;
          if (attempts == 1) throw StateError('runtime unavailable');
          return fs;
        },
      );
      expect(renders.last['loaded'], isFalse);
      expect(renders.last['error'], appL10n.commonFailedTryAgain);
      expect(renders.last['retryLabel'], appL10n.commonRetry);

      // Retry re-fetches guestFsProvider; strict read error keeps retry visible.
      await emit(tester, channels.single, const MethodCall('retryLoad', {'viewEpoch': 1}));
      await tester.pumpAndSettle();
      expect(attempts, 2);
      expect(renders.last['loaded'], isFalse);
      expect(renders.last['retryLabel'], appL10n.commonRetry);

      // Once read succeeds, editor unlocks with the file contents.
      fs.failRead = false;
      await emit(tester, channels.single, const MethodCall('retryLoad', {'viewEpoch': 1}));
      await tester.pumpAndSettle();
      expect(attempts, 3);
      expect(renders.last['loaded'], isTrue);
      expect(renders.last['retryLabel'], '');
      expect(renders.last['text'], '恢复后的内容');
    });

    testWidgets('save completing while covered, retried, or exiting never pops wrong route', (tester) async {
      final fs = _ControlledGuestFs(tempGuest().root);
      addTearDown(() => fs.root.parent.deleteSync(recursive: true));
      final messenger = tester.binding.defaultBinaryMessenger;
      final channels = <MethodChannel>[];
      var failRender = false;
      messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
        if (call.method == 'resize') return call.arguments;
        if (call.method != 'create') return null;
        final channel = MethodChannel('$nativeReplyPrefsViewType/${call.arguments['id']}');
        channels.add(channel);
        messenger.setMockMethodCallHandler(channel, (request) async {
          if (request.method == 'render' && failRender) throw PlatformException(code: 'render_failed');
          return null;
        });
        return 217 + channels.length;
      });
      addTearDown(() {
        for (final channel in [SystemChannels.platform_views, ...channels]) {
          messenger.setMockMethodCallHandler(channel, null);
        }
      });

      // Case 1: covered by another pushed route.
      await openPage(tester, loadFs: () async => fs);
      fs.nextWrite = Completer<void>();
      await emit(
        tester,
        channels.first,
        const MethodCall('save', {'viewEpoch': 1, 'text': '覆盖期间保存', 'editSeq': 1, 'saveSeq': 1}),
      );
      final navigator = Navigator.of(tester.element(find.byType(ReplyPrefsPage)));
      unawaited(
        navigator.push(MaterialPageRoute<void>(builder: (_) => const Scaffold(body: Text('覆盖页面')))),
      );
      await tester.pumpAndSettle();
      expect(find.text('覆盖页面'), findsOneWidget);

      fs.nextWrite!.complete();
      await tester.pumpAndSettle();
      expect(find.text('覆盖页面'), findsOneWidget);
      expect(find.text(appL10n.commonSaved), findsNothing);
      navigator.pop();
      await tester.pumpAndSettle();
      expect(find.byType(ReplyPrefsPage), findsOneWidget);

      // Case 2: a failed native view is retried while the old save is in flight.
      fs.nextWrite = Completer<void>();
      failRender = true;
      await emit(
        tester,
        channels.first,
        const MethodCall('save', {'viewEpoch': 1, 'text': '重试期间保存', 'editSeq': 2, 'saveSeq': 2}),
      );
      await tester.pumpAndSettle();
      expect(find.byKey(nativeReplyPrefsErrorKey), findsOneWidget);
      failRender = false;
      await tester.tap(find.byKey(nativeReplyPrefsRetryKey));
      await tester.pumpAndSettle();
      expect(channels.length, greaterThan(1));

      fs.nextWrite!.complete();
      await tester.pumpAndSettle();
      expect(find.byType(ReplyPrefsPage), findsOneWidget);
      expect(find.text(appL10n.commonSaved), findsNothing);

      // Case 3: mid-exit pop animation while save settles (page still mounted).
      fs.nextWrite = Completer<void>();
      await emit(
        tester,
        channels.last,
        const MethodCall('save', {'viewEpoch': 2, 'text': '退场期间保存', 'editSeq': 1, 'saveSeq': 1}),
      );
      expect(fs.writeCalls, 3);
      navigator.pop();
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 50));
      expect(find.byType(ReplyPrefsPage), findsOneWidget);

      fs.nextWrite!.complete();
      await tester.pumpAndSettle();
      // Only ReplyPrefsPage popped; the home route underneath stays intact.
      expect(find.byType(ReplyPrefsPage), findsNothing);
      expect(find.text('打开偏好'), findsOneWidget);
      expect(find.text(appL10n.commonSaved), findsNothing);
    });

    testWidgets('render failure shows retry without Flutter fallback, preserves draft, and ignores late callbacks', (
      tester,
    ) async {
      final loadCompleter = Completer<GuestFs?>();
      final fs = _ControlledGuestFs(tempGuest().root);
      addTearDown(() => fs.root.parent.deleteSync(recursive: true));
      writeGuest(fs, GuestFs.importedAgentsMd, '旧内容');

      final messenger = tester.binding.defaultBinaryMessenger;
      final channels = <MethodChannel>[];
      final renders = <Map<Object?, Object?>>[];
      var failNextRender = false;
      messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
        if (call.method == 'resize') return call.arguments;
        if (call.method != 'create') return null;
        final channel = MethodChannel('$nativeReplyPrefsViewType/${call.arguments['id']}');
        channels.add(channel);
        messenger.setMockMethodCallHandler(channel, (request) async {
          if (request.method == 'render') {
            renders.add((request.arguments as Map).cast<Object?, Object?>());
            if (failNextRender) throw PlatformException(code: 'render_failed');
          }
          return null;
        });
        return 220 + channels.length;
      });
      addTearDown(() {
        for (final channel in [SystemChannels.platform_views, ...channels]) {
          messenger.setMockMethodCallHandler(channel, null);
        }
      });

      await openPage(tester, loadFs: () => loadCompleter.future);
      expect(renders.last['loaded'], isFalse);

      // Complete initial load, then user edits a draft before a render failure.
      loadCompleter.complete(fs);
      await tester.pumpAndSettle();
      expect(renders.last['loaded'], isTrue);
      expect(renders.last['text'], '旧内容');

      failNextRender = true;
      await emit(
        tester,
        channels.first,
        const MethodCall('draftChanged', {'viewEpoch': 1, 'text': '尚未保存的草稿', 'editSeq': 1}),
      );
      await tester.pumpAndSettle();

      expect(find.byType(AndroidView), findsNothing);
      expect(find.byType(TextField), findsNothing);
      expect(find.byKey(nativeReplyPrefsErrorKey), findsOneWidget);
      expect(find.byKey(nativeReplyPrefsRetryKey), findsOneWidget);

      // Retired channel callbacks must be dropped.
      await emit(
        tester,
        channels.first,
        const MethodCall('draftChanged', {'viewEpoch': 1, 'text': '来自旧视图的覆盖', 'editSeq': 2}),
      );
      await emit(
        tester,
        channels.first,
        const MethodCall('save', {'viewEpoch': 1, 'text': '来自旧视图的保存', 'editSeq': 2, 'saveSeq': 1}),
      );
      expect(fs.writeCalls, 0);

      // Retry creates a fresh view preserving the unsaved draft and bumping viewEpoch.
      failNextRender = false;
      await tester.tap(find.byKey(nativeReplyPrefsRetryKey));
      await tester.pumpAndSettle();
      expect(channels, hasLength(2));
      expect(renders.last['viewEpoch'], 2);
      expect(renders.last['text'], '尚未保存的草稿');
      expect(renders.last['savedText'], '旧内容');

      // Stale epoch callback on the new channel is ignored.
      await emit(
        tester,
        channels.last,
        const MethodCall('save', {'viewEpoch': 1, 'text': '错误代次', 'editSeq': 1, 'saveSeq': 1}),
      );
      expect(fs.writeCalls, 0);
    });

    testWidgets('late load and save after pop never throw or mutate state', (tester) async {
      final fs = _ControlledGuestFs(tempGuest().root);
      addTearDown(() => fs.root.parent.deleteSync(recursive: true));
      final messenger = tester.binding.defaultBinaryMessenger;
      final channels = <MethodChannel>[];
      messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
        if (call.method == 'resize') return call.arguments;
        if (call.method != 'create') return null;
        final channel = MethodChannel('$nativeReplyPrefsViewType/${call.arguments['id']}');
        channels.add(channel);
        messenger.setMockMethodCallHandler(channel, (_) async => null);
        return 230;
      });
      addTearDown(() {
        for (final channel in [SystemChannels.platform_views, ...channels]) {
          messenger.setMockMethodCallHandler(channel, null);
        }
      });

      await openPage(tester, loadFs: () async => fs);
      fs.nextWrite = Completer<void>();
      await emit(
        tester,
        channels.single,
        const MethodCall('save', {'viewEpoch': 1, 'text': '离页前提交', 'editSeq': 1, 'saveSeq': 1}),
      );
      // Pop before write settles.
      Navigator.of(tester.element(find.byType(ReplyPrefsPage))).pop();
      await tester.pumpAndSettle();
      expect(find.byType(ReplyPrefsPage), findsNothing);

      fs.nextWrite!.complete();
      await tester.pump();
      expect(tester.takeException(), isNull);
    });

    testWidgets('creation timeout shows retry without Flutter editor fallback', (tester) async {
      final fs = tempGuest();
      addTearDown(() => fs.root.parent.deleteSync(recursive: true));
      final messenger = tester.binding.defaultBinaryMessenger;
      final pending = Completer<int>();
      final channels = <MethodChannel>[];
      messenger.setMockMethodCallHandler(SystemChannels.platform_views, (call) async {
        if (call.method == 'resize') return call.arguments;
        if (call.method != 'create') return null;
        final channel = MethodChannel('$nativeReplyPrefsViewType/${call.arguments['id']}');
        channels.add(channel);
        messenger.setMockMethodCallHandler(channel, (_) async => null);
        return channels.length == 1 ? pending.future : 242;
      });
      addTearDown(() {
        for (final channel in [SystemChannels.platform_views, ...channels]) {
          messenger.setMockMethodCallHandler(channel, null);
        }
      });

      await openPage(tester, loadFs: () async => fs);
      await tester.pump(const Duration(seconds: 5));
      await tester.pump();
      expect(find.byType(AndroidView), findsNothing);
      expect(find.byType(TextField), findsNothing);
      expect(find.byKey(nativeReplyPrefsRetryKey), findsOneWidget);

      pending.complete(241);
      await tester.pump();
      expect(find.byType(AndroidView), findsNothing);

      await tester.tap(find.byKey(nativeReplyPrefsRetryKey));
      await tester.pumpAndSettle();
      expect(find.byType(AndroidView), findsOneWidget);
    });
  });
}

class _ControlledGuestFs extends GuestFs {
  _ControlledGuestFs(super.root);

  int writeCalls = 0;
  bool failRead = false;
  Completer<void>? nextWrite;

  @override
  Future<String?> readImportedAgentsMdOrThrow() async {
    if (failRead) throw const FileSystemException('read failed');
    return super.readImportedAgentsMdOrThrow();
  }

  @override
  Future<void> writeImportedAgentsMd(String text) async {
    writeCalls++;
    final pending = nextWrite;
    if (pending != null) {
      await pending.future;
      return;
    }
    await super.writeImportedAgentsMd(text);
  }
}
