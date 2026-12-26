import 'dart:math' as math;
import 'dart:typed_data';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../common/native_panel_host.dart';
import '../theme/native_card_theme.dart';

/// Platform view type registered by `NativeComposerEditorPlugin`.
const nativeComposerEditorViewType = 'dsh/native/composer_editor';
const nativeComposerEditorErrorKey = ValueKey('native-composer-editor-error');
const nativeComposerEditorRetryKey = ValueKey('native-composer-editor-retry');

/// `ContentInsertionConfiguration.allowedMimeTypes` used by the chat composer.
const nativeComposerContentMimeTypes = ['image/png', 'image/jpeg', 'image/gif', 'image/webp'];

/// Complete native editor model sent over the view-local `render` call.
///
/// [externalRevision] only advances for non-echo Dart edits; [ackInputSeq] is the
/// latest native `inputSeq` applied to the controller. Native never resets the
/// buffer, cursor or composing span when only echo state arrives.
Map<String, Object> nativeComposerEditorModel({
  required int viewEpoch,
  required int revision,
  required int externalRevision,
  required int ackInputSeq,
  required TextEditingValue value,
  required String hint,
  required bool readOnly,
  required bool focused,
  required int focusRequest,
  required int maxLines,
  required bool expands,
  required double fontSize,
  required double lineHeight,
  required double verticalPadding,
  required Color textColor,
  required Color hintColor,
  required Color cursorColor,
  required List<String> contentMimeTypes,
  Map<String, Object>? fontFields,
}) {
  final length = value.text.length;
  final selection = value.selection;
  final base = selection.baseOffset >= 0 && selection.baseOffset <= length ? selection.baseOffset : -1;
  final extent = selection.extentOffset >= 0 && selection.extentOffset <= length ? selection.extentOffset : -1;
  final composing =
      value.composing.isValid && value.composing.end > value.composing.start && value.composing.end <= length
      ? value.composing
      : const TextRange(start: -1, end: -1);
  return {
    'viewEpoch': viewEpoch,
    'revision': revision,
    'externalRevision': externalRevision,
    'ackInputSeq': ackInputSeq,
    'text': value.text,
    'selectionBase': base,
    'selectionExtent': extent,
    'composingStart': composing.start,
    'composingEnd': composing.end,
    'hint': hint,
    'readOnly': readOnly,
    'focused': focused,
    'focusRequest': focusRequest,
    'maxLines': maxLines < 1 ? 1 : maxLines,
    'expands': expands,
    'fontSize': fontSize,
    'lineHeight': lineHeight,
    'verticalPadding': verticalPadding,
    'textColor': textColor.toARGB32(),
    'hintColor': hintColor.toARGB32(),
    'cursorColor': cursorColor.toARGB32(),
    'contentMimeTypes': List<String>.unmodifiable(contentMimeTypes),
    ...?fontFields,
  };
}

typedef NativeComposerEditCallback = void Function(TextEditingValue value);

({int viewEpoch, int inputSeq, TextEditingValue value})? parseNativeComposerEdit(
  MethodCall call, {
  required int expectedViewEpoch,
}) {
  if (call.method != 'edit' || call.arguments is! Map) return null;
  final args = call.arguments as Map;
  if (args['viewEpoch'] is! int || args['viewEpoch'] != expectedViewEpoch) return null;
  final inputSeq = args['inputSeq'];
  final text = args['text'];
  final base = args['selectionBase'];
  final extent = args['selectionExtent'];
  final compStart = args['composingStart'];
  final compEnd = args['composingEnd'];
  if (inputSeq is! int || inputSeq < 1 || text is! String) return null;
  if (base is! int || extent is! int || compStart is! int || compEnd is! int) return null;
  final length = text.length;
  final validSelection = base >= 0 && base <= length && extent >= 0 && extent <= length;
  final selBase = validSelection ? base : length;
  final selExtent = validSelection ? extent : length;
  final hasComposing = compStart >= 0 && compEnd > compStart && compEnd <= length;
  return (
    viewEpoch: args['viewEpoch'] as int,
    inputSeq: inputSeq,
    value: TextEditingValue(
      text: text,
      selection: TextSelection(baseOffset: selBase, extentOffset: selExtent),
      composing: hasComposing ? TextRange(start: compStart, end: compEnd) : const TextRange(start: -1, end: -1),
    ),
  );
}

KeyboardInsertedContent? parseNativeComposerContent(
  MethodCall call, {
  required int expectedViewEpoch,
  required List<String> allowedMimeTypes,
}) {
  if (call.method != 'contentInserted' || call.arguments is! Map) return null;
  final args = call.arguments as Map;
  if (args['viewEpoch'] is! int || args['viewEpoch'] != expectedViewEpoch) return null;
  final mime = args['mimeType'];
  final uri = args['uri'];
  final rawBytes = args['data'];
  if (mime is! String || !allowedMimeTypes.contains(mime)) return null;
  if (uri is! String || uri.isEmpty) return null;
  if (rawBytes is! Uint8List && rawBytes is! List) return null;
  final bytes = rawBytes is Uint8List ? rawBytes : Uint8List.fromList((rawBytes as List).cast<int>());
  if (bytes.isEmpty) return null;
  return KeyboardInsertedContent(mimeType: mime, uri: uri, data: bytes);
}

/// Android native multiline editor backed by `dsh/native/composer_editor`.
///
/// [controller] stays the draft truth. Pure echoes from native do not write back
/// through `setText` on native and do not bump [externalRevision]. Non-Android
/// callers keep `TextField`; failures surface through [NativePanelHost] retry.
class NativeComposerEditor extends StatefulWidget {
  const NativeComposerEditor({
    super.key,
    required this.controller,
    required this.hint,
    required this.readOnly,
    required this.expands,
    required this.maxLines,
    required this.textColor,
    required this.hintColor,
    required this.cursorColor,
    this.focusNode,
    this.onEdit,
    this.onContentInserted,
    this.fontSize = 15,
    this.lineHeight = 1.45,
  });

  final TextEditingController controller;
  final FocusNode? focusNode;
  final String hint;
  final bool readOnly;
  final bool expands;
  final int maxLines;
  final Color textColor;
  final Color hintColor;
  final Color cursorColor;
  final double fontSize;
  final double lineHeight;

  /// Invoked when native user input changes the text (equivalent of `onChanged`).
  final ValueChanged<String>? onEdit;
  final ValueChanged<KeyboardInsertedContent>? onContentInserted;

  @override
  State<NativeComposerEditor> createState() => NativeComposerEditorState();
}

class NativeComposerEditorState extends State<NativeComposerEditor> {
  static int _nextEpoch = 1;

  late int _viewEpoch = _nextEpoch++;
  late TextEditingController _controller;
  late FocusNode _focusNode;
  FocusNode? _ownedFocusNode;
  int _revision = 0;
  int _externalRevision = 1;
  int _lastAckedInputSeq = 0;
  int _focusRequest = 0;
  bool _applyingNative = false;
  bool _applyingFocus = false;
  late TextEditingValue _lastModelValue;
  Map<String, Object>? _payload;

  List<String> get _allowedMimeTypes => widget.onContentInserted == null ? const [] : nativeComposerContentMimeTypes;

  @override
  void initState() {
    super.initState();
    _controller = widget.controller;
    _lastModelValue = _controller.value;
    _ownedFocusNode = widget.focusNode == null ? FocusNode() : null;
    _focusNode = widget.focusNode ?? _ownedFocusNode!;
    _controller.addListener(_onControllerChanged);
    _focusNode.addListener(_onFocusChanged);
    if (_focusNode.hasFocus) _focusRequest = 1;
  }

  @override
  void didUpdateWidget(NativeComposerEditor oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.controller != widget.controller) {
      oldWidget.controller.removeListener(_onControllerChanged);
      _controller = widget.controller;
      _lastModelValue = _controller.value;
      _controller.addListener(_onControllerChanged);
      _viewEpoch = _nextEpoch++;
      _lastAckedInputSeq = 0;
      _externalRevision++;
    }
    if (oldWidget.focusNode != widget.focusNode) {
      _focusNode.removeListener(_onFocusChanged);
      _ownedFocusNode?.dispose();
      _ownedFocusNode = widget.focusNode == null ? FocusNode() : null;
      _focusNode = widget.focusNode ?? _ownedFocusNode!;
      _focusNode.addListener(_onFocusChanged);
      if (_focusNode.hasFocus) _focusRequest++;
    }
  }

  @override
  void dispose() {
    _controller.removeListener(_onControllerChanged);
    _focusNode.removeListener(_onFocusChanged);
    _ownedFocusNode?.dispose();
    super.dispose();
  }

  void _onControllerChanged() {
    if (!mounted || _applyingNative || _controller.value == _lastModelValue) return;
    _externalRevision++;
    setState(() {});
  }

  void _onFocusChanged() {
    if (!mounted || _applyingFocus) return;
    if (_focusNode.hasFocus) _focusRequest++;
    setState(() {});
  }

  Future<void> _handleNativeAction(MethodCall call) async {
    if (!mounted || call.arguments is! Map) return;
    final args = call.arguments as Map;
    if (args['viewEpoch'] is! int || args['viewEpoch'] != _viewEpoch) return;

    if (call.method == 'edit') {
      final parsed = parseNativeComposerEdit(call, expectedViewEpoch: _viewEpoch);
      if (parsed == null || parsed.inputSeq <= _lastAckedInputSeq) return;
      // Selection may change while read-only, but a stale IME or platform
      // callback must never replace the saved draft.
      if (widget.readOnly && parsed.value.text != _controller.text) return;
      _lastAckedInputSeq = parsed.inputSeq;
      final previousText = _controller.text;
      _applyingNative = true;
      try {
        if (_controller.value != parsed.value) _controller.value = parsed.value;
      } finally {
        _applyingNative = false;
      }
      final after = _controller.value;
      _lastModelValue = after;
      if (after != parsed.value) {
        // An external listener normalized the edit; push that correction back.
        _externalRevision++;
      }
      if (after.text != previousText) widget.onEdit?.call(after.text);
      setState(() {});
      return;
    }

    if (call.method == 'focus') {
      final focused = args['focused'];
      if (focused is! bool || _focusNode.hasFocus == focused) return;
      _applyingFocus = true;
      try {
        if (focused) {
          _focusNode.requestFocus();
        } else {
          _focusNode.unfocus();
        }
      } finally {
        _applyingFocus = false;
      }
      setState(() {});
      return;
    }

    if (call.method == 'contentInserted') {
      final onInserted = widget.onContentInserted;
      if (onInserted == null || widget.readOnly) return;
      final content = parseNativeComposerContent(
        call,
        expectedViewEpoch: _viewEpoch,
        allowedMimeTypes: _allowedMimeTypes,
      );
      if (content != null) onInserted(content);
    }
  }

  void _onRetry() {
    setState(() {
      _viewEpoch = _nextEpoch++;
      _lastAckedInputSeq = 0;
      _externalRevision++;
      if (_focusNode.hasFocus) _focusRequest++;
    });
  }

  Map<String, Object> _model(BuildContext context, double scaledFontSize, double verticalPadding) {
    _lastModelValue = _controller.value;
    final payload = nativeComposerEditorModel(
      viewEpoch: _viewEpoch,
      revision: 0,
      externalRevision: _externalRevision,
      ackInputSeq: _lastAckedInputSeq,
      value: _controller.value,
      hint: widget.hint,
      readOnly: widget.readOnly,
      focused: _focusNode.hasFocus,
      focusRequest: _focusRequest,
      maxLines: widget.maxLines,
      expands: widget.expands,
      fontSize: scaledFontSize,
      lineHeight: widget.lineHeight,
      verticalPadding: verticalPadding,
      textColor: widget.textColor,
      hintColor: widget.hintColor,
      cursorColor: widget.cursorColor,
      contentMimeTypes: _allowedMimeTypes,
      fontFields: nativeSettingsFont(context),
    );
    final comparable = Map<String, Object>.of(payload)..remove('revision');
    final cached = _payload == null ? null : (Map<String, Object>.of(_payload!)..remove('revision'));
    if (cached == null || !sameNativeField(cached, comparable)) {
      _revision++;
      _payload = {...payload, 'revision': _revision};
    }
    return _payload!;
  }

  @override
  Widget build(BuildContext context) {
    final scaledFontSize = MediaQuery.textScalerOf(context).scale(widget.fontSize);
    final line = scaledFontSize * widget.lineHeight;
    final textPad = math.max(4.0, (36.0 - line) / 2);
    return LayoutBuilder(
      builder: (context, constraints) {
        double? height;
        if (!widget.expands) {
          final text = _controller.text;
          final painter =
              TextPainter(
                text: TextSpan(
                  text: text.isEmpty ? widget.hint : text,
                  style: TextStyle(fontSize: scaledFontSize, height: widget.lineHeight),
                ),
                textDirection: Directionality.of(context),
                textScaler: TextScaler.noScaling,
                maxLines: text.isEmpty ? 1 : (widget.maxLines < 1 ? 1 : widget.maxLines),
              )..layout(
                // Match ComposerEditText's 4dp horizontal selection padding.
                maxWidth: math.max(1.0, constraints.maxWidth - 8.0),
              );
          final measured = painter.height;
          painter.dispose();
          final minHeight = line + 2 * textPad;
          final maxLines = widget.maxLines < 1 ? 1 : widget.maxLines;
          final maxHeight = math.max(minHeight, maxLines * line + 2 * textPad);
          height = (measured + 2 * textPad).clamp(minHeight, maxHeight).toDouble();
        } else if (constraints.hasBoundedHeight) {
          height = constraints.maxHeight;
        }
        final view = NativePanelHost(
          viewType: nativeComposerEditorViewType,
          eagerGestures: true,
          inlineRetry: true,
          errorKey: nativeComposerEditorErrorKey,
          retryKey: nativeComposerEditorRetryKey,
          onRetry: _onRetry,
          model: _model(context, scaledFontSize, textPad),
          onAction: _handleNativeAction,
        );
        return Focus(
          focusNode: _focusNode,
          canRequestFocus: true,
          skipTraversal: true,
          child: height != null
              ? SizedBox(width: double.infinity, height: height, child: view)
              : SizedBox.expand(child: view),
        );
      },
    );
  }
}
