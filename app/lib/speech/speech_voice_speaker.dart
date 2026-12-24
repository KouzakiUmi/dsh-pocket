// Generic sentence-by-sentence speech output for read-aloud and voice calls.
// The native MethodChannel name is retained for compatibility with existing
// Android/iOS/HarmonyOS implementations.

import 'dart:async';
import 'dart:collection';
import 'dart:io';
import 'dart:math';

import 'package:file_picker/file_picker.dart';
import 'package:flutter/services.dart';
import 'package:flutter/widgets.dart' show CharacterRange;
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:http/http.dart' as http;
import 'package:path_provider/path_provider.dart';

import '../state/android_features.dart';
import 'deepseek_speech.dart';
import 'speech_audio.dart';
import 'speech_out.dart';
import 'speech_voice.dart';

enum SpeechVoiceEventType { start, range, done, stopped, error, fallback }

class SpeechVoiceEvent {
  const SpeechVoiceEvent(this.type, this.id, {this.start, this.end, this.loudness});

  final SpeechVoiceEventType type;
  final String id;
  final int? start;
  final int? end;
  final List<double>? loudness;
}

class SpeechVoice {
  SpeechVoice([MethodChannel? channel]) : _channel = channel ?? const MethodChannel('dsh/companion_voice') {
    _channel.setMethodCallHandler(_heard);
  }

  final MethodChannel _channel;
  final _events = StreamController<SpeechVoiceEvent>.broadcast();

  static const pitch = 1.12;
  static const rate = 1.0;

  Stream<SpeechVoiceEvent> get events => _events.stream;

  Future<void> _heard(MethodCall call) async {
    if (call.method != 'event') return;
    final args = call.arguments;
    if (args is! Map) return;
    final type = SpeechVoiceEventType.values.asNameMap()[args['type']];
    final id = args['id'];
    if (type == null || id is! String) return;
    _events.add(
      SpeechVoiceEvent(type, id, start: (args['start'] as num?)?.toInt(), end: (args['end'] as num?)?.toInt()),
    );
  }

  Future<bool> ready({String language = 'zh-CN'}) async {
    try {
      return await _channel.invokeMethod<bool>('ready', {'language': language}) ?? false;
    } on Object {
      return false;
    }
  }

  Future<bool> speak(String id, String text, {bool flush = false, bool ohosCall = false}) async {
    try {
      return await _channel.invokeMethod<bool>('speak', {
            'id': id,
            'text': text,
            'flush': flush,
            'pitch': pitch,
            'rate': rate,
            if (Platform.operatingSystem == 'ohos' && ohosCall) 'call': true,
          }) ??
          false;
    } on Object {
      return false;
    }
  }

  Future<bool> play(String id, String path) async {
    try {
      return await _channel.invokeMethod<bool>('play', {'id': id, 'path': path}) ?? false;
    } on Object {
      return false;
    }
  }

  Future<void> stop() async {
    try {
      await _channel.invokeMethod<void>('stop');
    } on Object {
      // Nothing was speaking, or there is no engine.
    }
  }

  void dispose() => unawaited(_events.close());
}

final speechVoiceProvider = Provider<SpeechVoice>((ref) {
  final voice = SpeechVoice();
  ref.onDispose(voice.dispose);
  return voice;
});

final speechVoiceClientProvider = Provider<http.Client Function()>((ref) => http.Client.new);
final speechVoiceFolderProvider = Provider<Future<Directory> Function()>((ref) => getTemporaryDirectory);
final speechVoiceSampleFolderProvider = Provider<Future<Directory> Function()>(
  (ref) =>
      () async => Directory('${(await getApplicationSupportDirectory()).path}/speech'),
);
final speechVoicePickerProvider = Provider<Future<(Stream<List<int>>, int?)?> Function()>(
  (ref) => () async {
    final picked = await FilePicker.pickFile(type: FileType.audio);
    if (picked == null) return null;
    return (picked.readAsByteStream(), picked.lengthSync());
  },
);

class _Line {
  _Line(this.id, this.text, this.generation, this.audio);

  final String id;
  final String text;
  final int generation;
  final Future<SpeechVoiceAudio?> audio;
}

class _VoiceDownload extends http.BaseClient {
  _VoiceDownload(this.client);

  final http.Client client;
  final cancelled = Completer<void>();
  bool _closed = false;

  @override
  Future<http.StreamedResponse> send(http.BaseRequest request) {
    if (_closed) throw const SpeechVoiceError('cancelled');
    return client.send(request);
  }

  void cancel() {
    cancelled.complete();
    close();
  }

  @override
  void close() {
    if (_closed) return;
    _closed = true;
    client.close();
  }
}

class SpeechSpeaker {
  SpeechSpeaker(
    this._voice,
    this._client,
    this._folder, [
    this._deepseek,
    this._ohosCall,
    this._ohosOutput,
    this._ohos = false,
  ]) {
    _native = _voice.events.listen(_heard);
  }

  final SpeechVoice _voice;
  final http.Client Function() _client;
  final Future<Directory> Function() _folder;
  final DeepSeekSpeechResolver? _deepseek;
  final bool Function()? _ohosCall;
  final Object? Function()? _ohosOutput;
  final bool _ohos;
  late final StreamSubscription<SpeechVoiceEvent> _native;
  final _events = StreamController<SpeechVoiceEvent>.broadcast();

  SpeechVoiceSettings _settings = const SpeechVoiceSettings();
  final _stops = StreamController<void>.broadcast(sync: true);
  bool _phoneReady = false;
  Future<void> _phoneLines = Future.value();
  int _generation = 0;
  static int _previews = 0;
  static const _fallbackPrefix = 'speech-fallback-';
  static int _fallbackSerial = 0;
  void Function(SpeechVoiceEvent)? _fallbackReceipt;
  bool _pumping = false;
  final _queue = Queue<_Line>();
  final _downloads = <_VoiceDownload>{};
  final _ends = <String, Completer<void>>{};
  final _loudness = <String, List<double>>{};
  final _files = <String, File>{};
  var _cut = Completer<void>();

  String? lastError;

  Stream<SpeechVoiceEvent> get events => _events.stream;
  Stream<void> get stops => _stops.stream;

  set settings(SpeechVoiceSettings next) {
    if (next.source != _settings.source) stop();
    _settings = next;
  }

  Future<bool> ready(SpeechVoiceSettings next) async {
    settings = next;
    if (next.source == SpeechVoiceSource.system) return _phoneReady = await _voice.ready();
    unawaited(_voice.ready().then((ok) => _phoneReady = ok));
    if (next.source == SpeechVoiceSource.deepseek) {
      final speech = await _deepseek?.call();
      speech?.close();
      return speech != null;
    }
    return next.configured;
  }

  Future<bool> warmPhone() async => _phoneReady = await _voice.ready();

  void speak(String id, String text, {bool flush = false}) {
    if (flush) stop();
    if (_settings.source == SpeechVoiceSource.system) {
      final generation = _generation;
      final ohosCall = _ohosCall?.call() ?? false;
      final ohosOutput = _ohosOutput?.call();
      _phoneLines = _phoneLines.then((_) async {
        if (generation != _generation) return;
        if (!_phoneReady) await warmPhone();
        if (generation != _generation || (_ohosOutput != null && !identical(ohosOutput, _ohosOutput()))) return;
        final accepted = await _voice.speak(id, text, flush: flush, ohosCall: ohosCall);
        if (!accepted && generation == _generation && !_events.isClosed) {
          _events.add(SpeechVoiceEvent(SpeechVoiceEventType.error, id));
        }
      });
      return;
    }
    _queue.add(_Line(id, text, _generation, _fetch(_settings, text)));
    unawaited(_pump());
  }

  void stop() {
    _generation++;
    _phoneLines = Future.value();
    _queue.clear();
    for (final download in _downloads) {
      download.cancel();
    }
    _downloads.clear();
    for (final end in _ends.values) {
      if (!end.isCompleted) end.complete();
    }
    _ends.clear();
    if (!_cut.isCompleted) _cut.complete();
    _cut = Completer<void>();
    if (!_stops.isClosed) _stops.add(null);
    unawaited(_voice.stop());
  }

  Future<String?> preview(SpeechVoiceSettings next, String text) async {
    settings = next;
    stop();
    final generation = _generation;
    final id = 'preview-${++_previews}';
    if (next.source == SpeechVoiceSource.system) {
      final ready = await _voice.ready();
      if (generation != _generation) return 'cancelled';
      if (!ready) return 'no-phone-voice';
      final accepted = await _voice.speak(id, text, flush: true);
      if (generation != _generation) return 'cancelled';
      return accepted ? null : 'no-phone-voice';
    }
    if (!next.configured) return 'not-set-up';
    if (_ohos) return lastError = 'unsupported voice format';
    try {
      final audio = await _download(next, text);
      if (generation != _generation) return 'cancelled';
      final file = await _write(id, audio);
      _files[id] = file;
      if (generation != _generation) return 'cancelled';
      final accepted = await _voice.play(id, file.path);
      if (generation != _generation) return 'cancelled';
      return accepted ? null : 'cannot play ${audio.ext}';
    } on SpeechVoiceError catch (error) {
      return generation == _generation ? error.reason : 'cancelled';
    } finally {
      _finish(id);
    }
  }

  Future<SpeechVoiceAudio?> _fetch(SpeechVoiceSettings settings, String text) async {
    if (_ohos) {
      lastError = 'unsupported voice format';
      return null;
    }
    final generation = _generation;
    try {
      final audio = await _download(settings, text);
      if (generation == _generation) lastError = null;
      return audio;
    } on SpeechVoiceError catch (error) {
      if (generation == _generation) lastError = error.reason;
      return null;
    }
  }

  Future<SpeechVoiceAudio> _download(SpeechVoiceSettings settings, String text) async {
    if (settings.source == SpeechVoiceSource.deepseek) {
      try {
        return await fetchDeepSeekSpeechVoice(settings, text, _deepseek, stopped: _stops.stream);
      } on http.ClientException catch (error) {
        throw SpeechVoiceError(error.message);
      }
    }
    final download = _VoiceDownload(_client());
    try {
      final audio = fetchSpeechVoice(settings, text, download);
      _downloads.add(download);
      return await Future.any([
        audio,
        download.cancelled.future.then<SpeechVoiceAudio>((_) => throw const SpeechVoiceError('cancelled')),
      ]);
    } on http.ClientException catch (error) {
      throw SpeechVoiceError(error.message);
    } finally {
      _downloads.remove(download);
      download.close();
    }
  }

  Future<File> _write(String id, SpeechVoiceAudio audio) async {
    final file = File('${(await _folder()).path}/speech-voice-$id.${audio.ext}');
    await file.writeAsBytes(audio.bytes, flush: true);
    return file;
  }

  Future<void> _pump() async {
    if (_pumping) return;
    _pumping = true;
    try {
      while (_queue.isNotEmpty) {
        final line = _queue.removeFirst();
        if (line.generation != _generation) continue;
        final cut = _cut.future;
        SpeechVoiceAudio? audio;
        await Future.any([line.audio.then<void>((a) => audio = a), cut]);
        if (line.generation != _generation) continue;
        final end = _ends[line.id] = Completer<void>();
        try {
          var started = false;
          if (audio case final fetched?) {
            try {
              final file = await _write(line.id, fetched);
              _files[line.id] = file;
              if (line.generation != _generation) continue;
              if (fetched.ext == 'wav') {
                if (speechLoudness(fetched.bytes) case final levels?) _loudness[line.id] = levels;
              }
              started = await _voice.play(line.id, file.path);
            } on FileSystemException {
              started = false;
            }
          }
          if (line.generation != _generation) continue;
          if (!started && !_phoneReady) {
            await Future.any([warmPhone(), cut]);
            if (line.generation != _generation) continue;
          }
          if (!started && _phoneReady) {
            _events.add(SpeechVoiceEvent(SpeechVoiceEventType.fallback, line.id));
            if (line.text.length > _systemSpeechLimit) {
              await _speakLongFallback(line);
              continue;
            }
            started = await Future.any([_voice.speak(line.id, line.text), cut.then((_) => false)]);
            if (line.generation != _generation) continue;
          }
          if (!started) {
            _events.add(SpeechVoiceEvent(SpeechVoiceEventType.error, line.id));
          } else {
            await end.future.timeout(const Duration(minutes: 1), onTimeout: () {});
          }
        } finally {
          _finish(line.id);
        }
      }
    } finally {
      _pumping = false;
    }
  }

  Future<void> _speakLongFallback(_Line line) async {
    var announced = false;
    var offset = 0;
    try {
      for (final part in speechSystemSpeechParts(line.text, limit: SpeechChunker().target)) {
        final nativeId = '$_fallbackPrefix${++_fallbackSerial}';
        final end = _ends[line.id] = Completer<void>();
        var result = SpeechVoiceEventType.error;
        void finish(SpeechVoiceEventType type) {
          if (end.isCompleted) return;
          result = type;
          end.complete();
        }

        Timer? watchdog;
        void progress() {
          watchdog?.cancel();
          watchdog = Timer(const Duration(minutes: 1), () => finish(SpeechVoiceEventType.error));
        }

        _fallbackReceipt = (event) {
          if (event.id != nativeId || end.isCompleted || line.generation != _generation) return;
          switch (event.type) {
            case SpeechVoiceEventType.start:
              progress();
              if (announced) return;
              announced = true;
              _events.add(SpeechVoiceEvent(event.type, line.id));
            case SpeechVoiceEventType.range:
              progress();
              _events.add(
                SpeechVoiceEvent(
                  event.type,
                  line.id,
                  start: event.start == null ? null : offset + event.start!,
                  end: event.end == null ? null : offset + event.end!,
                ),
              );
            case SpeechVoiceEventType.done || SpeechVoiceEventType.stopped || SpeechVoiceEventType.error:
              finish(event.type);
            case SpeechVoiceEventType.fallback:
              break;
          }
        };
        progress();
        unawaited(
          _voice.speak(nativeId, part).then((ok) {
            if (!ok) finish(SpeechVoiceEventType.error);
          }),
        );
        await end.future;
        watchdog?.cancel();
        if (line.generation != _generation) {
          if (!_events.isClosed) _events.add(SpeechVoiceEvent(SpeechVoiceEventType.stopped, line.id));
          return;
        }
        if (result != SpeechVoiceEventType.done) {
          _events.add(SpeechVoiceEvent(result, line.id));
          return;
        }
        offset += part.length;
      }
      _events.add(SpeechVoiceEvent(SpeechVoiceEventType.done, line.id));
    } finally {
      _fallbackReceipt = null;
    }
  }

  void _heard(SpeechVoiceEvent event) {
    if (event.id.startsWith(_fallbackPrefix)) {
      _fallbackReceipt?.call(event);
      return;
    }
    switch (event.type) {
      case SpeechVoiceEventType.start:
        _events.add(SpeechVoiceEvent(event.type, event.id, loudness: _loudness[event.id]));
        return;
      case SpeechVoiceEventType.done || SpeechVoiceEventType.stopped || SpeechVoiceEventType.error:
        final end = _ends.remove(event.id);
        if (end != null && !end.isCompleted) end.complete();
      case SpeechVoiceEventType.range || SpeechVoiceEventType.fallback:
        break;
    }
    _events.add(event);
  }

  void _finish(String id) {
    _ends.remove(id);
    _loudness.remove(id);
    final file = _files.remove(id);
    if (file != null) unawaited(file.delete().then((_) {}, onError: (Object _) {}));
  }

  void dispose() {
    stop();
    unawaited(_native.cancel());
    unawaited(_stops.close());
    unawaited(_events.close());
  }
}

final speechSpeakerProvider = Provider<SpeechSpeaker>((ref) {
  if (Platform.operatingSystem == 'ohos') {
    late final OhosSpeechSpeaker speaker;
    speaker = OhosSpeechSpeaker(
      ref.watch(deepSeekSpeechProvider),
      ref.watch(speechAudioProvider),
      SpeechSpeaker(
        ref.watch(speechVoiceProvider),
        ref.watch(speechVoiceClientProvider),
        ref.watch(speechVoiceFolderProvider),
        null,
        () => speaker.systemCall,
        () => speaker.systemOutput,
      ),
    );
    ref.onDispose(speaker.dispose);
    return speaker;
  }
  final speaker = SpeechSpeaker(
    ref.watch(speechVoiceProvider),
    ref.watch(speechVoiceClientProvider),
    ref.watch(speechVoiceFolderProvider),
    ref.watch(deepSeekSpeechProvider),
  );
  ref.onDispose(speaker.dispose);
  return speaker;
});

const _systemSpeechLimit = 3999;
final speechSpokenContent = RegExp(r'[^\s\p{P}\p{Cc}\p{Default_Ignorable_Code_Point}~～]', unicode: true);
final speechSentenceEnd = RegExp(r'[。！？!?…~～]');
final _speechBreaks = RegExp(r'[。！？!?…~～\n\v\f\u2028\u2029]+');
final _speechSelectors = RegExp(r'\p{Variation_Selector}', unicode: true);

Iterable<String> speechSystemSpeechParts(String text, {int limit = _systemSpeechLimit}) sync* {
  for (var start = 0; start < text.length;) {
    var end = text.length;
    if (end - start > limit) {
      end = start + limit;
      final whole = CharacterRange.at(text, end).stringBeforeLength;
      if (whole > start) {
        final stop = speechSentenceEnd.allMatches(text.substring(start, whole)).lastOrNull;
        end = stop == null ? whole : text.length - CharacterRange.at(text, start + stop.end).stringAfterLength;
      } else if ((text.codeUnitAt(end - 1) & 0xfc00) == 0xd800) {
        end--;
      }
    }
    yield text.substring(start, end);
    start = end;
  }
}

int? _extendedStopEnd(String words, int from) {
  final current = CharacterRange.at(words, from);
  final left = current.stringBeforeLength;
  if (left == from || !_speechBreaks.hasMatch(words.substring(left, from))) return null;
  return words.length - current.stringAfterLength;
}

int? speechSpokenPrefixEnd(String words, String queued) {
  if (words.startsWith(queued)) return queued.length;
  if (!_speechSelectors.hasMatch(queued) && !_speechSelectors.hasMatch(words)) return null;
  final old = CharacterRange(queued);
  final current = CharacterRange(words);
  while (old.moveNext()) {
    if (!current.moveNext()) return null;
    if (old.current == current.current) continue;
    if (_speechBreaks.matchAsPrefix(old.current) == null || _speechBreaks.matchAsPrefix(current.current) == null) {
      return null;
    }
    final before = old.current.replaceAll(_speechSelectors, '');
    final after = current.current.replaceAll(_speechSelectors, '');
    if (before != after) return null;
  }
  return words.length - current.stringAfterLength;
}

(String, int) speechSpeakable(String words, int from, {required bool final_}) {
  if (from >= words.length) return ('', words.length.clamp(0, from));
  final extended = _extendedStopEnd(words, from);
  final start = extended ?? CharacterRange.at(words, from).stringBeforeLength;
  final rest = words.substring(start);
  final end = final_ ? rest.length : _speechBreaks.allMatches(rest).lastOrNull?.end;
  if (end == null) return ('', extended == null ? start : from);
  final range = CharacterRange.at(words, start + end);
  if (range.stringBeforeLength == start + end) range.moveBack();
  final stop = _speechBreaks.matchAsPrefix(range.current);
  final to = stop != null ? range.stringBeforeLength + stop.end : words.length - range.stringAfterLength;
  return (to <= start ? '' : words.substring(start, to).trim(), to);
}
