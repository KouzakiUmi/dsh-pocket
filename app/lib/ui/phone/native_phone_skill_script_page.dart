// Android mirror of the replay-script page. Dart keeps parameter renames,
// removal, readback, app labels and stale-dialog ownership; native only renders
// the translated steps and stable positional rows.
import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../phone/phone_channel.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../../state/phone_skills_state.dart';
import '../../state/phone_state.dart' show phoneChannelProvider;
import '../bots/bot_sheets.dart';
import '../common/app_dialog.dart';
import '../common/brief_notice.dart';
import '../settings/native_settings_page.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'phone_skill_script_text.dart';
import 'phone_skills_page.dart';

typedef _ScriptTicket = ({
  int generation,
  HostRef host,
  Object? connection,
  PhoneChannel channel,
  AsyncValue<PhoneSkill> detail,
  AsyncValue<PhoneSkillListing> listing,
  PhoneSkill skill,
});

class NativePhoneSkillScriptPage extends ConsumerStatefulWidget {
  const NativePhoneSkillScriptPage({super.key, required this.name});

  final String name;

  @override
  ConsumerState<NativePhoneSkillScriptPage> createState() => _NativePhoneSkillScriptPageState();
}

class _NativePhoneSkillScriptPageState extends ConsumerState<NativePhoneSkillScriptPage> {
  var _generation = 0;
  var _renaming = false;
  var _removing = false;
  var _routeCurrent = true;

  @override
  void initState() {
    super.initState();
    ref.listenManual(activeHostProvider, (_, _) => _retire());
    ref.listenManual(activeConnectionProvider, (_, _) => _retire());
  }

  @override
  void didUpdateWidget(NativePhoneSkillScriptPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.name != widget.name) _retire();
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final current = ModalRoute.isCurrentOf(context) != false;
    if (!_routeCurrent && current && !_renaming && !_removing) _generation++;
    _routeCurrent = current;
  }

  void _retire() {
    _generation++;
    _renaming = false;
    _removing = false;
  }

  bool _owns(_ScriptTicket ticket) =>
      mounted &&
      ticket.generation == _generation &&
      ref.read(activeHostProvider) == ticket.host &&
      identical(ref.read(activeConnectionProvider).value, ticket.connection) &&
      identical(ref.read(phoneChannelProvider), ticket.channel);

  bool _baseCurrent(_ScriptTicket ticket) => _owns(ticket) && ModalRoute.of(context)?.isActive == true;

  bool _snapshotCurrent(_ScriptTicket ticket, {bool requireRoute = true}) =>
      _baseCurrent(ticket) &&
      identical(ref.read(phoneSkillDetailProvider(widget.name)), ticket.detail) &&
      identical(ref.read(phoneSkillsProvider), ticket.listing) &&
      (!requireRoute || ModalRoute.of(context)?.isCurrent == true);

  bool _rowCurrent(_ScriptTicket ticket) => _snapshotCurrent(ticket);

  Future<void> _rename(_ScriptTicket ticket, PhoneSkillScriptParameter parameter) async {
    if (_renaming || !_rowCurrent(ticket)) return;
    // Recheck the exact displayed object before opening the sheet.
    final detail = ref.read(phoneSkillDetailProvider(widget.name));
    if (!identical(detail, ticket.detail) || !identical(detail.value, ticket.skill)) return;
    final l10n = context.l10n;
    setState(() => _renaming = true);
    final generation = _generation;
    ModalRoute<dynamic>? sheetRoute;
    try {
      final next = (await showTextEditSheet(
        context,
        title: l10n.phoneSkillScriptRenameTitle,
        initial: parameter.name,
        hint: l10n.phoneSkillScriptRenameHint,
        onRouteChanged: (route, _) => sheetRoute = route,
      ))?.trim();
      if (!mounted) return;
      final overlayCurrent = sheetRoute?.isCurrent == true || ModalRoute.of(context)?.isCurrent == true;
      if (next == null ||
          next.isEmpty ||
          next == parameter.name ||
          !overlayCurrent ||
          !_snapshotCurrent(ticket, requireRoute: false) ||
          generation != _generation)
        return;
      await ref
          .read(phoneSkillsProvider.notifier)
          .renameScriptParameter(
            widget.name,
            parameter.name,
            next,
            expectedTarget: ticket.skill.script!.renameTarget(parameter),
          );
      if (!_baseCurrent(ticket) || generation != _generation) return;
      await ref.read(phoneSkillDetailProvider(widget.name).future);
      if (_baseCurrent(ticket) && generation == _generation) showBriefNotice(context, l10n.phoneSkillScriptRenamed);
    } on PhoneSkillException catch (e) {
      if (!mounted) return;
      final overlayCurrent = sheetRoute?.isCurrent == true || ModalRoute.of(context)?.isCurrent == true;
      if (overlayCurrent && _snapshotCurrent(ticket, requireRoute: false) && generation == _generation) {
        showBriefNotice(context, skillErrorText(context, e));
      }
    } finally {
      if (mounted && generation == _generation) setState(() => _renaming = false);
    }
  }

  Future<void> _remove(_ScriptTicket ticket) async {
    if (_removing || !_rowCurrent(ticket)) return;
    final l10n = context.l10n;
    final page = ModalRoute.of(context);
    setState(() => _removing = true);
    final generation = _generation;
    ModalRoute<dynamic>? dialogRoute;
    try {
      final yes = await showAppDialog<bool>(
        context: context,
        builder: (dialog) {
          dialogRoute = ModalRoute.of(dialog);
          return AlertDialog(
            title: Text(l10n.phoneSkillScriptRemoveTitle),
            content: Text(l10n.phoneSkillScriptRemoveBody),
            actions: [
              TextButton(onPressed: () => Navigator.pop(dialog, false), child: Text(l10n.commonCancel)),
              TextButton(
                style: TextButton.styleFrom(foregroundColor: DshColors.of(dialog).danger),
                onPressed: () => Navigator.pop(dialog, true),
                child: Text(l10n.phoneSkillScriptRemoveConfirm),
              ),
            ],
          );
        },
      );
      if (!mounted) return;
      final overlayCurrent = dialogRoute?.isCurrent == true || ModalRoute.of(context)?.isCurrent == true;
      if (yes != true ||
          !overlayCurrent ||
          !_snapshotCurrent(ticket, requireRoute: false) ||
          generation != _generation) {
        return;
      }
      await ref.read(phoneSkillsProvider.notifier).removeScript(widget.name);
      if (!_baseCurrent(ticket) || generation != _generation) return;
      await dialogRoute?.completed;
      if (!_baseCurrent(ticket) || generation != _generation) return;
      showBriefNotice(context, l10n.phoneSkillScriptRemoved);
      // Never pop a route opened above this page while removal was in flight.
      if (page == null || !page.isActive || !page.isCurrent) return;
      final navigator = Navigator.of(context);
      navigator.popUntil((route) => route == page);
      navigator.pop();
    } on PhoneSkillException catch (e) {
      if (!mounted) return;
      final overlayCurrent = dialogRoute?.isCurrent == true || ModalRoute.of(context)?.isCurrent == true;
      if (overlayCurrent && _snapshotCurrent(ticket, requireRoute: false) && generation == _generation) {
        showBriefNotice(context, skillErrorText(context, e));
      }
    } finally {
      if (mounted && generation == _generation) setState(() => _removing = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final detail = ref.watch(phoneSkillDetailProvider(widget.name));
    final listing = ref.watch(phoneSkillsProvider);
    final skill = detail.hasError ? null : detail.value;
    final host = ref.watch(activeHostProvider);
    final connection = ref.watch(activeConnectionProvider).value;
    final channel = ref.watch(phoneChannelProvider);
    final generation = _generation;
    final settings = NativeSettingsData(l10n);
    final groups = <NativeRow>[];
    final script = skill?.script;

    if (skill == null || script == null) {
      groups.add(
        settings.group('phone-skill-script-state', '', [
          if (detail.hasError)
            {
              ...settings.info('phone-skill-script-error', switch (detail.error) {
                final PhoneSkillException e => skillErrorText(context, e),
                _ => l10n.phoneSkillErrorUnavailable,
              }, ''),
              'icon': AppIcons.error.codePoint,
              'tint': Theme.of(context).colorScheme.error.toARGB32(),
            }
          else if (skill != null)
            settings.info('phone-skill-script-gone', l10n.phoneSkillScriptGone, '')
          else
            settings.info('phone-skill-script-loading', l10n.phoneNotReadyYet, ''),
          if (detail.hasError)
            settings.link('phone-skill-script-retry', l10n.commonRetry, () {
              if (mounted &&
                  generation == _generation &&
                  ref.read(activeHostProvider) == host &&
                  identical(ref.read(activeConnectionProvider).value, connection) &&
                  identical(ref.read(phoneChannelProvider), channel) &&
                  identical(ref.read(phoneSkillDetailProvider(widget.name)), detail) &&
                  ModalRoute.of(context)?.isCurrent == true) {
                ref.invalidate(phoneSkillDetailProvider(widget.name));
              }
            }),
        ]),
      );
      return NativeSettingsPage(
        title: l10n.phoneSkillScriptTitle,
        data: settings,
        groups: groups,
        scope: (host, connection, channel, detail, _generation),
        onCancel: () => Navigator.of(context).maybePop(),
      );
    }

    final packages = {
      for (final app in script.apps) app.packageName,
      for (final step in script.steps)
        if (step['do'] == 'open' && step['app'] is String) step['app'] as String,
    };
    final info = packages.isEmpty ? null : ref.watch(phoneAppInfoProvider(appInfoKey(packages))).value;
    final words = ScriptStepText(l10n, appLabels: {for (final e in (info ?? const {}).entries) e.key: e.value.label});
    final _ScriptTicket ticket = (
      generation: _generation,
      host: host,
      connection: connection,
      channel: channel,
      detail: detail,
      listing: listing,
      skill: skill,
    );
    final idle = _rowCurrent(ticket);
    List<NativeRow> stepRows() {
      final rows = <NativeRow>[];
      for (final (index, step) in script.steps.indexed) {
        final (action, expect) = words.describe(step);
        rows.add(settings.info('phone-skill-script-step-$index', '${index + 1}. $action', ''));
        if (expect != null) rows.add(settings.info('phone-skill-script-expect-$index', expect, ''));
      }
      return rows;
    }

    groups.addAll([
      if (script.parameters.isNotEmpty)
        settings.group('phone-skill-script-parameters', l10n.phoneSkillScriptParameters, [
          for (final (index, parameter) in script.parameters.indexed)
            {
              ...settings.link(
                'phone-skill-script-parameter-$index',
                '〔${parameter.name}〕',
                idle && !_renaming ? () => unawaited(_rename(ticket, parameter)) : null,
                detail: parameter.label.isEmpty || parameter.label == parameter.name
                    ? null
                    : l10n.phoneSkillScriptParamFrom(parameter.label),
              ),
              'icon': AppIcons.edit.codePoint,
            },
        ]),
      settings.group('phone-skill-script-steps', l10n.phoneSkillScriptStepsTitle, [...stepRows()]),
      settings.group('phone-skill-script-note', '', [
        settings.info(
          'phone-skill-script-note-text',
          [l10n.phoneSkillScriptNote, if (skill.needsRelearn) l10n.phoneSkillScriptRelearn].join('\n'),
          '',
        ),
      ]),
      settings.group('phone-skill-script-actions', '', [
        {
          ...settings.link(
            'phone-skill-script-remove',
            l10n.phoneSkillScriptRemove,
            idle && !_removing ? () => unawaited(_remove(ticket)) : null,
          ),
          'icon': AppIcons.close.codePoint,
          'tint': Theme.of(context).colorScheme.error.toARGB32(),
        },
      ]),
    ]);
    return NativeSettingsPage(
      title: l10n.phoneSkillScriptTitle,
      data: settings,
      scope: (ticket, info, _renaming, _removing),
      groups: groups,
      onCancel: () => Navigator.of(context).maybePop(),
    );
  }
}
