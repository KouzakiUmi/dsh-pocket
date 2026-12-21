// 搜索设置: the field on top; before typing, a few common words and the last
// searches; then results in two groups (设置, 功能), each a title and the way
// there; with none, 「问 AI」 with the question as typed. A result opens its
// page straight over this one — back comes here — with the row lit.

import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../../theme/native_card_theme.dart';
import '../native_settings_page.dart' show NativeSettingsScaffold;
import '../../../desktop/platform.dart';
import '../../../l10n/l10n.dart';
import '../../../performance/performance_state.dart';
import '../../../state/android_features.dart';
import '../../../state/ask_ai.dart' show askAiAvailableProvider;
import '../../../state/engine_settings_state.dart';
import '../../../state/hosts_state.dart';
import '../../../state/phone_state.dart';
import '../../../state/plugin_config/plugin_config_state.dart';
import '../../../state/plugins_state.dart';
import '../../../state/preference_write_queue.dart';
import '../../../state/sessions_state.dart';
import '../../../state/slim_mode_state.dart';
import '../../../personal_build.dart';
import '../../workshop/workshop_screen.dart' show workshopAvailableProvider;
import '../../common/app_sheet.dart' show groupTitleStyle;
import '../../common/ask_ai.dart';
import '../../common/capsule_chip.dart';
import '../../common/list_page_row.dart';
import '../../common/native_panel_host.dart';
import '../../common/search_capsule.dart';
import '../../features/all_features_page.dart' show dshWebOpenerProvider;
import '../../features/feature_catalog.dart';
import '../../engine_settings/engine_settings_page.dart' show isPluginForm, namespaceTitle;
import '../../features/feature_widgets.dart' show FeatureMessage;
import '../../plugins/config/plugin_config_entries.dart';
import '../../shell/page_frame.dart';
import '../../theme/app_icons.dart';
import '../index/settings_pages.dart';
import 'settings_search.dart';

/// The last searches that led somewhere, newest first ([limit] at most), kept
/// in `settings_search.recent`.
class RecentSearches extends Notifier<List<String>> {
  static const key = 'settings_search.recent';
  static const limit = 5;
  final _writes = PreferenceWriteQueue();
  late Future<void> _loaded;

  @override
  List<String> build() {
    _loaded = _load();
    return const [];
  }

  Future<void> _load() async {
    final prefs = await SharedPreferences.getInstance();
    final stored = prefs.getStringList(key);
    if (ref.mounted && stored != null) state = stored.take(limit).toList();
  }

  Future<void> add(String query) async {
    final q = query.trim();
    if (q.isEmpty) return;
    // Opening the first result can outrun the initial preferences read.
    await _loaded;
    if (!ref.mounted) return;
    final next = [q, ...state.where((s) => s != q)].take(limit).toList();
    state = next;
    await _writes.save((prefs) => prefs.setStringList(key, next));
  }
}

final recentSearchesProvider = NotifierProvider<RecentSearches, List<String>>(RecentSearches.new);

/// Why [condition] keeps an entry from showing right now; null when it shows.
String? unavailableReason(WidgetRef ref, SpotCondition? condition, L10n l10n) {
  final met = switch (condition) {
    null => true,
    SpotCondition.localHost => ref.watch(activeHostProvider).isLocal,
    SpotCondition.phoneControlOn => ref.watch(phoneProvider.select((s) => !s.loaded || s.status.enabled)),
    SpotCondition.nativeUi => ref.watch(askAiAvailableProvider),
    SpotCondition.openChat => ref.watch(currentSessionProvider) != null,
    SpotCondition.workshopBuilt => ref.watch(workshopAvailableProvider),
    SpotCondition.petsShown => ref.watch(slimModeProvider.select((s) => s.shows(SlimFeature.pets))),
    SpotCondition.communityShown => ref.watch(slimModeProvider.select((s) => s.shows(SlimFeature.community))),
    SpotCondition.animationsOn =>
      !ref.watch(performanceDefaultsProvider.select((d) => d.reduceMotion)) &&
          !WidgetsBinding.instance.platformDispatcher.accessibilityFeatures.disableAnimations,
    // Unknown until the host answers; the page says so itself.
    SpotCondition.engineField => true,
  };
  return met ? null : condition!.label(l10n);
}

class SettingsSearchPage extends ConsumerStatefulWidget {
  const SettingsSearchPage({super.key});

  static Route<void> route() => MaterialPageRoute<void>(builder: (_) => const SettingsSearchPage());

  /// The few words offered before anything is typed.
  static List<String> suggestions(L10n l10n) => [
    l10n.searchSuggestDark,
    if (!isDesktop) l10n.searchSuggestBackground else l10n.hubSettingsInterface,
    l10n.searchSuggestPermission,
    l10n.searchSuggestTextSize,
  ];

  @override
  ConsumerState<SettingsSearchPage> createState() => _SettingsSearchPageState();
}

class _SettingsSearchPageState extends ConsumerState<SettingsSearchPage> {
  final _field = TextEditingController();
  final _focus = FocusNode();

  @override
  void dispose() {
    _field.dispose();
    _focus.dispose();
    super.dispose();
  }

  void _fill(String text) {
    _field.value = TextEditingValue(
      text: text,
      selection: TextSelection.collapsed(offset: text.length),
    );
    setState(() {});
  }

  void _clear() {
    _field.clear();
    setState(() {});
    _focus.requestFocus();
  }

  void _remember(String? query) => unawaited(ref.read(recentSearchesProvider.notifier).add(query ?? _field.text));

  void _openSpot(SettingSpot spot, {required bool available, String? query}) {
    _remember(query);
    final session = ref.read(currentSessionProvider);
    if (available) {
      unawaited(openSpot(context, spot, sessionId: session));
      return;
    }
    // Put away by 精简模式: its switches, where it comes back.
    final slim = ref.read(slimModeProvider);
    bool putAway(SpotCondition? condition) => switch (condition) {
      SpotCondition.petsShown => !slim.shows(SlimFeature.pets),
      SpotCondition.workshopBuilt => !slim.shows(SlimFeature.workshop),
      SpotCondition.communityShown => !slim.shows(SlimFeature.community),
      _ => false,
    };
    if (putAway(spot.condition) || (!spot.isEntry && putAway(SettingsIndex.page(spot.page).condition))) {
      unawaited(openSpot(context, Spots.slimMode, sessionId: session));
      return;
    }
    // Not there right now: the page it would be on, which says why.
    final page = spot.isEntry ? SettingsIndex.page(spot.opens!).parent ?? SettingsPageId.hub : spot.page;
    unawaited(
      Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => settingsPage(page, sessionId: session))),
    );
  }

  void _openFeature(FeatureItem item, {String? query}) {
    _remember(query);
    final session = ref.read(currentSessionProvider);
    if (item.native case final page?) {
      unawaited(Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => page(session))));
    } else if (item.action case final action?) {
      unawaited(Future.sync(() => action(context, ref, session)));
    } else if (item.webFor(session) case final target?) {
      ref.read(dshWebOpenerProvider)(context, ref, target);
    }
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final query = _field.text;
    ref.watch(_pluginSpotsProvider); // alive between searches, as before the index
    if (ref.watch(operatingSystemProvider) == 'android') return _android(l10n);
    final desktop = isDesktop;
    final androidFeatures = !desktop && ref.watch(androidSystemFeaturesProvider);
    List<SearchHit> search({required bool androidFeatures}) => ref
        .watch(_searchIndexProvider((androidFeatures: androidFeatures, desktop: desktop, locale: l10n.localeName)))
        .search(query);
    final hits = query.trim().isEmpty ? const <SearchHit>[] : search(androidFeatures: androidFeatures);
    final session = ref.watch(currentSessionProvider);
    return AppPage(
      title: l10n.searchSettingsHint,
      hero: Padding(
        padding: const EdgeInsets.fromLTRB(16, 6, 16, 20),
        child: SearchCapsule(
          key: const ValueKey('settings-search-field'),
          controller: _field,
          focusNode: _focus,
          autofocus: true,
          hint: l10n.searchSettingsHint,
          onChanged: (_) => setState(() {}),
          onClear: _clear,
        ),
      ),
      slivers: [
        SliverList.list(
          children: [
            if (query.trim().isEmpty)
              ..._idle(context)
            else if (hits.isEmpty)
              _NoResults(
                query: query.trim(),
                notHere: !desktop && !androidFeatures && search(androidFeatures: true).isNotEmpty,
              )
            else ...[
              for (final (title, group) in [
                (l10n.commonSettings, hits.where((h) => !h.isFeature).toList()),
                (l10n.searchFeatures, hits.where((h) => h.isFeature).toList()),
              ])
                if (group.isNotEmpty)
                  Padding(
                    padding: const EdgeInsets.only(bottom: 24),
                    child: ListPageCard(
                      title: title,
                      children: [
                        for (final hit in group)
                          if (hit.spot case final spot?)
                            _SpotResult(hit: hit, spot: spot, onOpen: _openSpot)
                          else
                            ListPageRow(
                              title: hit.feature!.title,
                              subtitle: [l10n.hubSettingsAllFeatures, hit.section!.title].join(' › '),
                              onTap: hit.feature!.needsSession && session == null
                                  ? null
                                  : () => _openFeature(hit.feature!),
                            ),
                      ],
                    ),
                  ),
            ],
          ],
        ),
      ],
    );
  }

  int _epoch = 0;

  Widget _android(L10n l) {
    final index = ref.watch(_searchIndexProvider((androidFeatures: true, desktop: false, locale: l.localeName)));
    final session = ref.watch(currentSessionProvider);
    final ask = ref.watch(askAiAvailableProvider);
    final colors = Theme.of(context).colorScheme;
    final reasons = <SpotCondition?, String?>{};
    String? reason(SpotCondition? c) => reasons.putIfAbsent(c, () => unavailableReason(ref, c, l));
    final actions = <String, void Function(String)>{};
    final entries = <Map<String, Object>>[];
    for (final entry in index.nativeSpots) {
      final spot = entry.spot;
      final id = 'spot:${spot.id}';
      final blocked = reason(spot.condition) ?? (spot.isEntry ? null : reason(SettingsIndex.page(spot.page).condition));
      actions[id] = (q) => _openSpot(spot, available: blocked == null, query: q);
      entries.add({
        'id': id,
        'title': spot.title(l),
        'detail': blocked ?? SettingsIndex.path(spot, l).join(' › '),
        'feature': false,
        'enabled': true,
        'bonus': spot.freq.bonus,
        'words': entry.words,
      });
    }
    for (final entry in index.nativeFeatures) {
      final item = entry.item;
      final id = 'feature:${item.id}';
      final enabled = !item.needsSession || session != null;
      if (enabled) actions[id] = (q) => _openFeature(item, query: q);
      entries.add({
        'id': id,
        'title': item.title,
        'detail': '${l.hubSettingsAllFeatures} › ${entry.section.title}',
        'feature': true,
        'enabled': enabled,
        'bonus': 0,
        'words': entry.words,
      });
    }

    // A covered search route cannot act on a stale result when it returns.
    final active = ModalRoute.isCurrentOf(context) != false;
    final epoch = ++_epoch;
    return NativeSettingsScaffold(
      body: SafeArea(
        child: NativePanelHost(
          viewType: 'dsh/native/settings_search',
          eagerGestures: true,
          errorKey: const ValueKey('native-settings-search-error'),
          retryKey: const ValueKey('native-settings-search-retry'),
          errorMessage: l.commonFailedTryAgain,
          onRetry: () => setState(() {}),
          model: {
            'viewEpoch': epoch,
            'title': l.searchSettingsHint,
            'hint': l.searchSettingsHint,
            'backLabel': l.commonBack,
            'clearLabel': l.commonClear,
            'commonLabel': l.searchCommon,
            'recentLabel': l.searchRecent,
            'settingsLabel': l.commonSettings,
            'featuresLabel': l.searchFeatures,
            'noResults': l.searchNoResults,
            if (ask) 'askTemplate': l.searchAskAi('{query}'),
            'suggestions': SettingsSearchPage.suggestions(l),
            'recent': ref.watch(recentSearchesProvider),
            'bg': colors.surface.toARGB32(),
            ...nativeCardFields(context, colors.surfaceContainerLow),
            'fg': colors.onSurface.toARGB32(),
            'muted': colors.onSurfaceVariant.toARGB32(),
            'accent': colors.primary.toARGB32(),
            'divider': colors.outlineVariant.toARGB32(),
            'entries': entries,
          },
          onAction: (call) async {
            final args = call.arguments;
            if (!mounted ||
                !active ||
                args is! Map ||
                args['viewEpoch'] is! int ||
                args['viewEpoch'] != _epoch ||
                ModalRoute.of(context)?.isCurrent != true ||
                ref.read(currentSessionProvider) != session) {
              return;
            }
            if (call.method == 'back') {
              unawaited(Navigator.of(context).maybePop());
              return;
            }
            final query = args['query'];
            if (query is! String || query.trim().isEmpty) return;
            if (call.method == 'open') {
              actions[args['id']]?.call(query);
            } else if (call.method == 'ask' && ask && ref.read(askAiAvailableProvider)) {
              unawaited(askAiQuestion(context, query.trim()));
            }
          },
        ),
      ),
    );
  }

  List<Widget> _idle(BuildContext context) {
    final l10n = context.l10n;
    final recent = ref.watch(recentSearchesProvider);
    return [
      Padding(
        padding: const EdgeInsets.fromLTRB(24, 0, 24, 8),
        child: Semantics(header: true, child: Text(l10n.searchCommon, style: groupTitleStyle(context))),
      ),
      Padding(
        padding: const EdgeInsets.fromLTRB(16, 0, 16, 24),
        child: Wrap(
          spacing: 8,
          runSpacing: 8,
          children: [
            for (final word in SettingsSearchPage.suggestions(l10n))
              CapsuleChoiceChip(label: word, selected: false, onSelected: () => _fill(word)),
          ],
        ),
      ),
      if (recent.isNotEmpty)
        ListPageCard(
          title: l10n.searchRecent,
          children: [
            for (final q in recent)
              ListPageRow(icon: AppIcons.history, title: q, chevron: false, onTap: () => _fill(q)),
          ],
        ),
    ];
  }
}

typedef _IndexKey = ({bool androidFeatures, bool desktop, String locale});

/// Catalog or language changes rebuild the index; query edits do not.
/// Older plugin titles use AppLocale.current even when passed a locale.
final _searchIndexProvider = Provider.autoDispose.family<SettingsSearchIndex, _IndexKey>(
  (ref, key) => SettingsSearchIndex(
    spots: [..._visibleSpots(ref.watch(slimModeProvider)), ...ref.watch(_pluginSpotsProvider)],
    features: ref.watch(featureSectionsProvider),
    active: AppLocale.lookup(Locale(key.locale.split(RegExp(r'[-_]')).first)),
    zh: lookupL10n(AppLocale.zhCN),
    en: lookupL10n(AppLocale.en),
    androidFeatures: key.androidFeatures,
    ios: !key.desktop && ref.watch(operatingSystemProvider) == 'ios',
    desktop: key.desktop,
  ),
);

Iterable<SettingSpot> _visibleSpots(SlimModeState slim) => SettingsIndex.spots.where((spot) {
  if (!workOnly) return true;
  if (spot == Spots.petOverlayShows || spot == Spots.petOverlayFraming) return false;
  if (spot == Spots.workshop) return slim.shows(SlimFeature.workshop);
  if (spot.page == SettingsPageId.pets || spot.opens == SettingsPageId.pets) return slim.shows(SlimFeature.pets);
  return true;
});

/// A plugin's own settings form, found once the host has said it has one,
/// under the name 设置 › 引擎参数 › 插件 lists it by (in both languages).
/// Only when the host's settings were read already: opening search doesn't
/// ask the host for them.
final _pluginSpotsProvider = Provider.autoDispose<List<SettingSpot>>((ref) {
  if (ref.exists(pluginConfigProvider)) {
    if (ref.watch(pluginConfigProvider).value case final config?) {
      final bundles = ref.watch(installedPluginsProvider.select((s) => s.value));
      return [
        for (final ns in pluginConfigEntries(config))
          pluginFormSpot(ns, (l) => pluginConfigTitle(ns, bundles, state: config, l10n: l)),
      ];
    }
  }
  if (!ref.exists(engineSettingsProvider)) return const [];
  final settings = ref.watch(engineSettingsProvider).value;
  if (settings == null) return const [];
  // Plugins only (PluginConfigScope), so only once the plugin list was read.
  if (!ref.exists(installedPluginsProvider)) return const [];
  final scope = ref.watch(pluginConfigScopeProvider);
  return [
    for (final view in settings.namespaces.values)
      if (isPluginForm(view) && scope.allows(view.ns)) pluginFormSpot(view.ns, (_) => namespaceTitle(view.ns)),
  ];
});

class _SpotResult extends ConsumerWidget {
  const _SpotResult({required this.hit, required this.spot, required this.onOpen});

  final SearchHit hit;
  final SettingSpot spot;
  final void Function(SettingSpot spot, {required bool available}) onOpen;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final l10n = context.l10n;
    // An entry is there when its page is; a row when it and its page are.
    final reason =
        unavailableReason(ref, spot.condition, l10n) ??
        (spot.isEntry ? null : unavailableReason(ref, SettingsIndex.page(spot.page).condition, l10n));
    return ListPageRow(
      title: spot.titleOn(harmony: ref.watch(operatingSystemProvider) == 'ohos')(l10n),
      titleNote: hit.synonym,
      subtitle: reason ?? SettingsIndex.path(spot, l10n).join(' › '),
      onTap: () => onOpen(spot, available: reason == null),
    );
  }
}

/// No settings matched: the question, as typed, for 问 AI (not in 网页模式,
/// where there is no native chat to take it).
class _NoResults extends ConsumerWidget {
  const _NoResults({required this.query, required this.notHere});

  final String query;

  /// Android's version would have found it: a feature this one lacks, not a typo.
  final bool notHere;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final l10n = context.l10n;
    return Column(
      mainAxisSize: MainAxisSize.min,
      children: [
        FeatureMessage(icon: AppIcons.noResults, title: notHere ? l10n.harmonySearchUnavailable : l10n.searchNoResults),
        if (ref.watch(askAiAvailableProvider))
          Padding(
            padding: const EdgeInsets.symmetric(horizontal: 24),
            child: AskAiLink(label: l10n.searchAskAi(query), onPressed: () => unawaited(askAiQuestion(context, query))),
          ),
      ],
    );
  }
}
