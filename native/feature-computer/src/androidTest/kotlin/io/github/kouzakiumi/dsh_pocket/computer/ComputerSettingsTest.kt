package io.github.kouzakiumi.dsh_pocket.computer

import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.platform.app.InstrumentationRegistry
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSecureSecretStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.awaitCancellation
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ComputerSettingsTest {
    @get:Rule val rule = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val file = "computer-test-${UUID.randomUUID()}"
    private val prefs = FlutterSharedPrefsStore(context, file)
    private val store = ComputerStore(prefs, FlutterSecureSecretStore(context, file))
    private val strings = L10n.of(L10nLocale.En)
    private val secret = "cGFpci1zZWNyZXQtMTIzNA"
    private val link = "dshgo://pair?v=1&k=OS0XSjizsb6vrx_oJIcIQcX6UxvG6v22QCwSRmRIjBw" +
        "&s=$secret&n=Desk&a=127.0.0.1:47116"
    private val computer = checkNotNull(ComputerOffer.parse(link)).computer
    private val calls = CopyOnWriteArrayList<Pair<String, String?>>()
    private val cancelled = AtomicBoolean()

    @After fun clearFixture() {
        context.deleteSharedPreferences(file)
    }

    private fun show(initial: String? = null, block: Boolean = false, editOnly: Boolean = false) {
        rule.setContent {
            DshTheme(darkTheme = false) {
                ComputerPanel(strings, initial, store, onBack = {}, initialHost = computer.id.takeIf { editOnly },
                    editOnly = editOnly) { selected, pair ->
                    check(Looper.myLooper() == Looper.getMainLooper())
                    calls.add(selected.key to pair)
                    if (block) {
                        try {
                            awaitCancellation()
                        } finally {
                            cancelled.set(true)
                        }
                    }
                    false
                }
            }
        }
    }

    private fun await(tag: String) {
        rule.waitUntil(5_000) {
            rule.onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun tap(tag: String) {
        rule.waitUntil(5_000) {
            runCatching {
                rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag(tag) and isEnabled())
            }.isSuccess
        }
        rule.onNodeWithTag(tag).performClick()
    }

    @Test fun deepLinkRequiresExplicitConfirmationAndKeepsTheSecretHidden() {
        show(initial = link)
        await("computer.confirm")
        rule.onNodeWithText("Desk").assertIsDisplayed()
        rule.onNodeWithText(secret, substring = true).assertDoesNotExist()
        assertTrue(calls.isEmpty())
        rule.onNodeWithTag("computer.confirm").performClick()
        rule.waitUntil(5_000) { calls.isNotEmpty() }
        assertEquals(computer.key to secret, calls.single())
        assertTrue(store.all().isEmpty())
    }

    @Test fun absentCameraRuntimeAllowsPasteAndDismissWithoutDialing() {
        show()
        tap("computer.scan")
        rule.onNodeWithText(strings.remotePairScannerFailed).assertIsDisplayed()
        tap("computer.paste")
        rule.onNodeWithTag("computer.link").performTextInput(link)
        rule.onNodeWithText(strings.commonContinue).performClick()
        await("computer.confirm")
        rule.onNodeWithText(strings.commonCancel).performClick()
        rule.onNodeWithTag("computer.confirm").assertDoesNotExist()
        assertTrue(calls.isEmpty())
        assertTrue(store.all().isEmpty())
    }

    @Test fun savedComputerCanBeRenamedAndRemovedOnlyOnConfirmation() {
        store.remember(computer, pairing = true)
        show()
        val id = computer.id
        tap("computer.rename.$id")
        rule.onNodeWithTag("computer.edit").performTextReplacement("Office")
        rule.onNodeWithText(strings.commonSave).performClick()
        rule.waitUntil(5_000) { store.all().singleOrNull()?.name == "Office" }
        tap("computer.remove.$id")
        rule.onNodeWithText(strings.commonCancel).performClick()
        assertEquals("Office", store.all().single().name)
        tap("computer.remove.$id")
        rule.onNodeWithText(strings.computerRemoveBody).assertIsDisplayed()
        rule.onNode(
            hasText(strings.computerRemove) and hasAnyAncestor(hasTestTag("computer.remove.confirm")),
        ).performClick()
        rule.waitUntil(5_000) { store.all().isEmpty() }
        assertTrue(calls.isEmpty())
    }

    @Test fun editFromDirectoryNeverDialsOrOffersAnUnconfirmedSwitch() {
        store.remember(computer, pairing = true)
        show(editOnly = true)
        await("computer.edit")
        rule.onNodeWithTag("computer.edit").performTextReplacement("Office")
        rule.onNodeWithText(strings.commonSave).performClick()
        rule.waitUntil(5_000) { store.all().singleOrNull()?.name == "Office" }
        rule.onNodeWithTag("computer.scan").assertDoesNotExist()
        rule.onNodeWithTag("computer.connect." + computer.id).assertDoesNotExist()
        tap("computer.remove." + computer.id)
        rule.onNodeWithText(strings.commonCancel).performClick()
        assertTrue(calls.isEmpty())
    }

    @Test fun savedConnectionDoesNotSendAnOfferAndCanBeCancelled() {
        store.remember(computer, pairing = true)
        show(block = true)
        tap("computer.connect.${computer.id}")
        rule.waitUntil(5_000) { calls.isNotEmpty() }
        tap("computer.cancel")
        rule.waitUntil(5_000) { cancelled.get() }
        assertEquals(computer.key to null, calls.single())
        assertEquals(computer, store.all().single())
    }
}
