package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.chat.ChatMediaRequest
import io.github.kouzakiumi.dsh_pocket.chat.ChatMediaResult
import io.github.kouzakiumi.dsh_pocket.chat.ChatMediaCost
import io.github.kouzakiumi.dsh_pocket.chat.ChatMediaFile
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import io.github.kouzakiumi.dsh_pocket.chat.GenerateHeader
import org.junit.Test

class MediaGenerationTest {
    @Test fun cardGeometryReservesTheFirstKnownAspectAndLeavesTheSameGapsAtTheWindowCap() {
        val result = ChatMediaResult(false, ToolStatus.SUCCEEDED, listOf("a.png", "b.png"),
            request = ChatMediaRequest(ratio = " 16 : 9 "), fileInfo = mapOf(
                "a.png" to ChatMediaFile(height = 700), "b.png" to ChatMediaFile(1536, 2048)))
        assertEquals(.75f, result.batchAspect(), .0001f)
        assertEquals(16f / 9f, result.copy(fileInfo = emptyMap()).batchAspect(), .0001f)
        assertEquals(1f, result.copy(fileInfo = emptyMap(), request = ChatMediaRequest(ratio = "0:9")).batchAspect(), .0001f)
        assertEquals(16f / 9f, ChatMediaResult(true, ToolStatus.RUNNING, emptyList()).batchAspect(), .0001f)
        assertEquals(270f, mediaGridCells(1, 9f / 16, 288f, 844f).single().width, .01f)
        assertEquals(247.2f, mediaGridCells(1, 1f, 688f, 412f).single().height, .01f)
        for (width in listOf(288f, 358f, 688f)) for (aspect in listOf(1f, .75f, 9f / 16, 1.25f, 16f / 9)) {
            for (n in 1..4) {
                val cells = mediaGridCells(n, aspect, width, 844f)
                assertEquals(n, cells.size)
                assertTrue(cells.all { it.left >= 0 && it.right <= width + .01f && it.top >= 0 && it.bottom <= 480.01f })
                cells.forEach { assertEquals(aspect, it.width / it.height, .001f) }
                if (n == 1) continue
                val stacked = aspect >= 1.25f && n < 4
                if (stacked) assertEquals(cells[0].bottom + 4f, cells[1].top, .01f)
                else assertEquals(cells[0].right + 4f, cells[1].left, .01f)
                if (n == 3 && !stacked) {
                    assertEquals(cells[0].bottom, cells[2].bottom, .01f)
                    assertEquals(cells[1].bottom + 4f, cells[2].top, .01f)
                }
                if (n == 4) assertEquals(cells[0].bottom + 4f, cells[2].top, .01f)
            }
        }
    }

    @Test fun resultFactsUseTheWholeBatchReceiptAndRoundTheActualVideoClip() {
        val s = L10n.forTag("en")
        val batch = ChatMediaResult(false, ToolStatus.SUCCEEDED, listOf("cat-1.png", "cat-2.png"),
            request = ChatMediaRequest(ratio = "3:4", amount = 3), cost = ChatMediaCost(0.6, "CNY"))
        assertEquals(listOf("3:4", s.mediaPartial(2, 3), s.mediaCostEstimate("¥0.60")), batch.metaTail(s))
        assertEquals(listOf("3:4", s.mediaPartial(2, 3)), batch.copy(cost = null).metaTail(s))
        assertEquals(listOf(s.mediaCount(3)), batch.copy(status = ToolStatus.FAILED).metaTail(s))
        val video = batch.copy(video = true, files = listOf("clip.mp4"),
            request = ChatMediaRequest(amount = 5, detail = "720p"), cost = ChatMediaCost(4.0, "usd"))
        assertEquals(listOf("720p", s.mediaCostEstimate("$4")), video.metaTail(s))
        assertEquals(listOf(s.mediaSeconds(5), "720p"), video.copy(status = ToolStatus.RUNNING).metaTail(s))
        assertEquals("1:20", ChatMediaFile(duration = 79.6).clip())
        assertEquals("0:05", ChatMediaFile(duration = 4.5).clip())
        assertNull(ChatMediaFile().clip())
    }

    @Test fun generatedFileActionsCannotEscapeTheVerifiedResultOrCarryDetailsFromAnOlderState() {
        val valid = listOf("images/still.webp", "movie.mp4")
        val untrusted = listOf("a.txt", "../bad.jpg", "/etc/passwd", "file:x.png", "~/photo.jpg",
            "content://phone/evil.png", "https://example.test/evil.png")
        val batch = ChatMediaResult(false, ToolStatus.SUCCEEDED, untrusted + valid + valid,
            fileInfo = (untrusted + valid + "poster.png").associateWith { ChatMediaFile(64, 64) })
        assertEquals(valid, batch.verifiedMedia().files)
        assertEquals(valid, batch.verifiedMedia().fileInfo.keys.toList())
        assertTrue(batch.copy(status = ToolStatus.RUNNING).verifiedMedia().files.isEmpty())
        assertTrue(batch.copy(status = ToolStatus.FAILED).verifiedMedia().fileInfo.isEmpty())
    }

    @Test fun pricesAndChoicesRespectTheHostCatalogue() {
        assertEquals("¥0.60", GenerationPrice(0.3, "CNY", false).estimate(2))
        assertEquals("$1", GenerationPrice(0.25, "usd", true).estimate(4))
        assertEquals("€0.25", GenerationPrice(0.25, "eur", false).estimate(null))
        assertEquals("JPY 20", GenerationPrice(20.0, "jpy", false).format())
        assertNull(GenerationPrice(0.15, "cny", true).estimate(null))
        fun entry(json: String) = GenerationModel("svc", "v1", "Model", true,
            Json.parseToJsonElement(json).jsonObject, 1, "ns")
        assertNull(entry("""{"price":{"amount":-1}}""").price)
        assertNull(entry("""{"price":{"amount":"0.7"}}""").price)
        val model = entry("""{"price":{"amount":0.15,"unit":"second"},
            "durations":[4,8,10,20],"resolutions":["720p","1080p","2160p","4k"]}""")
        assertEquals(GenerationPrice(0.15, "CNY", true), model.price)
        assertEquals(listOf(4, 8, 10), model.durations)
        assertEquals(listOf("720p", "1080p"), model.resolutions)
        assertNull(image.price)
    }

    private val data = Json.parseToJsonElement("""{
        "ratios":["16:9","1:1"],"durations":[4,6,10],"maxRefs":1,
        "resolutions":["720p","1080p"],"qualities":["high","standard"]
    }""").jsonObject
    private val image = GenerationModel("one", "v1", "Light", false, data, 2, "ns", "a")
    private val video = GenerationModel("video", "v1", "Motion", true, data, 1, "ns", "b")
    private val result = ChatMediaResult(false, ToolStatus.SUCCEEDED, listOf("a.png"),
        request = ChatMediaRequest("v1", null, "a", "1:2", 10, "high"))

    @Test fun editingPinsTheOriginalServiceAndNeverGuessesFromAnAmbiguousLabel() {
        val peer = GenerationModel("other", "v1", "Light", false, data, 4, "ns", "a")
        val choices = listOf(peer, image, video)
        fun restore(text: String) = choices.restore(
            requireNotNull(GenerateHeader.parse(text + "\ncat")).first, emptyList())
        assertEquals("〔生成图像 · 1:1 · 2 张 · 质量=high · Light〈one/v1〉〕",
            restore("〔生成图像 · 2:3 · 4 张 · 质量=high · Old〈one/v1〉〕")?.header)
        assertEquals("", restore("〔生成图像 · Light〕")?.header)
        assertEquals("", restore("〔生成图像 · Light〈retired/v1〉〕")?.header)
        assertEquals("〔生成视频 · 16:9 · 4 秒 · 720p · Motion〈video/v1〉〕", restore("〔生成视频〕")?.header)
    }

    @Test fun onlyAnUnambiguousLiveModelCanSendWithoutGoingBackToThePicker() {
        val peer = GenerationModel("other", "v1", "Light", false, data, 4, "ns", "a")
        assertNull(listOf(peer, image).fitMedia(result))
        assertNull(listOf(image).fitMedia(result.copy(request = result.request.copy(provider = "old"))))
        assertNull(listOf(video).fitMedia(result))
        assertEquals("〔生成图像 · 1:1 · 2 张 · 质量=high · Light〈one/v1〉〕",
            listOf(image, video).fitMedia(result)?.header)
    }

    @Test fun videoUsesTheNearestDurationAndOnlyAdvertisedTokens() {
        val spec = ChatMediaRequest("v1", null, "b", "9:16", 5, "720p〕\ntext")
        assertEquals("〔生成视频 · 16:9 · 4 秒 · 720p · Motion〈video/v1〉〕",
            listOf(video).fitMedia(result.copy(video = true, request = spec))?.header)
        assertTrue(video.supportsInput)
        assertTrue(generatedVideo("dir/test.MOV"))
        assertFalse(generatedVideo("dir/test.mov.jpeg"))
    }
}
