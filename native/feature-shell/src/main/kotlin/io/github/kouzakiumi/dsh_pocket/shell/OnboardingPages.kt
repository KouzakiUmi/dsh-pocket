package io.github.kouzakiumi.dsh_pocket.shell

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.ThemeModePreference as Mode

/** The original single scrolling column also works with large text and a visible keyboard. */
@Composable
internal fun OnboardingScaffold(
    step: Int = 0, count: Int = 5, capsule: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (step > 0) Row(
            Modifier.widthIn(max = 440.dp).fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp)
                .testTag("setup-progress-$step-$count"),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            repeat(count) { index ->
                Spacer(Modifier.weight(1f).height(3.dp).background(
                    if (index < step) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                    CircleShape))
            }
        }
        BoxWithConstraints(Modifier.weight(1f).widthIn(max = 440.dp).fillMaxWidth()) {
            val minimum = maxHeight
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = minimum)
                    .padding(horizontal = 24.dp, vertical = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center, content = content,
            )
        }
        capsule?.invoke()
    }
}

@Composable
internal fun SetupHeader(icon: Int, title: String, message: String, warning: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(18.dp), color = if (warning) DshThemeTokens.colors.warning.copy(alpha = .13f)
        else colors.primaryContainer) {
        Box(Modifier.size(54.dp), contentAlignment = Alignment.Center) {
            ChatGlyph(icon, size = 29, color = if (warning) DshThemeTokens.colors.warning else colors.onPrimaryContainer)
        }
    }
    Spacer(Modifier.height(18.dp))
    Text(title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
    Spacer(Modifier.height(8.dp))
    Text(message, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
        color = colors.onSurfaceVariant)
    Spacer(Modifier.height(24.dp))
}

@Composable
internal fun SetupButton(label: String, tag: String, enabled: Boolean = true, click: () -> Unit) {
    Button(onClick = click, enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag(tag)) { Text(label) }
}

@Composable
internal fun SetupOption(
    tag: String, title: String, detail: String, icon: Int, checked: Boolean, recommended: String? = null,
    enabled: Boolean = true, choose: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp).testTag(tag)
        .selectable(checked, enabled = enabled, role = Role.RadioButton, onClick = choose),
        color = if (checked) colors.primary.copy(alpha = .08f) else colors.surfaceContainer,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, if (checked) colors.primary else colors.outlineVariant)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            ChatGlyph(icon, size = 24, color = if (checked) colors.primary else colors.onSurfaceVariant)
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (recommended != null) Text(recommended, color = colors.primary, style = MaterialTheme.typography.labelMedium)
                Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            RadioButton(checked, null, enabled = enabled)
        }
    }
}

@Composable
internal fun WelcomeNotice(s: L10n, animate: Boolean, enabled: Boolean, next: () -> Unit) {
    OnboardingScaffold {
        val progress = remember { Animatable(if (animate) 0f else 1f) }
        LaunchedEffect(animate) { if (animate) progress.animateTo(1f, tween(540)) else progress.snapTo(1f) }
        Box(Modifier.size(220.dp, 108.dp).graphicsLayer {
            alpha = progress.value
            scaleX = .86f + .14f * alpha
            scaleY = scaleX
        }, contentAlignment = Alignment.Center) {
            val tint = MaterialTheme.colorScheme.primary
            Spacer(Modifier.requiredSize(220.dp).background(Brush.radialGradient(listOf(tint.copy(alpha = .16f), Color.Transparent))))
            AsyncImage("file:///android_asset/pocket/umi.png", null, Modifier.size(60.dp))
        }
        Spacer(Modifier.height(12.dp))
        Text("DSH Pocket", fontSize = 15.sp, letterSpacing = 3.sp, color = DshThemeTokens.colors.textTertiary)
        Spacer(Modifier.height(10.dp))
        Text(s.shellWelcomeMessage, textAlign = TextAlign.Center, style = MaterialTheme.typography.displaySmall)
        Spacer(Modifier.height(80.dp))
        SetupButton(s.shellGetStarted, "notice-Welcome", enabled, next)
        Spacer(Modifier.height(16.dp))
        Text(s.appSlogan, style = MaterialTheme.typography.labelSmall, color = DshThemeTokens.colors.textTertiary)
    }
}

@Composable
internal fun ChannelsNotice(s: L10n, enabled: Boolean, next: () -> Unit) {
    val uri = LocalUriHandler.current
    var failed by remember { mutableStateOf(false) }
    OnboardingScaffold {
        SetupHeader(0xe085, s.shellOfficialChannelsTitle, s.shellOfficialChannelsMessage, warning = true)
        val sections = listOf(
            s.shellOfficialDownloadSection to listOf(
                Triple(s.shellOfficialGithubRepo, "github.com/KouzakiUmi/dsh-pocket", "github.com/KouzakiUmi/dsh-pocket"),
                Triple(s.shellOfficialWebsite, "github.com/KouzakiUmi/dsh-pocket/releases/latest", "github.com/KouzakiUmi/dsh-pocket/releases/latest")),
            s.shellOfficialAuthorSection("KouzakiUmi") to listOf(
                Triple(s.hubAboutGithub, "@KouzakiUmi", "github.com/KouzakiUmi"),
                Triple(s.hubAboutBilibili, "space.bilibili.com/3044708", "space.bilibili.com/3044708")),
            (s.hubAboutUpstream + " · ccch1mneyyy") to listOf(
                Triple(s.hubAboutUpstreamRepo, "github.com/ccch1mneyyy/dsh-go", "github.com/ccch1mneyyy/dsh-go"),
                Triple(s.hubAboutPersonalSite, "chimneys.ai", "chimneys.ai"),
                Triple(s.hubAboutGithub, "@ccch1mneyyy", "github.com/ccch1mneyyy"),
                Triple(s.hubAboutBilibili, "ccchimneyyy", "b23.tv/9WBns6Y"),
                Triple(s.hubAboutX, "@cccch1mneyyyy", "x.com/cccch1mneyyyy")),
        )
        for ((section, rows) in sections) {
            DshSettingsSection(title = section) {
                for ((title, handle, address) in rows) {
                    DshSettingsRow(title, subtitle = handle, onClick = {
                        failed = runCatching { uri.openUri("https://" + address) }.isFailure
                    })
                }
            }
            Spacer(Modifier.height(16.dp))
        }
        if (failed) Text(s.commonFailed, color = MaterialTheme.colorScheme.error)
        SetupButton(s.shellOfficialChannelsContinue, "notice-Channels", enabled, next)
    }
}

@Composable
internal fun SlimOptions(s: L10n, enabled: Boolean, save: (Boolean) -> Unit) {
    var slim by rememberSaveable { mutableStateOf(false) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var community by rememberSaveable { mutableStateOf(false) }
    BackHandler(picking) { picking = false }
    if (picking) {
        SetupHeader(0xe03b, s.slimPickTitle, s.slimPickMessage)
        DshSettingsSection {
            DshSettingsRow(s.hubSettingsCommunity, subtitle = s.slimCommunityDetail,
                modifier = Modifier.testTag("slim-community"), showChevron = false, enabled = enabled,
                trailing = { Checkbox(community, null) }, onClick = { community = !community })
        }
        Spacer(Modifier.height(32.dp))
        SetupButton(s.slimPickConfirm, "slim-confirm", enabled) { save(community) }
        TextButton(onClick = { picking = false }, enabled = enabled) { Text(s.commonBack) }
    } else {
        SetupHeader(0xe03b, s.slimStepTitle, s.slimStepMessage)
        SetupOption("slim-full", s.slimStepFull, s.slimStepFullDetail, 0xe0b9, !slim) { slim = false }
        SetupOption("slim-light", s.slimTitle, s.slimStepSlimDetail, 0xe03b, slim) { slim = true }
        Spacer(Modifier.height(24.dp))
        SetupButton(s.commonContinue, "slim-continue", enabled) { if (slim) picking = true else save(false) }
    }
}

@Composable
internal fun SetupAppearance(s: L10n, shell: ShellModel, config: ShellConfiguration, low: Boolean, next: () -> Unit) {
    val settings = config.appearance
    val saving by shell.saving.collectAsState()
    val failed by shell.saveFailed.collectAsState()
    SetupHeader(0xe03b, s.setupAppearanceTitle, s.setupAppearanceMessage)
    Surface(Modifier.fillMaxWidth().testTag("setup-appearance-card"), shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for ((mode, label) in listOf(Mode.LIGHT to s.commonLight, Mode.DARK to s.commonDark, Mode.SYSTEM to s.commonFollowSystem)) {
                    FilterChip(selected = settings.themeMode == mode, onClick = { shell.save { setThemeMode(mode) } },
                        enabled = !saving, label = { Text(label) }, modifier = Modifier.weight(1f).testTag("setup-mode-" + mode.wireValue))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                for ((id, label) in accentPresets(s)) {
                    val picked = config.pack == null && settings.accentSource == AccentSourcePreference.PRESET &&
                        settings.accentPresetId == id
                    Box(Modifier.weight(1f).height(48.dp).testTag("setup-accent-$id")
                        .semantics { contentDescription = label }
                        .selectable(picked, enabled = !saving, role = Role.RadioButton, onClick = {
                            shell.save {
                                setAccentPreset(id) && setAccentSource(AccentSourcePreference.PRESET) &&
                                    (settings.themePackId == null || setThemePack(null))
                            }
                        }), contentAlignment = Alignment.Center) {
                        val seed = DshAccent.preset(id).seed
                        Spacer(Modifier.size(36.dp)
                            .then(if (picked) Modifier.border(2.dp, seed, CircleShape) else Modifier)
                            .padding(5.dp).background(seed, CircleShape))
                    }
                }
            }
        }
    }
    if (low) {
        Spacer(Modifier.height(12.dp))
        val light = config.options.performance != PerformanceMode.Full
        DshSettingsSection {
            DshSettingsRow(s.setupLightMode, subtitle = s.performanceLightHint,
                showChevron = false, modifier = Modifier.testTag("setup-light-mode"), enabled = !saving,
                trailing = { Switch(light, null) }, onClick = {
                    shell.change { performance(if (light) PerformanceMode.Full else PerformanceMode.Light) }
                })
        }
    }
    if (failed) Text(s.commonSaveFailedRetry, color = MaterialTheme.colorScheme.error)
    Spacer(Modifier.height(32.dp))
    SetupButton(s.commonContinue, "notice-Appearance", !saving, next)
}
