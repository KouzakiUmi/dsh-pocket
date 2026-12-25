import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/ui/terminal/terminal_login_link.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:xterm/xterm.dart' show Terminal, TerminalView;

import 'support.dart';

const _qwenBoxScreen =
    '╭──────────────────────────────────────────╮\r\n'
    '│ Authenticate in browser                  │\r\n'
    '│ https://chat.qwen.ai/authorize?user_c    │\r\n'
    '│ ode=TEST-TEST&client=cli&entry=qwen_c    │\r\n'
    '│ ode&paywallScene=cli                     │\r\n'
    '│                                          │\r\n'
    '│ Waiting for authorization...             │\r\n'
    '╰──────────────────────────────────────────╯\r\n';

const _qwenExpectedUrl =
    'https://chat.qwen.ai/authorize?user_code=TEST-TEST&client=cli&entry=qwen_code&paywallScene=cli';

void main() {
  setUp(() {
    SharedPreferences.setMockInitialValues({});
    debugTerminalLoginLauncher = null;
  });

  tearDown(() => debugTerminalLoginLauncher = null);

  group('terminal login link detection', () {
    test('unwraps Qwen Code TUI boxed URL with right padding and │ borders', () {
      final uri = detectTerminalLoginLink(_qwenBoxScreen.split('\r\n'));
      expect(uri?.toString(), _qwenExpectedUrl);
      expect(uri?.host, 'chat.qwen.ai');
    });

    test('extracts visible lines from xterm Terminal including ANSI colors and wrap', () {
      final terminal = Terminal();
      terminal.resize(44, 16);
      terminal.write(
        '\x1b[36m╭──────────────────────────────────────────╮\x1b[0m\r\n'
        '\x1b[36m│\x1b[0m \x1b[4mhttps://chat.qwen.ai/authorize?user_c\x1b[0m    \x1b[36m│\x1b[0m\r\n'
        '\x1b[36m│\x1b[0m ode=TEST-TEST&client=cli&entry=qwen_c    \x1b[36m│\x1b[0m\r\n'
        '\x1b[36m│\x1b[0m ode&paywallScene=cli                     \x1b[36m│\x1b[0m\r\n'
        '\x1b[36m╰──────────────────────────────────────────╯\x1b[0m\r\n',
      );

      final visible = extractVisibleTerminalLines(terminal);
      final uri = detectTerminalLoginLink(visible);
      expect(uri?.toString(), _qwenExpectedUrl);

      // Coalesces physical soft wraps inside xterm as well.
      final narrow = Terminal();
      narrow.resize(32, 10);
      narrow.write('https://auth.openai.com/oauth/authorize?client_id=abc&response_type=code\r\n');
      final narrowUri = detectTerminalLoginLink(extractVisibleTerminalLines(narrow));
      expect(narrowUri?.toString(), 'https://auth.openai.com/oauth/authorize?client_id=abc&response_type=code');
    });

    test('supports common CLI login URLs and isolates trailing prose', () {
      const samples = [
        [
          '│ Open https://auth.openai.com/codex/device │',
          '│ Enter code: ABCD-EFGH                     │',
        ],
        [
          '  https://auth.openai.com/oauth/authorize?client_id=codex&code=123',
        ],
        [
          '  https://claude.ai/oauth/authorize?code=true&',
          '  client_id=claude-cli',
        ],
        [
          '│ https://accounts.google.com/o/oauth2/v2/auth?client_i │',
          '│ d=gemini-cli&scope=openid                             │',
        ],
        [
          '│ https://github.com/login/device           │',
          '│ Waiting...                                │',
        ],
        [
          '  https://opencode.ai/auth?session=cli-1',
        ],
        [
          '  https://app.kiro.dev/signin?state=s1&redirect_uri=http%3A%2F%2Flocalhost%3A3128',
        ],
        [
          '  https://app.perchai.app/api/perch-terminal/cli-auth/start?provider=google',
        ],
        [
          '  https://app.devin.ai/auth/cli/continue?state=s1',
        ],
      ];

      final urls = samples.map((lines) => detectTerminalLoginLink(lines)?.toString()).toList();
      expect(urls, [
        'https://auth.openai.com/codex/device',
        'https://auth.openai.com/oauth/authorize?client_id=codex&code=123',
        'https://claude.ai/oauth/authorize?code=true&client_id=claude-cli',
        'https://accounts.google.com/o/oauth2/v2/auth?client_id=gemini-cli&scope=openid',
        'https://github.com/login/device',
        'https://opencode.ai/auth?session=cli-1',
        'https://app.kiro.dev/signin?state=s1&redirect_uri=http%3A%2F%2Flocalhost%3A3128',
        'https://app.perchai.app/api/perch-terminal/cli-auth/start?provider=google',
        'https://app.devin.ai/auth/cli/continue?state=s1',
      ]);
    });

    test('picks the latest valid login URL when multiple links appear in viewport', () {
      final uri = detectTerminalLoginLink(const [
        'https://github.com/login/device',
        'done',
        '│ https://chat.qwen.ai/authorize?user_c    │',
        '│ ode=TEST-TEST&client=cli&entry=qwen_c    │',
        '│ ode&paywallScene=cli                     │',
      ]);
      expect(uri?.toString(), _qwenExpectedUrl);
    });

    test('rejects spoofed domains, dangerous schemes and non-login URLs', () {
      const rejected = [
        // Spoofed domains & homographs
        'https://chat.qwen.ai.evil.com/authorize?user_code=TEST',
        'https://evil-chat.qwen.ai/authorize?user_code=TEST',
        'https://auth.openai.com.phish.org/codex/device',
        'https://chat.qwen.ai@evil.com/authorize?user_code=TEST',
        'https://accounts.google.com:8443/o/oauth2/v2/auth',
        'https://127.0.0.1/authorize?user_code=TEST',
        'https://[::1]/authorize?user_code=TEST',
        'https://localhost/oauth/authorize',
        'https://xn--cht-0na.qwen.ai/authorize?user_code=TEST',
        'https://ch\u0430t.qwen.ai/authorize?user_code=TEST', // Cyrillic 'а'
        // Dangerous / plaintext schemes
        'http://chat.qwen.ai/authorize?user_code=TEST',
        'javascript:alert(1)',
        'data:text/html,<script>alert(1)</script>',
        'file:///etc/passwd',
        'intent://chat.qwen.ai/authorize#Intent;scheme=https;end',
        'tel:+1234567890',
        'mailto:user@example.com',
        // Non-login paths on allowlisted domains
        'https://github.com/qwen-code/qwen-code',
        'https://claude.ai/pricing',
        'https://chat.qwen.ai/',
        'https://app.kiro.dev/pricing',
        'https://app.kiro.dev.evil.com/signin',
        'https://app.perchai.app/other',
        'https://app.perchai.app.evil.com/api/perch-terminal/cli-auth/start',
        'https://app.devin.ai/settings',
        'https://evil-app.devin.ai/auth/cli/continue',
      ];

      for (final candidate in rejected) {
        expect(parseTrustedLoginUri(candidate), isNull, reason: 'should reject: $candidate');
        expect(detectTerminalLoginLink([candidate]), isNull, reason: 'should ignore: $candidate');
      }
    });
  });

  group('TerminalPage login link bar', () {
    final zh = lookupL10n(AppLocale.zhCN);

    testWidgets('coalesces rapid output, shows domain only, never auto-opens/copies, and preserves keyboard', (
      tester,
    ) async {
      final launched = <Uri>[];
      debugTerminalLoginLauncher = (uri) async {
        launched.add(uri);
        return true;
      };

      final copied = <String>[];
      final messenger = tester.binding.defaultBinaryMessenger;
      messenger.setMockMethodCallHandler(SystemChannels.platform, (call) async {
        if (call.method == 'Clipboard.setData') {
          copied.add((call.arguments as Map)['text'] as String);
        }
        return null;
      });
      addTearDown(() => messenger.setMockMethodCallHandler(SystemChannels.platform, null));

      final backend = FakeTerminalBackend(terminals: [infoJson('a', title: 'qwen', cols: 44, rows: 24)]);
      await pumpTerminalPage(tester, backend);
      final attach = backend.attachOf('a');
      final terminalView = tester.widget<TerminalView>(find.byType(TerminalView));
      expect(tester.testTextInput.isVisible, isTrue);

      // High-frequency chunk burst: split box lines across 1-2 character chunks.
      for (var i = 0; i < _qwenBoxScreen.length; i += 2) {
        final end = i + 2 > _qwenBoxScreen.length ? _qwenBoxScreen.length : i + 2;
        attach.output(_qwenBoxScreen.substring(i, end));
      }
      await settleTerminal(tester);

      // Shows domain only, hides sensitive query values, never auto-launches/copies.
      expect(find.byKey(const ValueKey('terminal-login-link-bar')), findsOneWidget);
      expect(find.text('chat.qwen.ai'), findsOneWidget);
      expect(find.textContaining('TEST-TEST'), findsNothing);
      expect(find.textContaining('paywallScene'), findsNothing);
      expect(launched, isEmpty);
      expect(copied, isEmpty);
      expect(tester.widget<TerminalView>(find.byType(TerminalView)), same(terminalView));

      // Tapping Copy copies full unwrapped URL without stealing keyboard focus.
      await tester.tap(find.text(zh.commonCopyLink));
      await settleTerminal(tester);
      expect(copied, [_qwenExpectedUrl]);
      expect(launched, isEmpty);
      expect(tester.testTextInput.isVisible, isTrue);

      // Tapping Open launches browser with exact URI without stealing keyboard focus.
      await tester.tap(find.text(zh.agentAuthOpenLink));
      await settleTerminal(tester);
      expect(launched.map((u) => u.toString()), [_qwenExpectedUrl]);
      expect(tester.testTextInput.isVisible, isTrue);

      // Clearing the screen removes the bar.
      attach.output('\x1b[2J\x1b[H\$ ');
      await settleTerminal(tester);
      expect(find.byKey(const ValueKey('terminal-login-link-bar')), findsNothing);
      expect(find.text('chat.qwen.ai'), findsNothing);
    });

    testWidgets('a login URL in scrollback is not offered for a restored shell', (tester) async {
      final backend = FakeTerminalBackend(terminals: [infoJson('a', title: 'qwen', cols: 44, rows: 24)]);
      backend.screens['a'] = _qwenBoxScreen + ('done\r\n' * 80);
      await pumpTerminalPage(tester, backend);
      final terminal = tester.widget<TerminalView>(find.byType(TerminalView)).terminal;
      expect(terminal.buffer.scrollBack, greaterThan(0));
      expect(find.byKey(const ValueKey('terminal-login-link-bar')), findsNothing);
    });

    testWidgets('clears bar on tab switch or spoofed output and restores on return', (tester) async {
      final launched = <Uri>[];
      debugTerminalLoginLauncher = (uri) async {
        launched.add(uri);
        return true;
      };

      final tabA = infoJson('a', title: 'qwen', cols: 44, rows: 24);
      final tabB = infoJson('b', title: 'shell', cols: 44, rows: 24);
      final backend = FakeTerminalBackend(terminals: [tabA, tabB]);
      // The 44-column snapshot reflows on a narrower phone. Keep both
      // fixtures in the visible viewport after xterm moves rows to scrollback.
      backend.screens['a'] = ('\r\n' * 12) + _qwenBoxScreen;
      backend.screens['b'] = ('\r\n' * 12) + 'https://chat.qwen.ai.evil.com/authorize?user_code=BAD\r\n';

      await pumpTerminalPage(tester, backend);
      expect(find.byKey(const ValueKey('terminal-login-link-bar')), findsOneWidget);
      expect(find.text('chat.qwen.ai'), findsOneWidget);

      // Switching to tab B with a spoofed domain clears the bar immediately.
      await tester.tap(find.text('shell'));
      await settleTerminal(tester);
      expect(find.byKey(const ValueKey('terminal-login-link-bar')), findsNothing);
      expect(find.text('chat.qwen.ai'), findsNothing);
      expect(launched, isEmpty);

      // Switching back to tab A re-detects its visible login link.
      await tester.tap(find.text('qwen'));
      await settleTerminal(tester);
      expect(find.byKey(const ValueKey('terminal-login-link-bar')), findsOneWidget);
      expect(find.text('chat.qwen.ai'), findsOneWidget);
    });
  });
}
