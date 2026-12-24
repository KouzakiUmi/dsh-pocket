// Android mirror of WorkshopPublishPage. Dart keeps the complete publish
// lifecycle, account/session ownership, source/form drafts, cover bytes,
// idempotent submit/recovery operations and every stale-result fence. Kotlin
// only renders stable settings rows. The existing Flutter form, source picker,
// disclosure, sign-in, review and recovery dialog remain complex child flows.
import 'dart:async';
import 'dart:typed_data';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../state/attachments.dart' show formatBytes;
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../../state/workshop_auth_state.dart';
import '../../state/workshop_publication.dart';
import '../../state/workshop_publish_sources.dart';
import '../../state/workshop_publish_state.dart';
import '../../workshop/workshop_models.dart';
import '../../workshop/workshop_preview.dart';
import '../common/brief_notice.dart';
import '../common/discard_guard.dart';
import '../settings/native_settings_page.dart';
import '../theme/app_icons.dart';
import 'workshop_auto_cover.dart';
import 'workshop_disclosure.dart';
import 'workshop_publish_form.dart';
import 'workshop_publish_preview.dart';
import 'workshop_publish_recovery.dart';
import 'workshop_publish_text.dart';
import 'workshop_sign_in.dart';
import 'workshop_text.dart';
import 'workshop_widgets.dart';

enum _Step {
  loading,
  unreachable,
  closed,
  signIn,
  disclosure,
  profile,
  checkFailed,
  sending,
  result,
  unfinished,
  sources,
  form,
  review,
}

/// Everything a row, child flow or asynchronous operation must still match.
/// State/result identities are deliberately not sent to Android.
typedef _PublishTicket = ({
  int generation,
  int overlay,
  Route<dynamic>? route,
  HostRef host,
  HostConnection? connection,
  Object? client,
  Object accessSession,
  Object publishSession,
  Uri? worker,
  Uri? account,
  int? accountId,
  WorkshopPublishState publish,
  WorkshopPublishSource? source,
  WorkshopPublicationInput input,
  WorkshopPublishPhase phase,
  WorkshopSubmission? result,
  WorkshopMetadata? prepared,
});

class NativeWorkshopPublishPage extends ConsumerStatefulWidget {
  const NativeWorkshopPublishPage({super.key});

  @override
  ConsumerState<NativeWorkshopPublishPage> createState() => _NativeWorkshopPublishPageState();
}

class _NativeWorkshopPublishPageState extends ConsumerState<NativeWorkshopPublishPage> {
  Object? _restoreAsked;
  WorkshopSubmission? _seenResult;
  String? _feltAccepted;
  bool _editing = false;
  int _formEpoch = 0;
  WorkshopPublicationInput? _seed;
  ({String kind, WorkshopPublicationInput input})? _carry;
  int _rechecks = 0;
  WorkshopCover? _cover;
  bool _autoCoverPending = false;
  WorkshopPendingAbandonOffer? _letGoAsked;
  bool _letGoOffered = false;

  int _generation = 0;
  int _overlay = 0;
  bool _overlayOpen = false;
  bool _formOpen = false;
  bool _reviewOpen = false;
  bool _signInOpen = false;
  Object? _operation;
  Route<dynamic>? _route;
  Route<dynamic>? _childRoute;
  final _childView = ValueNotifier<int>(0);
  late HostRef _host;
  HostConnection? _connection;
  Object? _client;

  @override
  void initState() {
    super.initState();
    _host = ref.read(activeHostProvider);
    _connection = ref.read(activeConnectionProvider).value;
    _client = _connection?.client;
    final publish = ref.read(workshopPublishProvider);
    _letGoAsked = publish.abandonOffer;
    _letGoOffered = publish.canRequestPendingAbandonment;
    final status = publish.result?.status;
    if (publish.phase == WorkshopPublishPhase.complete &&
        !publish.hasPending &&
        !publish.working &&
        publish.preferenceError == null &&
        publish.cleanupError == null &&
        (status == WorkshopSubmissionStatus.pending || status == WorkshopSubmissionStatus.approved)) {
      _seenResult = publish.result;
    }
    _feltAccepted = publish.result?.id;
    // A -> B -> A retires A's first callbacks even if its objects return.
    ref.listenManual(activeHostProvider, (_, _) => _targetChanged());
    ref.listenManual(activeConnectionProvider, (_, _) => _targetChanged());
    ref.listenManual(workshopAccessProvider.select((value) => value.session), (_, _) => _targetChanged());
    ref.listenManual(workshopAccessProvider, (_, _) => _scheduleRestore());
    ref.listenManual(workshopPublishProvider, _onPublishChanged);
    _scheduleRestore();
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    _route = ModalRoute.of(context);
  }

  @override
  void dispose() {
    _generation++;
    _overlay++;
    _operation = null;
    _childView.dispose();
    super.dispose();
  }

  bool _identified(WorkshopAccessState access) =>
      !access.loading &&
      access.error == null &&
      access.capabilities != null &&
      access.signedIn &&
      access.disclosureAccepted &&
      access.accountId != null;

  void _scheduleRestore() {
    final generation = _generation;
    scheduleMicrotask(() {
      if (mounted && generation == _generation) _restoreOnce();
    });
  }

  /// Read-only and once per publish/account session, exactly as the Flutter page.
  void _restoreOnce() {
    final publish = ref.read(workshopPublishProvider);
    if (!_identified(ref.read(workshopAccessProvider)) || publish.pendingChecked || publish.working) return;
    if (identical(_restoreAsked, publish.session)) return;
    _restoreAsked = publish.session;
    unawaited(ref.read(workshopPublishProvider.notifier).restorePending());
  }

  void _targetChanged() {
    if (!mounted) return;
    _host = ref.read(activeHostProvider);
    _connection = ref.read(activeConnectionProvider).value;
    _client = _connection?.client;
    _retire(keepOverlays: _signInOpen);
    _seenResult = null;
    _editing = false;
    _seed = null;
    _carry = null;
    _rechecks = 0;
    _cover = null;
    _autoCoverPending = false;
    _formEpoch++;
    _letGoAsked = null;
    _letGoOffered = false;
    _scheduleRestore();
  }

  void _retire({bool keepOverlays = false}) {
    _generation++;
    _overlay++;
    _overlayOpen = false;
    _formOpen = false;
    _reviewOpen = false;
    _operation = null;
    if (!keepOverlays) _closeChildRoutes();
    if (mounted) setState(() {});
  }

  void _closeChildRoutes() {
    final child = _childRoute;
    _childRoute = null;
    if (child == null) return;
    final navigator = Navigator.of(context);
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted || !navigator.mounted || !child.isActive) return;
      // Remove only the child this page opened. A newer route above it is not
      // ours to pop, even when an old operation finishes late.
      navigator.removeRoute(child);
    });
  }

  void _onPublishChanged(WorkshopPublishState? before, WorkshopPublishState now) {
    final accepted = now.result;
    if (before != null &&
        before.phase != WorkshopPublishPhase.complete &&
        now.phase == WorkshopPublishPhase.complete &&
        accepted != null &&
        accepted.id != _feltAccepted &&
        (accepted.status == WorkshopSubmissionStatus.pending || accepted.status == WorkshopSubmissionStatus.approved)) {
      _feltAccepted = accepted.id;
      Feel.finished();
    }
    if (before != null && !identical(before.session, now.session)) {
      _targetChanged();
    } else {
      if (!now.working) _letGoOffered = now.canRequestPendingAbandonment;
      final step = _stepOf(ref.read(workshopAccessProvider), now);
      if (_formOpen &&
          (step == _Step.review || step == _Step.sending || step == _Step.result || step == _Step.unfinished)) {
        _closeChildRoutes();
      }
      if (_reviewOpen && (step == _Step.sending || step == _Step.result || step == _Step.unfinished)) {
        _closeChildRoutes();
      }
    }
    final offer = now.abandonOffer;
    if (offer != null && !identical(offer, _letGoAsked)) {
      _letGoAsked = offer;
      if (ModalRoute.of(context)?.isCurrent == true || _childRoute?.isCurrent == true) {
        unawaited(_askLetGo(offer));
      }
    }
    _scheduleRestore();
  }

  WorkshopCover? _coverOf(WorkshopPublishState publish) =>
      _cover != null && identical(publish.source?.preview, _cover!.input) ? _cover : null;

  bool _sameSource(WorkshopPublishSource? a, WorkshopPublishSource? b) =>
      identical(a, b) ||
      a != null &&
          b != null &&
          a.kind == b.kind &&
          a.localId == b.localId &&
          identical(a.library, b.library) &&
          identical(a.store, b.store) &&
          identical(a.themeLibrary, b.themeLibrary);

  _Step _stepOf(WorkshopAccessState access, WorkshopPublishState publish) {
    if (access.accountRestoring || access.loading && access.capabilities == null) return _Step.loading;
    final stale = access.error?.code == 'workshop_confirmation_stale';
    final reoffer = stale && access.disclosure != null && !access.disclosureAccepted;
    if (access.error != null && !reoffer) return _Step.unreachable;
    if (access.capabilities == null) return _Step.loading;
    final known = access.signedIn && access.disclosureAccepted && access.accountId != null;
    if (!access.uploadsEnabled && !known) return _Step.closed;
    if (!access.signedIn) return _Step.signIn;
    if (!access.disclosureAccepted) return access.disclosure == null ? _Step.loading : _Step.disclosure;
    if (access.accountId == null) return _Step.profile;
    if (!publish.pendingChecked) {
      final asked = identical(_restoreAsked, publish.session);
      return publish.working || !asked || access.loading ? _Step.loading : _Step.checkFailed;
    }
    if (const {
      WorkshopPublishPhase.creating,
      WorkshopPublishPhase.uploading,
      WorkshopPublishPhase.awaitingResponse,
    }.contains(publish.phase)) {
      return _Step.sending;
    }
    final restart = publish.result != null && identical(publish.result, _seenResult);
    if (publish.result != null && !restart) return _Step.result;
    if (publish.hasPending) return _Step.unfinished;
    if (!access.uploadsEnabled) return _Step.closed;
    final source = publish.source;
    if (source == null || restart) return _Step.sources;
    if (publish.preparedMetadata != null && publish.phase == WorkshopPublishPhase.ready && !_editing) {
      return _Step.review;
    }
    return _Step.form;
  }

  _PublishTicket _ticket() {
    final access = ref.read(workshopAccessProvider);
    final publish = ref.read(workshopPublishProvider);
    return (
      generation: _generation,
      overlay: _overlay,
      route: _route,
      host: _host,
      connection: _connection,
      client: _client,
      accessSession: access.session,
      publishSession: publish.session,
      worker: access.worker,
      account: access.account,
      accountId: access.accountId,
      publish: publish,
      source: publish.source,
      input: publish.input,
      phase: publish.phase,
      result: publish.result,
      prepared: publish.preparedMetadata,
    );
  }

  bool _baseOwns(_PublishTicket ticket) {
    final access = ref.read(workshopAccessProvider);
    final publish = ref.read(workshopPublishProvider);
    final connection = ref.read(activeConnectionProvider).value;
    return mounted &&
        ticket.generation == _generation &&
        identical(ticket.route, _route) &&
        identical(_route, ModalRoute.of(context)) &&
        ticket.route?.isActive == true &&
        ticket.host == ref.read(activeHostProvider) &&
        identical(ticket.connection, connection) &&
        identical(ticket.client, connection?.client) &&
        identical(ticket.connection, _connection) &&
        identical(ticket.client, _client) &&
        identical(ticket.accessSession, access.session) &&
        identical(ticket.publishSession, publish.session) &&
        ticket.worker == access.worker &&
        ticket.account == access.account &&
        ticket.accountId == access.accountId;
  }

  bool _stateOwns(_PublishTicket ticket) {
    final publish = ref.read(workshopPublishProvider);
    return identical(ticket.publish, publish) &&
        identical(ticket.source, publish.source) &&
        identical(ticket.input, publish.input) &&
        ticket.phase == publish.phase &&
        identical(ticket.result, publish.result) &&
        identical(ticket.prepared, publish.preparedMetadata);
  }

  bool _actionOwns(_PublishTicket ticket) =>
      _baseOwns(ticket) &&
      ticket.overlay == _overlay &&
      _stateOwns(ticket) &&
      !ticket.publish.working &&
      _operation == null &&
      ModalRoute.of(context)?.isCurrent == true;

  bool _childOwns(_PublishTicket ticket) =>
      _baseOwns(ticket) &&
      ticket.overlay == _overlay &&
      _overlayOpen &&
      _operation == null &&
      _childRoute?.isCurrent == true &&
      _sameSource(ticket.source, ref.read(workshopPublishProvider).source);

  bool _overlayOwns(_PublishTicket ticket) =>
      _baseOwns(ticket) &&
      ticket.overlay == _overlay &&
      _overlayOpen &&
      _operation == null &&
      ModalRoute.of(context)?.isCurrent == true;

  bool _operationOwns(_PublishTicket ticket, Object token) =>
      _baseOwns(ticket) && ticket.overlay == _overlay && identical(_operation, token);

  int _beginOverlay() {
    setState(() {
      _overlayOpen = true;
      _overlay++;
    });
    return _overlay;
  }

  void _endOverlay(int overlay) {
    if (!mounted || overlay != _overlay) return;
    setState(() => _overlayOpen = false);
  }

  Future<void> _run(_PublishTicket ticket, Future<void> Function() action, {Future<void> Function()? after}) async {
    if (!_actionOwns(ticket) && !_childOwns(ticket)) return;
    final token = Object();
    _operation = token;
    try {
      await action();
      if (_operationOwns(ticket, token)) await after?.call();
    } finally {
      if (identical(_operation, token)) _operation = null;
    }
  }

  void _say(_PublishTicket ticket, String text) {
    if (!_baseOwns(ticket) || ModalRoute.of(context)?.isCurrent != true) return;
    showBriefNotice(context, text);
  }

  void _noticeDeclined(_PublishTicket ticket, WorkshopPublishState after, WorkshopException? before) {
    if (!_baseOwns(ticket) || ModalRoute.of(context)?.isCurrent != true) return;
    workshopPublishNoticeDeclined(context, after, before);
  }

  void _leave() => unawaited(Navigator.of(context).maybePop());

  Future<void> _refresh(_PublishTicket ticket) =>
      _run(ticket, () => ref.read(workshopAccessProvider.notifier).refresh());

  Future<void> _restore(_PublishTicket ticket) =>
      _run(ticket, () => ref.read(workshopPublishProvider.notifier).restorePending());

  Future<void> _pick(_PublishTicket ticket, WorkshopPublishSource source) async {
    if (!_overlayOwns(ticket) || !_stateOwns(ticket) || ticket.publish.working) return;
    final l10n = context.l10n;
    if (!ref.read(workshopPublishProvider.notifier).selectSource(source)) {
      final refusal = ref.read(workshopPublishProvider).error;
      _say(ticket, refusal == null ? l10n.workshopErrorBusy : workshopPublishErrorText(l10n, refusal));
      return;
    }
    final takesPreview = workshopTakesPreview(ref.read(workshopAccessProvider), source.kind);
    if (source.kind == 'pet' && takesPreview) {
      workshopPublishSetPreview(context, ref, const WorkshopPreviewInput.petIdle());
    }
    setState(() {
      _seed = _carry?.kind == source.kind ? _carry!.input : null;
      _carry = null;
      _seenResult = null;
      _editing = false;
      _cover = null;
      _autoCoverPending = takesPreview;
      _formEpoch++;
    });
    if (_formOpen) _closeChildRoutes();
  }

  Future<void> _chooseSource(_PublishTicket ticket, {bool confirm = false}) async {
    if (confirm && !await DiscardGuard.confirmLeave(context)) return;
    final owns = ticket.overlay == _overlay && _overlayOpen ? _childOwns(ticket) : _actionOwns(ticket);
    if (!owns) return;
    final overlay = _beginOverlay();
    final flow = _ticket();
    try {
      final source = await showWorkshopPublishSources(context);
      if (source != null) await _pick(flow, source);
    } finally {
      _endOverlay(overlay);
    }
  }

  void _finishAutoCover(_PublishTicket ticket, int epoch, Uint8List? bytes) {
    if (!_baseOwns(ticket) ||
        ticket.overlay != _overlay ||
        !_autoCoverPending ||
        _formEpoch != epoch ||
        !identical(ticket.source, ref.read(workshopPublishProvider).source)) {
      return;
    }
    final publish = ref.read(workshopPublishProvider);
    final source = publish.source;
    WorkshopCover? cover;
    if (bytes != null && source?.kind == 'pet') {
      cover = (input: const WorkshopPreviewInput.petIdle(), bytes: bytes);
    } else if (bytes != null &&
        source != null &&
        source.preview == null &&
        !publish.working &&
        workshopTakesPreview(ref.read(workshopAccessProvider), source.kind)) {
      try {
        final input = source.kind == 'theme'
            ? WorkshopPreviewInput.themePng(bytes)
            : WorkshopPreviewInput.companionPng(bytes);
        if (ref.read(workshopPublishProvider.notifier).setPreview(input)) cover = (input: input, bytes: bytes);
      } on WorkshopException {
        // A generated image can fail the same checks as a picked cover.
      }
    }
    if (!mounted || !_baseOwns(ticket) || !_sameSource(ticket.source, ref.read(workshopPublishProvider).source)) return;
    setState(() {
      _autoCoverPending = false;
      if (cover != null) _cover = cover;
    });
    _childView.value++;
  }

  Future<void> _openForm(_PublishTicket ticket) async {
    if (!_actionOwns(ticket) || ticket.source == null) return;
    final overlay = _beginOverlay();
    final flow = _ticket();
    setState(() => _formOpen = true);
    final route = MaterialPageRoute<void>(
      builder: (_) => ValueListenableBuilder<int>(
        valueListenable: _childView,
        builder: (context, _, _) => Consumer(
          builder: (context, ref, _) {
            final publish = ref.watch(workshopPublishProvider);
            ref.watch(workshopAccessProvider);
            return WorkshopPublishForm(
              key: ValueKey(_formEpoch),
              source: ticket.source!,
              seed: _seed ?? ticket.input,
              cover: _coverOf(publish),
              generatingCover: _autoCoverPending,
              notes: _noteWidgets(),
              onCover: (cover) {
                if (!_childOwns(flow)) return;
                setState(() {
                  _autoCoverPending = false;
                  _cover = cover;
                });
                _childView.value++;
              },
              onChangeSource: () => unawaited(_chooseSource(flow, confirm: true)),
              onNext: () {
                if (!_childOwns(flow)) return;
                setState(() {
                  _autoCoverPending = false;
                  _editing = false;
                  _seed = null;
                });
                _childView.value++;
                final publish = ref.read(workshopPublishProvider);
                if (publish.preparedMetadata != null && publish.phase == WorkshopPublishPhase.ready) {
                  _closeChildRoutes();
                }
              },
            );
          },
        ),
      ),
    );
    _childRoute = route;
    try {
      await Navigator.of(context).push<void>(route);
    } finally {
      if (identical(_childRoute, route)) _childRoute = null;
      if (mounted && overlay == _overlay) setState(() => _formOpen = false);
      _endOverlay(overlay);
    }
  }

  Future<void> _openReview(_PublishTicket ticket) async {
    if (!_actionOwns(ticket) || ticket.prepared == null) return;
    final overlay = _beginOverlay();
    final flow = _ticket();
    final route = MaterialPageRoute<void>(
      builder: (_) => Consumer(
        builder: (context, ref, _) {
          ref.watch(workshopAccessProvider);
          return WorkshopPublishReview(
            cover: _coverOf(ticket.publish),
            notes: _noteWidgets(),
            onEdit: () {
              if (!_childOwns(flow)) return;
              setState(() => _editing = true);
              _closeChildRoutes();
            },
            onSubmit: () {
              final publish = ref.read(workshopPublishProvider);
              if (!identical(flow.prepared, publish.preparedMetadata) || publish.phase != WorkshopPublishPhase.ready)
                return;
              unawaited(_submit(flow));
            },
          );
        },
      ),
    );
    _childRoute = route;
    setState(() => _reviewOpen = true);
    try {
      await Navigator.of(context).push<void>(route);
    } finally {
      if (identical(_childRoute, route)) _childRoute = null;
      if (mounted) setState(() => _reviewOpen = false);
      _endOverlay(overlay);
    }
  }

  Future<void> _submit(_PublishTicket ticket) async {
    final before = ref.read(workshopPublishProvider).error;
    await _run(
      ticket,
      () => ref.read(workshopPublishProvider.notifier).submit(),
      after: () async {
        _noticeDeclined(ticket, ref.read(workshopPublishProvider), before);
      },
    );
  }

  Future<void> _resume(_PublishTicket ticket) async {
    final before = ref.read(workshopPublishProvider).error;
    await _run(
      ticket,
      () async {
        if (before?.resultUnknown ?? false) setState(() => _rechecks++);
        await ref.read(workshopPublishProvider.notifier).retrySubmission();
      },
      after: () async {
        _noticeDeclined(ticket, ref.read(workshopPublishProvider), before);
      },
    );
  }

  Future<void> _editUnsent(_PublishTicket ticket) => _run(ticket, () async {
    await ref.read(workshopPublishProvider.notifier).discardUnsentSubmission();
    final token = _operation;
    if (token == null || !_operationOwns(ticket, token) || ref.read(workshopPublishProvider).hasPending) return;
    setState(() {
      _seed = null;
      _editing = true;
      _formEpoch++;
    });
  });

  Future<void> _sendAgain(_PublishTicket ticket) async {
    final before = ref.read(workshopPublishProvider);
    final kind = before.result?.metadata.kind;
    await _run(
      ticket,
      () => ref.read(workshopPublishProvider.notifier).startNewSubmission(),
      after: () async {
        final after = ref.read(workshopPublishProvider);
        _noticeDeclined(ticket, after, before.error);
        if (after.result != null) return;
        setState(() {
          _carry = kind == null ? null : (kind: kind, input: after.input);
          _seed = null;
          _editing = true;
          _formEpoch++;
        });
      },
    );
  }

  Future<void> _letGo(_PublishTicket ticket) async {
    final before = ref.read(workshopPublishProvider).error;
    await _run(
      ticket,
      () => ref.read(workshopPublishProvider.notifier).requestPendingAbandonment(),
      after: () async {
        _noticeDeclined(ticket, ref.read(workshopPublishProvider), before);
      },
    );
  }

  Future<void> _askLetGo(WorkshopPendingAbandonOffer offer) async {
    final before = ref.read(workshopPublishProvider);
    final overlay = _beginOverlay();
    final ticket = _ticket();
    try {
      final go = await showWorkshopLetGoDialog(context, offer, resultKnown: before.result != null);
      if (!go || !_overlayOwns(ticket) || !identical(ref.read(workshopPublishProvider).abandonOffer, offer)) return;
      await _run(
        ticket,
        () => ref.read(workshopPublishProvider.notifier).confirmPendingAbandonment(offer),
        after: () async {
          final after = ref.read(workshopPublishProvider);
          if (after.recoveryError != null) return;
          if (after.abandonOffer != null) {
            _say(ticket, context.l10n.workshopErrorBusy);
            return;
          }
          _say(ticket, context.l10n.workshopPublishLetGoDone);
          if (after.result != null) return;
          final kind = before.preparedMetadata?.kind;
          setState(() {
            _carry = after.source == null && kind != null ? (kind: kind, input: after.input) : null;
            _seed = null;
            _editing = true;
            _formEpoch++;
          });
        },
      );
    } finally {
      _endOverlay(overlay);
    }
  }

  Future<void> _cleanup(_PublishTicket ticket) =>
      _run(ticket, () => ref.read(workshopPublishProvider.notifier).retryCleanup());

  Future<void> _refreshSources(_PublishTicket ticket) async {
    if (!_actionOwns(ticket)) return;
    await ref.read(workshopPublishSourcesProvider.notifier).refresh();
  }

  Future<void> _tickRights(_PublishTicket ticket) async {
    if (!_actionOwns(ticket) && !_childOwns(ticket)) return;
    workshopPublishTickRights(context, ref);
  }

  Future<void> _backToMine(_PublishTicket ticket) async {
    if (!_actionOwns(ticket)) return;
    await Navigator.of(context).maybePop<bool>(true);
  }

  Future<void> _openDisclosure(_PublishTicket ticket) async {
    final access = ref.read(workshopAccessProvider);
    final offer = access.disclosure;
    if (!_actionOwns(ticket) || offer == null) return;
    final overlay = _beginOverlay();
    final flow = _ticket();
    try {
      final accepted = await showWorkshopDisclosureSheet(context, offer);
      if (accepted == null || !_overlayOwns(flow) || !identical(ref.read(workshopAccessProvider).disclosure, offer))
        return;
      await _run(flow, () => ref.read(workshopAccessProvider.notifier).confirmDisclosure(accepted));
    } finally {
      _endOverlay(overlay);
    }
  }

  Future<void> _openSignIn(_PublishTicket ticket) async {
    if (!_actionOwns(ticket)) return;
    final overlay = _beginOverlay();
    setState(() => _signInOpen = true);
    try {
      await showWorkshopSignInSheet(context);
    } finally {
      if (mounted) setState(() => _signInOpen = false);
      _endOverlay(overlay);
    }
  }

  List<Widget> _noteWidgets() {
    final access = ref.read(workshopAccessProvider);
    final l10n = context.l10n;
    return [
      if (access.disclosureAccepted &&
          !access.disclosureSaved &&
          !access.savingDisclosure &&
          access.preferenceError != null)
        WorkshopNote(l10n.workshopDisclosureUnsaved),
    ];
  }

  NativeRow _info(String id, String title, String detail, {IconData? icon, int? tint, bool mono = false}) => {
    'id': id,
    'title': title,
    'detail': detail,
    'kind': 'info',
    'enabled': true,
    if (icon != null) 'icon': icon.codePoint,
    if (tint != null) 'tint': tint,
    if (mono) 'mono': true,
  };

  NativeRow _summary(NativeSettingsData data, WorkshopMetadata metadata) {
    final l10n = data.l10n;
    return _info(
      'workshop-summary',
      workshopTitleOf(metadata, Localizations.localeOf(context).languageCode),
      [workshopKindText(l10n, metadata.kind), metadata.version, formatBytes(metadata.size)].join(' · '),
      icon: AppIcons.workshop,
    );
  }

  List<NativeRow> _notes(NativeSettingsData data) {
    final access = ref.read(workshopAccessProvider);
    final l10n = data.l10n;
    return [
      if (access.disclosureAccepted &&
          !access.disclosureSaved &&
          !access.savingDisclosure &&
          access.preferenceError != null)
        _info('workshop-note-disclosure', l10n.workshopDisclosureUnsaved, '', icon: AppIcons.warning),
    ];
  }

  List<NativeRow> _letGoRows(NativeSettingsData data, _PublishTicket ticket) {
    final publish = ticket.publish;
    final l10n = data.l10n;
    return [
      if (publish.recoveryError != null)
        _info(
          'workshop-recovery-error',
          workshopRecoveryErrorText(l10n, publish.recoveryError!),
          '',
          icon: AppIcons.warning,
        ),
      if (_letGoOffered)
        data.link(
          'workshop-action-let-go',
          l10n.workshopPublishLetGo,
          publish.canRequestPendingAbandonment ? () => unawaited(_letGo(ticket)) : null,
        ),
    ];
  }

  @override
  Widget build(BuildContext context) {
    final access = ref.watch(workshopAccessProvider);
    final publish = ref.watch(workshopPublishProvider);
    final step = _stepOf(access, publish);
    final ticket = _ticket();
    final data = NativeSettingsData(context.l10n);
    final colors = Theme.of(context).colorScheme;
    final rows = <NativeRow>[];

    switch (step) {
      case _Step.loading:
        rows.add(
          _info(
            'workshop-step-loading',
            publish.waitingForPreviousOperation
                ? context.l10n.workshopPublishWaitingPrevious
                : context.l10n.workshopPublishPhaseWorking,
            '',
            icon: AppIcons.workshop,
          ),
        );
      case _Step.unreachable:
        final code = access.error!.code;
        final unconfigured = code == 'workshop_unconfigured' || code == 'workshop_untrusted_origin';
        rows.add(
          _info(
            'workshop-step-unreachable',
            unconfigured ? context.l10n.workshopNotOpenTitle : context.l10n.workshopUnavailableTitle,
            workshopExceptionText(context.l10n, access.error!),
            icon: unconfigured ? AppIcons.workshop : AppIcons.offline,
          ),
        );
        if (!unconfigured) {
          rows.add(
            data.link(
              'workshop-action-retry',
              context.l10n.commonRetry,
              access.loading ? null : () => unawaited(_refresh(ticket)),
            ),
          );
        }
      case _Step.closed:
        rows.add(
          _info(
            'workshop-step-closed',
            context.l10n.workshopPublishClosedTitle,
            context.l10n.workshopPublishClosedMessage,
            icon: AppIcons.workshop,
          ),
        );
      case _Step.signIn:
        rows.add(
          _info(
            'workshop-step-sign-in',
            context.l10n.workshopPublishSignInTitle,
            context.l10n.workshopPublishSignInMessage,
            icon: AppIcons.profile,
          ),
        );
        rows.add(
          data.link('workshop-action-sign-in', context.l10n.workshopSignInTitle, () => unawaited(_openSignIn(ticket))),
        );
      case _Step.disclosure:
        rows.add(
          _info(
            'workshop-step-disclosure',
            context.l10n.workshopDisclosureTitle,
            context.l10n.workshopDisclosureLead,
            icon: AppIcons.apiKey,
          ),
        );
        if (access.error?.code == 'workshop_confirmation_stale') {
          rows.add(
            _info(
              'workshop-disclosure-stale',
              context.l10n.workshopDisclosureStale,
              '',
              icon: AppIcons.warning,
              tint: colors.error.toARGB32(),
            ),
          );
        }
        rows.add(
          data.link(
            'workshop-action-disclosure',
            context.l10n.workshopDisclosureAccept,
            () => unawaited(_openDisclosure(ticket)),
          ),
        );
      case _Step.profile:
        rows.add(
          _info(
            'workshop-step-profile',
            context.l10n.workshopPublishProfileTitle,
            context.l10n.workshopPublishProfileMessage,
            icon: AppIcons.profile,
          ),
        );
        rows.add(
          data.link('workshop-action-profile-retry', context.l10n.commonRetry, () => unawaited(_refresh(ticket))),
        );
      case _Step.checkFailed:
        final error = publish.error;
        rows.add(
          _info(
            'workshop-step-check-failed',
            context.l10n.workshopPublishCheckFailedTitle,
            error == null || error.code == 'workshop_preferences'
                ? context.l10n.workshopPublishCheckLocked
                : workshopPublishErrorText(context.l10n, error),
            icon: AppIcons.warning,
          ),
        );
        rows.add(data.link('workshop-action-check-retry', context.l10n.commonRetry, () => unawaited(_restore(ticket))));
        rows.addAll(_letGoRows(data, ticket));
      case _Step.sending:
        rows.addAll(_notes(data));
        if (publish.preparedMetadata case final metadata?) rows.add(_summary(data, metadata));
        final uploading = publish.phase == WorkshopPublishPhase.uploading;
        final counted = uploading && publish.total > 0;
        rows.add(
          _info(
            'workshop-step-sending',
            switch (publish.phase) {
              WorkshopPublishPhase.uploading => context.l10n.workshopPublishPhaseUploading,
              WorkshopPublishPhase.awaitingResponse => context.l10n.workshopPublishPhaseWaiting,
              _ => context.l10n.workshopPublishPhaseWorking,
            },
            counted
                ? '${context.l10n.workshopProgressBytes(formatBytes(publish.sent), formatBytes(publish.total))}\n${context.l10n.workshopPublishStay}'
                : context.l10n.workshopPublishStay,
            icon: AppIcons.workshop,
          ),
        );
      case _Step.result:
        rows.addAll(_notes(data));
        final result = publish.result!;
        final busy = publish.working;
        final failure = workshopPublishFailure(publish);
        final again =
            result.status == WorkshopSubmissionStatus.rejected || result.status == WorkshopSubmissionStatus.withdrawn;
        final reason = result.status == WorkshopSubmissionStatus.rejected
            ? result.reviewReason
            : result.withdrawalReason;
        final (icon, title) = switch (result.status) {
          WorkshopSubmissionStatus.approved => (AppIcons.verified, context.l10n.workshopPublishApprovedTitle),
          WorkshopSubmissionStatus.rejected => (AppIcons.blocked, context.l10n.workshopPublishRejectedTitle),
          WorkshopSubmissionStatus.withdrawn => (AppIcons.stopped, context.l10n.workshopPublishWithdrawnTitle),
          _ => (AppIcons.success, context.l10n.workshopPublishDoneTitle),
        };
        rows.add(
          _info(
            'workshop-step-result',
            title,
            result.status == WorkshopSubmissionStatus.approved
                ? context.l10n.workshopPublishApprovedMessage
                : !again
                ? context.l10n.workshopPublishDoneMessage
                : reason == null
                ? context.l10n.workshopPublishAgainMessage
                : context.l10n.workshopPublishReason(reason),
            icon: icon,
          ),
        );
        rows.add(
          data.link(
            again && !publish.hasPending ? 'workshop-action-send-again' : 'workshop-action-back-mine',
            again && !publish.hasPending ? context.l10n.workshopPublishAgain : context.l10n.workshopPublishBackToMine,
            busy ? null : () => unawaited(again && !publish.hasPending ? _sendAgain(ticket) : _backToMine(ticket)),
          ),
        );
        if (publish.preferenceError != null) {
          rows.add(
            _info('workshop-result-record-error', context.l10n.workshopPublishRecordKept, '', icon: AppIcons.warning),
          );
          rows.add(
            data.link(
              'workshop-action-clear-record',
              context.l10n.commonRetry,
              busy ? null : () => unawaited(publish.hasPending || !again ? _resume(ticket) : _sendAgain(ticket)),
            ),
          );
        }
        rows.addAll(_letGoRows(data, ticket));
        if (publish.cleanupError != null) {
          rows.add(
            _info('workshop-result-cleanup-error', context.l10n.workshopPublishLeftovers, '', icon: AppIcons.warning),
          );
          rows.add(
            data.link(
              'workshop-action-cleanup',
              context.l10n.commonRetry,
              busy ? null : () => unawaited(_cleanup(ticket)),
            ),
          );
        }
        if (failure != null && failure.code != 'workshop_preferences') {
          rows.add(
            _info(
              'workshop-result-error',
              workshopPublishErrorText(context.l10n, failure),
              '',
              icon: AppIcons.warning,
              tint: colors.error.toARGB32(),
            ),
          );
        }
      case _Step.unfinished:
        rows.addAll(_notes(data));
        final failure = workshopPublishFailure(publish);
        final unknown = failure?.resultUnknown ?? false;
        final unsent = publish.canDiscardUnsentSubmission && !unknown;
        final unsaved = publish.preferenceError != null;
        rows.add(
          _info(
            'workshop-step-unfinished',
            unknown ? context.l10n.workshopPublishUnknownTitle : context.l10n.workshopPublishPendingTitle,
            unknown
                ? context.l10n.workshopPublishUnknownMessage
                : unsent
                ? context.l10n.workshopPublishPendingUnsent
                : failure == null && !unsaved
                ? context.l10n.workshopPublishPendingMessage
                : context.l10n.workshopPublishPendingLocked,
            icon: unknown ? AppIcons.question : AppIcons.workshop,
          ),
        );
        if (publish.preparedMetadata case final metadata?) rows.add(_summary(data, metadata));
        rows.add(
          data.link(
            'workshop-action-resume',
            !unknown
                ? context.l10n.workshopPublishContinue
                : _rechecks > 0
                ? context.l10n.workshopPublishCheckAgain
                : context.l10n.workshopPublishCheckResult,
            publish.working ? null : () => unawaited(_resume(ticket)),
          ),
        );
        if (failure != null && !unknown) {
          rows.add(
            _info(
              'workshop-unfinished-error',
              workshopPublishErrorText(context.l10n, failure),
              '',
              icon: AppIcons.warning,
              tint: colors.error.toARGB32(),
            ),
          );
        } else if (unsaved) {
          rows.add(
            _info(
              'workshop-unfinished-preferences',
              context.l10n.workshopErrorPreferences,
              '',
              icon: AppIcons.warning,
              tint: colors.error.toARGB32(),
            ),
          );
        }
        if (!publish.input.rightsConfirmed) {
          rows.add(
            data.switchRow(
              'workshop-action-rights',
              context.l10n.workshopPublishRights,
              workshopFieldErrorText(context.l10n, publish.fieldErrors[PublishField.rights]) ?? '',
              publish.input.rightsConfirmed,
              publish.working ? null : (_) => _tickRights(ticket),
            ),
          );
        }
        if (unsent) {
          rows.add(
            data.link(
              'workshop-action-edit-unsent',
              context.l10n.workshopPublishEditUnsent,
              () => unawaited(_editUnsent(ticket)),
            ),
          );
        }
        rows.addAll(_letGoRows(data, ticket));
      case _Step.sources:
        final sources = ref.watch(workshopPublishSourcesProvider);
        rows.add(_info('workshop-step-sources', context.l10n.workshopPublishChooseTitle, '', icon: AppIcons.workshop));
        for (final (index, source) in sources.values.indexed) {
          final block = workshopPublishBlock(access, source.kind);
          rows.add(
            _info(
              'workshop-source-$index',
              workshopSourceName(context.l10n, source),
              block == null ? workshopKindText(context.l10n, source.kind) : workshopErrorLine(context.l10n, block),
              icon: AppIcons.workshop,
            ),
          );
        }
        if (sources.loading && sources.values.isEmpty) {
          rows.add(_info('workshop-sources-loading', context.l10n.workshopPublishPhaseWorking, ''));
        }
        if (sources.values.isEmpty && !sources.loading) {
          rows.add(
            _info(
              'workshop-sources-empty',
              context.l10n.workshopPublishSourcesEmptyTitle,
              context.l10n.workshopPublishSourcesEmptyMessage,
            ),
          );
        }
        if (sources.issues.containsKey('all')) {
          rows.add(
            _info('workshop-sources-issue', context.l10n.workshopPublishSourcesIssue, '', icon: AppIcons.warning),
          );
        }
        if (sources.issues.containsKey('pet')) {
          rows.add(
            _info('workshop-sources-pets-issue', context.l10n.workshopPublishPetsIssue, '', icon: AppIcons.warning),
          );
        }
        if (sources.issues.containsKey('theme')) {
          rows.add(
            _info('workshop-sources-themes-issue', context.l10n.workshopPublishThemesIssue, '', icon: AppIcons.warning),
          );
        }
        if (sources.issues['companion'] case final issue?) {
          if (issue.code != 'workshop_companion_unavailable' || sources.values.isNotEmpty) {
            rows.add(
              _info(
                'workshop-sources-companion-issue',
                issue.code == 'workshop_companion_unavailable'
                    ? context.l10n.workshopPublishNoCompanion
                    : context.l10n.workshopPublishCompanionIssue,
                '',
                icon: AppIcons.warning,
              ),
            );
          }
        }
        if (sources.issues.isNotEmpty) {
          rows.add(
            data.link(
              'workshop-action-sources-retry',
              context.l10n.commonRetry,
              () => unawaited(_refreshSources(ticket)),
            ),
          );
        }
        rows.add(
          data.link(
            'workshop-action-sources',
            context.l10n.workshopPublishChooseTitle,
            () => unawaited(_chooseSource(ticket)),
          ),
        );
      case _Step.form:
        rows.addAll(_notes(data));
        final source = publish.source!;
        rows.add(
          _info(
            'workshop-step-form',
            workshopSourceName(context.l10n, source),
            workshopKindText(context.l10n, source.kind),
            icon: AppIcons.workshop,
          ),
        );
        if (workshopPublishFailure(publish) case final failure?) {
          rows.add(
            _info(
              'workshop-form-error',
              workshopPublishErrorText(context.l10n, failure),
              '',
              icon: AppIcons.warning,
              tint: colors.error.toARGB32(),
            ),
          );
        }
        if (publish.fieldErrors.isNotEmpty) {
          rows.add(
            _info(
              'workshop-form-fields',
              context.l10n.workshopPublishErrorInvalid,
              workshopFieldErrorText(context.l10n, publish.fieldErrors.values.first) ?? '',
            ),
          );
        }
        if (publish.cleanupError != null) {
          rows.add(
            _info('workshop-form-cleanup-error', context.l10n.workshopPublishLeftovers, '', icon: AppIcons.warning),
          );
          rows.add(
            data.link(
              'workshop-action-cleanup',
              context.l10n.commonRetry,
              publish.working ? null : () => unawaited(_cleanup(ticket)),
            ),
          );
        }
        rows.add(
          data.link(
            'workshop-action-form',
            context.l10n.commonEdit,
            publish.working ? null : () => unawaited(_openForm(ticket)),
          ),
        );
        rows.add(
          data.link(
            'workshop-action-change-source',
            context.l10n.workshopPublishChange,
            publish.working ? null : () => unawaited(_chooseSource(ticket, confirm: true)),
          ),
        );
        if (_autoCoverPending) {
          rows.add(_info('workshop-cover-generating', context.l10n.workshopPublishCoverGenerating, ''));
        }
      case _Step.review:
        rows.addAll(_notes(data));
        rows.add(_info('workshop-step-review', context.l10n.workshopPublishReviewNote, '', icon: AppIcons.workshop));
        final metadata = publish.preparedMetadata!;
        rows.add(_summary(data, metadata));
        rows.add(
          _info(
            'workshop-review-files',
            context.l10n.workshopPublishFiles,
            '${publish.files.length}',
            icon: AppIcons.files,
          ),
        );
        rows.add(
          _info(
            'workshop-review-preview',
            context.l10n.workshopPublishSectionPreview,
            metadata.previewSource == null
                ? context.l10n.workshopPublishReviewPreviewNone
                : metadata.previewSource == workshopPreviewSources['pet']
                ? context.l10n.workshopPublishReviewPreviewIdle
                : context.l10n.workshopPublishCoverChosen,
            icon: AppIcons.image,
          ),
        );
        final block = workshopPublishBlock(access, metadata.kind);
        if (block != null) {
          rows.add(
            _info('workshop-review-blocked', workshopErrorLine(context.l10n, block), '', icon: AppIcons.warning),
          );
        }
        rows.add(
          data.switchRow(
            'workshop-action-rights',
            context.l10n.workshopPublishRights,
            workshopFieldErrorText(context.l10n, publish.fieldErrors[PublishField.rights]) ??
                context.l10n.workshopPublishReviewNote,
            publish.input.rightsConfirmed,
            publish.working ? null : (_) => _tickRights(ticket),
          ),
        );
        rows.add(
          data.link(
            'workshop-action-review',
            context.l10n.commonOpen,
            publish.working ? null : () => unawaited(_openReview(ticket)),
          ),
        );
        rows.add(
          data.link(
            'workshop-action-edit',
            context.l10n.workshopPublishEdit,
            publish.working
                ? null
                : () {
                    if (_actionOwns(ticket)) setState(() => _editing = true);
                  },
          ),
        );
        rows.add(
          data.link(
            'workshop-action-submit',
            context.l10n.workshopPublishSubmit,
            publish.working || block != null ? null : () => unawaited(_submit(ticket)),
          ),
        );
        if (workshopPublishFailure(publish) case final failure?) {
          rows.add(
            _info(
              'workshop-review-error',
              workshopPublishErrorText(context.l10n, failure),
              '',
              icon: AppIcons.warning,
              tint: colors.error.toARGB32(),
            ),
          );
        }
    }

    // Row ids are kebab-case ('workshop-step-sign-in'), unlike _Step names.
    final heading = rows.firstWhere((row) => '${row['id']}'.startsWith('workshop-step-'))['title'] as String;
    final page = NativeSettingsPage(
      title: context.l10n.workshopPublishTitle,
      subtitle: heading,
      scope: ticket,
      data: data,
      groups: [data.group('workshop-step-${step.name}', heading, rows)],
      onCancel: _leave,
    );
    return Stack(
      fit: StackFit.expand,
      children: [
        page,
        if (step == _Step.form && _autoCoverPending)
          Positioned(
            key: ValueKey(('auto-cover', _formEpoch)),
            top: 0,
            left: 0,
            child: ExcludeSemantics(
              child: IgnorePointer(
                child: ref.read(workshopAutoCoverBuilderProvider)(
                  publish.source!,
                  (bytes) => _finishAutoCover(ticket, _formEpoch, bytes),
                ),
              ),
            ),
          ),
      ],
    );
  }
}
