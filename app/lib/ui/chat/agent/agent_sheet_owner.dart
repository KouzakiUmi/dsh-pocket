import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../state/agent_backend_state.dart';
import '../../../state/connection_state.dart';
import '../../../state/hosts_state.dart';

// Listen directly: a derived provider can coalesce A → B → A in one frame.
// A permission confirmation or preview from the first visit must stay retired.
void listenForAgentSheetChanges(WidgetRef ref, void Function() changed) {
  ref.listen(activeHostProvider, (_, _) => changed());
  ref.listen(activeConnectionProvider.select((v) => v.value), (_, _) => changed());
  ref.listen(
    agentChatProvider.select((v) => (v.backendId, v.conversation, v.conversationKey, v.started, v.connected)),
    (_, _) => changed(),
  );
}
