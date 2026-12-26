// Android mirrors of the skill detail and editor. Dart keeps controllers,
// validation, channel writes and every stale-callback fence. Kotlin renders
// translated rows under stable positional ids; script bodies never cross it.
import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../phone/phone_channel.dart';
import '../../state/composer_insert.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../../state/phone_skills_state.dart';
import '../../state/phone_state.dart' show phoneChannelProvider;
import '../../state/sessions_state.dart';
import '../common/app_dialog.dart';
import '../common/brief_notice.dart';
import '../common/discard_guard.dart';
import '../settings/native_settings_page.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'phone_skill_chat.dart';
import 'phone_skill_detail_page.dart' show PhoneSkillEditPage, skillSections;
import 'phone_skill_script_page.dart';
import 'phone_skills_page.dart';

typedef _SkillDetailTicket = ({
  int generation,
  HostRef host,
  Object? connection,
  PhoneChannel channel,
  AsyncValue<PhoneSkill> detail,
  AsyncValue<PhoneSkillListing> listing,
  PhoneSkill skill,
});

class NativePhoneSkillDetailPage extends ConsumerStatefulWidget {
  const NativePhoneSkillDetailPage({super.key, required this.name});

  final String name;

  @override
  ConsumerState<NativePhoneSkillDetailPage> createState() => _NativePhoneSkillDetailPageState();
}

class _NativePhoneSkillDetailPageState extends ConsumerState<NativePhoneSkillDetailPage> {
  var _generation = 0;
  var _restoring = false;
  var _deleting = false;
  var _routeCurrent = true;

  @override
  void initState() {
    super.initState();
    ref.listenManual(activeHostProvider, (_, _) => _retire());
    ref.listenManual(activeConnectionProvider, (_, _) => _retire());
  }

  @override
  void didUpdateWidget(NativePhoneSkillDetailPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.name != widget.name) _retire();
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final current = ModalRoute.isCurrentOf(context) != false;
    if (!_routeCurrent && current && !_deleting) _generation++;
    _routeCurrent = current;
  }

  void _retire() {
    _generation++;
    _restoring = false;
    _deleting = false;
  }

  bool _owns(_SkillDetailTicket ticket) =>
      mounted &&
      ticket.generation == _generation &&
      ref.read(activeHostProvider) == ticket.host &&
      identical(ref.read(activeConnectionProvider).value, ticket.connection) &&
      identical(ref.read(phoneChannelProvider), ticket.channel);

  bool _baseCurrent(_SkillDetailTicket ticket) => _owns(ticket) && ModalRoute.of(context)?.isActive == true;

  bool _snapshotCurrent(_SkillDetailTicket ticket) =>
      _baseCurrent(ticket) &&
      identical(ref.read(phoneSkillDetailProvider(widget.name)), ticket.detail) &&
      identical(ref.read(phoneSkillsProvider), ticket.listing) &&
      ModalRoute.of(context)?.isCurrent == true;

  bool _rowCurrent(_SkillDetailTicket ticket) => _snapshotCurrent(ticket);

  Future<void> _openChild(_SkillDetailTicket ticket, Widget page) async {
    if (!_rowCurrent(ticket)) return;
    await Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => page));
  }

  Future<void> _restore(_SkillDetailTicket ticket) async {
    if (_restoring || !_rowCurrent(ticket)) return;
    final skill = ticket.skill;
    setState(() => _restoring = true);
    final generation = _generation;
    try {
      await ref.read(phoneSkillsProvider.notifier).restore(skill.name, expectedVersion: skill.history.first);
      if (!_baseCurrent(ticket) || generation != _generation) return;
      await ref.read(phoneSkillDetailProvider(widget.name).future);
      if (_baseCurrent(ticket) && generation == _generation) {
        showBriefNotice(context, context.l10n.phoneSkillRestored);
      }
    } on PhoneSkillException catch (e) {
      if (!_baseCurrent(ticket) || generation != _generation) return;
      if (e.code == 'changed') await ref.read(phoneSkillsProvider.notifier).reload();
      if (_baseCurrent(ticket) && generation == _generation) {
        showBriefNotice(context, skillErrorText(context, e));
      }
    } finally {
      if (mounted && generation == _generation) setState(() => _restoring = false);
    }
  }

  Future<void> _delete(_SkillDetailTicket ticket) async {
    if (_deleting || !_rowCurrent(ticket)) return;
    final skill = ticket.skill;
    setState(() => _deleting = true);
    final generation = _generation;
    try {
      await confirmDeleteSkill(
        context,
        ref,
        skill.name,
        skill.display,
        canDelete: () => generation == _generation && !_restoring && _snapshotCurrent(ticket),
      );
      if (!_baseCurrent(ticket) || generation != _generation || ModalRoute.of(context)?.isCurrent != true) return;
      final exists = ref.read(phoneSkillsProvider).value?.skills.any((item) => item.name == skill.name) ?? true;
      if (!exists) Navigator.of(context).pop();
    } finally {
      if (mounted && generation == _generation) setState(() => _deleting = false);
    }
  }

  void _use(_SkillDetailTicket ticket) {
    if (!_rowCurrent(ticket)) return;
    Feel.tick();
    openLocalPhoneSkillChat(context, (container) {
      final session = container.read(currentSessionProvider.notifier);
      if (session.selectionRevision == 0 && container.read(currentSessionProvider) == null) {
        session.select(null);
      }
      container.read(composerInsertProvider.notifier).request(ComposerInsert.skill(ticket.skill.name, sessionId: null));
    });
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
    final scheme = Theme.of(context).colorScheme;
    final colors = DshColors.of(context);

    if (skill == null) {
      groups.add(
        settings.group('phone-skill-detail-state', '', [
          if (detail.hasError)
            {
              ...settings.info('phone-skill-detail-error', switch (detail.error) {
                final PhoneSkillException e => skillErrorText(context, e),
                _ => l10n.phoneSkillErrorUnavailable,
              }, ''),
              'icon': AppIcons.error.codePoint,
              'tint': scheme.error.toARGB32(),
            }
          else
            settings.info('phone-skill-detail-loading', l10n.phoneNotReadyYet, ''),
          if (detail.hasError)
            settings.link('phone-skill-detail-retry', l10n.commonRetry, () {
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
        title: l10n.phoneSkillsTitle,
        data: settings,
        groups: groups,
        scope: (host, connection, channel, detail, _generation),
        onCancel: () => Navigator.of(context).maybePop(),
      );
    }

    final _SkillDetailTicket ticket = (
      generation: _generation,
      host: host,
      connection: connection,
      channel: channel,
      detail: detail,
      listing: listing,
      skill: skill,
    );
    final idle = _rowCurrent(ticket);
    VoidCallback? action(VoidCallback run) => idle
        ? () {
            if (_rowCurrent(ticket)) run();
          }
        : null;
    final sections = skill.sections;
    final script = skill.script;
    final recent = [
      for (final outcome in skill.recent)
        switch (outcome) {
          PhoneSkillOutcome.ok => l10n.phoneSkillRecentOk,
          PhoneSkillOutcome.miss => l10n.phoneSkillRecentMiss,
          PhoneSkillOutcome.unscored => l10n.phoneSkillRecentVoid,
        },
    ];
    groups.addAll([
      settings.group('phone-skill-detail-about', '', [
        {
          ...settings.info('phone-skill-detail-description', skill.description, skillStatusLine(context, skill)),
          'icon': AppIcons.skill.codePoint,
          'detailColor': skill.state == PhoneSkillState.active
              ? scheme.primary.toARGB32()
              : colors.textTertiary.toARGB32(),
        },
        settings.info(
          'phone-skill-detail-recent',
          skill.recent.isEmpty
              ? l10n.phoneSkillRecentNone
              : '${l10n.phoneSkillRecent}: ${recent.join(l10n.phoneSkillRecentSeparator)}',
          '',
        ),
      ]),
      settings.group('phone-skill-detail-when', l10n.phoneSkillFieldWhen, [
        settings.info('phone-skill-detail-when-text', skill.whenToUse.trim(), ''),
      ]),
      if (script != null)
        settings.group('phone-skill-detail-script-group', '', [
          {
            ...settings.link(
              'phone-skill-detail-script',
              l10n.phoneSkillScriptTitle,
              action(() => unawaited(_openChild(ticket, PhoneSkillScriptPage(name: skill.name)))),
              detail: [
                l10n.phoneSkillScriptStepCount(script.steps.length),
                for (final p in script.parameters) '〔${p.name}〕',
              ].join(l10n.viewListSeparator),
            ),
            'icon': AppIcons.play.codePoint,
          },
        ]),
      if (sections != null)
        for (final (index, section) in skillSections(context).indexed)
          settings.group('phone-skill-detail-section-$index', section.$1, [
            settings.info('phone-skill-detail-section-text-$index', section.$2(sections).trim(), ''),
          ]),
      settings.group('phone-skill-detail-actions', '', [
        {
          ...settings.link(
            'phone-skill-detail-edit',
            l10n.phoneSkillEditDraft,
            sections == null
                ? null
                : action(() => unawaited(_openChild(ticket, PhoneSkillEditPage.skill(skill: skill)))),
          ),
          'icon': AppIcons.edit.codePoint,
        },
        {
          ...settings.link('phone-skill-detail-use', l10n.phoneSkillUseInChat, action(() => _use(ticket))),
          'icon': AppIcons.chat.codePoint,
        },
        if (skill.history.isNotEmpty)
          {
            ...settings.link(
              'phone-skill-detail-restore',
              l10n.phoneSkillRestore,
              _restoring ? null : action(() => unawaited(_restore(ticket))),
            ),
            'icon': AppIcons.history.codePoint,
          },
        {
          ...settings.link(
            'phone-skill-detail-delete',
            l10n.phoneSkillDelete,
            _deleting ? null : action(() => unawaited(_delete(ticket))),
          ),
          'icon': AppIcons.delete.codePoint,
          'tint': scheme.error.toARGB32(),
        },
      ]),
    ]);
    return NativeSettingsPage(
      title: skill.display,
      data: settings,
      scope: (ticket, _restoring, _deleting),
      groups: groups,
      onCancel: () => Navigator.of(context).maybePop(),
    );
  }
}

typedef _SkillEditTicket = ({
  int generation,
  int revision,
  HostRef host,
  Object? connection,
  PhoneChannel channel,
  AsyncValue<PhoneSkillListing> listing,
  String signature,
});

/// Long fields open Flutter multiline dialogs so selection, composition, paste
/// and newline behaviour stay identical to the retained editor.
class NativePhoneSkillEditPage extends ConsumerStatefulWidget {
  const NativePhoneSkillEditPage({super.key, this.skill, this.draft, this.onHandled});

  final PhoneSkill? skill;
  final PhoneSkillDraft? draft;
  final VoidCallback? onHandled;

  @override
  ConsumerState<NativePhoneSkillEditPage> createState() => _NativePhoneSkillEditPageState();
}

class _NativePhoneSkillEditPageState extends ConsumerState<NativePhoneSkillEditPage> {
  late final _from = widget.skill?.sections ?? widget.draft!.sections;
  late final _display = TextEditingController(text: widget.skill?.display ?? widget.draft!.display);
  late final _description = TextEditingController(text: widget.skill?.description ?? widget.draft!.description);
  late final _when = TextEditingController(text: widget.skill?.whenToUse ?? widget.draft!.whenToUse);
  late final _entry = TextEditingController(text: _from.entry);
  late final _steps = TextEditingController(text: _from.steps);
  late final _pitfalls = TextEditingController(text: _from.pitfalls);
  late final _success = TextEditingController(text: _from.success);
  late final _handoff = TextEditingController(text: _from.handoff);
  late final Listenable _edits = Listenable.merge(_all);
  late Map<String, String> _baseline;
  var _saving = false;
  AsyncValue<PhoneSkillListing>? _dialogListing;
  bool get _dialogOpen => _dialogListing != null;
  var _generation = 0;
  var _routeCurrent = true;
  var _revision = 0;
  String? _acceptedName;
  String? _acceptedFingerprint;
  String? _error;
  late final HostRef _host;
  late final Object? _connection;
  late final PhoneChannel _channel;

  List<TextEditingController> get _all => [
    _display,
    _description,
    _when,
    _entry,
    _steps,
    _pitfalls,
    _success,
    _handoff,
  ];

  Map<String, String> get _fields => {
    'display': _display.text.trim(),
    'description': _description.text.trim(),
    'whenToUse': _when.text.trim(),
    ..._sections.toMap(),
  };

  String _signature() => _fields.values.join('\u0000');

  String _sectionText(TextEditingController field) {
    final text = field.text.trim();
    final normalized = text.replaceAll('\r\n', '\n');
    return normalized.contains('\r') ? text : normalized;
  }

  PhoneSkillSections get _sections => PhoneSkillSections(
    entry: _sectionText(_entry),
    steps: _sectionText(_steps),
    pitfalls: _sectionText(_pitfalls),
    success: _sectionText(_success),
    handoff: _sectionText(_handoff),
  );

  @override
  void initState() {
    super.initState();
    _baseline = _fields;
    _host = ref.read(activeHostProvider);
    _connection = ref.read(activeConnectionProvider).value;
    _channel = ref.read(phoneChannelProvider);
    _edits.addListener(_edited);
    ref.listenManual(activeHostProvider, (_, _) => _retire());
    ref.listenManual(activeConnectionProvider, (_, _) => _retire());
  }

  void _edited() {
    if (mounted) setState(() => _revision++);
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final current = ModalRoute.isCurrentOf(context) != false;
    if (!_routeCurrent && current && !_dialogOpen) _retire();
    _routeCurrent = current;
  }

  void _retire() {
    _generation++;
    _saving = false;
    _dialogListing = null;
    _error = null;
  }

  bool get _current =>
      mounted &&
      ref.read(activeHostProvider) == _host &&
      identical(ref.read(activeConnectionProvider).value, _connection) &&
      identical(ref.read(phoneChannelProvider), _channel);

  _SkillEditTicket _ticket() => (
    generation: _generation,
    revision: _revision,
    host: ref.read(activeHostProvider),
    connection: ref.read(activeConnectionProvider).value,
    channel: ref.read(phoneChannelProvider),
    listing: ref.read(phoneSkillsProvider),
    signature: _signature(),
  );

  bool _owns(_SkillEditTicket ticket, {bool snapshot = false, bool route = false}) =>
      _current &&
      ticket.generation == _generation &&
      (!snapshot || (ticket.revision == _revision && ticket.signature == _signature())) &&
      (!route || ModalRoute.of(context)?.isCurrent == true);

  bool _targetCurrent(_SkillEditTicket ticket) =>
      identical(ref.read(phoneSkillsProvider), ticket.listing) && _targetExists();

  bool _rowCurrent(_SkillEditTicket ticket) =>
      _owns(ticket, snapshot: true, route: true) && _targetCurrent(ticket) && !_saving && !_dialogOpen;

  bool _targetExists() {
    final listing = ref.read(phoneSkillsProvider).value;
    final draft = widget.draft;
    if (draft != null) {
      if (_acceptedName != null) return listing?.skills.any((item) => item.name == _acceptedName) == true;
      return listing?.drafts.any((item) => item.id == draft.id) == true;
    }
    return listing?.skills.any((item) => item.name == widget.skill!.name) == true;
  }

  // The retained form deliberately stays editable during a write: a completed
  // IME edit is kept for the next explicit save instead of being discarded.
  bool _fieldCurrent(_SkillEditTicket ticket) =>
      _owns(ticket, snapshot: true, route: true) &&
      !_dialogOpen &&
      (_saving ? _targetExists() : _targetCurrent(ticket));

  String _titleFor(String id, L10n l10n) => switch (id) {
    'phone-skill-edit-display' => l10n.phoneSkillFieldName,
    'phone-skill-edit-description' => l10n.phoneSkillFieldDescription,
    'phone-skill-edit-when' => l10n.phoneSkillFieldWhen,
    'phone-skill-edit-section-0' => skillSections(context)[0].$1,
    'phone-skill-edit-section-1' => skillSections(context)[1].$1,
    'phone-skill-edit-section-2' => skillSections(context)[2].$1,
    'phone-skill-edit-section-3' => skillSections(context)[3].$1,
    _ => skillSections(context)[4].$1,
  };

  Future<void> _editField(_SkillEditTicket ticket, String id, TextEditingController controller, bool multiline) async {
    if (!_fieldCurrent(ticket)) return;
    final l10n = context.l10n;
    final editor = TextEditingController(text: controller.text);
    ModalRoute<dynamic>? dialogRoute;
    setState(() => _dialogListing = ticket.listing);
    try {
      final accepted = await showAppDialog<bool>(
        context: context,
        builder: (dialog) {
          dialogRoute = ModalRoute.of(dialog);
          return AlertDialog(
            title: Text(_titleFor(id, l10n)),
            content: SingleChildScrollView(
              child: TextField(
                controller: editor,
                autofocus: true,
                minLines: multiline ? 3 : 1,
                maxLines: multiline ? null : 1,
                textInputAction: multiline ? TextInputAction.newline : TextInputAction.next,
                decoration: const InputDecoration(alignLabelWithHint: true),
              ),
            ),
            actions: [
              TextButton(onPressed: () => Navigator.pop(dialog, false), child: Text(l10n.commonCancel)),
              FilledButton(onPressed: () => Navigator.pop(dialog, true), child: Text(l10n.commonSave)),
            ],
          );
        },
      );
      // Keep the dialog owned until the page has observed its return. Otherwise
      // didChangeDependencies retires a save that is still in flight.
      await dialogRoute?.completed;
      if (accepted != true ||
          !_owns(ticket, snapshot: true, route: true) ||
          !identical(_dialogListing, ref.read(phoneSkillsProvider)) ||
          !_targetExists()) {
        return;
      }
      controller.text = editor.text;
      setState(() => _error = null);
    } finally {
      disposeDialogControllers(dialogRoute, [editor]);
      if (mounted && ticket.generation == _generation) setState(() => _dialogListing = null);
    }
  }

  Future<void> _save(_SkillEditTicket ticket) async {
    if (!_rowCurrent(ticket)) return;
    final notifier = ref.read(phoneSkillsProvider.notifier);
    final name = widget.skill?.name ?? _acceptedName;
    final submitted = _fields;
    final onHandled = widget.onHandled;
    final route = ModalRoute.of(context);
    FocusManager.instance.primaryFocus?.unfocus();
    setState(() => _saving = true);
    final generation = _generation;
    try {
      PhoneSkill? accepted;
      if (name != null) {
        final edits = Map.of(submitted)..removeWhere((key, value) => _baseline[key] == value);
        final display = edits.remove('display');
        final description = edits.remove('description');
        final whenToUse = edits.remove('whenToUse');
        await notifier.save(
          name,
          display: display,
          description: description,
          whenToUse: whenToUse,
          sectionEdits: edits.isEmpty ? null : edits,
        );
      } else {
        accepted = await notifier.accept(
          widget.draft!.id,
          edited: PhoneSkillSections.fromMap(submitted),
          acceptedFingerprint: _acceptedFingerprint,
        );
      }
      if (!_owns(ticket) || generation != _generation || !_saving) return;
      if (accepted != null) {
        _acceptedName = accepted.name;
        onHandled?.call();
      }
      _baseline = submitted;
      // This write refreshed the listing. A newer field edit can still be
      // open; bind it to that readback, never to a later unrelated refresh.
      if (_dialogOpen) {
        _dialogListing = ref.read(phoneSkillsProvider);
        return;
      }
      if (ticket.signature != _signature()) return;
      if (route?.isCurrent == true) {
        showBriefNotice(
          context,
          accepted == null ? context.l10n.phoneSkillSaved : context.l10n.phoneSkillAccepted(accepted.display),
        );
        if (route?.isActive == true) Navigator.of(context).pop();
      }
    } on PhoneSkillException catch (e) {
      if (!_owns(ticket, route: true) || generation != _generation || !_saving) return;
      if (e.acceptedFingerprint != null) _acceptedFingerprint = e.acceptedFingerprint;
      setState(() => _error = skillErrorText(context, e));
    } finally {
      if (mounted && generation == _generation) setState(() => _saving = false);
    }
  }

  NativeRow _field(
    NativeSettingsData data,
    _SkillEditTicket ticket,
    String id,
    String title,
    TextEditingController controller, {
    bool multiline = true,
  }) => {
    ...data.link(
      id,
      title,
      _fieldCurrent(ticket) ? () => unawaited(_editField(ticket, id, controller, multiline)) : null,
      detail: id.startsWith('phone-skill-edit-section-') ? _sectionText(controller) : controller.text.trim(),
    ),
    'mono': multiline,
  };

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final skill = widget.skill;
    final draft = widget.draft;
    final listing = ref.watch(phoneSkillsProvider);
    final host = ref.watch(activeHostProvider);
    final connection = ref.watch(activeConnectionProvider).value;
    final channel = ref.watch(phoneChannelProvider);
    final ticket = _ticket();
    final settings = NativeSettingsData(l10n);
    final groups = <NativeRow>[];
    if (!_current) {
      groups.add(
        settings.group('phone-skill-edit-state', '', [
          settings.info('phone-skill-edit-error', l10n.voiceScribeHostChanged, ''),
        ]),
      );
    } else {
      if (skill != null) {
        groups.add(
          settings.group('phone-skill-edit-basics', '', [
            _field(settings, ticket, 'phone-skill-edit-display', l10n.phoneSkillFieldName, _display, multiline: false),
            _field(settings, ticket, 'phone-skill-edit-description', l10n.phoneSkillFieldDescription, _description),
            _field(settings, ticket, 'phone-skill-edit-when', l10n.phoneSkillFieldWhen, _when),
          ]),
        );
      }
      groups.add(
        settings.group('phone-skill-edit-sections', '', [
          for (final (index, section) in skillSections(context).indexed)
            _field(
              settings,
              ticket,
              'phone-skill-edit-section-$index',
              section.$1,
              [_entry, _steps, _pitfalls, _success, _handoff][index],
            ),
          settings.info('phone-skill-edit-hint', l10n.phoneSkillEditHint, ''),
        ]),
      );
      if (_error != null) {
        groups.add(
          settings.group('phone-skill-edit-error-group', '', [
            {
              ...settings.info('phone-skill-edit-error', _error!, ''),
              'icon': AppIcons.error.codePoint,
              'tint': Theme.of(context).colorScheme.error.toARGB32(),
            },
          ]),
        );
      }
      groups.add(
        settings.group('phone-skill-edit-save-group', '', [
          settings.link(
            'phone-skill-edit-save',
            _saving
                ? l10n.commonInProgress
                : (draft == null || _acceptedName != null ? l10n.commonSave : l10n.phoneSkillAccept),
            _rowCurrent(ticket) ? () => unawaited(_save(ticket)) : null,
          ),
        ]),
      );
    }
    return DiscardGuard(
      listenable: _edits,
      isDirty: () => !_saving && _signature() != _baseline.values.join('\u0000'),
      child: NativeSettingsPage(
        title: skill?.display ?? draft!.display,
        data: settings,
        scope: (ticket, _current, _saving, _dialogOpen, _acceptedName, _error),
        targetRow: _error == null ? null : 'phone-skill-edit-error',
        groups: groups,
        onCancel: () => Navigator.of(context).maybePop(),
      ),
    );
  }

  @override
  void dispose() {
    _generation++;
    _edits.removeListener(_edited);
    for (final controller in _all) {
      controller.dispose();
    }
    super.dispose();
  }
}
