package mon.launcher.core

import org.json.JSONArray
import org.json.JSONObject

/** A picture from the internet, for a changing wallpaper. */
data class OnlinePhoto(
    /** The same each time a site lists this picture. Safe as a file name. */
    val id: String,
    val url: String,
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("url", url)

    companion object {
        fun fromJson(json: JSONObject) = OnlinePhoto(json.getString("id"), json.getString("url"))
    }
}

/** The sites' own lists, read when needed, so no picture is listed in the app. */
object OnlinePhotos {
    /** What Windows shows on its lock screen. Each request gives [SPOTLIGHT_BATCH] at random. */
    const val SPOTLIGHT_BATCH = 4
    const val SPOTLIGHT_URL =
        "https://fd.api.iris.microsoft.com/v4/api/selection?placement=88000820&bcnt=$SPOTLIGHT_BATCH&country=US&locale=en-US&fmt=json"

    /** The page a Chromecast shows while idle: 50 at random. */
    const val CHROMECAST_URL = "https://clients3.google.com/cast/chromecast/home"

    fun parseSpotlight(json: String): List<OnlinePhoto> =
        JSONObject(json).getJSONObject("batchrsp").getJSONArray("items").objects().mapNotNull { item ->
            val ad = JSONObject(item.getString("item")).optJSONObject("ad") ?: return@mapNotNull null
            val url = ad.optJSONObject("landscapeImage")?.optString("asset")?.takeIf(::isHttps) ?: return@mapNotNull null
            OnlinePhoto(idOf("m", url), url)
        }

    fun parseChromecast(html: String): List<OnlinePhoto> {
        val start = html.indexOf(CHROMECAST_DATA).also { require(it >= 0) { "No list in the page" } } + CHROMECAST_DATA.length
        val photos = JSONArray(unescapeScript(html, start)).getJSONArray(0)
        return (0 until photos.length()).map(photos::getJSONArray).mapNotNull { photo ->
            val url = photo.optString(0).takeIf(::isHttps) ?: return@mapNotNull null
            // The ones without a photographer advertise something.
            val author = if (photo.isNull(1)) "" else photo.optString(1).trim()
            if (author.isEmpty()) null else OnlinePhoto(idOf("g", url), url)
        }
    }

    private fun JSONArray.objects() = (0 until length()).map(::getJSONObject)
    private fun isHttps(url: String) = url.startsWith("https://")

    private fun idOf(site: String, key: String) =
        site + java.security.MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).take(8).joinToString("") { "%02x".format(it) }

    /** The text of the JavaScript string in single quotes that starts at [start]. */
    private fun unescapeScript(source: String, start: Int): String = buildString {
        var i = start
        while (source[i] != '\'') {
            if (source[i] != '\\') {
                append(source[i++])
                continue
            }
            val hexDigits = when (source[i + 1]) { 'x' -> 2; 'u' -> 4; else -> 0 }
            if (hexDigits > 0) append(source.substring(i + 2, i + 2 + hexDigits).toInt(16).toChar())
            else append(when (val c = source[i + 1]) { 'n' -> '\n'; 't' -> '\t'; 'r' -> '\r'; else -> c })
            i += 2 + hexDigits
        }
    }

    private const val CHROMECAST_DATA = "JSON.parse('"
}
