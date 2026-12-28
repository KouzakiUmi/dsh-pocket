package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class AboutPageTest {
    @get:Rule val rule = createComposeRule()
    private val s = L10n.forTag("zh")
    private val opened = mutableListOf<String>()
    private val pages = mutableListOf<ShellPage>()
    private val beats = mutableListOf<DshBeat>()
    private val saved = mutableListOf<AboutKeepsakes>()

    @Test fun settingsHelpOffersOverviewFirstOnlyWhenAnAskGuideIsAvailable() {
        val requested = mutableListOf<Pair<GuideTopic, String?>>()
        val available = mutableStateOf<AskGuide?>(null)
        val simple = mutableStateOf(false)
        rule.setContent {
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalAskGuide provides available.value) {
                    val links = SettingsAvailability(true, true, true, simple.value).visibleLinks(SettingsGroup.Help)
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        SettingsGroupRows(SettingsGroup.Help, s, links, null) { page, _, _ ->
                            Text(page.name, Modifier.testTag("link-" + page.name))
                        }
                    }
                }
            }
        }
        val ask = rule.onNodeWithTag("settings-ask-ai")
        ask.assertDoesNotExist()
        rule.onNodeWithTag("link-Community").assertExists()
        rule.runOnIdle { available.value = AskGuide { topic, query -> requested.add(topic to query) } }
        ask.assertHasClickAction().assertTextContains(s.askAiHelpTitle).assertTextContains(s.askAiTooltip)
        assertTrue(ask.getUnclippedBoundsInRoot().top < rule.onNodeWithTag("link-Community").getUnclippedBoundsInRoot().top)
        ask.performClick()
        rule.runOnIdle {
            assertEquals(listOf(GuideTopic.Overview to null), requested)
            simple.value = true
        }
        rule.onNodeWithTag("link-Community").assertDoesNotExist()
        ask.assertExists()
        rule.runOnIdle { available.value = null }
        ask.assertDoesNotExist()
        rule.onNodeWithTag("link-Diagnostics").assertExists()
        rule.onNodeWithTag("link-About").assertExists()
    }

    @Test fun pluginRowsFollowTheirManagementLinkInsideAbilitiesOnly() {
        val entries = PluginEntries(null) { management ->
            management?.invoke(3)
            Text("Plugin form", Modifier.testTag("form"))
        }
        rule.setContent {
            DshTheme(darkTheme = false) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    for (group in listOf(SettingsGroup.Ai, SettingsGroup.Abilities)) {
                        SettingsGroupRows(group, s, group.links, entries) { page, _, count ->
                            Text(page.name + (count?.let { s.hubValuePlugins(it.toLong()) } ?: ""), Modifier.testTag("link-" + page.name))
                        }
                    }
                }
            }
        }
        val form = rule.onNodeWithTag("form")
        val link = rule.onNodeWithTag("link-Plugins").assertTextContains("Plugins" + s.hubValuePlugins(3))
        form.assert(hasAnyAncestor(hasTestTag("settings-group-Abilities")))
        assertTrue(link.getUnclippedBoundsInRoot().top < form.getUnclippedBoundsInRoot().top)
    }

    private val feedback = object : DshFeedback {
        override fun emit(beat: DshBeat, haptic: Boolean, sound: Boolean) {
            if (haptic) beats.add(beat)
        }
    }

    private fun show(initial: AboutKeepsakes = AboutKeepsakes(), zoom: Float = 1f) {
        rule.setContent {
            DshTheme(darkTheme = true) {
                CompositionLocalProvider(
                    LocalDshFeedback provides feedback,
                    LocalDensity provides Density(LocalDensity.current.density, zoom),
                ) {
                    Column(Modifier.width(360.dp).verticalScroll(rememberScrollState())) {
                        AboutContent(s, InstalledPocket("1.0.2", 42), initial,
                            navigate = { pages.add(it) }, remote = { false }, persist = { saved.add(it) },
                            open = { opened.add(it) }, now = { 1700000000000L }, elapsed = { 100L }) {
                            Text(s.updateCheck)
                        }
                    }
                }
            }
        }
    }

    @Test fun versionUpdateLicensesAndEightProfilesRemainReachableAtLargeText() {
        show(zoom = 1.3f)
        rule.onNodeWithText("1.0.2 (42)").assertExists()
        rule.onNodeWithText(s.updateCheck).assertExists()
        rule.onNodeWithTag("licenses").performScrollTo().performClick()
        rule.onNodeWithTag("settings-star").performScrollTo().performClick()
        rule.runOnIdle {
            assertEquals(listOf(ShellPage.Licenses), pages)
            assertEquals(listOf("https://github.com/KouzakiUmi/dsh-pocket"), opened)
            assertTrue(saved.isEmpty())
        }
        val profiles = authorProfiles(s) + upstreamProfiles(s)
        for (profile in profiles) {
            rule.onNodeWithTag(profile.id).performScrollTo().assertHasClickAction().performClick()
        }
        rule.onNodeWithText(s.stateAppDisclaimer, substring = true).performScrollTo().assertIsDisplayed()
        rule.runOnIdle {
            assertEquals(profiles.map { it.url }, opened.drop(1))
            assertTrue(saved.single().visited)
            assertTrue(saved.single().badges.isEmpty())
        }
    }

    @Test fun hintResetsThenTenthTapOpensTicketAndCabinetCanReopenIt() {
        show()
        rule.onNodeWithTag("about-author-website").performScrollTo().performClick()
        val author = rule.onNodeWithTag("about-author-name").performScrollTo()
        repeat(4) { author.performClick() }
        rule.onNodeWithText(s.easterEggKnockHint(6)).assertExists()
        rule.mainClock.advanceTimeBy(KNOCK_GAP + 100)
        rule.onNodeWithText(s.easterEggKnockHint(6)).assertDoesNotExist()
        rule.runOnIdle { beats.clear() }
        repeat(9) { author.performClick() }
        rule.onNodeWithTag("easter-egg-ticket-dialog").assertDoesNotExist()
        author.performClick()
        rule.runOnIdle {
            assertEquals(List(3) { DshBeat.Tick } + List(3) { DshBeat.Tap } +
                List(3) { DshBeat.Press } + DshBeat.Launch, beats)
            assertEquals(1700000000000L, saved.last().badges[KeepsakeBadge.Voyager])
        }
        rule.onNodeWithText("#EC47").assertExists()
        rule.onNodeWithTag("easter-egg-open-cabinet").performScrollTo().performClick()
        rule.onNodeWithText(s.easterEggCabinetTitle).assertExists()
        rule.onNodeWithText(s.stargazerBadgeHint).assertExists()
        rule.onNodeWithText(s.easterEggBadgeVoyagerDesc).assertExists()
        rule.onNodeWithTag("easter-egg-reopen-ticket").performScrollTo().performClick()
        rule.onNodeWithTag("easter-egg-keep-ticket").performScrollTo().performClick()
        author.performScrollTo().performClick()
        rule.onNodeWithText(s.easterEggCabinetTitle).assertExists()
        rule.onNodeWithTag("easter-egg-ticket-dialog").assertDoesNotExist()
    }

    @Test fun migratedPassOpensDirectlyAndOnlyShowsAnExistingEngraving() {
        val previous = AboutKeepsakes.restore("""{
            "unlockedAtMs":1700000000000,"badges":{"chimney_knocker":7},
            "stargazer":{"githubId":42,"login":"octocat","verifiedAtMs":6,"starredAtMs":5}
        }""")
        show(previous)
        rule.onNodeWithTag("about-author-name").performScrollTo().performClick()
        rule.onNodeWithText(s.stargazerBadgeDesc("octocat")).assertHasNoClickAction()
        rule.onNodeWithTag("easter-egg-ticket-dialog").assertDoesNotExist()
        rule.runOnIdle { assertTrue(opened.isEmpty()) }
    }
}
