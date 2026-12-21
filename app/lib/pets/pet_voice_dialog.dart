// Foreground voice handoff when Android refuses or silences the overlay microphone.
// It uses chat's recorder/controller, the phone's offline model, and its own
// text field so no existing chat draft is replaced or sent.
import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../l10n/l10n.dart';
import '../platform/native_panel.dart';
import '../state/connection_state.dart';
import '../state/voice_settings.dart';
import '../state/voice_state.dart';
import '../ui/chat/voice/voice_controller.dart';
import '../ui/theme/app_icons.dart';
import '../ui/theme/native_card_theme.dart';
import '../ui/theme/theme.dart';
import '../voice/voice_model_assets.dart';

class PetVoiceDialog extends ConsumerStatefulWidget {
  const PetVoiceDialog({super.key, required this.text});
  final String text;
  @override
  ConsumerState<PetVoiceDialog> createState() => _PetVoiceDialogState();
}

class _PetVoiceDialogState extends ConsumerState<PetVoiceDialog> with WidgetsBindingObserver {
  late final TextEditingController _input;
  late final VoiceInputController _voice;
  String? _message;
  int _epoch = 1;
  bool _ready = false;
  bool _startRequested = true;
  bool _closing = false;
  bool get _current => mounted && !_closing && ModalRoute.of(context)?.isCurrent == true;
  bool get _canToggle => _voice.phase == VoicePhase.idle || _voice.phase == VoicePhase.listening;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _input = TextEditingController(text: widget.text)..selection = TextSelection.collapsed(offset: widget.text.length);
    _voice =
        VoiceInputController(
            input: _input,
            bridge: ref.read(voiceBridgeProvider),
            client: () => mounted ? ref.read(localConnectionProvider).value?.client : null,
            mode: () async => VoiceMode.engine,
            requiredProviderId: voiceModelProviderId,
            modelReady: () => true,
            onRecognized: () => scheduleMicrotask(() {
              if (_ready) _return();
            }),
          )
          ..onMessage = (message) {
            if (mounted) setState(() => _message = message.text);
          };
    _voice.addListener(_changed);
  }

  void _changed() {
    if (mounted && !_closing) setState(() {});
  }

  void _start() {
    if (!_current ||
        !_ready ||
        !_startRequested ||
        WidgetsBinding.instance.lifecycleState != AppLifecycleState.resumed) {
      return;
    }
    _startRequested = false;
    unawaited(_voice.start());
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) scheduleMicrotask(_start);
    if (state == AppLifecycleState.paused || state == AppLifecycleState.hidden) _startRequested = false;
  }

  void _return() {
    if (!_current) return;
    _closing = true;
    if (_voice.active) unawaited(_voice.cancel());
    Navigator.of(context).pop(_input.text);
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _voice.removeListener(_changed);
    _voice.dispose();
    _input.dispose();
    super.dispose();
  }

  Future<void> _handle(MethodCall call) async {
    final args = call.arguments;
    if (!_current || args is! Map || args['viewEpoch'] is! int || args['viewEpoch'] != _epoch) return;
    if (call.method == 'ready') {
      if (_ready) return;
      _ready = true;
      _start();
      return;
    }
    final text = args['text'];
    if (!_ready || text is! String) return;
    if (call.method == 'close') {
      if (!_voice.active) _input.text = text;
      _return();
      return;
    }
    if (call.method != 'toggle' || !_canToggle) return;
    if (_voice.active) {
      unawaited(_voice.stop());
    } else if (WidgetsBinding.instance.lifecycleState == AppLifecycleState.resumed) {
      _input.value = TextEditingValue(
        text: text,
        selection: TextSelection.collapsed(offset: text.length),
      );
      setState(() => _message = null);
      unawaited(_voice.start());
    }
  }

  @override
  Widget build(BuildContext context) {
    final l = context.l10n;
    final colors = Theme.of(context).colorScheme;
    final skin = DshThemeStyle.of(context);
    final card = nativeCardTheme(context);
    final background = card == null ? colors.surface : DshSurfaces.of(context).sheet.fallbackFill;
    return PopScope<String>(
      onPopInvokedWithResult: (popped, _) {
        if (!popped || _closing) return;
        _closing = true;
        unawaited(_voice.cancel());
      },
      child: Dialog(
        insetPadding: const EdgeInsets.symmetric(horizontal: 16, vertical: 20),
        clipBehavior: Clip.antiAlias,
        backgroundColor: background,
        shape: card == null ? null : skin.shapeFor(skin.groupRadius),
        child: SizedBox(
          // Match NativePetVoicePanel.MAX_WIDTH_DP on wide screens.
          width: 320,
          height: 320,
          child: NativePanel(
            viewType: 'dsh/native/pet_voice',
            eagerGestures: true,
            isReady: () => _ready,
            errorIcon: AppIcons.offline,
            errorTitle: l.petActionVoiceTitle,
            retryKey: const ValueKey('pet-voice-retry'),
            onFailure: () {
              _ready = false;
              unawaited(_voice.cancel());
            },
            onRetry: () => setState(() {
              _epoch++;
            }),
            onCancel: _return,
            onAction: _handle,
            model: {
              'viewEpoch': _epoch,
              'title': l.petActionVoiceTitle,
              'text': _input.text,
              'message': _message ?? '',
              'editable': !_voice.active,
              'actionEnabled': _canToggle,
              'actionLabel': _voice.active ? l.petActionVoiceStop : l.petActionVoiceStart,
              'returnLabel': l.petActionVoiceReturn,
              ...nativeSettingsFont(context),
              'cardStyle': ?card?.style,
              'bg': background.toARGB32(),
              'fg': colors.onSurface.toARGB32(),
              'muted': colors.onSurfaceVariant.toARGB32(),
              'accent': colors.primary.toARGB32(),
              'onAccent': colors.onPrimary.toARGB32(),
            },
          ),
        ),
      ),
    );
  }
}
