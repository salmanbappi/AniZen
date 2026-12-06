package eu.kanade.tachiyomi.data.comments

import eu.kanade.tachiyomi.data.comments.model.CommentAttachment
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CommentGifAndUploadTest {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    @Test
    fun `sniffMimeType identifies gif webp png jpeg and heic magic bytes`() {
        val gif89a = "GIF89a\u0001\u0000".encodeToByteArray()
        val gif87a = "GIF87a\u0001\u0000".encodeToByteArray()
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        val webp = "RIFF\u0000\u0000\u0000\u0000WEBP".encodeToByteArray()
        val heic = byteArrayOf(0, 0, 0, 24) + "ftypheic".encodeToByteArray()

        assertEquals("image/gif", CommentImageUploader.sniffMimeType(gif89a))
        assertEquals("image/gif", CommentImageUploader.sniffMimeType(gif87a))
        assertEquals("image/png", CommentImageUploader.sniffMimeType(png))
        assertEquals("image/jpeg", CommentImageUploader.sniffMimeType(jpeg))
        assertEquals("image/webp", CommentImageUploader.sniffMimeType(webp))
        assertEquals("image/heic", CommentImageUploader.sniffMimeType(heic))
        assertNull(CommentImageUploader.sniffMimeType("plain".encodeToByteArray()))
    }

    @Test
    fun `host response extractors validate expected HTTPS URLs`() {
        assertEquals(
            "https://files.catbox.moe/abc123.gif",
            CommentImageUploader.extractCatboxUrl("  https://files.catbox.moe/abc123.gif \n"),
        )
        assertNull(CommentImageUploader.extractCatboxUrl("https://evil.example/abc123.gif"))

        val html = """<script>PF.obj.config.auth_token = "deadbeef1234";</script>"""
        assertEquals("deadbeef1234", CommentImageUploader.extractImgbbToken(html))

        val imgbbOk = """{"status_code":200,"image":{"url":"https://i.ibb.co/xyz/test.gif"}}"""
        val imgbbBadHost = """{"status_code":200,"image":{"url":"https://other.site/test.gif"}}"""
        assertEquals("https://i.ibb.co/xyz/test.gif", CommentImageUploader.extractImgbbUrl(imgbbOk, json))
        assertNull(CommentImageUploader.extractImgbbUrl(imgbbBadHost, json))

        val pomfOk = """{"success":true,"files":[{"url":"https://pomf2.lain.la/f/abc.png"}]}"""
        assertEquals("https://pomf2.lain.la/f/abc.png", CommentImageUploader.extractPomfUrl(pomfOk, json))
    }

    @Test
    fun `parseResponse decodes Klipy tinygif items and skips invalid entries`() {
        val payload = """
            {
              "results": [
                {
                  "id": "k1",
                  "media_formats": {
                    "tinygif": {
                      "url": "https://static.klipy.com/ii/demo/test.gif",
                      "preview": "",
                      "dims": [320, 180]
                    }
                  }
                },
                {
                  "id": "invalid",
                  "media_formats": {
                    "tinygif": {
                      "url": "javascript:alert(1)"
                    }
                  }
                }
              ]
            }
        """.trimIndent()

        val items = KlipyGifClient.parseResponse(payload, json)
        assertEquals(1, items.size)
        val first = items.first()
        assertEquals("k1", first.id)
        assertEquals("https://static.klipy.com/ii/demo/test.gif", first.url)
        assertEquals("https://static.klipy.com/ii/demo/test.gif", first.previewUrl)
        assertEquals(320, first.width)
        assertEquals(180, first.height)
    }

    @Test
    fun `parseResponse returns empty list on malformed JSON`() {
        assertTrue(KlipyGifClient.parseResponse("not-json", json).isEmpty())
    }

    @Test
    fun `buildFinalContent preserves gif and image markdown alt tags`() {
        val attachments = listOf(
            CommentAttachment(
                id = "1",
                fileName = "GIF",
                mimeType = "image/gif",
                previewUri = null,
                uploadedUrl = "https://static.klipy.com/ii/demo/test.gif",
                markdownAlt = "gif",
                isUploading = false,
            ),
            CommentAttachment(
                id = "2",
                fileName = "shot.png",
                mimeType = "image/png",
                previewUri = null,
                uploadedUrl = "https://files.catbox.moe/shot.png",
                markdownAlt = "image",
                isUploading = false,
            ),
        )

        val formatted = CommentThreadMutations.buildFinalContent("Great episode!", attachments)
        assertEquals(
            "Great episode!\n\n![gif](https://static.klipy.com/ii/demo/test.gif)\n![image](https://files.catbox.moe/shot.png)",
            formatted,
        )
    }
}
