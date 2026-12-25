// Detects trusted CLI login / OAuth URLs from the visible terminal viewport
// (including TUI box-wrapped URLs such as Qwen Code) and renders a non-focus-
// stealing action bar showing only the host domain with explicit user actions.

import 'package:flutter/material.dart';
import 'package:url_launcher/url_launcher.dart';
import 'package:xterm/xterm.dart';

import '../../l10n/l10n.dart';
import 'terminal_keys.dart' show TerminalBar;
import 'terminal_palette.dart';

/// Test hook so widget tests can assert launch requests without invoking platform
/// plugins or opening a browser.
@visibleForTesting
Future<bool> Function(Uri uri)? debugTerminalLoginLauncher;

/// Launches a validated login [uri] in the external browser after an explicit
/// user tap. Re-validates before opening and never logs the URL.
Future<bool> launchTerminalLoginUrl(Uri uri) {
  final safe = parseTrustedLoginUri(uri.toString());
  if (safe == null) return Future<bool>.value(false);
  final launcher = debugTerminalLoginLauncher;
  if (launcher != null) return launcher(safe);
  return launchUrl(safe, mode: LaunchMode.externalApplication).catchError((_) => false);
}

const Map<String, List<String>> _trustedLoginHostPaths = {
  'chat.qwen.ai': ['/authorize', '/oauth', '/login', '/auth', '/device'],
  'auth.qwen.ai': ['/authorize', '/oauth', '/login', '/auth', '/device'],
  'login.qwen.ai': ['/authorize', '/oauth', '/login', '/auth', '/device'],
  'auth.openai.com': ['/codex/device', '/oauth', '/authorize', '/login'],
  'platform.openai.com': ['/auth', '/login', '/authorize'],
  'claude.ai': ['/oauth', '/authorize', '/login', '/auth', '/device'],
  'claude.com': ['/oauth', '/authorize', '/login', '/auth', '/device'],
  'platform.claude.com': ['/oauth', '/authorize', '/login', '/auth', '/device'],
  'console.anthropic.com': ['/oauth', '/authorize', '/login', '/auth'],
  'accounts.google.com': ['/o/oauth2', '/signin', '/v3/signin', '/servicelogin', '/device'],
  'github.com': ['/login/device', '/login/oauth', '/login'],
  'opencode.ai': ['/auth', '/oauth', '/authorize', '/login', '/device'],
  'openrouter.ai': ['/auth', '/oauth', '/authorize', '/login'],
  'gitlab.com': ['/oauth/authorize', '/users/sign_in'],
  'login.microsoftonline.com': ['/oauth2'],
  'microsoft.com': ['/devicelogin', '/link'],
  'huggingface.co': ['/oauth/authorize', '/login'],
  'dash.cloudflare.com': ['/oauth2', '/login'],
  'vercel.com': ['/oauth', '/login', '/confirm'],
  'auth.deepseek.com': ['/oauth', '/authorize', '/login'],
  'platform.deepseek.com': ['/oauth', '/authorize', '/login'],
  'view.awsapps.com': ['/start'],
  'app.kiro.dev': ['/signin'],
  'app.perchai.app': ['/api/perch-terminal/cli-auth/start'],
  'app.devin.ai': ['/auth/cli/continue'],
};

final _asciiPrintableUrl = RegExp(r'^[\x21-\x7E]+$');
final _hostLabelPattern = RegExp(r'^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$');
final _urlCandidatePattern = RegExp(r'''[A-Za-z][A-Za-z0-9+.-]*://[^\s<>"'`]+''');
final _leadingUrlCharsPattern = RegExp(r'''^([A-Za-z0-9\-._~:/?#\[\]@!$&'()*+,;=%]+)(.*)$''');
final _schemeStartPattern = RegExp(r'^[A-Za-z][A-Za-z0-9+.-]*://');
final _trailingPunctuation = RegExp(r'''[.,;:'"!?]+$''');
final _queryContinuationOnly = RegExp(r'^[a-z0-9_-]{1,32}$');
final _tailTokenOnly = RegExp(r'^[a-z0-9_-]{1,16}$');

/// Extracts logical lines currently inside the terminal viewport (coalescing
/// xterm physical line wraps). Falls back to the bottom [viewHeight] lines when
/// render metrics are unavailable.
List<String> extractVisibleTerminalLines(
  Terminal terminal, {
  int? firstVisibleLine,
  int? lastVisibleLine,
}) {
  final buffer = terminal.buffer;
  final lines = buffer.lines;
  final total = lines.length;
  if (total == 0) return const <String>[];

  int start;
  int end;
  if (firstVisibleLine != null && lastVisibleLine != null) {
    start = firstVisibleLine.clamp(0, total - 1);
    end = lastVisibleLine.clamp(start, total - 1);
  } else {
    end = total - 1;
    start = buffer.scrollBack.clamp(0, end);
  }
  if (end - start >= 200) start = end - 199;

  var walked = 0;
  while (start > 0 && walked < 8 && lines[start].isWrapped) {
    start--;
    walked++;
  }

  final out = <String>[];
  for (var i = start; i <= end; i++) {
    final line = lines[i];
    final text = line.getText(0, line.getTrimmedLength());
    if (out.isNotEmpty && line.isWrapped) {
      out[out.length - 1] = '${out.last}$text';
    } else {
      out.add(text);
    }
  }
  return out;
}

({String text, bool boxed}) _stripLineFrame(String raw) {
  final rightTrimmed = raw.trimRight();
  if (rightTrimmed.isEmpty) return (text: '', boxed: false);
  // Pure horizontal box borders / dividers have no ASCII alphanumerics.
  if (!RegExp(r'[A-Za-z0-9]').hasMatch(rightTrimmed)) {
    return (text: '', boxed: false);
  }

  const unicodeBars = '│┃║┆┇┊┋';
  final leftBar = RegExp('^\\s*([$unicodeBars])').firstMatch(rightTrimmed);
  var boxed = false;
  var interior = rightTrimmed;
  if (leftBar != null) {
    boxed = true;
    interior = interior.substring(leftBar.end);
    final rightBar = RegExp('([$unicodeBars])\\s*\$').firstMatch(interior);
    if (rightBar != null) {
      interior = interior.substring(0, rightBar.start);
    }
  } else {
    final asciiBox = RegExp(r'^\s*\|(.*)\|\s*$').firstMatch(rightTrimmed);
    if (asciiBox != null) {
      boxed = true;
      interior = asciiBox.group(1)!;
    } else {
      final rightOnly = RegExp('([$unicodeBars])\\s*\$').firstMatch(interior);
      if (rightOnly != null) {
        boxed = true;
        interior = interior.substring(0, rightOnly.start);
      }
    }
  }
  return (text: interior.trim(), boxed: boxed);
}

String _trimTrailingUrlPunctuation(String raw) {
  var out = raw.replaceAll(_trailingPunctuation, '');
  while (out.endsWith(')') && '('.allMatches(out).length < ')'.allMatches(out).length) {
    out = out.substring(0, out.length - 1).replaceAll(_trailingPunctuation, '');
  }
  while (out.endsWith(']') && '['.allMatches(out).length < ']'.allMatches(out).length) {
    out = out.substring(0, out.length - 1).replaceAll(_trailingPunctuation, '');
  }
  return out;
}

/// Unwraps URL candidates across lines in [lines], including TUI box-wrapped
/// URLs bounded by `│ ... │` and padded on the right.
@visibleForTesting
List<String> unwrapTerminalUrlCandidates(List<String> lines) {
  final out = <String>[];
  String? activeUrl;
  var activeChunkLength = 0;
  var activeBoxed = false;

  void commitActive() {
    final current = activeUrl;
    if (current == null) return;
    activeUrl = null;
    activeChunkLength = 0;
    final clean = _trimTrailingUrlPunctuation(current);
    if (clean.isNotEmpty) out.add(clean);
  }

  for (final raw in lines) {
    final line = _stripLineFrame(raw);
    if (line.text.isEmpty) {
      commitActive();
      continue;
    }

    if (activeUrl != null) {
      if (line.boxed == activeBoxed && !_schemeStartPattern.hasMatch(line.text)) {
        final match = _leadingUrlCharsPattern.firstMatch(line.text);
        if (match != null) {
          final lead = match.group(1)!;
          final rest = match.group(2)!;
          final hasUrlSyntax =
              lead.contains('=') ||
              lead.contains('&') ||
              lead.contains('?') ||
              lead.contains('/') ||
              lead.contains('%') ||
              lead.contains('#');
          final prevEndedWithSeparator =
              activeUrl!.endsWith('=') ||
              activeUrl!.endsWith('&') ||
              activeUrl!.endsWith('?') ||
              activeUrl!.endsWith('/') ||
              activeUrl!.endsWith('%') ||
              activeUrl!.endsWith('-') ||
              activeUrl!.endsWith('_') ||
              activeUrl!.endsWith('.') ||
              activeUrl!.endsWith('+');
          final pureTokenLine = rest.trim().isEmpty;
          final wrapsQueryIdentifier =
              pureTokenLine && activeUrl!.contains('?') && _queryContinuationOnly.hasMatch(lead);
          final wrapsTailWord =
              pureTokenLine && activeChunkLength >= 30 && !lead.contains('.') && _tailTokenOnly.hasMatch(lead);
          if (hasUrlSyntax || prevEndedWithSeparator || wrapsQueryIdentifier || wrapsTailWord) {
            if (pureTokenLine) {
              activeUrl = '$activeUrl$lead';
              activeChunkLength = lead.length;
              continue;
            }
            if (rest.startsWith(RegExp(r'\s')) && (hasUrlSyntax || prevEndedWithSeparator)) {
              activeUrl = '$activeUrl$lead';
              commitActive();
              // Scan the remainder of this line for any additional URLs.
              for (final extra in _urlCandidatePattern.allMatches(rest)) {
                final clean = _trimTrailingUrlPunctuation(extra.group(0)!);
                if (clean.isNotEmpty) out.add(clean);
              }
              continue;
            }
          }
        }
      }
      commitActive();
    }

    final matches = _urlCandidatePattern.allMatches(line.text).toList(growable: false);
    if (matches.isEmpty) continue;
    for (var i = 0; i < matches.length; i++) {
      final m = matches[i];
      final rawMatch = m.group(0)!;
      if (i == matches.length - 1 && m.end == line.text.length) {
        activeUrl = rawMatch;
        activeChunkLength = rawMatch.length;
        activeBoxed = line.boxed;
      } else {
        final clean = _trimTrailingUrlPunctuation(rawMatch);
        if (clean.isNotEmpty) out.add(clean);
      }
    }
  }

  commitActive();
  return out;
}

/// Validates that [raw] is a safe `https` login URL on an allowlisted CLI auth
/// domain (rejecting userinfo `@`, ports, IP literals, IDN/punycode homographs,
/// spoofed subdomains, non-https schemes, and non-login paths).
Uri? parseTrustedLoginUri(String raw) {
  final text = raw.trim();
  if (text.isEmpty || text.length > 4096 || !_asciiPrintableUrl.hasMatch(text)) return null;
  if (!text.startsWith('https://')) return null;

  final afterScheme = text.substring(8);
  var authorityEnd = afterScheme.length;
  for (final sep in const ['/', '?', '#']) {
    final idx = afterScheme.indexOf(sep);
    if (idx >= 0 && idx < authorityEnd) authorityEnd = idx;
  }
  final authority = afterScheme.substring(0, authorityEnd);
  if (authority.isEmpty || authority.contains('@') || authority.contains(':')) return null;

  final host = authority.toLowerCase();
  final labels = host.split('.');
  if (labels.length < 2 || !labels.every((l) => _hostLabelPattern.hasMatch(l) && !l.startsWith('xn--'))) {
    return null;
  }

  final allowedPaths = _trustedLoginHostPaths[host];
  if (allowedPaths == null) return null;

  final uri = Uri.tryParse(text);
  if (uri == null || uri.scheme != 'https' || uri.host != host || uri.hasPort || uri.userInfo.isNotEmpty) {
    return null;
  }

  final path = uri.path.toLowerCase();
  final matchesPath = host == 'login.microsoftonline.com'
      ? allowedPaths.any(path.contains)
      : allowedPaths.any(
          (prefix) => path == prefix || path.startsWith('$prefix/') || path.startsWith('$prefix?'),
        );
  return matchesPath ? uri : null;
}

/// Returns the latest trusted login [Uri] visible across [lines], or null.
Uri? detectTerminalLoginLink(List<String> lines) {
  if (lines.isEmpty) return null;
  final candidates = unwrapTerminalUrlCandidates(lines);
  for (var i = candidates.length - 1; i >= 0; i--) {
    final parsed = parseTrustedLoginUri(candidates[i]);
    if (parsed != null) return parsed;
  }
  return null;
}

/// Compact bar shown inside the terminal card when a login link is visible.
/// Displays only the target domain and never steals focus from the terminal IME.
class TerminalLoginLinkBar extends StatelessWidget {
  const TerminalLoginLinkBar({
    super.key,
    required this.host,
    required this.onOpen,
    required this.onCopy,
  });

  final String host;
  final VoidCallback onOpen;
  final VoidCallback onCopy;

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final theme = Theme.of(context);
    final palette = TerminalPalette.of(context);
    final rightPad = (TerminalBar.height - TerminalBar.keyHeight) / 2;
    return ExcludeFocus(
      child: SizedBox(
        key: const ValueKey('terminal-login-link-bar'),
        height: TerminalBar.height,
        child: Padding(
          padding: EdgeInsets.only(left: 16, right: rightPad),
          child: Row(
            children: [
              Container(
                width: 6,
                height: 6,
                margin: const EdgeInsets.only(right: 8),
                decoration: BoxDecoration(color: palette.accent, shape: BoxShape.circle),
              ),
              Expanded(
                child: Text(
                  host,
                  key: const ValueKey('terminal-login-host'),
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: theme.textTheme.bodyMedium?.copyWith(color: palette.foreground),
                ),
              ),
              const SizedBox(width: 8),
              _LoginPillButton(
                buttonKey: const ValueKey('terminal-login-copy'),
                label: l10n.commonCopyLink,
                foreground: palette.foreground,
                background: Colors.white.withValues(alpha: 0.1),
                onTap: onCopy,
              ),
              const SizedBox(width: 6),
              _LoginPillButton(
                buttonKey: const ValueKey('terminal-login-open'),
                label: l10n.agentAuthOpenLink,
                foreground: palette.background,
                background: palette.accent,
                onTap: onOpen,
              ),
            ],
          ),
        ),
      ),
    );
  }
}

class _LoginPillButton extends StatelessWidget {
  const _LoginPillButton({
    required this.buttonKey,
    required this.label,
    required this.foreground,
    required this.background,
    required this.onTap,
  });

  final Key buttonKey;
  final String label;
  final Color foreground;
  final Color background;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final style = Theme.of(context).textTheme.labelMedium?.copyWith(
      color: foreground,
      fontWeight: FontWeight.w600,
    );
    return Material(
      color: background,
      shape: const StadiumBorder(),
      clipBehavior: Clip.antiAlias,
      child: InkWell(
        key: buttonKey,
        canRequestFocus: false,
        onTap: onTap,
        child: SizedBox(
          height: TerminalBar.keyHeight,
          child: Padding(
            padding: const EdgeInsets.symmetric(horizontal: 12),
            child: Center(
              child: Text(label, maxLines: 1, softWrap: false, style: style),
            ),
          ),
        ),
      ),
    );
  }
}
