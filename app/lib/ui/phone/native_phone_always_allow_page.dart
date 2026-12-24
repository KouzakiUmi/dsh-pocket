import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../../state/phone_state.dart';
import '../common/app_dialog.dart';
import '../common/app_sheet.dart';
import '../common/brief_notice.dart';
import '../common/native_action_panel.dart';
import '../settings/native_settings_page.dart';
import '../theme/app_icons.dart';
import 'always_allow_page.dart';

/// Android mirror of the Flutter 始终允许 page. Dart keeps `phoneProvider`,
/// refresh, the risk and package dialogs and every write; Kotlin only renders
/// translated display fields and positional row ids (never package ids).
class NativePhoneAlwaysAllowPage extends ConsumerStatefulWidget {
  const NativePhoneAlwaysAllowPage({super.key});

  @override
  ConsumerState<NativePhoneAlwaysAllowPage> createState() => _NativePhoneAlwaysAllowPageState();
}

class _NativePhoneAlwaysAllowPageState extends ConsumerState<NativePhoneAlwaysAllowPage> {
  bool _busy = false;
  int _generation = 1;

  PhoneController get _phone => ref.read(phoneProvider.notifier);

  @override
  void initState() {
    super.initState();
    // A host or connection change retires every captured row callback, even
    // when the page later returns to the same host.
    ref.listenManual(activeHostProvider, (_, _) => _generation++);
    ref.listenManual(activeConnectionProvider, (_, _) => _generation++);
    // Fresh: the lists may have changed since the provider's last read.
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted) unawaited(_phone.refresh());
    });
  }

  /// Same route generation, host and connection as the caller captured.
  bool _owns(int generation, HostRef host, Object? connection) =>
      mounted &&
      generation == _generation &&
      ref.read(activeHostProvider) == host &&
      identical(ref.read(activeConnectionProvider).value, connection);

  /// A row action additionally belongs to the current `policies` snapshot and
  /// is only accepted while no write is in flight.
  bool _actionable(int generation, HostRef host, Object? connection, PhonePolicies? policies) =>
      !_busy &&
      policies != null &&
      _owns(generation, host, connection) &&
      identical(ref.read(phoneProvider).policies, policies);

  Future<void> _setEnabled(bool value, int generation, HostRef host, Object? connection) async {
    if (_busy || !_owns(generation, host, connection)) return;
    final policies = ref.read(phoneProvider).policies;
    if (policies == null) return;
    if (value) {
      final l10n = context.l10n;
      final confirmed = await showAppDialog<bool>(
        context: context,
        builder: (dialog) => AlertDialog(
          content: Text(l10n.phoneAlwaysAllowWarning),
          actions: [
            TextButton(onPressed: () => Navigator.pop(dialog, false), child: Text(l10n.commonCancel)),
            FilledButton(onPressed: () => Navigator.pop(dialog, true), child: Text(l10n.phoneAlwaysAllowConfirm)),
          ],
        ),
      );
      if (confirmed != true || _busy || !_owns(generation, host, connection)) return;
    }
    // Read again after the dialog: another write may have landed meanwhile.
    final current = ref.read(phoneProvider).policies;
    if (current == null) return;
    await _write(enabled: value, packages: current.alwaysAllowPackages);
  }

  Future<void> _remove(String package, int generation, HostRef host, Object? connection) async {
    if (_busy || !_owns(generation, host, connection)) return;
    final policies = ref.read(phoneProvider).policies;
    if (policies == null) return;
    await _write(enabled: policies.alwaysAllowEnabled, packages: [...policies.alwaysAllowPackages]..remove(package));
  }

  Future<void> _add(int generation, HostRef host, Object? connection) async {
    if (_busy || !_owns(generation, host, connection)) return;
    final policies = ref.read(phoneProvider).policies;
    if (policies == null) return;
    final picked = await showAppDialog<String>(context: context, builder: (_) => const PhoneAlwaysAllowAddDialog());
    if (picked == null || _busy || !_owns(generation, host, connection)) return;
    final current = ref.read(phoneProvider).policies;
    if (current == null || current.alwaysAllowPackages.contains(picked)) return;
    await _write(enabled: true, packages: [...current.alwaysAllowPackages, picked]);
  }

  Future<void> _write({required bool enabled, required List<String> packages}) async {
    if (_busy) return;
    setState(() {
      _busy = true;
      _generation++;
    });
    final ok = await _phone.setAlwaysAllow(enabled: enabled, packages: packages);
    if (!mounted) return;
    setState(() {
      _busy = false;
      _generation++;
    });
    if (!ok) showBriefNotice(context, context.l10n.phoneAlwaysAllowSaveFailed);
  }

  /// A native row has no trailing button, so tapping an app opens its 移除 action
  /// on the shared native action panel. The package stays in Dart closures only.
  void _showRemoveMenu(int index, String label, String package, int generation, HostRef host, Object? connection) {
    unawaited(
      showAppSheet<void>(
        context,
        builder: (sheet) {
          final l10n = sheet.l10n;
          bool current() => !_busy && _owns(generation, host, connection) && ModalRoute.of(sheet)?.isCurrent == true;
          return SafeArea(
            top: false,
            child: NativeActionPanel(
              title: label,
              busy: _busy,
              scope: (generation, host, connection, index, _busy),
              groups: [
                PanelActionGroup([
                  PanelAction(
                    l10n.phoneAlwaysAllowRemove,
                    () {
                      if (!current()) return;
                      Navigator.of(sheet).pop();
                      unawaited(_remove(package, generation, host, connection));
                    },
                    icon: AppIcons.remove,
                    danger: true,
                  ),
                ]),
              ],
            ),
          );
        },
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final state = ref.watch(phoneProvider);
    final policies = state.policies;
    final on = policies?.alwaysAllowEnabled ?? false;
    final packages = policies?.alwaysAllowPackages ?? const <String>[];
    final host = ref.watch(activeHostProvider);
    final connection = ref.watch(activeConnectionProvider).value;
    final generation = _generation;
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];

    bool current() => !_busy && _owns(generation, host, connection);

    if (!state.loaded) {
      groups.add(data.group('state', '', [data.info('loading', l10n.phoneControlLoading, '')]));
    } else {
      final toggle = data.switchRow(
        'always-allow-row',
        l10n.phoneAlwaysAllowTitle,
        l10n.phoneAlwaysAllowSwitchHint,
        on,
        policies == null || _busy
            ? null
            : (value) async {
                if (_actionable(generation, host, connection, policies)) {
                  await _setEnabled(value, generation, host, connection);
                }
              },
      );
      toggle['icon'] = AppIcons.unlocks.codePoint;
      // Only the authoritative phoneProvider state turns the switch on.
      toggle['awaitConfirmation'] = true;
      groups.add(data.group('switch', '', [toggle]));

      if (on && policies != null) {
        groups.add(
          data.group('apps', '', [
            if (packages.isEmpty)
              data.info('always-allow-empty', l10n.phoneAlwaysAllowEmpty, '')
            else
              for (final (index, package) in packages.indexed)
                {
                  ...data.link(
                    'always-allow-$index',
                    policies.labelFor(package),
                    _busy
                        ? null
                        : () {
                            if (!_actionable(generation, host, connection, policies)) return;
                            _showRemoveMenu(index, policies.labelFor(package), package, generation, host, connection);
                          },
                    detail: policies.labelFor(package) == package ? null : package,
                  ),
                  'icon': AppIcons.allowed.codePoint,
                },
          ]),
        );
        groups.add(
          data.group('add', '', [
            {
              ...data.link(
                'always-allow-add',
                l10n.phoneAlwaysAllowAdd,
                _busy
                    ? null
                    : () {
                        if (_actionable(generation, host, connection, policies)) {
                          unawaited(_add(generation, host, connection));
                        }
                      },
              ),
              'icon': AppIcons.add.codePoint,
            },
          ]),
        );
      }
    }

    return NativeSettingsPage(
      title: l10n.phoneAlwaysAllowTitle,
      data: data,
      scope: (host, connection, state.loaded, policies, _busy, _generation),
      groups: groups,
      onCancel: () => Navigator.of(context).maybePop(),
    );
  }
}
