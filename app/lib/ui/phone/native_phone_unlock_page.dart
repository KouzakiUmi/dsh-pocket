import 'dart:async';

import 'package:flutter/foundation.dart' show listEquals, mapEquals, setEquals;
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../../state/phone_state.dart';
import '../common/brief_notice.dart';
import '../settings/native_settings_page.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'app_rules_page.dart';
import 'phone_unlock_page.dart';

/// Android mirror of [PhoneUnlockPage]. Dart keeps the policy snapshot, task
/// guard, confirmation route, writes and notices. Kotlin only renders translated
/// rows; the hold-to-confirm page deliberately remains Flutter.
class NativePhoneUnlockPage extends ConsumerStatefulWidget {
  const NativePhoneUnlockPage({super.key});

  @override
  ConsumerState<NativePhoneUnlockPage> createState() => _NativePhoneUnlockPageState();
}

class _NativePhoneUnlockPageState extends ConsumerState<NativePhoneUnlockPage> {
  /// The one rule being switched off. Enabling is owned by the confirmation page.
  PhoneUnlock? _busy;
  int _generation = 1;

  PhoneController get _phone => ref.read(phoneProvider.notifier);

  @override
  void initState() {
    super.initState();
    // Returning to the same host does not revive callbacks from before a switch.
    ref.listenManual(activeHostProvider, (_, _) => _generation++);
    ref.listenManual(activeConnectionProvider, (_, _) => _generation++);
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted) unawaited(_phone.refresh());
    });
  }

  /// Same page generation, host and connection identity as the captured row.
  bool _owns(int generation, HostRef host, Object? connection) =>
      mounted &&
      generation == _generation &&
      ref.read(activeHostProvider) == host &&
      identical(ref.read(activeConnectionProvider).value, connection);

  /// Same task-busy snapshot too: an old row cannot act after the task changes.
  bool _navigation(int generation, HostRef host, Object? connection, PhonePolicies? policies, bool busyTask) =>
      _busy == null &&
      _owns(generation, host, connection) &&
      ref.read(phoneProvider).status.anyTaskBusy == busyTask &&
      identical(ref.read(phoneProvider).policies, policies);

  /// Same policy instance too: a provider refresh retires every old row closure.
  bool _actionable(int generation, HostRef host, Object? connection, PhonePolicies policies, bool busyTask) =>
      _navigation(generation, host, connection, policies, busyTask);

  /// The confirmation page necessarily replaces `policies` with the result of
  /// its write. Accept only that exact single-rule transition, never another
  /// refresh, host round-trip or unrelated policy change while it was open.
  bool _confirmedSnapshot(PhonePolicies before, PhoneUnlock unlock, PhonePolicies after) =>
      after.unlocks.contains(unlock) &&
      setEquals(after.unlocks, {...before.unlocks, unlock}) &&
      listEquals(after.denyPackages, before.denyPackages) &&
      listEquals(after.confirmEveryWritePackages, before.confirmEveryWritePackages) &&
      after.alwaysAllowEnabled == before.alwaysAllowEnabled &&
      listEquals(after.alwaysAllowPackages, before.alwaysAllowPackages) &&
      mapEquals(after.labels, before.labels) &&
      listEquals(after.defaultDeny, before.defaultDeny) &&
      listEquals(after.defaultConfirm, before.defaultConfirm) &&
      after.confirmMode == before.confirmMode &&
      after.localOcrEnabled == before.localOcrEnabled &&
      after.autoDismissEnabled == before.autoDismissEnabled;

  Future<void> _set(
    PhoneUnlock unlock,
    bool on,
    int generation,
    HostRef host,
    Object? connection,
    PhonePolicies policies,
    bool busyTask,
  ) async {
    if (!_actionable(generation, host, connection, policies, busyTask)) return;
    if (on) {
      final l10n = context.l10n;
      // Read afresh: a task may have started after this row was rendered.
      if (ref.read(phoneProvider).status.anyTaskBusy) {
        showBriefNotice(context, l10n.phoneUnlockBusy);
        return;
      }
      final done = await Navigator.of(context)
          .push<bool>(MaterialPageRoute(builder: (_) => PhoneUnlockConfirmPage(unlock: unlock)));
      if (!mounted || done != true || _busy != null || !_owns(generation, host, connection)) return;
      final current = ref.read(phoneProvider).policies;
      if (current == null || !_confirmedSnapshot(policies, unlock, current)) return;
      showBriefNotice(context, l10n.phoneUnlockOnNotice(unlock.label(l10n)));
      return;
    }
    await _writeOff(unlock, generation, host, connection);
  }

  Future<void> _writeOff(PhoneUnlock unlock, int generation, HostRef host, Object? connection) async {
    if (_busy != null || !_owns(generation, host, connection)) return;
    final l10n = context.l10n;
    setState(() {
      _busy = unlock;
      _generation++;
    });
    final writeGeneration = _generation;
    final ok = await _phone.setUnlock(unlock, false);
    if (!mounted) return;
    final stillOwned = _owns(writeGeneration, host, connection);
    setState(() {
      _busy = null;
      _generation++;
    });
    // A host/connection change while the native write was in flight retires its notice.
    if (!stillOwned) return;
    showBriefNotice(context, ok ? l10n.phoneUnlockOffNotice(unlock.label(l10n)) : l10n.phoneConfirmSaveFailed);
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final state = ref.watch(phoneProvider);
    final policies = state.policies;
    final busyTask = state.status.anyTaskBusy;
    final host = ref.watch(activeHostProvider);
    final connection = ref.watch(activeConnectionProvider).value;
    final generation = _generation;
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];
    final warning = DshColors.of(context).warning.toARGB32();

    if (busyTask) {
      groups.add(data.group('unlock-warning', '', [data.info('unlock-busy', l10n.phoneUnlockBusy, '')]));
    }

    if (!state.loaded) {
      groups.add(data.group('unlock-loading', '', [data.info('loading', l10n.phoneControlLoading, '')]));
    } else {
      groups.add(
        data.group('unlocks', '', [
          for (final unlock in PhoneUnlock.values)
            if (policies == null || _busy != null)
              {
                ...data.switchRow(
                  'unlock-${unlock.name}',
                  unlock.label(l10n),
                  unlock.hint(l10n),
                  policies?.unlocks.contains(unlock) ?? false,
                  null,
                ),
                'icon': unlock.icon.codePoint,
                'awaitConfirmation': true,
                if (policies?.unlocks.contains(unlock) ?? false) 'tint': warning,
              }
            else
              {
                ...data.switchRow(
                  'unlock-${unlock.name}',
                  unlock.label(l10n),
                  unlock.hint(l10n),
                  policies.unlocks.contains(unlock),
                  (value) async {
                    if (_actionable(generation, host, connection, policies, busyTask)) {
                      await _set(unlock, value, generation, host, connection, policies, busyTask);
                    }
                  },
                ),
                'icon': unlock.icon.codePoint,
                'awaitConfirmation': true,
                if (policies.unlocks.contains(unlock)) 'tint': warning,
              },
        ]),
      );
      groups.add(
        data.group('unlock-banks-group', '', [
          {
            ...data.link(
              'unlock-banks',
              l10n.phoneUnlockBanks,
              _busy != null
                  ? null
                  : () {
                      if (_navigation(generation, host, connection, policies, busyTask)) {
                        unawaited(
                          Navigator.of(context)
                              .push(MaterialPageRoute<void>(builder: (_) => const PhoneAppRulesPage())),
                        );
                      }
                    },
              detail: l10n.phoneUnlockBanksHint,
            ),
            'icon': AppIcons.appRules.codePoint,
          },
        ], footer: l10n.phoneUnlockFootnote),
      );
    }

    return NativeSettingsPage(
      title: l10n.phoneUnlockTitle,
      subtitle: l10n.phoneUnlockSubtitle,
      data: data,
      scope: (host, connection, state.loaded, policies, _busy, busyTask, generation),
      groups: groups,
      onCancel: () => Navigator.of(context).maybePop(),
    );
  }
}
