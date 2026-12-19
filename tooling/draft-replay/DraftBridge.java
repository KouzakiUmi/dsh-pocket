import io.flutter.embedding.engine.plugins.FlutterPlugin;
import io.flutter.plugin.common.BinaryMessenger;
import io.github.kouzakiumi.dsh_pocket.nativeclient.*;
import io.github.kouzakiumi.dsh_pocket.nativeui.NativeDraftPlugin;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Locale;

/** Stand-in for the engine. stdin serializes calls, the plugin and codecs are real. */
public final class DraftBridge implements BinaryMessenger {
    private final TaskQueue background = new TaskQueue() {};
    private BinaryMessageHandler handler;
    private SessionWatch watch;
    private SessionMux link;
    private String streamId;

    @Override public TaskQueue makeBackgroundTaskQueue() { return background; }
    @Override public void send(String channel, ByteBuffer data) { throw new AssertionError(); }
    @Override public void send(String channel, ByteBuffer data, BinaryReply callback) { throw new AssertionError(); }
    @Override public void setMessageHandler(String channel, BinaryMessageHandler handler) {
        setMessageHandler(channel, handler, null);
    }
    @Override public void setMessageHandler(String channel, BinaryMessageHandler handler, TaskQueue queue) {
        if (!"dsh/native/draft_replay".equals(channel) || (handler != null && queue != background)) {
            throw new AssertionError("Unexpected channel or queue");
        }
        this.handler = handler;
    }

    private String reduce(String line) {
        if (handler == null) return "missing";
        var response = new String[1];
        handler.onMessage(ByteBuffer.wrap(Base64.getDecoder().decode(line)), buffer -> {
            if (response[0] != null) throw new AssertionError("Duplicate plugin response");
            if (buffer != null) {
                byte[] bytes = new byte[buffer.position()];
                buffer.flip();
                buffer.get(bytes);
                response[0] = Base64.getEncoder().encodeToString(bytes);
            } else response[0] = "missing";
        });
        if (response[0] == null) throw new AssertionError("No plugin response");
        return response[0];
    }

    private static JSONObject item(String id, JSONObject value) throws org.json.JSONException {
        return new JSONObject().put("type", "item").put("streamId", id).put("value", value);
    }

    // Replay the mux handshake and each fixture as a passive session. A
    // snapshot after the first one represents a new physical connection.
    private String project(String line) throws org.json.JSONException {
        var frame = new JSONObject(line);
        if ("snapshot".equals(frame.optString("type"))) {
            // Bind once to the fixture's session. Reconnects must match it.
            if (watch == null) {
                var header = frame.optJSONObject("header");
                watch = new SessionWatch(header == null ? "s" : header.optString("id", "s"));
            }
            if (link != null) link.close(SessionWatch.Reason.LOST);
            link = new SessionMux();
            link.subscribe(watch);
            String events = link.getOpening().getString("streamId");
            var ready = new JSONObject().put("type", "ready").put("clientId", "fixture");
            var open = (SessionWatch.Action.Send) link.receive(item(events, ready)).get(0).getAction();
            streamId = open.getFrame().getString("streamId");
        }
        var outputs = link.receive(item(streamId, frame));
        var action = outputs.isEmpty() ? null : outputs.get(0).getAction();
        if (action != null && !(action instanceof SessionWatch.Action.Publish)) {
            throw new AssertionError("Unexpected follow action " + action.getClass().getSimpleName());
        }
        var transcript = watch.getTranscript();
        var rows = new JSONArray();
        for (ChatItem item : transcript.getItems()) {
            var row = new JSONArray().put(item.getKey());
            if (item instanceof AssistantChatItem a) {
                row.put(a.getText()).put(a.getReasoning()).put(a.getStreaming()).put(a.getInterrupted());
            } else if (item instanceof ToolChatItem tool) {
                row.put(tag(tool.getStatus())).put(tag(tool.getApprovalOutcome())).put(tool.getResultText());
            }
            rows.put(row);
        }
        return rows.toString();
    }

    private static String tag(Enum<?> value) {
        return value == null ? "" : value.name().toLowerCase(Locale.ROOT).replace("_", "");
    }

    public static void main(String[] args) throws Exception {
        var bridge = new DraftBridge();
        var plugin = new NativeDraftPlugin();
        var binding = new FlutterPlugin.FlutterPluginBinding(null, null, bridge, null, null, null, null);
        plugin.onAttachedToEngine(binding);
        var reader = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        for (String line; (line = reader.readLine()) != null;) {
            if (line.equals("detach")) {
                plugin.onDetachedFromEngine(binding);
                System.out.println("detached");
            } else if (line.startsWith("{")) {
                System.out.println(bridge.project(line));
            } else {
                System.out.println(bridge.reduce(line));
            }
        }
    }
}
