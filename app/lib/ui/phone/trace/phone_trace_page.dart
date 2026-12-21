import 'dart:async';
import 'dart:io';

import 'package:flutter/foundation.dart' show visibleForTesting;
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:path_provider/path_provider.dart';

import '../../../l10n/l10n.dart';
import '../../../phone/trace/phone_trace.dart';
import '../../../phone/trace/phone_trace_channel.dart';
import '../../../state/android_features.dart';
import '../../../state/artifacts.dart';
import '../../../state/connection_state.dart';
import '../../../state/phone_operator_state.dart';
import '../../common/brief_notice.dart';
import '../../common/list_page_row.dart';
import '../../common/native_panel_host.dart';
import '../../shell/page_frame.dart';
import '../../theme/app_icons.dart';
import '../native_phone_records.dart';

/// Builds the fixed `NativePhoneRecords` payload for [PhoneTracePage].
@visibleForTesting
Map<String, Object> phoneTraceRecordsModel({
  required BuildContext context,
  required List<PhoneTraceEntry> entries,
  required int revision,
  required String status,
  String? exportingTraceId,
}) {
  final l10n = context.l10n;
  final tone = Theme.of(context).colorScheme.onSurfaceVariant.toARGB32();
  final visible = entries.take(nativePhoneRecordsMaxRows).toList(growable: false);
  final busy = exportingTraceId == null ? -1 : visible.indexWhere((e) => e.traceId == exportingTraceId);
  return nativePhoneRecordsModel(
    context: context,
    mode: 'traces',
    revision: revision,
    status: status,
    empty: l10n.phoneActionLogEmpty,
    failed: l10n.commonFailedTryAgain,
    retry: l10n.commonRetry,
    copy: l10n.commonCopy,
    save: l10n.phoneDiagnosticsSave,
    busy: busy,
    rows: [
      for (final entry in visible)
        {
          'title': '${l10n.botsTaskId}: ${entry.taskId ?? '—'}',
          'detail': '${entry.callCount} · ${entry.elapsedMs == null ? '—' : '${entry.elapsedMs} ms'}',
          'decision': '',
          'tone': tone,
        },
    ],
  );
}

/// A deliberately small developer view of the bounded local task records.
class PhoneTracePage extends ConsumerStatefulWidget {
  const PhoneTracePage({super.key});

  @override
  ConsumerState<PhoneTracePage> createState() => _PhoneTracePageState();
}

class _PhoneTracePageState extends ConsumerState<PhoneTracePage> {
  static const _channel = PhoneTraceChannel();
  late Future<List<PhoneTraceEntry>> _entriesFuture;
  List<PhoneTraceEntry>? _entries;
  bool _loading = true;
  bool _error = false;
  int _revision = 0;
  int _listRequest = 0;
  String? _exporting;

  @override
  void initState() {
    super.initState();
    _startLoad(notifyStart: false);
  }

  void _startLoad({bool notifyStart = true}) {
    final request = ++_listRequest;
    final future = _channel.list();
    _entriesFuture = future;
    if (notifyStart && mounted) {
      setState(() {
        _loading = true;
        _error = false;
        _revision++;
      });
    }
    unawaited(
      future.then(
        (entries) {
          if (!mounted || request != _listRequest) return;
          setState(() {
            _entries = entries;
            _loading = false;
            _error = false;
            _revision++;
          });
        },
        onError: (Object _) {
          if (!mounted || request != _listRequest) return;
          setState(() {
            _loading = false;
            _error = true;
            _revision++;
          });
        },
      ),
    );
  }

  Future<void> _export(PhoneTraceEntry entry, {required bool save}) async {
    if (_exporting != null) return;
    final client = ref.read(localConnectionProvider).value?.client;
    final files = ref.read(filesChannelProvider);
    setState(() {
      _exporting = entry.traceId;
      _revision++;
    });
    try {
      final json = await _channel.exportJson(
        entry.traceId,
        localClient: client,
        requestLog: ref.read(phoneOperatorRequestLogProvider),
      );
      if (json == null) throw const FormatException('Phone trace no longer retained');
      if (save) {
        final operation = await (await getTemporaryDirectory()).createTemp('phone-trace-');
        try {
          final name = 'phone-trace-${entry.traceId}.json';
          final file = await File('${operation.path}/$name').writeAsString(json, flush: true);
          final location = await files.saveToDownloads(file.path, name: name, mime: 'application/json');
          if (mounted) showBriefNotice(context, context.l10n.stateDiagnosticsSaved(location));
        } finally {
          try {
            await operation.delete(recursive: true);
          } on FileSystemException {
            // A cache cleanup failure cannot replace the native copy result.
          }
        }
      } else {
        // A slow trace read must not overwrite a later copy from another page.
        if (!mounted || ModalRoute.of(context)?.isCurrent == false || _exporting != entry.traceId) return;
        await Clipboard.setData(ClipboardData(text: json));
        if (mounted) showBriefNotice(context, context.l10n.pluginsDiagnosticsCopied);
      }
    } catch (error) {
      if (mounted && !saveWindowDismissed(error)) showBriefNotice(context, context.l10n.commonFailedTryAgain);
    } finally {
      if (mounted) {
        setState(() {
          _exporting = null;
          _revision++;
        });
      }
    }
  }

  Future<void> _handleNativeAction(MethodCall call) async {
    if (call.method == 'retry') {
      if (call.arguments == _revision && _error) _startLoad();
      return;
    }
    if (call.method != 'copy' && call.method != 'save') return;
    final args = call.arguments;
    if (args is! Map || args['revision'] != _revision) return;
    final index = args['index'];
    final entries = _entries;
    if (entries == null || _loading || _error || _exporting != null) return;
    if (index is! int || index < 0 || index >= entries.length || index >= nativePhoneRecordsMaxRows) return;
    await _export(entries[index], save: call.method == 'save');
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final title = '${l10n.phoneControlTitle} · ${l10n.activityTraceTitle}';
    if (ref.watch(operatingSystemProvider) == 'android') {
      final entries = _entries ?? const <PhoneTraceEntry>[];
      final status = _error
          ? 'error'
          : _loading
          ? 'loading'
          : entries.isEmpty
          ? 'empty'
          : 'ready';
      return AppPage(
        title: title,
        showLargeTitle: false,
        padBottom: false,
        actions: [
          GlassIconButton(
            icon: AppIcons.refresh,
            tooltip: l10n.phoneActionLogRefresh,
            onPressed: _loading || _exporting != null ? null : _startLoad,
          ),
        ],
        slivers: [
          SliverFillRemaining(
            child: NativePanelHost(
              viewType: nativePhoneRecordsViewType,
              errorKey: const ValueKey('native-phone-records-error'),
              retryKey: const ValueKey('native-phone-records-retry'),
              eagerGestures: true,
              model: phoneTraceRecordsModel(
                context: context,
                entries: entries,
                revision: _revision,
                status: status,
                exportingTraceId: _exporting,
              ),
              onAction: _handleNativeAction,
            ),
          ),
        ],
      );
    }
    return AppPage.list(
      title: title,
      actions: [
        IconButton(
          icon: const Icon(AppIcons.refresh),
          tooltip: l10n.phoneActionLogRefresh,
          onPressed: _exporting != null ? null : _startLoad,
        ),
      ],
      children: [
        FutureBuilder<List<PhoneTraceEntry>>(
          future: _entriesFuture,
          builder: (context, snapshot) {
            if (snapshot.hasError) return Center(child: Text(l10n.commonFailedTryAgain));
            final entries = snapshot.data;
            if (entries == null) return const Center(child: CircularProgressIndicator());
            if (entries.isEmpty) return Center(child: Text(l10n.phoneActionLogEmpty));
            return ListPageCard(
              children: [
                for (final entry in entries)
                  ListPageRow(
                    title: '${l10n.botsTaskId}: ${entry.taskId ?? '—'}',
                    subtitle: '${entry.callCount} · ${entry.elapsedMs == null ? '—' : '${entry.elapsedMs} ms'}',
                    trailing: _exporting == entry.traceId
                        ? const SizedBox.square(dimension: 20, child: CircularProgressIndicator(strokeWidth: 2))
                        : Row(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              IconButton(
                                icon: const Icon(AppIcons.copy),
                                tooltip: l10n.commonCopy,
                                onPressed: _exporting == null ? () => _export(entry, save: false) : null,
                              ),
                              IconButton(
                                icon: const Icon(AppIcons.download),
                                tooltip: l10n.phoneDiagnosticsSave,
                                onPressed: _exporting == null ? () => _export(entry, save: true) : null,
                              ),
                            ],
                          ),
                    chevron: false,
                  ),
              ],
            );
          },
        ),
      ],
    );
  }
}
