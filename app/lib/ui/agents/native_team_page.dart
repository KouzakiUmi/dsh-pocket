part of 'team_page.dart';

Widget _nativeTeamState(
  WidgetRef ref,
  String leadId,
  AsyncValue<TeamSnapshot?> async,
  bool switching,
  bool enabling,
  ValueChanged<PluginBundle> enable,
  VoidCallback turnOn,
) {
  final l = ref.context.l10n;
  final data = NativeSettingsData(l);
  final team = async.value;
  final rows = <NativeRow>[];
  PluginBundle? bundle;
  if (team != null) {
    final kept = team.tasks.isNotEmpty || team.members.any((m) => !m.lead);
    rows.add(
      data.info(
        'off',
        l.botsTeamModeOff,
        [l.botsTeamModeHint, if (kept) l.botsTeamModeKept, if (workOnly) l.pickerTeamLocation].join('\n'),
      ),
    );
    if (!workOnly) rows.add(data.link('on', l.botsTeamModeOn, switching ? null : turnOn));
  } else if (!async.isLoading) {
    final installed = ref.watch(agentTeamBundleProvider);
    final row = bundle = installed.value;
    if (row?.enabled == true) {
      rows.add(
        data.link(
          'retry',
          l.commonRetry,
          () => ref.read(teamProvider(leadId).notifier).refresh(),
          detail: l.botsTeamReadFailed,
        ),
      );
    } else if (row != null) {
      rows.add(data.info('disabled', l.botsTeamNotEnabled, l.botsTeamDescription));
      if (row.readOnlyReason == null && !ref.watch(localSafeModeProvider)) {
        rows.add(
          data.link('enable', enabling ? l.botsTeamEnabling : l.botsTeamEnable, enabling ? null : () => enable(row)),
        );
      }
    } else if (!installed.isLoading) {
      rows.add(data.info('missing', l.botsNoTeamOnHost, ''));
    }
  }
  return NativeSettingsPage(
    title: l.botsAgentTeam,
    data: data,
    scope: (
      ref.watch(activeHostProvider),
      ref.watch(activeConnectionProvider).value?.client,
      leadId,
      team,
      bundle,
      switching,
      enabling,
    ),
    groups: [
      data.group('state', '', rows.isEmpty ? [data.info('loading', l.stateLoading, '')] : rows),
    ],
  );
}

Widget _nativeTeam(WidgetRef ref, _TeamView view, List<TeamMemberView> members, String? title, int running, int done) {
  final context = ref.context;
  final l = context.l10n;
  final data = NativeSettingsData(l);
  final team = view.team;
  final tab = view.tab;
  final messages = tab == _TeamTab.messages ? ref.watch(teamMessagesProvider(view.leadId)) : null;
  final groups = [
    data.group('overview', title ?? '', [
      data.info(
        'summary',
        running > 0 ? l.botsMembersWorking(running) : l.botsTeamStandby,
        '${l.botsMembers} ${members.length} · ${l.botsTasks} ${team.tasks.length} · ${l.commonCompleted} $done',
      ),
      if (team.failure case final failure?) data.info('failure', l.botsTeamRecordUnreadable, failure),
    ]),
    data.group('tabs', '', [
      for (final (target, label) in [
        (_TeamTab.members, l.botsMembers),
        (_TeamTab.tasks, l.botsTasks),
        (_TeamTab.messages, l.botsMessages),
      ])
        {...data.link(target.name, label, () => view.onTab(target)), 'kind': 'radio', 'value': tab == target},
    ]),
  ];
  if (tab == _TeamTab.members) {
    final catalog = ref.watch(modelCatalogProvider).value;
    final sessions = ref.watch(hostSessionsProvider);
    final rows = <NativeRow>[];
    for (final (i, member) in members.indexed) {
      final m = member.member;
      final current = m.id == view.currentId;
      final duty = m.lead ? l.botsOwner : sessions[m.id]?.projections.subagentIdentity?.label;
      rows.add(
        data.link(
          'member-$i',
          m.name,
          current || m.phase != 'active' ? null : () => view.onOpen(m),
          detail: [
            if (current) l.botsCurrent,
            member.stateLabel,
            if (m.error case final error?)
              error
            else ...[
              if (duty != m.name) ?duty,
              if (member.model != null) modelShortName(member.model, catalog),
            ],
          ].join(' · '),
        ),
      );
    }
    groups.add(
      data.group('roster', '', rows, footer: members.every((m) => m.member.lead) ? l.botsTeamCreateHint : null),
    );
  } else if (tab == _TeamTab.tasks) {
    if (team.tasks.isEmpty) groups.add(data.group('empty', '', [data.info('no-tasks', l.botsNoTasks, '')]));
    for (final (status, label) in [
      ('pending', l.botsTodo),
      ('in_progress', l.commonInProgress),
      ('completed', l.commonDone),
    ]) {
      final tasks = team.tasks.where((t) => t.status == status).toList();
      if (tasks.isEmpty) continue;
      groups.add(
        data.group(status, '$label · ${tasks.length}', [
          for (final (i, task) in tasks.indexed)
            data.link(
              '$status-$i',
              task.subject,
              () => _openTeamTask(context, task),
              detail: task.warnings.isNotEmpty ? l.botsWriteOverlap : _taskSubtitle(task),
            ),
        ]),
      );
    }
  } else if (messages != null) {
    final snapshot = messages.value;
    final list = snapshot?.messages ?? const <TeamMessage>[];
    final incomplete = messages.hasError || (snapshot?.unreadableMembers.isNotEmpty ?? false);
    final names = {for (final m in members) m.member.id: m.member.name};
    final rows = <NativeRow>[
      if (incomplete)
        data.link(
          'retry',
          l.commonRetry,
          messages.isLoading ? null : () => ref.invalidate(teamMessagesProvider(view.leadId)),
          detail: list.isEmpty ? l.botsMessagesReadFailed : l.botsMessagesIncomplete,
        )
      else if (list.isEmpty)
        data.info('empty', snapshot == null ? l.stateLoading : l.botsNoMemberMessages, ''),
    ];
    for (final (i, message) in list.indexed) {
      final from = message.senderName ?? names[message.senderId] ?? l.botsMembers;
      final to = names[message.recipientId] ?? l.botsMembers;
      final heading = '$from → $to';
      final time = _clock(message.time);
      final preview = message.text.characters.take(220).toString();
      rows.add(
        data.link('message-$i', '$heading · $time', () {
          Navigator.of(context).push(
            MaterialPageRoute<void>(
              builder: (context) {
                final detail = NativeSettingsData(context.l10n);
                return NativeSettingsPage(
                  title: heading,
                  data: detail,
                  groups: [
                    detail.group('message', '', [
                      {...detail.info('text', time, message.text), 'selectable': true},
                    ]),
                  ],
                );
              },
            ),
          );
        }, detail: preview.length < message.text.length ? '$preview…' : preview),
      );
    }
    groups.add(data.group('inbox', '', rows));
  }
  if (view.onModeOff case final off?) {
    groups.add(data.group('mode', '', [data.link('off', l.botsTeamModeTurnOff, off)]));
  }
  return NativeSettingsPage(
    title: l.botsAgentTeam,
    data: data,
    groups: groups,
    scope: (
      ref.watch(activeHostProvider),
      ref.watch(activeConnectionProvider).value?.client,
      view.leadId,
      view.currentId,
      team,
      tab,
      messages?.value,
    ),
  );
}

void _openTeamTask(BuildContext context, TeamTask task) {
  Navigator.of(context).push(
    MaterialPageRoute<void>(
      builder: (context) {
        final l = context.l10n;
        final data = NativeSettingsData(l);
        final state = switch (task.status) {
          'completed' => l.commonCompleted,
          'in_progress' => l.commonInProgress,
          _ when !task.ready => l.botsWaitingDependencies,
          _ => l.botsReadyToStart,
        };
        return NativeSettingsPage(
          title: task.subject,
          data: data,
          groups: [
            data.group('facts', '', [
              {...data.info('description', state, task.description.trim()), 'selectable': true},
              data.info('owner', l.botsOwner, task.ownerName ?? l.botsUnassigned),
              data.info('id', l.botsTaskId, task.id),
              if (task.blockedBy.isNotEmpty)
                data.info('dependencies', l.botsDependencies, task.blockedBy.join(l.botsNameSeparator)),
              if (task.writeScopes.isNotEmpty) data.info('scopes', l.botsWriteScopes, task.writeScopes.join('\n')),
              if (task.warnings.isNotEmpty) data.info('warnings', l.botsWriteOverlap, task.warnings.join('\n')),
            ]),
          ],
        );
      },
    ),
  );
}
