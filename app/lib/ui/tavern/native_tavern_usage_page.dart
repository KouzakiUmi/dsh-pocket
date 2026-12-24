// Android mirror of 我的 › 用量. Dart keeps the usage and character snapshots,
// every total, and the stale-callback fences. Kotlin only renders stable
// settings rows; a native failure never falls back to the old Flutter page.
import 'dart:async';

import 'package:dsh_tavern/dsh_tavern.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../../state/read_list_identity.dart';
import '../../tavern/tavern_provider.dart';
import '../../tavern/tavern_session_usage.dart';
import '../settings/native_settings_page.dart';
import '../theme/app_icons.dart';
import 'tavern_chat_page.dart';
import 'tavern_usage_page.dart' show TavernUsagePage;
import 'tavern_widgets.dart';

typedef _UsageRouteTicket = ({
  int generation,
  Route<dynamic>? route,
  HostRef host,
  HostConnection? connection,
  HostConnection? liveConnection,
  Object? client,
  Tavern tavern,
});

typedef _UsageTicket = ({
  _UsageRouteTicket route,
  int revision,
  AsyncValue<List<TavernChatUsage>> usage,
  AsyncValue<List<TavernCharacter>> characters,
  TavernChatUsage row,
  int position,
  String chatId,
});

/// The native Android usage page. The public [TavernUsagePage] dispatches here
/// directly and deliberately has no Flutter-page fallback.
class NativeTavernUsagePage extends ConsumerStatefulWidget {
  const NativeTavernUsagePage({super.key});

  @override
  ConsumerState<NativeTavernUsagePage> createState() => _NativeTavernUsagePageState();
}

class _NativeTavernUsagePageState extends ConsumerState<NativeTavernUsagePage> {
  ProviderSubscription<AsyncValue<List<TavernChatUsage>>>? _usageSubscription;
  ProviderSubscription<AsyncValue<List<TavernCharacter>>>? _charactersSubscription;
  Route<dynamic>? _route;
  var _generation = 0;
  var _revision = 0;
  var _routeCurrent = true;

  @override
  void initState() {
    super.initState();
    // A -> B -> A retires A's first callbacks even when the same objects return.
    ref.listenManual(activeHostProvider, (_, _) => _retire());
    ref.listenManual(activeConnectionProvider, (_, _) => _retire());
    ref.listenManual(readListLiveConnectionProvider, (_, _) => _retire());
    ref.listenManual(tavernProvider, (_, _) => _retire());
    _usageSubscription = ref.listenManual(tavernAllUsageProvider, (previous, next) {
      if (identical(previous, next)) return;
      _retire();
    });
    _charactersSubscription = ref.listenManual(tavernCharactersProvider, (previous, next) {
      if (identical(previous, next)) return;
      _retire();
    });
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final route = ModalRoute.of(context);
    final current = ModalRoute.isCurrentOf(context) != false;
    // Covering and then returning must not make an old row callback valid again.
    if (!identical(_route, route) || current != _routeCurrent) _resetOwnership();
    _route = route;
    _routeCurrent = current;
  }

  @override
  void dispose() {
    _usageSubscription?.close();
    _charactersSubscription?.close();
    _resetOwnership();
    super.dispose();
  }

  void _resetOwnership() {
    _generation++;
    _revision++;
  }

  void _retire() {
    if (!mounted) return;
    setState(_resetOwnership);
  }

  _UsageRouteTicket _routeTicket() => (
    generation: _generation,
    route: _route,
    host: ref.read(activeHostProvider),
    connection: ref.read(activeConnectionProvider).value,
    liveConnection: ref.read(readListLiveConnectionProvider),
    client: ref.read(activeConnectionProvider).value?.client ?? ref.read(readListLiveConnectionProvider)?.client,
    tavern: ref.read(tavernProvider),
  );

  _UsageTicket _ticket(
    AsyncValue<List<TavernChatUsage>> usage,
    AsyncValue<List<TavernCharacter>> characters,
    List<TavernChatUsage> rows,
    int position,
  ) {
    final row = rows[position];
    return (
      route: _routeTicket(),
      revision: _revision,
      usage: usage,
      characters: characters,
      row: row,
      position: position,
      chatId: row.chat.id,
    );
  }

  bool _baseOwns(_UsageRouteTicket ticket) {
    if (!mounted) return false;
    final connection = ref.read(activeConnectionProvider).value;
    final live = ref.read(readListLiveConnectionProvider);
    return mounted &&
        ticket.generation == _generation &&
        identical(ticket.route, _route) &&
        identical(_route, ModalRoute.of(context)) &&
        ticket.route?.isActive == true &&
        ticket.host == ref.read(activeHostProvider) &&
        identical(ticket.connection, connection) &&
        identical(ticket.liveConnection, live) &&
        identical(ticket.client, connection?.client ?? live?.client) &&
        identical(ticket.tavern, ref.read(tavernProvider));
  }

  bool _rowOwns(_UsageTicket ticket) {
    if (!_baseOwns(ticket.route) || _route?.isCurrent != true || ticket.revision != _revision) return false;
    final usage = ref.read(tavernAllUsageProvider);
    final characters = ref.read(tavernCharactersProvider);
    final rows = usage.value;
    return identical(ticket.usage, usage) &&
        identical(ticket.characters, characters) &&
        rows != null &&
        ticket.position >= 0 &&
        ticket.position < rows.length &&
        identical(rows[ticket.position], ticket.row) &&
        rows[ticket.position].chat.id == ticket.chatId;
  }

  void _open(_UsageTicket ticket) {
    if (!_rowOwns(ticket)) return;
    final navigator = ticket.route.route?.navigator;
    // Recheck after capturing the navigator: neither a stale row nor a covered
    // route may open a chat on the newer page.
    if (navigator == null || !_rowOwns(ticket)) return;
    Feel.tap();
    unawaited(navigator.push(TavernChatPage.route(ticket.chatId)));
  }

  void _cancel() {
    if (!mounted || _route?.isCurrent != true) return;
    Navigator.of(context).maybePop();
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final zh = Localizations.localeOf(context).languageCode == 'zh';
    ref.watch(activeHostProvider);
    ref.watch(activeConnectionProvider);
    ref.watch(readListLiveConnectionProvider);
    ref.watch(tavernProvider);
    final usage = ref.watch(tavernAllUsageProvider);
    final characters = ref.watch(tavernCharactersProvider);
    final all = usage.value;
    final names = {for (final c in characters.value ?? const <TavernCharacter>[]) c.id: c.name};
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];

    if (all == null) {
      groups.add(data.group('tavern-usage-state', '', [data.info('tavern-usage-loading', l10n.commonInProgress, '')]));
    } else if (all.isEmpty) {
      groups.add(
        data.group('tavern-usage-state', '', [
          {...data.info('tavern-usage-none', l10n.tavernSessionUsageNone, ''), 'icon': AppIcons.chart.codePoint},
        ]),
      );
    } else {
      final prompt = all.fold(0, (n, c) => n + c.usage.prompt);
      final cacheHit = all.fold(0, (n, c) => n + c.usage.cacheHit);
      final completion = all.fold(0, (n, c) => n + c.usage.completion);
      final cost = all.fold(0.0, (n, c) => n + c.usage.cost);
      final replies = all.fold(0, (n, c) => n + c.usage.replies);
      final unpriced = all.fold(0, (n, c) => n + c.usage.unpriced);
      groups.add(
        data.group('tavern-usage-total-group', '', [
          data.info('tavern-usage-total-tokens-in', l10n.tavernStageTokensIn, tavernTokenCount(prompt, zh: zh)),
          data.info('tavern-usage-total-cache', l10n.tavernStageCache, switch (prompt) {
            0 => '—',
            final prompt => '${(100 * cacheHit / prompt).round()}%',
          }),
          data.info('tavern-usage-total-tokens-out', l10n.tavernStageTokensOut, tavernTokenCount(completion, zh: zh)),
          if (replies - unpriced > 0)
            data.info('tavern-usage-total-cost', l10n.tavernSessionUsageCost('US\$${tavernUsd(cost)}'), ''),
          if (unpriced > 0) data.info('tavern-usage-total-unpriced', l10n.tavernSessionUsageUnpriced(unpriced), ''),
          data.info('tavern-usage-total-note', l10n.tavernUsageAllNote, ''),
        ]),
      );

      final rows = <NativeRow>[];
      for (final (index, c) in all.indexed) {
        final ticket = _ticket(usage, characters, all, index);
        final editable = _rowOwns(ticket);
        final id = 'tavern-usage-chat-$index';
        if (editable) data.actions[id] = (_) => _open(ticket);
        rows.add({
          'id': id,
          'kind': 'action',
          'title': [?names[c.chat.characterId], if (c.chat.title.trim().isNotEmpty) c.chat.title.trim()].join(' · '),
          'detail': [
            l10n.tavernUsageChatReplies(c.usage.replies, tavernTokenCount(c.usage.completion, zh: zh)),
            if (c.usage.replies > c.usage.unpriced) tavernCostLabel(l10n, c.usage.cost),
            tavernTokenCount(c.total, zh: zh),
          ].join('\n'),
          'enabled': editable,
          'icon': AppIcons.chat.codePoint,
        });
      }
      groups.add(data.group('tavern-usage-chats', '', rows));
    }

    return NativeSettingsPage(
      title: l10n.tavernUsageStats,
      data: data,
      groups: groups,
      scope: (usage, characters, _generation, _revision, _route, _routeCurrent),
      onCancel: _cancel,
    );
  }
}
