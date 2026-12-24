// Android mirror of 资源库 › 正则 › 编辑规则. Dart keeps the complete draft,
// change-only writes, diagnostics, discard guard, test route and every stale
// callback fence. Kotlin only renders stable settings rows; multiline text uses
// a Flutter dialog because the native draft row cannot express its line counts.
// A native failure never falls back to the old Flutter page.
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
import '../common/app_dialog.dart';
import '../common/brief_notice.dart';
import '../common/discard_guard.dart';
import '../settings/native_settings_page.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'tavern_regex_page.dart';
import 'tavern_regex_test_page.dart';

typedef _RegexEditRouteTicket = ({
  int generation,
  String scriptId,
  Map<String, Object?> raw,
  Route<dynamic>? route,
  HostRef host,
  HostConnection? connection,
  HostConnection? liveConnection,
  Object? client,
  Tavern tavern,
});

typedef _RegexEditTicket = ({
  _RegexEditRouteTicket route,
  int revision,
  int overlay,
  String signature,
  AsyncValue<List<TavernRegexScript>> scripts,
  List<TavernRegexScript>? list,
  TavernRegexScript? script,
});

class _RegexEditSave {
  _RegexEditSave(this.ticket, this.serial, this.changes, this.acceptedRaw);

  final _RegexEditTicket ticket;
  final int serial;
  final Map<String, Object?> changes;
  Map<String, Object?> acceptedRaw;
}

/// Which copy a rule changes, from ST's two flags: neither is the saved text
/// itself; markdownOnly only what is shown; promptOnly only what is sent.
enum _Phase { write, display, prompt, both }

/// The native Android regex editor. The public `TavernRegexEditPage` dispatches
/// here directly and deliberately has no Flutter-page fallback.
class NativeTavernRegexEditPage extends ConsumerStatefulWidget {
  const NativeTavernRegexEditPage({super.key, required this.script});

  final TavernRegexScript script;

  @override
  ConsumerState<NativeTavernRegexEditPage> createState() => _NativeTavernRegexEditPageState();
}

class _NativeTavernRegexEditPageState extends ConsumerState<NativeTavernRegexEditPage> {
  final _overlayRoutes = <Route<dynamic>>{};
  late TavernRegexScript _script = widget.script;
  late Map<String, Object?> _raw = widget.script.raw;

  static String _text(Object? value) => value is String ? value : '';
  static int? _depth(Object? value) => value is num && value.isFinite && value >= 0 ? value.round() : null;

  late final _name = TextEditingController(text: _text(_raw['scriptName']));
  late final _find = TextEditingController(text: _text(_raw['findRegex']));
  late final _replace = TextEditingController(text: _text(_raw['replaceString']));
  late final _trim = TextEditingController(
    text: [
      if (_raw['trimStrings'] case final List<Object?> list)
        for (final s in list)
          if (s is String) s,
    ].join('\n'),
  );
  late final _minDepth = TextEditingController(text: '${_depth(_raw['minDepth']) ?? ''}');
  late final _maxDepth = TextEditingController(text: '${_depth(_raw['maxDepth']) ?? ''}');
  late final _edits = Listenable.merge([_name, _find, _replace, _trim, _minDepth, _maxDepth]);

  late Set<int> _placement = {
    if (_raw['placement'] case final List<Object?> list)
      for (final p in list)
        if (p is num) p.round(),
  };
  late _Phase _phase = switch ((_raw['markdownOnly'] == true, _raw['promptOnly'] == true)) {
    (false, false) => _Phase.write,
    (true, false) => _Phase.display,
    (false, true) => _Phase.prompt,
    (true, true) => _Phase.both,
  };
  late int _substitute = switch (_raw['substituteRegex']) {
    final num n when n == 1 || n == 2 => n.round(),
    true => 1,
    _ => 0,
  };
  late bool _runOnEdit = _raw['runOnEdit'] == true;
  late bool _enabled = _script.enabled;

  late Map<String, Object?> _start = _fields();
  Route<dynamic>? _route;
  _RegexEditSave? _saveOperation;
  var _generation = 0;
  var _revision = 0;
  var _overlay = 0;
  var _saveSerial = 0;
  var _routeCurrent = true;
  var _skipRouteRetire = false;
  var _saving = false;
  var _leaving = false;
  String? _error;

  @override
  void initState() {
    super.initState();
    // A -> B -> A retires A's first callbacks even when the same objects return.
    ref.listenManual(activeHostProvider, (_, _) => _retire());
    ref.listenManual(activeConnectionProvider, (_, _) => _retire());
    ref.listenManual(readListLiveConnectionProvider, (_, _) => _retire());
    ref.listenManual(tavernProvider, (_, _) => _retire());
    ref.listenManual(tavernRegexProvider, _observeScripts);
  }

  void _observeScripts(AsyncValue<List<TavernRegexScript>>? previous, AsyncValue<List<TavernRegexScript>> next) {
    final before = previous?.value;
    final after = next.value;
    if (_leaving || identical(before, after)) return;
    // The first list read only supplies the snapshot this route was opened with.
    if (before == null && after != null) {
      final current = _scriptIn(after);
      if (current == null) {
        _retire();
      } else if (!identical(current, _script)) {
        _retire(replacement: current);
      }
      return;
    }
    final prior = _scriptIn(before);
    final current = _scriptIn(after);
    if (identical(prior, current)) return;
    final pending = _saveOperation;
    if (_saving && pending != null && current != null && _sameRaw(current.raw, pending.acceptedRaw)) return;
    // Any replacement of this script retires the old draft closures. A later
    // return to the original object is another replacement, not a resurrection.
    _retire(replacement: current);
  }

  TavernRegexScript? _scriptIn(List<TavernRegexScript>? scripts) =>
      scripts?.where((script) => script.id == _script.id).firstOrNull;

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    _route = ModalRoute.of(context);
    final current = ModalRoute.isCurrentOf(context) != false;
    if (!_routeCurrent && current && _overlay == 0) {
      final ownReturn = _skipRouteRetire;
      _skipRouteRetire = false;
      if (!ownReturn) _retire(notify: false);
    }
    _routeCurrent = current;
  }

  @override
  void didUpdateWidget(NativeTavernRegexEditPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (!identical(oldWidget.script, widget.script)) _retire(replacement: widget.script);
  }

  @override
  void dispose() {
    _generation++;
    _revision++;
    _overlay++;
    _saveSerial++;
    _saveOperation = null;
    for (final controller in [_name, _find, _replace, _trim, _minDepth, _maxDepth]) {
      controller.dispose();
    }
    super.dispose();
  }

  void _loadScript(TavernRegexScript script) {
    _script = script;
    _raw = script.raw;
    void set(TextEditingController controller, String value) => controller.value = TextEditingValue(
      text: value,
      selection: TextSelection.collapsed(offset: value.length),
    );

    set(_name, _text(_raw['scriptName']));
    set(_find, _text(_raw['findRegex']));
    set(_replace, _text(_raw['replaceString']));
    set(
      _trim,
      [
        if (_raw['trimStrings'] case final List<Object?> list)
          for (final s in list)
            if (s is String) s,
      ].join('\n'),
    );
    set(_minDepth, '${_depth(_raw['minDepth']) ?? ''}');
    set(_maxDepth, '${_depth(_raw['maxDepth']) ?? ''}');
    _placement = {
      if (_raw['placement'] case final List<Object?> list)
        for (final p in list)
          if (p is num) p.round(),
    };
    _phase = switch ((_raw['markdownOnly'] == true, _raw['promptOnly'] == true)) {
      (false, false) => _Phase.write,
      (true, false) => _Phase.display,
      (false, true) => _Phase.prompt,
      (true, true) => _Phase.both,
    };
    _substitute = switch (_raw['substituteRegex']) {
      final num n when n == 1 || n == 2 => n.round(),
      true => 1,
      _ => 0,
    };
    _runOnEdit = _raw['runOnEdit'] == true;
    _enabled = script.enabled;
    _start = _fields();
    _leaving = false;
  }

  void _retire({TavernRegexScript? replacement, bool notify = true}) {
    if (!mounted) return;
    final retire = () {
      _generation++;
      _revision++;
      _saveSerial++;
      _saveOperation = null;
      _saving = false;
      _error = null;
      if (replacement != null) _loadScript(replacement);
    };
    if (notify) {
      setState(retire);
    } else {
      retire();
    }
    _closeOverlays();
  }

  void _closeOverlays() {
    final route = _route;
    if (route == null || _overlayRoutes.isEmpty) return;
    final navigator = Navigator.of(context, rootNavigator: true);
    final remaining = {..._overlayRoutes};
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted || !navigator.mounted || !route.isActive) return;
      navigator.popUntil((candidate) {
        if (candidate == route) return true;
        // Pop only this page's retired dialogs/editors. A replacement route
        // above them is not ours to remove.
        return !remaining.remove(candidate);
      });
    });
  }

  _RegexEditRouteTicket _routeTicket() => (
    generation: _generation,
    scriptId: _script.id,
    raw: _script.raw,
    route: _route,
    host: ref.read(activeHostProvider),
    connection: ref.read(activeConnectionProvider).value,
    liveConnection: ref.read(readListLiveConnectionProvider),
    client: ref.read(activeConnectionProvider).value?.client ?? ref.read(readListLiveConnectionProvider)?.client,
    tavern: ref.read(tavernProvider),
  );

  _RegexEditTicket _ticket() {
    final scripts = ref.read(tavernRegexProvider);
    final current = _scriptIn(scripts.value);
    final pending = _saveOperation;
    final savedSnapshot = _saving && pending != null && current != null && _sameRaw(current.raw, pending.acceptedRaw);
    return (
      route: _routeTicket(),
      revision: _revision,
      overlay: _overlay,
      signature: _signature(),
      scripts: scripts,
      list: scripts.value,
      script: current != null && (_sameRaw(current.raw, _script.raw) || savedSnapshot) ? current : null,
    );
  }

  bool _baseOwns(_RegexEditRouteTicket ticket) {
    final connection = ref.read(activeConnectionProvider).value;
    final live = ref.read(readListLiveConnectionProvider);
    return mounted &&
        ticket.generation == _generation &&
        ticket.scriptId == _script.id &&
        _sameRaw(ticket.raw, _script.raw) &&
        identical(ticket.route, _route) &&
        identical(_route, ModalRoute.of(context)) &&
        ticket.route?.isActive == true &&
        ticket.host == ref.read(activeHostProvider) &&
        identical(ticket.connection, connection) &&
        identical(ticket.liveConnection, live) &&
        identical(ticket.client, connection?.client ?? live?.client) &&
        identical(ticket.tavern, ref.read(tavernProvider));
  }

  bool _dataOwns(_RegexEditTicket ticket) {
    final scripts = ref.read(tavernRegexProvider);
    final current = _scriptIn(scripts.value);
    return identical(ticket.scripts, scripts) &&
        identical(ticket.list, scripts.value) &&
        ticket.script != null &&
        current != null &&
        identical(current, ticket.script) &&
        _sameRaw(current.raw, ticket.route.raw);
  }

  bool _rowOwns(_RegexEditTicket ticket) =>
      _baseOwns(ticket.route) &&
      _route?.isCurrent == true &&
      ticket.revision == _revision &&
      ticket.overlay == _overlay &&
      ticket.overlay == 0 &&
      ticket.signature == _signature() &&
      !_saving &&
      _dataOwns(ticket);

  /// A returning dialog consumed its overlay token and revision, but must still
  /// own the same route, script snapshot and untouched draft.
  bool _resultOwns(_RegexEditTicket ticket) =>
      _baseOwns(ticket.route) && ticket.signature == _signature() && _dataOwns(ticket);

  bool _saveOwns(_RegexEditSave operation) {
    final ticket = operation.ticket;
    final current = _scriptIn(ref.read(tavernRegexProvider).value);
    return mounted &&
        _saving &&
        operation.serial == _saveSerial &&
        identical(_saveOperation, operation) &&
        _baseOwns(ticket.route) &&
        _route?.isCurrent == true &&
        ticket.revision == _revision &&
        ticket.signature == _signature() &&
        ticket.overlay == _overlay &&
        ticket.overlay == 0 &&
        current != null &&
        (_sameRaw(current.raw, ticket.route.raw) || _sameRaw(current.raw, operation.acceptedRaw));
  }

  int _beginOverlay() {
    _skipRouteRetire = false;
    setState(() {
      _overlay++;
      _revision++;
    });
    return _overlay;
  }

  void _endOverlay(int overlay) {
    if (!mounted || overlay != _overlay) return;
    setState(() {
      _overlay--;
      _revision++;
      if (_overlay == 0 && !_routeCurrent) {
        _skipRouteRetire = true;
        WidgetsBinding.instance.addPostFrameCallback((_) {
          if (mounted && _route?.isCurrent != true) _skipRouteRetire = false;
        });
      }
    });
  }

  /// The rule as the page now has it, in ST's field names.
  Map<String, Object?> _fields() => {
    'scriptName': _name.text.trim(),
    'findRegex': _find.text,
    'replaceString': _replace.text,
    'trimStrings': [
      for (final line in _trim.text.split('\n'))
        if (line.isNotEmpty) line,
    ],
    'placement': _placement.toList()..sort(),
    'markdownOnly': _phase == _Phase.display || _phase == _Phase.both,
    'promptOnly': _phase == _Phase.prompt || _phase == _Phase.both,
    'minDepth': int.tryParse(_minDepth.text.trim()),
    'maxDepth': int.tryParse(_maxDepth.text.trim()),
    'substituteRegex': _substitute,
    'runOnEdit': _runOnEdit,
    'disabled': !_enabled,
  };

  /// What changed since the page opened; only that is written.
  Map<String, Object?> _changes() {
    final now = _fields();
    return {
      for (final MapEntry(:key, :value) in now.entries)
        if ('$value' != '${_start[key]}') key: value,
    };
  }

  bool _dirty() => !_leaving && _changes().isNotEmpty;
  String _signature() => jsonEncode(_fields());

  void _edit(VoidCallback change) {
    if (!mounted || _saving) return;
    setState(() {
      change();
      _revision++;
      _error = null;
    });
  }

  void _setName(_RegexEditTicket ticket, String value) {
    if (!_rowOwns(ticket)) return;
    _edit(
      () => _name.value = TextEditingValue(
        text: value,
        selection: TextSelection.collapsed(offset: value.length),
      ),
    );
  }

  void _setDepth(_RegexEditTicket ticket, TextEditingController controller, String value) {
    if (!_rowOwns(ticket)) return;
    final digits = value.replaceAll(RegExp(r'[^0-9]'), '');
    _edit(
      () => controller.value = TextEditingValue(
        text: digits,
        selection: TextSelection.collapsed(offset: digits.length),
      ),
    );
  }

  void _setController(_RegexEditTicket ticket, TextEditingController controller, String value) {
    if (!_resultOwns(ticket) || _route?.isCurrent != true) return;
    _edit(
      () => controller.value = TextEditingValue(
        text: value,
        selection: TextSelection.collapsed(offset: value.length),
      ),
    );
  }

  void _setPlacement(_RegexEditTicket ticket, int place, bool selected) {
    if (!_rowOwns(ticket)) return;
    _edit(() => _placement = selected ? {..._placement, place} : ({..._placement}..remove(place)));
  }

  void _setPhase(_RegexEditTicket ticket, _Phase phase) {
    if (!_rowOwns(ticket) || _phase == phase) return;
    _edit(() => _phase = phase);
  }

  void _setSubstitute(_RegexEditTicket ticket, int substitute) {
    if (!_rowOwns(ticket) || _substitute == substitute) return;
    _edit(() => _substitute = substitute);
  }

  void _setRunOnEdit(_RegexEditTicket ticket, bool value) {
    if (!_rowOwns(ticket) || _runOnEdit == value) return;
    _edit(() => _runOnEdit = value);
  }

  void _setEnabled(_RegexEditTicket ticket, bool value) {
    if (!_rowOwns(ticket) || _enabled == value) return;
    _edit(() => _enabled = value);
  }

  Future<void> _editMultiline(
    _RegexEditTicket ticket,
    TextEditingController controller,
    String id,
    String title,
    int maxLines,
    int minLines,
  ) async {
    if (!_rowOwns(ticket)) return;
    final before = controller.text;
    final overlay = _beginOverlay();
    Route<dynamic>? dialogRoute;
    String? edited;
    try {
      edited = await showAppDialog<String>(
        context: context,
        onRouteChanged: (route, _) {
          dialogRoute = route;
          _overlayRoutes.add(route);
        },
        builder: (_) => _RegexTextDialog(id: id, title: title, initial: before, maxLines: maxLines, minLines: minLines),
      );
    } finally {
      if (dialogRoute != null) _overlayRoutes.remove(dialogRoute!);
      _endOverlay(overlay);
    }
    final value = edited;
    if (!mounted || value == null || overlay != _overlay) return;
    // The dialog's pop future can resume just before the route becomes current.
    // Accept only after that route transition, with every original fence intact.
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted ||
          overlay != _overlay ||
          _route?.isCurrent != true ||
          controller.text != before ||
          !_resultOwns(ticket)) {
        return;
      }
      _setController(ticket, controller, value);
    });
  }

  /// 试一下 with the rule as filled in, not as saved.
  Future<void> _openTest(_RegexEditTicket ticket) async {
    if (!_rowOwns(ticket)) return;
    final navigator = Navigator.of(context);
    final route = TavernRegexTestPage.route(
      TavernRegexScript(
        id: ticket.route.scriptId,
        sourceText: _script.sourceText,
        raw: {..._script.raw, ..._fields()},
        importedAt: _script.importedAt,
      ),
    );
    final overlay = _beginOverlay();
    _overlayRoutes.add(route);
    try {
      await navigator.push(route);
    } finally {
      _overlayRoutes.remove(route);
      _endOverlay(overlay);
    }
    if (!mounted || overlay != _overlay || _route?.isCurrent != true) return;
    if (!_baseOwns(ticket.route) || _scriptIn(ref.read(tavernRegexProvider).value) == null) _retire();
  }

  Future<void> _save(_RegexEditTicket ticket) async {
    if (_saving || !_rowOwns(ticket)) return;
    final changes = _changes();
    final navigator = Navigator.of(context);
    final messenger = ScaffoldMessenger.maybeOf(context);
    final l10n = context.l10n;
    if (changes.isEmpty) {
      _leaving = true;
      navigator.pop();
      return;
    }
    final container = ProviderScope.containerOf(context, listen: false);
    setState(() {
      _saving = true;
      _error = null;
      _revision++;
    });
    final operation = _RegexEditSave(_ticket(), ++_saveSerial, changes, {..._script.raw, ...changes});
    _saveOperation = operation;
    try {
      final saved = await operation.ticket.route.tavern.updateRegexScript(operation.ticket.route.scriptId, changes);
      operation.acceptedRaw = saved.raw;
      if (!_saveOwns(operation)) return;
      container.invalidate(tavernDisplayRulesProvider);
      if (!_saveOwns(operation)) return;
      if (!saved.compatible) messenger?.showBriefNotice(l10n.tavernRegexSavedIncompatible);
      _leaving = true;
      navigator.pop();
    } on TavernImportError {
      if (!_saveOwns(operation)) return;
      setState(() {
        _saving = false;
        _error = l10n.tavernRegexGone;
      });
    } on Object catch (e) {
      if (!_saveOwns(operation)) return;
      setState(() {
        _saving = false;
        _error = '${l10n.commonSaveFailed}：$e';
      });
    } finally {
      if (mounted && operation.serial == _saveSerial && identical(_saveOperation, operation)) {
        setState(() {
          _saving = false;
          _saveOperation = null;
        });
      }
    }
  }

  void _cancel() {
    if (!mounted || _route?.isCurrent != true) return;
    Navigator.of(context).maybePop();
  }

  NativeRow _draftRow(
    NativeSettingsData data,
    _RegexEditTicket ticket,
    String id,
    String title,
    TextEditingController controller,
    ValueChanged<String> changed, {
    String? hint,
    bool digits = false,
  }) {
    final enabled = _rowOwns(ticket);
    if (enabled) {
      data.actions[id] = (value) {
        if (value is String) changed(value);
      };
    }
    return {
      'id': id,
      'kind': 'draft',
      'title': title,
      'value': controller.text,
      'enabled': enabled,
      'hint': ?hint,
      if (digits) 'mono': true,
    };
  }

  NativeRow _multilineRow(
    NativeSettingsData data,
    _RegexEditTicket ticket,
    String id,
    String title,
    TextEditingController controller,
    int maxLines,
    int minLines,
  ) => {
    ...data.link(
      id,
      title,
      _rowOwns(ticket) ? () => unawaited(_editMultiline(ticket, controller, id, title, maxLines, minLines)) : null,
      detail: _preview(controller.text),
    ),
    'icon': AppIcons.edit.codePoint,
    'mono': true,
  };

  NativeRow _radio(
    NativeSettingsData data,
    _RegexEditTicket ticket,
    String id,
    String title,
    bool selected,
    VoidCallback pick,
  ) {
    final enabled = _rowOwns(ticket);
    if (enabled) {
      data.actions[id] = (value) async {
        if (value != true) return;
        Feel.tap();
        pick();
      };
    }
    return {'id': id, 'kind': 'radio', 'title': title, 'value': selected, 'enabled': enabled};
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    ref.watch(activeHostProvider);
    ref.watch(activeConnectionProvider);
    ref.watch(readListLiveConnectionProvider);
    ref.watch(tavernProvider);
    final scripts = ref.watch(tavernRegexProvider);
    final ticket = _ticket();
    final editable = _rowOwns(ticket);
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];
    final danger = DshColors.of(context).danger.toARGB32();
    final muted = Theme.of(context).colorScheme.outline.toARGB32();

    if (ticket.script == null) {
      final loading = scripts.isLoading && !scripts.hasError;
      groups.add(
        data.group('tavern-regex-edit-state', '', [
          {
            ...data.info(
              'tavern-regex-edit-unavailable',
              l10n.tavernRegexEdit,
              loading ? l10n.commonInProgress : l10n.tavernRegexGone,
            ),
            if (!loading) 'detailColor': danger,
          },
          data.link('tavern-regex-edit-cancel', l10n.commonCancel, _cancel),
        ]),
      );
      return DiscardGuard(
        listenable: _edits,
        isDirty: _dirty,
        child: NativeSettingsPage(
          title: l10n.tavernRegexEdit,
          data: data,
          groups: groups,
          scope: (ticket, _error, _saving, _leaving),
          onCancel: _cancel,
        ),
      );
    }

    final issues = [
      for (final (index, diagnostic) in _script.diagnostics.indexed)
        if (diagnostic.status == TavernRegexCompatibility.incompatible)
          ('tavern-regex-edit-diagnostic-$index', diagnostic.message, danger),
      if (_script.diagnostics.any((diagnostic) => diagnostic.status == TavernRegexCompatibility.deferred))
        ('tavern-regex-edit-diagnostic-deferred', l10n.tavernRegexDeferred, muted),
    ];
    if (issues.isNotEmpty) {
      groups.add(
        data.group('tavern-regex-edit-diagnostics', '', [
          for (final (id, message, color) in issues)
            {...data.info(id, message, ''), 'detailColor': color, 'tint': color},
        ]),
      );
    }

    groups.add(
      data.group(
        'tavern-regex-edit-fields',
        '',
        [
          _draftRow(
            data,
            ticket,
            'tavern-regex-edit-name',
            l10n.tavernRegexFieldName,
            _name,
            (value) => _setName(ticket, value),
          ),
          _multilineRow(data, ticket, 'tavern-regex-edit-find', l10n.tavernRegexTestFind, _find, 4, 1),
          _multilineRow(data, ticket, 'tavern-regex-edit-replace', l10n.tavernRegexTestReplace, _replace, 8, 2),
          _multilineRow(data, ticket, 'tavern-regex-edit-trim', l10n.tavernRegexFieldTrim, _trim, 6, 1),
        ],
        footer: [
          l10n.tavernRegexFieldFindHelp,
          l10n.tavernRegexFieldReplaceHelp,
          l10n.tavernRegexFieldTrimHelp,
        ].join('\n'),
      ),
    );

    groups.add(
      data.group('tavern-regex-edit-try-group', '', [
        {
          ...data.link(
            'tavern-regex-edit-try',
            l10n.tavernRegexTryDraft,
            editable ? () => unawaited(_openTest(ticket)) : null,
          ),
          'icon': AppIcons.play.codePoint,
        },
      ]),
    );

    const places = [
      (RegexPlacement.userInput, 'tavern-regex-edit-placement-user'),
      (RegexPlacement.aiOutput, 'tavern-regex-edit-placement-ai'),
      (RegexPlacement.slashCommand, 'tavern-regex-edit-placement-slash'),
      (RegexPlacement.worldInfo, 'tavern-regex-edit-placement-world'),
      (RegexPlacement.reasoning, 'tavern-regex-edit-placement-reasoning'),
    ];
    final placeLabels = [
      l10n.tavernRegexPlaceUser,
      l10n.tavernRegexPlaceAi,
      l10n.tavernRegexPlaceSlash,
      l10n.tavernRegexPlaceWorld,
      l10n.tavernRegexPlaceReasoning,
    ];
    groups.add(
      data.group('tavern-regex-edit-placement-group', l10n.tavernRegexPlacement, [
        for (var i = 0; i < places.length; i++)
          data.switchRow(
            places[i].$2,
            placeLabels[i],
            '',
            _placement.contains(places[i].$1),
            editable ? (selected) async => _setPlacement(ticket, places[i].$1, selected) : null,
          ),
      ]),
    );
    groups.add(
      data.group('tavern-regex-edit-phase-group', l10n.tavernRegexPhase, [
        for (final (phase, id, label) in [
          (_Phase.write, 'tavern-regex-edit-phase-write', l10n.tavernRegexPhaseWrite),
          (_Phase.display, 'tavern-regex-edit-phase-display', l10n.tavernRegexPhaseDisplay),
          (_Phase.prompt, 'tavern-regex-edit-phase-prompt', l10n.tavernRegexPhasePrompt),
          (_Phase.both, 'tavern-regex-edit-phase-both', l10n.tavernRegexPhaseBoth),
        ])
          _radio(data, ticket, id, label, _phase == phase, () => _setPhase(ticket, phase)),
      ], footer: l10n.tavernRegexPhaseNote),
    );

    groups.add(
      data.group('tavern-regex-edit-depth-group', '', [
        _draftRow(
          data,
          ticket,
          'tavern-regex-edit-min-depth',
          l10n.tavernRegexMinDepth,
          _minDepth,
          (value) => _setDepth(ticket, _minDepth, value),
          hint: l10n.tavernRegexDepthAny,
          digits: true,
        ),
        _draftRow(
          data,
          ticket,
          'tavern-regex-edit-max-depth',
          l10n.tavernRegexMaxDepth,
          _maxDepth,
          (value) => _setDepth(ticket, _maxDepth, value),
          hint: l10n.tavernRegexDepthAny,
          digits: true,
        ),
      ], footer: l10n.tavernRegexDepthHelp),
    );

    groups.add(
      data.group('tavern-regex-edit-substitute-group', l10n.tavernRegexSubstitute, [
        for (final (substitute, id, label) in [
          (0, 'tavern-regex-edit-substitute-none', l10n.tavernRegexSubstituteNone),
          (1, 'tavern-regex-edit-substitute-raw', l10n.tavernRegexSubstituteRaw),
          (2, 'tavern-regex-edit-substitute-escaped', l10n.tavernRegexSubstituteEscaped),
        ])
          _radio(data, ticket, id, label, _substitute == substitute, () => _setSubstitute(ticket, substitute)),
      ]),
    );
    groups.add(
      data.group('tavern-regex-edit-options', '', [
        data.switchRow(
          'tavern-regex-edit-run-on-edit',
          l10n.tavernRegexRunOnEdit,
          '',
          _runOnEdit,
          editable ? (value) async => _setRunOnEdit(ticket, value) : null,
        ),
        data.switchRow(
          'tavern-regex-edit-enabled',
          l10n.tavernRegexFieldEnabled,
          '',
          _enabled,
          editable ? (value) async => _setEnabled(ticket, value) : null,
        ),
      ]),
    );

    if (_error case final error?) {
      groups.add(
        data.group('tavern-regex-edit-error-group', '', [
          {...data.info('tavern-regex-edit-error', l10n.tavernRegexEdit, error), 'detailColor': danger},
        ]),
      );
    }

    groups.add(
      data.group('tavern-regex-edit-actions', '', [
        {
          ...data.link(
            'tavern-regex-edit-save',
            l10n.commonSave,
            editable ? () => unawaited(_save(ticket)) : null,
            detail: _saving ? l10n.commonInProgress : null,
          ),
          'icon': AppIcons.done.codePoint,
        },
        data.link('tavern-regex-edit-cancel', l10n.commonCancel, _cancel),
        if (_saving) data.info('tavern-regex-edit-busy', l10n.commonInProgress, ''),
      ]),
    );

    return DiscardGuard(
      listenable: _edits,
      isDirty: _dirty,
      child: NativeSettingsPage(
        title: l10n.tavernRegexEdit,
        data: data,
        groups: groups,
        scope: (ticket, _error, _saving, _leaving),
        targetRow: _error == null ? null : 'tavern-regex-edit-error',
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

/// [TavernRegexScript.raw] returns a fresh copy on every read, so snapshots are
/// compared by JSON value rather than identity or key order.
bool _sameRaw(Object? a, Object? b) {
  if (a is Map && b is Map) {
    if (a.length != b.length) return false;
    for (final MapEntry(:key, :value) in a.entries) {
      if (!b.containsKey(key) || !_sameRaw(value, b[key])) return false;
    }
    return true;
  }
  if (a is List && b is List) {
    if (a.length != b.length) return false;
    for (var i = 0; i < a.length; i++) {
      if (!_sameRaw(a[i], b[i])) return false;
    }
    return true;
  }
  return a == b;
}

/// Owns the temporary edit so Cancel really discards it. The committed draft
/// remains in the page's controller and is never trimmed until a save/try.
class _RegexTextDialog extends StatefulWidget {
  const _RegexTextDialog({
    required this.id,
    required this.title,
    required this.initial,
    required this.maxLines,
    required this.minLines,
  });

  final String id;
  final String title;
  final String initial;
  final int maxLines;
  final int minLines;

  @override
  State<_RegexTextDialog> createState() => _RegexTextDialogState();
}

class _RegexTextDialogState extends State<_RegexTextDialog> {
  late final _field = TextEditingController(text: widget.initial);

  @override
  void dispose() {
    _field.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    return AlertDialog(
      title: Text(widget.title),
      content: SizedBox(
        width: 560,
        child: TextField(
          key: ValueKey(widget.id),
          controller: _field,
          autofocus: true,
          minLines: widget.minLines,
          maxLines: widget.maxLines,
          keyboardType: TextInputType.multiline,
          style: theme.textTheme.bodyMedium?.copyWith(fontFamily: 'monospace', height: 1.5),
        ),
      ),
      actions: [
        TextButton(onPressed: () => Navigator.pop(context), child: Text(context.l10n.commonCancel)),
        FilledButton(
          key: ValueKey('${widget.id}-save'),
          onPressed: () => Navigator.pop(context, _field.text),
          child: Text(context.l10n.commonSave),
        ),
      ],
    );
  }
}
