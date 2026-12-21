// 个人偏好: the person's own AGENTS.md in the guest's shared agents root,
// the same file a share-code import replaces.

import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../share_code/guest_fs.dart';
import '../../share_code/share_models.dart';
import '../../state/android_features.dart';
import '../common/brief_notice.dart';
import '../common/native_panel_host.dart';
import '../providers/provider_widgets.dart' show FormBottomBar, FormFieldGroup;
import '../shell/page_frame.dart';
import '../theme/theme.dart';
import 'native_reply_prefs.dart';

/// The saved text, for the settings row; null without the on-device runtime.
final replyPrefsProvider = FutureProvider.autoDispose<String?>((ref) async {
  final fs = await ref.watch(guestFsProvider.future);
  return fs == null ? null : await fs.readImportedAgentsMd();
});

class ReplyPrefsPage extends ConsumerStatefulWidget {
  const ReplyPrefsPage({super.key});

  @override
  ConsumerState<ReplyPrefsPage> createState() => _ReplyPrefsPageState();
}

class _ReplyPrefsPageState extends ConsumerState<ReplyPrefsPage> {
  final _text = TextEditingController();
  GuestFs? _fs;
  String _saved = '';
  String _draft = '';
  bool _hasLocalDraft = false;
  String? _error;
  bool _loadFailed = false;
  bool _loading = false;
  bool _saving = false;
  int _loadGeneration = 0;
  int _saveGeneration = 0;
  int _viewEpoch = 1;
  int _lastEditSeq = 0;
  int _ackEditSeq = 0;
  int _lastSaveSeq = 0;
  int _ackSaveSeq = 0;

  @override
  void initState() {
    super.initState();
    unawaited(_load());
  }

  Future<void> _load({bool retry = false}) async {
    final generation = ++_loadGeneration;
    _loading = true;
    final android = ref.read(operatingSystemProvider) == 'android';
    if (retry && mounted) {
      ref.invalidate(guestFsProvider);
      setState(() {
        _loadFailed = false;
        if (!_saving) _error = null;
      });
    }
    try {
      final fs = await ref.read(guestFsProvider.future);
      if (!mounted || generation != _loadGeneration) return;
      if (fs == null) {
        if (android) {
          setState(() {
            _loadFailed = true;
            _error = appL10n.commonFailedTryAgain;
          });
        }
        return;
      }
      final text = android
          ? (await fs.readImportedAgentsMdOrThrow() ?? '')
          : (await fs.readImportedAgentsMd() ?? '');
      if (!mounted || generation != _loadGeneration) return;
      setState(() {
        _fs = fs;
        _saved = text;
        _loadFailed = false;
        if (!_saving && _error == appL10n.commonFailedTryAgain) {
          _error = null;
        }
        if (!_hasLocalDraft) {
          _draft = text;
          _text.text = text;
        }
      });
    } catch (_) {
      if (!mounted || generation != _loadGeneration) return;
      setState(() {
        _loadFailed = true;
        _error = appL10n.commonFailedTryAgain;
      });
    } finally {
      if (generation == _loadGeneration) _loading = false;
    }
  }

  void _handleRetry() {
    if (!mounted) return;
    setState(() {
      _viewEpoch++;
      _lastEditSeq = 0;
      _ackEditSeq = 0;
      _lastSaveSeq = 0;
      _ackSaveSeq = 0;
    });
    if ((_fs == null || _loadFailed) && !_loading) {
      unawaited(_load(retry: _loadFailed));
    }
  }

  Future<void> _handleNativeAction(MethodCall call) async {
    switch (call.method) {
      case 'draftChanged':
        final draft = parseNativeReplyPrefsDraft(call);
        if (draft == null) {
          throw ArgumentError('Unexpected reply prefs command ${call.method}: ${call.arguments}');
        }
        if (draft.viewEpoch != _viewEpoch || draft.editSeq <= _lastEditSeq) return;
        if (_saving || _fs == null) return;
        setState(() {
          _lastEditSeq = draft.editSeq;
          _ackEditSeq = draft.editSeq;
          _draft = draft.text;
          _hasLocalDraft = true;
        });
      case 'retryLoad':
        final epoch = parseNativeReplyPrefsRetryLoad(call);
        if (epoch == null) {
          throw ArgumentError('Unexpected reply prefs command ${call.method}: ${call.arguments}');
        }
        if (epoch != _viewEpoch || _loading) return;
        unawaited(_load(retry: true));
      case 'save':
        final req = parseNativeReplyPrefsSave(call);
        if (req == null) {
          throw ArgumentError('Unexpected reply prefs command ${call.method}: ${call.arguments}');
        }
        if (req.viewEpoch != _viewEpoch || req.saveSeq <= _lastSaveSeq) return;
        _lastSaveSeq = req.saveSeq;
        if (_saving) return;
        if (req.editSeq < _lastEditSeq) {
          // Stale save predating a newer draft: acknowledge to unlock native
          // without overwriting the newer draft or persisting stale content.
          if (mounted) setState(() => _ackSaveSeq = req.saveSeq);
          return;
        }
        final tooLong = req.text.characters.length > ProfileShare.maxAgentsMdChars;
        if (_fs == null || tooLong || req.text == _saved) {
          if (mounted) {
            setState(() {
              _ackSaveSeq = req.saveSeq;
              if (tooLong) _error = appL10n.commonSaveFailed;
            });
          }
          return;
        }
        _draft = req.text;
        _hasLocalDraft = true;
        if (req.editSeq > _lastEditSeq) _lastEditSeq = req.editSeq;
        _ackEditSeq = _lastEditSeq;
        unawaited(_performSave(req.text, saveSeq: req.saveSeq));
      default:
        throw ArgumentError('Unexpected reply prefs command ${call.method}');
    }
  }

  Future<void> _performSave(String text, {int? saveSeq}) async {
    final fs = _fs;
    if (fs == null || _saving) return;
    final saveGeneration = ++_saveGeneration;
    final epoch = _viewEpoch;
    final originRoute = ModalRoute.of(context);
    setState(() {
      _saving = true;
      _error = null;
    });
    try {
      // Nothing left: no file, rather than an empty one.
      if (text.trim().isEmpty) {
        await fs.deleteImportedAgentsMd();
      } else {
        await fs.writeImportedAgentsMd(text);
      }
      if (!mounted || saveGeneration != _saveGeneration) return;
      _saved = text;
      _hasLocalDraft = false;
      _saving = false;
      if (saveSeq != null && epoch == _viewEpoch && saveSeq >= _ackSaveSeq) {
        _ackSaveSeq = saveSeq;
      }
      ref.invalidate(replyPrefsProvider);
      if (epoch == _viewEpoch && originRoute != null && originRoute.isCurrent && originRoute.isActive) {
        showBriefNotice(context, appL10n.commonSaved);
        Navigator.of(context).pop();
      } else if (originRoute != null && originRoute.isActive) {
        setState(() {});
      }
    } catch (_) {
      if (!mounted || saveGeneration != _saveGeneration) return;
      setState(() {
        _saving = false;
        _error = appL10n.commonSaveFailed;
        if (saveSeq != null && epoch == _viewEpoch && saveSeq >= _ackSaveSeq) {
          _ackSaveSeq = saveSeq;
        }
      });
    }
  }

  @override
  void dispose() {
    _loadGeneration++;
    _saveGeneration++;
    _text.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    if (ref.watch(operatingSystemProvider) == 'android') {
      return AppPage(
        title: l10n.pluginsPersonalPreferences,
        showLargeTitle: false,
        padBottom: false,
        slivers: [
          SliverFillRemaining(
            hasScrollBody: true,
            child: SafeArea(
              top: false,
              child: NativePanelHost(
                viewType: nativeReplyPrefsViewType,
                eagerGestures: true,
                errorKey: nativeReplyPrefsErrorKey,
                retryKey: nativeReplyPrefsRetryKey,
                errorTitle: l10n.pluginsPersonalPreferences,
                errorMessage: l10n.commonFailedTryAgain,
                onRetry: _handleRetry,
                model: nativeReplyPrefsModel(
                  context,
                  viewEpoch: _viewEpoch,
                  ackEditSeq: _ackEditSeq,
                  ackSaveSeq: _ackSaveSeq,
                  loaded: _fs != null,
                  saving: _saving,
                  text: _hasLocalDraft ? _draft : _saved,
                  savedText: _saved,
                  error: _error,
                  retryLabel: _loadFailed ? l10n.commonRetry : null,
                ),
                onAction: _handleNativeAction,
              ),
            ),
          ),
        ],
      );
    }

    final changed = _fs != null && _text.text != _saved;
    return Stack(
      children: [
        AppPage.list(
          title: l10n.pluginsPersonalPreferences,
          subtitle: Text(l10n.pluginsPreferencesDescription),
          children: [
            FormFieldGroup(
              children: [
                TextField(
                  key: const ValueKey('reply-prefs-input'),
                  controller: _text,
                  enabled: _fs != null && !_saving,
                  minLines: 8,
                  maxLines: null,
                  maxLength: ProfileShare.maxAgentsMdChars,
                  onChanged: (value) => setState(() {
                    _draft = value;
                    _hasLocalDraft = true;
                  }),
                  decoration: InputDecoration(hintText: l10n.pluginsPreferencesHint, counterText: ''),
                ),
                if (_error case final error?)
                  Padding(
                    padding: const EdgeInsets.fromLTRB(4, 6, 4, 0),
                    child: Text(
                      error,
                      style: Theme.of(context).textTheme.bodySmall?.copyWith(color: DshColors.of(context).danger),
                    ),
                  ),
              ],
            ),
            const SizedBox(height: FormBottomBar.height),
          ],
        ),
        Positioned(
          left: 0,
          right: 0,
          bottom: MediaQuery.viewInsetsOf(context).bottom,
          child: FormBottomBar(
            child: FilledButton(
              key: const ValueKey('reply-prefs-save'),
              onPressed: changed && !_saving ? () => unawaited(_performSave(_text.text)) : null,
              child: Text(_saving ? l10n.pluginsSaving : l10n.commonSave),
            ),
          ),
        ),
      ],
    );
  }
}
