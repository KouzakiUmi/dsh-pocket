import 'dart:convert';

import 'package:dsh_client/dsh_client.dart';

import '../../l10n/l10n.dart';
import '../common/tool_glyph.dart';
import 'dsh_ui/dsh_ui_model.dart' show DshUiParse, DshUiParsed;
import 'dsh_ui/dsh_ui_plugin.dart';
import '../../state/sessions_state.dart' show localWorkspaceDir;
import 'render/code_block.dart' show languageForPath;
import 'render/diff_view.dart';
import 'timeline_tool.dart';
import 'team_tool_display.dart';
import 'widgets/peer_message.dart' show peerName;

/// 插件工具的原生卡片(结果 meta 里的 `dsh-go/view`,见
/// `docs/design/native-plugins-views.md` §8):null = 没有;
/// `DshUiInvalid` = 有但画不了。只在成功的调用上读;解析按 meta 对象缓存。
DshUiParse? toolCardParse(ToolChatItem item) {
  if (item.status != ToolStatus.succeeded) return null;
  final meta = item.meta;
  if (meta is! Map || !meta.containsKey(toolCardViewKey)) return null;
  return parsePluginView(meta[toolCardViewKey], budget: PluginViewBudget.toolCard);
}

/// 生成的图片 / 视频(结果 meta 里的 `dsh-go/media`,见
/// `docs/design/media-generation.md` §2.5):null = 没有。任何状态都读(视频
/// 先回一张「生成中」,失败也带原因);解析按 meta 对象缓存。
MediaMeta? toolMedia(ToolChatItem item) {
  final meta = item.meta;
  if (meta is! Map || !meta.containsKey(mediaMetaKey)) return null;
  final cached = _media[meta];
  if (cached != null) return cached.$1;
  final parsed = MediaMeta.fromToolMeta(meta);
  _media[meta] = (parsed,);
  return parsed;
}

final _media = Expando<(MediaMeta?,)>('media');

typedef QuestionReply = ({String id, String question, String answer});

final _questionReplies = Expando<List<QuestionReply>>('question replies');

/// A durable receipt, only from a successful question tool's saved answer.
/// Unknown/malformed results retain the ordinary raw tool detail.
List<QuestionReply> toolQuestionReplies(ToolChatItem item) {
  if (item.name != 'ask_user_question' || item.status != ToolStatus.succeeded) return const [];
  return _questionReplies[item] ??= _parseQuestionReplies(item);
}

List<QuestionReply> _parseQuestionReplies(ToolChatItem item) {
  final questions = ToolView._decode(item.arguments)?['questions'];
  final answers = ToolView._decode(item.resultText)?['answers'];
  if (questions is! List || answers is! List || answers.isEmpty) return const [];
  final labels = <String, String>{};
  for (final question in questions) {
    if (question is! Map) return const [];
    final id = question['id'];
    final text = question['question'];
    if (id is! String || id.isEmpty || text is! String || text.trim().isEmpty || labels.containsKey(id)) {
      return const [];
    }
    final header = question['header'];
    labels[id] = header is String && header.trim().isNotEmpty ? header : text;
  }
  final replies = <QuestionReply>[];
  final seen = <String>{};
  for (final answer in answers) {
    if (answer is! Map) return const [];
    final id = answer['id'];
    final selected = answer['selected'];
    final custom = answer['custom'];
    if (id is! String ||
        !labels.containsKey(id) ||
        !seen.add(id) ||
        selected is! List ||
        selected.any((value) => value is! String || value.trim().isEmpty) ||
        (custom != null && custom is! String)) {
      return const [];
    }
    final text = [...selected.cast<String>(), if (custom is String && custom.trim().isNotEmpty) custom].join('\n');
    if (text.isEmpty) return const [];
    replies.add((id: id, question: labels[id]!, answer: text));
  }
  return List.unmodifiable(replies);
}

/// 这次调用带了一张画得出来的原生卡片(插件卡片、媒体卡或提问回执)。
bool hasToolCard(ToolChatItem item) =>
    toolCardParse(item) is DshUiParsed || toolMedia(item) != null || toolQuestionReplies(item).isNotEmpty;

/// A call to another agent on this host; one that waits for the person's yes is
/// an ordinary row, because its approval hangs there.
bool isPeerTool(ToolChatItem item) =>
    item.name.startsWith('peers') && item.name != 'peers_work' && item.pendingApproval == null;

/// 带原生卡片的工具调用,卡片画在哪(`ToolCallRow.card`)。
enum ToolCardPlacement {
  /// 工具行里:卡片默认展开,参数和结果收在卡片下的「详情」里。
  inline,

  /// 一轮折叠后留在消息流里的卡片本身(没有工具行)。
  cardOnly,

  /// 折进过程里的那一行:卡片已经在外面了,这里只是普通的工具行。
  rowOnly,
}

/// 本机没有沙箱后端时,DSH 默认 `workspace-write` 预设下第一次 bash 会被拒,
/// 模型随后带 `danger-full-access` 重试并触发审批。这次失败不是用户的错,
/// 工具行要把它显示成中性的"需要授权",而不是红色错误。
const _sandboxUnavailableMarker = 'no sandbox backend is usable';

// DSH 0.3 keeps what grep / glob found when ripgrep could not read part of the
// tree, and ends the result with this note; the presentation meta does not
// carry the flag, so the text is the only signal.
const _partialSearchMarker = '(Incomplete result: ripgrep reported an error for part of this search';

/// 一次工具调用的展示视图:动词、摘要、命令、diff、read 窗口……
///
/// 全部从 [ToolChatItem] 现算,但 diff(LCS)不便宜,所以惰性 + 由工具行的
/// State 按输入身份复用([matches])。
enum PatchFileOperation {
  added, modified, deleted;

  String get label => switch (this) {
    added => appL10n.alpha4PatchAdded,
    modified => appL10n.alpha4PatchUpdated,
    deleted => appL10n.alpha4PatchDeleted,
  };
}

class ToolView {
  ToolView._(this.item);

  factory ToolView.of(ToolChatItem item, [ToolView? previous]) =>
      previous != null && previous.matches(item) ? previous : ToolView._(item);

  final ToolChatItem item;
  final _locale = AppLocale.current;

  /// 解析后的参数;流式中(JSON 不完整)为 null。用到才解析:活动条每次更新都为上一个工具
  /// 建视图,只读 [command],不该每次把 write 的整份内容解析一遍。
  late final Map<String, Object?>? args = _decode(item.arguments);

  String get name => item.name;

  String get coreCallSummary {
    if (!const {
      'change_host',
      'session_send_message',
      'session_search',
      'session_event_search',
      'session_event_trace',
      'session_event_read',
      'session_trace',
      'cordis_inspect',
      'enter_worktree',
      'user_terminal_read',
    }.contains(name)) {
      return '';
    }
    final data = args;
    if (data == null) return '';
    String words(Iterable<Object?> fields) => fields.where((v) => v is num || v is String && v.isNotEmpty).join(' · ');
    return switch (name) {
      'change_host' => words([data['host'], data['cwd']]),
      'enter_worktree' => words([data['name'], data['from']]),
      'user_terminal_read' => words([data['id'], if (data['lines'] case final int n) appL10n.coreTerminalLines(n)]),
      'session_send_message' => words([data['session_id'], data['message']]),
      'session_search' || 'session_event_search' => words([data['query'], data['session_id']]),
      'session_event_trace' ||
      'session_event_read' ||
      'session_trace' => words([data['session_id'], if (data['seq'] is int) '#${data['seq']}']),
      'cordis_inspect' when data['query'] is Map => words([
        (data['query'] as Map)['platform'],
        (data['query'] as Map)['provider'],
        (data['query'] as Map)['method'],
      ]),
      _ => '',
    };
  }

  /// Keep inspect schemas available on demand. The directory itself reads as a
  /// list of providers and methods. An unknown or failed result keeps its text.
  late final String? coreResult = _coreResult();

  String? _coreResult() {
    if (item.status != ToolStatus.succeeded ||
        !const {'session_send_message', 'cordis_inspect', 'enter_worktree', 'exit_worktree'}.contains(name)) {
      return null;
    }
    final data = _decode(resultText);
    if (name == 'enter_worktree' || name == 'exit_worktree') {
      final path = data?['path'];
      final root = data?['repositoryRoot'];
      if (path is! String || root is! String) return null;
      final created = data?['created'];
      return [
        if (name == 'enter_worktree' && created is bool)
          created ? appL10n.coreWorktreeCreated : appL10n.coreWorktreeReused,
        appL10n.coreWorktreePath(displayPath(path)),
        if (data?['branch'] case final String branch) appL10n.coreWorktreeBranch(branch),
        if (data?['baseCommit'] case final String commit) appL10n.coreWorktreeBase(commit),
        appL10n.coreWorktreeRepository(displayPath(root)),
      ].join('\n');
    }
    if ((name, data?['message_id']) case ('session_send_message', final String id)) {
      return appL10n.coreToolDelivered(id);
    }
    if ((name, data?['providers']) case ('cordis_inspect', final List providers)) {
      final entries = <String>[];
      for (final provider in providers) {
        if (provider is! Map || provider['id'] is! String || provider['methods'] is! List) return null;
        final methods = (provider['methods'] as List).whereType<Map>().map((m) => m['name']).whereType<String>();
        entries.add(
          [
            provider['platform'],
            provider['id'],
            methods.join(', '),
          ].whereType<String>().where((v) => v.isNotEmpty).join(' · '),
        );
      }
      return entries.isEmpty ? appL10n.commonItemCount(0) : entries.join('\n');
    }
    return null;
  }

  late final TeamToolDisplay? team = TeamToolDisplay.read(item, () => args);

  /// 输入没变就复用(结果片段、meta 来自事件对象,身份稳定)。
  bool matches(ToolChatItem other) => _locale == AppLocale.current && sameInput(item, other);

  static bool sameInput(ToolChatItem item, ToolChatItem other) =>
      identical(item, other) ||
      (other.callId == item.callId &&
          other.name == item.name &&
          other.status == item.status &&
          other.arguments == item.arguments &&
          identical(other.resultParts, item.resultParts) &&
          identical(other.meta, item.meta) &&
          other.failure == item.failure &&
          other.pendingApproval?.eventId == item.pendingApproval?.eventId);

  static Map<String, Object?>? _decode(String raw) {
    // An object's JSON ends in `}`. Arguments still streaming mostly don't:
    // skip the parse that would throw on every delta.
    if (!raw.trimRight().endsWith('}')) return null;
    try {
      final value = jsonDecode(raw);
      return value is Map<String, Object?> ? value : null;
    } on FormatException {
      return null;
    }
  }

  static final _argPatterns = <String, RegExp>{};
  static final _escape = RegExp(r'\\(u[0-9a-fA-F]{4}|.)');
  static final _whitespace = RegExp(r'\s+');
  static final _httpScheme = RegExp(r'^https?://');
  static final _numberedLine = RegExp(r'^(\d+): ?(.*)$');
  static const _maxSummaryInput = 512;

  /// 读一个字符串参数;JSON 还没流完时从半截原文里尽量抠出来。
  String? arg(String key) {
    final value = args?[key];
    if (value is String) return value;
    if (args != null) return null;
    final pos = item.arguments.indexOf('"$key"');
    if (pos < 0) return null;
    final pattern = _argPatterns[key] ??= RegExp('"${RegExp.escape(key)}"\\s*:\\s*"((?:[^"\\\\]|\\\\.)*)');
    final match = pattern.matchAsPrefix(item.arguments, pos) ?? pattern.allMatches(item.arguments, pos).firstOrNull;
    if (match == null) return null;
    return _unescape(match.group(1)!);
  }

  static String _unescape(String s) {
    if (!s.contains(r'\')) return s;
    return s.replaceAllMapped(_escape, (m) {
      final e = m.group(1)!;
      return switch (e[0]) {
        'n' => '\n',
        't' => '\t',
        'r' => '',
        'u' when e.length == 5 => String.fromCharCode(int.parse(e.substring(1), radix: 16)),
        _ => e,
      };
    });
  }

  bool get isTerminal => const {'bash', 'pwsh', 'job_output'}.contains(name);

  bool get isActive => switch (item.status) {
    ToolStatus.streaming || ToolStatus.running || ToolStatus.awaitingApproval => true,
    _ => false,
  };

  /// 第一次 bash 撞上"没有可用沙箱"的拒绝(见 [_sandboxUnavailableMarker])。
  late final bool sandboxBlocked =
      item.status == ToolStatus.failed &&
      ((item.resultText.contains(_sandboxUnavailableMarker)) ||
          (item.failure?.reason?.contains(_sandboxUnavailableMarker) ?? false));

  /// grep / glob 成功了,但有些地方读不了,结果不全(见 [_partialSearchMarker])。
  late final bool searchIncomplete =
      (name == 'grep' || name == 'glob') &&
      item.status == ToolStatus.succeeded &&
      item.resultText.contains(_partialSearchMarker);

  /// The result as shown: an incomplete search without the engine's English
  /// note for the model (the row says it in the person's words), keeping
  /// ripgrep's own lines about what it could not read.
  String get shownResultText {
    if (!searchIncomplete) return item.resultText;
    final at = item.resultText.indexOf(_partialSearchMarker);
    final end = item.resultText.indexOf(')', at);
    return (item.resultText.substring(0, at) + (end < 0 ? '' : item.resultText.substring(end + 1))).trimRight();
  }

  /// 工具行的动词("运行"、"读取"……)。
  String get verb {
    if (name == 'str_replace_editor') {
      return switch (arg('command')) {
        'view' => appL10n.activityToolRead,
        'create' => appL10n.activityToolWrite,
        _ => appL10n.commonEdit,
      };
    }
    if (name == 'peers_send') {
      if (arg('cancel') != null) return appL10n.peersWithdraw;
      if (arg('reply_to') != null) return appL10n.peersReply;
      final to = arg('to');
      if (to != null) {
        final who = peerName(to);
        return args?['expect_reply'] == false ? appL10n.peersTell(who) : appL10n.peersAsk(who);
      }
    }
    if (name == 'peers_work') {
      return switch (args ?? const {}) {
        {'title': String _} => appL10n.peersWorkOpen,
        {'done': _} => appL10n.peersWorkDone,
        {'ask': _} => appL10n.peersWorkAsk,
        {'drop': _} => appL10n.peersWorkDrop,
        {'take': _} => appL10n.peersWorkTake,
        {'add': _} => appL10n.peersWorkAdd,
        {'step': _} => appL10n.peersWorkStep,
        _ => appL10n.peersWorkLook,
      };
    }
    if (name.isEmpty) return appL10n.activityToolCall;
    return ToolGlyphs.labelFor(name);
  }

  /// Another agent this call is about, as an address or a name.
  String? get peer => switch (name) {
    'peers_send' => arg('to'),
    'peers_read' => arg('from'),
    _ => null,
  };

  /// read / write / edit / str_replace_editor:详情里只列路径,不摊开参数。
  bool get isFileTool => const {'read', 'write', 'edit', 'str_replace_editor', 'read_image'}.contains(name);

  /// 文件类工具的路径。
  String? get path => arg('file_path') ?? arg('path');

  late final String documentArguments = _documentArguments();

  String _documentArguments() {
    if (!const {'document_render', 'document_convert', 'document_recalculate'}.contains(name)) return '';
    final input = arg('input');
    if (input == null || input.isEmpty) return '';
    final pages = args?['pages'];
    return [
      displayPath(input),
      if (arg('format') case final String format) format.toUpperCase(),
      if (pages is List && pages.isNotEmpty && pages.every((p) => p is int))
        appL10n.activityDocumentPages(pages.join(', ')),
      if (arg('sheet') case final String sheet) sheet,
      if (arg('range') case final String range) range,
      if (args?['dpi'] case final int dpi) '$dpi DPI',
      if (arg('renderer') case final String renderer) renderer,
    ].join(' · ');
  }

  /// bash / pwsh 的完整命令。
  String? get command => isTerminal ? arg('command') : null;

  /// 摘要是不是命令 / 路径 / 模式(用等宽)。
  bool get summaryIsCode => switch (name) {
    'bash' ||
    'pwsh' ||
    'read' ||
    'write' ||
    'edit' ||
    'str_replace_editor' ||
    'read_image' ||
    'grep' ||
    'glob' ||
    'job_output' ||
    'job_kill' => true,
    _ => false,
  };

  /// 一行摘要(行内显示时由 Text 自己省略)。
  String get summary => _summary();

  /// 插件工具的原生卡片,见 [toolCardParse]。
  /// Read through the parse cache each time: it starts over when the
  /// person's palette changes (a card that asked for `accent: "app"`).
  DshUiParse? get pluginView => toolCardParse(item);

  /// 生成的媒体,见 [toolMedia]。
  late final MediaMeta? media = toolMedia(item);

  late final List<QuestionReply> questionReplies = toolQuestionReplies(item);

  /// 原生卡片的标题:折叠行的摘要用它(卡片画不了或没写标题时为 null)。
  String? get pluginTitle => switch (pluginView) {
    DshUiParsed(:final view) => view.title,
    _ => null,
  };

  late final String timelineArgs = timelineTools.contains(name) ? describeTimelineTool(name, args, input: true) : '';
  Object? get timelineReceipt =>
      name == 'timeline_tasks' && item.status == ToolStatus.succeeded && item.meta is Map
          ? (item.meta as Map)['timeline']
          : null;
  late final String? timelineReceiptText = timelineReceipt == null ? null : const JsonEncoder.withIndent('  ').convert(timelineReceipt);
  late final String timelineResult = item.status == ToolStatus.succeeded && timelineTools.contains(name)
      ? describeTimelineTool(name, _decode(item.resultText), receipt: timelineReceipt)
      : '';

  String _summary() {
    String oneLine(String s) {
      final trimmed = s.trimLeft();
      if (trimmed.isEmpty) return '';
      var end = trimmed.length;
      if (end > _maxSummaryInput) {
        end = _maxSummaryInput;
        if ((trimmed.codeUnitAt(end - 1) & 0xFC00) == 0xD800) end--;
      }
      final truncated = end < trimmed.length;
      final prefix = truncated ? trimmed.substring(0, end) : trimmed;
      final normalized = prefix.trimRight().replaceAll(_whitespace, ' ');
      return truncated ? '$normalized…' : normalized;
    }

    if (timelineTools.contains(name)) {
      return oneLine((timelineResult.isEmpty ? timelineArgs : timelineResult).split('\n').take(2).join(' · '));
    }

    if ((name == 'enter_worktree' || name == 'exit_worktree') && item.status == ToolStatus.succeeded) {
      final result = _decode(resultText);
      if (result?['path'] case final String path) return oneLine(displayPath(path));
    }
    if (team?.headline case final headline? when headline.isNotEmpty) return oneLine(headline);
    final core = coreCallSummary;
    if (core.isNotEmpty) return oneLine(core);

    switch (name) {
      case 'apply_patch':
        return patchPaths.length == 1
            ? displayPath(patchPaths.single)
            : patchPaths.isEmpty
            ? ''
            : appL10n.activityDiffFileCount(patchPaths.length);
      case 'document_render' || 'document_convert' || 'document_recalculate' when documentArguments.isNotEmpty:
        return documentArguments;
      case 'bash' || 'pwsh':
        return oneLine(arg('command') ?? arg('description') ?? '');
      // present: `files: [{path, description?}]` (the declared deliverables).
      case 'present' when args?['files'] is List:
        return [
          for (final file in args!['files'] as List)
            if (file is Map && file['path'] is String) (file['path'] as String).split('/').last,
        ].join(appL10n.activityToolListSeparator);
      case 'read' || 'write' || 'edit' || 'read_image' || 'str_replace_editor' || 'present':
        final p = path;
        return p == null ? '' : displayPath(p);
      case 'grep':
        final pattern = arg('pattern') ?? '';
        final where = arg('path');
        return where == null || where.isEmpty ? pattern : '$pattern · ${displayPath(where)}';
      case 'glob':
        return arg('pattern') ?? '';
      case 'web_fetch':
        return (arg('url') ?? '').replaceFirst(_httpScheme, '');
      case 'web_search':
        return arg('query') ?? '';
      case 'todo_write':
        final todos = args?['todos'];
        return todos is List ? appL10n.commonItemCount(todos.length) : '';
      case 'job_output' || 'job_kill':
        return arg('job_id') ?? arg('id') ?? '';
      case 'ask_user_question':
        final questions = args?['questions'];
        if (questions is List && questions.isNotEmpty) {
          final first = questions.first;
          if (first is Map && first['question'] is String) {
            return oneLine(first['question'] as String);
          }
        }
        return '';
      case 'subagent' || 'send_message' || 'workflow' || 'ralph':
        return oneLine(arg('description') ?? arg('prompt') ?? '');
      case 'skill':
        return arg('name') ?? arg('skill') ?? '';
      case 'peers_send':
        return oneLine(arg('message') ?? '');
      case 'peers_read':
        return arg('from') == null ? '' : peerName(arg('from')!);
      case 'peers' || 'peers_wait':
        return '';
      case 'peers_work':
        final titles = switch (args?['add']) {
          final List<Object?> list => [for (final task in list.whereType<Map<Object?, Object?>>()) ?task['title']],
          {'title': final Object title} => [title],
          _ => const <Object>[],
        };
        return headlineOf(arg('title') ?? arg('done') ?? arg('ask') ?? arg('drop') ?? titles.join(' · '));
    }
    for (final key in const [
      'command',
      'file_path',
      'path',
      'pattern',
      'query',
      'url',
      'description',
      'prompt',
      'name',
    ]) {
      final value = arg(key);
      if (value != null && value.trim().isNotEmpty) return oneLine(value);
    }
    final map = args;
    if (map != null) {
      for (final value in map.values) {
        if (value is String && value.trim().isNotEmpty) return oneLine(value);
      }
    }
    return '';
  }

  /// 参数的可读形式(展开区"参数"一栏)。
  late final String prettyArguments = _pretty();

  String _pretty() {
    final map = args;
    if (map == null) return item.arguments;
    return const JsonEncoder.withIndent('  ').convert(map);
  }

  /// Durable image blocks are authoritative; never guess images from result text.
  late final List<ImageAttachment> images = item.status == ToolStatus.succeeded
      ? item.resultParts.whereType<ImagePart>().map((part) => part.attachment).toList(growable: false)
      : const [];

  /// Legacy path-only image reads use the Host file API, not the phone filesystem.
  String? get imagePath {
    if (item.status != ToolStatus.succeeded || images.isNotEmpty || name != 'read_image') return null;
    final meta = item.meta;
    return meta is Map && meta['path'] is String ? meta['path'] as String : path;
  }

  bool get hasImages => images.isNotEmpty || imagePath != null;

  /// Explicit image reads (`read_image`, or `read` that returned an image block)
  /// preview directly beneath the standalone row without opening raw details.
  /// High-frequency capture tools stay collapsed on standalone rows and surface
  /// through group / turn thumbnail strips instead.
  bool get hasInlineImagePreview =>
      hasImages &&
      media == null &&
      pluginView is! DshUiParsed &&
      (name == 'read_image' || ((name == 'read' || name == 'document_render') && images.isNotEmpty));

  /// 结果文本(原样,含 ANSI)。
  String get resultText => item.resultText;

  /// What a phone tool on HarmonyOS's engine reported, in place of a bare success
  /// or failure: opening a page isn't the job done, and an unknown isn't a
  /// failure. Null for everything else (Android's phone tools answer in prose).
  late final DshPhoneResult? phoneResult = _phoneResult();

  DshPhoneResult? _phoneResult() {
    if (!name.startsWith('mcp__phone__') || isActive) return null;
    final text = item.resultText;
    final start = text.indexOf('{');
    if (start < 0) return null;
    try {
      return DshPhoneResult.fromJson(jsonDecode(text.substring(start)));
    } catch (_) {
      return null;
    }
  }

  /// 失败原因(结果文本优先,其次 failure.reason)。
  String? get failureText {
    if (item.status != ToolStatus.failed) return null;
    final text = item.resultText.trim();
    if (text.isNotEmpty) return text;
    return item.failure?.reason ?? item.failure?.code;
  }

  // ---------------------------------------------------------------------------
  // 结构化结果:edit / write 的 diff、read 的行号窗口

  // apply_patch persists the requested patch separately from the effects the host can prove.
  String? get patchInput => name == 'apply_patch' && args?['input'] is String ? args!['input'] as String : null;

  String? get patchOptions {
    if (patchInput == null || args!.length == 1) return null;
    final options = Map.of(args!)..remove('input');
    return const JsonEncoder.withIndent('  ').convert(options);
  }

  static final _patchHeader = RegExp(r'^\*\*\* (?:Add File|Update File|Delete File|Move to): (.+)$', multiLine: true);
  late final List<String> patchPaths = {
    for (final header in _patchHeader.allMatches(patchInput ?? '')) header[1]!.trimRight(),
  }.toList();

  bool get patchStopped =>
      name == 'apply_patch' &&
      item.status == ToolStatus.succeeded &&
      (item.meta is Map && (item.meta as Map)['stopped'] == true);

  /// The core emits A/M/D records only in the completed section, before diagnostics.
  /// A new file and a deletion without a bounded baseline may have no diff payload.
  late final Map<String, PatchFileOperation> patchOperations = _patchOperations();
  late final Set<String> patchCompletedPaths = patchOperations.keys.toSet();

  Map<String, PatchFileOperation> _patchOperations() {
    if (name != 'apply_patch' || item.status != ToolStatus.succeeded) return const {};
    final lines = const LineSplitter().convert(resultText);
    if (lines.isEmpty) return const {};
    var start = 1;
    if (lines.first != 'Success. Updated the following files:') {
      if (!patchStopped || lines.length < 2 || lines[1] != 'Completed:') return const {};
      start = 2;
    }
    final paths = <String, PatchFileOperation>{};
    for (final line in lines.skip(start)) {
      if (line.length < 3 || !const {'A ', 'M ', 'D '}.contains(line.substring(0, 2))) break;
      paths[line.substring(2)] = switch (line[0]) {
        'A' => PatchFileOperation.added,
        'D' => PatchFileOperation.deleted,
        _ => PatchFileOperation.modified,
      };
    }
    return paths;
  }

  // A failed move can commit its destination before deletion of the source
  // fails. A newly created destination has no old text and therefore no diff.
  late final Set<String> patchPartialMovePaths = _patchPartialMovePaths();

  Set<String> _patchPartialMovePaths() {
    if (!patchStopped) return const {};
    final lines = const LineSplitter().convert(resultText);
    final move = RegExp(r'^- operation \d+ \(move (.+), patch line \d+\):');
    const prefix = '  destination ', separator = ' was written; source ', suffix = ' remains';
    final paths = <String>{};
    for (var i = 1; i < lines.length; i++) {
      final line = lines[i];
      if (!line.startsWith(prefix) || !line.endsWith(suffix)) continue;
      final pair = move.firstMatch(lines[i - 1])?.group(1);
      if (pair == null) continue;
      // Paths can contain the separator. Only accept the split that also
      // matches the source and destination on the preceding operation.
      for (final split in separator.allMatches(line)) {
        final dest = line.substring(prefix.length, split.start);
        final source = line.substring(split.end, line.length - suffix.length);
        if (pair == '$source -> $dest') {
          paths.add(dest);
          break;
        }
      }
    }
    return paths;
  }

  /// Bounded result hunks retain the physical path, including effects committed before a stop.
  late final Map<String, List<List<DiffLine>>> patchHunks = _patchHunks();

  Map<String, List<List<DiffLine>>> _patchHunks() {
    final meta = item.meta;
    if (name != 'apply_patch' || item.status != ToolStatus.succeeded || meta is! Map || meta['diffs'] is! List) {
      return const {};
    }
    final files = <String, List<List<DiffLine>>>{};
    for (final hunk in meta['diffs'] as List) {
      if (hunk case {'path': final String path, 'oldText': final String? old, 'newText': final String next}
          when path.isNotEmpty) {
        (files[path] ??= []).add(computeLineDiff(old ?? '', next));
      }
    }
    return files;
  }

  /// edit / write / str_replace_editor 的行级 diff;没有可用信息时为 null。
  late final List<DiffLine>? diff = _diff();

  /// 这次修改的各处 old → new 文本块(按文件顺序):优先结果 meta 里 DSH
  /// 算好的 hunk(带 3 行上下文),其次参数里的 old/new。null = 不是这类修改。
  late final List<({String? oldText, String newText})>? changeBlocks = _changeBlocks();

  List<({String? oldText, String newText})>? _changeBlocks() {
    if (name == 'apply_patch') return null; // Keep multi-file hunks under their individual paths.
    final fromMeta = _diffsFromMeta(item.meta);
    if (fromMeta != null) return fromMeta;
    if (name == 'edit') {
      final from = arg('old_string');
      final to = arg('new_string');
      if (from != null && to != null) return [(oldText: from, newText: to)];
    }
    if (name == 'str_replace_editor' && arg('command') == 'str_replace') {
      final from = arg('old_str');
      final to = arg('new_str');
      if (from != null && to != null) return [(oldText: from, newText: to)];
    }
    return null;
  }

  /// [changeBlocks] 每一块的行级 diff,只算一次(详情和本轮改动共用)。
  /// 纯插入时 DSH 写的 `oldText` 是 null。
  late final List<List<DiffLine>>? blockDiffs = changeBlocks == null
      ? null
      : [for (final block in changeBlocks!) computeLineDiff(block.oldText ?? '', block.newText)];

  List<DiffLine>? _diff() {
    if (name == 'apply_patch') {
      if (patchHunks.isEmpty) return null;
      return [
        for (final file in patchHunks.entries) ...[
          DiffLine(DiffLineKind.meta, displayPath(file.key)),
          ..._merge(file.value),
        ],
      ];
    }
    final blocks = blockDiffs;
    if (blocks != null && blocks.isNotEmpty) return _merge(blocks);
    if (looksLikeUnifiedDiff(item.resultText)) {
      return parseUnifiedDiff(item.resultText);
    }
    return null;
  }

  static List<DiffLine> _merge(List<List<DiffLine>> blocks) {
    if (blocks.length == 1) return blocks.single;
    return [
      for (var i = 0; i < blocks.length; i++) ...[
        DiffLine(DiffLineKind.hunk, appL10n.activityDiffBlockMarker(i + 1, blocks.length)),
        ...blocks[i],
      ],
    ];
  }

  static List<({String? oldText, String newText})>? _diffsFromMeta(Object? meta) {
    if (meta is! Map) return null;
    final diffs = meta['diffs'];
    if (diffs is! List || diffs.isEmpty) return null;
    final out = <({String? oldText, String newText})>[];
    for (final d in diffs) {
      if (d is! Map) continue;
      final newText = d['newText'];
      if (newText is! String) continue;
      final oldText = d['oldText'];
      out.add((oldText: oldText is String ? oldText : null, newText: newText));
    }
    return out.isEmpty ? null : out;
  }

  /// 新写入文件的内容(write 新建,或 str_replace_editor create)。
  String? get writtenContent {
    if (name == 'write') return arg('content');
    if (name == 'str_replace_editor' && arg('command') == 'create') {
      return arg('file_text');
    }
    return null;
  }

  late final ({int added, int removed})? diffCounts = _counts();

  ({int added, int removed})? _counts() {
    if (item.status != ToolStatus.succeeded) return null;
    final lines = diff;
    if (lines != null) return diffStats(lines);
    final content = writtenContent;
    if (content != null && content.isNotEmpty) {
      return (added: '\n'.allMatches(content.trimRight()).length + 1, removed: 0);
    }
    return null;
  }

  /// read 的行号窗口:优先 meta,退回解析结果文本里的 `N: text` 行。
  late final ({String code, int firstLine, String? language})? readWindow = readFresh();

  /// 同 [readWindow],但每次现拼、不留在视图上:改动摘要只借用一次,
  /// 别让全局缓存里的视图常驻整窗正文。
  ({String code, int firstLine, String? language})? readFresh() {
    if (name != 'read' || item.status != ToolStatus.succeeded) return null;
    final meta = item.meta;
    final p = path;
    String? language = p == null ? null : languageForPath(p);
    if (meta is Map && meta['lines'] is List) {
      final lines = <String>[];
      int? first;
      for (final line in meta['lines'] as List) {
        if (line is! Map) continue;
        final number = line['number'];
        final text = line['text'];
        if (number is! int || text is! String) continue;
        first ??= number;
        lines.add(text);
      }
      if (meta['lang'] is String) language ??= meta['lang'] as String;
      if (first != null) {
        return (code: lines.join('\n'), firstLine: first, language: language);
      }
    }
    final lines = <String>[];
    int? first;
    for (final raw in item.resultText.split('\n')) {
      final m = _numberedLine.firstMatch(raw);
      if (m == null) {
        if (first != null) break;
        continue;
      }
      first ??= int.parse(m.group(1)!);
      lines.add(m.group(2)!);
    }
    if (first == null) return null;
    return (code: lines.join('\n'), firstLine: first, language: language);
  }
}

/// 工作区内的路径去掉工作区前缀,其余原样。
String displayPath(String path) {
  final prefix = '$localWorkspaceDir/';
  if (path.startsWith(prefix)) return path.substring(prefix.length);
  if (path == localWorkspaceDir) return '.';
  return path;
}

/// How a [DshPhoneResult] reads in the chat: a word for the row's end, a sentence
/// for its details, and whether it deserves the row's failure red.
extension PhoneResultText on DshPhoneResult {
  bool get _unsupported => code == 'unsupported';

  /// Unknown and unsupported aren't faults of the call, and a stop was asked for.
  bool get isFault => switch (status) {
    DshPhoneStatus.failed => !_unsupported,
    DshPhoneStatus.timedOut => true,
    _ => false,
  };

  String get word => switch (status) {
    DshPhoneStatus.succeeded when evidence == DshPhoneEvidence.openedUi => appL10n.systemActionsOpenedUi,
    DshPhoneStatus.succeeded when evidence == DshPhoneEvidence.userConfirmed => appL10n.phoneDecisionContinued,
    DshPhoneStatus.succeeded when effect == DshPhoneEffect.reminderScheduled => appL10n.harmonyReminderSet,
    DshPhoneStatus.succeeded => appL10n.phoneDecisionDone,
    DshPhoneStatus.unknown => appL10n.systemActionsResultUnknown,
    DshPhoneStatus.cancelled => appL10n.commonStopped,
    DshPhoneStatus.timedOut => appL10n.phoneDecisionTimeout,
    DshPhoneStatus.failed when _unsupported => appL10n.systemActionsNotSupported,
    DshPhoneStatus.failed => appL10n.systemActionsNotRun,
  };

  String get sentence => switch (status) {
    DshPhoneStatus.succeeded => switch (effect) {
      DshPhoneEffect.openedUi => appL10n.systemActionsResultOpened,
      DshPhoneEffect.notificationPublished => appL10n.systemActionsResultNotified,
      DshPhoneEffect.clipboardWritten => appL10n.systemActionsResultClipboard,
      DshPhoneEffect.reminderScheduled => appL10n.systemActionsResultReminder,
      DshPhoneEffect.none => appL10n.systemActionsResultContinued,
    },
    DshPhoneStatus.unknown => appL10n.systemActionsResultUnknownDetail,
    DshPhoneStatus.cancelled => appL10n.systemActionsResultStopped,
    DshPhoneStatus.timedOut => appL10n.systemActionsResultTimeout,
    DshPhoneStatus.failed => switch (code) {
      'unsupported' => appL10n.systemActionsResultUnsupported,
      'not_foreground' => appL10n.systemActionsResultOffScreen,
      'native_unavailable' || 'owner_retired' || 'closed' => appL10n.systemActionsResultUnavailable,
      'reminder_refused' when !AppLocale.isChinese => appL10n.harmonyReminderRefused,
      // The native side's own reason says which part of it; it only has Chinese.
      _ => !AppLocale.isChinese ? appL10n.systemActionsResultNotRun : message,
    },
  };
}
