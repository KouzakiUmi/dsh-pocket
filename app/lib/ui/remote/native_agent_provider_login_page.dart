// Android mirror of the per-service Agent sign-in flow. Dart keeps the channel,
// login job, polling, answers, clipboard, URL launching and every stale-result
// fence. Kotlin only renders translated rows under stable role ids; the answer
// stays in a Flutter dialog/controller and never enters the native model.
import 'dart:async';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:url_launcher/url_launcher.dart';

import '../../feel/feel.dart';
import '../../l10n/l10n.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../common/app_dialog.dart';
import '../common/masked_text_controller.dart';
import '../settings/native_settings_page.dart';
import '../theme/app_icons.dart';
import '../theme/theme.dart';

enum _Step { starting, waiting, done, failed }

/// The page generation, target, channel, login and displayed answer state a
/// callback belongs to. A -> B -> A is still two different generations.
typedef _LoginTicket = ({
  int generation,
  int attempt,
  HostRef? host,
  HostConnection? connection,
  DshClient? client,
  AgentChannel? channel,
  AgentBackendAuthView? job,
  String? loginId,
  String? asked,
  bool submitting,
  int answerRevision,
});

/// Android mirror of the private Flutter `_ProviderLoginPage`. All RPCs and
/// timers remain Dart-owned; sensitive input is edited only in a Flutter dialog.
class NativeAgentProviderLoginPage extends ConsumerStatefulWidget {
  const NativeAgentProviderLoginPage({super.key, required this.backendId, required this.provider, required this.type});

  final String backendId;
  final AgentAuthProvider provider;

  /// `oauth` or `api_key`.
  final String type;

  @override
  ConsumerState<NativeAgentProviderLoginPage> createState() => _NativeAgentProviderLoginPageState();
}

class _NativeAgentProviderLoginPageState extends ConsumerState<NativeAgentProviderLoginPage> {
  static const _pollEvery = Duration(seconds: 2);

  AgentChannel? _channel;
  HostConnection? _connection;
  DshClient? _client;
  HostRef? _host;
  var _step = _Step.starting;
  AgentBackendAuthView? _job;
  String? _problem;
  Timer? _timer;
  Timer? _copiedTimer;
  var _generation = 0;
  var _attempt = 0;

  final _answer = MaskedTextController();
  var _submitting = false;
  String? _answerError;
  var _answerRevision = 0;

  /// A new prompt starts with an empty answer (and its own masking mode).
  String? _asked;

  /// Each URL opens itself at most once during this flow, as on the Flutter page.
  String? _opened;
  var _copied = false;
  var _dialogOpen = false;

  String get _id => widget.backendId;
  bool get _key => widget.type == 'api_key';

  @override
  void initState() {
    super.initState();
    _bind(ref.read(activeHostProvider), ref.read(activeConnectionProvider).value);
    ref.listenManual(activeHostProvider, (_, _) => _targetChanged());
    ref.listenManual(activeConnectionProvider, (_, _) => _targetChanged());
  }

  @override
  void didUpdateWidget(NativeAgentProviderLoginPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.backendId != _id || oldWidget.provider.id != widget.provider.id || oldWidget.type != widget.type) {
      _targetChanged(force: true);
    }
  }

  void _targetChanged({bool force = false}) {
    if (!mounted) return;
    final host = ref.read(activeHostProvider);
    final connection = ref.read(activeConnectionProvider).value;
    if (!force && host == _host && identical(connection, _connection)) return;
    final generation = _generation + 1;
    final released = _retire();
    unawaited(
      released.then((_) {
        if (mounted && generation == _generation) _bind(host, connection);
      }),
    );
  }

  Future<void> _retire() async {
    _generation++;
    _attempt++;
    _timer?.cancel();
    _timer = null;
    _copiedTimer?.cancel();
    _copiedTimer = null;
    _copied = false;
    final loginId = _step == _Step.waiting ? _job?.loginId : null;
    _step = _Step.starting;
    _problem = null;
    _asked = null;
    _answer.clear();
    _answerError = null;
    _submitting = false;
    final old = _channel;
    _channel = null;
    _connection = null;
    _client = null;
    _host = null;
    _job = null;
    if (old != null) await _release(old, loginId);
  }

  void _bind(HostRef host, HostConnection? connection) {
    _host = host;
    _connection = connection;
    _client = connection?.client;
    _step = connection == null ? _Step.failed : _Step.starting;
    _job = null;
    _problem = null;
    if (connection == null) {
      _channel = null;
      return;
    }
    _channel = connection.client.openAgentChannel();
    unawaited(_start());
  }

  @override
  void dispose() {
    _generation++;
    _attempt++;
    _timer?.cancel();
    _copiedTimer?.cancel();
    _answer.dispose();
    final channel = _channel;
    final loginId = _step == _Step.waiting ? _job?.loginId : null;
    _channel = null;
    _connection = null;
    _client = null;
    _host = null;
    _job = null;
    if (channel != null) unawaited(_release(channel, loginId));
    super.dispose();
  }

  /// A sign-in left running would keep the Host refusing the next one.
  Future<void> _release(AgentChannel channel, String? loginId) async {
    try {
      if (loginId != null) await channel.cancelBackendLogin(_id, loginId);
    } on Object {
      // It had already ended or its connection was retired.
    } finally {
      try {
        await channel.dispose();
      } on Object {
        // Disposal of a retired channel must not surface in the next route.
      }
    }
  }

  bool get _current =>
      mounted &&
      _host == ref.read(activeHostProvider) &&
      identical(_connection, ref.read(activeConnectionProvider).value) &&
      identical(_client, ref.read(activeConnectionProvider).value?.client);

  _LoginTicket _ticket(AgentBackendAuthView? job) => (
    generation: _generation,
    attempt: _attempt,
    host: _host,
    connection: _connection,
    client: _client,
    channel: _channel,
    job: job,
    loginId: job?.loginId,
    asked: _asked,
    submitting: _submitting,
    answerRevision: _answerRevision,
  );

  bool _owns(_LoginTicket ticket) =>
      _current &&
      ticket.generation == _generation &&
      ticket.attempt == _attempt &&
      ticket.host == ref.read(activeHostProvider) &&
      identical(ticket.connection, ref.read(activeConnectionProvider).value) &&
      identical(ticket.client, ref.read(activeConnectionProvider).value?.client) &&
      identical(ticket.connection, _connection) &&
      identical(ticket.client, _client) &&
      identical(ticket.channel, _channel);

  bool _resultOwns(_LoginTicket ticket, AgentBackendAuthView? job) =>
      _owns(ticket) && identical(ticket.job, job) && ticket.loginId == job?.loginId && identical(job, _job);

  /// A dialog/answer belongs to the login and prompt, not to one poll's view
  /// object: a same-prompt poll may refresh the displayed message while it is open.
  bool _loginOwns(_LoginTicket ticket) =>
      _owns(ticket) &&
      _step == _Step.waiting &&
      ticket.loginId != null &&
      ticket.loginId == _job?.loginId &&
      ticket.asked == _asked;

  bool _rowOwns(_LoginTicket ticket) =>
      _resultOwns(ticket, ticket.job) &&
      ticket.submitting == _submitting &&
      ticket.answerRevision == _answerRevision &&
      !_dialogOpen &&
      ModalRoute.of(context)?.isCurrent == true;

  Future<void> _start() async {
    _attempt++;
    final ticket = _ticket(null);
    final channel = ticket.channel;
    if (channel == null || !_owns(ticket)) return;
    _timer?.cancel();
    _timer = null;
    setState(() {
      _step = _Step.starting;
      _problem = null;
      _job = null;
      _asked = null;
      _answer.clear();
      _answerError = null;
      _submitting = false;
      _answerRevision++;
    });
    try {
      _apply(ticket, await channel.loginBackend(_id, provider: widget.provider.id, type: widget.type));
    } on DshException catch (error) {
      _fail(ticket, error.message);
    }
  }

  void _fail(_LoginTicket ticket, String? message) {
    if (!_owns(ticket) || !identical(ticket.job, _job)) return;
    _timer?.cancel();
    _timer = null;
    setState(() {
      _step = _Step.failed;
      _problem = message;
      _submitting = false;
    });
  }

  void _apply(_LoginTicket ticket, AgentBackendAuthView job) {
    if (!_owns(ticket) || !identical(ticket.job, _job)) return;
    // A reply for an older login must not replace or finish its replacement.
    if (ticket.loginId != null && job.loginId != ticket.loginId) return;
    switch (job.state) {
      case 'done':
        _timer?.cancel();
        Feel.finished();
        setState(() {
          _job = job;
          _step = _Step.done;
          _submitting = false;
        });
        final done = _ticket(job);
        _timer = Timer(const Duration(milliseconds: 900), () {
          if (_resultOwns(done, job) && _step == _Step.done) Navigator.of(context).pop(true);
        });
      case 'failed':
        _fail(ticket, job.error ?? job.tail.lastOrNull);
      case 'cancelled':
        if (_owns(ticket)) Navigator.of(context).pop(false);
      default:
        final asked = job.prompt == null ? null : '${job.prompt!.type}\n${job.prompt!.message}';
        setState(() {
          _job = job;
          _step = _Step.waiting;
          if (asked != _asked) {
            _asked = asked;
            _answer.clear();
            _answerError = null;
            _answer.masked = job.prompt?.type == 'secret';
            _answerRevision++;
          }
        });
        final waiting = _ticket(job);
        final url = job.url;
        if (url != null && job.code == null && _opened != url) {
          _opened = url;
          _open(waiting, url);
        }
        if (!_owns(waiting) || waiting.loginId == null || _submitting) return;
        _timer?.cancel();
        _timer = Timer(_pollEvery, () => _poll(waiting));
    }
  }

  Future<void> _poll(_LoginTicket ticket) async {
    final loginId = ticket.loginId;
    final channel = ticket.channel;
    if (loginId == null || channel == null || !_resultOwns(ticket, ticket.job) || _submitting) return;
    try {
      _apply(ticket, await channel.backendAuthStatus(_id, loginId: loginId));
    } on DshRemoteException catch (error) {
      _fail(ticket, error.message);
    } on DshException {
      // The browser has the screen: ask again shortly, but never for a retired page.
      if (_resultOwns(ticket, ticket.job) && !_submitting) _timer = Timer(_pollEvery, () => _poll(ticket));
    }
  }

  Future<void> _submit(_LoginTicket ticket, String answer) async {
    final loginId = ticket.loginId;
    final channel = ticket.channel;
    if (loginId == null || channel == null || _submitting || !_loginOwns(ticket)) return;
    _timer?.cancel();
    _timer = null;
    FocusManager.instance.primaryFocus?.unfocus();
    setState(() {
      _submitting = true;
      _answerError = null;
    });
    try {
      final job = await channel.submitBackendLoginCode(_id, loginId, answer);
      if (!_loginOwns(ticket) || ticket.loginId != job.loginId) return;
      setState(() => _submitting = false);
      _apply(_ticket(_job), job);
    } on DshRemoteException catch (error) {
      if (!_loginOwns(ticket)) return;
      setState(() {
        _submitting = false;
        _answerError = error.message;
      });
      _timer = Timer(_pollEvery, () => _poll(_ticket(_job)));
    } on DshException catch (error) {
      // It may have gone through: the next poll tells.
      if (!_loginOwns(ticket)) return;
      setState(() {
        _submitting = false;
        _answerError = error.message;
      });
      _timer = Timer(_pollEvery, () => _poll(_ticket(_job)));
    }
  }

  Future<void> _open(_LoginTicket ticket, String url) async {
    if (!_resultOwns(ticket, ticket.job)) return;
    await launchUrl(Uri.parse(url), mode: LaunchMode.externalApplication).catchError((_) => false);
  }

  void _copyCode(_LoginTicket ticket) {
    final code = ticket.job?.code;
    if (code == null || !_resultOwns(ticket, ticket.job)) return;
    unawaited(Clipboard.setData(ClipboardData(text: code)));
    setState(() => _copied = true);
    _copiedTimer?.cancel();
    final copiedFor = _ticket(ticket.job);
    _copiedTimer = Timer(const Duration(milliseconds: 1500), () {
      if (!_resultOwns(copiedFor, copiedFor.job)) return;
      setState(() => _copied = false);
    });
  }

  Future<void> _copyLink(_LoginTicket ticket, String url) async {
    if (!_resultOwns(ticket, ticket.job)) return;
    await Clipboard.setData(ClipboardData(text: url));
  }

  Future<void> _paste(_LoginTicket ticket, VoidCallback refresh) async {
    if (!_loginOwns(ticket) || !_dialogOpen || _submitting) return;
    final text = (await Clipboard.getData(Clipboard.kTextPlain))?.text?.trim() ?? '';
    if (text.isEmpty || !_loginOwns(ticket) || !_dialogOpen || _submitting) return;
    _answer.value = TextEditingValue(
      text: text,
      selection: TextSelection.collapsed(offset: text.length),
    );
    setState(() {
      _answerError = null;
      _answerRevision++;
    });
    refresh();
  }

  Future<void> _edit(_LoginTicket ticket) async {
    if (!_rowOwns(ticket)) return;
    final prompt = ticket.job?.prompt;
    if (prompt == null || prompt.type == 'select') return;
    final l10n = context.l10n;
    final secret = prompt.type == 'secret';
    final initial = _answer.text;
    final initialMasked = _answer.masked;
    final initialError = _answerError;
    setState(() => _dialogOpen = true);
    try {
      final accepted = await showAppDialog<bool>(
        context: context,
        builder: (dialog) => StatefulBuilder(
          builder: (dialog, show) => AlertDialog(
            title: Text(secret && _key ? 'API Key' : prompt.message),
            content: SingleChildScrollView(
              child: Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  if (secret && _key && prompt.message.isNotEmpty) Text(prompt.message),
                  TextField(
                    controller: _answer,
                    enabled: !_submitting,
                    autofocus: true,
                    style: AppType.mono(size: 15, color: Theme.of(dialog).colorScheme.onSurface, height: 1.4),
                    autocorrect: false,
                    enableIMEPersonalizedLearning: false,
                    keyboardType: secret ? TextInputType.text : TextInputType.url,
                    textInputAction: TextInputAction.done,
                    onChanged: (_) => show(() {
                      _answerRevision++;
                      if (_answerError != null) _answerError = null;
                    }),
                    onSubmitted: (value) {
                      if (!_submitting && (prompt.type == 'text' || value.trim().isNotEmpty)) {
                        Navigator.pop(dialog, true);
                      }
                    },
                    decoration: InputDecoration(
                      hintText: prompt.placeholder,
                      error: _answerError == null ? null : const SizedBox.shrink(),
                      suffixIcon: secret
                          ? IconButton(
                              tooltip: _answer.masked ? l10n.engineFieldShow : l10n.commonHide,
                              icon: Icon(_answer.masked ? AppIcons.showSecret : AppIcons.hideSecret, size: 20),
                              onPressed: () => show(() => _answer.masked = !_answer.masked),
                            )
                          : null,
                    ),
                  ),
                  if (_answerError != null) ...[
                    const SizedBox(height: 8),
                    Text(_answerError!, style: TextStyle(color: Theme.of(dialog).colorScheme.error)),
                  ],
                  if (prompt.type != 'text') ...[
                    const SizedBox(height: 8),
                    Align(
                      alignment: Alignment.centerRight,
                      child: TextButton(
                        onPressed: _submitting ? null : () => unawaited(_paste(ticket, () => show(() {}))),
                        child: Text(l10n.commonPaste),
                      ),
                    ),
                  ],
                ],
              ),
            ),
            actions: [
              TextButton(onPressed: () => Navigator.pop(dialog), child: Text(l10n.commonCancel)),
              FilledButton(
                onPressed: _submitting || (prompt.type != 'text' && _answer.text.trim().isEmpty)
                    ? null
                    : () => Navigator.pop(dialog, true),
                child: Text(l10n.commonContinue),
              ),
            ],
          ),
        ),
      );
      if (accepted != true) {
        if (!_loginOwns(ticket)) return;
        _answer.value = TextEditingValue(
          text: initial,
          selection: TextSelection.collapsed(offset: initial.length),
        );
        _answer.masked = initialMasked;
        _answerError = initialError;
        _answerRevision++;
        return;
      }
      if (!_loginOwns(ticket) || _submitting) return;
      _dialogOpen = false;
      // The submitted snapshot keeps the login/prompt but captures the answer
      // revision and current view after any same-prompt poll.
      final submitted = _ticket(ticket.job);
      unawaited(_submit(submitted, _answer.text.trim()));
    } finally {
      if (mounted) setState(() => _dialogOpen = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final host = ref.watch(activeHostProvider);
    final connection = ref.watch(activeConnectionProvider).value;
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];
    final job = _job;
    final ticket = _ticket(job);
    VoidCallback? guarded(VoidCallback run) {
      final idle = !_submitting && !_dialogOpen;
      if (!idle) return null;
      return () {
        if (_rowOwns(ticket)) run();
      };
    }

    switch (_step) {
      case _Step.starting:
        groups.add(
          data.group('agent-provider-login-state', '', [
            {
              ...data.info('agent-provider-login-status', l10n.agentProviderStarting, l10n.commonInProgress),
              'icon': AppIcons.inProgress.codePoint,
              'semanticLabel': l10n.commonInProgress,
            },
          ]),
        );
      case _Step.done:
        groups.add(
          data.group('agent-provider-login-state', '', [
            {
              ...data.info('agent-provider-login-status', l10n.agentProviderDone(widget.provider.name), ''),
              'icon': AppIcons.success.codePoint,
              'tint': Theme.of(context).colorScheme.primary.toARGB32(),
            },
          ]),
        );
      case _Step.failed:
        final retry = _channel == null
            ? null
            : () {
                if (_owns(ticket) && _step == _Step.failed) unawaited(_start());
              };
        groups.add(
          data.group('agent-provider-login-state', '', [
            {
              ...data.info('agent-provider-login-status', l10n.agentProviderFailed, ''),
              'icon': AppIcons.error.codePoint,
              'tint': DshColors.of(context).danger.toARGB32(),
            },
            if (_problem case final problem? when problem.isNotEmpty)
              data.info('agent-provider-login-problem', problem, ''),
            data.link('agent-provider-login-close', l10n.commonClose, () {
              if (_owns(ticket) && _step == _Step.failed) Navigator.of(context).pop(false);
            }),
            data.link('agent-provider-login-retry', l10n.commonRetry, retry),
          ]),
        );
      case _Step.waiting:
        final prompt = job?.prompt;
        final url = job?.url;
        final code = job?.code;
        final rows = <NativeRow>[];
        if (code != null) {
          rows.add(data.info('agent-provider-login-hint', l10n.agentProviderDeviceHint, ''));
          rows.add(data.info('agent-provider-login-code', code, _copied ? l10n.commonCopied : '', mono: true));
          rows.add(data.link('agent-provider-login-copy-code', l10n.commonCopy, guarded(() => _copyCode(ticket))));
        } else if (url != null && prompt?.type != 'select') {
          rows.add(
            data.info(
              'agent-provider-login-hint',
              prompt?.type == 'code' ? l10n.agentProviderPasteHint : l10n.agentProviderBrowserHint,
              '',
            ),
          );
        } else if (prompt == null) {
          rows.add(
            data.info('agent-provider-login-hint', job?.message ?? l10n.agentProviderWorking, l10n.commonInProgress),
          );
        }
        if (job?.message case final message?
            when message.isNotEmpty && code == null && (url != null || prompt != null)) {
          rows.add(data.info('agent-provider-login-message', message, ''));
        }
        if (prompt != null && prompt.type == 'select') {
          if (prompt.message.isNotEmpty) rows.add(data.info('agent-provider-login-prompt-message', prompt.message, ''));
          for (final (index, option) in prompt.options.indexed) {
            rows.add(
              data.link(
                'agent-provider-login-option-$index',
                option.label,
                guarded(() => unawaited(_submit(ticket, option.id))),
                detail: option.description,
              ),
            );
          }
        } else if (prompt != null) {
          final secret = prompt.type == 'secret';
          final fieldTitle = secret && _key ? 'API Key' : prompt.message;
          final detail = [
            if (_answer.text.isNotEmpty) '••••' else ?prompt.placeholder,
            if (secret && _key && prompt.message.isNotEmpty) prompt.message,
            ?_answerError,
          ].join('\n');
          final field = data.link(
            'agent-provider-login-prompt',
            fieldTitle,
            _submitting ? null : () => unawaited(_edit(ticket)),
            detail: detail,
          );
          field['mono'] = true;
          field['icon'] = secret ? AppIcons.showSecret.codePoint : AppIcons.code.codePoint;
          if (_answerError != null) field['detailColor'] = Theme.of(context).colorScheme.error.toARGB32();
          rows.add(field);
          if (_answerError != null) rows.add(data.info('agent-provider-login-error', _answerError!, ''));
        }
        if (url != null && Uri.tryParse(url)?.scheme == 'https') {
          rows.add(
            data.link(
              'agent-provider-login-copy-link',
              l10n.commonCopyLink,
              guarded(() => unawaited(_copyLink(ticket, url))),
            ),
          );
        }
        if (url != null) {
          rows.add(
            data.link('agent-provider-login-open', l10n.agentProviderOpen, () {
              if (!_resultOwns(ticket, ticket.job)) return;
              if (code != null) _copyCode(ticket);
              unawaited(_open(ticket, url));
            }),
          );
        }
        if (prompt != null && prompt.type != 'select') {
          final disabled = _submitting || (prompt.type != 'text' && _answer.text.trim().isEmpty);
          rows.add(
            data.link(
              'agent-provider-login-continue',
              l10n.commonContinue,
              disabled ? null : () => unawaited(_submit(ticket, _answer.text.trim())),
              detail: _submitting ? l10n.commonInProgress : null,
            ),
          );
        }
        groups.add(data.group('agent-provider-login-state', '', rows));
    }
    if (_key && _step != _Step.done) {
      groups.add(
        data.group('agent-provider-login-note-group', '', [
          data.info('agent-provider-login-note', l10n.agentApiKeyStaysOnHost, ''),
        ]),
      );
    }
    return NativeSettingsPage(
      title: l10n.agentProviderLoginTitle(widget.provider.name),
      subtitle: _key ? 'API Key' : (widget.provider.signIn ?? l10n.agentProvidersViaAccount),
      data: data,
      groups: groups,
      scope: (
        host,
        connection,
        ticket.generation,
        _step,
        job,
        _asked,
        _answerRevision,
        _answer.text.isEmpty,
        _answer.masked,
        _submitting,
        _dialogOpen,
        _answerError,
        _copied,
      ),
      targetRow: _answerError == null ? null : 'agent-provider-login-prompt',
      onCancel: () {
        final route = ModalRoute.of(context);
        if (route?.isCurrent == true && route!.isActive) {
          Navigator.of(context).pop(false);
        } else {
          Navigator.of(context).maybePop();
        }
      },
    );
  }
}
