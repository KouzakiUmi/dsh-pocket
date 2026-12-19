package io.github.kouzakiumi.dsh_pocket.nativeui;

import io.flutter.embedding.engine.plugins.FlutterPlugin;

/** Java avoids Kotlin's null checks on engine-only FlutterPluginBinding fields. */
final class PluginBinding {
    private PluginBinding() {}

    public static FlutterPlugin.FlutterPluginBinding create() {
        return new FlutterPlugin.FlutterPluginBinding(null, null, null, null, null, null, null);
    }
}
