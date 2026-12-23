import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../state/agents_state.dart';
import '../../state/models_state.dart';
import '../../state/personal_model_window.dart';
import '../../state/read_list_identity.dart';
import '../../state/sessions_state.dart';
import '../common/app_sheet.dart' show groupTitleStyle;
import '../common/sheet_title_bar.dart';
import '../theme/theme.dart';

// Scaffold a sheet only for the model route and root session it was actually opened for.
// No writes on open, no polling, and never validate one host against another host's cache.
typedef _ModelSource = ({DshClient client, String provider, String model, Object scope, String? session});
typedef _TeamSource = ({DshClient client, String id});
typedef _TeamMode = ({bool enabled, bool? hasRequests});
Future<_TeamMode?> _getMode(_TeamSource s) async {
  if (!s.client.supportsEndpoint('agentTeams/setEnabled') || s.client.subagentRoute(s.id) != null) return null;
  final p = await s.client.projections(s.id);
  if (p == null || (p.kind != null && p.kind != 'sequenced') || p.values['subagent'] is Map) return null;
  final team = p.values['agentTeam'], history = p.values['modelSelection'];
  if (team is! Map || team['enabled'] is! bool) return null;
  return (
    enabled: team['enabled'] as bool,
    hasRequests: history is Map && history.containsKey('lastUsed') ? history['lastUsed'] != null : null,
  );
}

final _mode = FutureProvider.autoDispose.family<_TeamMode?, _TeamSource>(
  (ref, s) => _getMode(s),
  retry: (_, _) => null,
);

class PersonalModelFooter extends ConsumerStatefulWidget {
  const PersonalModelFooter({
    super.key,
    required this.sessionId,
    required this.model,
    required this.scope,
    this.readOnly = false,
  });
  final String? sessionId;
  final ModelInfo? model;
  final Object scope;
  final bool readOnly;
  @override
  ConsumerState<PersonalModelFooter> createState() => _PersonalModelFooterState();
}

class _PersonalModelFooterState extends ConsumerState<PersonalModelFooter> {
  bool busy = false;
  bool problem = false;
  _ModelSource? _source;
  PersonalWindow? _confirmed;
  bool _pending = false, _unconfirmed = false;
  int _request = 0;
  bool _owns(DshClient client) {
    if (!mounted ||
        !identical(ref.read(modelSelectionScopeProvider), widget.scope) ||
        !identical(ref.read(readListLiveConnectionProvider)?.client, client)) {
      return false;
    }
    final id = widget.sessionId;
    return id == null || ref.read(currentSessionProvider) == id;
  }

  bool _root(_TeamSource s) {
    if (!_owns(s.client) || s.client.subagentRoute(s.id) != null) return false;
    final row = ref.read(hostSessionsProvider)[s.id];
    return row != null && !row.isSubagent;
  }

  Future<void> _changeTeam(_TeamSource s, _TeamMode shown, bool wanted) async {
    if (busy || widget.readOnly || !_root(s) || shown.hasRequests == null || shown.enabled == wanted) return;
    final visit = ref.read(currentSessionProvider.notifier).selectionRevision;
    bool current() =>
        _root(s) && !widget.readOnly && visit == ref.read(currentSessionProvider.notifier).selectionRevision;
    setState(() {
      busy = true;
      problem = false;
    });
    try {
      final fresh = await _getMode(s);
      if (!mounted || !current()) return;
      if (fresh == null || fresh.enabled != shown.enabled || fresh.hasRequests == null) throw StateError('stale');
      if (!wanted && fresh.hasRequests == true) {
        final l = context.l10n;
        final ok = await showDialog<bool>(
          context: context,
          builder: (dialog) => AlertDialog(
            title: Text(l.pickerTeamDisable),
            content: Text(l.pickerTeamDisableNote),
            actions: [
              TextButton(onPressed: () => Navigator.pop(dialog, false), child: Text(l.commonCancel)),
              TextButton(onPressed: () => Navigator.pop(dialog, true), child: Text(l.pickerTeamDisable)),
            ],
          ),
        );
        if (ok != true) return;
      }
      if (!current()) return;
      if (!await setTeamMode(s.client, s.id, enabled: wanted)) throw StateError('unsupported');
      if (!current()) return;
      final confirmed = await _getMode(s);
      if (!current()) return;
      if (confirmed?.enabled != wanted) throw StateError('unconfirmed');
      ref.invalidate(teamProvider(s.id));
    } catch (_) {
      if (_owns(s.client)) setState(() => problem = true);
    } finally {
      if (_owns(s.client)) {
        ref.invalidate(_mode(s));
        setState(() => busy = false);
      }
    }
  }

  bool _current(_ModelSource s, int ticket) =>
      mounted &&
      ticket == _request &&
      _source == s &&
      identical(s.scope, widget.scope) &&
      s.session == widget.sessionId &&
      widget.model?.provider == s.provider &&
      widget.model?.id == s.model &&
      _owns(s.client);

  @override
  void didUpdateWidget(PersonalModelFooter oldWidget) {
    super.didUpdateWidget(oldWidget);
    // UR broadcasts adapter changes after a Web edit. Refresh a still-open
    // sheet on the new catalog, without replacing an in-flight write.
    final s = _source;
    if (s != null &&
        s.provider == 'trae' &&
        !_pending &&
        !widget.readOnly &&
        !identical(widget.model, oldWidget.model) &&
        _current(s, _request)) {
      _pending = true;
      _load(s, ++_request);
    }
  }

  void _bind(_ModelSource? s) {
    if (s == _source) return;
    _source = s;
    _confirmed = null;
    _unconfirmed = false;
    _pending = s != null;
    final ticket = ++_request;
    if (s != null) _load(s, ticket);
  }

  Future<void> _load(_ModelSource s, int ticket) async {
    try {
      final next = await readPersonalWindow(s.client, s.provider, s.model);
      if (!_current(s, ticket)) return;
      setState(() {
        // An unavailable read, unlike a confirmed read-only route, is not a new snapshot.
        _unconfirmed = next.tokens == null && _confirmed?.tokens != null;
        if (!_unconfirmed) _confirmed = next;
        _pending = false;
      });
    } catch (_) {
      _failed(s, ticket);
    }
  }

  void _failed(_ModelSource s, int ticket) {
    if (!_current(s, ticket)) return;
    setState(() {
      _pending = false;
      _unconfirmed = true;
    });
  }

  Future<void> _choose(_ModelSource s, PersonalWindow state, String id) async {
    if (widget.readOnly ||
        _pending ||
        _unconfirmed ||
        !_current(s, _request) ||
        !identical(_confirmed, state) ||
        (state.current == id && !state.inherited)) {
      return;
    }
    final ticket = ++_request;
    setState(() => _pending = true);
    try {
      final next = await choosePersonalWindow(
        s.client,
        s.provider,
        s.model,
        state,
        id,
        owns: () => _current(s, ticket),
      );
      if (!_current(s, ticket)) return;
      setState(() {
        _confirmed = next;
        _pending = false;
      });
    } catch (_) {
      _failed(s, ticket);
    }
  }

  @override
  Widget build(BuildContext context) {
    final l = context.l10n, id = widget.sessionId, model = widget.model;
    final live = ref.watch(readListLiveConnectionProvider);
    final current = ref.watch(modelSelectionScopeProvider);
    if (live == null || !identical(current, widget.scope) || id != null && ref.watch(currentSessionProvider) != id) {
      _bind(null);
      return const SizedBox.shrink();
    }
    final s = model == null
        ? null
        : (client: live.client, provider: model.provider, model: model.id, scope: current, session: id);
    _bind(s);
    final window = _confirmed;
    final row = id == null ? null : ref.watch(hostSessionsProvider.select((v) => v[id]));
    final t = id != null && row != null && !row.isSubagent ? (client: live.client, id: id) : null;
    final team = t == null ? null : ref.watch(_mode(t)).asData?.value;
    final colors = Theme.of(context).colorScheme;
    final capacity = window?.tokens;
    final image = window?.image;
    final choices = window?.capacities ?? const <WindowChoice>[];
    final writable = window != null && s != null && live.isLocal && choices.length > 1 && window.revision != null;
    final empty = capacity == null && image == null && team == null && !problem && !_unconfirmed;
    return _FooterSpace(
      loading: _pending && window == null,
      child: empty
          ? const SizedBox.shrink()
          : Padding(
              padding: const EdgeInsets.fromLTRB(SheetTitleBar.inset, 12, SheetTitleBar.inset, 0),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  if (capacity != null || image != null)
                    Padding(
                      padding: const EdgeInsets.fromLTRB(8, 4, 8, 4),
                      child: Row(
                        children: [
                          Expanded(
                            child: Text(
                              [
                                if (capacity != null)
                                  writable && choices.any((c) => c.tokens == capacity)
                                      ? l.engineModelContextLength
                                      : l.pickerContextWindow(_windowNumber(capacity)),
                                if (image != null) image ? l.pickerSupportsImage : l.pickerTextInput,
                              ].join(' · '),
                              style: groupTitleStyle(context),
                            ),
                          ),
                          if (writable)
                            SizedBox.square(
                              dimension: 14,
                              child: _pending ? const CircularProgressIndicator(strokeWidth: 2) : null,
                            ),
                        ],
                      ),
                    ),
                  if (writable) ...[
                    Wrap(
                      spacing: 8,
                      runSpacing: 4,
                      children: [
                        for (final c in choices)
                          ChoiceChip(
                            label: Text(_windowNumber(c.tokens)),
                            shape: DshThemeStyle.of(context).pillShape(32),
                            side: BorderSide.none,
                            backgroundColor: colors.onSurface.withValues(alpha: 0.07),
                            selectedColor: colors.primary.withValues(alpha: 0.16),
                            checkmarkColor: colors.primary,
                            selected: window.selected(c),
                            onSelected: _pending || _unconfirmed || widget.readOnly
                                ? null
                                : (_) => _choose(s, window, c.id),
                          ),
                      ],
                    ),
                    Padding(
                      padding: const EdgeInsets.fromLTRB(8, 4, 8, 0),
                      child: Text(switch (window.scope) {
                        'max-mode' => l.pickerMaxModeScope,
                        'paired-routes' => l.pickerPairedRoutes,
                        'account-model' => l.pickerAccountScope,
                        _ => l.pickerModelScope,
                      }, style: Theme.of(context).textTheme.bodySmall?.copyWith(color: colors.onSurfaceVariant)),
                    ),
                  ],
                  if (t != null && team != null)
                    SwitchListTile.adaptive(
                      contentPadding: const EdgeInsetsDirectional.only(start: 8),
                      dense: true,
                      title: Text(l.pickerTeamTitle),
                      subtitle: Text(l.pickerTeamScope),
                      value: team.enabled,
                      onChanged: busy || widget.readOnly || team.hasRequests == null
                          ? null
                          : (value) => _changeTeam(t, team, value),
                    ),
                  if (problem || _unconfirmed)
                    TextButton(
                      onPressed: busy || _pending || widget.readOnly
                          ? null
                          : () {
                              if (_unconfirmed && s != null && _current(s, _request)) {
                                final ticket = ++_request;
                                setState(() => _pending = true);
                                _load(s, ticket);
                              }
                              if (problem) {
                                if (t != null) ref.invalidate(_mode(t));
                                setState(() => problem = false);
                              }
                            },
                      child: Text(l.pickerVerifyAgain),
                    ),
                ],
              ),
            ),
    );
  }
}

// Keep the sheet anchored while the new model's capabilities load. Old
// controls are disposed immediately and cannot receive any more gestures.
class _FooterSpace extends SingleChildRenderObjectWidget {
  const _FooterSpace({required this.loading, required super.child});
  final bool loading;

  @override
  _FooterRender createRenderObject(BuildContext context) => _FooterRender(loading);

  @override
  void updateRenderObject(BuildContext context, _FooterRender renderObject) {
    if (renderObject.loading != loading) {
      renderObject.loading = loading;
      renderObject.markNeedsLayout();
    }
  }
}

class _FooterRender extends RenderProxyBox {
  _FooterRender(this.loading);
  bool loading;
  double _lastHeight = 0;

  @override
  void performLayout() {
    super.performLayout();
    if (!loading) {
      _lastHeight = size.height;
    } else if (size.height < _lastHeight) {
      size = constraints.constrain(Size(size.width, _lastHeight));
    }
  }
}

String _windowNumber(int n) => n % 1000000 == 0
    ? '${n ~/ 1000000}M'
    : n % 1000 == 0
    ? '${n ~/ 1000}K'
    : '$n';
