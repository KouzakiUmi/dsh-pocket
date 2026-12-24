// Android mirror of PluginConfigPage. Dart keeps the catalog, lazy reads,
// drafts, save/retry/rollback, confirmations, web targets and every stale
// callback fence. Kotlin only renders stable positional settings rows. Complex
// field controls remain the existing SchemaFieldTile sheets; this page never
// falls back to the old Flutter page when the native viewport fails.
import 'dart:async';

import 'package:dsh_client/dsh_client.dart' show DshClient, PluginBundle;
import 'package:flutter/foundation.dart' show listEquals;
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../l10n/l10n.dart';
import '../../../state/connection_state.dart';
import '../../../state/engine_settings_state.dart';
import '../../../state/hosts_state.dart';
import '../../../state/plugin_config/plugin_config_state.dart';
import '../../../state/plugins_state.dart';
import '../../../state/settings_state.dart';
import '../../common/app_dialog.dart';
import '../../common/app_sheet.dart';
import '../../common/discard_guard.dart';
import '../../engine_settings/field_sheets.dart' show compactJson;
import '../../engine_settings/namespace_copy.dart';
import '../../engine_settings/schema_collapsed_groups.dart';
import '../../engine_settings/schema_documentation.dart';
import '../../engine_settings/schema_fields.dart';
import '../../engine_settings/schema_form.dart';
import '../../settings/native_offline_row.dart';
import '../../settings/native_settings_page.dart';
import '../../settings/settings_widgets.dart' show SettingsSection;
import '../../theme/theme.dart';
import '../../web/dsh_web_launcher.dart' show DshWebOpenScope;
import '../../web/web_target.dart';
import '../seats/seat_links.dart' show seatWebOpenerProvider;
import 'plugin_config_entries.dart' show pluginConfigNamedByBundle, pluginConfigTitle, retryPluginList;
import 'plugin_config_layout.dart';
import 'plugin_config_page.dart'
    show
        PluginConfigAfterEntrance,
        PluginConfigSource,
        pluginConfigBundleOf,
        pluginConfigFoldFrom,
        pluginConfigGroupsCacheKey,
        pluginConfigSearchFrom,
        pluginConfigWebTarget;
import 'plugin_config_save_bar.dart' show PluginConfigSaveBar, pluginConfigStatusText;

typedef _Ticket = ({
  int generation,
  String ns,
  HostRef host,
  HostConnection? connection,
  DshClient? client,
  AsyncValue<PluginConfigState?> async,
  PluginConfigState? state,
  PluginConfigForm? form,
  EngineSettings? settings,
  AsyncValue<List<PluginBundle>?> bundles,
  List<PluginBundle>? bundleList,
});

/// One field's native identity is its position in the unfiltered layout, never
/// its namespace, dotted path or secret-bearing key.
class _NativeField {
  const _NativeField(this.spec, this.index);

  final SchemaFieldSpec spec;
  final int index;

  String get rowId => 'plugin-config-field-$index';
}

class _NativeSection {
  _NativeSection(this.id, this.title, {this.foldable = false});

  final String id;
  final String title;
  final bool foldable;
  final fields = <_NativeField>[];
  final children = <_NativeSection>[];

  int get count => fields.fold(0, (n, f) => n + 1) + children.fold(0, (n, c) => n + c.count);
}

class _NativeSkeleton {
  _NativeSkeleton(this.sections, this.advanced, this.fieldIndex);

  final List<_NativeSection> sections;
  _NativeSection? advanced;
  final Map<String, int> fieldIndex;
}

/// The native plugin configuration page. Complex editors intentionally remain
/// Flutter sheets; titles, state, navigation, summaries and all mutations are
/// owned by this Dart page and the existing controller.
class NativePluginConfigPage extends ConsumerStatefulWidget {
  const NativePluginConfigPage({super.key, required this.ns, this.title});

  final String ns;
  final String? title;

  @override
  ConsumerState<NativePluginConfigPage> createState() => _NativePluginConfigPageState();
}

class _NativePluginConfigPageState extends ConsumerState<NativePluginConfigPage> {
  final _dirty = ValueNotifier(false);
  late final PluginConfigController _controller;
  var _query = '';
  var _generation = 0;
  var _saveBusy = false;
  var _resetBusy = false;
  var _formLate = false;
  var _formShown = false;
  var _fieldVersion = 0;
  Object? _fieldLease;
  Route<dynamic>? _route;
  final _expanded = <String>{};
  List<Object?>? _groupsKey;
  _NativeSkeleton? _skeleton;

  String get ns => widget.ns;

  @override
  void initState() {
    super.initState();
    _controller = ref.read(pluginConfigProvider.notifier);
    ref.listenManual(pluginConfigProvider, (_, next) {
      final state = next.value;
      if (state != null && state.lazy && state[ns] == null && !state.loadErrors.containsKey(ns)) {
        unawaited(_controller.load(ns));
      }
    }, fireImmediately: true);
    ref.listenManual(
      pluginConfigProvider.select((async) => _dirtyOf(async.value, ns)),
      (_, dirty) => _dirty.value = dirty,
      fireImmediately: true,
    );
    // A -> B -> A retires A's first closures even if its objects return.
    ref.listenManual(activeHostProvider, (_, _) => _retire());
    ref.listenManual(activeConnectionProvider, (_, _) => _retire());
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    _route = ModalRoute.of(context);
  }

  @override
  void didUpdateWidget(NativePluginConfigPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.ns != widget.ns) {
      _retire();
      _formLate = false;
      _formShown = false;
      _expanded.clear();
      _groupsKey = null;
      _skeleton = null;
    }
  }

  @override
  void dispose() {
    final controller = _controller;
    final ns = this.ns;
    _fieldVersion++;
    _fieldLease = null;
    scheduleMicrotask(() => controller.discardIfIdle(ns));
    _dirty.dispose();
    super.dispose();
  }

  void _retire() {
    _generation++;
    _fieldVersion++;
    _fieldLease = null;
    _saveBusy = false;
    _resetBusy = false;
    _closeOverlays();
    if (mounted) setState(() {});
  }

  void _closeOverlays() {
    final route = _route;
    if (route == null) return;
    final navigator = Navigator.of(context, rootNavigator: true);
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted || !navigator.mounted || route.isCurrent) return;
      navigator.popUntil((candidate) => candidate == route);
    });
  }

  bool _baseOwns(_Ticket ticket, {bool current = false}) {
    final connection = ref.read(activeConnectionProvider).value;
    return mounted &&
        ticket.generation == _generation &&
        ticket.ns == ns &&
        ticket.host == ref.read(activeHostProvider) &&
        identical(ticket.connection, connection) &&
        identical(ticket.client, connection?.client) &&
        identical(_route, ModalRoute.of(context)) &&
        (!current || ModalRoute.of(context)?.isCurrent == true);
  }

  bool _rowOwns(_Ticket ticket) =>
      _baseOwns(ticket, current: true) &&
      identical(ticket.async, ref.read(pluginConfigProvider)) &&
      identical(ticket.state, ref.read(pluginConfigProvider).value) &&
      identical(ticket.form, ticket.state?[ns]) &&
      identical(ticket.settings, ticket.state?.settingsFor(ns)) &&
      identical(ticket.bundles, ref.read(installedPluginsProvider));

  bool _operationOwns(_Ticket ticket, {bool current = true}) =>
      _baseOwns(ticket, current: current) && ref.read(pluginConfigProvider).value?[ns] != null;

  _Ticket _ticket(AsyncValue<PluginConfigState?> async, AsyncValue<List<PluginBundle>?> bundles) {
    final state = async.value;
    final connection = ref.read(activeConnectionProvider).value;
    return (
      generation: _generation,
      ns: ns,
      host: ref.read(activeHostProvider),
      connection: connection,
      client: connection?.client,
      async: async,
      state: state,
      form: state?[ns],
      settings: state?.settingsFor(ns),
      bundles: bundles,
      bundleList: bundles.value,
    );
  }

  bool _busy(PluginConfigState? state) =>
      state != null && (state.isApplying(ns) || (state.pending[ns]?.isNotEmpty ?? false));

  String _title(List<PluginBundle>? bundles, PluginConfigState? state) {
    if (widget.title case final title?) return title;
    if (pluginConfigNamedByBundle(state, ns)) return pluginConfigTitle(ns, bundles, state: state, l10n: context.l10n);
    final locale = AppLocale.current.languageCode;
    if (pluginConfigBundleOf(bundles, ns) case final bundle?) {
      final row = bundle.rows.firstWhere((r) => r.rowId == ns);
      return row.meta?.title?.resolve(locale) ?? bundle.title(locale);
    }
    if (state?.entries[ns]?.label case final label?) return label.resolve(locale);
    return namespaceTitles[ns] ?? humanizeKey(ns);
  }

  void _say(String text) {
    if (!mounted || ModalRoute.of(context)?.isCurrent != true) return;
    ScaffoldMessenger.maybeOf(context)?.showSnackBar(SnackBar(content: Text(text)));
  }

  Future<bool> _confirmDiscard() async {
    final l10n = context.l10n;
    final colors = DshColors.of(context);
    final ok = await showAppDialog<bool>(
      context: context,
      builder: (dialog) => AlertDialog(
        title: Text(l10n.botsDiscardTitle),
        actions: [
          TextButton(onPressed: () => Navigator.pop(dialog, false), child: Text(l10n.botsKeepEditing)),
          FilledButton(
            key: const ValueKey('plugin-config-web-discard'),
            style: FilledButton.styleFrom(backgroundColor: colors.danger, foregroundColor: colors.onDanger),
            onPressed: () => Navigator.pop(dialog, true),
            child: Text(l10n.botsDiscard),
          ),
        ],
      ),
    );
    return ok ?? false;
  }

  Future<void> _openWeb(_Ticket ticket, [DshWebTarget? target]) async {
    if (!_baseOwns(ticket) || _busy(ticket.state) || _saveBusy || _resetBusy) {
      if (_baseOwns(ticket, current: true)) _say(context.l10n.pluginConfigSaving);
      return;
    }
    if (ticket.state?.hasDraft(ns) ?? false) {
      if (!await _confirmDiscard() || !_rowOwns(ticket)) return;
      _controller.discard(ns);
    }
    if (!_operationOwns(ticket)) return;
    final own = target == null || (target.pluginItem.length == 1 && target.pluginItem.single == ns);
    ref.read(seatWebOpenerProvider)(
      context,
      ref,
      own
          ? pluginConfigWebTarget(ns, title: _title(ticket.bundleList, ticket.state), bundles: ticket.bundleList)
          : target,
    );
  }

  Future<void> _resetAll(_Ticket ticket) async {
    if (!_rowOwns(ticket) || _busy(ticket.state) || _saveBusy || _resetBusy) return;
    final l10n = context.l10n;
    final colors = DshColors.of(context);
    setState(() => _resetBusy = true);
    final operation = _ticket(ref.read(pluginConfigProvider), ref.read(installedPluginsProvider));
    try {
      final ok = await showAppDialog<bool>(
        context: context,
        builder: (dialog) => AlertDialog(
          title: Text(l10n.pluginConfigResetAllTitle),
          actions: [
            TextButton(onPressed: () => Navigator.pop(dialog, false), child: Text(l10n.commonCancel)),
            FilledButton(
              style: FilledButton.styleFrom(backgroundColor: colors.danger, foregroundColor: colors.onDanger),
              onPressed: () => Navigator.pop(dialog, true),
              child: Text(l10n.pluginConfigReset),
            ),
          ],
        ),
      );
      if (ok != true || !_rowOwns(operation)) return;
      await _controller.resetAll(ns);
    } finally {
      if (_operationOwns(operation, current: false)) setState(() => _resetBusy = false);
    }
  }

  Future<void> _save(_Ticket ticket) async {
    if (!_rowOwns(ticket) || _busy(ticket.state) || _saveBusy || _resetBusy) return;
    setState(() => _saveBusy = true);
    final operation = _ticket(ref.read(pluginConfigProvider), ref.read(installedPluginsProvider));
    try {
      await _controller.save(ns);
    } finally {
      if (_operationOwns(operation, current: false)) setState(() => _saveBusy = false);
    }
  }

  Future<void> _retry(_Ticket ticket) async {
    if (!_rowOwns(ticket) || _busy(ticket.state) || _saveBusy || _resetBusy) return;
    setState(() => _saveBusy = true);
    final operation = _ticket(ref.read(pluginConfigProvider), ref.read(installedPluginsProvider));
    try {
      await _controller.retry(ns);
    } finally {
      if (_operationOwns(operation, current: false)) setState(() => _saveBusy = false);
    }
  }

  Future<void> _rollback(_Ticket ticket) async {
    if (!_rowOwns(ticket) || _busy(ticket.state) || _saveBusy || _resetBusy) return;
    setState(() => _saveBusy = true);
    final operation = _ticket(ref.read(pluginConfigProvider), ref.read(installedPluginsProvider));
    try {
      await _controller.rollback(ns);
    } finally {
      if (_operationOwns(operation, current: false)) setState(() => _saveBusy = false);
    }
  }

  void _discard(_Ticket ticket) {
    if (!_rowOwns(ticket) || _busy(ticket.state) || _saveBusy || _resetBusy) return;
    _controller.discard(ns);
  }

  Future<void> _showDocumentation(_Ticket ticket) async {
    final form = ticket.form;
    if (!_rowOwns(ticket) || form == null) return;
    final entries = cachedSchemaDocumentation(form.view.schema, AppLocale.current.toLanguageTag());
    if (entries.isEmpty) return;
    await showAppSheet<void>(
      context,
      isScrollControlled: true,
      builder: (_) => SafeArea(
        top: false,
        child: SingleChildScrollView(
          padding: const EdgeInsets.only(bottom: 20),
          child: SchemaDocumentationSheet(title: _title(ticket.bundleList, ticket.state), entries: entries),
        ),
      ),
    );
  }

  Future<void> _openField(_Ticket ticket, _NativeField field) async {
    final settings = ticket.settings;
    final form = ticket.form;
    if (!_rowOwns(ticket) || settings == null || form == null) return;
    final spec = field.spec;
    final node = spec.fallbackNode ?? settings.nodeOf(spec.ref);
    if (node == null) return;
    if (spec.fallbackNode != null) {
      await _openWeb(ticket, DshWebTarget(pluginItem: [ns]));
      return;
    }
    final lease = Object();
    late final _FieldLease fieldLease;
    fieldLease = _FieldLease(
      ticket,
      lease,
      ++_fieldVersion,
      form.view.schema,
      spec.ref,
      _controller,
      context.l10n,
      () => _fieldLeaseOwns(fieldLease),
      () => _acceptFieldLease(fieldLease),
      () => ref.read(pluginConfigProvider).value?.settingsFor(ns),
    );
    setState(() {
      _fieldLease = lease;
    });
    try {
      await showAppSheet<void>(
        context,
        isScrollControlled: true,
        builder: (_) => SafeArea(
          top: false,
          child: SingleChildScrollView(
            padding: const EdgeInsets.only(bottom: 20),
            child: SchemaFormScope(
              source: _FieldSource(fieldLease),
              child: SettingsSection(
                children: [SchemaFieldView(spec: spec, node: node, settings: settings)],
              ),
            ),
          ),
        ),
      );
    } finally {
      if (mounted && identical(_fieldLease, lease)) {
        setState(() {
          _fieldVersion++;
          _fieldLease = null;
        });
      }
    }
  }

  bool _fieldLeaseOwns(_FieldLease lease) =>
      mounted &&
      identical(_fieldLease, lease.token) &&
      _fieldVersion == lease.version &&
      _baseOwns(lease.ticket) &&
      identical(ref.read(pluginConfigProvider).value?.settingsFor(ns), lease.settingsSnapshot) &&
      ref.read(pluginConfigProvider).value?[ns]?.view.schema == lease.schema &&
      schemaAt(lease.schema, lease.field.path) != null;

  void _acceptFieldLease(_FieldLease lease) {
    if (!mounted || !identical(_fieldLease, lease.token) || _fieldVersion != lease.version || !_baseOwns(lease.ticket))
      return;
    lease.settingsSnapshot = ref.read(pluginConfigProvider).value?.settingsFor(ns);
  }

  _NativeSkeleton _skeletonOf(
    PluginConfigForm form,
    PluginConfigLayout layout,
    EngineSettings settings, {
    required bool fold,
  }) {
    final key = pluginConfigGroupsCacheKey(ns, layout, settings, fold: fold);
    if (_groupsKey case final previous? when listEquals(previous, key)) return _skeleton!;
    _groupsKey = key;
    final all = cachedPluginConfigLayout(form, copy: namespaceCopy[ns] ?? const {});
    final index = <String, int>{};
    var next = 0;
    void number(List<SchemaFormSection> sections) {
      for (final section in sections) {
        for (final field in section.fields) {
          index.putIfAbsent(field.ref.key, () => next++);
        }
      }
    }

    number(all.sections);
    number(all.advanced);
    final visible = {
      for (final section in layout.sections)
        for (final field in section.fields) field.ref.key,
    };
    final result = _buildSkeleton(
      all,
      settings,
      index,
      fold: fold,
      visible: visible,
      searching: _query.trim().isNotEmpty,
    );
    _skeleton = result;
    return result;
  }

  _NativeSkeleton _buildSkeleton(
    PluginConfigLayout layout,
    EngineSettings settings,
    Map<String, int> index, {
    required bool fold,
    required Set<String> visible,
    required bool searching,
  }) {
    final sections = <_NativeSection>[];
    _NativeSection? advanced;
    if (layout.authored) {
      final nodes = <String, _NativeSection>{};
      final foldable = <String>{};
      var sectionSerial = 0;
      _NativeSection nodeFor(String key, String title) => nodes.putIfAbsent(key, () {
        final node = _NativeSection('plugin-config-group-${nodes.length}', title, foldable: true);
        foldable.add(key);
        return node;
      });
      void addSection(SchemaFormSection section, _NativeSection? parent) {
        _NativeSection? own = parent;
        if (parent == null) {
          own = _NativeSection('plugin-config-section-${sectionSerial++}', section.title ?? '');
          sections.add(own);
        }
        for (final spec in section.fields) {
          final groups = schemaCollapsedGroupsForField(spec, settings, section.title);
          var target = own!;
          _NativeSection? last;
          for (final group in groups) {
            last = nodeFor(group.key, group.title);
            if (!target.children.contains(last)) target.children.add(last);
            target = last;
          }
          target.fields.add(_NativeField(spec, index[spec.ref.key] ?? 0));
        }
      }

      for (final section in layout.sections) {
        addSection(section, null);
      }
    } else {
      for (final section in layout.sections) {
        final first = section.fields.firstOrNull;
        final id = first == null
            ? 'plugin-config-section-${sections.length}'
            : 'plugin-config-section-${index[first.ref.key] ?? sections.length}';
        final node = _NativeSection(id, section.title ?? '', foldable: fold && section.title != null);
        node.fields.addAll([for (final spec in section.fields) _NativeField(spec, index[spec.ref.key] ?? 0)]);
        sections.add(node);
      }
      if (layout.advanced.isNotEmpty && !searching) {
        advanced = _NativeSection('plugin-config-section-advanced', advancedGroupTitle, foldable: true);
        for (final section in layout.advanced) {
          final child = _NativeSection(
            'plugin-config-section-advanced-${advanced!.children.length}',
            section.title ?? '',
          );
          child.fields.addAll([for (final spec in section.fields) _NativeField(spec, index[spec.ref.key] ?? 0)]);
          advanced.children.add(child);
        }
      }
    }
    bool prune(_NativeSection section) {
      section.fields.removeWhere((field) => !visible.contains(field.spec.ref.key));
      section.children.removeWhere((child) => !prune(child));
      return section.fields.isNotEmpty || section.children.isNotEmpty;
    }

    sections.removeWhere((section) => !prune(section));
    if (advanced != null && !prune(advanced!)) {
      advanced = null;
    }
    return _NativeSkeleton(sections, advanced, index);
  }

  bool _isSecret(SchemaNode node) => node.isSecret || node.effective.isSecret;

  bool _containsSecret(SchemaNode node, [Set<SchemaNode>? seen, int depth = 0]) {
    if (_isSecret(node)) return true;
    if (depth > 32 || !(seen ??= <SchemaNode>{}).add(node)) return false;
    final effective = node.effective;
    return [
      ...effective.dict.values,
      ...effective.list,
      ?effective.inner,
      ...node.list,
      ?node.inner,
    ].any((child) => _containsSecret(child, seen, depth + 1));
  }

  String _valueText(L10n l10n, SchemaFieldSpec spec, SchemaNode node, EngineSettings settings) {
    final field = spec.ref;
    final value = settings.valueOf(field) ?? settings.inheritedOf(field, fallback: spec.copy.fallback);
    final kind = spec.fallbackNode != null ? FieldKind.readOnly : kindOf(node);
    if (_isSecret(node)) {
      final configured = settings.secretConfigured(field);
      if (settings.local && settings.credentialRefOf(field) == SecretFieldTile.appKeyRef) {
        final hasKey = ref.read(settingsProvider.select((s) => s.hasApiKey));
        return hasKey || configured ? l10n.engineFieldSharedWithModel : l10n.engineFieldNotConfigured;
      }
      return configured ? l10n.pluginConfigSecretSet : l10n.commonNotSet;
    }
    if (_containsSecret(node)) return '••••••';
    return switch (kind) {
      FieldKind.toggle => value == true ? l10n.engineFieldOn : l10n.engineFieldOff,
      FieldKind.choice => valueLabel(choiceValue(value, spec.copy), spec.copy, node: node),
      FieldKind.number when value is num => formatFieldNumber(
        value,
        spec.copy.unit ?? unitFor(spec.key, node),
        spec.copy,
      ),
      FieldKind.number => l10n.commonNotSet,
      FieldKind.text =>
        value is String && value.isNotEmpty
            ? (spec.copy.shown[value] ?? value)
            : (spec.copy.placeholder ?? l10n.commonNotSet),
      FieldKind.list || FieldKind.objectList =>
        value is List && value.isNotEmpty ? l10n.commonItemCount(value.length) : l10n.engineFieldNone,
      FieldKind.dict => value is Map && value.isNotEmpty ? l10n.commonItemCount(value.length) : l10n.engineFieldNone,
      FieldKind.sequence || FieldKind.jsonValue || FieldKind.readOnly || FieldKind.bitset => compactJson(value),
      FieldKind.secret => settings.secretConfigured(field) ? l10n.pluginConfigSecretSet : l10n.commonNotSet,
      FieldKind.hidden || FieldKind.group => '',
    };
  }

  NativeRow _fieldRow(NativeSettingsData data, _Ticket ticket, _NativeField field, EngineSettings settings) {
    final spec = field.spec;
    final node = spec.fallbackNode ?? settings.nodeOf(spec.ref);
    if (node == null)
      return data.info(field.rowId, labelFor(spec.key, spec.fallbackNode ?? settings[ns]!.schema, spec.copy), '');
    final l10n = data.l10n;
    final title = labelFor(spec.key, node, spec.copy);
    final error = settings.errorOf(spec.ref);
    final layer = settings.layerOf(spec.ref);
    final kind = spec.fallbackNode != null ? FieldKind.readOnly : kindOf(node);
    final writable =
        settings.canWrite(ns) &&
        !schemaPathDisabled(settings[ns]!.schema, spec.path) &&
        !node.effective.meta.disabled &&
        !node.meta.disabled;
    final secret = _isSecret(node);
    final nestedSecret = !secret && _containsSecret(node);
    final configured = secret && settings.secretConfigured(spec.ref);
    final secretWritable = secret && settings.secretWritable(spec.ref) && writable;
    final value = _valueText(l10n, spec, node, settings);
    final rawValue = settings.valueOf(spec.ref) ?? settings.inheritedOf(spec.ref, fallback: spec.copy.fallback);
    final enabled =
        !nestedSecret &&
        (spec.fallbackNode != null ||
            (secret
                ? secretWritable || configured
                : writable || (kind == FieldKind.readOnly && (rawValue is Map || rawValue is List))));
    final detail = [
      ?error,
      if (error == null && layer == FieldLayer.locked) l10n.engineFieldLocked,
      if (error == null && layer != FieldLayer.locked) ?hintFor(node, spec.copy),
      if (error == null && layer != FieldLayer.locked && kind == FieldKind.readOnly) l10n.engineSettingsReadOnly,
      value,
      if (settings.isStaged(spec.ref))
        l10n.pluginConfigUnsaved
      else if (layer == FieldLayer.user && writable)
        l10n.engineFieldModified,
    ].join(' · ');
    final row = data.link(
      field.rowId,
      title,
      enabled && _rowOwns(ticket) ? () => unawaited(_openField(ticket, field)) : null,
      detail: detail,
    );
    return {
      ...row,
      'icon': ?spec.icon?.codePoint,
      'semanticLabel': [title, value, ?error, if (layer == FieldLayer.locked) l10n.engineFieldLocked].join(' · '),
      if (error != null) 'detailColor': DshColors.of(context).danger.toARGB32(),
    };
  }

  List<NativeRow> _sectionRows(
    NativeSettingsData data,
    _Ticket ticket,
    _NativeSection section,
    EngineSettings settings, {
    required bool searching,
    String prefix = '',
  }) {
    final open = searching || !section.foldable || _expanded.contains(section.id);
    final title = prefix.isEmpty ? section.title : '$prefix · ${section.title}';
    final rows = <NativeRow>[
      if (section.foldable)
        data.link('${section.id}-toggle', section.title, () {
          if (!_baseOwns(ticket, current: true)) return;
          setState(() {
            if (!_expanded.remove(section.id)) _expanded.add(section.id);
          });
        }, detail: l10nGroupCount(data.l10n, section.count)),
      if (open)
        for (final field in section.fields) _fieldRow(data, ticket, field, settings),
    ];
    // The native viewport renders one level of groups: nested sections follow
    // their parent as sibling groups whose titles carry the parent's title.
    final nested = <NativeRow>[
      if (open)
        for (final child in section.children)
          ..._sectionRows(data, ticket, child, settings, searching: searching, prefix: title),
    ];
    if (rows.isEmpty && nested.isEmpty) return const [];
    return [if (rows.isNotEmpty) data.group(section.id, title, rows), ...nested];
  }

  String l10nGroupCount(L10n l10n, int count) => l10n.engineSettingsGroupCount(count);

  List<NativeRow> _stateRows(NativeSettingsData data, _Ticket ticket, AsyncValue<PluginConfigState?> async) {
    final l10n = data.l10n;
    final state = async.value;
    if (state == null) {
      if (async.hasError) {
        return [
          data.group('plugin-config-state', '', [
            data.info('plugin-config-error', l10n.engineSettingsReadFailed, describeSettingsError(async.error!)),
            data.link('plugin-config-retry', l10n.commonRetry, () {
              if (!_baseOwns(ticket, current: true)) return;
              ref.invalidate(engineSettingsProvider);
              ref.invalidate(pluginConfigProvider);
            }),
          ]),
        ];
      }
      if (async.isLoading)
        return [
          data.group('plugin-config-state', '', [data.info('plugin-config-loading', l10n.commonInProgress, '')]),
        ];
      return [
        data.group('plugin-config-state', '', [nativeOfflineRow(ref, data)]),
      ];
    }
    if (!state.isPlugin(ns)) {
      return [
        data.group('plugin-config-state', '', [
          switch (state.scope.status) {
            PluginScopeStatus.pending => data.info('plugin-config-loading', l10n.commonInProgress, ''),
            PluginScopeStatus.failed => data.link('plugin-config-retry', l10n.pluginConfigListFailed, () {
              if (!_baseOwns(ticket, current: true)) return;
              retryPluginList(ref);
            }),
            PluginScopeStatus.offline => nativeOfflineRow(ref, data),
            PluginScopeStatus.confirmed => data.info('plugin-config-unsupported', l10n.pluginConfigUnsupported, ''),
          },
        ]),
      ];
    }
    if (state.loadErrors[ns] case final error?) {
      return [
        data.group('plugin-config-state', '', [
          data.info('plugin-config-error', l10n.engineSettingsReadFailed, error),
          data.link('plugin-config-retry', l10n.commonRetry, () {
            if (!_baseOwns(ticket, current: true)) return;
            unawaited(_controller.load(ns));
          }),
        ]),
      ];
    }
    if (state.lazy && (state.entries[ns]?.configurable ?? false)) {
      return [
        data.group('plugin-config-state', '', [data.info('plugin-config-loading', l10n.commonInProgress, '')]),
      ];
    }
    final entry = state.entries[ns];
    final (title, body) = switch ((entry?.state, entry?.reason)) {
      (null, _) ||
      ('inactive', _) ||
      (_, 'not-active') => (l10n.engineSettingsPluginStopped, l10n.engineSettingsEnablePlugin),
      ('failed', _) => (l10n.pluginConfigNotStarted, ''),
      _ => (l10n.pluginConfigUnsupported, ''),
    };
    return [
      data.group('plugin-config-state', '', [data.info('plugin-config-unavailable', title, body)]),
    ];
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    ref.watch(activeHostProvider);
    ref.watch(activeConnectionProvider);
    final async = ref.watch(pluginConfigProvider);
    final bundles = ref.watch(installedPluginsProvider);
    final ticket = _ticket(async, bundles);
    final state = async.value;
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];
    final title = _title(bundles.value, state);
    final form = state?[ns];
    if (state == null || form == null) {
      _formLate = true;
      groups.addAll(_stateRows(data, ticket, async));
      return _page(ticket, title, state, data, groups);
    }
    if (!_formShown) {
      if (_formLate) {
        return _page(ticket, title, state, data, [
          data.group('plugin-config-state', '', [data.info('plugin-config-loading', l10n.commonInProgress, '')]),
        ], entrance: true);
      }
      _formShown = true;
    }

    final settings = state.settingsFor(ns);
    final copy = namespaceCopy[ns] ?? const <String, FieldCopy>{};
    final layout = cachedPluginConfigLayout(form, copy: copy, query: _query);
    final searching = _query.trim().isNotEmpty;
    final titled = layout.sections.where((s) => s.title != null).length;
    final fold = !searching && !layout.authored && layout.fieldCount >= pluginConfigFoldFrom && titled >= 2;
    final skeleton = _skeletonOf(form, layout, settings, fold: fold);
    final busy = _busy(state) || _saveBusy || _resetBusy;
    final idle = !busy && _rowOwns(ticket);
    final danger = DshColors.of(context).danger.toARGB32();

    if (!state.writable) {
      groups.add(
        data.group('plugin-config-readonly', '', [
          data.info('plugin-config-readonly', l10n.engineSettingsReadOnly, ''),
        ]),
      );
    } else if (state.entries[ns] case final entry? when entry.readOnly) {
      groups.add(
        data.group('plugin-config-readonly', '', [
          data.info(
            'plugin-config-readonly',
            entry.fixedByFile ? l10n.pluginConfigFixedNote : l10n.engineSettingsReadOnly,
            '',
          ),
        ]),
      );
    }
    if (form.failed) {
      groups.add(
        data.group('plugin-config-failed', '', [
          {
            'id': 'plugin-config-failed',
            'kind': 'info',
            'title': l10n.pluginConfigNotStarted,
            'detail': ?form.error,
            'enabled': true,
            if (form.error != null) 'detailColor': danger,
          },
        ]),
      );
    }
    if (layout.fieldCount >= pluginConfigSearchFrom) {
      data.filter(l10n.pluginConfigSearchHint, _query, (query) {
        if (!_baseOwns(ticket, current: true)) return;
        setState(() => _query = query);
      });
    }
    if (searching && layout.sections.isEmpty) {
      groups.add(
        data.group('plugin-config-search-state', '', [
          data.info('plugin-config-no-match', l10n.pluginConfigNoMatch, ''),
        ]),
      );
    } else {
      for (final section in skeleton.sections) {
        groups.addAll(_sectionRows(data, ticket, section, settings, searching: searching));
      }
      if (skeleton.advanced case final advanced?) {
        groups.addAll(_sectionRows(data, ticket, advanced, settings, searching: searching));
      }
    }
    if (layout.isEmpty && !searching) {
      groups.add(data.group('plugin-config-empty', '', [data.info('plugin-config-empty', l10n.pluginConfigNone, '')]));
      if (state.entries[ns]?.reason case final reason?) {
        groups.add(data.group('plugin-config-empty-reason', '', [data.info('plugin-config-empty-reason', reason, '')]));
      }
    }

    final userSet = form.view.user?.isNotEmpty ?? false;
    if (userSet && !searching && settings.canWrite(ns)) {
      groups.add(
        data.group('plugin-config-reset-group', '', [
          data.link('plugin-config-reset', l10n.pluginConfigResetAll, idle ? () => unawaited(_resetAll(ticket)) : null),
        ]),
      );
    }
    final docs = cachedSchemaDocumentation(form.view.schema, AppLocale.current.toLanguageTag());
    if (docs.isNotEmpty) {
      groups.add(
        data.group('plugin-config-docs', '', [
          data.link(
            'plugin-config-docs',
            schemaDocumentationLabel,
            _rowOwns(ticket) ? () => unawaited(_showDocumentation(ticket)) : null,
          ),
        ]),
      );
    }
    groups.add(
      data.group('plugin-config-web-group', '', [
        data.link(
          'plugin-config-web',
          l10n.engineFieldEditOnWeb,
          _rowOwns(ticket) ? () => unawaited(_openWeb(ticket)) : null,
        ),
      ]),
    );

    final changes = state.draftOf(ns).length;
    final job = state.jobOf(ns);
    if (PluginConfigSaveBar.shows(changes, job)) {
      final failure = job?.failure;
      final unsettled = failure != null && !failure.settled;
      final statusColor = failure != null
          ? danger
          : (job?.done ?? false)
          ? DshColors.of(context).success.toARGB32()
          : null;
      groups.add(
        data.group('plugin-config-actions', '', [
          {
            'id': 'plugin-config-status',
            'kind': 'info',
            'title': pluginConfigStatusText(l10n, changes, job),
            'detail': '',
            'enabled': true,
            if (statusColor != null) 'detailColor': statusColor,
          },
          if (!(job?.done ?? false)) ...[
            data.link(
              'plugin-config-discard',
              unsettled ? l10n.pluginConfigRestore : l10n.pluginConfigDiscard,
              idle ? () => unsettled ? unawaited(_rollback(ticket)) : _discard(ticket) : null,
            ),
            data.link(
              'plugin-config-save',
              failure != null ? l10n.commonRetry : l10n.commonSave,
              idle ? () => unawaited(failure != null ? _retry(ticket) : _save(ticket)) : null,
            ),
          ],
        ]),
      );
    }
    return _page(ticket, title, state, data, groups);
  }

  Widget _page(
    _Ticket ticket,
    String title,
    PluginConfigState? state,
    NativeSettingsData data,
    List<NativeRow> groups, {
    bool entrance = false,
  }) {
    final page = NativeSettingsPage(
      title: title,
      subtitle: state == null || state.local || state.hostLabel == null ? null : state.hostLabel,
      data: data,
      groups: groups,
      scope: (ticket, _query, _expanded.join('|'), _saveBusy, _resetBusy, _fieldVersion),
      onCancel: () => Navigator.of(context).maybePop(),
    );
    return DiscardGuard(
      listenable: _dirty,
      isDirty: () => _dirty.value,
      child: entrance
          ? PluginConfigAfterEntrance(
              onEntered: () {
                if (mounted) setState(() => _formShown = true);
              },
              child: page,
            )
          : DshWebOpenScope(onOpen: (target) => unawaited(_openWeb(ticket, target)), child: page),
    );
  }
}

bool _dirtyOf(PluginConfigState? state, String ns) =>
    (state?.hasDraft(ns) ?? false) && !(state?.isApplying(ns) ?? false);

/// A field sheet's writes are fenced by the exact lease that opened it. A
/// same-host value update is fine; a replaced schema, newer sheet, host round
/// trip or closed sheet cannot mutate or finish against the new page.
class _FieldLease {
  _FieldLease(
    this.ticket,
    this.token,
    this.version,
    this.schema,
    this.field,
    this.controller,
    this.l10n,
    this.current,
    this.confirm,
    this.settings,
  ) : settingsSnapshot = ticket.settings;

  final _Ticket ticket;
  final Object token;
  final int version;
  final SchemaNode schema;
  final FieldRef field;
  final PluginConfigController controller;
  final L10n l10n;
  final bool Function() current;
  final void Function() confirm;
  final EngineSettings? Function() settings;
  EngineSettings? settingsSnapshot;
}

class _FieldSource extends PluginConfigSource {
  _FieldSource(this.lease) : super(lease.ticket.ns);

  final _FieldLease lease;

  @override
  EngineSettings? watch(WidgetRef ref) => lease.current() ? lease.settings() : null;

  @override
  T select<T>(WidgetRef ref, T Function(EngineSettings? settings) selector) => selector(watch(ref));

  @override
  SettingsEditor editor(WidgetRef ref, EngineSettings snapshot) => _GuardedEditor(lease);

  @override
  String secretSetLabel(L10n l10n) => l10n.pluginConfigSecretSet;

  @override
  String secretUnsetLabel(L10n l10n) => l10n.commonNotSet;
}

class _GuardedEditor implements SettingsEditor {
  const _GuardedEditor(this.lease);

  final _FieldLease lease;

  bool get _current => lease.current();

  @override
  void clearError(FieldRef field) {
    if (!_current || field != lease.field) return;
    lease.controller.clearError(field);
    lease.confirm();
  }

  @override
  Future<bool> set(FieldRef field, Object? value, {Object? fallback}) async {
    if (!_current || field != lease.field) return false;
    final ok = await lease.controller.set(field, value, fallback: fallback);
    lease.confirm();
    return ok;
  }

  @override
  Future<bool> reset(FieldRef field) async {
    if (!_current || field != lease.field) return false;
    final ok = await lease.controller.reset(field);
    lease.confirm();
    return ok;
  }

  @override
  Future<void> setSecret(FieldRef field, String value) async {
    if (!_current || field != lease.field) return Future.error(EngineSettingsFailure(lease.l10n.commonSaveFailed));
    await lease.controller.setSecret(field, value);
    lease.confirm();
  }

  @override
  Future<void> clearSecret(FieldRef field) async {
    if (!_current || field != lease.field) return Future.error(EngineSettingsFailure(lease.l10n.commonSaveFailed));
    await lease.controller.clearSecret(field);
    lease.confirm();
  }
}
