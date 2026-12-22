import 'package:flutter/material.dart';

import '../../theme/theme.dart';

/// Shared by rich Markdown and the Android selectable paragraph.
({Color fg, Color bg, Color border}) inlineCodeColors(ThemeData theme, DshThemeStyle? reply) {
  final dsh = theme.extension<DshColors>()!;
  final dark = theme.brightness == Brightness.dark;
  final guarded =
      theme.extension<DshSurfaces>()?.wallpaperGuarded == true &&
      reply?.inlineCodeBg == null &&
      reply?.inlineCodeFg == null;
  final base = dark ? Colors.white : theme.colorScheme.onSurface;
  return (
    fg: reply?.inlineCodeFg ?? dsh.codeWellFg,
    bg: guarded ? base.withValues(alpha: dark ? 0.07 : 0.065) : reply?.inlineCodeBg ?? dsh.codeWellBg,
    border: guarded ? base.withValues(alpha: 0.10) : dsh.codeWellBorder,
  );
}

final _command = RegExp(
  r'^(?:[$>]\s+)?(?:git|adb|dsh|flutter|dart|npm|npx|pnpm|yarn|node|python[3]?|pip[3]?|cargo|go|docker|curl|wget|ssh|rg|grep|find|cd|ls|cat|echo|sudo|bash|sh|pwsh|powershell|gradle[w]?|make|cmake|apt|tar|chmod|cp|mv|rm|mkdir|kubectl|[.]/\S+)(?:\s|$)',
  caseSensitive: false,
);
final _token = RegExp(r'''#[^\n]*|"(?:\\.|[^"\\])*"|'[^']*'|--?[\w-]+|\$[\w:]+|[\w./\\:~-]+|[;&|\n]+|[^\s]''');
final _numeric = RegExp(r'^\d+(?:\.\d+)?$');
final _file = RegExp(r'[/\\]|\.[a-zA-Z][\w]{0,8}$');
final _operator = RegExp(r'^[;&|\n]');

/// A bounded, lossless pass over the visible text. The original string remains
/// the clipboard source. Never interpret or evaluate shell expressions.
TextSpan pillSpan(BuildContext context, String text, {bool shell = false}) {
  if (text.isEmpty || text.length > (shell ? 16000 : 768)) return TextSpan(text: text);
  final roles = dshHighlightTheme(
    Theme.of(context).brightness,
    DshSurfaces.maybeOf(context)?.accent ?? AppAccent.mist,
    DshThemeStyle.of(context).syntax,
  );
  shell = shell || _command.hasMatch(text.trimLeft());
  final parts = <TextSpan>[];
  var start = 0;
  var command = shell;
  for (final m in _token.allMatches(text)) {
    if (parts.length > 512) break;
    final token = m[0]!;
    String? role;
    if (_operator.hasMatch(token)) {
      command = shell;
      continue;
    }
    if (token.startsWith('#')) {
      role = 'comment';
    } else if (token.startsWith('"') || token.startsWith("'")) {
      role = 'string';
    } else if (token.startsWith(r'$')) {
      if (token.length == 1) continue;
      role = 'literal';
    } else if (command) {
      role = 'title';
    } else if (shell && token.startsWith('-') && token.length > 1) {
      role = 'attr';
    } else if (_numeric.hasMatch(token) || const {'true', 'false', 'null', 'None'}.contains(token)) {
      role = 'number';
    } else if (_file.hasMatch(token) && token.length > 1) {
      role = 'type';
    } else if (m.end < text.length && text[m.end] == '(') {
      role = 'title';
    } else if (const {
      'def',
      'class',
      'import',
      'return',
      'const',
      'let',
      'var',
      'if',
      'else',
      'for',
      'in',
      'async',
      'await',
      'function',
      'export',
      'from',
    }.contains(token)) {
      role = 'keyword';
    }
    command = false;
    if (role == null) continue;
    if (start < m.start) parts.add(TextSpan(text: text.substring(start, m.start)));
    parts.add(TextSpan(text: token, style: roles[role]));
    start = m.end;
  }
  if (parts.isEmpty) return TextSpan(text: text);
  if (start < text.length) parts.add(TextSpan(text: text.substring(start)));
  return TextSpan(children: parts);
}

String? scriptLanguage(String source) {
  final head = source.substring(0, source.length.clamp(0, 160)).trimLeft();
  if (head.startsWith('#!')) {
    final first = head.split('\n').first;
    if (first.contains('python')) return 'python';
    if (first.contains('node')) return 'javascript';
    if (first.contains('pwsh')) return 'powershell';
    if (first.contains('sh')) return 'bash';
  }
  if (_command.hasMatch(head)) return 'bash';
  if (RegExp(r'^(?:Get|Set|New|Remove|Write|Invoke|Select)-[A-Z]').hasMatch(head)) return 'powershell';
  return null;
}
