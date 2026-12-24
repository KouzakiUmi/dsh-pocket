// Android mirror of 世界书 › 测一下. Dart keeps the draft, preview tickets,
// result mapping, child editor and every stale-result fence. Kotlin only
// renders stable positional rows. The multiline editor stays Flutter because
// the native draft row currently cannot express autofocus or a 2–6 line field.
import 'dart:async';
import 'dart:convert';

import 'package:dsh_tavern/dsh_tavern.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../../state/read_list_identity.dart';
import '../../tavern/tavern_provider.dart';
import '../common/app_dialog.dart';
import '../settings/native_settings_page.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'tavern_lorebook_page.dart';
import 'tavern_lorebook_test_page.dart';

typedef _TestRouteTicket = ({
  int generation,
  String characterId,
  Route<dynamic>? route,
  HostRef host,
  HostConnection? connection,
  HostConnection? liveConnection,
  Object? client,
  Tavern tavern,
});

typedef _TestTicket = ({
  _TestRouteTicket route,
  int revision,
  AsyncValue<({String? name, List<TavernBookEntry> entries})> async,
  ({String? name, List<TavernBookEntry> entries})? book,
  List<TavernBookEntry> entries,
  int documentVersion,
  int overlay,
});

class _TestRequest {
  const _TestRequest(this.ticket, this.route);

  final int ticket;
  final _TestRouteTicket route;
}

/// The native Android test page. The public [TavernLorebookTestPage] dispatches
/// here directly and deliberately has no Flutter-page fallback.
class NativeTavernLorebookTestPage extends ConsumerStatefulWidget {
  const NativeTavernLorebookTestPage({super.key, required this.characterId});

  final String characterId;

  @override
  ConsumerState<NativeTavernLorebookTestPage> createState() => _NativeTavernLorebookTestPageState();
}

class _NativeTavernLorebookTestPageState extends ConsumerState<NativeTavernLorebookTestPage> {
  final _text = TextEditingController();
  final _overlayRoutes = <Route<dynamic>>{};
  ProviderSubscription<AsyncValue<({String? name, List<TavernBookEntry> entries})>>? _bookSubscription;
  Route<dynamic>? _route;
  _TestRequest? _request;
  var _generation = 0;
  var _revision = 0;
  var _overlay = 0;
  var _documentVersion = 0;
  var _ticketSerial = 0;
  var _routeCurrent = true;
  var _skipRouteRetire = false;
  var _reconcilingBook = false;
  var _busy = false;
  String? _tried;
  Map<String, Object?>? _result;
  String? _error;

  @override
  void initState() {
    super.initState();
    // A -> B -> A retires A's first callbacks even when the same objects return.
    ref.listenManual(activeHostProvider, (_, _) => _retire());
    ref.listenManual(activeConnectionProvider, (_, _) => _retire());
    ref.listenManual(readListLiveConnectionProvider, (_, _) => _retire());
    ref.listenManual(tavernProvider, (_, _) => _retire());
    _watchBook();
  }

  void _watchBook() {
    _bookSubscription?.close();
    _bookSubscription = ref.listenManual(tavernCardBookProvider(widget.characterId), (previous, next) {
      final before = previous?.value;
      final after = next.value;
      if (identical(before, after)) return;
      // The first data is the initial snapshot, not a replacement of a row.
      if (before == null && after != null) return;
      _documentVersion++;
      // The child editor owns its document while open. Its return reconciles
      // the new snapshot through _endOverlay and then retries the last line.
      if (_overlay > 0 || _reconcilingBook) return;
      _retire();
    });
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    _route = ModalRoute.of(context);
    final current = ModalRoute.isCurrentOf(context) != false;
    if (!_routeCurrent && current && _overlay == 0) {
      final ownReturn = _skipRouteRetire;
      _skipRouteRetire = false;
      if (!ownReturn) {
        _generation++;
        _revision++;
        _ticketSerial++;
        _request = null;
        _busy = false;
        _error = null;
        _reconcilingBook = false;
      }
    }
    _routeCurrent = current;
  }

  @override
  void didUpdateWidget(NativeTavernLorebookTestPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.characterId != widget.characterId) {
      _generation++;
      _revision++;
      _ticketSerial++;
      _request = null;
      _busy = false;
      _reconcilingBook = false;
      _tried = null;
      _result = null;
      _error = null;
      _watchBook();
      _closeOverlays();
    }
  }

  @override
  void dispose() {
    _bookSubscription?.close();
    _generation++;
    _revision++;
    _overlay++;
    _ticketSerial++;
    _request = null;
    _reconcilingBook = false;
    _text.dispose();
    super.dispose();
  }

  void _retire() {
    if (!mounted) return;
    setState(() {
      _generation++;
      _revision++;
      _ticketSerial++;
      _request = null;
      _busy = false;
      _reconcilingBook = false;
      _tried = null;
      _result = null;
      _error = null;
    });
    _closeOverlays();
  }

  void _closeOverlays() {
    final route = _route;
    if (route == null || _overlayRoutes.isEmpty) return;
    final navigator = Navigator.of(context, rootNavigator: true);
    final remaining = {..._overlayRoutes};
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted || !navigator.mounted || !route.isActive) return;
      navigator.popUntil((candidate) {
        if (candidate == route) return true;
        if (remaining.remove(candidate)) return false;
        return true;
      });
    });
  }

  _TestRouteTicket _routeTicket() => (
    generation: _generation,
    characterId: widget.characterId,
    route: _route,
    host: ref.read(activeHostProvider),
    connection: ref.read(activeConnectionProvider).value,
    liveConnection: ref.read(readListLiveConnectionProvider),
    client: ref.read(activeConnectionProvider).value?.client ?? ref.read(readListLiveConnectionProvider)?.client,
    tavern: ref.read(tavernProvider),
  );

  _TestTicket _ticket([AsyncValue<({String? name, List<TavernBookEntry> entries})>? async]) {
    // Explicit type: `??` infers ref.read's generic from the nullable left
    // operand, which would otherwise widen this to a nullable AsyncValue.
    final AsyncValue<({String? name, List<TavernBookEntry> entries})> book =
        async ?? ref.read(tavernCardBookProvider(widget.characterId));
    return (
      route: _routeTicket(),
      revision: _revision,
      async: book,
      book: book.value,
      entries: book.value?.entries ?? const <TavernBookEntry>[],
      documentVersion: _documentVersion,
      overlay: _overlay,
    );
  }

  bool _baseOwns(_TestRouteTicket ticket) {
    final connection = ref.read(activeConnectionProvider).value;
    final live = ref.read(readListLiveConnectionProvider);
    return mounted &&
        ticket.generation == _generation &&
        ticket.characterId == widget.characterId &&
        identical(ticket.route, _route) &&
        identical(_route, ModalRoute.of(context)) &&
        ticket.route?.isActive == true &&
        ticket.host == ref.read(activeHostProvider) &&
        identical(ticket.connection, connection) &&
        identical(ticket.liveConnection, live) &&
        identical(ticket.client, connection?.client ?? live?.client) &&
        identical(ticket.tavern, ref.read(tavernProvider));
  }

  bool _rowOwns(_TestTicket ticket) {
    final async = ref.read(tavernCardBookProvider(widget.characterId));
    return _baseOwns(ticket.route) &&
        _route?.isCurrent == true &&
        ticket.revision == _revision &&
        ticket.overlay == _overlay &&
        ticket.overlay == 0 &&
        !_reconcilingBook &&
        ticket.documentVersion == _documentVersion &&
        ticket.book != null &&
        identical(ticket.async, async) &&
        identical(ticket.book, async.value) &&
        identical(ticket.entries, async.value?.entries);
  }

  bool _requestBaseOwns(_TestRequest request) =>
      mounted && _busy && identical(_request, request) && request.ticket == _ticketSerial && _baseOwns(request.route);

  bool _requestOwns(_TestRequest request) => _requestBaseOwns(request) && _route?.isCurrent == true;

  void _dropCoveredRequest(_TestRequest request) {
    // The input editor may be opened while a preview is running. A result
    // arriving under that owned dialog is stale, but must not leave the page
    // busy forever when the dialog closes.
    if (!_requestBaseOwns(request) || _route?.isCurrent != false || _overlay == 0) return;
    setState(() {
      _request = null;
      _busy = false;
      _revision++;
    });
  }

  int _beginOverlay() {
    _skipRouteRetire = false;
    setState(() {
      _overlay++;
      _revision++;
    });
    return _overlay;
  }

  void _endOverlay(int overlay) {
    if (!mounted || overlay != _overlay) return;
    setState(() {
      _overlay--;
      _revision++;
      if (_overlay == 0 && !_routeCurrent) _skipRouteRetire = true;
    });
  }

  Future<void> _test(_TestTicket ticket, [String? line]) async {
    if (_busy || !_rowOwns(ticket)) return;
    await _preview(ticket.route, line ?? _text.text.trim());
  }

  Future<void> _preview(_TestRouteTicket route, String text) async {
    if (_busy || !_baseOwns(route) || _route?.isCurrent != true) return;
    final l10n = context.l10n;
    final request = _TestRequest(++_ticketSerial, route);
    setState(() {
      _request = request;
      _busy = true;
      _error = null;
      _revision++;
    });
    try {
      final result = await request.route.tavern.previewCharacterBook(request.route.characterId, text);
      if (!_requestOwns(request)) {
        _dropCoveredRequest(request);
        return;
      }
      setState(() {
        _busy = false;
        _request = null;
        _tried = text;
        _result = result;
        _revision++;
      });
    } on Object catch (e) {
      if (!_requestOwns(request)) {
        _dropCoveredRequest(request);
        return;
      }
      setState(() {
        _busy = false;
        _request = null;
        _result = null;
        _error = l10n.tavernLoreTestFailed('$e');
        _revision++;
      });
    }
  }

  void _setText(_TestTicket ticket, String value) {
    if (!_rowOwns(ticket)) return;
    setState(() {
      _text.value = TextEditingValue(
        text: value,
        selection: TextSelection.collapsed(offset: value.length),
      );
      _revision++;
    });
  }

  Future<void> _editText(_TestTicket ticket) async {
    if (!_rowOwns(ticket)) return;
    final before = _text.text;
    final overlay = _beginOverlay();
    Route<dynamic>? dialogRoute;
    final l10n = context.l10n;
    try {
      final edited = await showAppDialog<String>(
        context: context,
        onRouteChanged: (route, _) {
          dialogRoute = route;
          if (route != null) _overlayRoutes.add(route);
        },
        builder: (_) =>
            _TestInputDialog(initial: before, title: l10n.tavernLoreTestInput, hint: l10n.tavernLoreTestHint),
      );
      if (!mounted || overlay != _overlay || !_baseOwns(ticket.route)) return;
      if (ticket.documentVersion != _documentVersion) {
        _endOverlay(overlay);
        _retire();
        return;
      }
      if (edited == null) return;
      _endOverlay(overlay);
      _setText(_ticket(), edited);
    } finally {
      if (dialogRoute != null) _overlayRoutes.remove(dialogRoute!);
      _endOverlay(overlay);
    }
  }

  Future<void> _open(_TestTicket ticket, TavernBookEntry entry) async {
    if (_busy || !_rowOwns(ticket)) return;
    final current = TavernCardBookHome(ticket.route.characterId).currentEntry(ref, entry);
    if (current.index != entry.index || _raw(current.entry) != _raw(entry.entry)) return;
    final overlay = _beginOverlay();
    final route = TavernLorebookEntryPage.route(characterId: ticket.route.characterId, entry: entry);
    _overlayRoutes.add(route);
    try {
      await Navigator.of(context).push(route);
    } finally {
      _overlayRoutes.remove(route);
      _endOverlay(overlay);
    }
    final tried = _tried;
    if (!mounted || _overlay != 0 || _route?.isCurrent != true || tried == null) return;
    // The editor invalidates the card book just before popping. Reconcile that
    // refresh explicitly so a receipt delivered after the pop cannot retire the
    // retry that the original page always starts on return.
    setState(() {
      _reconcilingBook = true;
      _revision++;
    });
    try {
      await ref.read(tavernCardBookProvider(ticket.route.characterId).future);
    } on Object {
      // A failed book read must not revive an old result or pop another route.
    }
    if (!mounted) return;
    if (!_baseOwns(ticket.route) || _route?.isCurrent != true || _overlay != 0) {
      setState(() {
        _reconcilingBook = false;
        _revision++;
      });
      return;
    }
    setState(() {
      _reconcilingBook = false;
      _revision++;
    });
    await _preview(ticket.route, tried);
  }

  void _cancel() {
    if (!mounted || _route?.isCurrent != true) return;
    Navigator.of(context).maybePop();
  }

  void _refresh(_TestTicket ticket) {
    if (_baseOwns(ticket.route)) ref.invalidate(tavernCardBookProvider(ticket.route.characterId));
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    ref.watch(activeHostProvider);
    ref.watch(activeConnectionProvider);
    ref.watch(readListLiveConnectionProvider);
    ref.watch(tavernProvider);
    final async = ref.watch(tavernCardBookProvider(widget.characterId));
    final ticket = _ticket(async);
    final editable = _rowOwns(ticket);
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];
    final danger = DshColors.of(context).danger.toARGB32();
    final entries = ticket.entries;
    final result = _result;
    final hits = [
      if (result?['activated'] case final List<Object?> list)
        for (final hit in list)
          if (hit is Map<String, Object?>) hit,
    ];

    groups.add(
      data.group('tavern-lore-test-input-group', '', [
        {
          ...data.link(
            'tavern-lore-test-input',
            l10n.tavernLoreTestInput,
            editable ? () => unawaited(_editText(ticket)) : null,
            detail: _draftPreview(_text.text),
          ),
          'icon': AppIcons.edit.codePoint,
        },
      ], footer: l10n.tavernLoreTestNote),
    );
    groups.add(
      data.group('tavern-lore-test-actions', '', [
        {
          ...data.link('tavern-lore-test-run', l10n.tavernLoreTest, editable ? () => unawaited(_test(ticket)) : null),
          'icon': AppIcons.play.codePoint,
          'enabled': editable && !_busy,
        },
        if (_busy) data.info('tavern-lore-test-busy', l10n.commonInProgress, ''),
      ]),
    );
    if (async.value == null) {
      final error = async.hasError ? '${async.error}'.split('\n').first : l10n.commonFailedTryAgain;
      groups.add(
        data.group('tavern-lore-test-state', '', [
          {
            ...data.info(
              'tavern-lore-test-loading',
              l10n.tavernLoreTestTitle,
              async.isLoading ? l10n.commonInProgress : error,
            ),
            if (async.hasError) 'detailColor': danger,
          },
          if (async.hasError) data.link('tavern-lore-test-refresh', l10n.commonRetry, () => _refresh(ticket)),
        ]),
      );
    } else if (_error case final error?) {
      groups.add(
        data.group('tavern-lore-test-error-group', '', [
          {...data.info('tavern-lore-test-error', l10n.tavernLoreTest, error), 'detailColor': danger},
        ]),
      );
    } else if (result != null) {
      if (hits.isEmpty) {
        groups.add(
          data.group('tavern-lore-test-none-group', '', [
            data.info('tavern-lore-test-none', l10n.tavernLoreTestNone, ''),
          ]),
        );
      } else {
        groups.add(
          data.group('tavern-lore-test-hits', l10n.tavernLoreTestHits(hits.length), [
            for (final (position, hit) in hits.indexed) _hitRow(data, ticket, entries, hit, position),
          ]),
        );
      }
      if (result['overflowed'] == true) {
        groups.add(
          data.group('tavern-lore-test-overflow-group', '', [
            data.info('tavern-lore-test-overflow', l10n.tavernLoreTestOverflow, ''),
          ]),
        );
      }
    }
    return NativeSettingsPage(
      title: l10n.tavernLoreTestTitle,
      data: data,
      groups: groups,
      scope: (ticket, async, _error, _busy, _result, _reconcilingBook),
      targetRow: _error == null ? null : 'tavern-lore-test-error',
      onCancel: _cancel,
    );
  }

  NativeRow _hitRow(
    NativeSettingsData data,
    _TestTicket ticket,
    List<TavernBookEntry> entries,
    Map<String, Object?> hit,
    int position,
  ) {
    final l10n = data.l10n;
    final entry = tavernBookEntryForHit(entries, hit);
    final content = hit['content'] is String ? (hit['content']! as String).trim() : '';
    final order = hit['order'];
    final meta = [
      tavernHitReason(l10n, hit),
      tavernHitPosition(l10n, hit),
      if (order is num) l10n.tavernLoreOrder('$order'),
    ].where((s) => s.isNotEmpty).join(' · ');
    final title = entry == null ? content.split('\n').first : tavernBookEntryTitle(entry.entry);
    final id = 'tavern-lore-hit-$position';
    final editable = _rowOwns(ticket) && !_busy && entry != null;
    if (editable) {
      data.actions[id] = (_) => unawaited(_open(ticket, entry!));
    }
    final heading = title.isEmpty ? '—' : title;
    return {
      'id': id,
      'kind': 'action',
      'title': heading,
      'detail': [meta, if (content.isNotEmpty) _hitContentPreview(content)].join('\n'),
      'enabled': editable,
      'icon': AppIcons.lorebook.codePoint,
    };
  }
}

String _raw(Map<String, Object?> entry) => jsonEncode(entry);

String _hitContentPreview(String content) {
  final lines = content.split('\n').take(2).join('\n');
  final characters = lines.characters;
  return characters.length <= 240 ? lines : '${characters.take(240)}…';
}

String? _draftPreview(String text) {
  for (final line in text.split('\n')) {
    final value = line.trim();
    if (value.isEmpty) continue;
    final characters = value.characters;
    return characters.length <= 80 ? value : '${characters.take(80)}…';
  }
  return null;
}

/// Owns the temporary edit so Cancel really discards it. The committed draft
/// remains in the page's controller and is never trimmed until a test runs.
class _TestInputDialog extends StatefulWidget {
  const _TestInputDialog({required this.initial, required this.title, required this.hint});

  final String initial;
  final String title;
  final String hint;

  @override
  State<_TestInputDialog> createState() => _TestInputDialogState();
}

class _TestInputDialogState extends State<_TestInputDialog> {
  late final _field = TextEditingController(text: widget.initial);

  @override
  void dispose() {
    _field.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    return AlertDialog(
      title: Text(widget.title),
      content: SizedBox(
        width: 560,
        child: TextField(
          key: const ValueKey('tavern-lore-test-input'),
          controller: _field,
          autofocus: true,
          minLines: 2,
          maxLines: 6,
          keyboardType: TextInputType.multiline,
          decoration: InputDecoration(hintText: widget.hint),
        ),
      ),
      actions: [
        TextButton(onPressed: () => Navigator.pop(context), child: Text(l10n.commonCancel)),
        FilledButton(
          key: const ValueKey('tavern-lore-test-input-save'),
          onPressed: () => Navigator.pop(context, _field.text),
          child: Text(l10n.commonSave),
        ),
      ],
    );
  }
}
