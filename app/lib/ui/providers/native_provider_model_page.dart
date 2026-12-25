// Android mirror of ProviderModelPage. Dart keeps the complete model draft,
// validation, discard guard, save/pop contract and every stale-callback fence.
// Kotlin only renders settings rows under stable positional ids; model ids are
// display text and hints, never row ids or channel fields.
import 'dart:async';
import 'dart:convert';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/foundation.dart' show listEquals, setEquals;
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../../state/providers_state.dart';
import '../../state/read_list_identity.dart';
import '../chat/model_sheet.dart' show effortLabel;
import '../common/discard_guard.dart';
import '../settings/native_settings_page.dart';
import '../theme/semantic_colors.dart';
import 'provider_model_page.dart' show contextPresets, initialThinkingLevels, maxOutputPresets, offeredThinkingLevels;

typedef _ModelRouteTicket = ({
  int generation,
  HostRef host,
  HostConnection? connection,
  HostConnection? liveConnection,
  DshClient? client,
});

typedef _ModelTicket = ({
  _ModelRouteTicket route,
  ProviderModelSpec model,
  ModelDefaults defaults,
  Future<void> Function(ProviderModelSpec model)? onSave,
  int editRevision,
  bool saving,
});

enum _F { context, maxOutput, effort }

/// The native view of the original model form. All mutable state remains here.
class NativeProviderModelPage extends ConsumerStatefulWidget {
  const NativeProviderModelPage({super.key, required this.model, this.defaults = const ModelDefaults(), this.onSave});

  final ProviderModelSpec model;
  final ModelDefaults defaults;
  final Future<void> Function(ProviderModelSpec model)? onSave;

  @override
  ConsumerState<NativeProviderModelPage> createState() => _NativeProviderModelPageState();
}

class _NativeProviderModelPageState extends ConsumerState<NativeProviderModelPage> {
  late ProviderModelSpec _model;
  late ModelDefaults _defaults;
  late final TextEditingController _name;
  late final TextEditingController _contextText;
  late final TextEditingController _maxOutputText;
  late final Listenable _edits;

  late int? _context;
  late int? _maxOutput;
  late bool _initialImages;
  late bool _images;
  late Set<String> _initialLevels;
  late bool _thinking;
  late Set<String> _levels;
  late bool _offersOff;

  Map<_F, String> _errors = const {};
  String? _formError;
  String? _validationTarget;
  bool _saving = false;
  int _generation = 0;
  int _editRevision = 0;
  Route<dynamic>? _route;

  bool get _busy => _saving;

  Set<String> get _declared => _thinking ? {if (_offersOff) 'off', ..._levels} : const {};

  @override
  void initState() {
    super.initState();
    _model = widget.model;
    _defaults = widget.defaults;
    _name = TextEditingController(text: _model.name ?? '');
    _contextText = TextEditingController();
    _maxOutputText = TextEditingController();
    _edits = Listenable.merge([_name, _contextText, _maxOutputText]);
    _replaceDraft();
    // A -> B -> A retires A's first callbacks too, even when the same host and
    // client object returns. The live read connection is observed separately.
    ref.listenManual(activeHostProvider, (_, _) => _retire());
    ref.listenManual(activeConnectionProvider, (_, _) => _retire());
    ref.listenManual(readListLiveConnectionProvider, (_, _) => _retire());
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    _route = ModalRoute.of(context);
  }

  @override
  void didUpdateWidget(NativeProviderModelPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    final modelChanged =
        !identical(oldWidget.model, widget.model) &&
        jsonEncode(oldWidget.model.toJson()) != jsonEncode(widget.model.toJson());
    final defaultsChanged = !_sameDefaults(oldWidget.defaults, widget.defaults);
    if (modelChanged || defaultsChanged || !identical(oldWidget.onSave, widget.onSave)) {
      _retire(resetDraft: true);
    }
  }

  @override
  void dispose() {
    _name.dispose();
    _contextText.dispose();
    _maxOutputText.dispose();
    super.dispose();
  }

  bool _sameDefaults(ModelDefaults a, ModelDefaults b) =>
      a.contextWindow == b.contextWindow && a.maxTokens == b.maxTokens && listEquals(a.input, b.input);

  void _replaceDraft() {
    _context = _model.contextWindow;
    _maxOutput = _model.maxTokens;
    _contextText.text = _format(_context);
    _maxOutputText.text = _format(_maxOutput);
    _initialImages = _model.acceptsImages(routeDefault: _defaults.input);
    _images = _initialImages;
    _initialLevels = _model.thinks ? _model.thinkingLevels.toSet() : const {};
    _thinking = _model.thinks;
    _levels = {..._initialLevels}..remove('off');
    _offersOff = !_model.thinks || _initialLevels.contains('off');
    _name.text = _model.name ?? '';
  }

  void _retire({bool resetDraft = false}) {
    _generation++;
    _editRevision++;
    _saving = false;
    _errors = const {};
    _formError = null;
    _validationTarget = null;
    if (resetDraft) {
      _model = widget.model;
      _defaults = widget.defaults;
      _replaceDraft();
    }
    _closeOverlays();
  }

  void _closeOverlays() {
    final route = _route;
    if (route == null) return;
    final navigator = Navigator.of(context, rootNavigator: true);
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted || !navigator.mounted || !route.isActive || route.isCurrent) return;
      // A discard confirmation may be dismissed, but not a page opened above us.
      navigator.popUntil((candidate) => candidate == route || candidate is! PopupRoute<dynamic>);
    });
  }

  bool _routeOwns(_ModelRouteTicket ticket) {
    if (!mounted ||
        ticket.generation != _generation ||
        ticket.host != ref.read(activeHostProvider) ||
        !identical(ref.read(activeConnectionProvider).value, ticket.connection) ||
        !identical(ref.read(readListLiveConnectionProvider), ticket.liveConnection) ||
        !identical(
          ref.read(activeConnectionProvider).value?.client ?? ref.read(readListLiveConnectionProvider)?.client,
          ticket.client,
        ) ||
        !identical(_route, ModalRoute.of(context)) ||
        ModalRoute.of(context)?.isCurrent != true) {
      return false;
    }
    return true;
  }

  bool _operationOwns(_ModelTicket ticket) =>
      mounted &&
      ticket.route.generation == _generation &&
      ticket.route.host == ref.read(activeHostProvider) &&
      identical(ref.read(activeConnectionProvider).value, ticket.route.connection) &&
      identical(ref.read(readListLiveConnectionProvider), ticket.route.liveConnection) &&
      identical(
        ref.read(activeConnectionProvider).value?.client ?? ref.read(readListLiveConnectionProvider)?.client,
        ticket.route.client,
      ) &&
      identical(_model, ticket.model) &&
      identical(_defaults, ticket.defaults) &&
      identical(widget.onSave, ticket.onSave) &&
      _editRevision == ticket.editRevision;

  bool _targetOwns(_ModelTicket ticket) =>
      _routeOwns(ticket.route) && _operationOwns(ticket) && _saving == ticket.saving;

  // A pending save still owns its completion, but not a new input or save.
  bool _editable(_ModelTicket ticket) => !_busy && _targetOwns(ticket);

  _ModelRouteTicket _routeTicket() => (
    generation: _generation,
    host: ref.read(activeHostProvider),
    connection: ref.read(activeConnectionProvider).value,
    liveConnection: ref.read(readListLiveConnectionProvider),
    client: ref.read(activeConnectionProvider).value?.client ?? ref.read(readListLiveConnectionProvider)?.client,
  );

  _ModelTicket _ticket() => (
    route: _routeTicket(),
    model: _model,
    defaults: _defaults,
    onSave: widget.onSave,
    editRevision: _editRevision,
    saving: _saving,
  );

  static String _format(int? value) => value == null ? '' : formatTokens(value);

  /// The entry exactly as the original form writes it: unchanged fields keep
  /// their stored spelling and every unmodelled extra value rides along.
  ProviderModelSpec _result() {
    final name = _name.text.trim();
    var spec = ProviderModelSpec(
      id: _model.id,
      name: name.isEmpty ? null : name,
      contextWindow: _context,
      maxTokens: _maxOutput,
      input: _images == _initialImages ? _model.input : (_images ? const ['text', 'image'] : const ['text']),
      extra: _model.extra,
    );
    if (!setEquals(_declared, _initialLevels)) spec = spec.withReasoningEfforts(_declared);
    return spec;
  }

  bool get _dirty => jsonEncode(_result().toJson()) != jsonEncode(_model.toJson());

  void _clear(_F field) {
    if (_errors.containsKey(field) || _formError != null) {
      setState(() {
        _errors = {..._errors}..remove(field);
        _formError = null;
        _validationTarget = null;
      });
    }
  }

  void _editName(_ModelTicket ticket, String value) {
    if (!_targetOwns(ticket)) return;
    setState(() => _name.text = value);
  }

  static String _capacityInput(String value) {
    final filtered = value.replaceAll(RegExp(r'[^0-9kKmM., _]'), '');
    return filtered.length <= 12 ? filtered : filtered.substring(0, 12);
  }

  void _editCapacity(_ModelTicket ticket, _F field, String value) {
    if (!_targetOwns(ticket)) return;
    final text = _capacityInput(value);
    setState(() {
      if (field == _F.context) {
        _contextText.text = text;
        _context = parseTokenCount(text);
      } else {
        _maxOutputText.text = text;
        _maxOutput = parseTokenCount(text);
      }
    });
    _clear(field);
  }

  void _pickCapacity(_ModelTicket ticket, _F field, int value) {
    if (!_targetOwns(ticket)) return;
    setState(() {
      if (field == _F.context) {
        final again = _context != null && formatTokens(_context!) == formatTokens(value);
        _context = again ? null : value;
        _contextText.text = _format(_context);
      } else {
        final again = _maxOutput != null && formatTokens(_maxOutput!) == formatTokens(value);
        _maxOutput = again ? null : value;
        _maxOutputText.text = _format(_maxOutput);
      }
      _editRevision++;
    });
    _clear(field);
  }

  void _setImages(_ModelTicket ticket, bool value) {
    if (!_targetOwns(ticket)) return;
    setState(() {
      _images = value;
      _editRevision++;
    });
  }

  void _setThinking(_ModelTicket ticket, bool value) {
    if (!_targetOwns(ticket)) return;
    setState(() {
      _thinking = value;
      if (value && _levels.isEmpty) _levels = {...initialThinkingLevels};
      _editRevision++;
    });
    _clear(_F.effort);
  }

  void _toggleLevel(_ModelTicket ticket, String level) {
    if (!_targetOwns(ticket)) return;
    setState(() {
      _levels = _levels.contains(level) ? ({..._levels}..remove(level)) : {..._levels, level};
      _editRevision++;
    });
    _clear(_F.effort);
  }

  Future<void> _submit(_ModelTicket ticket) async {
    if (_busy || !_targetOwns(ticket)) return;
    FocusManager.instance.primaryFocus?.unfocus();
    final l10n = context.l10n;
    final errors = <_F, String>{
      _F.context: ?tokenCountError(_contextText.text),
      _F.maxOutput: ?tokenCountError(_maxOutputText.text),
      if (_thinking && _levels.isEmpty) _F.effort: l10n.engineModelNeedLevel,
    };
    setState(() {
      _errors = errors;
      _formError = null;
      _validationTarget = errors.containsKey(_F.context)
          ? 'provider-model-context'
          : errors.containsKey(_F.maxOutput)
          ? 'provider-model-max-output'
          : errors.containsKey(_F.effort)
          ? 'provider-model-effort-error'
          : null;
    });
    if (errors.isNotEmpty) return;
    final result = _result();
    final save = ticket.onSave;
    if (save == null || !_dirty) {
      if (_targetOwns(ticket)) Navigator.of(context).pop(result);
      return;
    }
    setState(() => _saving = true);
    final operation = _ticket();
    try {
      await save(result);
      if (!_targetOwns(operation)) return;
      Navigator.of(context).pop(result);
    } catch (error) {
      if (!_targetOwns(operation)) return;
      setState(() => _formError = context.l10n.engineProviderSaveFailed(describeProviderError(error)));
    } finally {
      if (_operationOwns(operation)) {
        setState(() {
          _editRevision++;
          _saving = false;
        });
      }
    }
  }

  void _cancel(_ModelTicket ticket) {
    if (!_routeOwns(ticket.route)) return;
    Navigator.of(context).maybePop();
  }

  NativeRow _draft(
    NativeSettingsData data,
    _ModelTicket ticket,
    String id,
    String title,
    TextEditingController controller,
    _F? field, {
    String? hint,
    int? limit,
  }) {
    final enabled = _editable(ticket);
    final targetField = field;
    if (enabled) {
      data.actions[id] = (value) {
        if (value is! String || !_targetOwns(ticket)) return;
        if (targetField == null) {
          _editName(ticket, value);
        } else {
          _editCapacity(ticket, targetField, value);
        }
      };
    }
    final error = field == null ? null : _errors[field];
    return {
      'id': id,
      'kind': 'draft',
      'title': title,
      'value': controller.text,
      'enabled': enabled,
      'hint': ?hint,
      'maxChars': ?limit,
      'detail': ?error,
      if (error != null) 'detailColor': DshColors.of(context).danger.toARGB32(),
    };
  }

  NativeRow _preset(NativeSettingsData data, _ModelTicket ticket, String id, int preset, int? current, _F field) {
    final selected = current != null && formatTokens(current) == formatTokens(preset);
    final enabled = _editable(ticket);
    // A selected radio is intentionally inert in the shared native row. Quick
    // picks therefore use toggles: tapping the chosen one emits false and
    // clears it back to the route default, exactly like the original capsule.
    if (enabled) {
      data.actions[id] = (value) async {
        if (value is! bool || !_targetOwns(ticket)) return;
        Feel.tap();
        _pickCapacity(ticket, field, preset);
      };
    }
    return {
      'id': id,
      'kind': 'toggle',
      'title': formatTokens(preset),
      'detail': '',
      'value': selected,
      'enabled': enabled,
    };
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    ref.watch(activeHostProvider);
    ref.watch(activeConnectionProvider);
    ref.watch(readListLiveConnectionProvider);
    final ticket = _ticket();
    final editable = _editable(ticket);
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];
    final danger = DshColors.of(context).danger.toARGB32();

    groups.add(
      data.group('provider-model-basic', l10n.engineProviderBasicInfo, [
        _draft(data, ticket, 'provider-model-name', l10n.commonName, _name, null, hint: _model.id, limit: 64),
      ]),
    );

    groups.add(
      data.group('provider-model-limits', l10n.engineModelTokenLimits, [
        _draft(
          data,
          ticket,
          'provider-model-context',
          l10n.engineModelContextLength,
          _contextText,
          _F.context,
          hint: l10n.engineModelDefaultSize(formatTokens(_defaults.contextWindow)),
          limit: 12,
        ),
        for (final preset in contextPresets)
          _preset(data, ticket, 'provider-model-context-preset-$preset', preset, _context, _F.context),
        _draft(
          data,
          ticket,
          'provider-model-max-output',
          l10n.engineModelMaxOutput,
          _maxOutputText,
          _F.maxOutput,
          hint: l10n.engineModelDefaultSize(formatTokens(_defaults.maxTokens)),
          limit: 12,
        ),
        for (final preset in maxOutputPresets)
          _preset(data, ticket, 'provider-model-max-output-preset-$preset', preset, _maxOutput, _F.maxOutput),
      ]),
    );

    final capabilities = <NativeRow>[
      {
        ...data.switchRow(
          'provider-model-images',
          l10n.engineModelInputType,
          _images ? l10n.engineModelInputTextImage : l10n.engineModelInputText,
          _images,
          editable
              ? (value) async {
                  _setImages(ticket, value);
                }
              : null,
        ),
      },
      {
        ...data.switchRow(
          'provider-model-thinking',
          l10n.engineModelThinking,
          '',
          _thinking,
          editable
              ? (value) async {
                  _setThinking(ticket, value);
                }
              : null,
        ),
      },
      if (_thinking) ...[
        data.info('provider-model-levels-heading', l10n.engineModelLevels, ''),
        for (final level in offeredThinkingLevels)
          {
            ...data.switchRow(
              'provider-model-level-$level',
              effortLabel(level),
              '',
              _levels.contains(level),
              editable
                  ? (value) async {
                      _toggleLevel(ticket, level);
                    }
                  : null,
            ),
          },
        if (_errors[_F.effort] case final error?)
          {
            'id': 'provider-model-effort-error',
            'kind': 'info',
            'title': l10n.engineModelLevels,
            'detail': error,
            'enabled': true,
            'detailColor': danger,
          },
      ],
    ];
    groups.add(data.group('provider-model-capabilities', l10n.engineModelCapabilities, capabilities));

    groups.add(
      data.group('provider-model-actions', '', [
        if (_formError case final error?)
          {
            'id': 'provider-model-error',
            'kind': 'info',
            'title': l10n.commonSaveFailed,
            'detail': error,
            'enabled': true,
            'detailColor': danger,
          },
        {
          ...data.link(
            'provider-model-save',
            _saving ? l10n.engineProviderSaving : (ticket.onSave == null ? l10n.commonDone : l10n.commonSave),
            editable ? () => unawaited(_submit(ticket)) : null,
          ),
        },
        data.link('provider-model-cancel', l10n.commonCancel, () => _cancel(ticket)),
      ]),
    );

    return DiscardGuard(
      listenable: _edits,
      isDirty: () => !_busy && _dirty,
      child: NativeSettingsPage(
        title: _model.label,
        subtitle: _model.label == _model.id ? null : _model.id,
        data: data,
        groups: groups,
        scope: (ticket, _formError, _errors, _validationTarget, _images, _thinking, _levels),
        targetRow: _validationTarget,
        onCancel: () => Navigator.of(context).maybePop(),
      ),
    );
  }
}
