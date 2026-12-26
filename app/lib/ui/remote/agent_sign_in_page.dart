// 「登录 Codex」: how an external agent's CLI signs in on the Host. The ways it
// can are rows of one card, as 模型渠道 lists its accounts; the current one
// has the check. What a way needs next opens under the card: Codex's device
// code, the field for the code Google shows agy's sign-in in the browser, the
// command Claude Code or agy runs on the Host, or why it failed.
//
// ```
//   登录 Codex
//   已用账号登录
//     登录方式
//   ╭──────────────────────────────────╮
//   │ ◯ 用账号登录                     ✓ │
//   │   已登录                           │
//   │ ⚿ 用 API Key                    › │
//   ╰──────────────────────────────────╯
//   ╭ ⇄ 换个账号 ──────────────────────╮
//   ╭ ● 在浏览器里登录，然后输入这串代码 ──╮
//   │        ( ABCD-EFGH ⧉ )           │
//   ╰─────────── 取消  [打开登录页] ──────╯
// ```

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
import '../common/expand_reveal.dart';
import '../common/list_page_row.dart';
import '../common/smooth_size.dart';
import '../common/status_chip.dart';
import '../features/feature_kit.dart';
import '../features/feature_widgets.dart';
import '../features/schedule_editor/schedule_pickers.dart' show SelectedMark;
import '../providers/provider_widgets.dart';
import '../providers/providers_page.dart' show LoginCapsule;
import '../shell/page_frame.dart';
import '../terminal/terminal_open.dart';
import '../terminal/terminal_page.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';
import 'agent_api_keys_page.dart';
import 'agent_providers_page.dart';
import 'agent_setup.dart';
import 'model_channels_page.dart';
import 'native_agent_sign_in_page.dart';

/// How new chats with [backend] sign in, in a few words, with its dot: the
/// API key they run on, the account, or neither. [auth] overrides detection.
({String text, StatusTone tone}) agentSignInSummary(
  L10n l10n,
  AgentBackendInfo backend, {
  AgentApiKeys? keys,
  String? auth,
}) {
  // A channel the Host routes it through comes before its own sign-in.
  if (backend.activeChannel case final channel?) {
    return (text: l10n.modelChannelsRunsOn(channel.name), tone: StatusTone.ok);
  }
  final key = keys?.current;
  if (key != null || (keys == null && backend.apiKey != null)) {
    final tail = key?.keyTail;
    return (
      text: ['API Key${tail == null ? '' : ' …$tail'}', key?.name ?? backend.apiKey!.name].join(' · '),
      tone: StatusTone.ok,
    );
  }
  if (backend.localCliReady && backend.oauth != 'ok' && auth != 'ok') {
    return (text: l10n.agentCliConfigured, tone: StatusTone.ok);
  }
  return switch (auth ?? _knownAccountAuth(backend)) {
    'ok' => (text: l10n.agentSignInAccount, tone: StatusTone.ok),
    'missing' => (text: l10n.agentSignInMissing, tone: StatusTone.warn),
    _ => (
      text: _isTerminalOnlyAgent(backend.id) ? l10n.agentAuthUnverified : l10n.agentSignInUnknown,
      tone: StatusTone.idle,
    ),
  };
}

bool _isTerminalOnlyAgent(String id) => id == 'acp:qwen' || id == 'acp:opencode';

bool _isRecheckableAgent(String id) =>
    id == 'acp:kiro' || id == 'acp:agy' || id == 'acp:perch' || id == 'acp:devin';

/// Claude, Codex and agy (a Gemini key) can run on an API key instead of their account.
bool agentTakesKeys(String backend) => backend == 'claude' || backend == 'codex' || backend == 'acp:agy';

/// A login page can outlive the host inventory shown when it first opened.
/// Don't carry a pre-login refusal through a successful login or a newer
/// independently verified CLI account. A key is not an account sign-in.
String? agentKnownAccountAuth(
  AgentBackendInfo backend, {
  String? checked,
  bool keyActive = false,
  bool justSignedIn = false,
}) {
  if (_isRecheckableAgent(backend.id)) {
    if (backend.oauth == 'ok' || checked == 'ok') return 'ok';
    if (justSignedIn) return 'unknown';
    if (checked != null) return checked;
    if (backend.id == 'acp:agy' && backend.oauth != null) return backend.oauth;
  }
  if (checked == 'ok' || checked == 'missing') return checked;
  return keyActive ? null : _knownAccountAuth(backend);
}

String? _knownAccountAuth(AgentBackendInfo backend) {
  if ((backend.id == 'acp:qwen' ||
          backend.id == 'acp:pi' ||
          backend.id == 'acp:opencode' ||
          backend.id == 'acp:perch' ||
          backend.id == 'acp:devin' ||
          backend.id == 'acp:kiro') &&
      backend.oauth == 'ok') {
    return 'ok';
  }
  if ((backend.id == 'acp:kiro' || backend.id == 'acp:perch' || backend.id == 'acp:devin') &&
      backend.oauth == 'missing' &&
      !backend.cliConfigured) {
    return 'missing';
  }
  if (backend.id == 'acp:agy' && backend.oauth != null) return backend.oauth;
  return backend.auth;
}

/// An optional shortcut, never a requirement: an ACP account may already be
/// signed in even when the Host cannot verify it.
bool offerAgentSignIn(AgentBackendInfo backend) =>
    backend.installed &&
    backend.apiKey == null &&
    backend.activeChannel == null &&
    !backend.localCliReady &&
    (backend.id != 'acp:agy' || backend.signInMissing) &&
    _knownAccountAuth(backend) != 'ok' &&
    (agentTakesKeys(backend.id) || agentSignsInPerService(backend.id) || terminalAgentSetup.containsKey(backend.id));

/// Where [backend]'s API keys come from, under the rows that lead to them.
String agentApiKeyHint(L10n l10n, String backend) => switch (backend) {
  'claude' => l10n.agentApiKeyClaudeHint,
  'acp:agy' => l10n.agentApiKeyGeminiHint,
  _ => l10n.agentApiKeyCodexHint,
};

bool _isValidHttpsLoginUri(Uri? uri) =>
    uri != null &&
    uri.scheme == 'https' &&
    uri.userInfo.isEmpty &&
    !uri.hasPort &&
    uri.host.split('.').every((label) => label.isNotEmpty && !label.startsWith('xn--'));

bool _isValidKiroDeviceUri(Uri uri) {
  final host = uri.host.toLowerCase();
  final path = uri.path;
  final awsApps =
      (host == 'view.awsapps.com' || RegExp(r'^[a-z0-9-]+\.awsapps\.com$').hasMatch(host)) &&
      (path == '/start' || path.startsWith('/start/'));
  final ssoDevice = RegExp(r'^device\.sso\.[a-z0-9-]+\.amazonaws\.com$').hasMatch(host);
  return awsApps || ssoDevice;
}

/// The sign-in page a waiting [job] of [backend] may open in the browser, or
/// null. These are the same origins accepted by the Host's dedicated sign-in
/// RPC; a link received from a session, tool, or arbitrary terminal is not enough.
Uri? agentLoginPageUri(String backend, AgentBackendAuthView job) {
  final url = job.url;
  if (url == null || job.backend != backend || job.state != 'waiting') return null;
  final uri = Uri.tryParse(url);
  if (!_isValidHttpsLoginUri(uri)) return null;
  if (backend == 'codex') {
    return job.method == 'device-code' &&
            job.input == null &&
            job.code?.isNotEmpty == true &&
            url == 'https://auth.openai.com/codex/device'
        ? uri
        : null;
  }
  if (backend == 'acp:kiro' && job.method == 'device-code') {
    return job.input == null && job.code?.isNotEmpty == true && _isValidKiroDeviceUri(uri!) ? uri : null;
  }
  if (job.method != 'paste-code' || job.input != 'code') return null;
  if (backend == 'acp:kiro') {
    return uri!.host == 'app.kiro.dev' && uri.path == '/signin' ? uri : null;
  }
  if (backend == 'acp:perch') {
    return uri!.host == 'app.perchai.app' && uri.path == '/api/perch-terminal/cli-auth/start' ? uri : null;
  }
  if (backend == 'acp:devin') {
    return uri!.host == 'app.devin.ai' && uri.path == '/auth/cli/continue' ? uri : null;
  }
  final hosts = switch (backend) {
    'claude' => const {'claude.com', 'claude.ai', 'platform.claude.com'},
    'acp:agy' => const {'accounts.google.com'},
    _ => const <String>{},
  };
  return hosts.contains(uri!.host) ? uri : null;
}

/// Android mirrors the page natively; other platforms keep the Flutter page.
class AgentSignInPage extends ConsumerWidget {
  const AgentSignInPage({super.key, required this.backendId, this.choose = false});

  /// An agent that signs in to many services (pi) has its own page of them.
  static Route<void> route(String backendId, {bool choose = false}) => MaterialPageRoute<void>(
    builder: (_) => agentSignsInPerService(backendId)
        ? AgentProvidersPage(backendId: backendId, choose: choose)
        : AgentSignInPage(backendId: backendId, choose: choose),
  );

  final String backendId;

  /// Opened to start using the agent (from the host sheet): once it can run,
  /// it becomes the chat's agent and the page closes; 「仍然使用」 does so at once.
  final bool choose;

  @override
  Widget build(BuildContext context, WidgetRef ref) => ref.watch(operatingSystemProvider) == 'android'
      ? NativeAgentSignInPage(backendId: backendId, choose: choose)
      : _FlutterAgentSignInPage(backendId: backendId, choose: choose);
}

class _FlutterAgentSignInPage extends ConsumerStatefulWidget {
  const _FlutterAgentSignInPage({required this.backendId, this.choose = false});

  final String backendId;

  /// Opened to start using the agent (from the host sheet): once it can run,
  /// it becomes the chat's agent and the page closes; 「仍然使用」 does so at once.
  final bool choose;

  @override
  ConsumerState<_FlutterAgentSignInPage> createState() => _AgentSignInPageState();
}

/// What opens under the card.
enum _Flow { none, starting, waiting, onHost, signedIn, failed }

class _AgentSignInPageState extends ConsumerState<_FlutterAgentSignInPage> {
  static const _pollEvery = Duration(seconds: 2);

  AgentChannel? _channel;
  HostConnection? _statusHost;
  var _checking = true;
  String? _checkError;

  /// The Host's sign-in for this CLI; null when it has none (most ACP agents:
  /// detection is all there is).
  AgentBackendAuthView? _view;

  var _flow = _Flow.none;

  /// The running login: its id cancels it, and polls follow it.
  Future<AgentBackendAuthView>? _login;
  AgentBackendAuthView? _job;
  String? _problem;
  List<String> _tail = const [];
  String? _provider;

  /// Going back to the account from a key.
  var _busy = false;
  Timer? _timer;
  Timer? _copiedTimer;
  var _copied = false;

  /// agy's sign-in: what the user brings back from the browser, and the
  /// login whose page has been opened (once each).
  final _code = TextEditingController();
  final _done = FocusNode();
  String? _codeError;
  var _submitting = false;
  String? _opened;
  int _attempt = 0;
  late final AppLifecycleListener _lifecycle;

  // These are the same origins accepted by the Host's dedicated sign-in RPC.
  // A link received from a session, tool, or arbitrary terminal is not enough.
  Uri? _loginPage(AgentBackendAuthView job) => agentLoginPageUri(_id, job);

  bool _isCurrent(int attempt) => mounted && _running && _attempt == attempt;

  String get _id => widget.backendId;

  /// The command that signs it in on the Host; an older Host has no status for Claude Code.
  String? get _command => switch (_view?.command) {
    final command? when command.isNotEmpty => command,
    _ => _id == 'claude' ? 'claude login' : null,
  };

  @override
  void initState() {
    super.initState();
    final connection = ref.read(activeConnectionProvider).value;
    if (connection == null) {
      _checking = false;
    } else {
      _defaults = ref.read(agentHostDefaultsProvider((host: ref.read(activeHostProvider), backend: _id)).notifier);
      _statusHost = connection;
      _channel = connection.client.openAgentChannel();
      unawaited(_check());
    }
    _lifecycle = AppLifecycleListener(onResume: () => unawaited(_pasteOnReturn()));
  }

  @override
  void dispose() {
    _timer?.cancel();
    _copiedTimer?.cancel();
    _lifecycle.dispose();
    _code.dispose();
    _done.dispose();
    final channel = _channel;
    if (channel != null) unawaited(_release(channel, _running ? _login : null));
    super.dispose();
  }

  bool get _running => _flow == _Flow.starting || _flow == _Flow.waiting;

  /// Waiting for the code agy's Google page shows.
  bool get _pasting => _flow == _Flow.waiting && _job?.input == 'code';

  /// A login left running keeps the Host refusing new ones until its code expires.
  Future<void> _release(AgentChannel channel, Future<AgentBackendAuthView>? login) async {
    try {
      final id = (await login)?.loginId;
      if (id != null) await channel.cancelBackendLogin(_id, id);
    } on DshException {
      // It had already ended.
    } finally {
      await channel.dispose();
    }
  }

  Future<AgentBackendAuthView?> _status() async {
    try {
      return await _channel!.backendAuthStatus(_id);
    } on DshRemoteException catch (error) {
      if (!agentOpUnsupported(error)) rethrow;
      return null;
    }
  }

  Future<void> _check() async {
    setState(() {
      _checking = true;
      _checkError = null;
      if (_flow == _Flow.signedIn) _flow = _Flow.none;
    });
    try {
      final view = await _status();
      if (mounted) {
        setState(() {
          _view = view;
          _checking = false;
        });
      }
    } on DshException catch (error) {
      if (mounted) {
        setState(() {
          _checking = false;
          _checkError = error.message;
        });
      }
    }
  }

  String? _auth(AgentBackendInfo backend, {required bool keyActive}) =>
      agentKnownAccountAuth(backend, checked: _view?.auth, keyActive: keyActive, justSignedIn: _flow == _Flow.signedIn);

  /// Whether the Host's channels go to this agent (DSH's own adapter is not one).
  bool _hasChannels(ModelChannels? all) => all?.targets.any((target) => target.backend == _id) ?? false;

  AgentHostDefaultsController? _defaults;

  void _changed() {
    ref.invalidate(agentApiKeysProvider(_id));
    ref.invalidate(modelChannelsProvider);
    ref.read(agentBackendsRefreshProvider.notifier).refresh(include: _isRecheckableAgent(_id) ? _id : null);
  }

  Future<void> _start({bool force = false, String? provider}) async {
    if (_running) return;
    final attempt = ++_attempt;
    _timer?.cancel();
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
    });
    final login = _login = _channel!.loginBackend(_id, force: force, provider: provider);
    try {
      final job = await login;
      if (_isCurrent(attempt)) _apply(job);
    } on DshRemoteException catch (error) {
      if (!_isCurrent(attempt)) return;
      switch (error.code) {
        case 'agent-backends/auth-already-signed-in':
          _signedIn();
        case 'agent-backends/auth-interactive-required':
          setState(() => _flow = _Flow.onHost);
        default:
          _failWith(error);
      }
    } on DshException catch (error) {
      if (_isCurrent(attempt)) _failWith(error);
    }
  }

  Future<void> _poll() async {
    final attempt = _attempt;
    final loginId = _job?.loginId;
    if (!_isCurrent(attempt) || loginId == null) return;
    try {
      final job = await _channel!.backendAuthStatus(_id, loginId: loginId);
      if (_isCurrent(attempt) && job.loginId == loginId) _apply(job);
    } on DshRemoteException catch (error) {
      if (_isCurrent(attempt)) _failWith(error);
    } on DshException {
      // A dropped link: the channel reconnects on the next poll, the login goes on meanwhile.
      if (_isCurrent(attempt)) _timer = Timer(_pollEvery, _poll);
    }
  }

  void _apply(AgentBackendAuthView job) {
    if (!mounted || !_running) return;
    final l10n = context.l10n;
    switch (job.state) {
      case 'starting' || 'waiting':
        final loginId = job.loginId;
        final page = _loginPage(job);
        if (job.backend != _id || loginId == null || loginId.isEmpty || (job.state == 'waiting' && page == null)) {
          _fail(l10n.agentLoginFailed);
          // No manual-terminal fallback for malformed challenges. Release the
          // Host job without sending its output to a browser or a session.
          unawaited(_cancelJob(_channel!, _login));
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
        _timer?.cancel();
        _timer = Timer(_pollEvery, _poll);
      case 'completed':
        _signedIn();
      case 'cancelled':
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

  Future<void> _cancel() async {
    ++_attempt;
    _timer?.cancel();
    final login = _login;
    _code.clear();
    setState(() {
      _flow = _Flow.none;
      _codeError = null;
    });
    await _cancelJob(_channel!, login);
  }

  Future<void> _cancelJob(AgentChannel channel, Future<AgentBackendAuthView>? login) async {
    try {
      final id = (await login)?.loginId;
      if (id != null) await channel.cancelBackendLogin(_id, id);
    } on DshException {
      // It had already ended.
    }
  }

  void _signedIn() {
    Feel.finished();
    _changed();
    setState(() => _flow = _Flow.signedIn);
    final attempt = _attempt;
    unawaited(
      _status().then<void>((view) {
        if (mounted &&
            attempt == _attempt &&
            _flow == _Flow.signedIn &&
            identical(ref.read(activeConnectionProvider).value, _statusHost))
          setState(() => _view = view);
      }, onError: (Object _) {}),
    );
    if (widget.choose) _timer = Timer(const Duration(seconds: 1), _choose);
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

  void _fail(String problem, [List<String> tail = const []]) => setState(() {
    _flow = _Flow.failed;
    _problem = problem;
    _tail = tail;
  });

  /// The account, from a key or not yet signed in: switch to it, then sign it
  /// in when the Host can tell it is not.
  Future<void> _useAccount({required bool keyActive}) async {
    if (keyActive) {
      setState(() => _busy = true);
      final channel = ref
          .read(agentBackendsProvider)
          .value
          ?.backends
          .where((b) => b.id == _id)
          .firstOrNull
          ?.activeChannel
          ?.id;
      try {
        // Off the channel the Host routes it through, else off its own API key.
        if (channel != null) {
          await switchAgentChannel(ref, backend: _id, current: channel);
        } else {
          await _channel!.useApiKey(_id, null);
          await _defaults?.resetModels();
        }
      } on DshException catch (error) {
        if (!mounted) return;
        setState(() => _busy = false);
        ScaffoldMessenger.maybeOf(context)
            ?.showSnackBar(SnackBar(content: Text(context.l10n.agentApiKeySwitchFailed(error.message))));
        return;
      }
      if (!mounted) return;
      _changed();
      setState(() => _busy = false);
      final backend = ref.read(agentBackendsProvider).value?.backends.where((b) => b.id == _id).firstOrNull;
      if (_view?.canLogin != true || backend == null || _auth(backend, keyActive: true) != 'missing') {
        Feel.finished();
        ScaffoldMessenger.maybeOf(context)?.showSnackBar(SnackBar(content: Text(context.l10n.agentSignInUsesAccount)));
        if (widget.choose) _choose();
        return;
      }
    }
    if (_view?.canLogin == true) {
      await _start();
    } else {
      Feel.tick();
      setState(() => _flow = _Flow.onHost);
    }
  }

  /// Codex and Kiro sign the current account out before the new one is in.
  Future<void> _switchAccount(String label, {String? provider}) async {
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
    if (ok == true && mounted) await _start(force: true, provider: provider);
  }

  Future<void> _openKeys() async {
    // A Host with channels for this agent has every route on one page; else its keys.
    final channels = _hasChannels(ref.read(modelChannelsProvider).value);
    await Navigator.of(context).push(channels ? ModelChannelsPage.route(_id) : AgentApiKeysPage.route(_id));
    if (!mounted || !widget.choose) return;
    if (channels) {
      final all = await ref.read(modelChannelsProvider.future).catchError((_) => null);
      final target = all?.targets.where((t) => t.backend == _id).firstOrNull;
      if (mounted && (target?.active != null || all?.usedBy(_id) != null)) _choose();
      return;
    }
    final keys = await ref.read(agentApiKeysProvider(_id).future).catchError((_) => null);
    if (mounted && keys?.active != null) _choose();
  }

  void _choose() {
    if (!mounted) return;
    final navigator = Navigator.of(context);
    unawaited(ref.read(agentBackendChoiceProvider.notifier).select(_id));
    navigator.pop();
  }

  void _copyCode() {
    unawaited(Clipboard.setData(ClipboardData(text: _job!.code!)));
    setState(() => _copied = true);
    _copiedTimer?.cancel();
    _copiedTimer = Timer(const Duration(milliseconds: 1500), () => setState(() => _copied = false));
  }

  void _openPage() {
    // The page asks for the code next: have it ready to paste.
    _copyCode();
    _openBrowser();
  }

  void _openBrowser() {
    final job = _job;
    if (!_running || job == null) return;
    if (_loginPage(job) case final page?) _launchLoginPage(page);
  }

  void _launchLoginPage(Uri page) =>
      unawaited(launchUrl(page, mode: LaunchMode.externalApplication).catchError((_) => false));

  /// Back from the browser: what was just copied there, when it is the code
  /// (or agy's callback URL), goes in the field. Never submitted, never read
  /// otherwise.
  Future<void> _pasteOnReturn() async {
    // HarmonyOS reads the clipboard only through its own paste button.
    if (!_pasting || _submitting || ref.read(operatingSystemProvider) == 'ohos') return;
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
    if (!mounted || !_pasting || _submitting || !plain || !(callback || code) || text == _code.text.trim()) return;
    _code.text = text;
    setState(() => _codeError = null);
    // 完成 takes focus once this frame has enabled it.
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted) _done.requestFocus();
    });
  }

  Future<void> _submit() async {
    final code = _code.text.trim();
    final loginId = _job?.loginId;
    final attempt = _attempt;
    if (code.isEmpty || loginId == null || _submitting || !_isCurrent(attempt)) return;
    _timer?.cancel();
    FocusManager.instance.primaryFocus?.unfocus();
    setState(() {
      _submitting = true;
      _codeError = null;
    });
    try {
      final job = await _channel!.submitBackendLoginCode(_id, loginId, code);
      if (!_isCurrent(attempt)) return;
      setState(() => _submitting = false);
      _apply(job);
    } on DshRemoteException catch (error) {
      if (!_isCurrent(attempt)) return;
      setState(() => _submitting = false);
      if (error.code == 'agent-backends/bad-request') {
        setState(() => _codeError = context.l10n.agentSignInGoogleCodeInvalid);
        _timer = Timer(_pollEvery, _poll);
      } else {
        _failWith(error);
      }
    } on DshException catch (error) {
      // The link dropped: the login may have taken the code, which the next poll tells.
      if (!_isCurrent(attempt)) return;
      setState(() {
        _submitting = false;
        _codeError = error.message;
      });
      _timer = Timer(_pollEvery, _poll);
    }
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final snapshot = ref.watch(agentBackendsProvider);
    final canRecheck = _isRecheckableAgent(_id);
    if (canRecheck && !identical(ref.watch(activeConnectionProvider).value, _statusHost)) {
      return AppPage.list(title: l10n.agentSettingsSignIn, children: [const FeatureOffline()]);
    }
    final backend = snapshot.value?.backends.where((b) => b.id == _id).firstOrNull;
    final keysAsync = agentTakesKeys(_id) ? ref.watch(agentApiKeysProvider(_id)) : null;
    // Kept alive while the page is up: the routes row and [_openKeys] read it.
    ref.watch(modelChannelsProvider);
    final keys = keysAsync?.value;
    final label = backend?.label ?? _id;
    final summary = backend == null || _checking
        ? null
        : agentSignInSummary(l10n, backend, keys: keys, auth: _auth(backend, keyActive: false));
    final refreshKey = switch (_id) {
      'acp:kiro' => 'kiro-refresh-login',
      'acp:agy' => 'agy-refresh-login',
      'acp:perch' => 'perch-refresh-login',
      'acp:devin' => 'devin-refresh-login',
      _ => '$_id-refresh-login',
    };
    return AppPage.list(
      title: l10n.agentLoginTitle(label),
      subtitle: summary == null ? null : Text(summary.text),
      children: [
        if (_channel == null)
          const FeatureOffline()
        else if (backend == null)
          snapshot.isLoading
              ? const FeatureLoading()
              : FeatureMessage(icon: AppIcons.unsupported, title: l10n.agentSettingsGone)
        else if (_checking)
          QuietSpinner(label: l10n.agentLoginChecking)
        else if (_checkError case final error?)
          FeatureMessage(
            icon: AppIcons.error,
            title: l10n.agentLoginFailed,
            body: error,
            action: (l10n.commonRetry, () => unawaited(_check())),
          )
        else
          ..._body(context, backend, keys),
        if (canRecheck && _channel != null && backend != null && !_checking && !_running)
          Center(
            child: TextButton(
              key: ValueKey(refreshKey),
              onPressed: _busy
                  ? null
                  : () {
                      if (!identical(ref.read(activeConnectionProvider).value, _statusHost)) return;
                      _changed();
                      unawaited(_check());
                    },
              child: Text(l10n.engineAccountRefresh),
            ),
          ),
      ],
    );
  }

  Future<void> _startTerminalLogin() async {
    final command = agentLoginCommand(_id);
    final host = ref.read(activeConnectionProvider).value;
    if (_busy || command == null || host == null || !host.isLocal) return;
    setState(() => _busy = true);
    try {
      final supported = await ref.read(hostTerminalsProvider.future).catchError((Object _) => false);
      if (!mounted || !identical(ref.read(activeConnectionProvider).value, host)) return;
      if (supported) {
        await Navigator.of(context)
            .push(TerminalPage.route(hostTerminalOwner, input: '$command\r', expectedHost: host));
      } else {
        // Older hosts only offer a session terminal. Require manual Enter there.
        await openTerminal(context, ref, command: command);
      }
      if (mounted && identical(ref.read(activeConnectionProvider).value, host)) {
        _changed();
        await _check();
      }
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  List<Widget> _body(BuildContext context, AgentBackendInfo backend, AgentApiKeys? keys) {
    final l10n = context.l10n;
    final label = backend.label;
    final view = _view;
    final keyActive = keys?.active != null || (keys == null && backend.apiKey != null) || backend.activeChannel != null;
    final channels = ref.watch(modelChannelsProvider.select((async) => _hasChannels(async.value)));
    final auth = _auth(backend, keyActive: keyActive);
    final accountOk = auth == 'ok';
    final command = _command;
    // Some ACP agents report auth=unknown even after a successful login.
    // Let the person open their CLI without starting a chat or changing keys.
    final setup = view?.canLogin != true ? terminalAgentSetup[_id] : null;
    // Do not keep prompting for a terminal login on the very page the user
    // returns to after Kiro confirmed it. Keep account switching available.
    if (_id == 'acp:kiro' && accountOk && setup != null) {
      return [
        ListPageCard(
          title: l10n.agentSignInMethods,
          children: [
            ListPageRow(icon: AppIcons.success, title: l10n.agentLoginSignedIn(label), trailing: const SelectedMark()),
            ExpansionTile(
              title: Text(l10n.agentSignInSwitchAccount),
              children: [
                AgentCommandBox(
                  command: ref.watch(activeConnectionProvider).value?.isLocal == true
                      ? setup.login
                      : agentHeadlessLoginCommand(_id) ?? setup.login,
                ),
              ],
            ),
          ],
        ),
        if (widget.choose)
          Center(
            child: FilledButton(onPressed: _choose, child: Text(l10n.agentsUse)),
          ),
      ];
    }
    if (setup != null) {
      final isLocal = ref.watch(activeConnectionProvider).value?.isLocal == true;
      final headless = agentHeadlessLoginCommand(_id) ?? setup.login;
      final shownCommand = isLocal ? setup.login : headless;
      return [
        ListPageCard(
          title: l10n.agentSignInMethods,
          children: [
            Padding(
              padding: const EdgeInsets.all(16),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  if (backend.installed &&
                      agentLoginCommand(_id) != null &&
                      ref.watch(activeConnectionProvider).value?.isLocal == true) ...[
                    FilledButton(
                      key: const ValueKey('agent-start-login'),
                      onPressed: _busy ? null : () => unawaited(_startTerminalLogin()),
                      child: Text(_id == 'acp:qwen' ? l10n.agentStartQwen : l10n.agentStartLogin),
                    ),
                    const SizedBox(height: 6),
                    Text(l10n.agentLoginLinkHint),
                    const SizedBox(height: 16),
                  ],
                  Text(l10n.agentSignInTerminal, style: Theme.of(context).textTheme.titleSmall),
                  const SizedBox(height: 8),
                  if (_id == 'acp:opencode')
                    Text(l10n.agentProviderPickerHint)
                  else if (_id == 'acp:qwen')
                    Text(l10n.agentInteractiveAuthHint)
                  else
                    Text(l10n.agentSignInTerminalRun),
                  const SizedBox(height: 14),
                  AgentCommandBox(command: shownCommand),
                  if (isLocal && headless != setup.login) ...[
                    const SizedBox(height: 14),
                    Text(l10n.agentHeadlessLoginTitle, style: Theme.of(context).textTheme.bodySmall),
                    const SizedBox(height: 4),
                    SelectableText(headless, style: AppType.monoSmall()),
                  ],
                ],
              ),
            ),
          ],
        ),
        if (widget.choose)
          Center(
            child: TextButton(onPressed: _choose, child: Text(l10n.agentBackendUseAnyway)),
          ),
      ];
    }
    // agy and Claude Code read a pasted code: the App brings it back from the
    // browser, or (on a Host older than that) only a terminal on the Host will do.
    final isKiro = _id == 'acp:kiro';
    final isPerch = _id == 'acp:perch';
    final isDevin = _id == 'acp:devin';
    final kiroHasPortal = isKiro && (view?.providers.any((p) => p.id == 'portal') ?? false);
    final isVendorPaste = _id == 'claude' || _id == 'acp:agy';
    final isLocal = ref.watch(activeConnectionProvider).value?.isLocal == true;
    final paste = view?.method == 'paste-code';
    final showTerminalMethod = isVendorPaste && paste;
    final requiresLogoutToSwitch = _id == 'codex' || isKiro;
    final terminal = view?.requiresTerminal == true;
    final account = !terminal && (view?.canLogin == true || command != null);
    final idle = !_busy && !_running;
    const gap = SizedBox(height: 24);

    final primaryTitle = isPerch
        ? l10n.agentSignInGoogle
        : !isVendorPaste
        ? l10n.agentApiKeyUseAccount
        : _id == 'claude'
        ? l10n.agentSignInClaude
        : l10n.agentSignInGoogle;
    final primarySubtitle = accountOk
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
        unawaited(_useAccount(keyActive: keyActive));
      }
    }

    final methods = <Widget>[
      if (account)
        ListPageRow(
          icon: AppIcons.account,
          title: primaryTitle,
          subtitle: primarySubtitle,
          // A check when new chats use it; 「登录」 when it is known to need one.
          trailing: _busy
              ? const AgentRowSpinner()
              : accountOk
              ? (keyActive ? null : const SelectedMark())
              : keyActive && auth == null
              ? null
              : LoginCapsule(onPressed: idle ? startPrimary : null),
          chevron: false,
          onTap: idle && (keyActive || !accountOk) ? startPrimary : null,
        ),
      if (kiroHasPortal && view?.canLogin == true)
        ListPageRow(
          key: const ValueKey('agent-sign-in-method-device'),
          icon: AppIcons.account,
          title: 'AWS Builder ID',
          subtitle: l10n.agentProviderDeviceHint,
          trailing: !accountOk
              ? LoginCapsule(onPressed: idle ? () => unawaited(_start(provider: 'device')) : null)
              : null,
          chevron: false,
          onTap: idle
              ? () => unawaited(
                  accountOk ? _switchAccount(label, provider: 'device') : _start(provider: 'device'),
                )
              : null,
        ),
      if (isPerch && view?.canLogin == true)
        ListPageRow(
          key: const ValueKey('agent-sign-in-method-github'),
          icon: AppIcons.account,
          title: l10n.githubSignInTitle,
          subtitle: isLocal ? l10n.agentProviderBrowserHint : l10n.agentProviderPasteHint,
          trailing: !accountOk
              ? LoginCapsule(onPressed: idle ? () => unawaited(_start(provider: 'github')) : null)
              : null,
          chevron: false,
          onTap: idle ? () => unawaited(_start(provider: 'github')) : null,
        ),
      if (channels)
        ListPageRow(
          key: const ValueKey('sign-in-channels'),
          icon: AppIcons.apiKey,
          title: l10n.channelSignInRow,
          subtitle: backend.activeChannel == null ? l10n.channelSignInRowHint : agentSignInSummary(l10n, backend).text,
          subtitleMaxLines: 2,
          trailing: backend.activeChannel != null ? const SelectedMark() : null,
          chevron: true,
          onTap: idle ? () => unawaited(_openKeys()) : null,
        )
      else if (agentTakesKeys(_id))
        ListPageRow(
          icon: AppIcons.apiKey,
          title: _id == 'acp:agy' ? l10n.agentApiKeyUseGemini : l10n.agentApiKeyUse,
          subtitle: keyActive ? agentSignInSummary(l10n, backend, keys: keys).text : agentApiKeyHint(l10n, _id),
          trailing: keyActive ? const SelectedMark() : null,
          chevron: true,
          onTap: idle ? () => unawaited(_openKeys()) : null,
        ),
      // Last: the way that needs the Host's own terminal.
      if (showTerminalMethod)
        ListPageRow(
          icon: AppIcons.terminal,
          title: l10n.agentSignInTerminal,
          subtitle: terminal && accountOk ? l10n.agentApiKeyAccountSignedIn : l10n.agentSignInTerminalOnce,
          // agy on a Gemini key: the key row has the check; with the Google row, that one does.
          trailing: terminal && accountOk && !keyActive ? const SelectedMark() : null,
          chevron: false,
          onTap: terminal || !idle
              ? null
              : () {
                  Feel.tick();
                  setState(() => _flow = _Flow.onHost);
                },
        ),
      // No sign-in the Host runs: what detection could tell.
      if (!account && !terminal && !agentTakesKeys(_id))
        ListPageRow(
          icon: accountOk ? AppIcons.success : AppIcons.info,
          iconColor: accountOk ? Theme.of(context).colorScheme.primary : null,
          title: switch (auth) {
            'ok' => l10n.agentApiKeyAccountSignedIn,
            'missing' => l10n.agentSignInMissing,
            _ => l10n.agentSignInUnknown,
          },
          subtitle: auth == 'missing' ? backend.hint ?? l10n.agentBackendLoginHint(label) : null,
          titleMaxLines: 2,
          subtitleMaxLines: 4,
        ),
    ];

    // Switching signs Codex and Kiro out first; paste-code sign-ins keep the
    // account they have until the new one is in.
    final switchable = accountOk && (view?.canLogin == true || command != null);
    return [
      ListPageCard(title: l10n.agentSignInMethods, children: methods),
      if (agentTakesKeys(_id)) FeatureNote(l10n.agentApiKeyNewChatsOnly),
      if (switchable) ...[
        gap,
        ListPageCard(
          children: [
            ListPageRow(
              icon: AppIcons.swap,
              title: l10n.agentSignInSwitchAccount,
              subtitle: view?.canLogin != true
                  ? l10n.agentSignInRunOnHost(command!)
                  : requiresLogoutToSwitch
                  ? l10n.agentSignInSwitchCodex
                  : l10n.agentSignInSwitchPaste,
              chevron: false,
              onTap: !idle
                  ? null
                  : view?.canLogin != true
                  ? () => setState(() => _flow = _Flow.onHost)
                  : requiresLogoutToSwitch
                  ? () => unawaited(
                      _switchAccount(label, provider: isKiro ? (kiroHasPortal ? 'portal' : 'device') : null),
                    )
                  : isPerch
                  ? () => unawaited(_start(provider: 'google'))
                  : () => unawaited(_start()),
            ),
          ],
        ),
      ],
      SmoothSize(
        duration: AppMotion.of(context, AppMotion.standard),
        curve: AppMotion.std,
        alignment: Alignment.topCenter,
        child: AnimatedSwitcher(
          duration: AppMotion.of(context, AppMotion.quick),
          layoutBuilder: (current, previous) =>
              Stack(alignment: Alignment.topCenter, children: [...previous, ?current]),
          child: KeyedSubtree(
            key: ValueKey(terminal ? _Flow.onHost : _flow),
            child: switch (terminal ? _Flow.onHost : _flow) {
              _Flow.none => const SizedBox(width: double.infinity),
              final flow => Padding(
                padding: const EdgeInsets.only(top: 16),
                child: ListPageCard(
                  children: [
                    Padding(
                      padding: const EdgeInsets.fromLTRB(16, 14, 16, 14),
                      child: _flowBody(context, flow, label, terminal: terminal, paste: paste, accountOk: accountOk),
                    ),
                  ],
                ),
              ),
            },
          ),
        ),
      ),
      if (widget.choose)
        Padding(
          padding: const EdgeInsets.only(top: 24),
          child: Center(
            child: TextButton(onPressed: _choose, child: Text(l10n.agentBackendUseAnyway)),
          ),
        ),
    ];
  }

  Widget _flowBody(
    BuildContext context,
    _Flow flow,
    String label, {
    required bool terminal,
    required bool paste,
    required bool accountOk,
  }) {
    final l10n = context.l10n;
    final theme = Theme.of(context);
    final scheme = theme.colorScheme;
    final colors = DshColors.of(context);
    final message = theme.textTheme.bodyMedium?.copyWith(color: scheme.onSurfaceVariant);
    Widget actions(List<Widget> children) => Padding(
      padding: const EdgeInsets.only(top: 14),
      child: Wrap(alignment: WrapAlignment.end, spacing: 8, children: children),
    );
    final cancel = TextButton(onPressed: () => unawaited(_cancel()), child: Text(l10n.commonCancel));
    final url = _job == null ? null : _loginPage(_job!);
    final copyLink = url == null
        ? null
        : TextButton(
            onPressed: () => unawaited(Clipboard.setData(ClipboardData(text: url.toString()))),
            child: Text(l10n.commonCopyLink),
          );
    return switch (flow) {
      _Flow.none => const SizedBox.shrink(),
      _Flow.starting => Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Row(
            children: [
              const AgentRowSpinner(),
              const SizedBox(width: 12),
              Expanded(child: Text(l10n.agentLoginStarting, style: message)),
            ],
          ),
          actions([cancel]),
        ],
      ),
      _Flow.waiting when _job!.input == 'code' => Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Row(
            children: [
              const AnimatedStatusDot(tone: StatusTone.busy, size: 7),
              const SizedBox(width: 10),
              Expanded(
                child: Text(
                  _id == 'acp:perch' || (_id == 'acp:kiro' && _job!.method == 'paste-code')
                      ? (ref.watch(activeConnectionProvider).value?.isLocal == true
                            ? l10n.agentProviderBrowserHint
                            : l10n.agentProviderPasteHint)
                      : l10n.agentSignInGooglePaste,
                  style: message,
                ),
              ),
            ],
          ),
          const SizedBox(height: 16),
          FormFieldBlock(
            label: _id == 'claude' || _id == 'acp:devin' ? l10n.agentSignInCode : l10n.agentSignInGoogleCode,
            error: _codeError,
            trailing: FormSmallButton(
              label: l10n.agentSignInGoogleReopen,
              onPressed: _submitting ? null : _openBrowser,
            ),
            child: TextField(
              controller: _code,
              enabled: !_submitting,
              style: AppType.monoSmall(),
              autocorrect: false,
              enableIMEPersonalizedLearning: false,
              keyboardType: TextInputType.url,
              textInputAction: TextInputAction.done,
              onChanged: (_) => setState(() => _codeError = null),
              onSubmitted: (_) => unawaited(_submit()),
              decoration: InputDecoration(
                hintText: switch (_id) {
                  'acp:agy' => '4/0A…',
                  'acp:perch' => 'http://127.0.0.1:…/callback?code=…',
                  'acp:kiro' => 'http://localhost:…/oauth/callback?code=…',
                  _ => null,
                },
                error: _codeError == null ? null : const SizedBox.shrink(),
              ),
            ),
          ),
          Padding(
            padding: const EdgeInsets.only(top: 14),
            child: Wrap(
              alignment: WrapAlignment.end,
              spacing: 8,
              children: [
                ?copyLink,
                cancel,
                FilledButton(
                  focusNode: _done,
                  onPressed: _submitting || _code.text.trim().isEmpty ? null : () => unawaited(_submit()),
                  child: _submitting
                      ? SizedBox.square(
                          dimension: 16,
                          child: CircularProgressIndicator(strokeWidth: 2, color: colors.textTertiary),
                        )
                      : Text(l10n.commonDone),
                ),
              ],
            ),
          ),
        ],
      ),
      _Flow.waiting => Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Row(
            children: [
              const AnimatedStatusDot(tone: StatusTone.busy, size: 7),
              const SizedBox(width: 10),
              Expanded(child: Text(l10n.agentLoginEnterCode, style: message)),
            ],
          ),
          const SizedBox(height: 18),
          Center(
            child: AgentCodePill(
              code: _job!.code!,
              copied: _copied,
              onTap: () {
                Feel.tick();
                _copyCode();
              },
            ),
          ),
          const SizedBox(height: 8),
          Text(
            _copied ? l10n.commonCopied : l10n.agentLoginTapToCopy,
            textAlign: TextAlign.center,
            style: theme.textTheme.labelSmall?.copyWith(color: _copied ? scheme.primary : colors.textTertiary),
          ),
          actions([
            ?copyLink,
            cancel,
            FilledButton.icon(
              onPressed: _openPage,
              icon: const Icon(AppIcons.openExternal, size: 18),
              label: Text(l10n.agentLoginOpenPage),
            ),
          ]),
        ],
      ),
      _Flow.onHost => Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Text(
            terminal
                ? l10n.agentSignInTerminalHint(label)
                : paste
                ? l10n.agentSignInTerminalRun
                : accountOk
                ? l10n.agentSignInSwitchOnHost
                : l10n.agentLoginOnHost(label),
            style: message,
          ),
          if (_command case final command?) ...[const SizedBox(height: 14), AgentCommandBox(command: command)],
        ],
      ),
      _Flow.signedIn => Row(
        children: [
          Icon(AppIcons.success, size: 20, color: scheme.primary),
          const SizedBox(width: 10),
          Expanded(
            child: Text(l10n.agentLoginSignedIn(label), style: message?.copyWith(color: scheme.onSurface)),
          ),
        ],
      ),
      _Flow.failed => Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Row(
            children: [
              Icon(AppIcons.error, size: 20, color: colors.danger),
              const SizedBox(width: 10),
              Expanded(
                child: Text(_problem!, style: message?.copyWith(color: scheme.onSurface)),
              ),
            ],
          ),
          if (_tail.isNotEmpty) _TailBlock(lines: _tail),
          actions([
            TextButton(onPressed: () => setState(() => _flow = _Flow.none), child: Text(l10n.commonClose)),
            if (_view?.canLogin == true)
              FilledButton(
                onPressed: () => unawaited(_start(provider: _provider)),
                child: Text(l10n.commonRetry),
              ),
          ]),
        ],
      ),
    };
  }
}

/// A row's quiet spinner, where its check or menu goes while it works.
class AgentRowSpinner extends StatelessWidget {
  const AgentRowSpinner({super.key});

  @override
  Widget build(BuildContext context) => SizedBox.square(
    dimension: 18,
    child: CircularProgressIndicator(strokeWidth: 2, color: DshColors.of(context).textTertiary),
  );
}

/// A failed sign-in's last lines from the Host, folded away under 「详细信息」.
class _TailBlock extends StatefulWidget {
  const _TailBlock({required this.lines});

  final List<String> lines;

  @override
  State<_TailBlock> createState() => _TailBlockState();
}

class _TailBlockState extends State<_TailBlock> {
  var _open = false;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final colors = DshColors.of(context);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Padding(
          padding: const EdgeInsets.only(top: 6, left: 30 - 6),
          child: TextButton.icon(
            style: TextButton.styleFrom(
              foregroundColor: colors.textTertiary,
              padding: const EdgeInsets.symmetric(horizontal: 6),
              minimumSize: const Size(0, 32),
              tapTargetSize: MaterialTapTargetSize.shrinkWrap,
              visualDensity: VisualDensity.compact,
              textStyle: theme.textTheme.bodySmall,
            ),
            iconAlignment: IconAlignment.end,
            onPressed: () => setState(() => _open = !_open),
            icon: AnimatedRotation(
              turns: _open ? 0.5 : 0,
              duration: AppMotion.of(context, AppMotion.collapse),
              curve: AppMotion.collapseCurve,
              child: const Icon(AppIcons.expand, size: 16),
            ),
            label: Text(context.l10n.agentSignInDetails),
          ),
        ),
        ExpandReveal(
          open: _open,
          child: Padding(
            padding: const EdgeInsets.only(top: 6),
            child: DecoratedBox(
              decoration: ShapeDecoration(
                color: theme.colorScheme.surfaceContainerHighest.withValues(alpha: 0.6),
                shape: AppShape.card,
              ),
              child: SizedBox(
                width: double.infinity,
                child: Padding(
                  padding: const EdgeInsets.fromLTRB(12, 10, 12, 10),
                  child: SelectableText(widget.lines.join('\n'), style: AppType.monoSmall(color: colors.textTertiary)),
                ),
              ),
            ),
          ),
        ),
      ],
    );
  }
}

/// The one-time code, large enough to read across to another screen.
class AgentCodePill extends StatelessWidget {
  const AgentCodePill({super.key, required this.code, required this.copied, required this.onTap});

  final String code;
  final bool copied;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return Material(
      color: scheme.surfaceContainerHighest.withValues(alpha: 0.6),
      shape: const StadiumBorder(),
      child: InkWell(
        customBorder: const StadiumBorder(),
        onTap: onTap,
        child: Padding(
          padding: const EdgeInsets.fromLTRB(24, 12, 18, 12),
          child: Row(
            mainAxisSize: MainAxisSize.min,
            children: [
              Flexible(
                child: FittedBox(
                  fit: BoxFit.scaleDown,
                  child: Text(
                    code,
                    style: AppType.mono(
                      size: 26,
                      weight: FontWeight.w600,
                      color: scheme.onSurface,
                      height: 1.2,
                    ).copyWith(letterSpacing: 2),
                  ),
                ),
              ),
              const SizedBox(width: 12),
              Icon(
                copied ? AppIcons.done : AppIcons.copy,
                size: 18,
                color: copied ? scheme.primary : DshColors.of(context).textTertiary,
              ),
            ],
          ),
        ),
      ),
    );
  }
}

/// A Host-side command in a copyable mono box.
class AgentCommandBox extends ConsumerWidget {
  const AgentCommandBox({super.key, required this.command});

  final String command;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final scheme = Theme.of(context).colorScheme;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.end,
      mainAxisSize: MainAxisSize.min,
      children: [
        Material(
          color: scheme.surfaceContainerHighest.withValues(alpha: 0.6),
          shape: AppShape.card,
          child: InkWell(
            customBorder: AppShape.card,
            onTap: () {
              Feel.tick();
              unawaited(Clipboard.setData(ClipboardData(text: command)));
              ScaffoldMessenger.maybeOf(context)?.showSnackBar(SnackBar(content: Text(context.l10n.commonCopied)));
            },
            child: Padding(
              padding: const EdgeInsets.fromLTRB(14, 12, 10, 12),
              child: Row(
                children: [
                  Expanded(child: SelectableText(command, style: AppType.monoSmall())),
                  const SizedBox(width: 8),
                  Icon(AppIcons.copy, size: 18, color: DshColors.of(context).textTertiary),
                ],
              ),
            ),
          ),
        ),
        // Typed into the terminal for them; Enter is theirs to press.
        FormSmallButton(
          label: context.l10n.terminalRunThere,
          onPressed: () async {
            final host = ref.read(activeConnectionProvider).value;
            await openTerminal(context, ref, command: command);
            if (context.mounted && ref.read(activeConnectionProvider).value == host) {
              ref.read(agentBackendsRefreshProvider.notifier).refresh();
            }
          },
        ),
      ],
    );
  }
}
