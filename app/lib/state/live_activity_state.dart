// Keeps the generic Live Update fed from ordinary chat alerts and running
// edges. No pet artwork or companion state is involved.

import 'dart:async';

import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../l10n/l10n.dart';
import '../notify/live_activity.dart';
import '../notify/notify_channel.dart';
import 'android_features.dart';
import 'appearance_state.dart';
import 'locale_state.dart';
import 'notify_state.dart';

export '../notify/live_activity.dart';
export 'notify_state.dart' show liveActivityProvider;

/// What `dsh/notify` is told: off with notifications or the Live Update switch,
/// otherwise the current generic chat status.
final livePushProvider = Provider<LivePush>((ref) {
  ref.watch(appLanguageProvider);
  final os = ref.watch(operatingSystemProvider);
  final enabled = ref.watch(notifyPrefsProvider.select((p) => p.enabled && p.live));
  final activity = enabled ? ref.watch(liveActivityProvider) : null;
  final target = activity?.target;
  final canStop = os == 'android' ? activity?.kind == LiveKind.running && target != null : null;
  final accentArgb = os == 'android' ? ref.watch(accentProvider).seed.toARGB32() : null;
  return LivePush(
    enabled: enabled,
    activity: activity,
    focusChip: activity?.focusChip,
    requestId: activity?.requestId,
    approveLabel: activity?.approveLabel,
    declineLabel: activity?.declineLabel,
    hasActiveRuns: activity?.hasActiveRuns ?? false,
    canStop: canStop,
    accentArgb: accentArgb,
    badgeCount: activity?.badgeCount,
    locale: AppLocale.current.languageCode,
  );
});

/// What iOS draws besides the [LivePush]: theme accents, locale and whether the
/// current running conversation can be stopped.
typedef IosLive = ({LivePush push, int tint, int tintDark, bool canStop, String locale});

final iosLiveProvider = Provider<IosLive>((ref) {
  ref.watch(appLanguageProvider);
  final push = ref.watch(livePushProvider);
  final accent = ref.watch(accentProvider);
  final target = push.activity?.target;
  final canStop = push.activity?.kind == LiveKind.running && target != null;
  return (
    push: push,
    tint: accent.seed.toARGB32(),
    tintDark: accent.seedDark.toARGB32(),
    canStop: canStop,
    locale: AppLocale.current.languageCode,
  );
});

/// Watch it to keep the Live Update fed in both native and web modes. Equal
/// pushes are not sent twice.
final liveActivityBridgeProvider = Provider<void>((ref) {
  final os = ref.read(operatingSystemProvider);
  if (os == 'ios') {
    final sender = _IosLiveSender(ref);
    ref.listen<IosLive>(iosLiveProvider, (previous, next) {
      if (previous != next) sender.send(next);
    }, fireImmediately: true);
    return;
  }
  if (os == 'ohos') {
    final channel = ref.read(notifyChannelProvider);
    ref.onDispose(() => unawaited(channel.live(const LivePush(enabled: false))));
  }
  ref.listen<LivePush>(livePushProvider, (previous, next) {
    if (previous == next) return;
    unawaited(ref.read(notifyChannelProvider).live(next));
  }, fireImmediately: true);
});

/// One push at a time, in order, so a slow channel cannot reorder status.
class _IosLiveSender {
  _IosLiveSender(this.ref);

  final Ref ref;
  Future<void> _tail = Future.value();

  void send(IosLive live) => _tail = _tail.then((_) => _send(live)).catchError((Object _) {});

  Future<void> _send(IosLive live) async {
    if (!ref.mounted) return;
    final push = live.push;
    final activity = push.activity;
    final l10n = appL10n;
    await ref.read(notifyChannelProvider).liveWith(push, {
      'tint': live.tint,
      'tintDark': live.tintDark,
      'canStop': live.canStop,
      'locale': live.locale,
      'hasActiveRuns': push.hasActiveRuns ?? activity?.hasActiveRuns ?? false,
      'requestId': ?activity?.requestId,
      'approveLabel': ?activity?.approveLabel,
      'declineLabel': ?activity?.declineLabel,
      'badgeCount': ?activity?.badgeCount,
      'labels': {'stop': l10n.liveStop, 'stale': l10n.liveStale},
    });
  }
}

/// What the phone offers; re-read with `ref.invalidate` when the app comes back.
final liveSystemStatusProvider = FutureProvider<LiveSystemStatus>(
  (ref) => ref.read(notifyChannelProvider).liveStatus(fresh: true),
);
