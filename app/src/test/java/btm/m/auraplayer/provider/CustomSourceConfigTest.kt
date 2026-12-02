package btm.m.auraplayer.provider

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class CustomSourceConfigTest {
    @Test
    fun parsesTheDocumentedTemplate() {
        val config = CustomSourceConfig.fromJson(JSONObject(CustomSourceConfig.TEMPLATE))
        assertEquals("my_source", config.id)
        assertEquals("我的音源", config.name)
        assertEquals("data.songs", config.itemsPath)
        assertEquals("ms", config.durationUnit)
        assertEquals("Clio Player", config.headers["User-Agent"])
    }

    @Test
    fun rejectsBrokenOrReservedConfigs() {
        val valid = JSONObject(CustomSourceConfig.TEMPLATE)
        assertThrows(IllegalArgumentException::class.java) {
            CustomSourceConfig.fromJson(JSONObject(valid.toString()).put("id", "netEase"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            CustomSourceConfig.fromJson(JSONObject(valid.toString()).put("id", "netease"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            CustomSourceConfig.fromJson(JSONObject(valid.toString()).put("searchUrl", "ftp://example.com/{query}"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            CustomSourceConfig.fromJson(JSONObject(valid.toString()).put("searchUrl", "https://example.com/search"))
        }
    }
}
