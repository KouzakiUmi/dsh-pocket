// Android mirror of the single-account Agent sign-in page (「登录 Codex」).
// Dart keeps the channel, status check, login job, 2s polling, pasted code,
// clipboard, URL launching, key/channel switches, terminal handoff and every
// stale-result fence. Kotlin only renders translated rows under stable role
// ids; the pasted code is edited in a Flutter dialog and never enters the
// native model (rows show only whether one is set).
import 'dart:async';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:url_launcher/url_launcher.dart';

import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../state/agent_backend_state.dart';
import '../../state/agent_channel_switch.dart';
import '../../state/agent_settings_state.dart';
import '../../state/android_features.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../../state/model_channels_state.dart';
import '../../state/terminal_state.dart' show hostTerminalsProvider;
import '../common/app_dialog.dart';
import '../settings/native_offline_row.dart';
import '../settings/native_settings_page.dart';
import '../terminal/terminal_open.dart';
import '../terminal/terminal_page.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'agent_api_keys_page.dart';
import 'agent_setup.dart';
import 'agent_sign_in_page.dart'
    show agentApiKeyHint, agentKnownAccountAuth, agentLoginPageUri, agentSignInSummary, agentTakesKeys;
import 'model_channels_page.dart';

/// What opens under the methods, as on the Flutter page.
enum _Flow { none, starting, waiting, onHost, signedIn, failed }

/// The page generation, target, channel, login attempt and displayed state a
/// callback belongs to. A -> B -> A is still two different generations.
typedef _SignInTicket = ({
  int generation,
  int attempt,
  HostRef? host,
  HostConnection? connection,
  DshClient? client,
  AgentChannel? channel,
  AgentBackendAuthView? view,
  AgentBackendInfo? backend,
  String? loginId,
  int codeRevision,
});

/// Android mirror of the Flutter `AgentSignInPage`. Opened only through
/// [AgentSignInPage] (pi keeps its own service list page).
class NativeAgentSignInPage extends ConsumerStatefulWidget {
  const NativeAgentSignInPage({super.key, required this.backendId, this.choose = false});

  final String backendId;

  /// Opened to start using the agent: once it can run it becomes the chat's
  /// agent and the page closes; 「仍然使用」 does so at once.
  final bool choose;

  @override
  ConsumerState<NativeAgentSignInPage> createState() => _NativeAgentSignInPageState();
}

class _NativeAgentSignInPageState extends ConsumerState<NativeAgentSignInPage> {
  static const _pollEvery = Duration(seconds: 2);

  AgentChannel? _channel;
  AgentHostDefaultsController? _defaults;
  HostConnection? _connection;
  DshClient? _client;
  HostRef? _host;
  var _checking = true;
  String? _checkError;
  var _checkRead = 0;

  /// The Host's sign-in for this CLI; null when it has none.
  AgentBackendAuthView? _view;

  var _flow = _Flow.none;

  /// The running login: its id cancels it, and polls follow it.
  Future<AgentBackendAuthView>? _login;
  AgentBackendAuthView? _job;
  String? _problem;
  List<String> _tail = const [];
  String? _provider;

  /// Switching between a key/channel and the account, or opening the Host terminal login.
  var _busy = false;

  /// 「在终端运行」 is on its way to the terminal.
  var _terminalBusy = false;
  Timer? _timer;
  Timer? _copiedTimer;
  var _copied = false;
  var _switchOpen = false;

  /// agy/Claude: what the user brings back from the browser, and the login
  /// whose page has been opened (once each).
  final _code = TextEditingController();
  String? _codeError;
  var _submitting = false;
  var _dialogOpen = false;
  var _codeRevision = 0;
  String? _opened;
  var _attempt = 0;
  var _generation = 0;
  late final AppLifecycleListener _lifecycle;

  String get _id => widget.backendId;

  bool get _running => _flow == _Flow.starting || _flow == _Flow.waiting;

  bool get _isRecheckable =>
      _id == 'acp:kiro' || _id == 'acp:agy' || _id == 'acp:perch' || _id == 'acp:devin';

  bool get _isLoopbackPaste =>
      _id == 'acp:perch' || (_id == 'acp:kiro' && _job?.method == 'paste-code');

  String get _codeHint => switch (_id) {
    'acp:agy' => '4/0A…',
    'acp:perch' => 'http://127.0.0.1:…/callback?code=…',
    'acp:kiro' => 'http://localhost:…/oauth/callback?code=…',
    _ => '',
  };

  /// Waiting for the code agy's (or Claude's) page shows.
  bool get _pasting => _flow == _Flow.waiting && _job?.input == 'code';

  /// The command that signs it in on the Host; an older Host has no status for Claude Code.
  String? get _command => switch (_view?.command) {
    final command? when command.isNotEmpty => command,
    _ => _id == 'claude' ? 'claude login' : null,
  };

  @override
  void initState() {
    super.initState();
    _bind(ref.read(activeHostProvider), ref.read(activeConnectionProvider).value);
    // A host or connection change retires the channel, login, timers and
    // every captured row callback, even when the page returns to the same host.
    ref.listenManual(activeHostProvider, (_, _) => _targetChanged());
    ref.listenManual(activeConnectionProvider, (_, _) => _targetChanged());
    _lifecycle = AppLifecycleListener(onResume: () => unawaited(_pasteOnReturn()));
  }

  @override
  void didUpdateWidget(NativeAgentSignInPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.backendId != widget.backendId) {
      _retire(oldWidget.backendId);
      _bind(ref.read(activeHostProvider), ref.read(activeConnectionProvider).value);
    }
  }

  void _targetChanged() {
    if (!mounted) return;
    final host = ref.read(activeHostProvider);
    final connection = ref.read(activeConnectionProvider).value;
    if (host == _host && identical(connection, _connection)) return;
    _retire(_id);
    _bind(host, connection);
  }

  void _retire(String backend) {
    _generation++;
    _attempt++;
    _checkRead++;
    _timer?.cancel();
    _timer = null;
    _copiedTimer?.cancel();
    _copiedTimer = null;
    _copied = false;
    final old = _channel;
    final login = _running ? _login : null;
    _channel = null;
    _defaults = null;
    _connection = null;
    _client = null;
    _host = null;
    _view = null;
    _checking = false;
    _checkError = null;
    _flow = _Flow.none;
    _login = null;
    _job = null;
    _problem = null;
    _tail = const [];
    _provider = null;
    _switchOpen = false;
    _busy = false;
    _terminalBusy = false;
    _submitting = false;
    _code.clear();
    _codeError = null;
    _codeRevision++;
    _opened = null;
    if (old != null) unawaited(_release(backend, old, login));
  }

  void _bind(HostRef host, HostConnection? connection) {
    _host = host;
    _connection = connection;
    _client = connection?.client;
    _view = null;
    _checkError = null;
    if (connection == null) {
      _channel = null;
      _defaults = null;
      _checking = false;
      return;
    }
    _defaults = ref.read(agentHostDefaultsProvider((host: host, backend: _id)).notifier);
    _channel = connection.client.openAgentChannel();
    _checking = true;
    unawaited(_check());
  }

  @override
  void dispose() {
    _generation++;
    _attempt++;
    _checkRead++;
    _timer?.cancel();
    _copiedTimer?.cancel();
    _lifecycle.dispose();
    final channel = _channel;
    final login = _running ? _login : null;
    _channel = null;
    _defaults = null;
    _connection = null;
    _client = null;
    _host = null;
    if (channel != null) unawaited(_release(_id, channel, login));
    _code.dispose();
    super.dispose();
  }

  /// A login left running keeps the Host refusing new ones until its code expires.
  Future<void> _release(String backend, AgentChannel channel, Future<AgentBackendAuthView>? login) async {
    try {
      final id = (await login)?.loginId;
      if (id != null) await channel.cancelBackendLogin(backend, id);
    } on Object {
      // It had already ended, or its connection was retired.
    } finally {
      try {
        await channel.dispose();
      } on Object {
        // Disposal of a retired channel must not surface on the next page.
      }
    }
  }

  // ---- Ownership -----------------------------------------------------------

  AgentBackendInfo? _backendNow() =>
      ref.read(agentBackendsProvider).value?.backends.where((b) => b.id == _id).firstOrNull;

  _SignInTicket _ticket({AgentBackendInfo? backend}) => (
    generation: _generation,
    attempt: _attempt,
    host: _host,
    connection: _connection,
    client: _client,
    channel: _channel,
    view: _view,
    backend: backend,
    loginId: _job?.loginId,
    codeRevision: _codeRevision,
  );

  /// Same page generation, host, connection, client and channel.
  bool _owns(_SignInTicket ticket) =>
      mounted &&
      ticket.channel != null &&
      ticket.generation == _generation &&
      ticket.host == ref.read(activeHostProvider) &&
      identical(ticket.connection, ref.read(activeConnectionProvider).value) &&
      identical(ticket.client, ref.read(activeConnectionProvider).value?.client) &&
      identical(ticket.connection, _connection) &&
      identical(ticket.client, _client) &&
      identical(ticket.channel, _channel);

  /// A method row: also the same Host view and backend snapshot it was drawn from.
  bool _rowOwns(_SignInTicket ticket) =>
      _owns(ticket) && identical(ticket.view, _view) && identical(ticket.backend, _backendNow());

  /// The login attempt that is still running.
  bool _attemptOwns(_SignInTicket ticket) => _owns(ticket) && ticket.attempt == _attempt && _running;

  /// The running attempt's current Host login.
  bool _loginOwns(_SignInTicket ticket) =>
      _attemptOwns(ticket) && ticket.loginId != null && ticket.loginId == _job?.loginId;

  /// A flow row drawn for the current login and pasted-code revision.
  bool _flowOwns(_SignInTicket ticket) => _loginOwns(ticket) && ticket.codeRevision == _codeRevision && !_dialogOpen;

  // ---- Status ------------------------------------------------------------

  Future<AgentBackendAuthView?> _status(AgentChannel channel) async {
    try {
      return await channel.backendAuthStatus(_id);
    } on DshRemoteException catch (error) {
      if (!agentOpUnsupported(error)) rethrow;
      return null;
    }
  }

  Future<void> _check() async {
    final ticket = _ticket();
    final channel = ticket.channel;
    if (channel == null || !_owns(ticket)) return;
    setState(() {
      _checking = true;
      _checkError = null;
      if (_flow == _Flow.signedIn) _flow = _Flow.none;
    });
    final read = ++_checkRead;
    bool current() => _owns(ticket) && read == _checkRead;
    try {
      final view = await _status(channel);
      if (!current()) return;
      setState(() {
        _view = view;
        _checking = false;
      });
    } on DshException catch (error) {
      if (!current()) return;
      setState(() {
        _checking = false;
        _checkError = error.message;
      });
    }
  }

  String? _auth(AgentBackendInfo backend, {required bool keyActive}) =>
      agentKnownAccountAuth(backend, checked: _view?.auth, keyActive: keyActive, justSignedIn: _flow == _Flow.signedIn);

  /// Whether the Host's channels go to this agent (DSH's own adapter is not one).
  bool _hasChannels(ModelChannels? all) => all?.targets.any((target) => target.backend == _id) ?? false;

  void _changed() {
    ref.invalidate(agentApiKeysProvider(_id));
    ref.invalidate(modelChannelsProvider);
    ref.read(agentBackendsRefreshProvider.notifier).refresh(include: _isRecheckable ? _id : null);
  }

  // ---- Login -------------------------------------------------------------

  Future<void> _start({bool force = false, String? provider}) async {
    final channel = _channel;
    if (!mounted || _running || channel == null) return;
    ++_attempt;
    _timer?.cancel();
    _timer = null;
    _code.clear();
    setState(() {
      _provider = provider;
      _job = null;
      _opened = null;
      _submitting = false;
      _flow = _Flow.starting;
      _problem = null;
      _tail = const [];
      _codeError = null;
      _codeRevision++;
    });
    final ticket = _ticket();
    final login = _login = channel.loginBackend(_id, force: force, provider: provider);
    try {
      final job = await login;
      _apply(ticket, job);
    } on DshRemoteException catch (error) {
      if (!_attemptOwns(ticket)) return;
      switch (error.code) {
        case 'agent-backends/auth-already-signed-in':
          _signedIn(ticket);
        case 'agent-backends/auth-interactive-required':
          setState(() => _flow = _Flow.onHost);
        default:
          _failWith(error);
      }
    } on DshException catch (error) {
      if (_attemptOwns(ticket)) _failWith(error);
    }
  }

  void _schedulePoll(_SignInTicket ticket) {
    _timer?.cancel();
    _timer = Timer(_pollEvery, () => unawaited(_poll(ticket)));
  }

  Future<void> _poll(_SignInTicket ticket) async {
    final loginId = ticket.loginId;
    final channel = ticket.channel;
    if (loginId == null || channel == null || !_loginOwns(ticket)) return;
    try {
      final job = await channel.backendAuthStatus(_id, loginId: loginId);
      if (_loginOwns(ticket) && job.loginId == loginId) _apply(ticket, job);
    } on DshRemoteException catch (error) {
      if (_loginOwns(ticket)) _failWith(error);
    } on DshException {
      // A dropped link: the channel reconnects on the next poll, the login goes on meanwhile.
      if (_loginOwns(ticket)) _schedulePoll(ticket);
    }
  }

  void _apply(_SignInTicket ticket, AgentBackendAuthView job) {
    if (!_attemptOwns(ticket)) return;
    final l10n = context.l10n;
    switch (job.state) {
      case 'starting' || 'waiting':
        final loginId = job.loginId;
        final page = agentLoginPageUri(_id, job);
        if (job.backend != _id || loginId == null || loginId.isEmpty || (job.state == 'waiting' && page == null)) {
          _fail(l10n.agentLoginFailed);
          // No manual-terminal fallback for malformed challenges. Release the
          // Host job without sending its output to a browser or a session.
          unawaited(_cancelJob(ticket.channel!, _login));
          return;
        }
        setState(() {
          _job = job;
          _flow = job.state == 'waiting' ? _Flow.waiting : _Flow.starting;
        });
        // Only a user-started, validated Host auth challenge can open a page;
        // repeated polled challenges won't open another browser tab.
        if (page != null && _opened != loginId) {
          _opened = loginId;
          _launchLoginPage(page);
        }
        _schedulePoll(_ticket());
      case 'completed':
        _signedIn(ticket);
      case 'cancelled':
        _timer?.cancel();
        setState(() => _flow = _Flow.none);
      case _ when job.error == 'auth-output-unsupported':
        // The CLI didn't produce a challenge we could validate. Do not open
        // arbitrary terminal output or surface potentially sensitive details.
        _fail(l10n.agentLoginFailed);
      case 'timed-out':
        _fail(l10n.agentLoginExpired);
      default:
        _fail(l10n.agentLoginFailed, job.tail.isNotEmpty ? job.tail : [?job.error]);
    }
  }

  Future<void> _cancel(_SignInTicket ticket) async {
    final channel = ticket.channel;
    if (channel == null || !_attemptOwns(ticket)) return;
    ++_attempt;
    _timer?.cancel();
    _timer = null;
    final login = _login;
    _code.clear();
    setState(() {
      _flow = _Flow.none;
      _codeError = null;
      _submitting = false;
      _codeRevision++;
    });
    await _cancelJob(channel, login);
  }

  Future<void> _cancelJob(AgentChannel channel, Future<AgentBackendAuthView>? login) async {
    final backend = _id;
    try {
      final id = (await login)?.loginId;
      if (id != null) await channel.cancelBackendLogin(backend, id);
    } on DshException {
      // It had already ended.
    }
  }

  void _signedIn(_SignInTicket ticket) {
    final channel = ticket.channel;
    if (channel == null || !_owns(ticket)) return;
    _timer?.cancel();
    _timer = null;
    Feel.finished();
    _changed();
    setState(() => _flow = _Flow.signedIn);
    final done = _ticket();
    unawaited(
      _status(channel).then<void>((view) {
        if (_owns(done) && done.attempt == _attempt && _flow == _Flow.signedIn) setState(() => _view = view);
      }, onError: (Object _) {}),
    );
    if (widget.choose) {
      _timer = Timer(const Duration(seconds: 1), () {
        if (_owns(done) && done.attempt == _attempt && _flow == _Flow.signedIn) _choose(done);
      });
    }
  }

  void _failWith(DshException error) {
    if (!mounted) return;
    final l10n = context.l10n;
    if (error is DshRemoteException && error.code == 'agent-backends/auth-busy') {
      _fail(l10n.agentLoginBusy);
    } else {
      _fail(l10n.agentLoginFailed, [if (error.message.isNotEmpty) error.message]);
    }
  }

  void _fail(String problem, [List<String> tail = const []]) {
    _timer?.cancel();
    _timer = null;
    setState(() {
      _flow = _Flow.failed;
      _problem = problem;
      _tail = tail;
      _submitting = false;
    });
  }

  // ---- Methods -----------------------------------------------------------

  void _say(String text) => ScaffoldMessenger.maybeOf(context)?.showSnackBar(SnackBar(content: Text(text)));

  /// The account, from a key or not yet signed in: switch to it, then sign it
  /// in when the Host can tell it is not.
  Future<void> _useAccount(_SignInTicket ticket, {required bool keyActive}) async {
    if (_busy || _running || !_rowOwns(ticket)) return;
    if (keyActive) {
      setState(() => _busy = true);
      final channel = ticket.channel!;
      final defaults = _defaults;
      final current = ticket.backend?.activeChannel?.id;
      try {
        // Off the channel the Host routes it through, else off its own API key.
        if (current != null) {
          await switchAgentChannel(ref, backend: _id, current: current);
        } else {
          await channel.useApiKey(_id, null);
          await defaults?.resetModels();
        }
      } on DshException catch (error) {
        if (!_owns(ticket)) return;
        setState(() => _busy = false);
        _say(context.l10n.agentApiKeySwitchFailed(error.message));
        return;
      } finally {
        // A non-Host failure must not leave the rows disabled.
        if (_owns(ticket) && _busy) setState(() => _busy = false);
      }
      if (!_owns(ticket)) return;
      _changed();
      final backend = _backendNow() ?? ticket.backend;
      if (_view?.canLogin != true || backend == null || _auth(backend, keyActive: true) != 'missing') {
        Feel.finished();
        _say(context.l10n.agentSignInUsesAccount);
        if (widget.choose) _choose(_ticket());
        return;
      }
    }
    if (!_owns(ticket)) return;
    if (_view?.canLogin == true) {
      await _start();
    } else {
      Feel.tick();
      setState(() => _flow = _Flow.onHost);
    }
  }

  /// Codex and Kiro sign the current account out before the new one is in.
  Future<void> _switchAccount(_SignInTicket ticket, String label, {String? provider}) async {
    if (_busy || _running || !_rowOwns(ticket)) return;
    final l10n = context.l10n;
    final ok = await showAppDialog<bool>(
      context: context,
      builder: (dialog) => AlertDialog(
        title: Text(l10n.agentSignInSwitchTitle),
        content: Text(l10n.agentSignInSwitchBody(label)),
        actions: [
          TextButton(onPressed: () => Navigator.pop(dialog, false), child: Text(l10n.commonCancel)),
          FilledButton(onPressed: () => Navigator.pop(dialog, true), child: Text(l10n.agentSignInSwitchConfirm)),
        ],
      ),
    );
    if (ok == true && _owns(ticket) && !_busy && !_running) await _start(force: true, provider: provider);
  }

  Future<void> _openKeys(_SignInTicket ticket) async {
    if (_busy || _running || !_rowOwns(ticket)) return;
    // A Host with channels for this agent has every route on one page; else its keys.
    final channels = _hasChannels(ref.read(modelChannelsProvider).value);
    await Navigator.of(context).push(channels ? ModelChannelsPage.route(_id) : AgentApiKeysPage.route(_id));
    if (!_owns(ticket) || !widget.choose) return;
    if (channels) {
      final all = await ref.read(modelChannelsProvider.future).catchError((_) => null);
      final target = all?.targets.where((t) => t.backend == _id).firstOrNull;
      if (_owns(ticket) && (target?.active != null || all?.usedBy(_id) != null)) _choose(_ticket());
      return;
    }
    final keys = await ref.read(agentApiKeysProvider(_id).future).catchError((_) => null);
    if (_owns(ticket) && keys?.active != null) _choose(_ticket());
  }

  /// The chat's agent becomes this one and the page closes; never another route.
  void _choose(_SignInTicket ticket) {
    if (!_owns(ticket)) return;
    final route = ModalRoute.of(context);
    if (route == null || !route.isCurrent) return;
    final navigator = Navigator.of(context);
    unawaited(ref.read(agentBackendChoiceProvider.notifier).select(_id));
    navigator.pop();
  }

  Future<void> _startTerminalLogin(_SignInTicket ticket) async {
    final command = agentLoginCommand(_id);
    final host = ticket.connection;
    if (_busy || command == null || host == null || !host.isLocal || !_owns(ticket)) return;
    setState(() => _busy = true);
    try {
      final supported = await ref.read(hostTerminalsProvider.future).catchError((Object _) => false);
      if (!_owns(ticket)) return;
      if (supported) {
        await Navigator.of(context)
            .push(TerminalPage.route(hostTerminalOwner, input: '$command\r', expectedHost: host));
      } else {
        // Older hosts only offer a session terminal. Require manual Enter there.
        await openTerminal(context, ref, command: command);
      }
      if (_owns(ticket)) {
        _changed();
        await _check();
      }
    } finally {
      if (_owns(ticket) && _busy) setState(() => _busy = false);
    }
  }

  // ---- Host command (the Flutter AgentCommandBox's two actions) -----------

  void _copyCommand(_SignInTicket ticket, String command) {
    if (!_owns(ticket)) return;
    unawaited(Clipboard.setData(ClipboardData(text: command)));
    _say(context.l10n.commonCopied);
  }

  /// Typed into the terminal for them; Enter is theirs to press.
  Future<void> _runThere(_SignInTicket ticket, String command) async {
    if (_terminalBusy || !_owns(ticket)) return;
    setState(() => _terminalBusy = true);
    try {
      await openTerminal(context, ref, command: command);
      if (_owns(ticket)) {
        ref.read(agentBackendsRefreshProvider.notifier).refresh(include: _isRecheckable ? _id : null);
        if (_isRecheckable && !_running) await _check();
      }
    } finally {
      if (_owns(ticket) && _terminalBusy) setState(() => _terminalBusy = false);
    }
  }

  // ---- Device code / browser ---------------------------------------------

  void _copyCode(_SignInTicket ticket) {
    final code = _job?.code;
    if (code == null || !_loginOwns(ticket)) return;
    unawaited(Clipboard.setData(ClipboardData(text: code)));
    setState(() => _copied = true);
    _copiedTimer?.cancel();
    final generation = _generation;
    _copiedTimer = Timer(const Duration(milliseconds: 1500), () {
      if (mounted && generation == _generation) setState(() => _copied = false);
    });
  }

  void _openPage(_SignInTicket ticket) {
    // The page asks for the code next: have it ready to paste.
    _copyCode(ticket);
    _openBrowser(ticket);
  }

  void _openBrowser(_SignInTicket ticket) {
    final job = _job;
    if (job == null || !_loginOwns(ticket)) return;
    if (agentLoginPageUri(_id, job) case final page?) _launchLoginPage(page);
  }

  void _launchLoginPage(Uri page) =>
      unawaited(launchUrl(page, mode: LaunchMode.externalApplication).catchError((_) => false));

  void _copyLink(_SignInTicket ticket, Uri url) {
    if (!_loginOwns(ticket)) return;
    unawaited(Clipboard.setData(ClipboardData(text: url.toString())));
  }

  // ---- Pasted code (agy, Claude) -----------------------------------------

  /// Back from the browser: what was just copied there, when it is the code
  /// (or agy's callback URL), goes in the field. Never submitted, never read
  /// otherwise.
  Future<void> _pasteOnReturn() async {
    final ticket = _ticket();
    // HarmonyOS reads the clipboard only through its own paste button.
    if (!_pasting || _submitting || !_loginOwns(ticket) || ref.read(operatingSystemProvider) == 'ohos') return;
    final text = (await Clipboard.getData(Clipboard.kTextPlain))?.text?.trim() ?? '';
    final plain = text.isNotEmpty && !text.contains(RegExp(r'\s'));
    final isKiroCallback =
        _id == 'acp:kiro' &&
        text.length < 4096 &&
        RegExp(r'^https?://(?:localhost|127\.0\.0\.1):\d+/oauth/callback\?').hasMatch(text) &&
        (Uri.tryParse(text)?.queryParameters['code']?.isNotEmpty ?? false);
    final isPerchCallback =
        _id == 'acp:perch' &&
        text.length < 4096 &&
        RegExp(r'^https?://(?:localhost|127\.0\.0\.1):\d+/callback\?').hasMatch(text) &&
        (Uri.tryParse(text)?.queryParameters['code']?.isNotEmpty ?? false);
    final callback =
        isKiroCallback ||
        isPerchCallback ||
        (_id == 'acp:agy' && text.contains('antigravity.google/oauth-callback') && text.length < 4096);
    // Google's codes start 4/; Claude's page shows code#state. Devin requires manual paste.
    final code =
        text.length < 512 &&
        switch (_id) {
          'claude' => RegExp(r'^[\w-]{16,}#[\w-]{16,}$').hasMatch(text),
          'acp:agy' => text.startsWith('4/'),
          _ => false,
        };
    if (!_loginOwns(ticket) || !_pasting || _submitting || !plain || !(callback || code) || text == _code.text.trim()) {
      return;
    }
    _code.value = TextEditingValue(
      text: text,
      selection: TextSelection.collapsed(offset: text.length),
    );
    setState(() {
      _codeError = null;
      _codeRevision++;
    });
  }

  Future<void> _pasteInto(_SignInTicket ticket, VoidCallback refresh) async {
    if (!_loginOwns(ticket) || !_dialogOpen || _submitting) return;
    final text = (await Clipboard.getData(Clipboard.kTextPlain))?.text?.trim() ?? '';
    if (text.isEmpty || !_loginOwns(ticket) || !_dialogOpen || _submitting) return;
    _code.value = TextEditingValue(
      text: text,
      selection: TextSelection.collapsed(offset: text.length),
    );
    _codeError = null;
    refresh();
  }

  /// The code is edited only here: the native row shows whether one is set.
  Future<void> _editCode(_SignInTicket ticket) async {
    if (_submitting || _dialogOpen || !_pasting || !_flowOwns(ticket)) return;
    final l10n = context.l10n;
    final label = _id == 'claude' || _id == 'acp:devin' ? l10n.agentSignInCode : l10n.agentSignInGoogleCode;
    final promptText = _isLoopbackPaste
        ? (ref.read(activeConnectionProvider).value?.isLocal == true
              ? l10n.agentProviderBrowserHint
              : l10n.agentProviderPasteHint)
        : l10n.agentSignInGooglePaste;
    final initial = _code.text;
    final initialError = _codeError;
    setState(() => _dialogOpen = true);
    try {
      final accepted = await showAppDialog<bool>(
        context: context,
        builder: (dialog) => StatefulBuilder(
          builder: (dialog, show) => AlertDialog(
            title: Text(label),
            content: SingleChildScrollView(
              child: Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(promptText),
                  const SizedBox(height: 12),
                  TextField(
                    controller: _code,
                    autofocus: true,
                    style: AppType.monoSmall(),
                    autocorrect: false,
                    enableIMEPersonalizedLearning: false,
                    keyboardType: TextInputType.url,
                    textInputAction: TextInputAction.done,
                    onChanged: (_) => show(() => _codeError = null),
                    onSubmitted: (value) {
                      if (value.trim().isNotEmpty) Navigator.pop(dialog, true);
                    },
                    decoration: InputDecoration(
                      hintText: _codeHint.isEmpty ? null : _codeHint,
                      errorText: _codeError,
                    ),
                  ),
                  const SizedBox(height: 8),
                  Align(
                    alignment: Alignment.centerRight,
                    child: TextButton(
                      onPressed: () => unawaited(_pasteInto(ticket, () => show(() {}))),
                      child: Text(l10n.commonPaste),
                    ),
                  ),
                ],
              ),
            ),
            actions: [
              TextButton(onPressed: () => Navigator.pop(dialog, false), child: Text(l10n.commonCancel)),
              ListenableBuilder(
                listenable: _code,
                builder: (_, _) => FilledButton(
                  onPressed: _code.text.trim().isEmpty ? null : () => Navigator.pop(dialog, true),
                  child: Text(l10n.commonDone),
                ),
              ),
            ],
          ),
        ),
      );
      if (!mounted) return;
      if (accepted != true) {
        // Dismissed: the field goes back to what it held, unless the login moved on.
        if (_loginOwns(ticket)) {
          _code.value = TextEditingValue(
            text: initial,
            selection: TextSelection.collapsed(offset: initial.length),
          );
          _codeError = initialError;
          _codeRevision++;
        }
        return;
      }
      if (!_loginOwns(ticket) || !_pasting || _submitting) return;
      _codeRevision++;
      _dialogOpen = false;
      unawaited(_submit(_ticket()));
    } finally {
      if (mounted) setState(() => _dialogOpen = false);
    }
  }

  Future<void> _submit(_SignInTicket ticket) async {
    final code = _code.text.trim();
    final loginId = ticket.loginId;
    final channel = ticket.channel;
    if (code.isEmpty || loginId == null || channel == null || _submitting || !_loginOwns(ticket)) return;
    _timer?.cancel();
    _timer = null;
    FocusManager.instance.primaryFocus?.unfocus();
    setState(() {
      _submitting = true;
      _codeError = null;
    });
    try {
      final job = await channel.submitBackendLoginCode(_id, loginId, code);
      if (!_loginOwns(ticket)) return;
      setState(() => _submitting = false);
      // An answer about another login cannot replace this one; the next poll tells.
      if (job.loginId != null && job.loginId != loginId) {
        _schedulePoll(ticket);
        return;
      }
      _apply(ticket, job);
    } on DshRemoteException catch (error) {
      if (!_loginOwns(ticket)) return;
      setState(() => _submitting = false);
      if (error.code == 'agent-backends/bad-request') {
        setState(() => _codeError = context.l10n.agentSignInGoogleCodeInvalid);
        _schedulePoll(ticket);
      } else {
        _failWith(error);
      }
    } on DshException catch (error) {
      // The link dropped: the login may have taken the code, which the next poll tells.
      if (!_loginOwns(ticket)) return;
      setState(() {
        _submitting = false;
        _codeError = error.message;
      });
      _schedulePoll(ticket);
    }
  }

  // ---- Rows --------------------------------------------------------------

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final host = ref.watch(activeHostProvider);
    final connection = ref.watch(activeConnectionProvider).value;
    final snapshot = ref.watch(agentBackendsProvider);
    // Kept alive while the page is up: the routes row and [_openKeys] read it.
    final channelsAsync = ref.watch(modelChannelsProvider);
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];
    final scope = (
      host,
      connection,
      _generation,
      _attempt,
      _flow,
      _job,
      _view,
      _provider,
      _busy,
      _terminalBusy,
      _submitting,
      _dialogOpen,
      _checking,
      _checkError,
      _codeRevision,
      _copied,
      _switchOpen,
    );
    if (_isRecheckable && !identical(connection, _connection)) {
      groups.add(data.group('agent-sign-in-state', '', [nativeOfflineRow(ref, data)]));
      return _page(l10n.agentSettingsSignIn, null, data, groups, scope);
    }
    final backend = snapshot.value?.backends.where((b) => b.id == _id).firstOrNull;
    final keys = agentTakesKeys(_id) ? ref.watch(agentApiKeysProvider(_id)).value : null;
    final label = backend?.label ?? _id;
    final summary = backend == null || _checking
        ? null
        : agentSignInSummary(l10n, backend, keys: keys, auth: _auth(backend, keyActive: false));
    final ticket = _ticket(backend: backend);
    if (_channel == null) {
      groups.add(data.group('agent-sign-in-state', '', [nativeOfflineRow(ref, data)]));
    } else if (backend == null) {
      groups.add(
        data.group('agent-sign-in-state', '', [
          if (snapshot.isLoading)
            {...data.info('agent-sign-in-loading', l10n.commonInProgress, ''), 'icon': AppIcons.inProgress.codePoint}
          else
            {...data.info('agent-sign-in-gone', l10n.agentSettingsGone, ''), 'icon': AppIcons.unsupported.codePoint},
        ]),
      );
    } else if (_checking) {
      groups.add(
        data.group('agent-sign-in-state', '', [
          {...data.info('agent-sign-in-checking', l10n.agentLoginChecking, ''), 'icon': AppIcons.inProgress.codePoint},
        ]),
      );
    } else if (_checkError case final error?) {
      groups.add(
        data.group('agent-sign-in-state', '', [
          {
            ...data.info('agent-sign-in-error', l10n.agentLoginFailed, error),
            'icon': AppIcons.error.codePoint,
            'tint': DshColors.of(context).danger.toARGB32(),
          },
          data.link('agent-sign-in-check-retry', l10n.commonRetry, () {
            if (_owns(ticket) && !_checking && _checkError != null) unawaited(_check());
          }),
        ]),
      );
    } else {
      _body(data, l10n, backend, keys, _hasChannels(channelsAsync.value), ticket, groups);
    }
    if (_isRecheckable && _channel != null && backend != null && !_checking && !_running) {
      final agent = _id.startsWith('acp:') ? _id.substring(4) : _id;
      groups.add(
        data.group('agent-sign-in-$agent-group', '', [
          data.link(
            'agent-sign-in-$agent-refresh',
            l10n.engineAccountRefresh,
            _busy
                ? null
                : () {
                    if (_busy || _running || _checking || !_rowOwns(ticket)) return;
                    _changed();
                    unawaited(_check());
                  },
          ),
        ]),
      );
    }
    return _page(l10n.agentLoginTitle(label), summary?.text, data, groups, scope);
  }

  Widget _page(String title, String? subtitle, NativeSettingsData data, List<NativeRow> groups, Object scope) =>
      NativeSettingsPage(
        title: title,
        subtitle: subtitle,
        data: data,
        groups: groups,
        // The page's own host, connection, generation, login and operation: a
        // retired page's rows are turned off, never re-armed for a replacement.
        scope: scope,
        targetRow: _codeError != null && _pasting ? 'agent-sign-in-code' : null,
        onCancel: () => Navigator.of(context).maybePop(),
      );

  /// The Flutter AgentCommandBox: copy it, or type it into the Host terminal.
  List<NativeRow> _commandRows(NativeSettingsData data, L10n l10n, _SignInTicket ticket, String command) => [
    {
      ...data.link('agent-sign-in-host-command', command, () => _copyCommand(ticket, command)),
      'icon': AppIcons.copy.codePoint,
    },
    {
      ...data.link(
        'agent-sign-in-terminal',
        l10n.terminalRunThere,
        _terminalBusy ? null : () => unawaited(_runThere(ticket, command)),
        detail: _terminalBusy ? l10n.commonInProgress : null,
      ),
      'icon': AppIcons.terminal.codePoint,
    },
  ];

  void _body(
    NativeSettingsData data,
    L10n l10n,
    AgentBackendInfo backend,
    AgentApiKeys? keys,
    bool channels,
    _SignInTicket ticket,
    List<NativeRow> groups,
  ) {
    final label = backend.label;
    final view = _view;
    final keyActive = keys?.active != null || (keys == null && backend.apiKey != null) || backend.activeChannel != null;
    final auth = _auth(backend, keyActive: keyActive);
    final accountOk = auth == 'ok';
    final command = _command;
    final isLocal = ref.watch(activeConnectionProvider).value?.isLocal == true;
    final primary = Theme.of(context).colorScheme.primary.toARGB32();
    void chooseGroup(String title) => groups.add(
      data.group('agent-sign-in-choose-group', '', [
        data.link('agent-sign-in-use-anyway', title, () => _choose(ticket)),
      ]),
    );

    // Some ACP agents report auth=unknown even after a successful login.
    // Let the person open their CLI without starting a chat or changing keys.
    final setup = view?.canLogin != true ? terminalAgentSetup[_id] : null;
    // Do not keep prompting for a terminal login on the very page the user
    // returns to after Kiro confirmed it. Keep account switching available.
    if (_id == 'acp:kiro' && accountOk && setup != null) {
      final shown = isLocal ? setup.login : agentHeadlessLoginCommand(_id) ?? setup.login;
      groups.add(
        data.group('agent-sign-in-methods', l10n.agentSignInMethods, [
          {
            ...data.info('agent-sign-in-signed-in', l10n.agentLoginSignedIn(label), ''),
            'icon': AppIcons.success.codePoint,
          },
          {
            ...data.link('agent-sign-in-switch', l10n.agentSignInSwitchAccount, () {
              if (_owns(ticket)) setState(() => _switchOpen = !_switchOpen);
            }),
            'icon': (_switchOpen ? AppIcons.collapse : AppIcons.expand).codePoint,
          },
          if (_switchOpen) ..._commandRows(data, l10n, ticket, shown),
        ]),
      );
      if (widget.choose) chooseGroup(l10n.agentsUse);
      return;
    }
    if (setup != null) {
      final headless = agentHeadlessLoginCommand(_id) ?? setup.login;
      final shown = isLocal ? setup.login : headless;
      groups.add(
        data.group('agent-sign-in-methods', l10n.agentSignInMethods, [
          if (backend.installed && agentLoginCommand(_id) != null && isLocal)
            {
              ...data.link(
                'agent-sign-in-start',
                _id == 'acp:qwen' ? l10n.agentStartQwen : l10n.agentStartLogin,
                _busy ? null : () => unawaited(_startTerminalLogin(ticket)),
                detail: _busy ? l10n.commonInProgress : l10n.agentLoginLinkHint,
              ),
              'icon': AppIcons.terminal.codePoint,
            },
          data.info('agent-sign-in-terminal-hint', l10n.agentSignInTerminal, switch (_id) {
            'acp:opencode' => l10n.agentProviderPickerHint,
            'acp:qwen' => l10n.agentInteractiveAuthHint,
            _ => l10n.agentSignInTerminalRun,
          }),
          ..._commandRows(data, l10n, ticket, shown),
          if (isLocal && headless != setup.login)
            {
              ...data.info('agent-sign-in-headless', l10n.agentHeadlessLoginTitle, headless, mono: true),
              'selectable': true,
            },
        ]),
      );
      if (widget.choose) chooseGroup(l10n.agentBackendUseAnyway);
      return;
    }

    // agy and Claude Code read a pasted code: the App brings it back from the
    // browser, or (on a Host older than that) only a terminal on the Host will do.
    final isKiro = _id == 'acp:kiro';
    final isPerch = _id == 'acp:perch';
    final isDevin = _id == 'acp:devin';
    final kiroHasPortal = isKiro && (view?.providers.any((p) => p.id == 'portal') ?? false);
    final isVendorPaste = _id == 'claude' || _id == 'acp:agy';
    final paste = view?.method == 'paste-code';
    final showTerminalMethod = isVendorPaste && paste;
    final requiresLogoutToSwitch = _id == 'codex' || isKiro;
    final terminal = view?.requiresTerminal == true;
    final account = !terminal && (view?.canLogin == true || command != null);
    final idle = !_busy && !_running;
    VoidCallback? method(VoidCallback run) => idle
        ? () {
            if (_busy || _running || !_rowOwns(ticket)) return;
            run();
          }
        : null;

    final primaryTitle = isPerch
        ? l10n.agentSignInGoogle
        : !isVendorPaste
        ? l10n.agentApiKeyUseAccount
        : _id == 'claude'
        ? l10n.agentSignInClaude
        : l10n.agentSignInGoogle;
    final primaryDetail = _busy
        ? l10n.commonInProgress
        : accountOk
        ? l10n.agentApiKeyAccountSignedIn
        : view?.canLogin != true
        ? l10n.agentSignInRunOnHost(command!)
        : isKiro
        ? (kiroHasPortal
              ? (isLocal ? l10n.agentProviderBrowserHint : l10n.agentProviderPasteHint)
              : l10n.agentProviderDeviceHint)
        : isPerch
        ? (isLocal ? l10n.agentProviderBrowserHint : l10n.agentProviderPasteHint)
        : isDevin
        ? l10n.agentSignInGoogleHint
        : paste
        ? l10n.agentSignInGoogleHint
        : l10n.agentApiKeyAccountBrowser;
    void startPrimary() {
      if (isKiro) {
        unawaited(_start(provider: kiroHasPortal ? 'portal' : 'device'));
      } else if (isPerch) {
        unawaited(_start(provider: 'google'));
      } else if (isDevin) {
        unawaited(_start());
      } else {
        unawaited(_useAccount(ticket, keyActive: keyActive));
      }
    }

    final methods = <NativeRow>[
      if (account)
        {
          ...data.link(
            'agent-sign-in-method-account',
            primaryTitle,
            keyActive || !accountOk ? method(startPrimary) : null,
            detail: primaryDetail,
          ),
          // A check when new chats use it.
          'icon': (!_busy && accountOk && !keyActive ? AppIcons.selected : AppIcons.account).codePoint,
        },
      if (kiroHasPortal && view?.canLogin == true)
        {
          ...data.link(
            'agent-sign-in-method-device',
            'AWS Builder ID',
            method(
              () => unawaited(
                accountOk ? _switchAccount(ticket, label, provider: 'device') : _start(provider: 'device'),
              ),
            ),
            detail: l10n.agentProviderDeviceHint,
          ),
          'icon': AppIcons.account.codePoint,
        },
      if (isPerch && view?.canLogin == true)
        {
          ...data.link(
            'agent-sign-in-method-github',
            l10n.githubSignInTitle,
            method(() => unawaited(_start(provider: 'github'))),
            detail: isLocal ? l10n.agentProviderBrowserHint : l10n.agentProviderPasteHint,
          ),
          'icon': AppIcons.account.codePoint,
        },
      if (channels)
        {
          ...data.link(
            'agent-sign-in-channels',
            l10n.channelSignInRow,
            method(() => unawaited(_openKeys(ticket))),
            detail: backend.activeChannel == null ? l10n.channelSignInRowHint : agentSignInSummary(l10n, backend).text,
          ),
          'icon': (backend.activeChannel != null ? AppIcons.selected : AppIcons.apiKey).codePoint,
        }
      else if (agentTakesKeys(_id))
        {
          ...data.link(
            'agent-sign-in-keys',
            _id == 'acp:agy' ? l10n.agentApiKeyUseGemini : l10n.agentApiKeyUse,
            method(() => unawaited(_openKeys(ticket))),
            detail: keyActive ? agentSignInSummary(l10n, backend, keys: keys).text : agentApiKeyHint(l10n, _id),
          ),
          'icon': (keyActive ? AppIcons.selected : AppIcons.apiKey).codePoint,
        },
      // Last: the way that needs the Host's own terminal.
      if (showTerminalMethod)
        {
          ...data.link(
            'agent-sign-in-method-terminal',
            l10n.agentSignInTerminal,
            terminal
                ? null
                : method(() {
                    Feel.tick();
                    setState(() => _flow = _Flow.onHost);
                  }),
            detail: terminal && accountOk ? l10n.agentApiKeyAccountSignedIn : l10n.agentSignInTerminalOnce,
          ),
          // agy on a Gemini key: the key row has the check; with the Google row, that one does.
          'icon': (terminal && accountOk && !keyActive ? AppIcons.selected : AppIcons.terminal).codePoint,
        },
      // No sign-in the Host runs: what detection could tell.
      if (!account && !terminal && !agentTakesKeys(_id))
        {
          ...data.info('agent-sign-in-detected', switch (auth) {
            'ok' => l10n.agentApiKeyAccountSignedIn,
            'missing' => l10n.agentSignInMissing,
            _ => l10n.agentSignInUnknown,
          }, auth == 'missing' ? backend.hint ?? l10n.agentBackendLoginHint(label) : ''),
          'icon': (accountOk ? AppIcons.success : AppIcons.info).codePoint,
          if (accountOk) 'tint': primary,
        },
    ];
    if (methods.isNotEmpty) groups.add(data.group('agent-sign-in-methods', l10n.agentSignInMethods, methods));
    if (agentTakesKeys(_id)) {
      groups.add(
        data.group('agent-sign-in-note-group', '', [data.info('agent-sign-in-note', l10n.agentApiKeyNewChatsOnly, '')]),
      );
    }

    // Switching signs Codex and Kiro out first; paste-code sign-ins keep the
    // account they have until the new one is in.
    final switchable = accountOk && (view?.canLogin == true || command != null);
    if (switchable) {
      groups.add(
        data.group('agent-sign-in-switch-group', '', [
          {
            ...data.link(
              'agent-sign-in-switch',
              l10n.agentSignInSwitchAccount,
              method(() {
                if (view?.canLogin != true) {
                  setState(() => _flow = _Flow.onHost);
                } else if (requiresLogoutToSwitch) {
                  unawaited(
                    _switchAccount(ticket, label, provider: isKiro ? (kiroHasPortal ? 'portal' : 'device') : null),
                  );
                } else if (isPerch) {
                  unawaited(_start(provider: 'google'));
                } else {
                  unawaited(_start());
                }
              }),
              detail: view?.canLogin != true
                  ? l10n.agentSignInRunOnHost(command!)
                  : requiresLogoutToSwitch
                  ? l10n.agentSignInSwitchCodex
                  : l10n.agentSignInSwitchPaste,
            ),
            'icon': AppIcons.swap.codePoint,
          },
        ]),
      );
    }

    final flow = terminal ? _Flow.onHost : _flow;
    if (flow != _Flow.none) {
      groups.add(
        data.group(
          'agent-sign-in-flow',
          '',
          _flowRows(data, l10n, flow, label, ticket, terminal: terminal, paste: paste, accountOk: accountOk),
        ),
      );
    }
    if (widget.choose) chooseGroup(l10n.agentBackendUseAnyway);
  }

  List<NativeRow> _flowRows(
    NativeSettingsData data,
    L10n l10n,
    _Flow flow,
    String label,
    _SignInTicket ticket, {
    required bool terminal,
    required bool paste,
    required bool accountOk,
  }) {
    final scheme = Theme.of(context).colorScheme;
    final danger = DshColors.of(context).danger.toARGB32();
    NativeRow status(String title, IconData? icon, {int? tint}) => {
      ...data.info('agent-sign-in-flow-status', title, ''),
      if (icon != null) 'icon': icon.codePoint,
      'tint': ?tint,
    };
    final cancel = data.link('agent-sign-in-cancel', l10n.commonCancel, () {
      if (_attemptOwns(ticket)) unawaited(_cancel(ticket));
    });
    final job = _job;
    switch (flow) {
      case _Flow.none:
        return const [];
      case _Flow.starting:
        return [status(l10n.agentLoginStarting, AppIcons.inProgress), cancel];
      case _Flow.waiting when job?.input == 'code':
        final set = _code.text.trim().isNotEmpty;
        final url = job == null ? null : agentLoginPageUri(_id, job);
        final statusText = _isLoopbackPaste
            ? (ref.watch(activeConnectionProvider).value?.isLocal == true
                  ? l10n.agentProviderBrowserHint
                  : l10n.agentProviderPasteHint)
            : l10n.agentSignInGooglePaste;
        final emptyHint = _codeHint.isNotEmpty ? _codeHint : l10n.commonPaste;
        return [
          status(statusText, AppIcons.inProgress),
          {
            ...data.link(
              'agent-sign-in-code',
              _id == 'claude' || _id == 'acp:devin' ? l10n.agentSignInCode : l10n.agentSignInGoogleCode,
              _submitting
                  ? null
                  : () {
                      if (_flowOwns(ticket)) unawaited(_editCode(ticket));
                    },
              // Only whether a code is set ever reaches the native view.
              detail: [set ? '••••' : emptyHint, ?_codeError].join('\n'),
            ),
            'icon': AppIcons.code.codePoint,
            if (_codeError != null) 'detailColor': scheme.error.toARGB32(),
          },
          if (_codeError case final error?)
            {...data.info('agent-sign-in-code-error', error, ''), 'icon': AppIcons.error.codePoint, 'tint': danger},
          {
            ...data.link(
              'agent-sign-in-reopen',
              l10n.agentSignInGoogleReopen,
              _submitting
                  ? null
                  : () {
                      if (_flowOwns(ticket)) _openBrowser(ticket);
                    },
            ),
            'icon': AppIcons.openExternal.codePoint,
          },
          if (url != null)
            data.link('agent-sign-in-copy-link', l10n.commonCopyLink, () {
              if (_flowOwns(ticket)) _copyLink(ticket, url);
            }),
          cancel,
          data.link(
            'agent-sign-in-done',
            l10n.commonDone,
            _submitting || !set
                ? null
                : () {
                    if (_flowOwns(ticket)) unawaited(_submit(ticket));
                  },
            detail: _submitting ? l10n.commonInProgress : null,
          ),
        ];
      case _Flow.waiting:
        final code = job?.code;
        final url = job == null ? null : agentLoginPageUri(_id, job);
        return [
          status(l10n.agentLoginEnterCode, AppIcons.inProgress),
          if (code != null && code.isNotEmpty)
            {
              ...data.link('agent-sign-in-copy-code', code, () {
                if (_flowOwns(ticket)) _copyCode(ticket);
              }, detail: _copied ? l10n.commonCopied : l10n.agentLoginTapToCopy),
              'icon': (_copied ? AppIcons.done : AppIcons.copy).codePoint,
              if (_copied) 'tint': scheme.primary.toARGB32(),
              if (_copied) 'detailColor': scheme.primary.toARGB32(),
            },
          if (url != null)
            data.link('agent-sign-in-copy-link', l10n.commonCopyLink, () {
              if (_flowOwns(ticket)) _copyLink(ticket, url);
            }),
          cancel,
          {
            ...data.link('agent-sign-in-open', l10n.agentLoginOpenPage, () {
              if (_flowOwns(ticket)) _openPage(ticket);
            }),
            'icon': AppIcons.openExternal.codePoint,
          },
        ];
      case _Flow.onHost:
        return [
          status(
            terminal
                ? l10n.agentSignInTerminalHint(label)
                : paste
                ? l10n.agentSignInTerminalRun
                : accountOk
                ? l10n.agentSignInSwitchOnHost
                : l10n.agentLoginOnHost(label),
            AppIcons.terminal,
          ),
          if (_command case final command?) ..._commandRows(data, l10n, ticket, command),
        ];
      case _Flow.signedIn:
        return [status(l10n.agentLoginSignedIn(label), AppIcons.success, tint: scheme.primary.toARGB32())];
      case _Flow.failed:
        bool failedOwns() => _owns(ticket) && ticket.attempt == _attempt && _flow == _Flow.failed;
        return [
          status(_problem ?? l10n.agentLoginFailed, AppIcons.error, tint: danger),
          // The Host's last lines (cleaned of credentials there), unfolded.
          if (_tail.isNotEmpty)
            {
              ...data.info('agent-sign-in-tail', l10n.agentSignInDetails, _tail.join('\n'), mono: true),
              'selectable': true,
            },
          data.link('agent-sign-in-close', l10n.commonClose, () {
            if (failedOwns()) setState(() => _flow = _Flow.none);
          }),
          if (_view?.canLogin == true)
            data.link('agent-sign-in-retry', l10n.commonRetry, () {
              if (failedOwns() && !_busy) unawaited(_start(provider: _provider));
            }),
        ];
    }
  }
}
