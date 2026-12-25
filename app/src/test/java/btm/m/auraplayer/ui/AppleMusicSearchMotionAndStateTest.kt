package btm.m.auraplayer.ui

import btm.m.auraplayer.data.SearchCategory
import btm.m.auraplayer.data.Song
import btm.m.auraplayer.data.decodeSearchHistory
import btm.m.auraplayer.data.encodeSearchHistory
import btm.m.auraplayer.data.mergeSearchHistory
import btm.m.auraplayer.data.removeSearchHistoryEntry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AppleMusicSearchMotionAndStateTest {

    @Test
    fun morphFrameAlignsExactlyAtEndpointsAndStaysContinuous() {
        val anchor = SearchRectPx(left = 900f, top = 2100f, width = 160f, height = 160f)
        val target = SearchRectPx(left = 48f, top = 120f, width = 820f, height = 144f)
        val iconSize = 66f
        val iconStartPad = 45f

        val startFrame = computeSearchMorphFrame(
            anchor = anchor,
            target = target,
            progress = 0f,
            iconSizePx = iconSize,
            fieldIconStartPaddingPx = iconStartPad,
            cancelSlideDistancePx = 60f,
            contentSlideDistancePx = 54f,
            bottomNavSlideDistancePx = 60f,
        )
        assertEquals(anchor.left, startFrame.left, 0.01f)
        assertEquals(anchor.top, startFrame.top, 0.01f)
        assertEquals(anchor.width, startFrame.width, 0.01f)
        assertEquals(anchor.height, startFrame.height, 0.01f)
        assertEquals(anchor.width / 2f, startFrame.cornerRadius, 0.01f)
        assertEquals((anchor.width - iconSize) / 2f, startFrame.iconLeftOffset, 0.01f)
        assertEquals(0f, startFrame.fieldContentAlpha, 0.001f)
        assertEquals(0f, startFrame.cancelAlpha, 0.001f)
        assertEquals(0f, startFrame.scrimAlpha, 0.001f)
        assertEquals(0f, startFrame.contentAlpha, 0.001f)
        assertEquals(1f, startFrame.bottomNavAlpha, 0.001f)
        assertEquals(1f, startFrame.bottomNavScale, 0.001f)

        val endFrame = computeSearchMorphFrame(
            anchor = anchor,
            target = target,
            progress = 1f,
            iconSizePx = iconSize,
            fieldIconStartPaddingPx = iconStartPad,
            cancelSlideDistancePx = 60f,
            contentSlideDistancePx = 54f,
            bottomNavSlideDistancePx = 60f,
        )
        assertEquals(target.left, endFrame.left, 0.01f)
        assertEquals(target.top, endFrame.top, 0.01f)
        assertEquals(target.width, endFrame.width, 0.01f)
        assertEquals(target.height, endFrame.height, 0.01f)
        assertEquals(target.height / 2f, endFrame.cornerRadius, 0.01f)
        assertEquals(iconStartPad, endFrame.iconLeftOffset, 0.01f)
        assertEquals(1f, endFrame.fieldContentAlpha, 0.001f)
        assertEquals(1f, endFrame.cancelAlpha, 0.001f)
        assertEquals(0f, endFrame.cancelTranslationX, 0.01f)
        assertEquals(1f, endFrame.scrimAlpha, 0.001f)
        assertEquals(1f, endFrame.contentAlpha, 0.001f)
        assertEquals(0f, endFrame.bottomNavAlpha, 0.001f)

        // 中段飞行期（p = 0.45f）文字与筛选内容尚未显现，避免飞行胶囊压过下方文字
        val midFlight = computeSearchMorphFrame(
            anchor = anchor,
            target = target,
            progress = 0.45f,
            iconSizePx = iconSize,
            fieldIconStartPaddingPx = iconStartPad,
            cancelSlideDistancePx = 60f,
            contentSlideDistancePx = 54f,
            bottomNavSlideDistancePx = 60f,
        )
        assertEquals(0f, midFlight.fieldContentAlpha, 0.001f)
        assertEquals(0f, midFlight.contentAlpha, 0.001f)
        assertEquals(0f, midFlight.bottomNavAlpha, 0.001f)

        // 全程采样及轻微弹簧过冲均无 NaN、尺寸为正且透明度严格位于 [0, 1]
        val samples = listOf(-0.02f, 0f, 0.12f, 0.25f, 0.45f, 0.65f, 0.85f, 1f, 1.02f)
        for (p in samples) {
            val frame = computeSearchMorphFrame(
                anchor = anchor,
                target = target,
                progress = p,
                iconSizePx = iconSize,
                fieldIconStartPaddingPx = iconStartPad,
                cancelSlideDistancePx = 60f,
                contentSlideDistancePx = 54f,
                bottomNavSlideDistancePx = 60f,
            )
            assertFalse("NaN width at p=$p", frame.width.isNaN())
            assertTrue("Positive width at p=$p", frame.width > 0f)
            assertTrue("Positive height at p=$p", frame.height > 0f)
            assertEquals(minOf(frame.width, frame.height) * 0.5f, frame.cornerRadius, 0.01f)
            assertTrue(frame.fieldContentAlpha in 0f..1f)
            assertTrue(frame.cancelAlpha in 0f..1f)
            assertTrue(frame.contentAlpha in 0f..1f)
            assertTrue(frame.bottomNavAlpha in 0f..1f)
        }
    }

    @Test
    fun searchHistoryMergeRemoveAndCodecWorkReliably() {
        var list = emptyList<String>()
        list = mergeSearchHistory(list, "  周杰伦  ")
        list = mergeSearchHistory(list, "Jay Chou")
        list = mergeSearchHistory(list, "   ")
        list = mergeSearchHistory(list, "jay chou")
        assertEquals(listOf("jay chou", "周杰伦"), list)

        // 超过上限自动裁剪
        repeat(20) { idx ->
            list = mergeSearchHistory(list, "Term $idx", maxItems = 16)
        }
        assertEquals(16, list.size)
        assertEquals("Term 19", list.first())

        val removed = removeSearchHistoryEntry(list, "term 19")
        assertEquals(15, removed.size)
        assertFalse(removed.any { it.equals("Term 19", ignoreCase = true) })

        val encoded = encodeSearchHistory(removed)
        assertEquals(removed, decodeSearchHistory(encoded))
        assertEquals(emptyList<String>(), decodeSearchHistory("not-valid-json"))
    }

    @Test
    fun searchUiStateMachineCoversAllStates() {
        assertEquals(SearchUiState.IDLE, resolveSearchUiState("", searching = false, error = null, resultCount = 0))
        assertEquals(SearchUiState.IDLE, resolveSearchUiState("   ", searching = true, error = "err", resultCount = 0))
        assertEquals(SearchUiState.LOADING, resolveSearchUiState("周杰伦", searching = true, error = null, resultCount = 0))
        assertEquals(SearchUiState.ERROR, resolveSearchUiState("周杰伦", searching = false, error = "网络失败", resultCount = 0))
        assertEquals(SearchUiState.EMPTY_RESULTS, resolveSearchUiState("周杰伦", searching = false, error = null, resultCount = 0))
        assertEquals(SearchUiState.RESULTS, resolveSearchUiState("周杰伦", searching = false, error = null, resultCount = 5))
        // 已有结果后翻页出错时保持结果页而不覆盖为整页报错
        assertEquals(SearchUiState.RESULTS, resolveSearchUiState("周杰伦", searching = false, error = "加载更多失败", resultCount = 5))
    }

    @Test
    fun suggestionsPrioritizeHistoryAndDeduplicateLocalMetadata() {
        val history = listOf("晴天", "周杰伦 晴天", "夜曲")
        val songs = listOf(
            Song(1L, "晴天", "周杰伦", "叶惠美", uri = "local://1"),
            Song(2L, "晴天娃娃", "江语晨", "晴天娃娃", uri = "local://2"),
        )
        val suggestions = buildSearchSuggestions("晴", history, songs, limit = 5)
        assertEquals("晴天", suggestions.first().text)
        assertEquals(SearchSuggestionKind.HISTORY, suggestions.first().kind)
        assertTrue(suggestions.any { it.text == "周杰伦 晴天" })
        assertTrue(suggestions.any { it.text == "晴天娃娃" })
        // 与输入完全一致的词不应作为冗余建议
        val exact = buildSearchSuggestions("晴天", history, songs, limit = 5)
        assertFalse(exact.any { it.text.equals("晴天", ignoreCase = true) })
    }

    @Test
    fun groupResultsByCategoryOrdersArtistAlbumSongForAllTab() {
        val sample = listOf(
            HomeSearchResult("s1", "Track 1", "A", "单曲", category = SearchCategory.SONG, onClick = {}),
            HomeSearchResult("a1", "Album 1", "A", "专辑", category = SearchCategory.ALBUM, onClick = {}),
            HomeSearchResult("ar1", "Artist 1", "", "艺术家", category = SearchCategory.ARTIST, onClick = {}),
            HomeSearchResult("more", "加载更多", "", "", onClick = {}),
        )
        val grouped = groupSearchResultsByCategory(SearchCategory.ALL, sample)
        assertEquals(listOf(SearchCategory.ARTIST, SearchCategory.ALBUM, SearchCategory.SONG), grouped.map { it.category })
        assertEquals(3, grouped.sumOf { it.items.size })

        val songOnly = groupSearchResultsByCategory(SearchCategory.SONG, sample)
        assertEquals(1, songOnly.size)
        assertEquals(3, songOnly.first().items.size)
    }

    @Test
    fun scopeOrderRemainsCloudLeftLocalRight() {
        val cloud = SearchFilterSelection(cloud = true, category = SearchCategory.ALL, sourceIndex = 0)
        val local = SearchFilterSelection(cloud = false, category = SearchCategory.ALL, sourceIndex = 0)
        assertTrue(local.isAfter(cloud))
        assertFalse(cloud.isAfter(local))
    }

    @Test
    fun englishAndJapaneseSearchStringsStayValidAndComplete() {
        val requiredKeys = listOf(
            "category_search_clear",
            "category_search_close",
            "category_search_no_results",
            "category_search_open",
            "category_search_placeholder",
            "category_search_start",
            "category_search_start_cloud",
            "category_search_title",
            "search_recent_title",
            "search_clear_all",
            "search_cloud_source_hint",
            "search_local_library_stats",
            "search_empty_cloud_hint",
            "search_empty_local_hint",
            "search_try_cloud",
            "search_try_local",
            "search_loading_more",
            "search_error_subtitle",
            "netease_short",
            "qq_short",
            "kuwo_short",
            "kugou_short",
            "search_source_all_short",
            "kuwo_music",
            "kugou_music",
        )
        val root = File(".").canonicalFile
        val projectRoot = if (File(root, "app/src/main/assets/languages/en.json").exists()) root else root.parentFile
        val files = listOf(
            File(projectRoot, "app/src/main/assets/languages/en.json"),
            File(projectRoot, "app/src/phone/assets/languages/ja.json"),
        )
        for (file in files) {
            assertTrue("Missing ${file.path}", file.isFile)
            val strings = JSONObject(file.readText()).getJSONObject("strings")
            for (key in requiredKeys) {
                assertTrue("Missing key '$key' in ${file.name}", strings.optString(key).isNotBlank())
            }
        }
    }
}
