package io.github.kouzakiumi.dsh_pocket.notify

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class NotificationIconTest {
    private val main = File("src/main")
    private val source = main.resolve("kotlin/io/github/kouzakiumi/dsh_pocket")

    @Test fun packageBadgeUsesUmiEvenWhenSystemUiIgnoresTheSmallIcon() {
        val parser = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        val manifest = parser.parse(main.resolve("AndroidManifest.xml"))
        val app = manifest.getElementsByTagName("application").item(0) as Element
        for (attribute in listOf("android:icon", "android:roundIcon")) {
            assertEquals("@mipmap/ic_pocket_umi", app.getAttribute(attribute))
        }
        val icon = parser.parse(main.resolve("res/mipmap-anydpi-v26/ic_pocket_umi.xml"))
        val foreground = icon.getElementsByTagName("foreground").item(0) as Element
        val inset = foreground.getElementsByTagName("inset").item(0) as Element
        assertEquals("@drawable/umi_idle", inset.getAttribute("android:drawable"))
        assertTrue(main.resolve("res/drawable-nodpi/umi_idle.png").isFile)
    }

    @Test fun engineAndLiveNotificationsDoNotAddATrailingPortrait() {
        assertEquals("miui.appIcon", MIUI_APP_ICON)
        for (file in listOf("notify/NotificationIcons.kt", "notify/LiveActivity.kt", "runtime/DshService.kt")) {
            val text = source.resolve(file).readText()
            assertTrue(file, text.contains(".umiIcons("))
            assertFalse(file, text.contains("setLargeIcon"))
        }
    }
}
