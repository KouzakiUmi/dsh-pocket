import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../state/connection_state.dart';
import '../../state/hosts_state.dart';
import 'native_settings_page.dart';

NativeRow nativeOfflineRow(WidgetRef ref, NativeSettingsData data) {
  final host = ref.watch(activeHostProvider);
  final l = data.l10n;
  final connection = ref.watch(activeConnectionProvider);
  final name = ref.watch(hostNameProvider(host)) ?? l.commonRemoteHost;
  if (connection.hasError) {
    if (host.isLocal) {
      return data.link(
        'engine-retry',
        l.commonRetry,
        () => ref.invalidate(localConnectionProvider),
        detail: l.commonEngineUnreachable,
      );
    }
    final error = ref.watch(hostLinkStatusProvider(host)).value?.error;
    final message = [l.featuresHostUnreachable(name), ?error?.message].join(' · ');
    return error?.retryable == false
        ? data.info('offline', l.commonEngineUnreachable, message)
        : data.link(
            'engine-retry',
            l.commonRetry,
            () => ref.read(remoteConnectionProvider(host).notifier).retry(),
            detail: message,
          );
  }
  return data.info(
    'offline',
    connection.isLoading
        ? host.isLocal
              ? l.commonInProgress
              : l.featuresHostConnecting(name)
        : l.commonEngineUnreachable,
    '',
  );
}
