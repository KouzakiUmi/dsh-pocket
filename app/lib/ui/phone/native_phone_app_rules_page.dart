import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../../state/phone_state.dart';
import '../common/app_sheet.dart';
import '../common/native_action_panel.dart';
import '../settings/native_settings_page.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'app_rules_page.dart';

/// Android mirror of [PhoneAppRulesPage]. [phoneProvider] still owns the
/// policies, grouping, risk notes, writes and the add dialog; Kotlin only
/// renders translated display fields and returns positional row/panel actions.
/// Package names never serve as native ids.
class NativePhoneAppRulesPage extends ConsumerStatefulWidget {
  const NativePhoneAppRulesPage({super.key});

  @override
  ConsumerState<NativePhoneAppRulesPage> createState() => _NativePhoneAppRulesPageState();
}

class _NativePhoneAppRulesPageState extends ConsumerState<NativePhoneAppRulesPage> {
  bool _busy = false;
  int _generation = 0;

  @override
  void initState() {
    super.initState();
    // A host or connection change retires every captured row and panel
    // callback, even when the page later returns to the same host.
    ref.listenManual(activeHostProvider, (_, _) => _generation++);
    ref.listenManual(activeConnectionProvider, (_, _) => _generation++);
  }

  bool _sameTarget(HostRef host, Object? connection) =>
      mounted &&
      ref.read(activeHostProvider) == host &&
      identical(ref.read(activeConnectionProvider).value, connection);

  bool _current(int generation, HostRef host, Object? connection, PhonePolicies? policies) =>
      generation == _generation &&
      _sameTarget(host, connection) &&
      identical(ref.read(phoneProvider).policies, policies);

  /// After a risk note: the same page generation, target and policy snapshot,
  /// nothing written meanwhile, and the app still has the rule the person
  /// started from.
  bool _still(int generation, HostRef host, Object? connection, PhonePolicies policies, String package, AppRule from) =>
      !_busy &&
      _current(generation, host, connection, policies) &&
      ref.read(phoneProvider).policies?.ruleFor(package) == from;

  static String _groupTitle(L10n l10n, AppRule rule) => switch (rule) {
    AppRule.deny => l10n.phoneAppRuleDeny,
    AppRule.confirmEachStep => l10n.phoneAppRuleConfirm,
    AppRule.normal => l10n.phoneAppRulesChanged,
  };

  void _chooseRule(
    int generation,
    HostRef host,
    Object? connection,
    PhonePolicies policies,
    String package,
    String label,
    AppRule chosen,
    String position,
  ) {
    unawaited(
      showAppSheet<void>(
        context,
        builder: (sheet) {
          bool current() => _current(generation, host, connection, policies) && ModalRoute.of(sheet)?.isCurrent == true;
          return NativeActionPanel(
            title: label,
            scope: (generation, host, connection, policies, package, chosen, position),
            groups: [
              PanelActionGroup([
                for (final rule in AppRule.values)
                  PanelAction(
                    rule.label,
                    () {
                      if (!current()) return;
                      Navigator.of(sheet).pop();
                      if (rule != chosen) {
                        unawaited(_apply(generation, host, connection, policies, package, label, chosen, rule));
                      }
                    },
                    hint: rule.detail,
                    icon: rule == chosen ? AppIcons.selected : null,
                    selected: rule == chosen,
                  ),
              ]),
            ],
          );
        },
      ),
    );
  }

  Future<void> _apply(
    int generation,
    HostRef host,
    Object? connection,
    PhonePolicies policies,
    String package,
    String label,
    AppRule from,
    AppRule next,
  ) async {
    if (!_still(generation, host, connection, policies, package, from)) return;
    if (next.looseness > from.looseness) {
      final ok = await confirmLoosening(context, label: label, from: from);
      if (!ok || !_still(generation, host, connection, policies, package, from)) return;
    }
    await _write(package, next);
  }

  Future<void> _add(HostRef host, Object? connection) async {
    final added = await showAddAppRuleDialog(context);
    if (added == null || _busy || !_sameTarget(host, connection)) return;
    await _write(added.$1, added.$2);
  }

  Future<void> _write(String package, AppRule rule) async {
    if (_busy || !mounted) return;
    setState(() {
      _busy = true;
      _generation++;
    });
    var saved = false;
    try {
      saved = await ref.read(phoneProvider.notifier).setRule(package, rule);
    } on Object {
      saved = false;
    } finally {
      if (mounted) {
        setState(() {
          _busy = false;
          _generation++;
        });
      }
    }
    if (!saved && mounted) {
      ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(context.l10n.phoneAppRulesSaveFailed)));
    }
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final host = ref.watch(activeHostProvider);
    final connection = ref.watch(activeConnectionProvider).value;
    final state = ref.watch(phoneProvider);
    final policies = state.policies;
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];
    final generation = _generation;
    bool current() => _current(generation, host, connection, policies);

    if (policies == null) {
      groups.add(
        data.group('app-rules-state', '', [
          {
            ...data.info('app-rules-unavailable', l10n.phoneAppRulesUnavailable, l10n.phoneTryLater),
            'icon': AppIcons.appRules.codePoint,
          },
        ], footer: l10n.phoneSensitiveActionsNote),
      );
    } else {
      final packages = listedPackages(state);
      final danger = DshColors.of(context).danger.toARGB32();
      for (final rule in AppRule.values) {
        final list = [
          for (final p in packages)
            if (policies.ruleFor(p) == rule) p,
        ];
        if (list.isEmpty) continue;
        groups.add(
          data.group('app-rules-${rule.name}', _groupTitle(l10n, rule), [
            for (final (i, package) in list.indexed)
              _row(data, l10n, policies, package, rule, 'app-rule-${rule.name}-$i', danger, () {
                if (current()) {
                  _chooseRule(
                    generation,
                    host,
                    connection,
                    policies,
                    package,
                    policies.labelFor(package),
                    rule,
                    'app-rule-${rule.name}-$i',
                  );
                }
              }),
          ]),
        );
      }
      groups.add(
        data.group('app-rules-add-group', '', [
          {
            ...data.link(
              'app-rules-add',
              l10n.phoneAppRulesAdd,
              _busy || !current()
                  ? null
                  : () {
                      if (current()) unawaited(_add(host, connection));
                    },
              detail: l10n.phoneAppRulesAddHint,
            ),
            'icon': AppIcons.add.codePoint,
            'tint': Theme.of(context).colorScheme.primary.toARGB32(),
          },
        ], footer: l10n.phoneSensitiveActionsNote),
      );
    }

    return NativeSettingsPage(
      title: l10n.phoneAppRulesTitle,
      subtitle: l10n.phoneAppRulesSubtitle,
      data: data,
      scope: (host, connection, policies, state.retained, _busy, generation),
      groups: groups,
      onCancel: () => Navigator.of(context).maybePop(),
    );
  }

  NativeRow _row(
    NativeSettingsData data,
    L10n l10n,
    PhonePolicies policies,
    String package,
    AppRule rule,
    String id,
    int danger,
    VoidCallback open,
  ) {
    final label = policies.labelFor(package);
    final fallback = policies.defaultRuleFor(package);
    final changed = fallback != null && fallback != rule;
    final detail = [if (label != package) package, if (changed) l10n.phoneAppRuleDefault(fallback.label)].join(' · ');
    return {
      ...data.link(id, label, _busy ? null : open, detail: detail.isEmpty ? null : detail),
      'icon': rule.icon.codePoint,
      if (rule == AppRule.deny) 'tint': danger,
    };
  }
}
