package mon.launcher.core

import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class OnlinePhotosTest {
    private fun spotlight(vararg ads: String) =
        """{"batchrsp":{"items":[${ads.joinToString(",") { """{"item":${JSONObject.quote("""{"ad":$it}""")}}""" }}]}}"""

    @Test
    fun `spotlight skips items without a picture`() {
        val photos = OnlinePhotos.parseSpotlight(
            spotlight("""{"landscapeImage":{"asset":"https://x/a.jpg"},"title":"Headline"}""", """{"title":"No picture"}"""),
        )
        assertEquals(listOf("https://x/a.jpg"), photos.map { it.url })
    }

    @Test
    fun `chromecast page is read through its script escapes`() {
        val page = """<script>x('initialStateJson', JSON.parse('\x5b\x5b\x5b\x22https:\/\/g\/1\\u003dw1920\x22,\x22Zo\xeb O\\u0027Neil\x22\x5d,\x5b\x22https:\/\/g\/2\x22,null\x5d\x5d,7\x5d')).y('z')</script>"""
        val photo = OnlinePhotos.parseChromecast(page).single()
        assertEquals("https://g/1=w1920", photo.url)
        assertFailsWith<IllegalArgumentException> { OnlinePhotos.parseChromecast("<html>Sign in</html>") }
    }

    @Test
    fun `ids tell pictures apart and survive saving`() {
        val (a, b) = OnlinePhotos.parseSpotlight(
            spotlight("""{"landscapeImage":{"asset":"https://x/a.jpg"},"copyright":"© A"}""", """{"landscapeImage":{"asset":"https://x/b.jpg"},"copyright":"© B"}"""),
        )
        assertNotEquals(a.id, b.id)
        assertTrue(a.id.matches(Regex("[a-z0-9]+")))
        assertEquals(a, OnlinePhoto.fromJson(JSONObject(a.toJson().toString())))
    }
}
