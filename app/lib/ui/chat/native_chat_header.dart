part of 'chat_header.dart';

/// A single Android view for the whole bar. The backing host, session, room,
/// tasks and model callbacks never become part of the platform message.
class _AndroidChatHeader extends ConsumerStatefulWidget {
  const _AndroidChatHeader(this.header);

  final ChatHeader header;

  @override
  ConsumerState<_AndroidChatHeader> createState() => _AndroidChatHeaderState();
}

class _AndroidChatHeaderState extends ConsumerState<_AndroidChatHeader> with ScheduleRetick<_AndroidChatHeader> {
  int _revision = 0;
  int _lastEvent = 0;
  Object? _owner;
  Map<String, Object>? _fields;
  late Map<String, Object> _model;

  // Read again on delivery: a navigation or reconnect may have happened
  // before the next frame rebuilt this header with its new revision.
  Object _target() {
    final host = ref.read(activeHostProvider);
    final connection = ref.read(activeConnectionProvider).asData?.value;
    final backend = ref.read(activeAgentBackendProvider);
    final agent = !widget.header.dshSession && backend != null ? ref.read(agentChatProvider) : null;
    return (
      host,
      connection,
      connection?.client.mux.generation,
      backend,
      widget.header.dshSession,
      widget.header.dshSession ? ref.read(currentSessionProvider) : null,
      widget.header.dshSession ? ref.read(currentSessionProvider.notifier).selectionRevision : null,
      agent?.conversation,
      agent?.conversationKey,
      controller: agent == null ? null : ref.read(agentChatProvider.notifier),
    );
  }

  @override
  Widget build(BuildContext context) {
    final header = widget.header;
    final l10n = context.l10n;
    final colors = Theme.of(context).colorScheme;
    final theme = DshThemeStyle.of(context);
    final chrome = AdaptiveChrome.maybeOf(context);
    final scaler = MediaQuery.textScalerOf(context);
    ref.watch(activeHostProvider);
    ref.watch(activeConnectionProvider);
    final backend = ref.watch(activeAgentBackendProvider);
    if (!header.dshSession && backend != null) {
      ref.watch(agentChatProvider.select((view) => (view.conversation, view.conversationKey)));
    }
    final session = header.dshSession ? ref.watch(currentSessionProvider) : null;
    final agents = session == null ? null : ref.watch(headerAgentsProvider(session));
    final parent = agents?.parent;
    final schedules = header.dshSession ? ref.watch(headerSchedulesProvider) : const HeaderSchedules();
    final hive = ref.watch(hiveGlanceProvider);
    final target = _target();
    final items = <Map<String, Object>>[];
    final actions = <(String, bool), VoidCallback>{};
    void add(
      String kind,
      String label,
      VoidCallback? tap, {
      IconData? icon,
      String? text,
      String? detail,
      Color? dot,
      VoidCallback? hold,
    }) {
      items.add({
        'kind': kind,
        'label': label,
        'enabled': tap != null,
        'icon': ?icon?.codePoint,
        'text': ?text,
        'detail': ?detail,
        'dot': ?dot?.toARGB32(),
        if (hold != null) 'longPress': true,
      });
      if (tap != null) actions[(kind, false)] = tap;
      if (hold != null) actions[(kind, true)] = hold;
    }

    final back = header.back;
    if (back != null) {
      add('back', l10n.botsBackToParent(back.label), back.onTap, icon: AppIcons.back, text: back.label);
    } else if (parent != null) {
      add(
        'back',
        l10n.botsBackToParent(parent.parentTitle),
        () {
          selectConversation(ref, parent.address.parentSessionId);
        },
        icon: AppIcons.back,
        text: parent.parentTitle,
      );
    } else if (chrome?.showsMenuKey ?? true) {
      add('menu', chrome?.menuTooltip ?? l10n.chatChats, header.onOpenDrawer, icon: AppIcons.menu);
    }

    final title = parent?.label ?? (header.title.trim().isEmpty ? l10n.commonNewChat : header.title);
    final status = header.status;
    final extra = header.sessionStatus;
    final detail = extra?.label ?? header.detail;
    add(
      'title',
      [
        title,
        status.spoken ?? status.label,
        if (detail != null) extra?.spoken ?? detail,
        if (header.onTitleTap != null) l10n.chatViewChatDetails,
      ].join(l10n.viewListSeparator),
      header.onTitleTap,
      text: title,
      detail: [status.label, ?detail].where((s) => s.trim().isNotEmpty).join(' · '),
      dot: StatusDot.colorFor(context, status.tone),
    );
    if (schedules.shown && schedules.sessionId == session) {
      final now = ref.watch(scheduleClockProvider)();
      retickIn(untilNextDay(now));
      add('schedule', nativeToolbarText(headerScheduleLabel(schedules.tasks, now)), () {
        if (ref.read(headerSchedulesProvider) != schedules) return;
        Feel.tick();
        unawaited(showHeaderSchedules(context, sessionId: schedules.sessionId!, tasks: schedules.tasks));
      }, icon: AppIcons.scheduled);
    } else {
      stopRetick();
    }
    if (session != null && agents != null && (agents.hasTeam || agents.children > 0)) {
      final key = HeaderAgentsKey(sessionId: session, agents: agents);
      add(
        'agents',
        key.actionLabel(context),
        () => key.openFrom(context),
        icon: agents.hasTeam ? AppIcons.team : AppIcons.subagents,
        text: agents.children > 0 ? '${agents.children}' : null,
        dot: agents.running > 0 ? colors.primary : null,
      );
    }
    if (parent == null) {
      final model = switch (header.trailing) {
        final ModelChip chip => chip.headerAction(context, ref),
        final AgentModelChip chip => chip.headerAction(context, ref),
        _ => null,
      };
      if (model != null) {
        final (:name, :effort, :open) = model;
        add(
          'model',
          [
            l10n.viewModelLabel(name),
            if (effort != null) l10n.viewModelEffortLabel(effort),
          ].join(l10n.viewListSeparator),
          open,
          icon: AppIcons.expand,
          text: name,
          detail: effort,
        );
      }
    }
    if (hive.shown) {
      add(
        'hive',
        hive.tooltip(context),
        () => hive.open(context),
        icon: AppIcons.hive,
        dot: hive.marker(context),
        hold: hive.room == null ? null : () => hive.open(context, whole: true),
      );
    }
    if (parent == null && header.onCall != null && ref.watch(callSettingsProvider.select((s) => s.showInChatHeader))) {
      add('call', l10n.speechCallTile, header.onCall, icon: AppIcons.call);
    }
    if (chrome?.showsPanelKey == true) {
      add(
        'panel',
        l10n.shellChatDetails,
        () => ref.read(layoutPrefsProvider.notifier).setPanelOpen(true),
        icon: detailPanelIcon,
      );
    }

    final finish = GlassSurface(
      tier: GlassTier.chrome,
      stadium: true,
      style: theme.headerGlass(colors),
      blur: false,
    ).resolveFinish(context);
    final fields = <String, Object>{
      ...nativeSettingsFont(context),
      'cardStyle': ?nativeCardTheme(context)?.style,
      'fg': colors.onSurface.toARGB32(),
      'muted':
          (status.tone == StatusTone.warn || extra?.tone == StatusTone.warn
                  ? DshColors.of(context).warning
                  : DshColors.of(context).textTertiary)
              .toARGB32(),
      'fill': finish.fill.toARGB32(),
      'stroke': finish.style.hairline.toARGB32(),
      'titleSize': scaler.scale(15),
      'statusSize': scaler.scale(11),
      'labelSize': scaler.scale(13),
      'items': items,
    };
    final owner = (target, hive.room, parent?.address, agents?.leadId, schedules, HiveOver.of(context));
    if (_owner != owner || !sameNativeField(_fields, fields)) {
      _owner = owner;
      _fields = fields;
      _model = {...fields, 'revision': ++_revision};
    }
    final revision = _revision;
    return NativePanelHost(
      viewType: 'dsh/native/chat_header',
      model: _model,
      inlineRetry: true,
      textGestures: true,
      horizontalDrag: true,
      retryKey: const ValueKey('chat-header-retry'),
      onRetry: () => setState(() {
        _lastEvent = 0;
        _fields = null;
      }),
      onAction: (call) async {
        if (!mounted || call.method != 'pick' || revision != _revision || _target() != target) return;
        if (call.arguments case {
          'kind': String kind,
          'revision': int version,
          'event': int event,
          'longPress': bool hold,
        }) {
          if (version != revision || event <= _lastEvent) return;
          final action = actions[(kind, hold)];
          if (action == null) return;
          if (kind == 'call' && !ref.read(callSettingsProvider).showInChatHeader) return;
          if (kind == 'hive' && ref.read(hiveGlanceProvider) != hive) return;
          if (session != null && ref.read(headerAgentsProvider(session)) != agents) return;
          _lastEvent = event;
          action();
        }
      },
    );
  }
}
