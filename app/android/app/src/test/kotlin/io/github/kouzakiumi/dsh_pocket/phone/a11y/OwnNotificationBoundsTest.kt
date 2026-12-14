package io.github.kouzakiumi.dsh_pocket.phone.a11y

import io.github.kouzakiumi.dsh_pocket.phone.PhoneNotificationMarker
import io.github.kouzakiumi.dsh_pocket.phone.SafetyRules
import org.junit.Assert.*
import org.junit.Test

class OwnNotificationBoundsTest {
    private val own = SafetyRules.OWN_PACKAGE
    private val system = ProtectedPages.SYSTEM_UI
    private val mail = "example.mail"
    private val publisherSlot = "android:id/app_name_text"
    private val screen = Box(0, 0, 400, 800)
    private val rowBounds = Box(0, 100, 400, 300)
    private val buttonBounds = Box(220, 230, 380, 280)

    private fun marker(label: String, bounds: Box, desc: Boolean = false): UiNode {
        val text = "[DSH] $label"
        return UiNode(bounds = bounds, text = text.takeUnless { desc }, desc = text.takeIf { desc },
            viewId = "android:id/action0", notificationMarker = PhoneNotificationMarker.onChrome("android:id/action0", false,
                text.takeUnless { desc }, text.takeIf { desc }))
    }

    private val installed = mapOf(own to "DSH Go", mail to "Mail", "example.news" to "News")
    private fun header(pkg: String?, name: String?, id: String = publisherSlot, window: String? = system,
                       editable: Boolean = false) = UiNode(viewId = id, packageName = pkg, text = name,
        bounds = Box(20, 105, 190, 130), editable = editable,
        notificationPublisher = PhoneNotificationMarker.verifiedPublisher(window, id, editable, name, pkg, installed::get))

    private fun row(vararg children: UiNode, bounds: Box = rowBounds, complete: Boolean = true) =
        UiNode(viewId = "com.android.systemui:id/expandableNotificationRow", bounds = bounds,
            children = children.toList(), subtreeReadComplete = complete)

    private fun bounds(vararg children: UiNode): List<Box> = ProtectedPages.ownNotificationBounds(
        listOf(UiWindow(1, WindowKind.SYSTEM, "com.android.systemui", null, screen,
            UiNode(bounds = screen, children = children.toList()))), own)

    @Test fun renderedChromeAcceptsOwnPrefixButNotDraftsOrNotificationBodies() {
        val text = "[DSH] Choose"
        assertTrue(PhoneNotificationMarker.onChrome("android:id/title", false, text, null))
        assertTrue(PhoneNotificationMarker.onChrome("android:id/action0", false, null, text.uppercase()))
        assertFalse(PhoneNotificationMarker.onChrome("android:id/text", false, text, null))
        assertFalse(PhoneNotificationMarker.onChrome("foreign.app:id/title", false, text, null))
        assertFalse(PhoneNotificationMarker.onChrome("android:id/title", false, "quoted $text", null))
        assertFalse(PhoneNotificationMarker.onChrome("com.android.systemui:id/remote_input_text",
            true, text, text))
    }

    @Test fun nativeOwnershipUsesTheInstalledApplicationIdentity() {
        val side = own + ".test"
        val window = listOf(UiWindow(1, WindowKind.SYSTEM, "com.android.systemui", null, screen,
            row(header(mail, "Mail"), UiNode(bounds = buttonBounds, packageName = side))))
        assertEquals(listOf(rowBounds), ProtectedPages.ownNotificationBounds(window, side))
        assertTrue(ProtectedPages.ownNotificationBounds(window, own).isEmpty())
    }

    @Test fun scrollingAreaMustLeaveEveryProtectedRowUntouched() {
        val window = listOf(UiWindow(1, WindowKind.SYSTEM, "com.android.systemui", null, screen,
            row(UiNode(bounds = buttonBounds, packageName = own))))
        assertTrue(ProtectedPages.ownNotificationIn(window, own, Box(0, 299, 3, 301)))
        assertFalse(ProtectedPages.ownNotificationIn(window, own, Box(0, 300, 3, 310)))
    }

    @Test fun actionMarkerProtectsTheWholeNotification() {
        assertEquals(listOf(rowBounds), bounds(row(marker("Allow once", buttonBounds))))
    }

    @Test fun systemAllCapsActionKeepsTheOwnershipMarker() {
        val text = "[dsh] Allow once".uppercase(java.util.Locale.ROOT)
        val action = UiNode(bounds = buttonBounds, text = text,
            notificationMarker = PhoneNotificationMarker.onChrome("android:id/action0", false, text, null))
        assertEquals(listOf(rowBounds), bounds(row(header(mail, "Mail"), action)))
    }

    @Test fun titleMarkerProtectsAnUnmarkedSiblingAction() {
        val protected = bounds(row(header(mail, "Mail"), marker("Confirmation", Box(20, 110, 380, 150)),
            UiNode(text = "Allow once", bounds = buttonBounds, clickable = true)))
        assertTrue(protected.any { it.contains(buttonBounds.centerX, buttonBounds.centerY) })
    }

    @Test fun collapsedTitleNeedsNoActionsOrPublisherHeader() {
        val collapsed = Box(0, 100, 400, 180)
        assertEquals(listOf(collapsed), bounds(row(marker("Confirmation", Box(20, 110, 380, 160)), bounds = collapsed)))
    }

    @Test fun detachedMarkedActionAndDescriptionStillProtectTheirOwnBounds() {
        assertEquals(listOf(buttonBounds), bounds(marker("Continue", buttonBounds, desc = true)))
    }

    @Test fun nativeOwnPackageProtectsTheRowWithoutAnyMarker() {
        assertEquals(listOf(rowBounds), bounds(row(UiNode(bounds = buttonBounds, packageName = own))))
    }

    @Test fun onlyACorroboratedUnambiguousCompleteForeignRowKeepsItsControls() {
        val button = UiNode(text = "Continue", viewId = "android:id/action0", bounds = buttonBounds, clickable = true)
        assertTrue(bounds(row(header(mail, "Mail"), button)).isEmpty())
        for (untrusted in listOf(header(system, "Mail"), header(null, "Mail"), header("android", "Mail"),
            header(mail, "Mail", window = null), header(mail, "Mail", window = mail), header(mail, "M…"),
            header("new.app", "Mail"), header(mail, "Mail", editable = true), header(mail, "Mail", id = "example.mail:id/app_name_text"),
            UiNode(packageName = mail, bounds = buttonBounds))) {
            assertEquals(listOf(rowBounds), bounds(row(untrusted, button)))
        }
        assertEquals(listOf(rowBounds), bounds(row(header(mail, "Mail"), button, complete = false)))
        assertEquals(listOf(rowBounds), bounds(row(header(mail, "Mail"), header("example.news", "News"), button)))
        assertEquals(listOf(rowBounds), bounds(row(header(mail, "Mail"), header(own, "DSH Go"), button)))
    }

    @Test fun cleanCollapsedTitlesAndUnattributedRowsAreProtectedWithoutReadingLabels() {
        val collapsed = Box(0, 100, 400, 160)
        for (title in listOf("正在操作手机", "Controlling the phone", "Mail", "")) {
            val control = UiNode(text = title, viewId = "android:id/title", bounds = collapsed)
            assertEquals(listOf(collapsed), bounds(row(control, bounds = collapsed)))
            assertEquals(listOf(collapsed), bounds(control))
        }
        assertEquals(listOf(collapsed), bounds(row(bounds = collapsed)))
    }

    @Test fun cleanDetachedControlsNeedNeitherAHeaderNorRecognisableWords() {
        val shade = UiNode(viewId = "$system:id/notification_panel", bounds = screen)
        for (label in listOf("暂停", "停止手机操控", "ALLOW ONCE", "Continue", "Unknown label", "")) {
            for (id in listOf("android:id/action0", "com.android.systemui:id/notification_action_text", "oem:id/do_thing", null)) {
                val detached = UiNode(text = label, bounds = buttonBounds, viewId = id, clickable = true)
                assertEquals(listOf(buttonBounds), bounds(shade, detached))
            }
        }
        val detachedEditor = UiNode(text = "a draft", editable = true, bounds = buttonBounds)
        assertEquals(listOf(buttonBounds), bounds(shade, detachedEditor))
        val unclickableActionText = UiNode(desc = "Continue", bounds = buttonBounds, viewId = "android:id/action_text")
        assertEquals(listOf(buttonBounds), bounds(unclickableActionText))
    }

    @Test fun bareActionAfterOemStripsTheSurfaceOnlyAddsADenyAndNeverAuthenticatesAnotherRow() {
        val words = setOf("暂停", "停止手机操控", "allow once", "continue")
        fun possible(pkg: String?, edit: Boolean, click: Boolean, text: String?, desc: String?) =
            PhoneNotificationMarker.possibleAction(pkg, edit, click, text, desc) { words }
        assertTrue(possible(system, false, true, "暂停", null))
        assertTrue(possible(system, false, true, null, "  ALLOW ONCE  "))
        assertFalse(possible(system, true, true, "Continue", null))
        assertFalse(possible(system, false, false, "Continue", null))
        assertFalse(possible(mail, false, true, "Continue", null))
        val action = UiNode(bounds = buttonBounds, clickable = true,
            possibleNotificationAction = possible(system, false, true, "Continue", null))
        assertEquals(listOf(buttonBounds), bounds(action))
        assertTrue(bounds(row(header(mail, "Mail"), action)).isEmpty())
    }

    @Test fun unrelatedSystemWindowsDoNotBecomeNotificationShades() {
        val panel = UiNode(viewId = "$system:id/volume_dialog_root", bounds = rowBounds, children = listOf(
            UiNode(viewId = "$system:id/volume_dialog_settings", clickable = true, bounds = buttonBounds)))
        val power = UiNode(viewId = "$system:id/global_actions_view", bounds = rowBounds, children = listOf(
            UiNode(text = "Power off", clickable = true, bounds = buttonBounds)))
        assertTrue(bounds(panel, power).isEmpty())
    }

    @Test fun nestedChildMayNotLendItsIdentityToTheSummary() {
        val childBounds = Box(0, 200, 400, 290)
        val knownChild = row(header(mail, "Mail"), bounds = childBounds)
        assertEquals(listOf(rowBounds), bounds(row(knownChild)))
        assertEquals(listOf(childBounds), bounds(row(header(mail, "Mail"), row(bounds = childBounds))))
    }

    @Test fun markedRowDoesNotProtectOtherRowsOrQuickSettings() {
        val other = Box(0, 330, 400, 470)
        val quick = Box(20, 20, 100, 80)
        val protected = bounds(row(marker("Confirmation", buttonBounds)),
            row(header(mail, "Mail"), UiNode(text = "Message", bounds = other), bounds = other),
            UiNode(viewId = "$system:id/quick_settings_panel", packageName = system, bounds = quick,
                children = listOf(UiNode(text = "Bluetooth", bounds = quick, clickable = true))))
        assertEquals(listOf(rowBounds), protected)
        assertFalse(protected.any { it.contains(other.centerX, other.centerY) })
        assertFalse(protected.any { it.contains(quick.centerX, quick.centerY) })
    }

    @Test fun eventTextOrApplicationLabelDoesNotInventTheNativeMarkerFact() {
        assertTrue(bounds(row(header(mail, "Mail"), UiNode(text = "[DSH] old event", bounds = buttonBounds))).isEmpty())
        assertEquals(listOf(rowBounds), bounds(row(header(system, "DSH"))))
        assertEquals(listOf(rowBounds), bounds(row(header(system, "Mail"))))
    }

    @Test fun gestureCrossingTheNotificationIsProtectedEvenWhenBothEndpointsAreOutside() {
        val protected = bounds(row(marker("Confirmation", buttonBounds)))
        assertTrue(protected.any { it.intersectsSegment(200, 50, 200, 350) })
        assertFalse(protected.any { it.intersectsSegment(400, 50, 400, 350) })
    }

    @Test fun ordinaryAppContentDoesNotBecomeANotification() {
        val window = UiWindow(1, WindowKind.APP, "other.app", null, screen,
            row(marker("copied text", buttonBounds)))
        assertTrue(ProtectedPages.ownNotificationBounds(listOf(window), own).isEmpty())
    }

    @Test fun focusedReplyFollowsTheCurrentNotificationRow() {
        val editor = UiNode(ref = 4, className = "android.widget.EditText", editable = true, focused = true,
            viewId = "com.android.systemui:id/remote_input_text", bounds = buttonBounds)
        fun windows(vararg rows: UiNode) = listOf(UiWindow(1, WindowKind.SYSTEM, "com.android.systemui", null,
            screen, UiNode(bounds = screen, children = rows.toList())))
        val ordinary = windows(row(header(mail, "Mail"), editor))
        val saved = ScreenFormat.format(ScreenInput("s1", "System UI", "com.android.systemui", 400, 800,
            false, ordinary)).elements.single { it.kind == ElementKind.INPUT }
        fun replyIsProtected(current: List<UiWindow>): Boolean {
            val matching = ScreenFormat.index(current).single { it.kind == ElementKind.INPUT &&
                it.windowId == saved.windowId && it.fingerprint == saved.fingerprint }
            assertEquals(editor.ref, matching.ref)
            return ProtectedPages.ownNotificationAt(current, own, matching.bounds.centerX, matching.bounds.centerY)
        }
        val label = marker("Resident notification", Box(20, 110, 200, 145))
        assertTrue(replyIsProtected(windows(row(label, editor))))
        assertFalse(replyIsProtected(ordinary))
        val adjacent = Box(0, 330, 400, 470)
        assertFalse(replyIsProtected(windows(row(header(mail, "Mail"), editor), row(marker("Confirmation", adjacent), bounds = adjacent))))
    }
}
