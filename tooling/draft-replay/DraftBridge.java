import io.flutter.embedding.engine.plugins.FlutterPlugin;
import io.flutter.plugin.common.BinaryMessenger;
import io.github.kouzakiumi.dsh_pocket.nativeui.NativeDraftPlugin;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Base64;

/**
 * Test bridge for NativeDraftPlugin. Each stdin line is a base64
 * StandardMethodCodec binary message; each stdout line is a base64 reply,
 * "detached" after detach, or "missing" when no reply is available.
 */
public final class DraftBridge {
    private static final String CHANNEL = "dsh/native/draft_replay";

    private static final class SerialQueue implements BinaryMessenger.TaskQueue {
        private final ArrayDeque<Runnable> tasks = new ArrayDeque<>();
        private boolean draining;

        void enqueue(Runnable task) {
            tasks.add(task);
            if (draining) return;
            draining = true;
            try {
                Runnable next;
                while ((next = tasks.poll()) != null) next.run();
            } finally {
                draining = false;
            }
        }
    }

    private static final class BridgeMessenger implements BinaryMessenger {
        private final SerialQueue background = new SerialQueue();
        private BinaryMessageHandler handler;

        @Override
        public TaskQueue makeBackgroundTaskQueue() {
            return background;
        }

        @Override
        public TaskQueue makeBackgroundTaskQueue(TaskQueueOptions options) {
            return background;
        }

        @Override
        public void send(String channel, ByteBuffer message) {
            send(channel, message, null);
        }

        @Override
        public void send(String channel, ByteBuffer message, BinaryReply callback) {
            if (callback != null) callback.reply(null);
        }

        @Override
        public void setMessageHandler(String channel, BinaryMessageHandler handler) {
            setMessageHandler(channel, handler, null);
        }

        @Override
        public void setMessageHandler(String channel, BinaryMessageHandler handler, TaskQueue taskQueue) {
            if (CHANNEL.equals(channel)) {
                this.handler = handler;
            } else {
                this.handler = null;
            }
        }

        void dispatch(ByteBuffer message, ReplyWaiter waiter) {
            Runnable task = () -> {
                BinaryMessageHandler current = handler;
                if (current == null) return;
                try {
                    current.onMessage(message, waiter::complete);
                } catch (RuntimeException ignored) {
                    waiter.complete(null);
                }
            };
            background.enqueue(task);
        }
    }

    private static final class ReplyWaiter {
        private ByteBuffer reply;
        private boolean replied;

        void complete(ByteBuffer buffer) {
            if (replied) return;
            replied = true;
            reply = buffer;
        }

        byte[] bytes() {
            if (reply == null) return null;
            ByteBuffer copy = reply.duplicate();
            copy.flip();
            byte[] bytes = new byte[copy.remaining()];
            copy.get(bytes);
            return bytes;
        }
    }

    private static void writeLine(BufferedWriter writer, String line) throws Exception {
        writer.write(line);
        writer.newLine();
        writer.flush();
    }

    public static void main(String[] args) throws Exception {
        BridgeMessenger messenger = new BridgeMessenger();
        NativeDraftPlugin plugin = new NativeDraftPlugin();
        FlutterPlugin.FlutterPluginBinding binding =
                new FlutterPlugin.FlutterPluginBinding(null, null, messenger, null, null, null, null);
        plugin.onAttachedToEngine(binding);

        BufferedReader reader = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(System.out, StandardCharsets.UTF_8));
        String line;
        while ((line = reader.readLine()) != null) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;
            if (trimmed.equals("detach")) {
                try {
                    plugin.onDetachedFromEngine(binding);
                } finally {
                    writeLine(writer, "detached");
                }
                continue;
            }
            final byte[] message;
            try {
                message = Base64.getDecoder().decode(trimmed);
            } catch (IllegalArgumentException ignored) {
                writeLine(writer, "missing");
                continue;
            }
            ReplyWaiter waiter = new ReplyWaiter();
            messenger.dispatch(ByteBuffer.wrap(message), waiter);
            byte[] reply = waiter.bytes();
            if (reply == null) {
                writeLine(writer, "missing");
            } else {
                writeLine(writer, Base64.getEncoder().encodeToString(reply));
            }
        }
    }
}
