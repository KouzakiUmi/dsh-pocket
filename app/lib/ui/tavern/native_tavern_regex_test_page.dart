// Android mirror of 资源库 › 正则 › 试一下. Dart keeps the input, protected
// worker, forced display rule, execution tickets and every stale-result fence.
// Kotlin only renders stable settings rows; the multiline editor stays Flutter
// because the native draft row cannot express autofocus or a 3–8 line field.
// A native failure never falls back to the old Flutter page.
import 'dart:async';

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

/// The protected display call, with its original arguments exposed to tests so
/// receipts can be gated deterministically. Production uses [_runRegexTest].
typedef RegexTestRunner = Future<RegexDisplayResult> Function(
  RegexScript rule,
  String input,
  RegexWorker worker,
  int placement,
);

typedef _RegexTestRouteTicket = ({
  int generation,
  TavernRegexScript script,
  String scriptId,
  Map<String, Object?> raw,
  Route<dynamic>? route,
  HostRef host,
  HostConnection? connection,
  HostConnection? liveConnection,
  Object? client,
  Tavern tavern,
});

typedef _RegexTestTicket = ({_RegexTestRouteTicket route, int revision, String text, int overlay});

typedef _RegexTestRequest = ({_RegexTestRouteTicket route, int ticket, RegexScript rule, String text});

/// The native Android regex test page. The public [TavernRegexTestPage]
/// dispatches here directly and deliberately has no Flutter-page fallback.
class NativeTavernRegexTestPage extends ConsumerStatefulWidget {
  const NativeTavernRegexTestPage({super.key, required this.script, this.runDisplay});

  final TavernRegexScript script;
  final RegexTestRunner? runDisplay;

  @override
  ConsumerState<NativeTavernRegexTestPage> createState() => _NativeTavernRegexTestPageState();
}

class _NativeTavernRegexTestPageState extends ConsumerState<NativeTavernRegexTestPage> {
  final _text = TextEditingController();
  final _overlayRoutes = <Route<dynamic>>{};

  /// Made on the first try, closed with the page.
  RegexWorker? _worker;

  RegexDisplayResult? _result;
  _RegexTestRequest? _request;
  Route<dynamic>? _route;
  var _generation = 0;
  var _revision = 0;
  var _overlay = 0;
  var _ticketSerial = 0;
  var _routeCurrent = true;
  var _skipRouteRetire = false;
  var _busy = false;
  String? _error;

  @override
  void initState() {
    super.initState();
    // A -> B -> A retires A's first callbacks even when the same objects return.
    ref.listenManual(activeHostProvider, (_, _) => _retire());
    ref.listenManual(activeConnectionProvider, (_, _) => _retire());
    ref.listenManual(readListLiveConnectionProvider, (_, _) => _retire());
    ref.listenManual(tavernProvider, (_, _) => _retire());
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    _route = ModalRoute.of(context);
    final current = ModalRoute.isCurrentOf(context) != false;
    if (!_routeCurrent && current && _overlay == 0) {
      final ownReturn = _skipRouteRetire;
      _skipRouteRetire = false;
      if (!ownReturn) _retire(notify: false);
    }
    _routeCurrent = current;
  }

  @override
  void didUpdateWidget(NativeTavernRegexTestPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    // A replacement record retires the old snapshot even when its JSON later
    // returns to the same values. The input draft itself remains page-owned.
    if (!identical(oldWidget.script, widget.script)) _retire();
  }

  @override
  void dispose() {
    _generation++;
    _revision++;
    _overlay++;
    _ticketSerial++;
    _request = null;
    _text.dispose();
    unawaited(_worker?.close());
    super.dispose();
  }

  /// The rule as it is, but on, and run on any text: where it usually
  /// applies (your lines, replies, depth) does not matter for a try.
  RegexScript get _rule => RegexScript.fromJson({
    ...widget.script.raw,
    'disabled': false,
    'markdownOnly': true,
    'promptOnly': false,
    'placement': const [RegexPlacement.aiOutput],
    'minDepth': null,
    'maxDepth': null,
  });

  void _retire({bool notify = true}) {
    if (!mounted) return;
    final retire = () {
      _generation++;
      _revision++;
      _ticketSerial++;
      _request = null;
      _busy = false;
      _result = null;
      _error = null;
    };
    if (notify) {
      setState(retire);
    } else {
      retire();
    }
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
        // Pop only this page's retired dialog. A replacement route above it is
        // not ours to remove.
        return !remaining.remove(candidate);
      });
    });
  }

  _RegexTestRouteTicket _routeTicket() => (
    generation: _generation,
    script: widget.script,
    scriptId: widget.script.id,
    raw: widget.script.raw,
    route: _route,
    host: ref.read(activeHostProvider),
    connection: ref.read(activeConnectionProvider).value,
    liveConnection: ref.read(readListLiveConnectionProvider),
    client: ref.read(activeConnectionProvider).value?.client ?? ref.read(readListLiveConnectionProvider)?.client,
    tavern: ref.read(tavernProvider),
  );

  _RegexTestTicket _ticket() => (route: _routeTicket(), revision: _revision, text: _text.text, overlay: _overlay);

  bool _baseOwns(_RegexTestRouteTicket ticket) {
    final connection = ref.read(activeConnectionProvider).value;
    final live = ref.read(readListLiveConnectionProvider);
    return mounted &&
        ticket.generation == _generation &&
        identical(ticket.script, widget.script) &&
        ticket.scriptId == widget.script.id &&
        _sameRaw(ticket.raw, widget.script.raw) &&
        identical(ticket.route, _route) &&
        identical(_route, ModalRoute.of(context)) &&
        ticket.route?.isActive == true &&
        ticket.host == ref.read(activeHostProvider) &&
        identical(ticket.connection, connection) &&
        identical(ticket.liveConnection, live) &&
        identical(ticket.client, connection?.client ?? live?.client) &&
        identical(ticket.tavern, ref.read(tavernProvider));
  }

  bool _rowOwns(_RegexTestTicket ticket) =>
      _baseOwns(ticket.route) &&
      _route?.isCurrent == true &&
      ticket.revision == _revision &&
      ticket.text == _text.text &&
      ticket.overlay == _overlay &&
      ticket.overlay == 0;

  bool _requestBaseOwns(_RegexTestRequest request) =>
      mounted && _busy && identical(_request, request) && request.ticket == _ticketSerial && _baseOwns(request.route);

  bool _requestOwns(_RegexTestRequest request) => _requestBaseOwns(request) && _route?.isCurrent == true;

  void _dropCoveredRequest(_RegexTestRequest request) {
    // The input editor may be opened while a test is running. A result arriving
    // under that owned dialog is stale, but must not leave the page busy forever
    // when the dialog closes.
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
      if (_overlay == 0 && !_routeCurrent) {
        _skipRouteRetire = true;
        WidgetsBinding.instance.addPostFrameCallback((_) {
          if (mounted && _route?.isCurrent != true) _skipRouteRetire = false;
        });
      }
    });
  }

  Future<void> _try(_RegexTestTicket ticket) async {
    if (_busy || !_rowOwns(ticket)) return;
    final l10n = context.l10n;
    final request = (route: ticket.route, ticket: ++_ticketSerial, rule: _rule, text: ticket.text);
    setState(() {
      _request = request;
      _busy = true;
      _error = null;
      _revision++;
    });
    try {
      final worker = _worker ??= RegexWorker();
      final result = await (widget.runDisplay ?? _runRegexTest)(
        request.rule,
        request.text,
        worker,
        RegexPlacement.aiOutput,
      );
      if (!_requestOwns(request)) {
        _dropCoveredRequest(request);
        return;
      }
      setState(() {
        _busy = false;
        _request = null;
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
        _error = l10n.tavernRegexTestFailed('$e');
        _revision++;
      });
    }
  }

  Future<void> _editText(_RegexTestTicket ticket) async {
    if (!_rowOwns(ticket)) return;
    final before = _text.text;
    final l10n = context.l10n;
    final overlay = _beginOverlay();
    Route<dynamic>? dialogRoute;
    String? edited;
    try {
      edited = await showAppDialog<String>(
        context: context,
        onRouteChanged: (route, _) {
          dialogRoute = route;
          if (route != null) _overlayRoutes.add(route);
        },
        builder: (_) =>
            _TestInputDialog(initial: before, title: l10n.tavernRegexTestInput, hint: l10n.tavernRegexTestHint),
      );
    } finally {
      if (dialogRoute != null) _overlayRoutes.remove(dialogRoute!);
      _endOverlay(overlay);
    }
    if (!mounted || edited == null || overlay != _overlay || !_baseOwns(ticket.route) || _text.text != before) {
      return;
    }
    // A captured local does not stay promoted inside the callback.
    final accepted = edited;
    // The dialog's pop future can resume just before the route becomes current.
    // Accept only after that transition, with the original ownership intact.
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted ||
          overlay != _overlay ||
          _route?.isCurrent != true ||
          _text.text != before ||
          !_baseOwns(ticket.route)) {
        return;
      }
      _setText(_ticket(), accepted);
    });
  }

  void _setText(_RegexTestTicket ticket, String value) {
    if (!_rowOwns(ticket)) return;
    setState(() {
      _text.value = TextEditingValue(
        text: value,
        selection: TextSelection.collapsed(offset: value.length),
      );
      _revision++;
    });
  }

  void _cancel() {
    if (!mounted || _route?.isCurrent != true) return;
    Navigator.of(context).maybePop();
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    ref.watch(activeHostProvider);
    ref.watch(activeConnectionProvider);
    ref.watch(readListLiveConnectionProvider);
    ref.watch(tavernProvider);
    final ticket = _ticket();
    final editable = _rowOwns(ticket);
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];
    final danger = DshColors.of(context).danger.toARGB32();
    final find = widget.script.patternText;
    final replace = widget.script.replacementText;
    final note = [l10n.tavernRegexTestNote, if ('$find$replace'.contains('{{')) l10n.tavernRegexTestMacros].join('\n');
    final result = _result;

    groups.add(
      data.group('tavern-regex-test-fields', '', [
        {...data.info('tavern-regex-test-find', l10n.tavernRegexTestFind, find), 'mono': true},
        {...data.info('tavern-regex-test-replace', l10n.tavernRegexTestReplace, replace), 'mono': true},
        {
          ...data.link(
            'tavern-regex-test-input',
            l10n.tavernRegexTestInput,
            editable ? () => unawaited(_editText(ticket)) : null,
            detail: _draftPreview(_text.text),
          ),
          'icon': AppIcons.edit.codePoint,
        },
      ], footer: note),
    );
    groups.add(
      data.group('tavern-regex-test-actions', '', [
        {
          ...data.link(
            'tavern-regex-test-run',
            l10n.tavernRegexTest,
            editable && !_busy ? () => unawaited(_try(ticket)) : null,
          ),
          'icon': AppIcons.play.codePoint,
          'enabled': editable && !_busy,
        },
        if (_busy) data.info('tavern-regex-test-busy', l10n.commonInProgress, ''),
      ]),
    );
    if (!_busy) {
      if (_error case final error?) {
        groups.add(
          data.group('tavern-regex-test-error-group', '', [
            {...data.info('tavern-regex-test-error', l10n.tavernRegexTest, error), 'detailColor': danger},
          ]),
        );
      } else if (result != null) {
        if (result.warnings.isNotEmpty) {
          groups.add(
            data.group('tavern-regex-test-warnings', '', [
              for (final (index, warning) in result.warnings.indexed)
                {
                  ...data.info('tavern-regex-test-warning-$index', warning.message, ''),
                  'detailColor': danger,
                  'tint': danger,
                },
            ]),
          );
        }
        if (result.replacements == 0 && result.warnings.isEmpty) {
          groups.add(
            data.group('tavern-regex-test-none-group', '', [
              data.info('tavern-regex-test-none', l10n.tavernRegexTestNone, ''),
            ]),
          );
        } else if (result.replacements > 0) {
          final resultTitle = l10n.tavernRegexTestResult(result.replacements);
          final blankOutput = result.text.trim().isEmpty;
          groups.add(
            data.group('tavern-regex-test-output-group', resultTitle, [
              // Native info titles must be nonblank. A rule may legitimately
              // replace the whole input with an empty string.
              data.info(
                'tavern-regex-test-output',
                blankOutput ? resultTitle : result.text,
                blankOutput ? result.text : '',
              ),
            ]),
          );
        }
      }
    }
    return NativeSettingsPage(
      title: l10n.tavernRegexTest,
      data: data,
      groups: groups,
      scope: (ticket, _error, _busy, _result, _ticketSerial),
      targetRow: _error == null ? null : 'tavern-regex-test-error',
      onCancel: _cancel,
    );
  }
}

Future<RegexDisplayResult> _runRegexTest(RegexScript rule, String input, RegexWorker worker, int placement) =>
    RegexEngine(globalScripts: [rule]).applyDisplay(input, placement: placement, worker: worker);

/// [TavernRegexScript.raw] returns a fresh copy on every read, so snapshots are
/// compared by JSON value rather than identity or key order.
bool _sameRaw(Object? a, Object? b) {
  if (a is Map && b is Map) {
    if (a.length != b.length) return false;
    for (final MapEntry(:key, :value) in a.entries) {
      if (!b.containsKey(key) || !_sameRaw(value, b[key])) return false;
    }
    return true;
  }
  if (a is List && b is List) {
    if (a.length != b.length) return false;
    for (var i = 0; i < a.length; i++) {
      if (!_sameRaw(a[i], b[i])) return false;
    }
    return true;
  }
  return a == b;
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
          key: const ValueKey('tavern-regex-test-input'),
          controller: _field,
          autofocus: true,
          minLines: 3,
          maxLines: 8,
          keyboardType: TextInputType.multiline,
          decoration: InputDecoration(hintText: widget.hint),
        ),
      ),
      actions: [
        TextButton(onPressed: () => Navigator.pop(context), child: Text(l10n.commonCancel)),
        FilledButton(
          key: const ValueKey('tavern-regex-test-input-save'),
          onPressed: () => Navigator.pop(context, _field.text),
          child: Text(l10n.commonSave),
        ),
      ],
    );
  }
}
