// Generic speech-output settings and fetching for read-aloud and voice calls.
// Persisted key names remain unchanged; removed companion preferences are not
// read or cleaned here.

import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'dart:math';
import 'dart:typed_data';

import 'package:dsh_client/dsh_client.dart' show DshHttpAbort;
import 'package:flutter/foundation.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:http/http.dart' as http;
import 'package:shared_preferences/shared_preferences.dart';

import 'deepseek_speech.dart';

enum SpeechVoiceSource { deepseek, system, preset, openai, custom }

const speechVoiceStyleDefault = '用自然、温柔、带一点俏皮的少女语气说，像在陪朋友聊天。';

typedef SpeechPresetVoice = ({String id, String? kind});

@immutable
class SpeechVoicePreset {
  const SpeechVoicePreset({
    required this.id,
    required this.name,
    required this.site,
    required this.voices,
    required this.build,
    this.styled = false,
    this.clones = false,
  });

  final String id;
  final String name;
  final String site;
  final List<SpeechPresetVoice> voices;
  final bool styled;
  final bool clones;
  final SpeechVoiceSettings Function(SpeechVoiceSettings base, String key, String voice, String style) build;
}

String _jsonText(Object value) => jsonEncode(value);

final speechVoicePresets = <SpeechVoicePreset>[
  SpeechVoicePreset(
    id: 'mimo',
    name: '小米 MiMo',
    site: 'platform.xiaomimimo.com',
    styled: true,
    clones: true,
    voices: const [
      (id: '冰糖', kind: 'f'),
      (id: '茉莉', kind: 'f'),
      (id: '苏打', kind: 'm'),
      (id: '白桦', kind: 'm'),
      (id: 'mimo_default', kind: null),
      (id: 'Mia', kind: 'f'),
      (id: 'Chloe', kind: 'f'),
      (id: 'Milo', kind: 'm'),
      (id: 'Dean', kind: 'm'),
    ],
    build: (base, key, voice, style) => base.copyWith(
      source: SpeechVoiceSource.custom,
      customUrl: 'https://api.xiaomimimo.com/v1/chat/completions',
      customPost: true,
      customHeaders: 'api-key: $key\nAuthorization: Bearer $key',
      customBody: _jsonText({
        'model': voice.startsWith('data:') ? 'mimo-v2.5-tts-voiceclone' : 'mimo-v2.5-tts',
        'messages': [
          {'role': 'user', 'content': style},
          {'role': 'assistant', 'content': '{text}'},
        ],
        'audio': {'format': 'wav', 'voice': voice},
      }),
      customField: 'choices.0.message.audio.data',
    ),
  ),
  SpeechVoicePreset(
    id: 'openai',
    name: 'OpenAI',
    site: 'platform.openai.com',
    styled: true,
    voices: const [
      (id: 'coral', kind: null),
      (id: 'nova', kind: null),
      (id: 'shimmer', kind: null),
      (id: 'sage', kind: null),
      (id: 'alloy', kind: null),
      (id: 'ash', kind: null),
      (id: 'ballad', kind: null),
      (id: 'echo', kind: null),
      (id: 'fable', kind: null),
      (id: 'onyx', kind: null),
      (id: 'verse', kind: null),
    ],
    build: (base, key, voice, style) => base.copyWith(
      source: SpeechVoiceSource.openai,
      openaiBase: 'https://api.openai.com/v1',
      openaiKey: key,
      openaiModel: 'gpt-4o-mini-tts',
      openaiVoice: voice,
      openaiInstructions: style,
    ),
  ),
  SpeechVoicePreset(
    id: 'siliconflow',
    name: '硅基流动',
    site: 'cloud.siliconflow.cn',
    voices: const [
      (id: 'claire', kind: 'f'),
      (id: 'diana', kind: 'f'),
      (id: 'anna', kind: 'f'),
      (id: 'bella', kind: 'f'),
      (id: 'alex', kind: 'm'),
      (id: 'benjamin', kind: 'm'),
      (id: 'charles', kind: 'm'),
      (id: 'david', kind: 'm'),
    ],
    build: (base, key, voice, style) => base.copyWith(
      source: SpeechVoiceSource.openai,
      openaiBase: 'https://api.siliconflow.cn/v1',
      openaiKey: key,
      openaiModel: 'FunAudioLLM/CosyVoice2-0.5B',
      openaiVoice: voice.contains(':') ? voice : 'FunAudioLLM/CosyVoice2-0.5B:$voice',
      openaiInstructions: '',
    ),
  ),
  SpeechVoicePreset(
    id: 'bailian',
    name: '阿里云百炼',
    site: 'bailian.console.aliyun.com',
    voices: const [
      (id: 'Cherry', kind: 'f'),
      (id: 'Ethan', kind: 'm'),
      (id: 'Jennifer', kind: 'f'),
      (id: 'Ryan', kind: 'm'),
    ],
    build: (base, key, voice, style) => base.copyWith(
      source: SpeechVoiceSource.custom,
      customUrl: 'https://dashscope.aliyuncs.com/api/v1/services/aigc/multimodal-generation/generation',
      customPost: true,
      customHeaders: 'Authorization: Bearer $key',
      customBody: _jsonText({
        'model': 'qwen3-tts-flash',
        'input': {'text': '{text}', 'voice': voice},
      }),
      customField: 'output.audio.url',
    ),
  ),
];

SpeechVoicePreset speechVoicePreset(String id) =>
    speechVoicePresets.firstWhere((p) => p.id == id, orElse: () => speechVoicePresets.first);

@immutable
class SpeechVoiceSettings {
  const SpeechVoiceSettings({
    this.on = false,
    this.follow = false,
    this.source = SpeechVoiceSource.system,
    this.deepseekVoice = 'stella',
    this.preset = 'mimo',
    this.presetKeys = const {},
    this.presetVoices = const {},
    this.presetStyle = '',
    this.cloneOn = false,
    this.cloneSample = '',
    this.openaiBase = 'https://api.openai.com/v1',
    this.openaiKey = '',
    this.openaiModel = 'gpt-4o-mini-tts',
    this.openaiVoice = 'alloy',
    this.openaiInstructions = '',
    this.customUrl = '',
    this.customPost = true,
    this.customHeaders = '',
    this.customBody = '{"text": "{text}"}',
    this.customField = '',
  });

  final bool on;
  final bool follow;
  final SpeechVoiceSource source;
  final String deepseekVoice;
  final String preset;
  final Map<String, String> presetKeys;
  final Map<String, String> presetVoices;
  final String presetStyle;
  final bool cloneOn;
  final String cloneSample;
  final String openaiBase;
  final String openaiKey;
  final String openaiModel;
  final String openaiVoice;
  final String openaiInstructions;
  final String customUrl;
  final bool customPost;
  final String customHeaders;
  final String customBody;
  final String customField;

  bool get cloning => source == SpeechVoiceSource.preset && presetInfo.clones && cloneOn;

  SpeechVoicePreset get presetInfo => speechVoicePreset(preset);
  String get presetVoice => presetVoices[presetInfo.id] ?? presetInfo.voices.first.id;
  String get presetKey => presetKeys[presetInfo.id] ?? '';

  SpeechVoiceSettings resolved() {
    if (source != SpeechVoiceSource.preset) return this;
    final style = presetStyle.trim().isEmpty ? speechVoiceStyleDefault : presetStyle.trim();
    return presetInfo.build(this, presetKey.trim(), presetVoice.trim(), style);
  }

  bool get configured => switch (source) {
    SpeechVoiceSource.deepseek || SpeechVoiceSource.system => true,
    SpeechVoiceSource.preset =>
      presetKey.trim().isNotEmpty && (cloning ? cloneSample.isNotEmpty : presetVoice.trim().isNotEmpty),
    SpeechVoiceSource.openai => openaiBase.trim().isNotEmpty && openaiVoice.trim().isNotEmpty,
    SpeechVoiceSource.custom => customUrl.trim().isNotEmpty,
  };

  SpeechVoiceSettings copyWith({
    bool? on,
    bool? follow,
    SpeechVoiceSource? source,
    String? deepseekVoice,
    String? preset,
    Map<String, String>? presetKeys,
    Map<String, String>? presetVoices,
    String? presetStyle,
    bool? cloneOn,
    String? cloneSample,
    String? openaiBase,
    String? openaiKey,
    String? openaiModel,
    String? openaiVoice,
    String? openaiInstructions,
    String? customUrl,
    bool? customPost,
    String? customHeaders,
    String? customBody,
    String? customField,
  }) => SpeechVoiceSettings(
    on: on ?? this.on,
    follow: follow ?? this.follow,
    source: source ?? this.source,
    deepseekVoice: deepseekVoice ?? this.deepseekVoice,
    preset: preset ?? this.preset,
    presetKeys: presetKeys ?? this.presetKeys,
    presetVoices: presetVoices ?? this.presetVoices,
    presetStyle: presetStyle ?? this.presetStyle,
    cloneOn: cloneOn ?? this.cloneOn,
    cloneSample: cloneSample ?? this.cloneSample,
    openaiBase: openaiBase ?? this.openaiBase,
    openaiKey: openaiKey ?? this.openaiKey,
    openaiModel: openaiModel ?? this.openaiModel,
    openaiVoice: openaiVoice ?? this.openaiVoice,
    openaiInstructions: openaiInstructions ?? this.openaiInstructions,
    customUrl: customUrl ?? this.customUrl,
    customPost: customPost ?? this.customPost,
    customHeaders: customHeaders ?? this.customHeaders,
    customBody: customBody ?? this.customBody,
    customField: customField ?? this.customField,
  );

  Map<String, Object?> plain() => {
    'follow': follow,
    'source': source.name,
    'deepseekVoice': deepseekVoice,
    'preset': preset,
    'presetVoices': presetVoices,
    'presetStyle': presetStyle,
    'cloneOn': cloneOn,
    'cloneSample': cloneSample,
    'openaiBase': openaiBase,
    'openaiModel': openaiModel,
    'openaiVoice': openaiVoice,
    'customUrl': customUrl,
    'customPost': customPost,
    'customBody': customBody,
    'customField': customField,
  };

  static SpeechVoiceSettings fromPlain(
    Object? json, {
    bool on = false,
    SpeechVoiceSettings defaults = const SpeechVoiceSettings(),
  }) {
    if (json is! Map) return defaults.copyWith(on: on);
    String text(String key, String fallback) => json[key] is String ? json[key] as String : fallback;
    final voices = json['presetVoices'];
    final d = defaults;
    return SpeechVoiceSettings(
      on: on,
      follow: json['follow'] == true,
      source: SpeechVoiceSource.values.asNameMap()[json['source']] ?? d.source,
      deepseekVoice: deepSeekVoices.contains(json['deepseekVoice']) ? json['deepseekVoice'] as String : d.deepseekVoice,
      preset: text('preset', d.preset),
      presetVoices: {
        if (voices is Map)
          for (final MapEntry(:key, :value) in voices.entries)
            if (key is String && value is String) key: value,
      },
      presetStyle: text('presetStyle', d.presetStyle),
      cloneOn: json['cloneOn'] == true,
      cloneSample: text('cloneSample', d.cloneSample),
      openaiBase: text('openaiBase', d.openaiBase),
      openaiModel: text('openaiModel', d.openaiModel),
      openaiVoice: text('openaiVoice', d.openaiVoice),
      customUrl: text('customUrl', d.customUrl),
      customPost: json['customPost'] is bool ? json['customPost'] as bool : d.customPost,
      customBody: text('customBody', d.customBody),
      customField: text('customField', d.customField),
    );
  }
}

class VoiceSettingsKeys {
  const VoiceSettingsKeys({
    required this.on,
    required this.plain,
    required this.openaiKey,
    required this.headers,
    required this.presetKeys,
  });

  final String on;
  final String plain;
  final String openaiKey;
  final String headers;
  final String presetKeys;
}

const speechVoiceKeys = VoiceSettingsKeys(
  on: 'speech_voice_enabled',
  plain: 'speech_voice_v1',
  openaiKey: 'speech_voice_openai_key',
  headers: 'speech_voice_custom_headers',
  presetKeys: 'speech_voice_preset_keys',
);

abstract class VoiceOutputSettingsController extends Notifier<SpeechVoiceSettings?> {
  static const _secure = FlutterSecureStorage();

  VoiceSettingsKeys get keys;
  SpeechVoiceSettings get defaults;

  String get _onKey => keys.on;
  String get _plainKey => keys.plain;
  String get _openaiKeyKey => keys.openaiKey;
  String get _headersKey => keys.headers;
  String get _presetKeysKey => keys.presetKeys;

  @override
  SpeechVoiceSettings? build() {
    _loaded = _load();
    return null;
  }

  late Future<void> _loaded;

  Future<SpeechVoiceSettings> ready() async {
    await _loaded;
    return state ?? defaults;
  }

  Future<void> _load() async {
    try {
      final prefs = await SharedPreferences.getInstance();
      final raw = prefs.getString(_plainKey);
      var settings = SpeechVoiceSettings.fromPlain(
        raw == null ? null : jsonDecode(raw),
        on: prefs.getBool(_onKey) ?? defaults.on,
        defaults: defaults,
      );
      try {
        final keys = await _secure.read(key: _presetKeysKey);
        final decoded = keys == null ? null : jsonDecode(keys);
        settings = settings.copyWith(
          openaiKey: await _secure.read(key: _openaiKeyKey) ?? '',
          customHeaders: await _secure.read(key: _headersKey) ?? '',
          presetKeys: {
            if (decoded is Map)
              for (final MapEntry(:key, :value) in decoded.entries)
                if (key is String && value is String) key: value,
          },
        );
      } on Object {
        // No secure storage: no keys, nothing else lost.
      }
      if (ref.mounted && state == null) state = settings;
    } on Object {
      if (ref.mounted && state == null) state = defaults;
    }
  }

  Future<void> update(SpeechVoiceSettings next) async {
    final before = state;
    state = next;
    final prefs = await SharedPreferences.getInstance();
    if (before?.on != next.on) await prefs.setBool(_onKey, next.on);
    await prefs.setString(_plainKey, jsonEncode(next.plain()));
    try {
      if (before?.openaiKey != next.openaiKey) await _secure.write(key: _openaiKeyKey, value: next.openaiKey);
      if (before?.customHeaders != next.customHeaders) await _secure.write(key: _headersKey, value: next.customHeaders);
      if (!mapEquals(before?.presetKeys, next.presetKeys)) {
        await _secure.write(key: _presetKeysKey, value: jsonEncode(next.presetKeys));
      }
    } on Object {
      // Kept for this run only.
    }
  }
}

class SpeechVoiceSettingsController extends VoiceOutputSettingsController {
  @override
  VoiceSettingsKeys get keys => speechVoiceKeys;

  @override
  SpeechVoiceSettings get defaults => const SpeechVoiceSettings(source: SpeechVoiceSource.deepseek);
}

final speechVoiceSettingsProvider = NotifierProvider<SpeechVoiceSettingsController, SpeechVoiceSettings?>(
  SpeechVoiceSettingsController.new,
);

class SpeechVoiceError implements Exception {
  const SpeechVoiceError(this.reason);

  final String reason;

  @override
  String toString() => 'SpeechVoiceError($reason)';
}

@immutable
class SpeechVoiceAudio {
  const SpeechVoiceAudio(this.bytes, this.ext);

  final Uint8List bytes;
  final String ext;
}

String speechAudioKind(Uint8List bytes) {
  bool at(int i, List<int> magic) =>
      bytes.length >= i + magic.length && Iterable<int>.generate(magic.length).every((k) => bytes[i + k] == magic[k]);
  if (at(0, ascii.encode('RIFF')) && at(8, ascii.encode('WAVE'))) return 'wav';
  if (at(0, ascii.encode('ID3')) || (bytes.length > 1 && bytes[0] == 0xFF && (bytes[1] & 0xE0) == 0xE0)) return 'mp3';
  if (at(0, ascii.encode('OggS'))) return 'ogg';
  if (at(0, ascii.encode('fLaC'))) return 'flac';
  if (at(4, ascii.encode('ftyp'))) return 'm4a';
  return 'bin';
}

Future<SpeechVoiceAudio> fetchSpeechVoice(
  SpeechVoiceSettings settings,
  String text,
  http.Client client, {
  Duration timeout = const Duration(seconds: 20),
  DeepSeekSpeechResolver? deepseek,
}) async {
  if (settings.source == SpeechVoiceSource.deepseek) {
    return fetchDeepSeekSpeechVoice(settings, text, deepseek, timeout: timeout);
  }
  if (settings.cloning) {
    final voice = await speechCloneVoice(settings.cloneSample);
    settings = settings.copyWith(presetVoices: {...settings.presetVoices, settings.preset: voice});
  }
  settings = settings.resolved();
  final http.Response response;
  try {
    response = await switch (settings.source) {
      SpeechVoiceSource.openai => client.post(
        Uri.parse('${settings.openaiBase.trim().replaceAll(RegExp(r'/+$'), '')}/audio/speech'),
        headers: {
          'content-type': 'application/json',
          if (settings.openaiKey.trim().isNotEmpty) 'authorization': 'Bearer ${settings.openaiKey.trim()}',
        },
        body: jsonEncode({
          'model': settings.openaiModel.trim(),
          'input': text,
          'voice': settings.openaiVoice.trim(),
          'response_format': 'wav',
          if (settings.openaiInstructions.trim().isNotEmpty) 'instructions': settings.openaiInstructions.trim(),
        }),
      ),
      SpeechVoiceSource.custom => _custom(settings, text, client),
      SpeechVoiceSource.deepseek ||
      SpeechVoiceSource.system ||
      SpeechVoiceSource.preset => throw const SpeechVoiceError('system voice is not fetched'),
    }.timeout(timeout);
  } on TimeoutException {
    throw const SpeechVoiceError('timeout');
  } on SpeechVoiceError {
    rethrow;
  } on Object catch (error) {
    throw SpeechVoiceError(error.toString().split('\n').first);
  }
  if (response.statusCode != 200) {
    final note = utf8.decode(response.bodyBytes.take(160).toList(), allowMalformed: true).replaceAll('\n', ' ').trim();
    throw SpeechVoiceError('HTTP ${response.statusCode}${note.isEmpty ? '' : ' $note'}');
  }
  var bytes = response.bodyBytes;
  final field = settings.source == SpeechVoiceSource.custom ? settings.customField.trim() : '';
  if (field.isNotEmpty) bytes = await _fromJson(bytes, field, client, timeout);
  final kind = speechAudioKind(bytes);
  if (kind == 'bin' && bytes.isNotEmpty && (bytes.first == 0x7B || bytes.first == 0x3C)) {
    throw const SpeechVoiceError('not audio');
  }
  if (bytes.isEmpty) throw const SpeechVoiceError('empty reply');
  return SpeechVoiceAudio(bytes, kind);
}

Future<SpeechVoiceAudio> fetchDeepSeekSpeechVoice(
  SpeechVoiceSettings settings,
  String text,
  DeepSeekSpeechResolver? resolve, {
  Duration timeout = const Duration(seconds: 20),
  Stream<void>? stopped,
}) async {
  final retired = Completer<SpeechVoiceAudio>();
  final abort = stopped == null ? null : DshHttpAbort();
  DeepSeekSpeech? owner;
  StreamIterator<Uint8List>? chunks;
  void release() {
    final speech = owner;
    owner = null;
    speech?.close();
    chunks?.cancel().ignore();
    chunks = null;
  }

  final stop = stopped?.listen((_) {
    if (retired.isCompleted) return;
    retired.completeError(const SpeechVoiceError('cancelled'));
    abort!.abort();
    release();
  });
  Future<SpeechVoiceAudio> collect() async {
    final speech = resolve is CancellableDeepSeekSpeechResolver ? await resolve(abort: abort) : await resolve?.call();
    if (retired.isCompleted) {
      speech?.close();
      throw const SpeechVoiceError('cancelled');
    }
    if (speech == null) throw const SpeechVoiceError('no-deepseek');
    owner = speech;
    final pcm = BytesBuilder(copy: false);
    final reader = chunks = StreamIterator(speech.synthesize(text, voice: settings.deepseekVoice));
    while (await reader.moveNext().timeout(timeout)) {
      pcm.add(reader.current);
    }
    if (pcm.isEmpty) throw const SpeechVoiceError('empty reply');
    return SpeechVoiceAudio(deepSeekWav(pcm.takeBytes()), 'wav');
  }

  try {
    return await Future.any([collect(), if (stop != null) retired.future]);
  } on DeepSeekSpeechError catch (error) {
    throw SpeechVoiceError('deepseek ${error.failure.name}${error.detail.isEmpty ? '' : ' ${error.detail}'}');
  } on TimeoutException {
    throw const SpeechVoiceError('timeout');
  } finally {
    await stop?.cancel();
    release();
  }
}

Future<http.Response> _custom(SpeechVoiceSettings settings, String text, http.Client client) {
  final url = Uri.parse(settings.customUrl.trim().replaceAll('{text}', Uri.encodeQueryComponent(text)));
  final headers = <String, String>{};
  for (final line in const LineSplitter().convert(settings.customHeaders)) {
    final colon = line.indexOf(':');
    if (colon <= 0) continue;
    headers[line.substring(0, colon).trim()] = line.substring(colon + 1).trim();
  }
  if (!settings.customPost) return client.get(url, headers: headers);
  final escaped = jsonEncode(text);
  final body = settings.customBody.replaceAll('{text}', escaped.substring(1, escaped.length - 1));
  headers.putIfAbsent('content-type', () => 'application/json');
  return client.post(url, headers: headers, body: body);
}

Future<Uint8List> _fromJson(Uint8List body, String path, http.Client client, Duration timeout) async {
  Object? node;
  try {
    node = jsonDecode(utf8.decode(body));
  } on FormatException {
    throw const SpeechVoiceError('reply is not JSON');
  }
  for (final step in path.split('.')) {
    final index = int.tryParse(step);
    if (node is Map && node.containsKey(step)) {
      node = node[step];
    } else if (node is List && index != null && index >= 0 && index < node.length) {
      node = node[index];
    } else {
      throw SpeechVoiceError('no field $path');
    }
  }
  if (node is! String || node.isEmpty) throw SpeechVoiceError('no field $path');
  if (node.startsWith('http://') || node.startsWith('https://')) {
    try {
      final audio = await client.get(Uri.parse(node)).timeout(timeout);
      if (audio.statusCode != 200) throw SpeechVoiceError('HTTP ${audio.statusCode} for the audio link');
      return audio.bodyBytes;
    } on TimeoutException {
      throw const SpeechVoiceError('timeout');
    }
  }
  final data = node.contains(',') && node.startsWith('data:') ? node.substring(node.indexOf(',') + 1) : node;
  try {
    return base64.decode(base64.normalize(data.replaceAll(RegExp(r'\s'), '')));
  } on FormatException {
    throw SpeechVoiceError('field $path is neither base64 nor a link');
  }
}

const speechCloneMaxBytes = 7 * 1024 * 1024;
String? _cloneKey;
String? _cloneUri;

Future<String> speechCloneVoice(String path) async {
  final file = File(path);
  final FileStat stat;
  try {
    stat = await file.stat();
  } on FileSystemException {
    throw const SpeechVoiceError('recording missing');
  }
  if (stat.type != FileSystemEntityType.file) throw const SpeechVoiceError('recording missing');
  final key = '$path:${stat.size}:${stat.modified.millisecondsSinceEpoch}';
  if (key == _cloneKey && _cloneUri != null) return _cloneUri!;
  final bytes = await file.readAsBytes();
  final mime = switch (speechAudioKind(bytes)) {
    'wav' => 'audio/wav',
    'mp3' => 'audio/mpeg',
    _ => throw const SpeechVoiceError('recording is not mp3 or wav'),
  };
  _cloneKey = key;
  return _cloneUri = 'data:$mime;base64,${base64.encode(bytes)}';
}

Future<File> speechKeepRecording(Stream<List<int>> bytes, Directory folder) async {
  await folder.create(recursive: true);
  final incoming = File('${folder.path}/voice-sample.part');
  try {
    final sink = incoming.openWrite();
    var size = 0;
    try {
      await for (final chunk in bytes) {
        size += chunk.length;
        if (size > speechCloneMaxBytes) throw const SpeechVoiceError('too-large');
        sink.add(chunk);
      }
    } finally {
      await sink.close();
    }
    final head = await incoming.openRead(0, 16).fold<List<int>>([], (all, part) => all..addAll(part));
    final ext = switch (speechAudioKind(Uint8List.fromList(head))) {
      'wav' => 'wav',
      'mp3' => 'mp3',
      _ => throw const SpeechVoiceError('not-audio'),
    };
    for (final old in ['wav', 'mp3']) {
      final previous = File('${folder.path}/voice-sample.$old');
      if (await previous.exists()) await previous.delete();
    }
    return await incoming.rename('${folder.path}/voice-sample.$ext');
  } finally {
    if (await incoming.exists()) await incoming.delete();
  }
}

Duration? speechRecordingLength(Uint8List head, int size) {
  if (speechAudioKind(head) != 'wav' || head.length < 32) return null;
  final data = ByteData.sublistView(head);
  final byteRate = data.getUint32(28, Endian.little);
  if (byteRate == 0) return null;
  return Duration(milliseconds: (size - 44) * 1000 ~/ byteRate);
}

/// Loudness frames for visualisation; null unless the WAV is 16-bit PCM.
List<double>? speechLoudness(Uint8List wav, {int frameMs = 40}) {
  if (speechAudioKind(wav) != 'wav') return null;
  final data = ByteData.sublistView(wav);
  int? channels;
  int? rate;
  int? bits;
  var offset = 12;
  int? start;
  int? length;
  while (offset + 8 <= wav.length) {
    final id = ascii.decode(wav.sublist(offset, offset + 4), allowInvalid: true);
    var size = data.getUint32(offset + 4, Endian.little);
    final body = offset + 8;
    if (id == 'fmt ' && body + 16 <= wav.length) {
      if (data.getUint16(body, Endian.little) != 1) return null;
      channels = data.getUint16(body + 2, Endian.little);
      rate = data.getUint32(body + 4, Endian.little);
      bits = data.getUint16(body + 14, Endian.little);
    } else if (id == 'data') {
      start = body;
      if (size == 0 || size == 0xFFFFFFFF || body + size > wav.length) size = wav.length - body;
      length = size;
      break;
    }
    offset = body + size + (size.isOdd ? 1 : 0);
  }
  if (channels == null || rate == null || bits != 16 || start == null || length == null || channels == 0) return null;
  final frameSamples = max(1, rate * frameMs ~/ 1000);
  final stride = frameSamples * channels;
  final levels = <double>[];
  var peak = 0;
  final pcm = <int>[];
  for (var at = start; at + 1 < start + length; at += 2) {
    final value = data.getInt16(at, Endian.little).abs();
    pcm.add(value);
    if (value > peak) peak = value;
  }
  if (peak == 0) return List.filled((pcm.length / stride).ceil(), 0);
  for (var at = 0; at < pcm.length; at += stride) {
    var framePeak = 0;
    for (var i = at; i < min(at + stride, pcm.length); i++) {
      if (pcm[i] > framePeak) framePeak = pcm[i];
    }
    levels.add(framePeak / peak);
  }
  return levels;
}
