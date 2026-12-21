import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../desktop/platform.dart';
import '../../l10n/l10n.dart';
import '../../state/engine_settings_state.dart';
import '../../state/hosts_state.dart';
import '../../usage/usage_net.dart' show UsageBuild;
import '../../usage/usage_stats.dart';
import '../engine_settings/native_engine_fields.dart';
import '../engine_settings/namespace_copy.dart';
import '../engine_settings/schema_form.dart';
import '../phone/phone_control_screen.dart';
import '../share_code/profile_share_sheet.dart';
import '../share_hosted/hosted_links_page.dart';
import '../../share_hosted/hosted_links_state.dart';
import 'index/spots.dart';
import 'native_settings_page.dart';

/// Android's whole privacy page. State and writes stay with their existing
/// controllers; this only projects them into the shared native settings rows.
class NativePrivacyContent extends ConsumerStatefulWidget {
  const NativePrivacyContent({super.key});

  @override
  ConsumerState<NativePrivacyContent> createState() => _NativePrivacyContentState();
}

class _NativePrivacyContentState extends ConsumerState<NativePrivacyContent> {
  static const _logNamespace = 'session-log-deepseek';
  static SchemaFieldSpec get _logSpec =>
      SchemaFieldSpec(_logNamespace, const ['enabled'], copy: copyOf(_logNamespace, const ['enabled']));

  Future<void> _writes = Future.value();
  bool _usageNoticed = false;
  bool? _pendingUsage;

  void _markUsageNoticed() {
    if (_usageNoticed) return;
    _usageNoticed = true;
    unawaited(ref.read(usageStatsProvider.notifier).markNoticed());
  }

  Future<void> _setUsageEnabled(bool value) {
    final controller = ref.read(usageStatsProvider.notifier);
    setState(() => _pendingUsage = value);
    final write = _writes.then((_) => controller.setEnabled(value));
    _writes = write;
    return write.whenComplete(() {
      if (mounted && identical(_writes, write)) setState(() => _pendingUsage = null);
    });
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final engine = ref.watch(engineSettingsProvider).value;
    final usage = ref.watch(usageStatsProvider);
    final shared = SettingsIndex.entry(SettingsPageId.sharedLinks);
    final linkCount = ref.watch(hostedLinksProvider.select((s) => s.visible.length));
    final data = NativeSettingsData(l10n);
    final showUsage = !UsageBuild.blocked;
    return NativeSettingsPage(
      title: l10n.hubPrivacy,
      data: data,
      scope: (engine, usage.loaded, ref.watch(activeHostProvider)),
      observeRow: showUsage ? Spots.usageStats.id : null,
      onRowVisible: showUsage ? _markUsageNoticed : null,
      groups: [
        data.group('sharing', l10n.hubPrivacySharing, [
          data.link(
            shared.id,
            shared.title(l10n),
            () => Navigator.of(context).push(HostedLinksPage.route()),
            spot: shared,
            detail: linkCount == 0 ? null : '$linkCount',
          ),
          data.link(
            Spots.shareConfig.id,
            Spots.shareConfig.title(l10n),
            () => unawaited(showShareProfileSheet(context)),
            spot: Spots.shareConfig,
          ),
        ]),
        if (showUsage)
          data.group('usage', l10n.usageStatsSection, [
            data.toggle(Spots.usageStats, '', _pendingUsage ?? usage.enabled, usage.loaded ? _setUsageEnabled : null),
          ], footer: l10n.usageStatsAndroidFooter),
        if (!isDesktop)
          data.group('local-ocr', l10n.phoneLocalOcrTitle, [
            data.info(
              'local-ocr-disclosure',
              l10n.phoneLocalOcrTitle,
              '${l10n.phoneLocalOcrDisclosure}\n\n${l10n.phoneLocalOcrDetails}',
            ),
            data.link(
              'local-ocr-open',
              l10n.phoneControlTitle,
              () => unawaited(
                Navigator.of(context).push<void>(MaterialPageRoute<void>(builder: (_) => const PhoneControlScreen())),
              ),
              detail: l10n.phoneLocalOcrTitle,
            ),
          ]),
        if (engine != null && engine.served(_logNamespace))
          ...nativeEngineGroups(context, ref, data, engine, ref.read(engineSettingsProvider.notifier).edit(engine), [
            SchemaFormSection(title: l10n.engineGeneralData, fields: [_logSpec]),
          ]),
      ],
    );
  }
}
