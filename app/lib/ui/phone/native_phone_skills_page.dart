// Android mirror of PhoneSkillsPage. Dart keeps the skill listing, import,
// learning switch, every write and all stale-callback ownership; Kotlin only
// renders translated rows under stable positional ids.
import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../phone/phone_channel.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../../state/phone_skills_state.dart';
import '../../state/phone_state.dart' show phoneChannelProvider;
import '../../state/sessions_state.dart';
import '../common/app_sheet.dart';
import '../common/brief_notice.dart';
import '../common/native_action_panel.dart';
import '../settings/native_settings_page.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'phone_skill_chat.dart';
import 'phone_skill_detail_page.dart';
import 'phone_skill_import.dart';
import 'phone_skills_page.dart';

typedef _SkillsTicket = ({
  int generation,
  HostRef host,
  Object? connection,
  PhoneChannel channel,
  AsyncValue<PhoneSkillListing> listingState,
  _Tab tab,
  Set<String> hidden,
});

enum _Tab { mine, drafts }

class NativePhoneSkillsPage extends ConsumerStatefulWidget {
  const NativePhoneSkillsPage({super.key, this.drafts = false});

  final bool drafts;

  @override
  ConsumerState<NativePhoneSkillsPage> createState() => _NativePhoneSkillsPageState();
}

class _NativePhoneSkillsPageState extends ConsumerState<NativePhoneSkillsPage> {
  late _Tab _tab = widget.drafts ? _Tab.drafts : _Tab.mine;
  bool _importing = false;
  Set<String> _busySkills = const {};
  Set<String> _busyDrafts = const {};
  int _generation = 0;

  @override
  void initState() {
    super.initState();
    // A first visit already reads native state; a later visit refreshes the cached listing.
    if (ref.exists(phoneSkillsProvider)) {
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (mounted) ref.invalidate(phoneSkillsProvider);
      });
    }
    // A host or connection change retires every captured row callback and
    // in-flight result, even when the page later returns to the same identity.
    ref.listenManual(activeHostProvider, (_, _) => _retire());
    ref.listenManual(activeConnectionProvider, (_, _) => _retire());
  }

  void _retire() {
    _generation++;
    _importing = false;
    _busySkills = const {};
    _busyDrafts = const {};
  }

  bool _owns(_SkillsTicket ticket) =>
      mounted &&
      ticket.generation == _generation &&
      ref.read(activeHostProvider) == ticket.host &&
      identical(ref.read(activeConnectionProvider).value, ticket.connection) &&
      identical(ref.read(phoneChannelProvider), ticket.channel);

  bool _sameListing(_SkillsTicket ticket) => identical(ref.read(phoneSkillsProvider), ticket.listingState);

  bool _baseCurrent(_SkillsTicket ticket) => _owns(ticket) && _sameListing(ticket);

  bool _pageCurrent(_SkillsTicket ticket) =>
      _baseCurrent(ticket) &&
      ticket.tab == _tab &&
      identical(ref.read(hiddenSkillDraftsProvider), ticket.hidden) &&
      ModalRoute.of(context)?.isCurrent == true;

  // Discarding intentionally changes the hidden set as soon as its undo bar is
  // shown; that own change must not retire the pending write.
  bool _discardCurrent(_SkillsTicket ticket) =>
      _baseCurrent(ticket) && ticket.tab == _tab && ModalRoute.of(context)?.isCurrent == true;

  bool _resultCurrent(_SkillsTicket ticket) =>
      _owns(ticket) && ticket.tab == _tab && ModalRoute.of(context)?.isCurrent == true;

  void _notice(String text) {
    if (mounted) showBriefNotice(context, text);
  }

  Future<void> _setLearn(_SkillsTicket ticket, bool on) async {
    if (!_pageCurrent(ticket)) return;
    try {
      await ref.read(phoneSkillsProvider.notifier).setLearn(on);
    } on PhoneSkillException catch (e) {
      if (_resultCurrent(ticket)) _notice(skillErrorText(context, e));
    }
  }

  Future<void> _importSkill(_SkillsTicket ticket) async {
    if (_importing || !_pageCurrent(ticket)) return;
    final route = ModalRoute.of(context);
    final l10n = context.l10n;
    var writing = false;
    setState(() => _importing = true);
    bool current() => _baseCurrent(ticket) && ticket.tab == _tab && route?.isCurrent == true;
    try {
      final markdown = await pickSkillMarkdown();
      if (markdown == null || !current()) return;
      final preview = await ref.read(phoneChannelProvider).previewSkillImport(markdown);
      if (!current()) return;
      final confirmed = await confirmSkillImport(context, preview);
      if (confirmed != true || !current()) return;
      writing = true;
      final skill = await ref.read(phoneSkillsProvider.notifier).importMarkdown(markdown);
      if (!_resultCurrent(ticket)) return;
      final listing = ref.read(phoneSkillsProvider).value;
      if (listing == null || !listing.skills.any((item) => item.name == skill.name)) return;
      setState(() => _tab = _Tab.mine);
      _notice(l10n.phoneSkillImportDone);
    } on SkillImportFileProblem catch (e) {
      if (_resultCurrent(ticket)) _notice(skillImportProblemText(context, e));
    } on PhoneSkillException catch (e) {
      if (!_resultCurrent(ticket)) return;
      _notice(switch (e.code) {
        'invalid' => l10n.phoneSkillImportInvalid,
        'duplicate' => l10n.phoneSkillImportDuplicate,
        'io' when writing => l10n.phoneSkillImportCheckList,
        _ => skillErrorText(context, e),
      });
    } finally {
      if (mounted && ticket.generation == _generation) setState(() => _importing = false);
    }
  }

  Future<void> _openDetail(_SkillsTicket ticket, PhoneSkill skill, {bool afterPanel = false}) async {
    if (afterPanel) await WidgetsBinding.instance.endOfFrame;
    if (!_pageCurrent(ticket)) return;
    await Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => PhoneSkillDetailPage(name: skill.name)));
  }

  Future<void> _setEnabled(_SkillsTicket ticket, PhoneSkill skill, bool on) async {
    if (_busySkills.contains(skill.name) || !_pageCurrent(ticket)) return;
    setState(() => _busySkills = {..._busySkills, skill.name});
    Feel.toggle(on);
    try {
      await ref.read(phoneSkillsProvider.notifier).setEnabled(skill.name, on);
    } on PhoneSkillException catch (e) {
      if (_resultCurrent(ticket)) _notice(skillErrorText(context, e));
    } finally {
      if (mounted && ticket.generation == _generation) {
        setState(() => _busySkills = {..._busySkills}..remove(skill.name));
      }
    }
  }

  Future<void> _deleteSkill(_SkillsTicket ticket, String name, String display) async {
    if (!_pageCurrent(ticket)) return;
    await confirmDeleteSkill(context, ref, name, display, canDelete: () => _pageCurrent(ticket));
  }

  void _showTabPanel(_SkillsTicket ticket, String draftsLabel) {
    if (!_pageCurrent(ticket)) return;
    unawaited(
      showAppSheet<void>(
        context,
        builder: (sheet) {
          final selected = _tab;
          bool current() =>
              _baseCurrent(ticket) &&
              ticket.tab == _tab &&
              identical(ref.read(hiddenSkillDraftsProvider), ticket.hidden) &&
              ModalRoute.of(sheet)?.isCurrent == true;
          final l10n = sheet.l10n;
          return SafeArea(
            top: false,
            child: NativeActionPanel(
              title: l10n.phoneSkillsTitle,
              busy: _importing,
              scope: (ticket, selected, draftsLabel, _importing),
              groups: [
                PanelActionGroup([
                  for (final (value, label) in [(_Tab.mine, l10n.phoneSkillsTabMine), (_Tab.drafts, draftsLabel)])
                    PanelAction(
                      label,
                      () {
                        if (!current()) return;
                        Navigator.of(sheet).pop();
                        WidgetsBinding.instance.addPostFrameCallback((_) {
                          if (!_pageCurrent(ticket)) return;
                          setState(() => _tab = value);
                        });
                      },
                      icon: value == selected ? AppIcons.selected : null,
                      selected: value == selected,
                    ),
                ]),
              ],
            ),
          );
        },
      ),
    );
  }

  void _showSkillPanel(_SkillsTicket ticket, PhoneSkill skill) {
    if (_busySkills.contains(skill.name) || !_pageCurrent(ticket)) return;
    unawaited(
      showAppSheet<void>(
        context,
        builder: (sheet) {
          final l10n = sheet.l10n;
          bool current() =>
              _baseCurrent(ticket) &&
              ticket.tab == _tab &&
              identical(ref.read(hiddenSkillDraftsProvider), ticket.hidden) &&
              ModalRoute.of(sheet)?.isCurrent == true;
          final on = skill.state != PhoneSkillState.suspended;
          return SafeArea(
            top: false,
            child: NativeActionPanel(
              title: skill.display,
              detail: skillStatusLine(sheet, skill),
              busy: _busySkills.contains(skill.name),
              scope: (ticket, skill.name, on, _busySkills),
              groups: [
                PanelActionGroup([
                  PanelAction(l10n.phoneSkillUse, () {
                    if (!current()) return;
                    Navigator.of(sheet).pop();
                    unawaited(_openDetail(ticket, skill, afterPanel: true));
                  }, icon: AppIcons.openExternal),
                  PanelAction(on ? l10n.phoneDisabled : l10n.phoneSkillTurnOn, () {
                    if (!current()) return;
                    Navigator.of(sheet).pop();
                    WidgetsBinding.instance.addPostFrameCallback((_) {
                      if (_pageCurrent(ticket)) unawaited(_setEnabled(ticket, skill, !on));
                    });
                  }, icon: on ? AppIcons.pause : AppIcons.play),
                  PanelAction(
                    l10n.phoneSkillDelete,
                    () {
                      if (!current()) return;
                      Navigator.of(sheet).pop();
                      WidgetsBinding.instance.addPostFrameCallback((_) {
                        if (_pageCurrent(ticket)) unawaited(_deleteSkill(ticket, skill.name, skill.display));
                      });
                    },
                    icon: AppIcons.delete,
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

  String? _targetDisplay(PhoneSkillListing listing, PhoneSkillDraft draft) {
    final target = draft.target;
    if (target == null) return null;
    return listing.skills.where((skill) => skill.name == target).firstOrNull?.display;
  }

  Future<void> _acceptDraft(_SkillsTicket ticket, PhoneSkillDraft draft) async {
    if (_busyDrafts.contains(draft.id) || !_pageCurrent(ticket)) return;
    setState(() => _busyDrafts = {..._busyDrafts, draft.id});
    try {
      final skill = await ref.read(phoneSkillsProvider.notifier).accept(draft.id);
      if (!_resultCurrent(ticket)) return;
      final listing = ref.read(phoneSkillsProvider).value;
      if (listing == null || listing.drafts.any((item) => item.id == draft.id)) return;
      _notice(context.l10n.phoneSkillAccepted(skill.display));
    } on PhoneSkillException catch (e) {
      if (!_resultCurrent(ticket)) return;
      final stillPresent = ref.read(phoneSkillsProvider).value?.drafts.any((item) => item.id == draft.id) ?? false;
      if (stillPresent) _notice(skillErrorText(context, e));
    } finally {
      if (mounted && ticket.generation == _generation) {
        setState(() => _busyDrafts = {..._busyDrafts}..remove(draft.id));
      }
    }
  }

  Future<void> _editDraft(_SkillsTicket ticket, PhoneSkillDraft draft, {bool afterPanel = false}) async {
    if (afterPanel) await WidgetsBinding.instance.endOfFrame;
    if (!_pageCurrent(ticket)) return;
    await Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => PhoneSkillEditPage.draft(draft: draft)));
  }

  Future<void> _openSource(_SkillsTicket ticket, PhoneSkillDraft draft, {bool afterPanel = false}) async {
    if (afterPanel) await WidgetsBinding.instance.endOfFrame;
    if (!_pageCurrent(ticket)) return;
    final source = draft.from.sessionId;
    await openLocalPhoneSkillChat(context, (container) {
      container.read(currentSessionProvider.notifier).select(source);
    });
  }

  Future<void> _discardDraft(_SkillsTicket ticket, PhoneSkillDraft draft) async {
    if (_busyDrafts.contains(draft.id) || !_pageCurrent(ticket)) return;
    setState(() => _busyDrafts = {..._busyDrafts, draft.id});
    try {
      await discardPhoneSkillDraft(ref: ref, context: context, draft: draft, mayDiscard: () => _discardCurrent(ticket));
    } finally {
      if (mounted && ticket.generation == _generation) {
        setState(() => _busyDrafts = {..._busyDrafts}..remove(draft.id));
      }
    }
  }

  void _showDraftPanel(_SkillsTicket ticket, PhoneSkillListing listing, PhoneSkillDraft draft) {
    if (_busyDrafts.contains(draft.id) || !_pageCurrent(ticket)) return;
    unawaited(
      showAppSheet<void>(
        context,
        builder: (sheet) {
          final l10n = sheet.l10n;
          final update = draft.kind == PhoneSkillDraftKind.update;
          final title = update
              ? l10n.phoneSkillUpdateTitle(_targetDisplay(listing, draft) ?? draft.display)
              : l10n.phoneSkillLearnedTitle;
          bool current() =>
              _baseCurrent(ticket) &&
              ticket.tab == _tab &&
              identical(ref.read(hiddenSkillDraftsProvider), ticket.hidden) &&
              ModalRoute.of(sheet)?.isCurrent == true;
          return SafeArea(
            top: false,
            child: NativeActionPanel(
              title: title,
              detail: draft.display,
              busy: _busyDrafts.contains(draft.id),
              scope: (ticket, draft.id, update, _busyDrafts),
              groups: [
                PanelActionGroup([
                  PanelAction(update ? l10n.phoneSkillAcceptUpdate : l10n.phoneSkillAccept, () {
                    if (!current()) return;
                    Navigator.of(sheet).pop();
                    WidgetsBinding.instance.addPostFrameCallback((_) {
                      if (_pageCurrent(ticket)) unawaited(_acceptDraft(ticket, draft));
                    });
                  }, icon: AppIcons.done),
                  PanelAction(l10n.phoneSkillEditDraft, () {
                    if (!current()) return;
                    Navigator.of(sheet).pop();
                    unawaited(_editDraft(ticket, draft, afterPanel: true));
                  }, icon: AppIcons.edit),
                  PanelAction(l10n.phoneSkillOpenSource, () {
                    if (!current()) return;
                    Navigator.of(sheet).pop();
                    unawaited(_openSource(ticket, draft, afterPanel: true));
                  }, icon: AppIcons.chat),
                  PanelAction(
                    l10n.phoneSkillDiscard,
                    () {
                      if (!current()) return;
                      Navigator.of(sheet).pop();
                      WidgetsBinding.instance.addPostFrameCallback((_) {
                        if (_pageCurrent(ticket)) unawaited(_discardDraft(ticket, draft));
                      });
                    },
                    icon: AppIcons.delete,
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

  static int _byState(PhoneSkill a, PhoneSkill b) {
    int rank(PhoneSkill skill) => switch (skill.state) {
      PhoneSkillState.active => 0,
      PhoneSkillState.trial => 1,
      PhoneSkillState.suspended => 2,
    };
    final byRank = rank(a).compareTo(rank(b));
    if (byRank != 0) return byRank;
    final byUses = b.uses.compareTo(a.uses);
    return byUses != 0 ? byUses : a.name.compareTo(b.name);
  }

  String? _appLabel(List<String> apps) {
    if (apps.isEmpty) return null;
    return ref.watch(phoneAppInfoProvider(appInfoKey(apps))).value?[apps.first]?.label;
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final listing = ref.watch(phoneSkillsProvider);
    final data = listing.value;
    final hidden = ref.watch(hiddenSkillDraftsProvider);
    final host = ref.watch(activeHostProvider);
    final connection = ref.watch(activeConnectionProvider).value;
    final channel = ref.watch(phoneChannelProvider);
    final _SkillsTicket ticket = (
      generation: _generation,
      host: host,
      connection: connection,
      channel: channel,
      listingState: listing,
      tab: _tab,
      hidden: hidden,
    );
    final settings = NativeSettingsData(l10n);
    final colors = DshColors.of(context);
    final accent = Theme.of(context).colorScheme.primary.toARGB32();
    final muted = colors.textTertiary.toARGB32();
    final danger = colors.danger.toARGB32();
    final success = colors.success.toARGB32();
    final groups = <NativeRow>[];

    if (data == null) {
      groups.add(
        settings.group('phone-skills-status', '', [
          if (listing.hasError) ...[
            {
              ...settings.info('phone-skills-error', l10n.phoneSkillErrorUnavailable, ''),
              'icon': AppIcons.error.codePoint,
              'tint': danger,
            },
            settings.link(
              'phone-skills-retry',
              l10n.commonRetry,
              _pageCurrent(ticket)
                  ? () {
                      if (_pageCurrent(ticket)) ref.invalidate(phoneSkillsProvider);
                    }
                  : null,
            ),
          ] else
            settings.info('phone-skills-loading', l10n.phoneNotReadyYet, ''),
        ]),
      );
      return NativeSettingsPage(
        title: l10n.phoneSkillsTitle,
        data: settings,
        scope: (ticket, listing, hidden),
        groups: groups,
        onCancel: () => Navigator.of(context).maybePop(),
      );
    }

    final draftsLabel = data.drafts.isEmpty
        ? l10n.phoneSkillsTabDraftsNone
        : l10n.phoneSkillsTabDrafts(data.drafts.length);
    final currentTabLabel = _tab == _Tab.mine ? l10n.phoneSkillsTabMine : draftsLabel;
    groups.add(
      settings.group('phone-skills-main', '', [
        {
          ...settings.switchRow(
            'phone-skills-learn',
            l10n.phoneSkillsLearn,
            data.learn ? l10n.phoneSkillsLearnHint : l10n.phoneSkillsLearnOffHint,
            data.learn,
            _pageCurrent(ticket) ? (on) => _setLearn(ticket, on) : null,
          ),
          'icon': AppIcons.skill.codePoint,
          // Only the next listing read turns the switch on or off.
          'awaitConfirmation': true,
        },
        {
          ...settings.link(
            'phone-skills-import',
            l10n.phoneSkillImport,
            _importing ? null : () => unawaited(_importSkill(ticket)),
            detail: l10n.phoneSkillImportHint,
          ),
          'icon': AppIcons.fileNew.codePoint,
        },
      ]),
    );
    groups.add(
      settings.group('phone-skills-tabs', '', [
        {
          ...settings.link(
            'phone-skills-tab',
            '${l10n.phoneSkillsTabMine} · $draftsLabel',
            _importing ? null : () => _showTabPanel(ticket, draftsLabel),
            detail: currentTabLabel,
          ),
          'icon': AppIcons.dropdown.codePoint,
        },
      ]),
    );

    if (_tab == _Tab.mine) {
      final skills = [...data.skills]..sort(_byState);
      groups.add(
        settings.group('phone-skills-mine', '', [
          if (skills.isEmpty)
            settings.info('phone-skills-empty', l10n.phoneSkillsEmpty, '')
          else
            for (final (index, skill) in skills.indexed) ...[
              {
                ...settings.link(
                  'phone-skills-skill-$index',
                  skill.display,
                  _busySkills.contains(skill.name) ? null : () => unawaited(_openDetail(ticket, skill)),
                  detail: skillStatusLine(context, skill),
                ),
                'icon': AppIcons.skill.codePoint,
                'tint': skill.state == PhoneSkillState.suspended ? muted : accent,
                'detailColor': skill.state == PhoneSkillState.active ? accent : muted,
                'semanticLabel': [skill.display, if (_appLabel(skill.apps) case final label?) label].join(', '),
              },
              {
                ...settings.link(
                  'phone-skills-skill-actions-$index',
                  l10n.phoneSkillUse,
                  _busySkills.contains(skill.name) ? null : () => _showSkillPanel(ticket, skill),
                  detail: skill.display,
                ),
                'icon': AppIcons.more.codePoint,
              },
            ],
          settings.info('phone-skills-footnote', l10n.phoneSkillsFootnote, ''),
        ]),
      );
      if (data.legacy.isNotEmpty) {
        groups.add(
          settings.group('phone-skills-legacy', l10n.phoneSkillLegacyTitle, [
            for (final (index, old) in data.legacy.indexed)
              {
                ...settings.link(
                  'phone-skills-legacy-$index',
                  old.name,
                  () => unawaited(_deleteSkill(ticket, old.name, old.name)),
                  detail: l10n.phoneSkillDelete,
                ),
                'icon': AppIcons.delete.codePoint,
                'tint': danger,
              },
            settings.info('phone-skills-legacy-hint', l10n.phoneSkillLegacyHint, ''),
          ]),
        );
      }
    } else {
      final drafts = [...data.drafts.where((draft) => !hidden.contains(draft.id))]
        ..sort((a, b) => b.createdAt.compareTo(a.createdAt));
      groups.add(
        settings.group('phone-skills-drafts', '', [
          if (drafts.isEmpty)
            settings.info('phone-skills-drafts-empty', l10n.phoneSkillsDraftsEmpty, '')
          else
            for (final (index, draft) in drafts.indexed) ...[
              {
                ...settings.link(
                  'phone-skills-draft-$index',
                  draft.kind == PhoneSkillDraftKind.update
                      ? l10n.phoneSkillUpdateTitle(_targetDisplay(data, draft) ?? draft.display)
                      : l10n.phoneSkillLearnedTitle,
                  _busyDrafts.contains(draft.id) ? null : () => _showDraftPanel(ticket, data, draft),
                  detail: draft.display,
                ),
                'icon': AppIcons.skill.codePoint,
                'semanticLabel': [draft.display, if (_appLabel(draft.apps) case final label?) label].join(', '),
              },
              settings.info(
                'phone-skills-draft-description-$index',
                draft.description.isEmpty ? draft.display : draft.description,
                '',
              ),
              if (draft.kind == PhoneSkillDraftKind.update)
                for (final (lineIndex, line)
                    in draft.diff.where((line) => line.operation != PhoneSkillDiffOperation.unchanged).take(10).indexed)
                  {
                    ...settings.info(
                      'phone-skills-draft-diff-$index-$lineIndex',
                      '${line.operation == PhoneSkillDiffOperation.added ? '+' : '−'} ${line.text}',
                      '',
                    ),
                    'tint': line.operation == PhoneSkillDiffOperation.added ? success : danger,
                  },
            ],
        ]),
      );
    }

    return NativeSettingsPage(
      title: l10n.phoneSkillsTitle,
      data: settings,
      scope: (ticket, listing, hidden, _tab, _importing, _busySkills, _busyDrafts),
      groups: groups,
      onCancel: () => Navigator.of(context).maybePop(),
    );
  }
}
