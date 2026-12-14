import 'dart:convert';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../diagnostics/redact.dart';
import '../../../l10n/l10n.dart';
import '../../../state/action_cards.dart';
import '../../../state/hosts_state.dart' show HostKind;
import '../../../state/read_list_identity.dart';

String? actionCardFenceSummary(String source) {
  if (source.length > 32768) return null;
  try {
    final data = jsonDecode(source);
    if (data is! Map || data['details'] is! Map || data['action'] is! String) return null;
    final title = data['title'], brief = data['brief'];
    return title is String && title.trim().isNotEmpty && brief is String && brief.trim().isNotEmpty
        ? '$title\n$brief'
        : null;
  } on FormatException {
    return null;
  }
}

/// Only one control area per assistant message. Fences in model text do not authorize a button.
class HostActionCard extends ConsumerWidget {
  const HostActionCard({super.key, required this.sessionId, required this.cardId});
  final String sessionId, cardId;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final client = ref.watch(readListLiveConnectionProvider)?.client;
    if (client == null) return const SizedBox.shrink();
    final key = (client, sessionId);
    final snapshot = ref.watch(actionCardViewsProvider(key));
    if (snapshot.hasError) {
      return TextButton.icon(
        onPressed: () => ref.invalidate(actionCardViewsProvider(key)),
        icon: const Icon(Icons.refresh),
        label: Text(context.l10n.hostCardReadFailed),
      );
    }
    final view = snapshot.value;
    final proposal = hostCardEntry(view?['proposals'], cardId);
    if (proposal == null) return const SizedBox.shrink();
    final decision = hostCardEntry(view?['decisions'], cardId);
    return _Control(key: ValueKey((key, cardId)), owner: key, id: cardId, proposal: proposal, decision: decision);
  }
}

class _Control extends ConsumerStatefulWidget {
  const _Control({super.key, required this.owner, required this.id, required this.proposal, required this.decision});
  final CardSession owner;
  final String id;
  final Map<String, Object?> proposal;
  final Map<String, Object?>? decision;
  @override
  ConsumerState<_Control> createState() => _ControlState();
}

class _ControlState extends ConsumerState<_Control> {
  bool busy = false;
  String? response;
  String? responsePhase;
  Map<String, Object?>? receipt;
  String? failure;

  @override
  void didUpdateWidget(_Control old) {
    super.didUpdateWidget(old);
    if (old.decision?['phase'] != widget.decision?['phase']) {
      response = responsePhase = failure = null;
      receipt = null;
    }
  }

  Future<void> act(String verb, [Map<String, Object?>? payload]) async {
    final client = widget.owner.$1;
    if (busy || !identical(ref.read(readListLiveConnectionProvider)?.client, client)) return;
    setState(() {
      busy = true;
      failure = null;
      response = null;
    });
    try {
      final value = await client.rpc.call('actionCards/act', {
        'agentId': widget.owner.$2,
        'cardId': widget.id,
        'verb': verb,
        'payload': ?payload,
      });
      if (!mounted) return;
      final reply = value is Map ? value : const {};
      final decision = reply['decision'];
      final validReceipt =
          decision is Map<String, Object?> &&
          decision['cardId'] == widget.id &&
          decision['action'] == widget.proposal['action'] &&
          decision['phase'] is String;
      setState(() {
        responsePhase = widget.decision?['phase'] as String?;
        switch (reply['status']) {
          case 'settled' when validReceipt:
            receipt = decision;
            response = 'settled';
          case 'refused':
            response = 'refused';
            failure = reply['reason'] as String?;
          case 'accepted':
            response = 'accepted';
          default:
            response = 'unconfirmed';
            if (reply['reason'] case final String reason) failure = reason;
        }
      });
    } on Object catch (error) {
      if (mounted) {
        setState(() {
          final rejected = error is DshRemoteException &&
              const {'PERMISSION_DENIED', 'METHOD_NOT_ALLOWED', 'INVALID_MESSAGE'}.contains(error.code);
          response = rejected ? 'refused' : 'unconfirmed';
          if (error is DshRemoteException) failure = redactDiagnostics(error.message);
        });
      }
    } finally {
      if (mounted) {
        setState(() => busy = false);
        ref.invalidate(actionCardViewsProvider(widget.owner));
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    final l = context.l10n, kind = widget.proposal['action'];
    final decision = receipt ?? widget.decision;
    final phase = decision?['phase'];
    final data = decision?['data'], details = widget.proposal['details'];
    final slot = details is Map ? details['slot'] : null;
    final target = details is Map ? details['name'] : null;
    final builds = data is Map ? data['pendingBuilds'] : null;
    final names = builds is List ? builds.whereType<String>().toList() : const <String>[];
    final pending = response == 'accepted' && responsePhase == phase || response == 'unconfirmed';
    final supported = widget.owner.$1.supportsEndpoint('actionCards/act');
    final relay = ref.watch(readListLiveConnectionProvider)?.kind == HostKind.relay;
    final hostOnly = relay && (kind != 'enable_official_plugin' || (phase == 'failed' && names.isNotEmpty));
    final can = supported && !pending && !busy;
    Widget button(String label, String verb, [Map<String, Object?>? payload]) =>
        TextButton(
          onPressed: can && (!hostOnly || (kind == 'enable_official_plugin' && verb == 'dismiss'))
              ? () => act(verb, payload)
              : null,
          child: Text(label),
        );
    final open = phase == null || const {'failed', 'unconfirmed', 'cancelled', 'interrupted'}.contains(phase);
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(12),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(switch (phase) {
              null => l.hostCardProposed,
              'enabled' || 'already-enabled' => l.hostCardEnabled,
              'installed' || 'kept' => l.hostCardInstalled,
              'dismissed' => l.hostCardDismissed,
              'removed' => l.hostCardRemoved,
              'failed' => l.commonFailed,
              'creating' => l.hostCardCreating,
              'installing' => l.hostCardInstalling,
              'interrupted' || 'cancelled' => l.hostCardInterrupted,
              'unconfirmed' => l.hostCardUnconfirmed,
              _ => phase.toString(),
            }),
            if (target is String) Text(target),
            if (slot is String)
              Text(switch (slot) {
                'page' => l.hostCardPage,
                'sidebar-left' => l.hostCardLeft,
                'sidebar-right' => l.hostCardRight,
                _ => slot,
              }),
            if (names.isNotEmpty) Text(l.hostCardBuilds(names.join(', '))),
            if (data is Map && data['errorCode'] is String) Text(redactDiagnostics(data['errorCode'] as String)),
            if (response == 'accepted') Text(l.hostCardAccepted),
            if (response == 'unconfirmed') Text(l.hostCardUnconfirmed),
            if (response == 'refused') Text(l.hostCardRefused),
            if (failure case final String reason) Text(redactDiagnostics(reason)),
            if ((open || phase == 'creating') && (!supported || hostOnly))
              Text(supported ? l.hostCardLocalOnly : l.hostCardRemoteUnsupported),
            if (busy) const LinearProgressIndicator(),
            Wrap(
              children: [
                if (open && kind == 'enable_official_plugin' && target is String)
                  if (phase == 'failed' && names.isNotEmpty)
                    button(l.hostCardApproveBuild, 'approve')
                  else
                    button(l.commonEnable, 'enable'),
                if (open &&
                    kind == 'create_personalized_page' &&
                    const {'page', 'sidebar-left', 'sidebar-right'}.contains(slot))
                  button(l.hostCardCreate, 'create', {'slot': slot}),
                if (kind == 'create_personalized_page' && phase == 'creating') button(l.commonCancel, 'cancel'),
                if (open) button(l.hostCardDismiss, 'dismiss'),
              ],
            ),
          ],
        ),
      ),
    );
  }
}
