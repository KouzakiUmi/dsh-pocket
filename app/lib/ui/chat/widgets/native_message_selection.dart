part of 'message_menu.dart';

class _NativeMessageSelection extends StatefulWidget {
  const _NativeMessageSelection({required this.sheet});
  final _SelectTextSheet sheet;

  @override
  State<_NativeMessageSelection> createState() => _NativeMessageSelectionState();
}

class _NativeMessageSelectionState extends State<_NativeMessageSelection> {
  int _revision = 0;
  bool _closing = false;

  @override
  Widget build(BuildContext context) {
    final sheet = widget.sheet;
    final l = context.l10n;
    final colors = Theme.of(context).colorScheme;
    final revision = ++_revision;
    final body = NativeMessageDocument(context);
    if (sheet.markdown) {
      body.markdown(sheet.text);
    } else {
      body.out.write(sheet.text);
    }
    final text = body.out.toString();
    final size = AppType.chatBody(context, color: colors.onSurface).fontSize;
    return SafeArea(
      top: false,
      child: NativePanelHost(
        viewType: 'dsh/native/message_selection',
        retryKey: const ValueKey('message-selection-retry'),
        eagerGestures: true,
        onCancel: () => Navigator.of(context).maybePop(),
        model: {
          'revision': revision,
          'title': l.chatSelectText,
          'closeLabel': l.commonClose,
          'copyAllLabel': l.chatCopyAll,
          if (sheet.onQuote != null) 'quoteLabel': l.chatQuote,
          'closeIcon': AppIcons.close.codePoint,
          'text': text,
          'size': size ?? 16.0,
          'fg': colors.onSurface.toARGB32(),
          'muted': colors.onSurfaceVariant.toARGB32(),
          'accent': colors.primary.toARGB32(),
          ...nativeCardFields(context, colors.surfaceContainerHigh),
          'spans': body.spans,
        },
        onAction: (call) async {
          final args = call.arguments;
          if (_closing ||
              !mounted ||
              revision != _revision ||
              args is! Map ||
              args['revision'] is! int ||
              args['revision'] != revision) {
            return;
          }
          switch (call.method) {
            case 'close':
              _closing = true;
              Navigator.of(context).pop();
            case 'copyAll':
              _closing = true;
              sheet.onCopyAll();
            case 'quote':
              final quote = sheet.onQuote;
              final selected = selectedMessageRange(text, args);
              if (quote == null || selected == null) return;
              _closing = true;
              quote(selected);
          }
        },
      ),
    );
  }
}
