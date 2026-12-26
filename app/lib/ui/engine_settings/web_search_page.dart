// 「联网搜索」, after `dsh-client-ui-settings-web-search`: the switch between
// DeepSeek Messages search (`web-search-deepseek`) and the Search / Fetch
// APIs (`web-deepseek-api`), which writes both provider selections of `web`
// together; then the selected API's key, endpoint and per-search limit. The
// key goes to the credential the selected section names.

import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../state/engine_settings_state.dart';
import '../theme/theme.dart';
import 'field_row.dart';
import 'native_engine_fields.dart';
import 'namespace_copy.dart';
import 'schema_form.dart';

/// Provider ids the switch writes, by `web` field and position.
const webSearchProviders = {
  'searchProvider': (api: 'deepseek-search-api', messages: 'deepseek-official'),
  'fetchProvider': (api: 'deepseek-fetch-api', messages: 'http'),
};

/// The `web` edits for one switch position: a target equal to the composed
/// value clears the override instead of storing a copy of it.
List<SettingsOp> webSearchSwitchOps(SettingsNamespaceView web, {required bool api}) => [
  for (final MapEntry(:key, :value) in webSearchProviders.entries)
    if (lookupPath(web.base, [key]).$2 == (api ? value.api : value.messages))
      SettingsOp.unset([key])
    else
      SettingsOp.set([key], api ? value.api : value.messages),
];

class WebSearchSettingsPage extends ConsumerWidget {
  const WebSearchSettingsPage({super.key});

  static const messagesNs = 'web-search-deepseek';
  static const apiNs = 'web-deepseek-api';
  static const webNs = 'web';

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final l10n = context.l10n;
    bool switchable(EngineSettings settings) => settings.served(webNs) && settings.served(apiNs);
    bool apiSelected(EngineSettings settings) =>
        switchable(settings) && settings.valueOf(const FieldRef(webNs, ['searchProvider'])) == 'deepseek-search-api';
    SchemaFormSection searchFields(bool api) {
      final ns = api ? apiNs : messagesNs;
      SchemaFieldSpec field(String key) => SchemaFieldSpec(
        ns,
        [key],
        copy: copyOf(ns, [key]),
        keyboardType: key == 'baseURL' ? TextInputType.url : null,
      );
      return SchemaFormSection(
        title: l10n.engineSearchDeepSeek,
        fields: [field('apiKey'), field('baseURL'), field(api ? 'count' : 'maxUses')],
      );
    }

    return EngineFormScaffold(
      title: l10n.engineSearchTitle,
      namespaces: const [messagesNs],
      nativeGroups: (context, ref, data, settings, editor) {
        final fields = _ApiSwitch._fields;
        final enabled = settings.canWrite(webNs) && !fields.any(settings.isSaving);
        final error = fields.map(settings.errorOf).nonNulls.firstOrNull;
        final layer = settings.layerOf(fields.first);
        final api = apiSelected(settings);
        return [
          if (switchable(settings))
            data.group('search-api', '', [
              data.switchRow(
                'search-provider',
                l10n.engineSearchNewApi,
                error ??
                    (layer == FieldLayer.locked
                        ? lockedHint
                        : layer == FieldLayer.user
                        ? l10n.engineFieldModified
                        : ''),
                api,
                enabled
                    ? (on) async {
                        if (!editor.active ||
                            !identical(settings, ref.read(engineSettingsProvider).value) ||
                            api == on) {
                          return;
                        }
                        _ApiSwitch.change(ref, settings, on);
                      }
                    : null,
              ),
            ]),
          ...nativeEngineGroups(context, ref, data, settings, editor, [searchFields(api)]),
        ];
      },
      builder: (context, settings) {
        final api = apiSelected(settings);
        return schemaFormGroups([
          if (switchable(settings))
            SchemaFormSection(
              children: [_ApiSwitch(settings: settings, api: api)],
            ),
          searchFields(api),
        ], settings: settings);
      },
    );
  }
}

class _ApiSwitch extends ConsumerWidget {
  const _ApiSwitch({required this.settings, required this.api});

  final EngineSettings settings;
  final bool api;

  static const _fields = [
    FieldRef(WebSearchSettingsPage.webNs, ['searchProvider']),
    FieldRef(WebSearchSettingsPage.webNs, ['fetchProvider']),
  ];

  static void change(WidgetRef ref, EngineSettings settings, bool on) {
    final web = settings[WebSearchSettingsPage.webNs]!;
    for (final f in _fields) {
      ref.read(engineSettingsProvider.notifier).clearError(f);
    }
    unawaited(
      ref
          .read(engineSettingsProvider.notifier)
          .write(WebSearchSettingsPage.webNs, webSearchSwitchOps(web, api: on), fields: _fields),
    );
  }

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final l10n = context.l10n;
    final colors = DshColors.of(context);
    final saving = _fields.any(settings.isSaving);
    final error = _fields.map(settings.errorOf).nonNulls.firstOrNull;
    final enabled = settings.canWrite(WebSearchSettingsPage.webNs) && !saving;
    final layer = settings.layerOf(_fields.first);
    void toggle(bool on) => change(ref, settings, on);

    return MergeSemantics(
      child: EngineFieldRow(
        title: l10n.engineSearchNewApi,
        subtitle: error ?? (layer == FieldLayer.locked ? lockedHint : null),
        subtitleColor: error != null ? colors.danger : null,
        badge: layer == FieldLayer.user && enabled ? modifiedBadge : null,
        enabled: enabled,
        onTap: enabled
            ? () {
                Feel.toggle(!api);
                toggle(!api);
              }
            : null,
        trailing: Switch.adaptive(value: api, onChanged: feelToggle(enabled ? toggle : null)),
      ),
    );
  }
}
