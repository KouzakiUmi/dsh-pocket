package io.github.kouzakiumi.dsh_pocket.phoneui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsSection
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

internal enum class PhoneRom {
    Vivo, Xiaomi, Oppo, Honor, Huawei, Stock;

    fun label(s: L10n) = when (this) {
        Vivo -> "vivo / iQOO"
        Xiaomi -> s.brandXiaomi
        Oppo -> s.brandOppo
        Honor -> s.brandHonor
        Huawei -> s.brandHuawei
        Stock -> s.phoneRomStock
    }

    fun steps(s: L10n) = with(s) {
        if (this@PhoneRom == Huawei) listOf(phoneRestrictedHuaweiAccessibility, phoneRestrictedHuaweiNote)
        else listOf(phoneRestrictedTryAccessibility, phoneRestrictedOpenInfoStep,
            if (this@PhoneRom == Xiaomi) phoneRestrictedAdvancedStep else phoneRestrictedMenuStep,
            phoneRestrictedBackAccessibility)
    }

    companion object {
        fun from(manufacturer: String): PhoneRom {
            val brand = manufacturer.lowercase()
            return when {
                "vivo" in brand || "iqoo" in brand -> Vivo
                "xiaomi" in brand || "redmi" in brand || "poco" in brand -> Xiaomi
                "oppo" in brand || "oneplus" in brand || "realme" in brand -> Oppo
                "honor" in brand -> Honor
                "huawei" in brand -> Huawei
                else -> Stock
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
internal fun LazyListScope.accessibilityGuide(scope: PhoneScope, status: PhoneStatus) {
    item("access", "permissions") {
        var choice by rememberSaveable { mutableStateOf<PhoneRom?>(null) }
        val rom = choice ?: PhoneRom.from(status.device.manufacturer)
        with(scope.strings) {
            Paragraph(phoneRestrictedSubtitle(phoneRestrictedAccessibility))
            if (status.a11y.enabled) Paragraph(phoneRestrictedDone(phoneRestrictedAccessibility))
            FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PhoneRom.entries.forEach { option ->
                    FilterChip(option == rom, { choice = option }, { Text(option.label(scope.strings)) },
                        Modifier.testTag("phone-rom-$option"))
                }
            }
            Spacer(Modifier.height(12.dp))
            DshSettingsSection(title = phoneRestrictedSteps) {
                rom.steps(scope.strings).forEachIndexed { index, step ->
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Text((index + 1).toString(), color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp))
                        Text(step, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            if (rom != PhoneRom.Huawei) {
                Spacer(Modifier.height(12.dp))
                DshSettingsSection(title = phoneRestrictedDiagram) {
                    RestrictedDiagram(scope.strings, rom == PhoneRom.Xiaomi)
                }
            }
            if (rom == PhoneRom.Vivo) Paragraph(phoneRestrictedVivoNote)
            if (rom == PhoneRom.Oppo) Paragraph(phoneRestrictedOppoNote, danger = true)
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = { scope.openSettings(Destination.AppDetails) },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("phone-restricted-info")) {
                    Text(phoneRestrictedOpenInfo, textAlign = TextAlign.Center)
                }
                Button(onClick = { scope.openSettings(Destination.Accessibility, phoneRestrictedOpenAccessibilityFailed) },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("phone-restricted-accessibility")) {
                    Text(phoneRestrictedOpenAccessibility, textAlign = TextAlign.Center)
                }
            }
            Paragraph(phoneRestrictedFootnote)
        }
    }
}

/** A noninteractive sketch. TalkBack describes the two steps as one illustration. */
@Composable
private fun RestrictedDiagram(s: L10n, advanced: Boolean) {
    val label = if (advanced) s.phoneRestrictedDiagramAdvanced else s.phoneRestrictedDiagramMenu
    Row(Modifier.fillMaxWidth().padding(12.dp).clearAndSetSemantics { contentDescription = label },
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (second in listOf(false, true)) {
            if (second) Text("→", Modifier.align(Alignment.CenterVertically))
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                OutlinedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(if (advanced && second) s.phoneRestrictedAdvanced else s.phoneRestrictedAppInfo,
                                Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                            if (!advanced) Text("⋮", color = MaterialTheme.colorScheme.primary)
                        }
                        val rows = if (advanced) listOf(s.phoneRestrictedPermissionsManager, s.phoneRestrictedBatterySaver)
                            else listOf(s.phoneControlNotifications, s.phoneRestrictedPermissions, s.phoneRestrictedBattery)
                        for (line in rows) Text(line, style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (second || advanced) Surface(shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.primaryContainer) {
                            Text(if (second) s.phoneRestrictedTitle else s.phoneRestrictedAdvanced,
                                Modifier.fillMaxWidth().padding(6.dp), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                Text(when {
                    second -> if (advanced) s.phoneRestrictedCaptionToggle else s.phoneRestrictedCaptionOption
                    advanced -> s.phoneRestrictedCaptionAdvanced
                    else -> s.phoneRestrictedCaptionMenu
                }, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelMedium,
                    textAlign = TextAlign.Center)
            }
        }
    }
}
