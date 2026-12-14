import 'package:dsh_app/l10n/l10n.dart';
import 'package:dsh_app/remote/secret_store.dart' show MemorySecretStore;
import 'package:dsh_app/state/workshop_account_state.dart';
import 'package:dsh_app/ui/settings/settings_screen.dart';
import 'package:dsh_app/ui/theme/theme.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';

import '../state/workshop_auth_test_support.dart';

void main() {
  testWidgets('the GitHub banner reuses the device sheet without a local session', (tester) async {
    final account = AuthAccountController(authSignedOut);
    await tester.pumpWidget(
      ProviderScope(
        overrides: [
          workshopAccountProvider.overrideWith(() => account),
          workshopAccountStoreProvider.overrideWithValue(MemorySecretStore()),
        ],
        child: MaterialApp(
          theme: buildLightTheme(),
          locale: AppLocale.zhCN,
          supportedLocales: AppLocale.supported,
          localizationsDelegates: L10n.localizationsDelegates,
          home: const Scaffold(body: PocketGitHubBanner()),
        ),
      ),
    );
    await tester.pumpAndSettle();
    final row = find.byKey(const ValueKey('settings-github-account'));
    expect(account.signInStarts, 0);
    await tester.tap(row);
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 500));
    expect(account.signInStarts, 1);
    expect(find.text('TEST-CODE'), findsOneWidget);
    expect(find.text('复制并打开 GitHub'), findsOneWidget);
    account.emit(authSignedIn());
    await tester.pumpAndSettle();
    expect(find.text('TEST-CODE'), findsNothing);
    expect(find.text('@test-user'), findsOneWidget);
    await tester.tap(row);
    await tester.pumpAndSettle();
    await tester.tap(find.text('取消'));
    await tester.pumpAndSettle();
    expect(find.text('@test-user'), findsOneWidget);
    await tester.tap(row);
    await tester.pumpAndSettle();
    await tester.tap(find.text('退出登录'));
    await tester.pumpAndSettle();
    expect(find.text('绑定 GitHub 账号'), findsOneWidget);
    expect(account.signInStarts, 1);
  });
}
