// Generic, bounded ZIP/JSON/PNG validation shared by local theme-pack import
// and export. It intentionally has no dependency on removed feature modules or
// the market pipeline.

import 'dart:convert';
import 'dart:typed_data';

import 'package:archive/archive.dart';
import 'package:image/image.dart' as image;

import 'theme_name_alias.dart';

const packArchiveByteCap = 64 * 1024 * 1024;
const packArchiveExpandedCap = 64 * 1024 * 1024;
const packArchiveEntryCap = 256;
const packJsonDepthCap = 64;

class PackValidationException implements Exception {
  const PackValidationException(this.code, [this.path]);

  final String code;
  final String? path;

  @override
  String toString() => 'PackValidationException($code${path == null ? '' : ': $path'})';
}

void _require(bool condition, String code, [String? path]) {
  if (!condition) throw PackValidationException(code, path);
}

/// A ZIP directory inspected without extracting paths or decompressing entries.
class PackArchive {
  PackArchive._(this._bytes, this._entries, this._centralStart, this._offsets);

  final Uint8List _bytes;
  final Map<String, _PackArchiveEntry> _entries;
  final int _centralStart;
  final List<int> _offsets;

  Set<String> get fileNames => Set.unmodifiable(_entries.keys);

  /// An exact root name, or that name in one enclosing top folder.
  List<String> manifestPaths(String basename) =>
      _entries.keys.where((n) => n == basename || (n.endsWith('/$basename') && n.split('/').length == 2)).toList();

  static PackArchive read(Uint8List bytes) {
    _require(bytes.length <= packArchiveByteCap, 'archive-size');
    try {
      final directory = ZipDirectory();
      final entries = <String, _PackArchiveEntry>{};
      final members = <_PackArchiveEntry>[];
      final aliases = <String>{};
      final offsets = <int>[];
      final data = ByteData.sublistView(bytes);
      var count = 0, expanded = 0, cursor = -1;
      for (final header in directory.headers(InputMemoryStream(bytes), files: false, verify: true)) {
        _require(
          ++count <= packArchiveEntryCap && directory.totalCentralDirectoryEntries <= packArchiveEntryCap,
          'archive-entries',
        );
        _require(
          directory.numberOfThisDisk == 0 &&
              directory.diskWithTheStartOfTheCentralDirectory == 0 &&
              header.diskNumberStart == 0,
          'archive-multidisk',
        );
        if (cursor < 0) cursor = directory.centralDirectoryOffset;
        _require(cursor >= 0 && cursor + 46 <= bytes.length, 'archive-directory');
        final nameLength = data.getUint16(cursor + 28, Endian.little);
        final extraLength = data.getUint16(cursor + 30, Endian.little);
        final commentLength = data.getUint16(cursor + 32, Endian.little);
        _require(
          cursor + 46 + nameLength + extraLength + commentLength <=
              directory.centralDirectoryOffset + directory.centralDirectorySize,
          'archive-directory',
        );
        final rawName = Uint8List.sublistView(bytes, cursor + 46, cursor + 46 + nameLength);
        final name = header.generalPurposeBitFlag & 0x800 != 0
            ? '${_hasUtf8Bom(rawName) ? '\uFEFF' : ''}${utf8.decode(rawName)}'
            : _cp437(rawName);
        cursor += 46 + nameLength + extraLength + commentLength;
        final parts = name.replaceFirst(RegExp(r'/+$'), '').split('/');
        _require(
          name.isNotEmpty &&
              !name.startsWith('/') &&
              !name.contains('\\') &&
              !name.contains('\u0000') &&
              parts.every((p) => p.isNotEmpty && p != '.' && p != '..' && !p.contains(':')),
          'archive-path',
          name,
        );
        _require(aliases.add(packNameAlias(name)), 'archive-duplicate', name);
        final isDirectory = name.endsWith('/');
        final kind = (header.externalFileAttributes >> 16) & 0xf000;
        _require(kind == 0 || kind == (isDirectory ? 0x4000 : 0x8000), 'archive-type', name);
        _require(
          header.generalPurposeBitFlag & 1 == 0 && (header.compressionMethod == 0 || header.compressionMethod == 8),
          'archive-encoding',
          name,
        );
        _require(
          header.uncompressedSize >= 0 && header.uncompressedSize <= packArchiveExpandedCap - expanded,
          'archive-expanded-size',
          name,
        );
        expanded += header.uncompressedSize;
        offsets.add(header.localHeaderOffset);
        final entry = _PackArchiveEntry(header, rawName, name);
        members.add(entry);
        if (!isDirectory) entries[name] = entry;
      }
      _require(directory.filePosition >= 0, 'archive-invalid');
      _require(count == directory.totalCentralDirectoryEntries, 'archive-directory');
      _require(count <= packArchiveEntryCap, 'archive-entries');
      offsets.sort();
      final archive = PackArchive._(bytes, entries, directory.centralDirectoryOffset, offsets);
      for (final entry in members) {
        archive._memberStart(entry);
      }
      return archive;
    } on PackValidationException {
      rethrow;
    } on Object {
      throw const PackValidationException('archive-invalid');
    }
  }

  int _memberStart(_PackArchiveEntry entry) {
    final header = entry.header, path = entry.name;
    final offset = header.localHeaderOffset;
    _require(offset >= 0 && offset <= _bytes.length - 30, 'archive-header', path);
    final data = ByteData.sublistView(_bytes);
    _require(data.getUint32(offset, Endian.little) == 0x04034b50, 'archive-header', path);
    final flags = data.getUint16(offset + 6, Endian.little);
    _require(
      flags & 0x61 == 0 &&
          flags == header.generalPurposeBitFlag &&
          data.getUint16(offset + 8, Endian.little) == header.compressionMethod,
      'archive-encoding',
      path,
    );
    final nameLength = data.getUint16(offset + 26, Endian.little);
    final extraLength = data.getUint16(offset + 28, Endian.little);
    final start = offset + 30 + nameLength + extraLength;
    _require(start <= _centralStart && nameLength == entry.rawName.length, 'archive-member-range', path);
    for (var i = 0; i < nameLength; i++) {
      _require(_bytes[offset + 30 + i] == entry.rawName[i], 'archive-local-name', path);
    }
    final next = _offsets.firstWhere((p) => p > offset, orElse: () => _centralStart);
    _require(
      _offsets.where((p) => p == offset).length == 1 &&
          header.compressedSize >= 0 &&
          header.compressedSize <= next - start &&
          start + header.compressedSize <= _centralStart,
      'archive-member-range',
      path,
    );
    return start;
  }

  Uint8List readFile(String path, {required int maxBytes}) {
    final entry = _entries[path];
    _require(entry != null, 'archive-member-missing', path);
    final header = entry!.header;
    _require(maxBytes >= 0 && header.uncompressedSize <= maxBytes, 'archive-member-size', path);
    try {
      final start = _memberStart(entry);
      final compressed = Uint8List.sublistView(_bytes, start, start + header.compressedSize);
      final Uint8List result;
      if (header.compressionMethod == 0) {
        _require(compressed.length == header.uncompressedSize, 'archive-member-size', path);
        result = compressed;
      } else {
        result = _inflateBounded(compressed, header.uncompressedSize, path);
      }
      _require(getCrc32(result) == header.crc32, 'archive-member-crc', path);
      return result;
    } on PackValidationException {
      rethrow;
    } on Object {
      throw PackValidationException('archive-member-invalid', path);
    }
  }
}

class _PackArchiveEntry {
  const _PackArchiveEntry(this.header, this.rawName, this.name);

  final ZipFileHeader header;
  final Uint8List rawName;
  final String name;
}

/// Canonical, case-folded archive alias shared with theme asset validation.
String packNameAlias(String name) => themeNameAlias(name);

String _cp437(Uint8List bytes) {
  const high =
      'ÇüéâäàåçêëèïîìÄÅÉæÆôöòûùÿÖÜ¢£¥₧ƒáíóúñÑªº¿⌐¬½¼¡«»░▒▓│┤╡╢╖╕╣║╗╝╜╛┐└┴┬├─┼╞╟╚╔╩╦╠═╬╧╨╤╥╙╘╒╓╫╪┘┌█▄▌▐▀αßΓπΣσµτΦΘΩδ∞φε∩≡±≥≤⌠⌡÷≈°∙·√ⁿ²■ ';
  return String.fromCharCodes([for (final b in bytes) b < 128 ? b : high.codeUnitAt(b - 128)]);
}

Uint8List _inflateBounded(Uint8List bytes, int expected, String path) {
  final input = InputMemoryStream(bytes);
  final output = _PackBoundedOutput(expected, path);
  try {
    final inflater = Inflate.stream(input, output: output, throwOnError: true);
    _require(inflater.isFinished, 'archive-deflate-truncated', path);
    _require(input.isEOS, 'archive-deflate-trailing', path);
    _require(output.length == expected, 'archive-member-size', path);
    return output.getBytes();
  } on PackValidationException {
    rethrow;
  } on Object {
    throw PackValidationException('archive-deflate-invalid', path);
  }
}

class _PackBoundedOutput extends OutputMemoryStream {
  _PackBoundedOutput(this.cap, this.path) : super(size: cap);

  final int cap;
  final String path;
  int _capacity = 0;

  void _room(int count) {
    _require(count >= 0 && count <= cap - length, 'archive-member-size', path);
    final wanted = length + count;
    if (wanted > _capacity) {
      var next = _capacity == 0 ? 128 : _capacity * 2;
      if (next < wanted) next = wanted;
      if (next > cap) next = cap;
      super.reserve(next);
      _capacity = next;
    }
  }

  @override
  void reserve(int total) {
    _require(total >= 0 && total <= cap, 'archive-member-size', path);
    super.reserve(total);
    if (total > _capacity) _capacity = total;
  }

  @override
  void writeByte(int value) {
    _room(1);
    super.writeByte(value);
  }

  @override
  void writeBytes(List<int> bytes, {int? length}) {
    _room(length ?? bytes.length);
    super.writeBytes(bytes, length: length);
  }

  @override
  void writeStream(InputStream stream) {
    _room(stream.length);
    super.writeStream(stream);
  }

  @override
  void writeBackReference(int distance, int count) {
    _room(count);
    super.writeBackReference(distance, count);
  }
}

/// Strict bounded JSON: decoded duplicate keys are rejected before a Map could
/// overwrite them. Values still use Dart's string and number decoder.
Object? decodePackJson(Uint8List bytes, {int maxBytes = 256 * 1024}) {
  _require(bytes.length <= maxBytes, 'json-size');
  _require(!_hasUtf8Bom(bytes), 'json-bom');
  try {
    final value = _PackJsonReader(utf8.decode(bytes)).read();
    _checkJsonValue(value, 0);
    return value;
  } on PackValidationException {
    rethrow;
  } on FormatException {
    throw const PackValidationException('json-syntax');
  }
}

bool _hasUtf8Bom(Uint8List bytes) => bytes.length >= 3 && bytes[0] == 0xef && bytes[1] == 0xbb && bytes[2] == 0xbf;

void _checkUnicode(String value) {
  for (var i = 0; i < value.length; i++) {
    final c = value.codeUnitAt(i);
    if (c >= 0xd800 && c <= 0xdbff) {
      _require(
        i + 1 < value.length && value.codeUnitAt(i + 1) >= 0xdc00 && value.codeUnitAt(i + 1) <= 0xdfff,
        'json-unicode',
      );
      i++;
    } else {
      _require(c < 0xdc00 || c > 0xdfff, 'json-unicode');
    }
  }
}

void _checkJsonValue(Object? value, int depth) {
  _require(depth <= packJsonDepthCap, 'json-depth');
  switch (value) {
    case num():
      _require(value.isFinite, 'json-number');
    case String():
      _checkUnicode(value);
    case Map():
      for (final e in value.entries) {
        _require(e.key is String, 'json-key');
        _checkJsonValue(e.key, depth + 1);
        _checkJsonValue(e.value, depth + 1);
      }
    case List():
      for (final item in value) {
        _checkJsonValue(item, depth + 1);
      }
    case null || bool():
      break;
    default:
      throw const PackValidationException('json-value');
  }
}

class _PackJsonReader {
  _PackJsonReader(this.text);

  final String text;
  int at = 0;
  static final number = RegExp(r'-?(?:0|[1-9][0-9]*)(?:\.[0-9]+)?(?:[eE][+-]?[0-9]+)?');

  void whitespace() {
    while (at < text.length &&
        (text.codeUnitAt(at) == 32 ||
            text.codeUnitAt(at) == 9 ||
            text.codeUnitAt(at) == 10 ||
            text.codeUnitAt(at) == 13)) {
      at++;
    }
  }

  bool take(String char) {
    whitespace();
    if (at < text.length && text[at] == char) {
      at++;
      return true;
    }
    return false;
  }

  Object? read() {
    final value = valueAt(0);
    whitespace();
    _require(at == text.length, 'json-syntax');
    return value;
  }

  String string() {
    whitespace();
    _require(at < text.length && text[at] == '"', 'json-syntax');
    final start = at++;
    while (at < text.length) {
      final c = text.codeUnitAt(at++);
      if (c == 34) {
        final result = jsonDecode(text.substring(start, at)) as String;
        _checkUnicode(result);
        return result;
      }
      if (c == 92) at++;
    }
    throw const PackValidationException('json-syntax');
  }

  Object? valueAt(int depth) {
    _require(depth <= packJsonDepthCap, 'json-depth');
    whitespace();
    _require(at < text.length, 'json-syntax');
    final c = text[at];
    if (c == '"') return string();
    if (c == '{') {
      at++;
      final map = <String, Object?>{};
      if (take('}')) return map;
      do {
        _require(depth + 1 <= packJsonDepthCap, 'json-depth');
        final key = string();
        _require(!map.containsKey(key), 'json-duplicate-key', key);
        _require(take(':'), 'json-syntax');
        map[key] = valueAt(depth + 1);
      } while (take(','));
      _require(take('}'), 'json-syntax');
      return map;
    }
    if (c == '[') {
      at++;
      final list = <Object?>[];
      if (take(']')) return list;
      do {
        list.add(valueAt(depth + 1));
      } while (take(','));
      _require(take(']'), 'json-syntax');
      return list;
    }
    for (final literal in const {'true': true, 'false': false, 'null': null}.entries) {
      if (text.startsWith(literal.key, at)) {
        at += literal.key.length;
        return literal.value;
      }
    }
    final match = number.matchAsPrefix(text, at);
    _require(match != null, 'json-syntax');
    at = match!.end;
    final result = jsonDecode(match[0]!) as num;
    _require(result.isFinite, 'json-number');
    return result;
  }
}

/// PNG dimensions from the IHDR header.
(int, int)? pngSize(Uint8List bytes) {
  const signature = [137, 80, 78, 71, 13, 10, 26, 10];
  if (bytes.length < 24) return null;
  for (var i = 0; i < 8; i++) {
    if (bytes[i] != signature[i]) return null;
  }
  if (String.fromCharCodes(bytes.sublist(12, 16)) != 'IHDR') return null;
  final data = ByteData.sublistView(bytes);
  return (data.getUint32(16), data.getUint32(20));
}

/// Complete bounded PNG check: chunk framing/CRC, no APNG, no trailing bytes,
/// and a successful single-frame pixel decode.
bool pngIntact(Uint8List bytes) {
  try {
    final size = pngSize(bytes);
    _require(size != null && bytes.length >= 33, 'png-header');
    final data = ByteData.sublistView(bytes);
    _require(data.getUint32(8) == 13, 'png-header');
    var at = 8;
    var ended = false, sawIdat = false, idatEnded = false;
    while (at < bytes.length) {
      _require(at + 12 <= bytes.length, 'png-chunk');
      final length = data.getUint32(at);
      _require(length <= bytes.length - at - 12, 'png-chunk');
      final kind = String.fromCharCodes(Uint8List.sublistView(bytes, at + 4, at + 8));
      _require(kind.codeUnits.every((c) => (c >= 65 && c <= 90) || (c >= 97 && c <= 122)), 'png-chunk-type');
      _require(
        getCrc32(Uint8List.sublistView(bytes, at + 4, at + 8 + length)) == data.getUint32(at + 8 + length),
        'png-crc',
      );
      _require(!const {'acTL', 'fcTL', 'fdAT'}.contains(kind), 'png-animated');
      _require(kind != 'IHDR' || at == 8, 'png-duplicate-header');
      _require(bytes[at + 4] & 32 != 0 || const {'IHDR', 'PLTE', 'IDAT', 'IEND'}.contains(kind), 'png-critical-chunk');
      if (kind == 'IDAT') {
        _require(!idatEnded, 'png-idat-order');
        sawIdat = true;
      } else if (sawIdat) {
        idatEnded = true;
      }
      at += length + 12;
      if (kind == 'IEND') {
        _require(length == 0 && at == bytes.length, 'png-trailing');
        ended = true;
        break;
      }
    }
    _require(ended && sawIdat, 'png-truncated');
    final decoded = image.PngDecoder().decode(bytes);
    final dimensions = size;
    _require(
      decoded != null &&
          dimensions != null &&
          decoded.width == dimensions.$1 &&
          decoded.height == dimensions.$2 &&
          decoded.numFrames == 1,
      'png-decode',
    );
    return true;
  } on Object {
    return false;
  }
}
