import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../theme/native_card_theme.dart';
import '../../l10n/l10n.dart';
import '../../state/android_features.dart';
import '../../state/settings_state.dart';
import '../common/native_panel_host.dart';
import '../engine_settings/field_sheets.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'settings_widgets.dart';

String chatTextSizeLabel(double scale) => (scale * ChatTextSize.base).toString().replaceFirst(RegExp(r'\.0$'), '');

double? _parseScale(String text) {
  final input = text.trim();
  if (!RegExp(r'^\d+(?:\.\d+)?$').hasMatch(input)) return null;
  final size = double.tryParse(input);
  if (size == null) return null;
  final scale = size / ChatTextSize.base;
  return ChatTextSize.isValidScale(scale) ? scale : null;
}

class ChatTextSizeTile extends ConsumerWidget {
  const ChatTextSizeTile({super.key, required this.tint});

  final int tint;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final scale = ref.watch(settingsProvider.select((s) => s.chatTextScale));
    return SettingsTile(
      icon: AppIcons.textSize,
      tint: tint,
      spot: Spots.chatTextSize,
      value: ConstrainedBox(
        constraints: BoxConstraints(maxWidth: MediaQuery.sizeOf(context).width * 0.3),
        child: Text(chatTextSizeLabel(scale), maxLines: 1, overflow: TextOverflow.ellipsis),
      ),
      onTap: () => edit(context, ref, scale),
    );
  }

  static Future<void> edit(BuildContext context, WidgetRef ref, double scale) async {
    // The keyboard can evict this row from the lazy list.
    final settings = ref.read(settingsProvider.notifier);
    final android = ref.read(operatingSystemProvider) == 'android';
    final next = await showFieldSheet<double>(
      context,
      (_) => android ? _NativeChatTextSizeSheet(scale) : _ChatTextSizeSheet(scale),
    );
    if (next != null) await settings.setChatTextScale(next);
  }
}

class _ChatTextSizeSheet extends StatefulWidget {
  const _ChatTextSizeSheet(this.scale);

  final double scale;

  @override
  State<_ChatTextSizeSheet> createState() => _ChatTextSizeSheetState();
}

class _ChatTextSizeSheetState extends State<_ChatTextSizeSheet> {
  late final _controller = TextEditingController.fromValue(_selectedSize(widget.scale));

  TextEditingValue _selectedSize(double scale) {
    final text = chatTextSizeLabel(scale);
    return TextEditingValue(
      text: text,
      selection: TextSelection(baseOffset: 0, extentOffset: text.length),
    );
  }

  @override
  void dispose() {
    _controller.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final draft = _parseScale(_controller.text);
    final range = l10n.tavernNumberRange('${ChatTextSize.min}', '${ChatTextSize.max}');
    // Match chat: system scaling can be nonlinear, so apply it to the base size first.
    final systemSize = MediaQuery.textScalerOf(context).scale(ChatTextSize.base);
    return FieldSheetFrame(
      title: l10n.hubSettingsChatTextSize,
      actions: SheetActions(
        secondary: OutlinedButton(onPressed: () => Navigator.pop(context), child: Text(l10n.commonCancel)),
        primary: FilledButton(
          onPressed: draft == null ? null : () => Navigator.pop(context, draft),
          child: Text(l10n.commonSave),
        ),
      ),
      children: [
        TextField(
          autofocus: true,
          controller: _controller,
          keyboardType: const TextInputType.numberWithOptions(decimal: true),
          decoration: InputDecoration(
            helperText: range,
            helperMaxLines: 3,
            errorText: draft == null ? range : null,
            errorMaxLines: 3,
          ),
          onChanged: (_) => setState(() {}),
        ),
        Wrap(
          alignment: WrapAlignment.spaceBetween,
          crossAxisAlignment: WrapCrossAlignment.center,
          children: [
            Text(l10n.chatPreview, style: Theme.of(context).textTheme.labelLarge),
            TextButton(
              onPressed: () => setState(() => _controller.value = _selectedSize(1)),
              child: Text(l10n.remoteRestoreDefault),
            ),
          ],
        ),
        SheetCard(
          child: Text(
            l10n.viewEmptySubtitle,
            style: AppType.chatBody(context).copyWith(fontSize: systemSize * (draft ?? widget.scale)),
            textScaler: TextScaler.noScaling,
          ),
        ),
      ],
    );
  }
}

// Use the resolved chat style, including theme packs that override the system
// font. Only an already loaded theme asset can identify an installed file.
Map<String, String> _previewFont(BuildContext context) {
  final family = AppType.chatBody(context).fontFamily;
  final style = DshThemeStyle.of(context);
  final pack = style.pack;
  if (family != null && pack != null && style.loadedFonts[pack.typography.uiFont] == family) {
    return {'previewFamily': 'theme', 'themeId': pack.id, 'themeFont': pack.typography.uiFont};
  }
  const supported = {'NotoSansSC', 'JetBrainsMono', 'MapleMonoNF', 'monospace', 'serif'};
  return {'previewFamily': family != null && supported.contains(family) ? family : 'system'};
}

class _NativeChatTextSizeSheet extends StatefulWidget {
  const _NativeChatTextSizeSheet(this.scale);

  final double scale;

  @override
  State<_NativeChatTextSizeSheet> createState() => _NativeChatTextSizeSheetState();
}

class _NativeChatTextSizeSheetState extends State<_NativeChatTextSizeSheet> {
  late String _draft = chatTextSizeLabel(widget.scale);
  int _viewEpoch = 1;
  bool _current = true;
  bool _settled = false;

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final current = ModalRoute.isCurrentOf(context) != false;
    if (current && !_current) _viewEpoch++;
    _current = current;
  }

  Future<void> _handleAction(MethodCall call) async {
    if (!mounted || _settled) return;
    final route = ModalRoute.of(context);
    if (route == null || !route.isActive || !route.isCurrent) return;
    final args = call.arguments;
    if (args is! Map || args['viewEpoch'] is! int || args['viewEpoch'] != _viewEpoch) return;
    switch (call.method) {
      case 'changed':
        // Native owns the live preview. Keep a copy for retry without
        // echoing every keystroke back into the focused EditText.
        if (args['draft'] case final String text) _draft = text;
      case 'save':
        final text = args['draft'];
        if (text is! String) return;
        final scale = _parseScale(text);
        if (scale == null) return;
        _settled = true;
        route.navigator!.pop(scale);
      case 'cancel':
        _settled = true;
        route.navigator!.pop();
    }
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final colors = Theme.of(context).colorScheme;
    final panel = NativePanelHost(
      viewType: 'dsh/native/chat_text_size',
      eagerGestures: true,
      errorKey: const ValueKey('native-chat-text-size-error'),
      retryKey: const ValueKey('native-chat-text-size-retry'),
      errorTitle: l10n.hubSettingsChatTextSize,
      errorMessage: l10n.commonFailedTryAgain,
      onCancel: () => Navigator.pop(context),
      onRetry: () => setState(() => _viewEpoch++),
      model: {
        'viewEpoch': _viewEpoch,
        'draft': _draft,
        'initialSize': widget.scale * ChatTextSize.base,
        'base': ChatTextSize.base,
        'min': ChatTextSize.min,
        'max': ChatTextSize.max,
        'systemSize': MediaQuery.textScalerOf(context).scale(ChatTextSize.base),
        'title': l10n.hubSettingsChatTextSize,
        'range': l10n.tavernNumberRange('${ChatTextSize.min}', '${ChatTextSize.max}'),
        'previewTitle': l10n.chatPreview,
        'previewText': l10n.viewEmptySubtitle,
        ..._previewFont(context),
        'reset': l10n.remoteRestoreDefault,
        'cancel': l10n.commonCancel,
        'save': l10n.commonSave,
        'fg': colors.onSurface.toARGB32(),
        'muted': colors.onSurfaceVariant.toARGB32(),
        ...nativeCardFields(context, colors.surfaceContainerLowest),
        'accent': colors.primary.toARGB32(),
        'onAccent': colors.onPrimary.toARGB32(),
        'error': colors.error.toARGB32(),
      },
      onAction: _handleAction,
    );
    return Padding(
      padding: EdgeInsets.only(bottom: MediaQuery.viewInsetsOf(context).bottom),
      child: SafeArea(top: false, child: SizedBox(height: 440, child: panel)),
    );
  }
}
