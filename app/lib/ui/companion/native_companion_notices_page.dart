import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../companion/companion_notice_channel.dart';
import '../../l10n/l10n.dart';
import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import '../common/app_sheet.dart';
import '../common/brief_notice.dart';
import '../common/native_action_panel.dart';
import '../settings/native_settings_page.dart';
import '../theme/app_icons.dart';
import 'companion_notices_layout.dart';

/// Android mirror of [CompanionNoticesPage]. The listener still owns consent,
/// levels and recent apps; Kotlin only renders translated display fields and
/// returns positional row/panel actions.
class NativeCompanionNoticesPage extends ConsumerStatefulWidget {
  const NativeCompanionNoticesPage({super.key});

  @override
  ConsumerState<NativeCompanionNoticesPage> createState() => _NativeCompanionNoticesPageState();
}

class _NativeCompanionNoticesPageState extends ConsumerState<NativeCompanionNoticesPage> {
  late final CompanionNotices _notices = ref.read(companionNoticesProvider);
  late final AppLifecycleListener _lifecycle;
  StreamSubscription<int>? _signals;
  CompanionNoticeStatus? _status;
  List<CompanionNoticeApp> _apps = const [];
  bool _loading = false, _again = false, _busy = false, _failed = false;
  int _generation = 0;

  @override
  void initState() {
    super.initState();
    _lifecycle = AppLifecycleListener(onResume: () => unawaited(_load()));
    _signals = _notices.signals.listen((_) => unawaited(_load()));
    unawaited(_load());
  }

  @override
  void dispose() {
    _lifecycle.dispose();
    unawaited(_signals?.cancel());
    super.dispose();
  }

  /// One read at a time; a signal arriving meanwhile reads once more after it.
  Future<void> _load() async {
    if (_loading) {
      _again = true;
      return;
    }
    _loading = true;
    try {
      do {
        _again = false;
        final status = await _notices.status();
        final apps = await _notices.recentApps();
        if (!mounted) return;
        setState(() {
          _status = status;
          _apps = apps;
          _failed = false;
          _generation++;
        });
      } while (_again && mounted);
    } on Object {
      if (mounted && _status == null) {
        setState(() {
          _failed = true;
          _generation++;
        });
      }
    } finally {
      _loading = false;
    }
  }

  bool _current(int generation, HostRef host, Object? connection) =>
      mounted &&
      generation == _generation &&
      ref.read(activeHostProvider) == host &&
      identical(ref.read(activeConnectionProvider).value, connection);

  Future<void> _change(Future<CompanionNoticeStatus> Function() change) async {
    if (_busy) return;
    final host = ref.read(activeHostProvider);
    final connection = ref.read(activeConnectionProvider).value;
    setState(() {
      _busy = true;
      _generation++;
    });
    final generation = _generation;
    try {
      final status = await change();
      if (_current(generation, host, connection)) setState(() => _status = status);
    } on Object {
      if (_current(generation, host, connection)) showBriefNotice(context, context.l10n.companionNoticesFailed);
    } finally {
      if (mounted) {
        setState(() {
          _busy = false;
          if (generation == _generation) _generation++;
        });
      }
    }
    await _load();
  }

  static List<(CompanionNoticeLevel, String, String)> _levels(L10n l10n) => [
    (CompanionNoticeLevel.off, l10n.companionNoticeLevelOff, l10n.companionNoticeLevelOffHint),
    (CompanionNoticeLevel.glance, l10n.companionNoticeLevelGlance, l10n.companionNoticeLevelGlanceHint),
    (CompanionNoticeLevel.remember, l10n.companionNoticeLevelRemember, l10n.companionNoticeLevelRememberHint),
  ];

  void _chooseLevel(int generation, HostRef host, Object? connection, String pkg, String name) {
    final chosen = _status?.level(pkg) ?? CompanionNoticeLevel.off;
    unawaited(
      showAppSheet<void>(
        context,
        builder: (sheet) {
          final l10n = sheet.l10n;
          bool current() => _current(generation, host, connection) && ModalRoute.of(sheet)?.isCurrent == true;
          return NativeActionPanel(
            title: name,
            scope: (generation, host, connection, pkg, chosen),
            groups: [
              PanelActionGroup([
                for (final (level, title, hint) in _levels(l10n))
                  PanelAction(
                    title,
                    () {
                      if (!current()) return;
                      Navigator.of(sheet).pop();
                      if (level != chosen) unawaited(_change(() => _notices.setLevel(pkg, level)));
                    },
                    hint: hint,
                    icon: level == chosen ? AppIcons.selected : null,
                    selected: level == chosen,
                  ),
              ]),
            ],
          );
        },
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final host = ref.watch(activeHostProvider);
    final connection = ref.watch(activeConnectionProvider).value;
    final status = _status;
    final data = NativeSettingsData(l10n);
    final groups = <NativeRow>[];
    final generation = _generation;
    bool current() => _current(generation, host, connection);

    if (status == null) {
      groups.add(
        data.group('state', '', [
          if (_failed)
            data.link('retry', l10n.commonRetry, () {
              if (current()) unawaited(_load());
            }, detail: l10n.companionNoticesFailed)
          else
            data.info('loading', l10n.stateLoading, ''),
        ]),
      );
    } else {
      final needsGrant = status.enabled && !status.granted;
      groups.add(
        data.group(
          'overview',
          '',
          [
            data.switchRow(
              'notices-switch',
              l10n.companionNotices,
              needsGrant ? l10n.companionNoticesNeedsAccess : l10n.companionNoticesHint,
              status.enabled,
              _busy || !current()
                  ? null
                  : (on) async {
                      if (current()) await _change(() => _notices.setEnabled(on));
                    },
            ),
            if (needsGrant)
              data.link(
                'notices-allow',
                l10n.companionNoticesAllow,
                _busy || !current()
                    ? null
                    : () {
                        if (current()) unawaited(_change(() => _notices.setEnabled(true)));
                      },
              ),
          ],
          footer: status.enabled && status.granted && (status.received > 0 || status.said > 0)
              ? l10n.companionNoticesToday(status.received, status.said)
              : null,
        ),
      );

      final apps = orderedCompanionNoticeApps(status, _apps);
      final levels = {for (final (level, title, _) in _levels(l10n)) level: title};
      groups.add(
        data.group('apps', l10n.companionNoticesApps, [
          if (apps.isEmpty)
            data.info('apps-empty', l10n.companionNoticesAppsEmpty, '')
          else
            for (final (i, app) in apps.indexed)
              {
                ...data.link(
                  'notice-app-$i',
                  app.name,
                  _busy || !current()
                      ? null
                      : () {
                          if (current()) _chooseLevel(generation, host, connection, app.pkg, app.name);
                        },
                  detail:
                      '${app.count > 0 ? l10n.companionNoticesAppCount(app.count) : l10n.companionNoticesQuiet} · ${levels[status.level(app.pkg)]!}',
                ),
                'icon': AppIcons.notifications.codePoint,
              },
        ], footer: l10n.companionNoticesFooter),
      );
    }

    return NativeSettingsPage(
      title: l10n.companionNotices,
      data: data,
      scope: (host, connection, status, _apps, _busy, _failed),
      groups: groups,
      onCancel: () => Navigator.of(context).maybePop(),
    );
  }
}
