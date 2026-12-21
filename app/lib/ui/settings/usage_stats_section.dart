// 设置 › 隐私与分享 › 改进 DSH Go: the switch for anonymous usage statistics
// (lib/usage/usage_stats.dart) and, under it, what goes out.

import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../l10n/l10n.dart';
import '../../state/android_features.dart';
import '../../usage/usage_stats.dart';
import '../common/native_panel_host.dart';
import 'index/spot_anchor.dart';
import 'native_usage_stats.dart';
import 'settings_widgets.dart';

class UsageStatsSection extends ConsumerStatefulWidget {
  const UsageStatsSection({super.key});

  @override
  ConsumerState<UsageStatsSection> createState() => _UsageStatsSectionState();
}

class _UsageStatsSectionState extends ConsumerState<UsageStatsSection> {
  int _viewEpoch = 1;
  int _retryGeneration = 0;
  int _lastActionSeq = 0;
  int _ackSeq = 0;
  double? _switchCenter;
  bool _routeCurrent = true;
  bool _checkScheduled = false;
  bool _noticed = false;
  bool _isAndroid = false;
  ScrollPosition? _scrollPosition;
  Future<void> _writeQueue = Future.value();

  @override
  void initState() {
    super.initState();
    _isAndroid = ref.read(operatingSystemProvider) == 'android';
    if (!_isAndroid) {
      // Non-Android: the Flutter switch and its sentence on screen count as being told.
      _markNoticedOnce();
    }
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    if (_isAndroid && !_noticed) {
      // The host ignores messages while covered. Ask the panel to report
      // visibility again on return, even when the settings did not change.
      final current = ModalRoute.isCurrentOf(context) != false;
      if (!_routeCurrent && current) _viewEpoch++;
      if (!current) _switchCenter = null;
      _routeCurrent = current;
    }
    _syncScrollListener();
  }

  void _syncScrollListener() {
    final next = (_isAndroid && !_noticed) ? Scrollable.maybeOf(context)?.position : null;
    if (identical(_scrollPosition, next)) return;
    _scrollPosition?.removeListener(_checkAfterScroll);
    _scrollPosition = next;
    _scrollPosition?.addListener(_checkAfterScroll);
  }

  void _detachScrollListener() {
    _scrollPosition?.removeListener(_checkAfterScroll);
    _scrollPosition = null;
  }

  void _checkAfterScroll() {
    // A scroll notification can precede layout of the new viewport.
    if (_checkScheduled || _noticed || _switchCenter == null) return;
    _checkScheduled = true;
    WidgetsBinding.instance.addPostFrameCallback((_) {
      _checkScheduled = false;
      if (mounted) _maybeMarkNoticed();
    });
    WidgetsBinding.instance.ensureVisualUpdate();
  }

  void _maybeMarkNoticed() {
    final center = _switchCenter;
    if (_noticed || center == null || !_routeCurrent || !_isAndroid) return;
    final box = context.findRenderObject();
    if (box is! RenderBox || !box.attached || !box.hasSize || box.size.isEmpty || center >= box.size.height) return;
    final viewport = Scrollable.maybeOf(context)?.context.findRenderObject();
    if (viewport is RenderBox) {
      if (!viewport.hasSize) return;
      final point = box.localToGlobal(Offset(box.size.width / 2, center), ancestor: viewport);
      if (!viewport.size.contains(point)) return;
    }
    _detachScrollListener();
    _markNoticedOnce();
  }

  void _markNoticedOnce() {
    if (_noticed) return;
    _noticed = true;
    unawaited(ref.read(usageStatsProvider.notifier).markNoticed());
  }

  void _handleRetry() {
    if (!mounted) return;
    setState(() {
      _retryGeneration++;
      _viewEpoch++;
      _lastActionSeq = 0;
      _ackSeq = 0;
      _switchCenter = null;
    });
  }

  Future<void> _handleNativeAction(MethodCall call) {
    switch (call.method) {
      case 'visible':
        final args = call.arguments;
        if (args is! Map || args['viewEpoch'] != _viewEpoch) return Future.value();
        final center = args['center'];
        if (center is! num || !center.isFinite || center <= 0) return Future.value();
        _switchCenter = center.toDouble();
        _checkAfterScroll();
        return Future.value();
      case 'setEnabled':
        final parsed = parseNativeUsageStatsSetEnabled(call);
        if (parsed == null) {
          throw ArgumentError('Unexpected usage stats command ${call.method}: ${call.arguments}');
        }
        if (parsed.seq <= _lastActionSeq) return Future.value();
        _lastActionSeq = parsed.seq;
        final generation = _retryGeneration;
        if (!ref.read(usageStatsProvider).loaded) {
          if (mounted) setState(() => _ackSeq = parsed.seq);
          return Future.value();
        }
        final notifier = ref.read(usageStatsProvider.notifier);
        return _writeQueue = _writeQueue.then((_) async {
          try {
            await notifier.setEnabled(parsed.enabled);
          } catch (_) {
            // Still acknowledge the latest seq so native snaps back to provider truth.
          } finally {
            if (mounted && generation == _retryGeneration && parsed.seq == _lastActionSeq) {
              setState(() => _ackSeq = parsed.seq);
            }
          }
        });
      default:
        throw ArgumentError('Unexpected usage stats command ${call.method}');
    }
  }

  @override
  void dispose() {
    _detachScrollListener();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final usage = ref.watch(usageStatsProvider);
    // Its report isn't in a shape the server takes yet: every day would be dropped.
    final os = ref.watch(operatingSystemProvider);
    final isAndroid = os == 'android';
    if (_isAndroid != isAndroid) {
      _isAndroid = isAndroid;
      if (!isAndroid && !_noticed) {
        WidgetsBinding.instance.addPostFrameCallback((_) {
          if (mounted && !_isAndroid) _markNoticedOnce();
        });
      }
      _syncScrollListener();
    }
    if (isAndroid) {
      return anchorSpot(
        Spots.usageStats,
        NativePanelHost(
          viewType: nativeUsageStatsViewType,
          initialHeight: nativeUsageStatsInitialHeight,
          autoResize: true,
          errorKey: nativeUsageStatsErrorKey,
          retryKey: nativeUsageStatsRetryKey,
          errorTitle: l10n.usageStatsSection,
          errorMessage: l10n.commonFailedTryAgain,
          onRetry: _handleRetry,
          onFailure: () => _switchCenter = null,
          model: nativeUsageStatsModel(
            context,
            viewEpoch: _viewEpoch,
            ackSeq: _ackSeq,
            enabled: usage.enabled,
            interactive: usage.loaded,
          ),
          onAction: _handleNativeAction,
        ),
      );
    }
    final ohos = os == 'ohos';
    return SettingsSection(
      title: l10n.usageStatsSection,
      footer: Text(ohos ? l10n.harmonyUsageNotSent : l10n.usageStatsFooter),
      children: [
        SettingsSwitchTile(
          spot: Spots.usageStats,
          value: usage.enabled && !ohos,
          onChanged: ohos ? null : (on) => unawaited(ref.read(usageStatsProvider.notifier).setEnabled(on)),
        ),
      ],
    );
  }
}
