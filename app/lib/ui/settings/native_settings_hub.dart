part of 'settings_screen.dart';

/// The Android overview, links and switches share a single scrolling native view.
class _NativeSettingsHub extends ConsumerStatefulWidget {
  const _NativeSettingsHub(this.summary);

  final ({
    String? agent,
    (String, bool)? permission,
    String? prefs,
    String? phone,
    String? search,
    String? plugins,
    String interface,
    String? battery,
    String? ssh,
    String host,
    String version,
    bool newVersion,
  })
  summary;

  @override
  ConsumerState<_NativeSettingsHub> createState() => _NativeSettingsHubState();
}

class _NativeSettingsHubState extends ConsumerState<_NativeSettingsHub>
    with RefreshNotificationsOnResume<_NativeSettingsHub> {
  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted) ref.read(balanceProvider.notifier).refresh();
    });
  }

  @override
  Widget build(BuildContext context) {
    final l = context.l10n;
    final colors = DshColors.of(context);
    final data = NativeSettingsData(l);
    final summary = widget.summary;
    final settings = ref.watch(settingsProvider);
    final slim = ref.watch(slimModeProvider);
    final language = ref.watch(appLanguageProvider);
    final host = ref.watch(activeHostProvider);
    final session = ref.watch(currentSessionProvider);
    final account = _overview(context, ref);
    final github = _gitAccount(context, ref);
    final (notification, notificationColor) = notificationSummary(context, ref);
    final (seed, appearance) = AppearanceEntryTile.summary(context, ref);
    final entries = pluginSettingsEntries(context, ref);

    void push(Widget page) => Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => page));

    NativeRow link(
      String id,
      String title,
      IconData icon,
      int hue,
      VoidCallback? open, {
      SettingSpot? spot,
      String? detail,
      Color? detailColor,
      String? style,
      String? semantics,
      Color? tint,
    }) => {
      ...data.link(id, title, open, detail: detail, spot: spot),
      'icon': icon.codePoint,
      'tint': (tint ?? colors.onIdentity[hue]).toARGB32(),
      'detailColor': ?detailColor?.toARGB32(),
      'semanticLabel': ?semantics,
      'style': ?style,
    };

    NativeRow row(SettingSpot spot, IconData icon, int hue, VoidCallback open, {String? detail}) =>
        link(spot.id, spot.title(l), icon, hue, open, spot: spot, detail: detail);

    NativeRow page(SettingsPageId id, IconData icon, int hue, {String? detail, Color? detailColor, Color? tint}) {
      final spot = SettingsIndex.entry(id);
      return link(
        spot.id,
        spot.title(l),
        icon,
        hue,
        () => push(settingsPage(id, sessionId: session)),
        spot: spot,
        detail: detail,
        detailColor: detailColor,
        tint: tint,
      );
    }

    const ai = SettingsHues.ai;
    const abilities = SettingsHues.abilities;
    const look = SettingsHues.appearance;
    const general = SettingsHues.general;
    const hosts = SettingsHues.hosts;
    const help = SettingsHues.help;
    final accountSpot = SettingsIndex.entry(SettingsPageId.account);
    final groups = [
      data.group('search', '', [
        link(
          'settings-search',
          l.searchSettingsHint,
          AppIcons.search,
          general,
          () => Navigator.of(context).push(SettingsSearchPage.route()),
          style: 'search',
        ),
      ]),
      data.group('overview', '', [
        link(
          accountSpot.id,
          account.title.trim().isEmpty ? l.hubSettingsAccount : account.title,
          account.icon,
          ai,
          () => push(account.remote ? const RemoteScreen() : const AccountPage()),
          spot: accountSpot,
          detail: account.subtitle,
          detailColor: account.warn ? colors.warning : null,
          style: 'overview',
          semantics: account.semantics,
        ),
        link(
          'overview-engine',
          l.hubSettingsEngine,
          AppIcons.engine,
          hosts,
          () => push(const EngineScreen()),
          detail: account.engineDetail,
        ),
      ]),
      data.group('github', '', [
        link('settings-github-account', l.pocketGitLogin, AppIcons.link, 2, github.open, detail: github.detail),
        if (github.retry != null) link('github-retry', l.commonRetry, AppIcons.retry, 2, github.retry),
      ]),
      data.group('ai', l.hubGroupAi, [
        page(SettingsPageId.models, AppIcons.providers, ai),
        row(Spots.agents, AppIcons.engine, ai, () => push(const AgentsPage()), detail: summary.agent),
        page(
          SettingsPageId.permission,
          AppIcons.permissions,
          ai,
          detail: summary.permission?.$1,
          detailColor: summary.permission?.$2 == true ? colors.warning : null,
        ),
        page(SettingsPageId.personalization, AppIcons.profile, ai, detail: summary.prefs),
      ]),
      data.group('abilities', l.hubGroupCapabilities, [
        page(
          SettingsPageId.phone,
          AppIcons.phoneControl,
          abilities,
          detail: summary.phone,
          detailColor: summary.phone == l.hubValueOneStep ? colors.warning : null,
        ),
        page(SettingsPageId.webSearch, AppIcons.webSearch, abilities, detail: summary.search),
        page(SettingsPageId.media, AppIcons.generateMedia, abilities),
        page(SettingsPageId.plugins, AppIcons.plugin, abilities, detail: summary.plugins),
        for (final (index, item) in entries.indexed)
          link(
            'plugin:$index',
            item.title.trim().isEmpty ? l.commonSettings : item.title,
            AppIcons.plugin,
            abilities,
            item.open,
            detail: item.detail,
          ),
      ]),
      data.group('appearance', l.hubSettingsAppearance, [
        page(SettingsPageId.appearance, AppIcons.theme, look, detail: appearance, tint: seed),
        row(
          Spots.chatTextSize,
          AppIcons.textSize,
          look,
          () => unawaited(ChatTextSizeTile.edit(context, ref, settings.chatTextScale)),
          detail: chatTextSizeLabel(settings.chatTextScale),
        ),
        {
          ...data.toggle(
            Spots.foldTurns,
            '',
            settings.foldCompletedTurns,
            ref.read(settingsProvider.notifier).setFoldCompletedTurns,
          ),
          'icon': AppIcons.foldTurns.codePoint,
          'tint': colors.onIdentity[look].toARGB32(),
        },
        if (slim.shows(SlimFeature.pets))
          page(SettingsPageId.pets, AppIcons.pet, look, detail: PetEntryTile.label(ref)),
      ]),
      data.group('general', l.hubGroupGeneral, [
        page(SettingsPageId.interface, AppIcons.swap, general, detail: summary.interface),
        row(
          Spots.language,
          AppIcons.translate,
          general,
          () => unawaited(LanguageSettingsTile.pick(context, ref, language)),
          detail: LanguageSettingsTile.labelFor(l, language),
        ),
        page(
          SettingsPageId.notifications,
          AppIcons.notificationsOn,
          general,
          detail: notification,
          detailColor: notificationColor,
        ),
        page(
          SettingsPageId.voice,
          AppIcons.voice,
          general,
          detail: voiceModeLabel(l, ref.watch(voiceSettingsProvider)),
        ),
        page(
          SettingsPageId.performance,
          AppIcons.configure,
          general,
          detail: performanceModeLabel(l, ref.watch(performancePrefsProvider).mode),
        ),
        page(
          SettingsPageId.background,
          AppIcons.keepAlive,
          general,
          detail: summary.battery,
          detailColor: summary.battery == l.hubValueNeedsSetup ? colors.warning : null,
        ),
        page(SettingsPageId.systemAccess, AppIcons.systemAccess, general),
        page(SettingsPageId.privacy, AppIcons.privacy, general),
      ]),
      data.group('hosts', l.hubGroupHosts, [
        page(SettingsPageId.engine, AppIcons.engine, hosts, detail: account.engine.label),
        page(SettingsPageId.remote, AppIcons.remoteHosts, hosts, detail: summary.ssh),
        page(SettingsPageId.engineParams, AppIcons.configure, hosts, detail: summary.host),
      ]),
      data.group('help', l.hubGroupHelp, [
        if (ref.watch(askAiAvailableProvider))
          row(
            Spots.askAi,
            AppIcons.askAi,
            help,
            () => unawaited(askAi(context, AskAiTopic.overview)),
            detail: l.askAiTooltip,
          ),
        if (slim.shows(SlimFeature.community))
          row(Spots.community, AppIcons.community, help, () => push(communityPage())),
        page(SettingsPageId.diagnostics, AppIcons.diagnostics, help),
        page(
          SettingsPageId.about,
          AppIcons.info,
          help,
          detail: summary.version,
          detailColor: summary.newVersion ? Theme.of(context).colorScheme.primary : null,
        ),
      ]),
    ];
    return NativeSettingsPage(
      hub: true,
      title: l.commonSettings,
      data: data,
      groups: groups,
      // A different package may reuse a position after a registry update.
      scope: (
        host,
        session,
        account.remote,
        github.login,
        data.actions.keys.join('|'),
        jsonEncode([for (final item in entries) item.id]),
      ),
    );
  }
}
