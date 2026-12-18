import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/state/model_channel_presets.dart';
import 'package:dsh_app/ui/remote/channels/dsh_credential_picker.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../chat/support/harness.dart';

void main() {
  setUpAll(loadTestFonts);
  setUp(() => SharedPreferences.setMockInitialValues({}));

  Future<void> pumpHost(
    WidgetTester tester, {
    required Widget Function(BuildContext context) child,
  }) async {
    usePhoneView(tester);
    await tester.pumpWidget(
      testApp(
        Scaffold(
          body: Builder(builder: child),
        ),
      ),
    );
    await pumpFrames(tester);
  }

  testWidgets('prompts cleanly on empty credential list and returns null', (tester) async {
    late ({String ref, ChannelPreset? preset})? result = (ref: 'sentinel', preset: null);
    var completed = false;
    final zh = lookupL10n(AppLocale.zhCN);

    await pumpHost(
      tester,
      child: (context) => TextButton(
        onPressed: () async {
          result = await pickDshCredential(context, const []);
          completed = true;
        },
        child: const Text('open'),
      ),
    );

    await tester.tap(find.text('open'));
    await pumpFrames(tester);

    expect(find.byKey(const ValueKey('dsh-credential-empty')), findsOneWidget);
    expect(find.text(zh.dshCredentialImport), findsAtLeastNWidgets(1));
    expect(find.text(zh.dshCredentialEmpty), findsOneWidget);

    await tester.tap(find.text(zh.commonClose));
    await pumpFrames(tester);

    expect(completed, isTrue);
    expect(result, isNull);
  });

  testWidgets('searches credential refs, navigates presets with full endpoints, supports back and preset selection', (
    tester,
  ) async {
    ({String ref, ChannelPreset? preset})? picked;
    final zh = lookupL10n(AppLocale.zhCN);

    await pumpHost(
      tester,
      child: (context) => TextButton(
        onPressed: () async {
          picked = await pickDshCredential(context, const [
            'openai_work',
            'deepseek_prod',
            'openai_work', // duplicate ignored
            'anthropic_backup',
          ]);
        },
        child: const Text('open'),
      ),
    );

    await tester.tap(find.text('open'));
    await pumpFrames(tester);

    // Search miss & clear.
    await tester.enterText(find.byKey(const ValueKey('dsh-credential-search')), 'nonexistent');
    await pumpFrames(tester);
    expect(find.byKey(const ValueKey('dsh-credential-no-matches')), findsOneWidget);
    expect(find.text(zh.dshCredentialNoMatches), findsOneWidget);

    await tester.tap(find.byKey(const ValueKey('dsh-credential-search-clear')));
    await pumpFrames(tester);

    // Filter down to deepseek_prod.
    await tester.enterText(find.byKey(const ValueKey('dsh-credential-search')), 'deep');
    await pumpFrames(tester);
    expect(find.byKey(const ValueKey('dsh-credential-ref-deepseek_prod')), findsOneWidget);
    expect(find.byKey(const ValueKey('dsh-credential-ref-openai_work')), findsNothing);

    await tester.tap(find.byKey(const ValueKey('dsh-credential-ref-deepseek_prod')));
    await pumpFrames(tester);

    // Step 2 shows ref + channelPresets with full API addresses + custom option.
    expect(find.byKey(const ValueKey('dsh-credential-picked-ref')), findsOneWidget);
    expect(find.text('deepseek_prod'), findsOneWidget);
    expect(find.text('DeepSeek'), findsOneWidget);
    expect(find.textContaining('https://api.deepseek.com/anthropic'), findsOneWidget);
    expect(find.textContaining('https://api.deepseek.com'), findsAtLeastNWidgets(1));
    expect(find.byKey(const ValueKey('dsh-credential-preset-custom')), findsOneWidget);

    // Back button returns to credential search list.
    await tester.tap(find.byKey(const ValueKey('dsh-credential-back')));
    await pumpFrames(tester);
    expect(find.byKey(const ValueKey('dsh-credential-search')), findsOneWidget);

    await tester.tap(find.byKey(const ValueKey('dsh-credential-ref-deepseek_prod')));
    await pumpFrames(tester);

    await tester.tap(find.byKey(const ValueKey('dsh-credential-preset-deepseek')));
    await pumpFrames(tester);

    expect(picked?.ref, 'deepseek_prod');
    expect(picked?.preset?.id, 'deepseek');
  });

  testWidgets('allows choosing custom service returning null preset', (tester) async {
    ({String ref, ChannelPreset? preset})? picked;

    await pumpHost(
      tester,
      child: (context) => TextButton(
        onPressed: () async {
          picked = await pickDshCredential(context, const ['custom_relay_key']);
        },
        child: const Text('open'),
      ),
    );

    await tester.tap(find.text('open'));
    await pumpFrames(tester);

    await tester.tap(find.byKey(const ValueKey('dsh-credential-ref-custom_relay_key')));
    await pumpFrames(tester);

    final customFinder = find.byKey(const ValueKey('dsh-credential-preset-custom'));
    await tester.ensureVisible(customFinder);
    await pumpFrames(tester);
    await tester.tap(customFinder);
    await pumpFrames(tester);

    expect(picked?.ref, 'custom_relay_key');
    expect(picked?.preset, isNull);
  });

  testWidgets('confirmDshCredential shows ref, all endpoints, selected agents, and consent notice', (tester) async {
    bool? confirmed;
    final zh = lookupL10n(AppLocale.zhCN);

    await pumpHost(
      tester,
      child: (context) => TextButton(
        onPressed: () async {
          confirmed = await confirmDshCredential(
            context,
            ref: 'corp_aggregator',
            endpoints: const {
              'anthropic': 'https://relay.example.com/anthropic',
              'openai': 'https://relay.example.com/v1',
            },
            agents: const ['Claude Code', 'Codex'],
          );
        },
        child: const Text('confirm'),
      ),
    );

    // First tap: cancel returns false.
    await tester.tap(find.text('confirm'));
    await pumpFrames(tester);

    expect(find.byKey(const ValueKey('dsh-credential-confirm-dialog')), findsOneWidget);
    expect(find.text(zh.dshCredentialConfirmTitle), findsOneWidget);
    expect(find.text(zh.dshCredentialConfirmBody), findsOneWidget);
    expect(find.text('corp_aggregator'), findsOneWidget);
    expect(find.textContaining('https://relay.example.com/anthropic'), findsOneWidget);
    expect(find.textContaining('https://relay.example.com/v1'), findsOneWidget);
    expect(find.textContaining('Claude Code'), findsOneWidget);
    expect(find.textContaining('Codex'), findsOneWidget);

    await tester.tap(find.byKey(const ValueKey('dsh-credential-confirm-cancel')));
    await pumpFrames(tester);
    expect(confirmed, isFalse);

    // Second tap: confirm returns true.
    await tester.tap(find.text('confirm'));
    await pumpFrames(tester);
    await tester.tap(find.byKey(const ValueKey('dsh-credential-confirm-ok')));
    await pumpFrames(tester);
    expect(confirmed, isTrue);

    // Required error/guidance strings exist for the caller.
    expect(zh.dshCredentialImport, '从 DSH 导入');
    expect(zh.dshCredentialFailed, isNotEmpty);
    expect(zh.dshCredentialChooseAgents, isNotEmpty);
  });
}
