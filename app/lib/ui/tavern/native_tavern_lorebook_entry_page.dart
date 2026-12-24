// Android mirror of the world-book entry editor. Dart owns the complete draft,
// validation, writes, discard guard and every stale-result fence. Kotlin only
// renders stable settings rows. Long content stays in the original Flutter
// editor; its body is never copied into the native row model.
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
import '../../tavern/tavern_provider.dart';
import '../common/brief_notice.dart';
import '../common/discard_guard.dart';
import '../settings/native_settings_page.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'tavern_lorebook_page.dart';
import 'tavern_lorebook_test_page.dart';
import 'tavern_message_edit_page.dart';
import 'tavern_widgets.dart';

typedef _EntryRouteTicket = ({
  int generation,
  Route<dynamic>? route,
  HostRef host,
  HostConnection? connection,
  HostConnection? liveConnection,
  Object? client,
  Tavern tavern,
  TavernEntryHome home,
  TavernBookEntry? entry,
});

typedef _EntryTicket = ({
  _EntryRouteTicket route,
  int revision,
  String signature,
  bool saving,
  bool deleting,
  bool overlayOpen,
  int overlay,
  bool targetChanged,
});

class NativeTavernLorebookEntryPage extends ConsumerStatefulWidget {
  const NativeTavernLorebookEntryPage({super.key, required this.home, this.entry});

  final TavernEntryHome home;
  final TavernBookEntry? entry;

  @override
  ConsumerState<NativeTavernLorebookEntryPage> createState() => _NativeTavernLorebookEntryPageState();
}

class _NativeTavernLorebookEntryPageState extends ConsumerState<NativeTavernLorebookEntryPage> {
  late final _name = TextEditingController();
  late final _keys = TextEditingController();
  late final _secondary = TextEditingController();
  late final _content = TextEditingController();
  late final _order = TextEditingController();
  late final _edits = Listenable.merge([_name, _keys, _secondary, _content, _order]);
  late bool _constant;
  late bool _enabled;
  late int _position;
  late int _depth;
  late int _role;
  late int _logic;
  late int _chance;
  late bool? _case;
  late bool? _whole;
  late Map<String, Object?> _start;
  var _generation = 0;
  var _revision = 0;
  var _overlay = 0;
  var _routeCurrent = true;
  var _saving = false;
  var _deleting = false;
  var _overlayOpen = false;
  var _leaving = false;
  var _targetChanged = false;
  String? _error;
  Route<dynamic>? _route;
  final _overlayRoutes = <Route<dynamic>>{};

  Map<String, Object?> get _old => widget.entry?.entry ?? const {};

  Map<String, Object?> get _ext => switch (_old['extensions']) {
    final Map<String, Object?> ext => ext,
    _ => const {},
  };

  bool get _busy => _saving || _deleting || _overlayOpen;

  @override
  void initState() {
    super.initState();
    _loadDraft();
    // A -> B -> A retires A's first callbacks even when the same objects return.
    ref.listenManual(activeHostProvider, (_, _) => _retire());
    ref.listenManual(activeConnectionProvider, (_, _) => _retire());
    ref.listenManual(readListLiveConnectionProvider, (_, _) => _retire());
    ref.listenManual(tavernProvider, (_, _) => _retire());
  }

  void _loadDraft() {
    _name.text = _old['comment'] is String ? _old['comment'] as String : '';
    _keys.text = _strings(_old['keys']).join('，');
    _secondary.text = _strings(_old['secondary_keys']).join('，');
    _content.text = _old['content'] is String ? _old['content'] as String : '';
    _order.text = '${_old['insertion_order'] is num ? _old['insertion_order'] : 100}';
    _constant = _old['constant'] == true;
    _enabled = _old['enabled'] != false;
    _position = switch (_ext['position']) {
      final int p when p >= 0 && p <= 7 => p,
      _ => _old['position'] == 'after_char' ? 1 : 0,
    };
    _depth = _int(_ext['depth'], 4, max: 1000);
    _role = _int(_ext['role'], 0, max: 2);
    _logic = _int(_ext['selectiveLogic'], 0, max: 3);
    _chance = _ext['useProbability'] == false ? 100 : _int(_ext['probability'], 100, max: 100);
    _case = _ext['case_sensitive'] is bool ? _ext['case_sensitive'] as bool : null;
    _whole = _ext['match_whole_words'] is bool ? _ext['match_whole_words'] as bool : null;
    _start = _fields();
    _targetChanged = false;
    _error = null;
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    _route = ModalRoute.of(context);
    final current = ModalRoute.isCurrentOf(context) != false;
    if (!_routeCurrent && current && !_overlayOpen) _revision++;
    _routeCurrent = current;
  }

  @override
  void didUpdateWidget(NativeTavernLorebookEntryPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    final targetChanged =
        oldWidget.entry?.index != widget.entry?.index ||
        (oldWidget.entry == null) != (widget.entry == null) ||
        (oldWidget.entry != null &&
            widget.entry != null &&
            jsonEncode(oldWidget.entry!.entry) != jsonEncode(widget.entry!.entry));
    if (!identical(oldWidget.home, widget.home) || targetChanged) {
      _generation++;
      _revision++;
      _saving = false;
      _deleting = false;
      _overlayOpen = false;
      _leaving = false;
      _loadDraft();
      _closeOverlays(popup: true);
    }
  }

  @override
  void dispose() {
    _generation++;
    _revision++;
    _overlay++;
    for (final controller in [_name, _keys, _secondary, _content, _order]) {
      controller.dispose();
    }
    super.dispose();
  }

  void _retire() {
    if (!mounted) return;
    setState(() {
      _generation++;
      _revision++;
      _saving = false;
      _deleting = false;
      _overlayOpen = false;
      _error = null;
    });
    _closeOverlays(popup: true);
  }

  void _retireTarget() {
    if (!mounted) return;
    setState(() {
      _generation++;
      _revision++;
      _saving = false;
      _deleting = false;
      _overlayOpen = false;
      _targetChanged = true;
      _error = null;
    });
    _closeOverlays(popup: true);
  }

  void _closeOverlays({bool popup = false}) {
    final route = _route;
    if (route == null || (_overlayRoutes.isEmpty && !popup)) return;
    final navigator = Navigator.of(context, rootNavigator: true);
    final remaining = {..._overlayRoutes};
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted || !navigator.mounted || !route.isActive) return;
      navigator.popUntil((candidate) {
        if (candidate == route) return true;
        if (remaining.remove(candidate)) return false;
        return true;
      });
    });
  }

  static int _int(Object? value, int fallback, {required int max}) => switch (value) {
    final num n when n.isFinite && n >= 0 && n <= max => n.round(),
    _ => fallback,
  };

  static List<String> _strings(Object? value) => [
    if (value is List)
      for (final item in value)
        if (item is String && item.isNotEmpty) item,
  ];

  static List<String> _split(String text) => [
    for (final part in text.split(RegExp(r'[,，、\n]')))
      if (part.trim().isNotEmpty) part.trim(),
  ];

  Map<String, Object?> _fields() {
    final secondary = _split(_secondary.text);
    return {
      'comment': _name.text.trim(),
      'keys': _split(_keys.text),
      'secondary_keys': secondary,
      'selective': secondary.isNotEmpty,
      'content': _content.text,
      'constant': _constant,
      'enabled': _enabled,
      'position': _position == 0 ? 'before_char' : 'after_char',
      'insertion_order': int.tryParse(_order.text.trim()) ?? 100,
      'extensions': <String, Object?>{
        'position': _position,
        'depth': _depth,
        'role': _role,
        'selectiveLogic': _logic,
        'useProbability': true,
        'probability': _chance,
        'case_sensitive': _case,
        'match_whole_words': _whole,
      },
    };
  }

  Map<String, Object?> _changes() {
    final now = _fields();
    final ext = now['extensions']! as Map<String, Object?>;
    final was = _start['extensions']! as Map<String, Object?>;
    final extChanges = {
      for (final MapEntry(:key, :value) in ext.entries)
        if ('$value' != '${was[key]}') key: value,
    };
    if (extChanges.containsKey('probability')) extChanges['useProbability'] = true;
    return {
      for (final MapEntry(:key, :value) in now.entries)
        if (key != 'extensions' && '$value' != '${_start[key]}') key: value,
      if (extChanges.isNotEmpty) 'extensions': extChanges,
    };
  }

  /// An update must not silently accept a document that changed while its RPC
  /// was in flight. Engine-added ids and the fields in this patch are allowed;
  /// every other stored field must still be the snapshot the form opened.
  bool _keptUntouched(TavernBookEntry current, Map<String, Object?> changes) {
    final before = _old;
    final beforeExt = before['extensions'];
    final currentExt = current.entry['extensions'];
    final changedExt = changes['extensions'];
    for (final MapEntry(:key, :value) in before.entries) {
      if (key == 'id' || key == 'extensions' || changes.containsKey(key)) continue;
      if (jsonEncode(current.entry[key]) != jsonEncode(value)) return false;
    }
    if (beforeExt is Map<String, Object?>) {
      final patch = changedExt is Map<String, Object?> ? changedExt : const <String, Object?>{};
      final after = currentExt is Map<String, Object?> ? currentExt : const <String, Object?>{};
      for (final MapEntry(:key, :value) in beforeExt.entries) {
        if (patch.containsKey(key)) continue;
        if (jsonEncode(after[key]) != jsonEncode(value)) return false;
      }
    }
    return true;
  }

  String _signature() => jsonEncode([
    _name.text,
    _keys.text,
    _secondary.text,
    _content.text,
    _order.text,
    _constant,
    _enabled,
    _position,
    _depth,
    _role,
    _logic,
    _chance,
    _case,
    _whole,
  ]);

  _EntryRouteTicket _routeTicket() => (
    generation: _generation,
    route: _route,
    host: ref.read(activeHostProvider),
    connection: ref.read(activeConnectionProvider).value,
    liveConnection: ref.read(readListLiveConnectionProvider),
    client: ref.read(activeConnectionProvider).value?.client ?? ref.read(readListLiveConnectionProvider)?.client,
    tavern: ref.read(tavernProvider),
    home: widget.home,
    entry: widget.entry,
  );

  _EntryTicket _ticket() => (
    route: _routeTicket(),
    revision: _revision,
    signature: _signature(),
    saving: _saving,
    deleting: _deleting,
    overlayOpen: _overlayOpen,
    overlay: _overlay,
    targetChanged: _targetChanged,
  );

  bool _baseOwns(_EntryRouteTicket ticket) {
    final connection = ref.read(activeConnectionProvider).value;
    final live = ref.read(readListLiveConnectionProvider);
    final entry = widget.entry;
    return mounted &&
        ticket.generation == _generation &&
        identical(ticket.home, widget.home) &&
        identical(ticket.route, _route) &&
        identical(_route, ModalRoute.of(context)) &&
        ticket.route?.isActive == true &&
        ticket.host == ref.read(activeHostProvider) &&
        identical(ticket.connection, connection) &&
        identical(ticket.liveConnection, live) &&
        identical(ticket.client, connection?.client ?? live?.client) &&
        identical(ticket.tavern, ref.read(tavernProvider)) &&
        ((entry == null && ticket.entry == null) ||
            (entry != null && ticket.entry != null && sameTavernBookEntry(entry, ticket.entry!)));
  }

  bool _targetOwns(_EntryTicket ticket) {
    if (!_baseOwns(ticket.route) || ticket.targetChanged || _targetChanged) return false;
    final entry = ticket.route.entry;
    if (entry == null) return true;
    return sameTavernBookEntry(widget.home.currentEntry(ref, entry), entry);
  }

  bool _rowOwns(_EntryTicket ticket) =>
      _baseOwns(ticket.route) &&
      _route?.isCurrent == true &&
      ticket.revision == _revision &&
      ticket.signature == _signature() &&
      ticket.overlay == _overlay &&
      ticket.overlay == 0 &&
      !ticket.saving &&
      !ticket.deleting &&
      !ticket.overlayOpen &&
      !_saving &&
      !_deleting &&
      !_overlayOpen &&
      _targetOwns(ticket);

  bool _operationOwns(_EntryTicket ticket) =>
      _baseOwns(ticket.route) &&
      ticket.revision == _revision &&
      ticket.signature == _signature() &&
      ticket.overlay == _overlay &&
      ticket.saving == _saving &&
      ticket.deleting == _deleting &&
      ticket.overlayOpen == _overlayOpen &&
      ticket.targetChanged == _targetChanged;

  bool _resultOwns(_EntryTicket ticket, int overlay) =>
      _baseOwns(ticket.route) &&
      _route?.isCurrent == true &&
      ticket.revision == _revision &&
      ticket.signature == _signature() &&
      overlay == _overlay &&
      _overlayOpen &&
      !_saving &&
      !_deleting &&
      !_targetChanged &&
      _targetOwns(ticket);

  int _beginOverlay() {
    setState(() {
      _overlayOpen = true;
      _overlay++;
      _revision++;
    });
    return _overlay;
  }

  void _endOverlay(int overlay) {
    if (!mounted || overlay != _overlay) return;
    setState(() {
      _overlayOpen = false;
      _overlay--;
      _revision++;
    });
  }

  void _edit(_EntryTicket ticket, void Function() change) {
    if (!_rowOwns(ticket)) return;
    setState(() {
      change();
      _revision++;
      if (_error != null) _error = null;
    });
  }

  void _text(_EntryTicket ticket, TextEditingController controller, String value) {
    if (!_rowOwns(ticket)) return;
    _edit(ticket, () {
      controller.value = TextEditingValue(
        text: value,
        selection: TextSelection.collapsed(offset: value.length),
      );
    });
  }

  void _number(_EntryTicket ticket, String field, num value) {
    if (!_rowOwns(ticket) || value is! int) return;
    _edit(ticket, () {
      switch (field) {
        case 'depth':
          _depth = value.toInt().clamp(0, 100).toInt();
        case 'chance':
          _chance = value.toInt().clamp(0, 100).toInt();
      }
    });
  }

  String _positionName(int position, L10n l10n) => switch (position) {
    0 => l10n.tavernLorebookBeforeChar,
    1 => l10n.tavernLorebookAfterChar,
    2 => l10n.tavernLorePosAnTop,
    3 => l10n.tavernLorePosAnBottom,
    4 => l10n.tavernLorePosDepth,
    5 => l10n.tavernLorePosExampleTop,
    6 => l10n.tavernLorePosExampleBottom,
    _ => l10n.tavernLorePosOutlet,
  };

  Future<void> _editContent(_EntryTicket ticket) async {
    if (!_rowOwns(ticket)) return;
    final before = _content.text;
    final overlay = _beginOverlay();
    final session = _ticket();
    final route = TavernMessageEditPage.route(
      speaker: tavernBookEntryTitle(_old),
      text: before,
      title: context.l10n.tavernLorebookFieldContent,
    );
    _overlayRoutes.add(route);
    try {
      final edited = await Navigator.of(context).push(route);
      if (!mounted) return;
      if (edited == null || overlay != _overlay || !_resultOwns(session, overlay) || before != _content.text) return;
      _endOverlay(overlay);
      _edit(_ticket(), () => _content.text = edited);
    } finally {
      _overlayRoutes.remove(route);
      _endOverlay(overlay);
    }
  }

  Future<void> _test(_EntryTicket ticket) async {
    if (!_rowOwns(ticket) || widget.home is! TavernCardBookHome) return;
    final overlay = _beginOverlay();
    final route = TavernLorebookTestPage.route((widget.home as TavernCardBookHome).characterId);
    _overlayRoutes.add(route);
    try {
      await Navigator.of(context).push(route);
    } finally {
      _overlayRoutes.remove(route);
      _endOverlay(overlay);
    }
  }

  Future<void> _save(_EntryTicket ticket) async {
    if (_busy || !_rowOwns(ticket)) return;
    final navigator = Navigator.of(context);
    final l10n = context.l10n;
    final changes = _changes();
    final entry = widget.entry;
    if (entry != null && changes.isEmpty) {
      _leaving = true;
      navigator.pop();
      return;
    }
    setState(() {
      _saving = true;
      _error = null;
    });
    final operation = _ticket();
    try {
      if (entry == null) {
        await widget.home.add(operation.route.tavern, _fields());
      } else {
        await widget.home.update(operation.route.tavern, entry.index, changes);
      }
      if (!mounted || !_operationOwns(operation) || !_saving || _route?.isCurrent != true) return;
      if (entry != null) {
        final current = widget.home.currentEntry(ref, entry);
        if (current.index != entry.index ||
            (entry.entry['id'] != null && current.entry['id'] != entry.entry['id']) ||
            !_keptUntouched(current, changes)) {
          _retireTarget();
          return;
        }
      }
      widget.home.refresh(ref);
      _leaving = true;
      navigator.pop();
    } on Object catch (e) {
      if (!mounted || !_operationOwns(operation) || !_saving) return;
      setState(() {
        _error = e is ArgumentError || e is TavernImportError ? '${l10n.commonSaveFailed}：$e' : l10n.commonSaveFailed;
      });
    } finally {
      if (mounted && _operationOwns(operation) && _saving) setState(() => _saving = false);
    }
  }

  Future<void> _delete(_EntryTicket ticket) async {
    final entry = widget.entry;
    if (entry == null || _busy || !_rowOwns(ticket)) return;
    final l10n = context.l10n;
    final navigator = Navigator.of(context);
    final messenger = ScaffoldMessenger.maybeOf(context);
    final overlay = _beginOverlay();
    final before = _ticket();
    try {
      final ok = await confirmTavernDelete(
        context,
        title: l10n.tavernLorebookEntryDeleteTitle(tavernBookEntryTitle(entry.entry)),
        message: l10n.tavernLorebookEntryDeleteMessage,
      );
      if (!mounted) return;
      if (ok != true || overlay != _overlay || !_resultOwns(before, overlay)) return;
      _endOverlay(overlay);
      Feel.thud();
      setState(() => _deleting = true);
      final operation = _ticket();
      try {
        await widget.home.delete(operation.route.tavern, entry.index);
        if (!mounted || !_operationOwns(operation) || !_deleting || _route?.isCurrent != true) return;
        widget.home.refresh(ref);
        _leaving = true;
        navigator.pop();
      } on Object {
        if (mounted && _operationOwns(operation) && _deleting) messenger?.showBriefNotice(l10n.commonSaveFailed);
      } finally {
        if (mounted && _operationOwns(operation) && _deleting) setState(() => _deleting = false);
      }
    } finally {
      _endOverlay(overlay);
    }
  }

  void _cancel() {
    if (!mounted) return;
    Navigator.of(context).maybePop();
  }

  NativeRow _draft(
    NativeSettingsData data,
    _EntryTicket ticket,
    String id,
    String title,
    TextEditingController controller,
    String? helper, {
    bool number = false,
  }) {
    final editable = _rowOwns(ticket);
    if (editable) {
      data.actions[id] = (value) {
        if (value is String) _text(ticket, controller, value);
      };
    }
    return {
      'id': id,
      'kind': 'draft',
      'title': title,
      'value': controller.text,
      'enabled': editable,
      'detail': ?helper,
      if (number) 'integer': true,
    };
  }

  List<NativeRow> _radios<T>(
    NativeSettingsData data,
    _EntryTicket ticket,
    String role,
    String title,
    List<(T, String)> options,
    T selected,
  ) {
    final editable = _rowOwns(ticket);
    return [
      for (final (index, option) in options.indexed)
        {
          'id': '$role-$index',
          'kind': 'radio',
          'title': option.$2,
          'detail': title,
          'value': selected == option.$1,
          'enabled': editable,
        },
    ];
  }

  void _bindRadios<T>(
    NativeSettingsData data,
    _EntryTicket ticket,
    String role,
    List<(T, String)> options,
    void Function(T) pick,
  ) {
    if (!_rowOwns(ticket)) return;
    for (final (index, option) in options.indexed) {
      data.actions['$role-$index'] = (next) {
        if (next == true) _edit(ticket, () => pick(option.$1));
      };
    }
  }

  NativeRow _numberRow(NativeSettingsData data, _EntryTicket ticket, String id, String title, int value, int max) {
    if (_rowOwns(ticket)) {
      data.actions[id] = (next) {
        final value = switch (next) {
          final String text => int.tryParse(text.trim()),
          final num number => number.toInt(),
          _ => null,
        };
        if (value != null && value >= 0 && value <= max) {
          _number(ticket, id.endsWith('depth') ? 'depth' : 'chance', value);
        }
      };
    }
    return {
      'id': id,
      'kind': 'number',
      'title': title,
      'detail': '',
      'value': '$value',
      'min': 0,
      'max': max,
      'integer': true,
      'enabled': _rowOwns(ticket),
      'saveLabel': data.l10n.commonSave,
      'resetLabel': data.l10n.engineFieldRestoreDefault,
      'cancelLabel': data.l10n.commonCancel,
    };
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    ref.watch(activeHostProvider);
    ref.watch(activeConnectionProvider);
    ref.watch(readListLiveConnectionProvider);
    ref.watch(tavernProvider);
    if (widget.home is TavernCardBookHome) {
      ref.watch(tavernCardBookProvider((widget.home as TavernCardBookHome).characterId));
    }
    final ticket = _ticket();
    final targetOwns = _targetOwns(ticket);
    if (widget.entry != null && !targetOwns && !_targetChanged && !_saving && !_deleting) {
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (mounted && !_targetChanged && !_saving && !_deleting && !_targetOwns(ticket)) {
          _retireTarget();
        }
      });
    }
    final editable = _rowOwns(ticket);
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];
    final danger = DshColors.of(context).danger.toARGB32();

    final positions = <(int, String)>[
      (0, _positionName(0, l10n)),
      (1, _positionName(1, l10n)),
      (4, _positionName(4, l10n)),
      if (!const [0, 1, 4].contains(_position)) (_position, _positionName(_position, l10n)),
    ];
    _bindRadios(data, ticket, 'tavern-entry-position', positions, (value) => _position = value);
    final roles = <(int, String)>[
      (0, l10n.tavernPromptRoleSystem),
      (1, l10n.tavernPromptRoleUser),
      (2, l10n.tavernPromptRoleAssistant),
    ];
    _bindRadios(data, ticket, 'tavern-entry-role', roles, (value) => _role = value);
    final logic = <(int, String)>[
      (0, l10n.tavernLoreLogicAndAny),
      (3, l10n.tavernLoreLogicAndAll),
      (2, l10n.tavernLoreLogicNotAny),
      (1, l10n.tavernLoreLogicNotAll),
    ];
    _bindRadios(data, ticket, 'tavern-entry-logic', logic, (value) => _logic = value);
    final cases = <(bool?, String)>[
      (null, l10n.tavernLoreDefault),
      (true, l10n.tavernLoreYes),
      (false, l10n.tavernLoreNo),
    ];
    _bindRadios(data, ticket, 'tavern-entry-case', cases, (value) => _case = value);
    final whole = <(bool?, String)>[
      (null, l10n.tavernLoreDefault),
      (true, l10n.tavernLoreYes),
      (false, l10n.tavernLoreNo),
    ];
    _bindRadios(data, ticket, 'tavern-entry-whole', whole, (value) => _whole = value);

    if (_targetChanged) {
      groups.add(
        data.group('tavern-entry-target', '', [
          {
            ...data.info('tavern-entry-target-changed', l10n.commonSaveFailed, l10n.tavernLorebookNone),
            'detailColor': danger,
          },
        ]),
      );
    }
    if (_error case final error?) {
      groups.add(
        data.group('tavern-entry-error', '', [
          {...data.info('tavern-entry-error-row', l10n.commonSaveFailed, error), 'detailColor': danger},
        ]),
      );
    }

    groups.add(
      data.group('tavern-entry-common', l10n.tavernLoreCommon, [
        _draft(
          data,
          ticket,
          'tavern-entry-name',
          l10n.tavernLorebookFieldName,
          _name,
          l10n.tavernLorebookFieldNameHelp,
        ),
        _draft(
          data,
          ticket,
          'tavern-entry-keys',
          l10n.tavernLorebookFieldKeys,
          _keys,
          l10n.tavernLorebookFieldKeysHelp,
        ),
        {
          ...data.link(
            'tavern-entry-content',
            l10n.tavernLorebookFieldContent,
            editable ? () => unawaited(_editContent(ticket)) : null,
            detail: _preview(_content.text),
          ),
          'icon': AppIcons.edit.codePoint,
        },
      ]),
    );
    groups.add(
      data.group('tavern-entry-switches', '', [
        data.switchRow(
          'tavern-entry-enabled',
          l10n.tavernLorebookFieldEnabled,
          '',
          _enabled,
          editable ? (on) async => _edit(ticket, () => _enabled = on) : null,
        ),
        data.switchRow(
          'tavern-entry-constant',
          l10n.tavernLorebookConstant,
          l10n.tavernLorebookFieldConstantSubtitle,
          _constant,
          editable ? (on) async => _edit(ticket, () => _constant = on) : null,
        ),
      ]),
    );
    groups.add(
      data.group(
        'tavern-entry-position-group',
        l10n.tavernLorebookFieldPosition,
        _radios(data, ticket, 'tavern-entry-position', l10n.tavernLorebookFieldPosition, positions, _position),
      ),
    );
    if (_position == 4) {
      groups.add(
        data.group('tavern-entry-depth-group', '', [
          _numberRow(data, ticket, 'tavern-entry-depth', l10n.tavernPromptDepth, _depth, 100),
          ..._radios(data, ticket, 'tavern-entry-role', l10n.tavernPromptRole, roles, _role),
        ]),
      );
    }
    groups.add(
      data.group('tavern-entry-more', l10n.tavernLoreMore, [
        _draft(
          data,
          ticket,
          'tavern-entry-secondary',
          l10n.tavernLorebookFieldSecondary,
          _secondary,
          l10n.tavernLorebookFieldSecondaryHelp,
        ),
        ..._radios(data, ticket, 'tavern-entry-logic', l10n.tavernLoreLogic, logic, _logic),
        _draft(
          data,
          ticket,
          'tavern-entry-order',
          l10n.tavernLorebookFieldOrder,
          _order,
          l10n.tavernLorebookFieldOrderHelp,
          number: true,
        ),
        _numberRow(data, ticket, 'tavern-entry-chance', l10n.tavernLoreProbability, _chance, 100),
        ..._radios(data, ticket, 'tavern-entry-case', l10n.tavernLoreCase, cases, _case),
        ..._radios(data, ticket, 'tavern-entry-whole', l10n.tavernLoreWhole, whole, _whole),
      ]),
    );
    groups.add(
      data.group('tavern-entry-actions', '', [
        {
          ...data.link(
            'tavern-entry-save',
            _saving ? l10n.commonInProgress : l10n.commonSave,
            editable ? () => unawaited(_save(ticket)) : null,
            detail: _saving || _deleting ? l10n.commonInProgress : null,
          ),
          'icon': AppIcons.done.codePoint,
        },
        data.link('tavern-entry-cancel', l10n.commonCancel, _cancel),
        if (widget.entry != null)
          {
            ...data.link(
              'tavern-entry-delete',
              l10n.tavernLorebookEntryDelete,
              editable ? () => unawaited(_delete(ticket)) : null,
            ),
            'icon': AppIcons.delete.codePoint,
            'tint': danger,
          },
        if (widget.home is TavernCardBookHome)
          data.link('tavern-entry-test', l10n.tavernLoreTest, editable ? () => unawaited(_test(ticket)) : null),
      ]),
    );

    return DiscardGuard(
      listenable: _edits,
      isDirty: () => !_leaving && _changes().isNotEmpty,
      child: NativeSettingsPage(
        title: widget.entry == null ? l10n.tavernLorebookEntryNew : l10n.tavernLorebookEntryEdit,
        data: data,
        groups: groups,
        scope: (ticket, targetOwns, _error),
        targetRow: _error == null ? null : 'tavern-entry-error-row',
        onCancel: _cancel,
      ),
    );
  }
}

String _preview(String text) {
  for (final line in text.split('\n')) {
    final value = line.trim();
    if (value.isEmpty) continue;
    final characters = value.characters;
    return characters.length <= 80 ? value : '${characters.take(80)}…';
  }
  return '';
}
