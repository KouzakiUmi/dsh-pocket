// With a local Chromium binary: CHROME_BIN=chromium flutter test test/web/web_modal_insets_test.dart
// No engine, account, phone or network is used. Chromium loads a synthetic document with
// both shipped portal shapes and measures geometry after the real WebPageInsets scripts run.
import 'dart:convert';
import 'dart:io';

import 'package:dsh_app/ui/web/web_view_page.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  test('settings, nested Modal and image preview clear chrome/IME without moving anchored popups', () async {
    const screen = (size: Size(390, 800), padding: EdgeInsets.fromLTRB(0, 52, 0, 24));
    const landscape = (size: Size(740, 400), padding: EdgeInsets.fromLTRB(32, 28, 32, 0));
    final css = File('assets/web/dsh_web_phone.css').readAsStringSync();
    final cases = <Map<String, Object?>>[];
    for (final w in [screen, landscape]) {
      for (final adapt in [false, true]) {
        for (final keyboard in [0.0, 246.0, 0.0]) {
          for (final wrapped in [false, true]) {
            for (final legacy in [false, if (adapt) true]) {
              final i = WebPageInsets.resolve(
                size: w.size,
                padding: w.padding,
                keyboard: keyboard,
                dshWeb: true,
                adapt: adapt,
              );
              cases.add({
                'w': w.size.width,
                'h': w.size.height,
                'left': i.left,
                'right': i.right,
                'top': i.layerTop,
                'bottom': i.layerBottom,
                'rootTop': i.rootTop,
                'adapt': adapt,
                'wrapped': wrapped,
                'legacy': legacy,
                'script': i.script,
              });
            }
          }
        }
      }
    }
    final fixture = File('test/web/support/modal_insets_fixture.html').readAsStringSync();
    final dir = await Directory.systemTemp.createTemp('dsh-modal-insets-');
    try {
      final page = File('${dir.path}/page.html');
      await page.writeAsString(fixture.replaceFirst('/*INPUT*/ null', jsonEncode({'cases': cases, 'css': css})));
      final run = await Process.run('node', [
        'test/web/support/modal_insets_browser.mjs',
        Platform.environment['CHROME_BIN']!,
        page.uri.toString(),
        '${dir.path}/browser',
      ]);
      expect(run.exitCode, 0, reason: '${run.stderr}');
      expect((run.stdout as String).trim(), 'PASS ${cases.length}');
    } finally {
      await dir.delete(recursive: true);
    }
  }, skip: Platform.environment['CHROME_BIN'] == null ? 'set CHROME_BIN to a local Chromium binary' : false);
}
