package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.chat.ChatMediaRequest
import io.github.kouzakiumi.dsh_pocket.chat.ChatMediaResult
import io.github.kouzakiumi.dsh_pocket.nativeclient.ToolStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import io.github.kouzakiumi.dsh_pocket.chat.GenerateHeader
import org.junit.Test

class MediaGenerationTest {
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
