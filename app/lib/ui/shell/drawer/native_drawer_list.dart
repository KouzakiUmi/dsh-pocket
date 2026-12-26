import 'dart:async';

import 'package:dsh_client/dsh_client.dart' show SessionSummary;
import 'package:flutter/material.dart';
import 'package:flutter/services.dart' show MethodCall;
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../feel/feel.dart';
import '../../../l10n/l10n.dart';
import '../../../state/connection_state.dart';
import '../../../state/drawer_view_state.dart';
import '../../../state/hosts_state.dart';
import '../../../state/session_attention_state.dart';
import '../../common/native_panel_host.dart';
import '../../theme/app_icons.dart';
import '../../theme/native_card_theme.dart';
import '../../theme/theme.dart';
import '../sessions_drawer.dart' show sessionSelectionColor, sessionTitle;
import 'drawer_actions.dart';

/// Display model for [DrawerConversationList.leading] on Android.
///
/// The native list is one single vertical scroller, so an arbitrary Flutter
/// widget cannot be embedded as one of its rows without a second viewport or a
/// platform view per row. Callers describe the leading row here and handle its
/// tap through `DrawerConversationList.onLeadingTap`.
class DrawerLeadingModel {
  const DrawerLeadingModel({
    required this.title,
    required this.semanticsLabel,
    this.icon,
    this.running = false,
    this.unreadCount = 0,
  });

  final String title;
  final String semanticsLabel;
  final IconData? icon;
  final bool running;
  final int unreadCount;
}

/// Single native ListView for Android's drawer. Rows carry display fields, an
/// opaque integer row key and their display index; session and folder IDs stay
/// in Dart's parallel [_Entry] list and are revalidated on every callback.
class NativeDrawerList extends ConsumerStatefulWidget {
  const NativeDrawerList({
    super.key,
    required this.blocks,
    required this.filter,
    required this.selecting,
    required this.selectedIds,
    required this.currentId,
    required this.currentGroup,
    required this.pending,
    required this.unread,
    required this.readOnly,
    required this.rowGroupId,
    required this.onOpen,
    required this.onLongPress,
    this.onNewChat,
    this.nativeLeading,
    this.onLeadingTap,
  });

  static const viewType = 'dsh/native/session_list';

  final List<DrawerBlock> blocks;
  final DrawerFilter filter;
  final bool selecting;
  final Set<String> selectedIds;
  final String? currentId;
  final String? currentGroup;
  final Map<String, PendingKind> pending;
  final Set<String> unread;
  final bool readOnly;
  final String Function(String sessionId) rowGroupId;
  final ValueChanged<String> onOpen;
  final void Function(SessionSummary session) onLongPress;
  final VoidCallback? onNewChat;
  final DrawerLeadingModel? nativeLeading;
  final VoidCallback? onLeadingTap;

  @override
  ConsumerState<NativeDrawerList> createState() => _NativeDrawerListState();
}

enum _TargetKind { inert, leading, session, folder }

class _Entry {
  const _Entry({required this.token, required this.wire, required this.kind, this.session, this.folderId});

  final int token;
  final Map<String, Object?> wire;
  final _TargetKind kind;
  final SessionSummary? session;
  final String? folderId;
}

class _NativeDrawerListState extends ConsumerState<NativeDrawerList> {
  final Map<String, int> _tokens = {};
  int _nextToken = 0;
  int _epoch = 1;
  int _revision = 0;
  int _lastEvent = 0;
  Map<String, Object?> _fields = const {};
  List<_Entry> _entries = const [];
  HostRef? _boundHost;
  Object? _boundConnection;

  int _tokenFor(String stableKey) => _tokens.putIfAbsent(stableKey, () => ++_nextToken);

  bool _sameTargets(List<_Entry> a, List<_Entry> b) {
    if (a.length != b.length) return false;
    for (var i = 0; i < a.length; i++) {
      if (a[i].kind != b[i].kind || a[i].token != b[i].token) return false;
      switch (a[i].kind) {
        case _TargetKind.inert:
          break;
        case _TargetKind.session:
          if (!identical(a[i].session, b[i].session)) return false;
        case _TargetKind.folder:
          if (a[i].folderId != b[i].folderId) return false;
        case _TargetKind.leading:
          break;
      }
    }
    return true;
  }

  @override
  Widget build(BuildContext context) {
    final l10n = context.l10n;
    final theme = Theme.of(context);
    final scheme = theme.colorScheme;
    final colors = DshColors.of(context);
    final host = ref.watch(activeHostProvider);
    final connection = ref.watch(activeConnectionProvider).value;

    final entries = <_Entry>[];
    var foldersLabelled = false;

    void addHeading(String stableKey, String text) {
      final token = _tokenFor(stableKey);
      entries.add(
        _Entry(
          token: token,
          kind: _TargetKind.inert,
          wire: {'key': token, 'kind': 'header', 'title': text, 'semantics': text},
        ),
      );
    }

    void addSession(SessionSummary s, {bool inFolder = false, bool pinned = false}) {
      final id = s.sessionId;
      final title = sessionTitle(s);
      final current = id == widget.currentId || widget.rowGroupId(id) == widget.currentGroup;
      final pending = widget.pending[id];
      final unread = widget.unread.contains(id);
      final selected = widget.selectedIds.contains(id);
      final highlighted = widget.selecting ? selected : current;
      final label = [
        title,
        ?pending?.label,
        if (pending == null && s.running) l10n.shellCurrentlyRunning,
        if (pending == null && !s.running && unread) l10n.shellUnread,
        if (pinned) l10n.shellPinned,
      ].join(l10n.shellSemanticsSeparator);
      final token = _tokenFor('session-${widget.rowGroupId(id)}');
      entries.add(
        _Entry(
          token: token,
          kind: _TargetKind.session,
          session: s,
          wire: {
            'key': token,
            'kind': 'session',
            'title': title,
            'semantics': label,
            'highlighted': highlighted,
            'bold': current && !widget.selecting,
            'selecting': widget.selecting,
            'selected': selected,
            'running': s.running,
            'unread': unread,
            'pinned': pinned,
            'indent': inFolder ? 30.0 : 0.0,
            'pending': ?pending?.label,
            'canLongPress': !widget.readOnly,
          },
        ),
      );
    }

    final showLeading = widget.nativeLeading != null && widget.filter == DrawerFilter.all && !widget.selecting;
    if (showLeading) {
      final leading = widget.nativeLeading!;
      final token = _tokenFor('leading');
      entries.add(
        _Entry(
          token: token,
          kind: _TargetKind.leading,
          wire: {
            'key': token,
            'kind': 'leading',
            'title': leading.title,
            'semantics': leading.semanticsLabel,
            'icon': (leading.icon ?? AppIcons.bot).codePoint,
            'running': leading.running,
            'unreadCount': leading.unreadCount < 0 ? 0 : leading.unreadCount,
          },
        ),
      );
    }

    for (final block in widget.blocks) {
      switch (block) {
        case FilteredBlock(filter: final matching, :final items) when items.isEmpty:
          final (icon, title) = switch (matching) {
            DrawerFilter.running => (AppIcons.running, l10n.shellNoRunningChats),
            DrawerFilter.pending => (AppIcons.toConfirm, l10n.shellNoPendingChats),
            DrawerFilter.unread => (AppIcons.allRead, l10n.shellNoUnreadChats),
            DrawerFilter.all => (AppIcons.chat, l10n.shellNoChatsYet),
          };
          final token = _tokenFor('filter-empty');
          entries.add(
            _Entry(
              token: token,
              kind: _TargetKind.inert,
              wire: {'key': token, 'kind': 'empty', 'title': title, 'semantics': title, 'icon': icon.codePoint},
            ),
          );
        case FilteredBlock(:final items):
          for (final s in items) {
            addSession(s);
          }
        case PinnedBlock(:final items):
          addHeading('pinned-label', l10n.commonPin);
          for (final s in items) {
            addSession(s);
          }
        case FolderBlock(:final folder, :final items, :final pinnedIds):
          if (!foldersLabelled) {
            foldersLabelled = true;
            addHeading('folders-label', l10n.shellFolders);
          }
          final folderLabel = items.isEmpty
              ? l10n.shellFolderLabel(folder.name)
              : l10n.shellFolderChatCount(folder.name, items.length);
          final tint = folder.tint;
          final headerToken = _tokenFor('folder-${folder.id}');
          entries.add(
            _Entry(
              token: headerToken,
              kind: _TargetKind.folder,
              folderId: folder.id,
              wire: {
                'key': headerToken,
                'kind': 'folder',
                'title': folder.name,
                'semantics': folderLabel,
                'count': items.length,
                'open': !folder.collapsed,
                'icon': (tint != null ? AppIcons.folderMark : AppIcons.folder).codePoint,
                'markColor':
                    (tint != null ? colors.onIdentity[tint % colors.onIdentity.length] : scheme.onSurfaceVariant)
                        .toARGB32(),
                'emoji': ?folder.emoji,
                'canLongPress': !widget.readOnly,
              },
            ),
          );
          if (!folder.collapsed) {
            if (items.isEmpty) {
              final emptyToken = _tokenFor('folder-empty-${folder.id}');
              entries.add(
                _Entry(
                  token: emptyToken,
                  kind: _TargetKind.inert,
                  wire: {
                    'key': emptyToken,
                    'kind': 'folderEmpty',
                    'title': l10n.shellNoChatsYet,
                    'semantics': l10n.shellNoChatsYet,
                  },
                ),
              );
            } else {
              for (final s in items) {
                addSession(s, inFolder: true, pinned: pinnedIds.contains(s.sessionId));
              }
            }
          }
        case DayBlock(:final day, :final items):
          addHeading('day-${day.name}', sessionDayLabels[day]!);
          for (final s in items) {
            addSession(s);
          }
      }
    }

    final fields = <String, Object?>{
      ...nativeCardFields(context, Colors.transparent),
      'filter': widget.filter.name,
      'fg': scheme.onSurface.toARGB32(),
      'secondary': scheme.onSurfaceVariant.toARGB32(),
      'muted': colors.textTertiary.toARGB32(),
      'accent': scheme.primary.toARGB32(),
      'warning': colors.warning.toARGB32(),
      'surface': scheme.surface.toARGB32(),
      'onAccent': scheme.onPrimary.toARGB32(),
      'selectedFill': sessionSelectionColor(context).toARGB32(),
      'rowRadius': DshThemeStyle.of(context).scaleRadius(AppShape.md),
      'pinIcon': AppIcons.pinActive.codePoint,
      'chevronIcon': AppIcons.expand.codePoint,
      'rows': [for (final entry in entries) entry.wire],
    };
    if (_revision == 0 ||
        !sameNativeField(_fields, fields) ||
        !_sameTargets(_entries, entries) ||
        _boundHost != host ||
        !identical(_boundConnection, connection)) {
      _fields = fields;
      _entries = entries;
      _revision++;
    }
    _boundHost = host;
    _boundConnection = connection;

    return NativePanelHost(
      viewType: NativeDrawerList.viewType,
      model: {'viewEpoch': _epoch, 'revision': _revision, ..._fields},
      // Coexists with DrawerDragRecognizer: horizontal swipes belong to the
      // drawer's recognizer, vertical drags default to the native ListView once
      // both recognizers reject, and long holds are forwarded to native rows.
      longPress: true,
      errorKey: const ValueKey('native-drawer-list-error'),
      retryKey: const ValueKey('native-drawer-list-retry'),
      errorMessage: l10n.commonFailedTryAgain,
      onRetry: () {
        setState(() {
          _lastEvent = 0;
          _epoch++;
        });
      },
      onAction: _onAction,
    );
  }

  Future<void> _onAction(MethodCall call) async {
    if (!mounted || !TickerMode.valuesOf(context).enabled || ModalRoute.isCurrentOf(context) == false) return;
    if (call.method != 'tap' && call.method != 'longPress') return;
    final args = call.arguments;
    if (args is! Map) return;
    final epoch = args['viewEpoch'];
    final revision = args['revision'];
    final event = args['event'];
    final index = args['index'];
    final key = args['key'];
    if (epoch is! int ||
        epoch != _epoch ||
        revision is! int ||
        revision != _revision ||
        event is! int ||
        event <= _lastEvent ||
        index is! int ||
        index < 0 ||
        index >= _entries.length ||
        key is! int) {
      return;
    }
    final entry = _entries[index];
    if (entry.token != key) return;
    if (ref.read(activeHostProvider) != _boundHost ||
        !identical(ref.read(activeConnectionProvider).value, _boundConnection)) {
      return;
    }
    final isLong = call.method == 'longPress';

    switch (entry.kind) {
      case _TargetKind.inert:
        return;
      case _TargetKind.leading:
        if (isLong) return;
        _lastEvent = event;
        widget.onLeadingTap?.call();
      case _TargetKind.session:
        final session = entry.session;
        if (session == null) return;
        final scope = ref.read(drawerScopeProvider);
        if (scope == null || !scope.sessions.any((row) => identical(row, session))) return;
        final id = session.sessionId;
        final selection = ref.read(drawerSelectionProvider.notifier);
        final selecting = !widget.readOnly && ref.read(drawerSelectionProvider) != null;
        if (isLong) {
          if (widget.readOnly || scope.readOnly) return;
          _lastEvent = event;
          if (selecting) {
            selection.toggle(id);
          } else {
            widget.onLongPress(session);
          }
          return;
        }
        _lastEvent = event;
        if (selecting) {
          selection.toggle(id);
        } else {
          widget.onOpen(id);
        }
      case _TargetKind.folder:
        final folderId = entry.folderId;
        if (folderId == null) return;
        final folder = ref.read(drawerViewProvider).byId(folderId);
        if (folder == null) return;
        if (isLong) {
          final scopeReadOnly = ref.read(drawerScopeProvider)?.readOnly == true;
          if (widget.readOnly || scopeReadOnly) return;
          _lastEvent = event;
          Feel.unlessFelt(() => folderActionsFlow(context, ref, folder, onNewChat: widget.onNewChat), Haptic.press);
        } else {
          _lastEvent = event;
          Feel.tick();
          unawaited(ref.read(drawerViewProvider.notifier).toggleCollapsed(folder.id));
        }
    }
  }
}
