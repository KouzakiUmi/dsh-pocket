package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.serialization.json.*

/** A null replacement is an existing name. Its value is never sent to the editor. */
internal data class ChannelOption(val name: String, val replacement: String? = null) {
    override fun toString() = "ChannelOption(••••)"
}

internal data class ChannelOptions(
    val headers: List<ChannelOption>,
    val environment: List<ChannelOption>,
) {
    constructor(old: ChannelSummary?) : this(
        old?.headerNames.orEmpty().map { ChannelOption(it) },
        old?.envNames.orEmpty().map { ChannelOption(it) },
    )
}

private val headerName = Regex("[A-Za-z0-9-]{1,128}")
private val envName = Regex("[A-Za-z_][A-Za-z_0-9]{0,127}")

/** Runs inside the host request after ownership and the address have been checked. */
internal fun List<ChannelOption>.resolve(saved: JsonElement?, header: Boolean): JsonObject = buildJsonObject {
    val seen = mutableSetOf<String>()
    for ((rawName, replacement) in this@resolve) {
        val key = rawName.trim()
        if (key.isEmpty() && replacement == "") continue
        require(key.matches(if (header) headerName else envName))
        require(seen.add(if (header) key.lowercase() else key))
        val value = replacement ?: (saved as? JsonObject)?.get(key)?.let { (it as? JsonPrimitive)?.takeIf { it.isString }?.content }
        require(value != null && '\u0000' !in value)
        require(value.length <= 4096 && seen.size <= 32)
        if (header) require(value.length <= 2048 && value.all { it in ' '..'~' })
        put(key, value)
    }
}

@Composable
internal fun ChannelOptionEditor(
    strings: L10n, header: Boolean, options: List<ChannelOption>, enabled: Boolean,
    onChange: (List<ChannelOption>) -> Unit,
) {
    val role = if (header) "header" else "env"
    val title = if (header) strings.channelHeaders else strings.channelExtraEnv
    Text(title, style = MaterialTheme.typography.labelLarge)
    Text(if (header) strings.channelHeadersHint else strings.channelExtraEnvHint, style = MaterialTheme.typography.bodySmall)
    options.forEachIndexed { index, entry ->
        fun replace(next: ChannelOption) = onChange(options.toMutableList().apply { set(index, next) })
        OutlinedTextField(
            value = entry.name,
            // A stored value is tied to its name. Enter a new value before renaming the field.
            enabled = enabled && entry.replacement != null,
            onValueChange = { replace(entry.copy(name = it)) },
            label = { Text(if (header) "x-custom-header" else "ENV_NAME") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("channel-$role-name-$index"),
        )
        OutlinedTextField(
            value = entry.replacement.orEmpty(),
            onValueChange = { replace(entry.copy(replacement = it)) },
            enabled = enabled,
            label = { Text(strings.channelPairValue) },
            placeholder = { if (entry.replacement == null) Text("••••") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth().testTag("channel-$role-value-$index"),
        )
        TextButton(
            modifier = Modifier.testTag("channel-$role-remove-$index"),
            onClick = { onChange(options.toMutableList().apply { removeAt(index) }) },
            enabled = enabled,
        ) { Text(strings.commonDelete + " · " + entry.name) }
    }
    TextButton(
        modifier = Modifier.testTag("channel-$role-add"),
        onClick = { onChange(options + ChannelOption("", "")) },
        enabled = enabled && options.size < 32,
    ) { Text(strings.channelPairAdd + " · " + title) }
}
