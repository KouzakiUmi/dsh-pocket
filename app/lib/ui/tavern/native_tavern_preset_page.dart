// Android mirror of TavernPresetPage. Dart keeps the preset snapshot, every
// mutation, the prompt/order editors and all stale-callback fences. Kotlin only
// renders stable settings rows. Long text and drag ordering stay in Flutter
// sheets; a native failure never falls back to the old Flutter page.
import 'dart:async';
import 'dart:convert';

import 'package:dsh_tavern/dsh_tavern.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../../state/read_list_identity.dart';
import '../../tavern/tavern_generation.dart';
import '../../tavern/tavern_provider.dart';
import '../common/app_sheet.dart';
import '../common/brief_notice.dart';
import '../common/list_page_row.dart';
import '../common/sheet_title_bar.dart';
import '../settings/native_settings_page.dart';
import '../settings/settings_widgets.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'tavern_message_edit_page.dart';
import 'tavern_number_tile.dart';
import 'tavern_preset_page.dart';
import 'tavern_stepper.dart';

typedef _TavernRouteTicket = ({
  int generation,
  String presetId,
  TavernPreset? preset,
  Map<String, Object?> raw,
  HostRef host,
  HostConnection? connection,
  HostConnection? liveConnection,
  Object? client,
  Tavern tavern,
  Route<dynamic>? route,
});

typedef _TavernTicket = ({_TavernRouteTicket route, int editVersion, int overlay});

class _PromptLease {
  _PromptLease({required this.ticket, required this.preset, required this.prompt, required this.index});

  _TavernTicket ticket;
  TavernPreset preset;
  TavernPresetPrompt prompt;
  int index;
  late bool Function() owns;
  late bool Function() editable;
  late Future<void> Function(Map<String, Object?>) save;
}

class _OrderLease {
  _OrderLease({required this.ticket, required this.preset, required this.prompts});

  _TavernTicket ticket;
  TavernPreset preset;
  List<TavernPresetPrompt> prompts;
  late bool Function() owns;
  late Future<void> Function(List<String>) move;
}

/// The native Android preset detail page. The public TavernPresetPage dispatches
/// here directly and deliberately has no Flutter-page fallback.
class NativeTavernPresetPage extends ConsumerStatefulWidget {
  const NativeTavernPresetPage({super.key, required this.presetId});

  final String presetId;

  @override
  ConsumerState<NativeTavernPresetPage> createState() => _NativeTavernPresetPageState();
}

class _NativeTavernPresetPageState extends ConsumerState<NativeTavernPresetPage> {
  ProviderSubscription<AsyncValue<TavernPreset?>>? _presetSubscription;
  _PromptLease? _promptLease;
  _OrderLease? _orderLease;
  final _overlayRoutes = <Route<dynamic>>{};
  Route<dynamic>? _route;
  bool _routeCurrent = true;
  bool _writeBusy = false;
  String? _error;
  TavernPreset? _acceptedPreset;
  var _generation = 0;
  var _editVersion = 0;
  var _overlay = 0;
  var _writeVersion = 0;

  bool get _busy => _writeBusy;

  @override
  void initState() {
    super.initState();
    // A -> B -> A retires A's first callbacks even when the same objects return.
    ref.listenManual(activeHostProvider, (_, _) => _retire());
    ref.listenManual(activeConnectionProvider, (_, _) => _retire());
    ref.listenManual(readListLiveConnectionProvider, (_, _) => _retire());
    ref.listenManual(tavernProvider, (_, _) => _retire());
    _watchPreset();
  }

  void _watchPreset() {
    _presetSubscription?.close();
    _presetSubscription = ref.listenManual(tavernPresetProvider(widget.presetId), (previous, next) {
      final before = previous?.value;
      final after = next.value;
      if (after == null) {
        if (before != null) _retire();
        return;
      }
      if (before == null || identical(before, after)) return;
      if (_samePreset(before, after)) {
        _editVersion++;
        return;
      }
      final accepted = _acceptedPreset;
      if (accepted != null && _samePreset(after, accepted)) {
        _acceptedPreset = null;
        _editVersion++;
        return;
      }
      // Own writes are reconciled by their receipt below. Any other document
      // change retires open editors even when it later returns to the same text.
      if (!_writeBusy) _retire();
    });
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    _route = ModalRoute.of(context);
    final current = ModalRoute.isCurrentOf(context) != false;
    if (!_routeCurrent && current && _overlay == 0) {
      _editVersion++;
    }
    _routeCurrent = current;
  }

  @override
  void didUpdateWidget(NativeTavernPresetPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.presetId != widget.presetId) {
      _retire(notify: false);
      _watchPreset();
    }
  }

  @override
  void dispose() {
    _presetSubscription?.close();
    _generation++;
    _writeVersion++;
    super.dispose();
  }

  void _retire({bool notify = true}) {
    if (!mounted) return;
    final retire = () {
      _generation++;
      _editVersion++;
      _overlay++;
      _writeVersion++;
      _writeBusy = false;
      _error = null;
      _acceptedPreset = null;
      _promptLease = null;
      _orderLease = null;
    };
    if (notify) {
      setState(retire);
    } else {
      retire();
    }
    _closeOverlays(_overlayRoutes);
  }

  void _closeOverlays(Set<Route<dynamic>> owned) {
    final route = _route;
    if (route == null || owned.isEmpty) return;
    final navigator = Navigator.of(context, rootNavigator: true);
    final remaining = {...owned};
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted || !navigator.mounted || !route.isActive) return;
      navigator.popUntil((candidate) {
        if (candidate == route) return true;
        if (remaining.remove(candidate)) return false;
        // Never remove a replacement route pushed above an old editor.
        return true;
      });
    });
  }

  void _track(Route<dynamic> route) => _overlayRoutes.add(route);

  void _untrack(Route<dynamic> route) => _overlayRoutes.remove(route);

  int _beginOverlay() {
    setState(() {
      _overlay++;
      _editVersion++;
    });
    return _overlay;
  }

  void _endOverlay(int overlay) {
    if (!mounted || overlay != _overlay) return;
    setState(() {
      _overlay--;
      _editVersion++;
    });
  }

  _TavernRouteTicket _routeTicket([TavernPreset? override]) {
    final preset = override ?? ref.read(tavernPresetProvider(widget.presetId)).value;
    final connection = ref.read(activeConnectionProvider).value;
    final live = ref.read(readListLiveConnectionProvider);
    return (
      generation: _generation,
      presetId: widget.presetId,
      preset: preset,
      raw: preset?.raw ?? const <String, Object?>{},
      host: ref.read(activeHostProvider),
      connection: connection,
      liveConnection: live,
      client: connection?.client ?? live?.client,
      tavern: ref.read(tavernProvider),
      route: _route,
    );
  }

  _TavernTicket _ticket([TavernPreset? override]) =>
      (route: _routeTicket(override), editVersion: _editVersion, overlay: _overlay);

  bool _baseOwns(_TavernRouteTicket ticket) {
    final connection = ref.read(activeConnectionProvider).value;
    final live = ref.read(readListLiveConnectionProvider);
    return mounted &&
        ticket.generation == _generation &&
        ticket.presetId == widget.presetId &&
        identical(ticket.route, _route) &&
        identical(_route, ModalRoute.of(context)) &&
        ticket.host == ref.read(activeHostProvider) &&
        identical(ticket.connection, connection) &&
        identical(ticket.liveConnection, live) &&
        identical(ticket.client, connection?.client ?? live?.client) &&
        identical(ticket.tavern, ref.read(tavernProvider));
  }

  bool _rowOwns(_TavernTicket ticket) =>
      _baseOwns(ticket.route) &&
      _route?.isCurrent == true &&
      ticket.editVersion == _editVersion &&
      ticket.overlay == _overlay &&
      ticket.overlay == 0 &&
      !_writeBusy &&
      ticket.route.preset != null &&
      identical(ticket.route.preset, ref.read(tavernPresetProvider(widget.presetId)).value);

  bool _overlayOwns(_TavernTicket ticket, int overlay) =>
      _baseOwns(ticket.route) &&
      overlay == _overlay &&
      ticket.route.preset != null &&
      identical(ticket.route.preset, ref.read(tavernPresetProvider(widget.presetId)).value);

  bool _failureOwns(_TavernTicket ticket) =>
      _baseOwns(ticket.route) &&
      _route?.isCurrent == true &&
      ticket.route.preset != null &&
      identical(ticket.route.preset, ref.read(tavernPresetProvider(widget.presetId)).value);

  bool _promptLeaseOwns(_PromptLease lease) {
    final preset = ref.read(tavernPresetProvider(widget.presetId)).value;
    if (!_baseOwns(lease.ticket.route) ||
        !identical(_promptLease, lease) ||
        lease.ticket.overlay != _overlay ||
        preset == null ||
        preset.id != widget.presetId) {
      return false;
    }
    final prompts = tavernPresetPrompts(preset.raw);
    return lease.index >= 0 && lease.index < prompts.length && prompts[lease.index].id == lease.prompt.id;
  }

  bool _orderLeaseOwns(_OrderLease lease) {
    final preset = ref.read(tavernPresetProvider(widget.presetId)).value;
    if (!_baseOwns(lease.ticket.route) ||
        !identical(_orderLease, lease) ||
        lease.ticket.overlay != _overlay ||
        preset?.id != widget.presetId) {
      return false;
    }
    final prompts = tavernPresetPrompts(preset!.raw);
    return prompts.length == lease.prompts.length &&
        [for (var i = 0; i < prompts.length; i++) prompts[i] == lease.prompts[i]].every((same) => same);
  }

  bool _orderLeaseActive(_OrderLease lease) =>
      _baseOwns(lease.ticket.route) &&
      identical(_orderLease, lease) &&
      lease.ticket.overlay == _overlay &&
      ref.read(tavernPresetProvider(widget.presetId)).value?.id == widget.presetId;

  Future<void> _write(_TavernTicket ticket, Future<TavernPresetImportResult> Function() write) async {
    if (_busy || !_rowOwns(ticket)) return;
    final operation = _ticket();
    final version = ++_writeVersion;
    setState(() {
      _writeBusy = true;
      _error = null;
    });
    try {
      final result = await write();
      _acceptedPreset = result.preset;
      final current = ref.read(tavernPresetProvider(widget.presetId)).value;
      if (current != null && !_samePreset(current, operation.route.preset!) && !_samePreset(current, result.preset)) {
        _retire();
      } else if (current != null && _samePreset(current, result.preset)) {
        _acceptedPreset = null;
      }
    } on Object {
      if (version == _writeVersion && _failureOwns(operation)) {
        setState(() => _error = context.l10n.commonSaveFailed);
      }
    } finally {
      if (mounted && version == _writeVersion) setState(() => _writeBusy = false);
    }
  }

  Future<void> _setNumber(_TavernTicket ticket, String key, num value, num Function(num) stored) =>
      _write(ticket, () => ticket.route.tavern.updatePreset(ticket.route.presetId, {key: stored(value)}));

  Future<void> _editNumber(
    _TavernTicket ticket,
    String key,
    String title,
    num value,
    num? initial,
    num min,
    num max,
    bool integer,
    num Function(num) stored,
  ) async {
    if (!_rowOwns(ticket)) return;
    final overlay = _beginOverlay();
    num? accepted;
    try {
      final number = await showTavernNumberPrompt(
        context,
        title: title,
        min: min,
        max: max,
        initial: initial,
        integer: integer,
      );
      if (number == null || !_overlayOwns(ticket, overlay)) return;
      accepted = number;
    } finally {
      _endOverlay(overlay);
    }
    final number = accepted;
    if (number == null || number == value || !_baseOwns(ticket.route)) return;
    final current = _ticket();
    await _write(current, () => current.route.tavern.updatePreset(current.route.presetId, {key: stored(number)}));
  }

  Future<void> _setPrefill(_TavernTicket ticket, Map<String, Object?> patch) => _write(
    ticket,
    () => ticket.route.tavern.updatePreset(ticket.route.presetId, {
      'extensions': {
        'dshgo': {'prefill': patch},
      },
    }),
  );

  Future<void> _editPrefill(_TavernTicket ticket, String presetName, String text) async {
    if (!_rowOwns(ticket)) return;
    final overlay = _beginOverlay();
    final route = TavernMessageEditPage.route(speaker: presetName, text: text, title: context.l10n.tavernPrefill);
    _track(route);
    String? edited;
    try {
      edited = await Navigator.of(context).push(route);
      if (edited == null || !_overlayOwns(ticket, overlay)) return;
    } finally {
      _untrack(route);
      _endOverlay(overlay);
    }
    final editedText = edited;
    if (editedText != null && _baseOwns(ticket.route) && _overlay == 0) {
      final current = _ticket();
      await _write(
        current,
        () => current.route.tavern.updatePreset(current.route.presetId, {'assistant_prefill': editedText}),
      );
    }
  }

  Future<void> _setPromptEnabled(_TavernTicket ticket, TavernPresetPrompt prompt, bool enabled) =>
      _write(ticket, () => ticket.route.tavern.setPresetPromptEnabled(ticket.route.presetId, prompt.id, enabled));

  Future<void> _openPrompt(_TavernTicket ticket, String presetName, int index) async {
    final prompts = tavernPresetPrompts(ticket.route.raw);
    if (!_rowOwns(ticket) || index < 0 || index >= prompts.length || prompts[index].content == null) return;
    final prompt = prompts[index];
    final overlay = _beginOverlay();
    final lease = _PromptLease(ticket: _ticket(), preset: ticket.route.preset!, prompt: prompt, index: index);
    Route<dynamic>? sheetRoute;
    lease.owns = () => _promptLeaseOwns(lease);
    lease.editable = () => !_writeBusy && _promptLeaseOwns(lease);
    lease.save = (patch) => _savePrompt(lease, patch);
    setState(() => _promptLease = lease);
    try {
      await showAppSheet<void>(
        context,
        isScrollControlled: true,
        onRouteChanged: (route, _) {
          sheetRoute = route;
          _track(route);
        },
        builder: (_) => _NativePromptSheet(presetName: presetName, lease: lease),
      );
    } finally {
      if (sheetRoute != null) _untrack(sheetRoute!);
      if (mounted && identical(_promptLease, lease)) setState(() => _promptLease = null);
      _endOverlay(overlay);
    }
  }

  Future<void> _savePrompt(_PromptLease lease, Map<String, Object?> patch) async {
    if (_busy || !_promptLeaseOwns(lease)) return;
    final version = ++_writeVersion;
    final before = lease.preset;
    setState(() => _writeBusy = true);
    try {
      final result = await lease.ticket.route.tavern.updatePresetPrompt(
        lease.ticket.route.presetId,
        lease.prompt.id,
        patch,
      );
      _acceptedPreset = result.preset;
      if (!_promptLeaseOwns(lease)) return;
      final current = ref.read(tavernPresetProvider(widget.presetId)).value;
      if (current != null && !_samePreset(current, before) && !_samePreset(current, result.preset)) {
        _retire();
        return;
      }
      final prompts = tavernPresetPrompts(result.preset.raw);
      final index = prompts.indexWhere((prompt) => prompt.id == lease.prompt.id);
      if (index < 0) {
        _retire();
        return;
      }
      lease.preset = result.preset;
      lease.prompt = prompts[index];
      if (current != null && _samePreset(current, result.preset)) _acceptedPreset = null;
      if (result.issues.where((issue) => issue.identifier == lease.prompt.id).firstOrNull case final issue?) {
        _say(issue.message);
      }
    } on TavernPresetImportError catch (e) {
      if (_promptLeaseOwns(lease) && _samePreset(ref.read(tavernPresetProvider(widget.presetId)).value!, before)) {
        _say(e.issues.map((issue) => issue.message).join('；'));
      }
    } on Object catch (e) {
      if (_promptLeaseOwns(lease) && _samePreset(ref.read(tavernPresetProvider(widget.presetId)).value!, before)) {
        _say('$e'.split('\n').first);
      }
    } finally {
      if (mounted && version == _writeVersion) setState(() => _writeBusy = false);
    }
  }

  Future<void> _openOrder(_TavernTicket ticket, List<TavernPresetPrompt> prompts) async {
    if (!_rowOwns(ticket) || prompts.length < 2) return;
    final overlay = _beginOverlay();
    final lease = _OrderLease(ticket: _ticket(), preset: ticket.route.preset!, prompts: [...prompts]);
    Route<dynamic>? sheetRoute;
    lease.owns = () => _orderLeaseOwns(lease);
    lease.move = (ids) => _moveOrder(lease, ids);
    setState(() => _orderLease = lease);
    try {
      await showAppSheet<void>(
        context,
        isScrollControlled: true,
        onRouteChanged: (route, _) {
          sheetRoute = route;
          _track(route);
        },
        builder: (_) => _NativeOrderSheet(lease: lease),
      );
    } finally {
      if (sheetRoute != null) _untrack(sheetRoute!);
      if (mounted && identical(_orderLease, lease)) setState(() => _orderLease = null);
      _endOverlay(overlay);
    }
  }

  Future<void> _moveOrder(_OrderLease lease, List<String> ids) async {
    if (_busy || !_orderLeaseOwns(lease)) return;
    final version = ++_writeVersion;
    final before = lease.preset;
    setState(() => _writeBusy = true);
    try {
      final result = await lease.ticket.route.tavern.setPresetOrder(lease.ticket.route.presetId, ids);
      _acceptedPreset = result.preset;
      if (!_orderLeaseActive(lease)) return;
      final current = ref.read(tavernPresetProvider(widget.presetId)).value;
      if (current != null && !_samePreset(current, before) && !_samePreset(current, result.preset)) {
        _retire();
        return;
      }
      lease.preset = result.preset;
      lease.prompts = tavernPresetPrompts(result.preset.raw);
      if (current != null && _samePreset(current, result.preset)) _acceptedPreset = null;
    } on Object {
      if (_orderLeaseOwns(lease) && _samePreset(ref.read(tavernPresetProvider(widget.presetId)).value!, before)) {
        _say(context.l10n.commonSaveFailed);
      }
    } finally {
      if (mounted && version == _writeVersion) setState(() => _writeBusy = false);
    }
  }

  void _say(String text) {
    if (!mounted || !_baseOwns(_routeTicket())) return;
    ScaffoldMessenger.maybeOf(context)?.showBriefNotice(text);
  }

  static bool _samePreset(TavernPreset a, TavernPreset b) =>
      a.id == b.id && a.updatedAt == b.updatedAt && jsonEncode(a.raw) == jsonEncode(b.raw);

  NativeRow _numberRows(
    NativeSettingsData data,
    _TavernTicket ticket,
    String id,
    String title,
    num value,
    List<num> presets,
    num min,
    num max,
    bool integer,
    IconData? icon,
    num Function(num) stored,
  ) {
    final editable = _rowOwns(ticket);
    if (editable) {
      data.actions[id] = (next) {
        if (next == true) {
          unawaited(
            _editNumber(
              ticket,
              _keyOf(id),
              title,
              value,
              presets.contains(value) ? null : value,
              min,
              max,
              integer,
              stored,
            ),
          );
        }
      };
    }
    return {
      'id': id,
      'kind': 'action',
      'title': title,
      'detail': _busy ? context.l10n.commonInProgress : tavernNumberText(value),
      'enabled': editable,
      if (icon != null) 'icon': icon.codePoint,
    };
  }

  static String _keyOf(String id) => switch (id) {
    'tavern-preset-context' => TavernGenerationController.contextKey,
    'tavern-preset-reply' => TavernGenerationController.replyKey,
    'tavern-preset-temperature' => TavernGenerationController.temperatureKey,
    'tavern-preset-top-p' => 'top_p',
    'tavern-preset-presence' => 'presence_penalty',
    'tavern-preset-frequency' => 'frequency_penalty',
    _ => throw ArgumentError.value(id, 'id'),
  };

  NativeRow _presetToggle(
    NativeSettingsData data,
    String id,
    String title,
    bool selected,
    bool enabled,
    Future<void> Function() save,
  ) {
    if (enabled) {
      data.actions[id] = (next) async {
        if (next is! bool || !next) return;
        Feel.tap();
        await save();
      };
    }
    return {'id': id, 'kind': 'toggle', 'title': title, 'detail': '', 'value': selected, 'enabled': enabled};
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    ref.watch(activeHostProvider);
    ref.watch(activeConnectionProvider);
    ref.watch(readListLiveConnectionProvider);
    ref.watch(tavernProvider);
    final async = ref.watch(tavernPresetProvider(widget.presetId));
    final preset = async.value;
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];

    if (preset == null) {
      final error = async.hasError ? '${async.error}'.split('\n').first : l10n.commonFailedTryAgain;
      groups.add(
        data.group('tavern-preset-state', l10n.tavernPresets, [
          {
            ...data.info('tavern-preset-loading', l10n.tavernPresets, async.isLoading ? l10n.commonInProgress : error),
            if (async.hasError) 'detailColor': DshColors.of(context).danger.toARGB32(),
          },
          data.link('tavern-preset-refresh', l10n.commonRetry, () {
            ref.invalidate(tavernPresetProvider(widget.presetId));
          }),
        ]),
      );
      return NativeSettingsPage(
        title: l10n.tavernPresets,
        data: data,
        groups: groups,
        scope: (async, widget.presetId, _generation, _editVersion, _overlay),
        onCancel: () => Navigator.of(context).maybePop(),
      );
    }

    final ticket = _ticket();
    final editable = _rowOwns(ticket);
    final raw = preset.raw;
    final numbers = TavernGeneration.of(raw);
    final prompts = tavernPresetPrompts(raw);
    final prefill = switch (raw['extensions']) {
      {'dshgo': {'prefill': final Map<String, Object?> p}} => p,
      _ => const <String, Object?>{},
    };
    final prefillText = switch (raw['assistant_prefill']) {
      final String text => text,
      _ => '',
    };
    final reasoning = prefill['target'] == 'reasoning';

    if (_error case final error?) {
      groups.add(
        data.group('tavern-preset-status', '', [
          {
            ...data.info('tavern-preset-error', l10n.commonSaveFailed, error),
            'detailColor': DshColors.of(context).danger.toARGB32(),
          },
        ]),
      );
    }

    groups.add(
      data.group('tavern-preset-numbers', l10n.tavernPresetParams, [
        _numberRows(
          data,
          ticket,
          'tavern-preset-context',
          l10n.tavernMaxContext,
          numbers.maxContext,
          tavernContextSizes,
          tavernContextRange.min,
          tavernContextRange.max,
          true,
          AppIcons.tavernContext,
          (value) => value.toInt(),
        ),
        for (final preset in tavernContextSizes)
          _presetToggle(
            data,
            'tavern-preset-context-preset-$preset',
            tavernContextLabel(preset),
            numbers.maxContext == preset,
            editable,
            () => _setNumber(ticket, TavernGenerationController.contextKey, preset, (value) => value.toInt()),
          ),
        _numberRows(
          data,
          ticket,
          'tavern-preset-reply',
          l10n.tavernMaxReply,
          numbers.maxReply,
          tavernReplySizes,
          tavernReplyRange.min,
          tavernReplyRange.max,
          true,
          AppIcons.tavernReplyLength,
          (value) => value.toInt(),
        ),
        for (final preset in tavernReplySizes)
          _presetToggle(
            data,
            'tavern-preset-reply-preset-$preset',
            tavernNumberText(preset),
            numbers.maxReply == preset,
            editable,
            () => _setNumber(ticket, TavernGenerationController.replyKey, preset, (value) => value.toInt()),
          ),
        _numberRows(
          data,
          ticket,
          'tavern-preset-temperature',
          l10n.tavernTemperature,
          numbers.temperature,
          tavernTemperatures,
          tavernTemperatureRange.min,
          tavernTemperatureRange.max,
          false,
          AppIcons.tavernTemperature,
          (value) => value.toDouble(),
        ),
        for (final preset in tavernTemperatures)
          _presetToggle(
            data,
            'tavern-preset-temperature-preset-$preset',
            preset.toStringAsFixed(1),
            numbers.temperature == preset,
            editable,
            () => _setNumber(ticket, TavernGenerationController.temperatureKey, preset, (value) => value.toDouble()),
          ),
      ]),
    );

    final prefillRows = <NativeRow>[
      data.switchRow(
        'tavern-preset-prefill',
        l10n.tavernPrefillOn,
        l10n.tavernPrefillOnSubtitle,
        prefill['enabled'] == true,
        editable ? (on) => _setPrefill(ticket, {'enabled': on}) : null,
      ),
      data.link(
        'tavern-preset-prefill-text',
        l10n.tavernPrefillText,
        editable ? () => unawaited(_editPrefill(ticket, preset.name, prefillText)) : null,
        detail: _previewLine(prefillText, l10n.tavernPrefillTextEmpty),
      ),
      for (final entry in [(false, l10n.tavernPrefillContent), (true, l10n.tavernPrefillReasoning)])
        _presetToggle(
          data,
          entry.$1 ? 'tavern-preset-prefill-target-reasoning' : 'tavern-preset-prefill-target-content',
          '${l10n.tavernPrefillTarget} · ${entry.$2}',
          reasoning == entry.$1,
          editable,
          () => _setPrefill(ticket, {'target': entry.$1 ? 'reasoning' : 'content'}),
        ),
    ];
    groups.add(
      data.group('tavern-preset-prefill-group', l10n.tavernPrefill, prefillRows, footer: l10n.tavernPrefillNote),
    );

    final promptRows = <NativeRow>[
      if (prompts.isEmpty)
        data.info('tavern-preset-prompts-empty', l10n.tavernPresetPrompts, l10n.tavernPresetPromptsEmpty),
      for (final (index, prompt) in prompts.indexed) ...[
        data.switchRow(
          'tavern-preset-prompt-$index',
          prompt.name,
          _promptDetail(l10n, prompt),
          prompt.enabled,
          editable ? (on) => _setPromptEnabled(ticket, prompt, on) : null,
        ),
        if (prompt.content != null)
          data.link(
            'tavern-preset-prompt-$index-edit',
            l10n.tavernPresetEdit,
            editable ? () => unawaited(_openPrompt(ticket, preset.name, index)) : null,
            detail: prompt.name,
          ),
      ],
      if (prompts.length > 1)
        data.link(
          'tavern-preset-order',
          l10n.tavernPresetOrder,
          editable ? () => unawaited(_openOrder(ticket, prompts)) : null,
        ),
    ];
    groups.add(data.group('tavern-preset-prompts', l10n.tavernPresetPrompts, promptRows));

    groups.add(
      data.group('tavern-preset-sampling', l10n.tavernPresetSampling, [
        _numberRows(
          data,
          ticket,
          'tavern-preset-top-p',
          l10n.tavernTopP,
          _number(raw['top_p'], 1),
          tavernTopPs,
          tavernTopPRange.min,
          tavernTopPRange.max,
          false,
          null,
          (value) => value.toDouble(),
        ),
        for (final preset in tavernTopPs)
          _presetToggle(
            data,
            'tavern-preset-top-p-preset-$preset',
            tavernNumberText(preset),
            _number(raw['top_p'], 1) == preset,
            editable,
            () => _setNumber(ticket, 'top_p', preset, (value) => value.toDouble()),
          ),
        _numberRows(
          data,
          ticket,
          'tavern-preset-presence',
          l10n.tavernPresencePenalty,
          _number(raw['presence_penalty'], 0),
          tavernPenalties,
          tavernPenaltyRange.min,
          tavernPenaltyRange.max,
          false,
          null,
          (value) => value.toDouble(),
        ),
        for (final preset in tavernPenalties)
          _presetToggle(
            data,
            'tavern-preset-presence-preset-$preset',
            tavernNumberText(preset),
            _number(raw['presence_penalty'], 0) == preset,
            editable,
            () => _setNumber(ticket, 'presence_penalty', preset, (value) => value.toDouble()),
          ),
        _numberRows(
          data,
          ticket,
          'tavern-preset-frequency',
          l10n.tavernFrequencyPenalty,
          _number(raw['frequency_penalty'], 0),
          tavernPenalties,
          tavernPenaltyRange.min,
          tavernPenaltyRange.max,
          false,
          null,
          (value) => value.toDouble(),
        ),
        for (final preset in tavernPenalties)
          _presetToggle(
            data,
            'tavern-preset-frequency-preset-$preset',
            tavernNumberText(preset),
            _number(raw['frequency_penalty'], 0) == preset,
            editable,
            () => _setNumber(ticket, 'frequency_penalty', preset, (value) => value.toDouble()),
          ),
      ]),
    );

    return NativeSettingsPage(
      title: preset.name,
      data: data,
      groups: groups,
      scope: (ticket, prompts, prefill, prefillText, _error, _writeBusy),
      targetRow: _error == null ? null : 'tavern-preset-error',
      onCancel: () => Navigator.of(context).maybePop(),
    );
  }
}

num _number(Object? value, num fallback) => switch (value) {
  final num n when n.isFinite => n,
  final String s => switch (num.tryParse(s)) {
    final n? when n.isFinite => n,
    _ => fallback,
  },
  _ => fallback,
};

String _previewLine(String text, String empty) {
  final preview = StringBuffer();
  var count = 0;
  for (final character in text.characters) {
    final value = count == 0 ? character.trimLeft() : character;
    if (value.isEmpty) continue;
    if (value.contains('\n')) break;
    if (count < 40) {
      preview.write(value);
      count++;
    } else if (value.trim().isNotEmpty) {
      return '$preview…';
    }
  }
  return count == 0 ? empty : preview.toString().trimRight();
}

String _promptDetail(L10n l10n, TavernPresetPrompt prompt) {
  final role = switch (prompt.role) {
    'user' => l10n.tavernPromptRoleUser,
    'assistant' => l10n.tavernPromptRoleAssistant,
    _ => l10n.tavernPromptRoleSystem,
  };
  return [
    if (!prompt.enabled) l10n.tavernPresetPromptOff,
    if (prompt.marker)
      l10n.tavernPresetMarker
    else ...[
      role,
      if (prompt.inChat) ...[
        l10n.tavernPromptInChat,
        '${l10n.tavernPromptDepth} ${prompt.depth}',
        '${l10n.tavernPromptOrder} ${prompt.order}',
      ] else
        l10n.tavernPromptRelative,
      if (prompt.forbidOverrides) l10n.tavernPromptForbid,
      _previewLine(prompt.content ?? '', l10n.tavernPresetPromptEmpty),
    ],
  ].join(' · ');
}

class _NativePromptSheet extends StatefulWidget {
  const _NativePromptSheet({required this.presetName, required this.lease});

  final String presetName;
  final _PromptLease lease;

  @override
  State<_NativePromptSheet> createState() => _NativePromptSheetState();
}

class _NativePromptSheetState extends State<_NativePromptSheet> {
  late String _content = widget.lease.prompt.content ?? '';
  late String _role = widget.lease.prompt.role;
  late bool _inChat = widget.lease.prompt.inChat;
  late int _depth = widget.lease.prompt.depth;
  late int _order = widget.lease.prompt.order;
  late bool _forbid = widget.lease.prompt.forbidOverrides;
  bool _saving = false;

  static const _maxDepth = 100;
  static const _maxOrder = 1000;

  bool get _editable => !_saving && widget.lease.editable();

  bool _leaseOwns() => widget.lease.owns();

  Future<void> _save(Map<String, Object?> patch) async {
    if (!_editable) return;
    setState(() => _saving = true);
    await widget.lease.save(patch);
    if (mounted) setState(() => _saving = false);
  }

  Future<void> _editContent() async {
    if (!_editable) return;
    final before = _content;
    final text = await Navigator.of(context)
        .push(TavernMessageEditPage.route(speaker: widget.presetName, text: _content, title: widget.lease.prompt.name));
    if (text == null || !mounted || !_editable || before != _content) return;
    setState(() => _content = text);
    await _save({'content': text});
  }

  void _setDepth(int depth) {
    if (!_editable) return;
    setState(() => _depth = depth);
    unawaited(_save({'injection_depth': depth}));
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final theme = Theme.of(context);
    final quiet = theme.textTheme.bodySmall?.copyWith(color: DshColors.of(context).textTertiary, height: 1.5);
    final editable = _editable;
    return SafeArea(
      top: false,
      child: SingleChildScrollView(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            SheetTitleBar(widget.lease.prompt.name),
            SheetGroup(
              margin: const EdgeInsets.fromLTRB(kSheetGutter, 0, kSheetGutter, 8),
              children: [
                SettingsTile(
                  key: const ValueKey('tavern-prompt-content'),
                  title: l10n.tavernPromptContent,
                  subtitle: _previewLine(_content, l10n.tavernPresetPromptEmpty),
                  onTap: editable ? () => unawaited(_editContent()) : null,
                ),
                SettingsSegmentTile<String>(
                  key: const ValueKey('tavern-prompt-role'),
                  title: l10n.tavernPromptRole,
                  segments: [
                    PillSegment('system', l10n.tavernPromptRoleSystem),
                    PillSegment('user', l10n.tavernPromptRoleUser),
                    PillSegment('assistant', l10n.tavernPromptRoleAssistant),
                  ],
                  selected: _role,
                  onChanged: editable
                      ? (role) {
                          setState(() => _role = role);
                          unawaited(_save({'role': role}));
                        }
                      : null,
                ),
                SettingsSegmentTile<bool>(
                  key: const ValueKey('tavern-prompt-position'),
                  title: l10n.tavernPromptPosition,
                  segments: [PillSegment(false, l10n.tavernPromptRelative), PillSegment(true, l10n.tavernPromptInChat)],
                  selected: _inChat,
                  onChanged: editable
                      ? (inChat) {
                          setState(() => _inChat = inChat);
                          unawaited(
                            _save({'injection_position': inChat ? 1 : 0, if (inChat) 'injection_depth': _depth}),
                          );
                        }
                      : null,
                ),
                if (_inChat) ...[
                  SettingsTile(
                    key: const ValueKey('tavern-prompt-depth'),
                    title: l10n.tavernPromptDepth,
                    value: TavernStepper(
                      keyName: 'tavern-prompt-depth',
                      value: _depth,
                      max: _maxDepth,
                      onChanged: _setDepth,
                    ),
                    chevron: false,
                  ),
                  SettingsTile(
                    key: const ValueKey('tavern-prompt-order'),
                    title: l10n.tavernPromptOrder,
                    value: TavernStepper(
                      keyName: 'tavern-prompt-order',
                      value: _order,
                      max: _maxOrder,
                      onChanged: (order) {
                        if (!_editable) return;
                        setState(() => _order = order);
                        unawaited(_save({'injection_order': order}));
                      },
                    ),
                    chevron: false,
                  ),
                ],
                if (tavernOverridablePrompts.contains(widget.lease.prompt.id))
                  SettingsSwitchTile(
                    key: const ValueKey('tavern-prompt-forbid'),
                    title: l10n.tavernPromptForbid,
                    subtitle: widget.lease.prompt.id == 'main'
                        ? l10n.tavernPromptForbidMain
                        : l10n.tavernPromptForbidJailbreak,
                    value: _forbid,
                    onChanged: editable
                        ? (forbid) {
                            setState(() => _forbid = forbid);
                            unawaited(_save({'forbid_overrides': forbid}));
                          }
                        : null,
                  ),
              ],
            ),
            Padding(
              padding: const EdgeInsets.fromLTRB(SheetTitleBar.inset + 12, 0, SheetTitleBar.inset + 12, 16),
              child: Text(
                _inChat
                    ? '${l10n.tavernPromptDepthNote(_depth)}${l10n.tavernPromptOrderNote}'
                    : l10n.tavernPromptRelativeNote,
                key: const ValueKey('tavern-prompt-note'),
                style: quiet,
              ),
            ),
          ],
        ),
      ),
    );
  }
}

class _NativeOrderSheet extends StatefulWidget {
  const _NativeOrderSheet({required this.lease});

  final _OrderLease lease;

  @override
  State<_NativeOrderSheet> createState() => _NativeOrderSheetState();
}

class _NativeOrderSheetState extends State<_NativeOrderSheet> {
  late final List<TavernPresetPrompt> _rows = [...widget.lease.prompts];
  bool _saving = false;

  bool _leaseOwns() => widget.lease.owns();

  Future<void> _move(int from, int to) async {
    if (_saving || !_leaseOwns()) return;
    Feel.tick();
    setState(() {
      final moved = _rows.removeAt(from);
      _rows.insert(to.clamp(0, _rows.length), moved);
      _saving = true;
    });
    await widget.lease.move([for (final prompt in _rows) prompt.id]);
    if (mounted) setState(() => _saving = false);
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final scheme = Theme.of(context).colorScheme;
    final colors = DshColors.of(context);
    Widget row(TavernPresetPrompt prompt, int index) => ListPageRow(
      key: ValueKey('tavern-preset-order-${prompt.id}'),
      title: prompt.name,
      subtitle: !prompt.enabled
          ? l10n.tavernPresetPromptOff
          : prompt.marker
          ? l10n.tavernPresetMarker
          : null,
      trailing: ReorderableDragStartListener(
        index: index,
        child: Semantics(
          label: l10n.shellDragToReorder,
          child: SizedBox.square(dimension: 32, child: Icon(AppIcons.dragHandle, size: 20, color: colors.textTertiary)),
        ),
      ),
    );

    return SafeArea(
      top: false,
      child: ConstrainedBox(
        constraints: BoxConstraints(maxHeight: MediaQuery.sizeOf(context).height * 0.8),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            SheetTitleBar(l10n.tavernPresetOrder),
            Padding(
              padding: const EdgeInsets.fromLTRB(SheetTitleBar.inset + 12, 0, SheetTitleBar.inset + 12, 6),
              child: Text(
                l10n.tavernPresetOrderNote,
                style: Theme.of(context).textTheme.bodySmall?.copyWith(color: colors.textTertiary, height: 1.5),
              ),
            ),
            Flexible(
              child: Padding(
                padding: const EdgeInsets.fromLTRB(kSheetGutter, 6, kSheetGutter, 6),
                child: GlassSurface(
                  tier: GlassTier.card,
                  borderRadius: AppShape.radiusLg,
                  child: Material(
                    type: MaterialType.transparency,
                    clipBehavior: Clip.antiAlias,
                    shape: const RoundedSuperellipseBorder(borderRadius: AppShape.radiusLg),
                    child: ReorderableListView.builder(
                      key: const ValueKey('tavern-preset-order-list'),
                      shrinkWrap: true,
                      buildDefaultDragHandles: false,
                      padding: const EdgeInsets.symmetric(vertical: 4),
                      itemCount: _rows.length,
                      proxyDecorator: (child, _, animation) => AnimatedBuilder(
                        animation: animation,
                        builder: (context, child) => Material(
                          color: scheme.surface.withValues(alpha: 0.92),
                          elevation: 6 * animation.value,
                          shadowColor: Colors.black26,
                          shape: Squircle.border(AppShape.md),
                          clipBehavior: Clip.antiAlias,
                          child: child,
                        ),
                        child: child,
                      ),
                      onReorderStart: (_) => Feel.press(),
                      onReorderItem: _move,
                      itemBuilder: (context, i) => row(_rows[i], i),
                    ),
                  ),
                ),
              ),
            ),
            const SizedBox(height: 4),
          ],
        ),
      ),
    );
  }
}
