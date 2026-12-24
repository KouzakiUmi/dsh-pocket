// Android mirror of CompanionVoicePage. Dart keeps the settings, field
// controllers, secure-storage writes, recording and every preview; Kotlin only
// renders translated rows under stable role/position ids.
import 'dart:async';
import 'dart:io';
import 'dart:typed_data';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:http/http.dart' as http;

import '../../companion/companion_voice.dart';
import '../../companion/companion_voice_source.dart';
import '../../l10n/l10n.dart';
import '../../speech/deepseek_speech.dart';
import '../../speech/speech_settings.dart';
import '../../state/account_state.dart';
import '../../state/android_features.dart' show operatingSystemProvider;
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../../feel/feel.dart';
import '../common/app_dialog.dart';
import '../common/brief_notice.dart';
import '../settings/native_settings_page.dart';
import '../theme/app_icons.dart';
import '../theme/semantic_colors.dart';

typedef _VoiceTicket = ({
  int generation,
  HostRef host,
  Object? connection,
  CompanionSpeaker speaker,
  http.Client Function() client,
  String os,
  CompanionVoiceSettings? settings,
  CompanionVoiceSettings? shared,
});

/// Captured row context. A settings update is the result of a write, so result
/// checks use the target/speaker part without requiring the old settings object.
typedef _VoiceTarget = ({
  int generation,
  HostRef host,
  Object? connection,
  CompanionSpeaker speaker,
  http.Client Function() client,
  String os,
});

class NativeCompanionVoicePage extends ConsumerStatefulWidget {
  const NativeCompanionVoicePage({super.key, this.shared = false, this.beforePreview});

  final bool shared;
  final VoidCallback? beforePreview;

  @override
  ConsumerState<NativeCompanionVoicePage> createState() => _NativeCompanionVoicePageState();
}

class _NativeCompanionVoicePageState extends ConsumerState<NativeCompanionVoicePage> {
  final _base = TextEditingController();
  final _key = TextEditingController();
  final _model = TextEditingController();
  final _voice = TextEditingController();
  final _url = TextEditingController();
  final _headers = TextEditingController();
  final _body = TextEditingController();
  final _field = TextEditingController();
  final _presetKey = TextEditingController();
  final _presetVoice = TextEditingController();
  final _presetStyle = TextEditingController();
  bool _filled = false;
  bool _writing = false;
  bool _previewBusy = false;
  CompanionVoiceSettings? _queuedWrite;
  bool _obscure = true;
  Timer? _saveTimer;
  String? _preview;
  String? _recording;
  String? _recordingFor;
  bool _picking = false;
  String? _recordingError;
  String? _error;
  int _generation = 0;
  int _revision = 0;
  bool _routeCurrent = true;
  bool _dialogOpen = false;

  // Bind before the first async read: pending edits can still be saved at close.
  late final VoiceOutputSettingsController _store = widget.shared
      ? ref.read(speechVoiceSettingsProvider.notifier)
      : ref.read(companionVoiceSettingsProvider.notifier);

  List<TextEditingController> get _all => [
    _base,
    _key,
    _model,
    _voice,
    _url,
    _headers,
    _body,
    _field,
    _presetKey,
    _presetVoice,
    _presetStyle,
  ];

  @override
  void initState() {
    super.initState();
    _store;
    ref.listenManual(activeHostProvider, (_, _) => _retire());
    ref.listenManual(activeConnectionProvider, (_, _) => _retire());
  }

  void _retire() {
    _generation++;
    _saveTimer?.cancel();
    _saveTimer = null;
    _error = null;
    _recordingError = null;
    _preview = null;
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final current = ModalRoute.isCurrentOf(context) != false;
    // A dialog opened by this page is not a new page generation. Returning
    // from another route is: callbacks captured before it must stay retired.
    if (!_routeCurrent && current && !_dialogOpen) _generation++;
    _routeCurrent = current;
  }

  @override
  void didUpdateWidget(NativeCompanionVoicePage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.shared != widget.shared) {
      _generation++;
      _error = null;
    }
  }

  @override
  void dispose() {
    _saveTimer?.cancel();
    final pending = _pending() ?? _queuedWrite;
    if (pending != null) scheduleMicrotask(() => unawaited(_store.update(pending)));
    for (final controller in _all) {
      controller.dispose();
    }
    super.dispose();
  }

  CompanionVoiceSettings? _watch() =>
      widget.shared ? ref.watch(speechVoiceSettingsProvider) : ref.watch(companionVoiceSettingsProvider);

  CompanionSpeaker get _speaker => ref.read(widget.shared ? speechSpeakerProvider : companionSpeakerProvider);

  CompanionVoiceSettings _speaking(CompanionVoiceSettings s) {
    if (widget.shared) return s;
    if (ref.read(operatingSystemProvider) == 'ohos') {
      return s.copyWith(source: CompanionVoiceSource.system, follow: false, cloneOn: false);
    }
    if (!s.follow) return s;
    final shared = ref.read(speechVoiceSettingsProvider);
    return (shared ?? const CompanionVoiceSettings(source: CompanionVoiceSource.deepseek)).copyWith(on: s.on);
  }

  void _fill(CompanionVoiceSettings s) {
    if (_filled) return;
    _filled = true;
    _base.text = s.openaiBase;
    _key.text = s.openaiKey;
    _model.text = s.openaiModel;
    _voice.text = s.openaiVoice;
    _url.text = s.customUrl;
    _headers.text = s.customHeaders;
    _body.text = s.customBody;
    _field.text = s.customField;
    _presetKey.text = s.presetKey;
    _presetVoice.text = s.presetVoice;
    _presetStyle.text = s.presetStyle;
  }

  CompanionVoiceSettings _fromFields(CompanionVoiceSettings s) => s.copyWith(
    presetKeys: {...s.presetKeys, s.preset: _presetKey.text.trim()},
    presetVoices: {...s.presetVoices, s.preset: _presetVoice.text.trim()}..removeWhere((_, voice) => voice.isEmpty),
    presetStyle: _presetStyle.text.trim(),
    openaiBase: _base.text.trim(),
    openaiKey: _key.text.trim(),
    openaiModel: _model.text.trim(),
    openaiVoice: _voice.text.trim(),
    customUrl: _url.text.trim(),
    customHeaders: _headers.text,
    customBody: _body.text,
    customField: _field.text.trim(),
  );

  CompanionVoiceSettings? _pending() {
    final s = _seen;
    if (s == null || !_filled) return null;
    final next = _fromFields(s);
    final changed =
        next.plain().toString() != s.plain().toString() ||
        next.openaiKey != s.openaiKey ||
        next.customHeaders != s.customHeaders ||
        next.presetKeys.toString() != s.presetKeys.toString();
    return changed ? next : null;
  }

  CompanionVoiceSettings? _seen;

  void _edited() {
    if (_dialogOpen) return;
    _revision++;
    if (_preview != null && _preview != '') setState(() => _preview = null);
    _saveTimer?.cancel();
    _saveTimer = Timer(const Duration(milliseconds: 400), _flush);
  }

  void _flush() {
    if (_dialogOpen) return;
    _saveTimer?.cancel();
    final next = _pending();
    if (next == null) return;
    _seen = next;
    unawaited(_save(next).then((_) {}));
  }

  Future<bool> _save(CompanionVoiceSettings next) async {
    if (_writing) {
      _queuedWrite = next;
      return true;
    }
    final target = _target();
    final before = ref.read(widget.shared ? speechVoiceSettingsProvider : companionVoiceSettingsProvider);
    setState(() {
      _writing = true;
      _error = null;
    });
    try {
      await _store.update(next);
    } on Object {
      final now = ref.read(widget.shared ? speechVoiceSettingsProvider : companionVoiceSettingsProvider);
      if (_resultCurrent(target) && (identical(now, before) || identical(now, next))) {
        _fail(context.l10n.commonSaveFailedRetry);
      }
      return false;
    } finally {
      if (mounted) {
        setState(() => _writing = false);
        final queued = _queuedWrite;
        _queuedWrite = null;
        if (queued != null && _baseCurrent(target)) unawaited(_save(queued).then((_) {}));
      }
    }
    return true;
  }

  Future<void> _set(CompanionVoiceSettings next) async {
    final merged = _fromFields(next);
    _seen = merged;
    await _save(merged);
  }

  Future<void> _choosePreset(CompanionVoiceSettings s, String id) async {
    final next = _fromFields(s).copyWith(preset: id);
    _seen = next;
    _presetKey.text = next.presetKey;
    _presetVoice.text = next.presetVoice;
    setState(() => _preview = null);
    await _save(next);
  }

  _VoiceTarget _target() => (
    generation: _generation,
    host: ref.read(activeHostProvider),
    connection: ref.read(activeConnectionProvider).value,
    speaker: _speaker,
    client: ref.read(companionVoiceClientProvider),
    os: ref.read(operatingSystemProvider),
  );

  bool _baseCurrent(_VoiceTarget target) =>
      mounted &&
      target.generation == _generation &&
      ref.read(activeHostProvider) == target.host &&
      identical(ref.read(activeConnectionProvider).value, target.connection) &&
      identical(_speaker, target.speaker) &&
      identical(ref.read(companionVoiceClientProvider), target.client) &&
      ref.read(operatingSystemProvider) == target.os;

  bool _rowCurrent(_VoiceTicket ticket) =>
      _baseCurrent((
        generation: ticket.generation,
        host: ticket.host,
        connection: ticket.connection,
        speaker: ticket.speaker,
        client: ticket.client,
        os: ticket.os,
      )) &&
      identical(
        ref.read(widget.shared ? speechVoiceSettingsProvider : companionVoiceSettingsProvider),
        ticket.settings,
      ) &&
      identical(ref.read(speechVoiceSettingsProvider), ticket.shared) &&
      ModalRoute.of(context)?.isCurrent == true;

  bool _resultCurrent(_VoiceTarget target) => _baseCurrent(target) && ModalRoute.of(context)?.isCurrent == true;

  void _fail(String text) {
    if (!mounted) return;
    setState(() => _error = text);
    showBriefNotice(context, text);
  }

  Future<void> _describe(String path) async {
    final generation = _generation;
    _recordingFor = path;
    String? text;
    try {
      final file = File(path);
      final size = await file.length();
      final head = await file.openRead(0, 44).fold<List<int>>([], (all, part) => all..addAll(part));
      final length = companionRecordingLength(Uint8List.fromList(head), size);
      if (!mounted) return;
      text = [
        '${(size / 1024).round()} KB',
        if (length != null) context.l10n.companionCloneSeconds(length.inSeconds),
      ].join(' · ');
    } on FileSystemException {
      text = null;
    }
    if (mounted && generation == _generation && _recordingFor == path) setState(() => _recording = text);
  }

  Future<void> _pickRecording(_VoiceTicket ticket) async {
    if (_picking || _writing || _previewBusy || !_rowCurrent(ticket)) return;
    final target = _target();
    final l10n = context.l10n;
    setState(() {
      _picking = true;
      _recordingError = null;
    });
    try {
      final picked = await ref.read(companionVoicePickerProvider)();
      if (picked == null || !_resultCurrent(target) || !_rowCurrent(ticket)) return;
      final (bytes, size) = picked;
      if (size != null && size > companionCloneMaxBytes) throw const CompanionVoiceError('too-large');
      final folder = await ref.read(companionVoiceSampleFolderProvider)();
      if (!_resultCurrent(target) || !_rowCurrent(ticket)) return;
      final file = await companionKeepRecording(bytes, folder);
      if (!_resultCurrent(target) || !_rowCurrent(ticket)) return;
      final next = _fromFields(ref.read(companionVoiceSettingsProvider)!.copyWith(cloneSample: file.path));
      _seen = next;
      final saved = await _save(next);
      if (!saved || !_resultCurrent(target)) return;
      await _describe(file.path);
      if (_resultCurrent(target)) setState(() => _preview = null);
    } on CompanionVoiceError catch (error) {
      if (_resultCurrent(target)) {
        setState(
          () => _recordingError = switch (error.reason) {
            'too-large' => l10n.companionCloneTooLarge,
            'not-audio' => l10n.companionCloneNotAudio,
            _ => l10n.companionCloneFailed,
          },
        );
      }
    } on Object {
      if (_resultCurrent(target)) setState(() => _recordingError = l10n.companionCloneFailed);
    } finally {
      if (mounted) setState(() => _picking = false);
    }
  }

  Future<void> _turn(_VoiceTicket ticket, bool on) async {
    if (_writing || _previewBusy || !_rowCurrent(ticket)) return;
    final target = _target();
    final revision = _revision;
    final s = ticket.settings!;
    bool snapshotCurrent() =>
        identical(
          ref.read(widget.shared ? speechVoiceSettingsProvider : companionVoiceSettingsProvider),
          ticket.settings,
        ) &&
        identical(ref.read(speechVoiceSettingsProvider), ticket.shared);
    if (!on) {
      _speaker.stop();
      await _set(s.copyWith(on: false));
      return;
    }
    final next = _fromFields(s).copyWith(on: true);
    setState(() {
      _previewBusy = true;
      _preview = '';
    });
    widget.beforePreview?.call();
    try {
      final why = await _speaker.preview(_speaking(next), context.l10n.companionVoiceHello);
      if (!_resultCurrent(target) || revision != _revision || !snapshotCurrent()) return;
      setState(() => _preview = why ?? 'ok');
      if (why == null && revision == _revision) await _set(next);
    } on Object catch (error) {
      if (_resultCurrent(target) && revision == _revision && snapshotCurrent())
        setState(() => _preview = error.toString());
    } finally {
      if (mounted) setState(() => _previewBusy = false);
    }
  }

  Future<void> _try(_VoiceTicket ticket) async {
    if (_previewBusy || _picking || !_rowCurrent(ticket)) return;
    _flush();
    final target = _target();
    final revision = _revision;
    final ownSnapshot = ref.read(widget.shared ? speechVoiceSettingsProvider : companionVoiceSettingsProvider);
    final sharedSnapshot = ref.read(speechVoiceSettingsProvider);
    bool snapshotCurrent() =>
        identical(
          ref.read(widget.shared ? speechVoiceSettingsProvider : companionVoiceSettingsProvider),
          ownSnapshot,
        ) &&
        identical(ref.read(speechVoiceSettingsProvider), sharedSnapshot);
    setState(() {
      _previewBusy = true;
      _preview = '';
    });
    final hello = widget.shared ? context.l10n.speechVoiceHello : context.l10n.companionVoiceHello;
    widget.beforePreview?.call();
    try {
      final why = await _speaker.preview(_speaking(_fromFields(ticket.settings!)), hello);
      if (_resultCurrent(target) && revision == _revision && snapshotCurrent()) setState(() => _preview = why ?? 'ok');
    } on Object catch (error) {
      if (_resultCurrent(target) && revision == _revision && snapshotCurrent())
        setState(() => _preview = error.toString());
    } finally {
      if (mounted) setState(() => _previewBusy = false);
    }
  }

  String _why(String reason) {
    final l10n = context.l10n;
    return switch (reason) {
      'no-phone-voice' => l10n.companionVoiceUnavailable,
      'not-set-up' => l10n.companionVoiceNotSetUp,
      'no-deepseek' => ref.read(accountProvider).signedIn ? l10n.speechAccountUnusable : l10n.speechNoCredential,
      _ when reason.startsWith('deepseek ') => switch (reason.split(' ')[1]) {
        'noCredential' => l10n.speechNoCredential,
        'accountUnusable' => l10n.speechAccountUnusable,
        'signIn' => l10n.speechSignIn,
        'unauthorized' => l10n.speechUnauthorized,
        'insufficientBalance' => l10n.speechBalance,
        'rateLimited' => l10n.speechRateLimited,
        'busy' => l10n.speechBusy,
        'network' => l10n.speechNetwork,
        _ => l10n.companionVoicePreviewFailed(reason),
      },
      _ => l10n.companionVoicePreviewFailed(reason),
    };
  }

  Widget _input(
    TextEditingController controller,
    String? hint, {
    bool url = false,
    bool secret = false,
    int lines = 1,
  }) => TextField(
    controller: controller,
    onChanged: (_) => _edited(),
    onEditingComplete: _flush,
    minLines: lines,
    maxLines: secret ? 1 : (lines == 1 ? 1 : lines + 3),
    obscureText: secret && _obscure,
    obscuringCharacter: '•',
    autocorrect: false,
    enableSuggestions: !secret,
    enableIMEPersonalizedLearning: !secret,
    keyboardType: secret
        ? TextInputType.visiblePassword
        : url
        ? TextInputType.url
        : (lines > 1 ? TextInputType.multiline : TextInputType.text),
    style: lines > 1 ? const TextStyle(fontFamily: 'monospace', fontSize: 13) : null,
    decoration: InputDecoration(
      hintText: hint,
      suffixIcon: secret
          ? IconButton(
              tooltip: _obscure ? context.l10n.engineFieldShow : context.l10n.commonHide,
              icon: Icon(_obscure ? AppIcons.showSecret : AppIcons.hideSecret, size: 20),
              onPressed: () => setState(() => _obscure = !_obscure),
            )
          : null,
    ),
  );

  Future<void> _editField(
    _VoiceTicket ticket,
    TextEditingController controller, {
    required String title,
    String? helper,
    String? hint,
    bool url = false,
    bool secret = false,
    int lines = 1,
  }) async {
    if (_writing || _previewBusy || !_rowCurrent(ticket)) return;
    final initial = controller.text;
    setState(() => _obscure = true);
    _dialogOpen = true;
    try {
      final saved = await showAppDialog<bool>(
        context: context,
        builder: (dialog) => StatefulBuilder(
          builder: (dialog, setDialog) => AlertDialog(
            title: Text(title),
            content: SingleChildScrollView(
              child: Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  if (helper != null) Text(helper),
                  const SizedBox(height: 8),
                  _input(controller, hint, url: url, secret: secret, lines: lines),
                ],
              ),
            ),
            actions: [
              TextButton(onPressed: () => Navigator.pop(dialog), child: Text(dialog.l10n.commonCancel)),
              FilledButton(onPressed: () => Navigator.pop(dialog, true), child: Text(dialog.l10n.commonSave)),
            ],
          ),
        ),
      );
      // Cancellation restores the form, including a partially edited secret.
      if (saved != true) controller.text = initial;
    } finally {
      _dialogOpen = false;
    }
    if (!_rowCurrent(ticket)) {
      controller.text = initial;
      return;
    }
    _edited();
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final title = widget.shared ? l10n.speechVoiceTitle : l10n.companionMenuVoice;
    final watched = _watch();
    final shared = ref.watch(speechVoiceSettingsProvider);
    final host = ref.watch(activeHostProvider);
    final connection = ref.watch(activeConnectionProvider).value;
    final speaker = ref.watch(widget.shared ? speechSpeakerProvider : companionSpeakerProvider);
    final client = ref.watch(companionVoiceClientProvider);
    final os = ref.watch(operatingSystemProvider);
    final s = _seen = watched;
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];
    final ticket = (
      generation: _generation,
      host: host,
      connection: connection,
      speaker: speaker,
      client: client,
      os: os,
      settings: watched,
      shared: shared,
    );
    if (s == null) {
      groups.add(data.group('voice-loading', '', [data.info('voice-loading', l10n.stateLoading, '')]));
      return NativeSettingsPage(
        title: title,
        data: data,
        scope: ticket,
        groups: groups,
        onCancel: () => Navigator.of(context).maybePop(),
      );
    }
    final ohos = os == 'ohos';
    final room = ohos && !widget.shared;
    final following = !room && !widget.shared && s.follow;
    final chosen = room ? CompanionVoiceSource.system : s.source;
    _fill(s);
    if (s.cloneSample.isNotEmpty && _recordingFor != s.cloneSample) unawaited(_describe(s.cloneSample));
    final busy = _previewBusy || _writing || _picking;
    bool current() => _rowCurrent(ticket);
    bool enabled() => current() && !busy;

    NativeRow radio(String id, String text, bool selected, Future<void> Function() pick, {String? detail}) {
      if (enabled()) {
        data.actions[id] = (next) async {
          if (next != true || !current()) return;
          Feel.tap();
          await pick();
        };
      }
      return {
        'id': id,
        'kind': 'radio',
        'title': text,
        'value': selected,
        'enabled': enabled(),
        if (detail != null) 'detail': detail,
      };
    }

    NativeRow field(
      String id,
      String text,
      String? helper,
      TextEditingController controller,
      String? hint, {
      bool url = false,
      bool secret = false,
      int lines = 1,
      String? masked,
    }) => data.link(
      id,
      text,
      enabled()
          ? () => unawaited(
              _editField(
                ticket,
                controller,
                title: text,
                helper: helper,
                hint: hint,
                url: url,
                secret: secret,
                lines: lines,
              ),
            )
          : null,
      detail: [if (helper != null) helper, if (masked != null) masked].join('\n'),
    );

    if (!widget.shared) {
      groups.add(
        data.group('voice-on', '', [
          {
            ...data.switchRow(
              'voice-on',
              l10n.companionVoiceOn,
              '',
              s.on,
              enabled() ? (on) async => unawaited(_turn(ticket, on)) : null,
            ),
            'awaitConfirmation': true,
            'icon': AppIcons.companionVoice.codePoint,
          },
        ], footer: s.on ? null : l10n.companionVoiceOffHint),
      );
    }

    groups.add(
      data.group('voice-source', l10n.companionVoiceSource, [
        if (!widget.shared && !room)
          radio('voice-source-follow', l10n.speechVoiceFollow, following, () async {
            setState(() => _preview = null);
            await _set(s.copyWith(follow: true));
          }, detail: l10n.speechVoiceFollowHint),
        for (final (source, text, hint) in [
          if (!room) (CompanionVoiceSource.deepseek, l10n.speechVoiceDeepseek, l10n.speechVoiceDeepseekHint),
          (CompanionVoiceSource.system, l10n.companionVoiceSystem, l10n.companionVoiceSystemHint),
          if (!ohos) ...[
            (CompanionVoiceSource.preset, l10n.companionVoicePreset, l10n.companionVoicePresetHint),
            (CompanionVoiceSource.openai, l10n.companionVoiceOpenai, l10n.companionVoiceOpenaiHint),
            (CompanionVoiceSource.custom, l10n.companionVoiceCustom, l10n.companionVoiceCustomHint),
          ],
        ])
          radio('voice-source-${source.name}', text, !following && chosen == source, () async {
            setState(() => _preview = null);
            await _set(s.copyWith(source: source, follow: false));
          }, detail: hint),
      ]),
    );

    if (!following && chosen == CompanionVoiceSource.deepseek) {
      groups.add(
        data.group('voice-deepseek', l10n.companionVoiceVoice, [
          for (final voice in deepSeekVoices)
            radio(
              'voice-deepseek-$voice',
              voice == 'tide' ? l10n.speechVoiceTide : l10n.speechVoiceStella,
              s.deepseekVoice == voice,
              () async {
                setState(() => _preview = null);
                await _set(s.copyWith(deepseekVoice: voice));
              },
            ),
        ], footer: l10n.speechVoiceDeepseekFooter),
      );
    }

    if (!following && chosen == CompanionVoiceSource.preset) {
      groups.add(
        data.group('voice-preset', l10n.companionVoiceService, [
          for (final (i, preset) in companionVoicePresets.indexed)
            radio(
              'voice-preset-$i',
              preset.name,
              s.preset == preset.id,
              () => _choosePreset(s, preset.id),
              detail: preset.site,
            ),
        ]),
      );
      groups.add(
        data.group('voice-preset-fields', '', [
          {
            ...data.link(
              'voice-key',
              'API Key',
              enabled()
                  ? () => unawaited(
                      _editField(
                        ticket,
                        _presetKey,
                        title: 'API Key',
                        helper: l10n.companionVoiceKeyWhere(s.presetInfo.site),
                        hint: 'sk-…',
                        secret: true,
                      ),
                    )
                  : null,
              detail:
                  '${l10n.companionVoiceKeyWhere(s.presetInfo.site)}\n${_presetKey.text.trim().isEmpty ? 'sk-…' : '••••'}',
            ),
            'icon': AppIcons.unlockSecrets.codePoint,
          },
          if (s.presetInfo.clones && !widget.shared)
            {
              ...data.switchRow(
                'voice-clone',
                l10n.companionVoiceVoice,
                s.cloneOn ? l10n.companionCloneMine : l10n.companionClonePreset,
                s.cloneOn,
                enabled()
                    ? (on) async {
                        setState(() => _preview = null);
                        await _set(s.copyWith(cloneOn: on));
                      }
                    : null,
              ),
              'awaitConfirmation': true,
            },
          if (s.cloning && !widget.shared) ...[
            data.info(
              'voice-clone-sample',
              s.cloneSample.isEmpty ? l10n.companionCloneNone : l10n.companionCloneReady(_recording ?? '…'),
              _recordingError ?? l10n.companionCloneHelper,
            ),
            data.link(
              'voice-clone-pick',
              s.cloneSample.isEmpty ? l10n.companionClonePick : l10n.companionCloneReplace,
              enabled() ? () => unawaited(_pickRecording(ticket)) : null,
            ),
          ] else ...[
            field(
              'voice-preset-voice',
              s.presetInfo.clones ? l10n.companionVoicePresetVoice : l10n.companionVoiceVoice,
              l10n.companionVoiceVoiceCustomHelper,
              _presetVoice,
              s.presetInfo.voices.first.id,
            ),
            for (final (i, voice) in s.presetInfo.voices.indexed)
              radio(
                'voice-preset-voice-$i',
                switch (voice.kind) {
                  'f' => '${voice.id} · ${l10n.companionVoiceFemale}',
                  'm' => '${voice.id} · ${l10n.companionVoiceMale}',
                  _ => voice.id,
                },
                _presetVoice.text.trim() == voice.id,
                () async {
                  setState(() {
                    _presetVoice.text = voice.id;
                    _preview = null;
                  });
                  _edited();
                },
              ),
            if (s.presetInfo.styled)
              field(
                'voice-preset-style',
                l10n.companionVoiceStyle,
                l10n.companionVoiceStyleHelper,
                _presetStyle,
                companionVoiceStyleDefault,
                lines: 2,
              ),
          ],
        ], footer: l10n.companionVoicePrivacy),
      );
    }

    if (!following && chosen == CompanionVoiceSource.openai) {
      groups.add(
        data.group('voice-openai', l10n.companionVoiceApi, [
          field(
            'voice-openai-base',
            l10n.companionVoiceBase,
            l10n.companionVoiceBaseHelper,
            _base,
            'https://api.openai.com/v1',
            url: true,
          ),
          field(
            'voice-key',
            'API Key',
            l10n.companionVoiceKeyHelper,
            _key,
            'sk-…',
            secret: true,
            masked: _key.text.trim().isEmpty ? 'sk-…' : '••••',
          ),
          field('voice-openai-model', l10n.companionVoiceModel, null, _model, 'gpt-4o-mini-tts'),
          field('voice-openai-voice', l10n.companionVoiceVoice, l10n.companionVoiceVoiceHelper, _voice, 'alloy'),
        ], footer: l10n.companionVoicePrivacy),
      );
    }

    if (!following && chosen == CompanionVoiceSource.custom) {
      groups.add(
        data.group('voice-custom', l10n.companionVoiceRequest, [
          field(
            'voice-custom-url',
            l10n.companionVoiceUrl,
            l10n.companionVoiceUrlHelper,
            _url,
            'https://tts.example.com/speak',
            url: true,
          ),
        ]),
      );
      groups.add(
        data.group('voice-custom-method', l10n.companionVoiceMethod, [
          radio('voice-custom-post', 'POST', s.customPost, () => _set(s.copyWith(customPost: true))),
          radio('voice-custom-get', 'GET', !s.customPost, () => _set(s.copyWith(customPost: false))),
        ]),
      );
      groups.add(
        data.group('voice-custom-fields', '', [
          field(
            'voice-custom-headers',
            l10n.companionVoiceHeaders,
            l10n.companionVoiceHeadersHelper,
            _headers,
            'Authorization: Bearer sk-…',
            lines: 2,
          ),
          if (s.customPost)
            field(
              'voice-custom-body',
              l10n.companionVoiceBody,
              l10n.companionVoiceBodyHelper,
              _body,
              '{"text": "{text}"}',
              lines: 3,
            ),
          field('voice-custom-field', l10n.companionVoiceField, l10n.companionVoiceFieldHelper, _field, 'data.audio'),
        ], footer: l10n.companionVoicePrivacy),
      );
    }

    final status = switch (_preview) {
      null => null,
      '' => l10n.companionVoicePreviewing,
      'ok' => l10n.companionVoicePreviewOk,
      final reason => _why(reason),
    };
    groups.add(
      data.group('voice-preview', '', [
        {
          ...data.link(
            'voice-preview',
            l10n.companionVoicePreview,
            enabled() ? () => unawaited(_try(ticket)) : null,
            detail: status ?? '',
          ),
          if (status != null)
            'detailColor':
                (_preview != null && _preview != '' && _preview != 'ok'
                        ? Theme.of(context).colorScheme.error
                        : DshColors.of(context).textTertiary)
                    .toARGB32(),
          'icon': AppIcons.play.codePoint,
        },
        if (_error != null)
          {
            ...data.info('voice-error', _error!, ''),
            'icon': AppIcons.error.codePoint,
            'tint': Theme.of(context).colorScheme.error.toARGB32(),
          },
        if (_recordingError != null)
          {
            ...data.info('voice-clone-error', _recordingError!, ''),
            'icon': AppIcons.error.codePoint,
            'tint': Theme.of(context).colorScheme.error.toARGB32(),
          },
      ]),
    );

    return NativeSettingsPage(
      title: title,
      data: data,
      scope: (ticket, watched, shared, _preview, _recording, _recordingError, _error, busy),
      groups: groups,
      onCancel: () => Navigator.of(context).maybePop(),
    );
  }
}
