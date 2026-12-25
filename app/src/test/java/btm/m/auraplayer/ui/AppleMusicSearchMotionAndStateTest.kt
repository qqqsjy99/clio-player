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
        assertEquals(0f, startFrame.miniPlayerHideProgress, 0.001f)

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
        assertEquals(1f, endFrame.miniPlayerHideProgress, 0.001f)

        // 中段飞行期（p = 0.45f）：输入占位与下方分栏尚未显现，底部导航与迷你底栏已退让完毕；
        // 全程密集采样（每 1% 进度）强制校验：只要 contentAlpha > 0.05f，飞行胶囊底边必须已经严格高于分栏顶边，
        // 从数学层面彻底锁死零压盖。
        val contentTopGapPx = 42f
        val contentTopEdge = target.bottom + contentTopGapPx
        for (step in 0..100) {
            val p = step / 100f
            val f = computeSearchMorphFrame(
                anchor = anchor,
                target = target,
                progress = p,
                iconSizePx = iconSize,
                fieldIconStartPaddingPx = iconStartPad,
                cancelSlideDistancePx = 60f,
                contentSlideDistancePx = 35f,
                bottomNavSlideDistancePx = 60f,
                contentTopGapPx = contentTopGapPx,
            )
            if (f.contentAlpha > 0.05f) {
                val capsuleBottom = f.top + f.height
                assertTrue(
                    "Capsule overlapped filter track at p=$p: capsuleBottom=$capsuleBottom >= contentTopEdge=$contentTopEdge (alpha=${f.contentAlpha})",
                    capsuleBottom < contentTopEdge,
                )
            }
        }

        // 迷你播放底栏在 p = 0.30f 即已柔和退让完毕，绝不干扰胶囊起飞/落回
        assertEquals(1f, searchMiniChromeHide(0.30f), 0.001f)
        assertEquals(1f, searchBottomChromeHide(0.44f), 0.001f)

        // 校验展开/收起弹簧位于从容优雅区间（避免过冲或「傻快」）
        val expandSpring = searchMorphSpring(expanding = true)
        val collapseSpring = searchMorphSpring(expanding = false)
        assertTrue(expandSpring.stiffness in 200f..280f)
        assertTrue(expandSpring.dampingRatio in 0.88f..0.95f)
        assertTrue(collapseSpring.stiffness in 220f..300f)
        assertTrue(collapseSpring.dampingRatio in 0.90f..0.96f)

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
    fun liquidPillGeometryStretchesWithVelocityAndStaysWithinTrackBounds() {
        // 静止时与目标位置/宽度严格重合，scaleY = 1
        val still = computeLiquidPillGeometry(leftPx = 120f, widthPx = 180f, velocityPxPerSec = 0f, trackWidthPx = 900f)
        assertEquals(120f, still.leftPx, 0.01f)
        assertEquals(180f, still.widthPx, 0.01f)
        assertEquals(1f, still.scaleY, 0.001f)

        // 向右高速滑行时水平柔和拉伸、垂直微压扁且绝不越出轨道范围
        val movingRight = computeLiquidPillGeometry(leftPx = 300f, widthPx = 180f, velocityPxPerSec = 2400f, trackWidthPx = 900f)
        assertTrue(movingRight.widthPx > 180f)
        assertTrue(movingRight.widthPx <= 180f * 1.161f)
        assertTrue(movingRight.scaleY in 0.92f..0.999f)
        assertTrue(movingRight.leftPx >= 0f && movingRight.leftPx + movingRight.widthPx <= 900.01f)

        // 轨道极右端也绝不越界
        val rightEdge = computeLiquidPillGeometry(leftPx = 720f, widthPx = 180f, velocityPxPerSec = 4000f, trackWidthPx = 900f)
        assertTrue(rightEdge.leftPx >= 0f)
        assertTrue(rightEdge.leftPx + rightEdge.widthPx <= 900.01f)
    }

    @Test
    fun categoryTrackVisibilityAndConcentricRadiiFollowDesignSpec() {
        // 云端空查询态隐藏第 3 层分类轨以保持 2 层清爽布局；输入关键词后立即展示
        assertFalse(shouldShowSearchCategoryTrack(cloud = true, query = ""))
        assertFalse(shouldShowSearchCategoryTrack(cloud = true, query = "   "))
        assertTrue(shouldShowSearchCategoryTrack(cloud = true, query = "Jay"))
        // 本地模式无云端 5 平台轨，始终展示分类轨以与云端空态等高
        assertTrue(shouldShowSearchCategoryTrack(cloud = false, query = ""))
        assertTrue(shouldShowSearchCategoryTrack(cloud = false, query = "晴天"))
        // 同心圆角检验：innerRadius == outerRadius - innerPadding
        assertEquals(
            SearchDesignTokens.CardCornerRadiusDp - SearchDesignTokens.CardInnerPaddingDp,
            SearchDesignTokens.ConcentricArtworkRadiusDp,
            0.01f,
        )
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
            "pull_release_to_refresh",
            "pull_continue_for_search",
            "pull_release_to_search",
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

    @Test
    fun latchedImeBuffer_neverShrinksDuringScrollAndReleasesCleanlyAtTop() {
        // 1. 键盘升起至 340dp：锁存缓冲抬升至 340dp
        val raised = resolveLatchedImeBufferDp(
            currentLatchedDp = 0f,
            liveImeDp = 340f,
            isScrolling = false,
            isAtTop = true,
        )
        assertEquals(340f, raised, 0.01f)

        // 2. 用户上滑列表触发收键盘：键盘退场动画逐帧将 liveImeDp 降到 220 -> 90 -> 0，
        //    滑动与惯性滑行期间锁存缓冲必须纹丝不动，杜绝反向拉回顶部或重排卡顿
        var latched = raised
        for (shrinkingIme in listOf(280f, 190f, 90f, 20f, 0f)) {
            latched = resolveLatchedImeBufferDp(
                currentLatchedDp = latched,
                liveImeDp = shrinkingIme,
                isScrolling = true,
                isAtTop = false,
            )
            assertEquals("Scrolling must latch IME buffer at $shrinkingIme", 340f, latched, 0.01f)
        }

        // 3. 滑动停止但用户仍停在列表下方浏览：不骤然缩减以防画面被拽回顶部
        val settledLower = resolveLatchedImeBufferDp(
            currentLatchedDp = latched,
            liveImeDp = 0f,
            isScrolling = false,
            isAtTop = false,
        )
        assertEquals(340f, settledLower, 0.01f)

        // 4. 用户滚回顶部且已静止、键盘完全收起：无感归零释放多余空间
        val releasedAtTop = resolveLatchedImeBufferDp(
            currentLatchedDp = settledLower,
            liveImeDp = 0f,
            isScrolling = false,
            isAtTop = true,
        )
        assertEquals(0f, releasedAtTop, 0.01f)
    }

    @Test
    fun twoStagePull_dampingCurve_monotonicAndBounded() {
        assertEquals(0f, computePullVisualOffsetDp(0f), 0.001f)
        assertEquals(0f, computePullVisualOffsetDp(-20f), 0.001f)
        var prev = 0f
        for (raw in listOf(30f, 60f, 95f, 150f, 245f, 360f, 600f, 1200f)) {
            val visual = computePullVisualOffsetDp(raw)
            assertTrue("Visual offset must increase monotonically at raw=$raw", visual > prev)
            assertTrue("Visual offset must stay below cap at raw=$raw", visual < TwoStageMaxVisualOffsetDp)
            prev = visual
        }
        // 短拉（~95dp）应已越过刷新阈值但尚未触发搜索；长拉（~260dp）应越过搜索阈值
        val shortPull = computePullVisualOffsetDp(95f)
        assertTrue(shortPull >= TwoStageRefreshThresholdDp && shortPull < TwoStageSearchThresholdDp)
        val longPull = computePullVisualOffsetDp(260f)
        assertTrue(longPull >= TwoStageSearchThresholdDp)
    }

    @Test
    fun twoStagePull_stateMachineAndExclusiveRelease() {
        // 阶段 0：微拉未达刷新线 -> 松手无动作
        val pulling = resolveTwoStagePullState(30f, isRefreshing = false, searchEnabled = true)
        assertEquals(TwoStagePullState.PULLING, pulling)
        assertEquals(TwoStagePullReleaseAction.NONE, resolveTwoStagePullRelease(pulling))

        // 阶段 1：短拉达刷新线未达搜索线 -> 松手只刷新绝不开搜索
        val readyRefresh = resolveTwoStagePullState(80f, isRefreshing = false, searchEnabled = true)
        assertEquals(TwoStagePullState.READY_TO_REFRESH, readyRefresh)
        assertEquals(TwoStagePullReleaseAction.REFRESH, resolveTwoStagePullRelease(readyRefresh))

        // 阶段 2：长拉达搜索线 -> 松手只开搜索绝不刷新
        val readySearch = resolveTwoStagePullState(130f, isRefreshing = false, searchEnabled = true)
        assertEquals(TwoStagePullState.READY_TO_SEARCH, readySearch)
        assertEquals(TwoStagePullReleaseAction.OPEN_SEARCH, resolveTwoStagePullRelease(readySearch))

        // 长拉后未松手往回推到阶段 1 -> 平滑退回刷新态；继续推回 0 -> IDLE 取消
        val pushedBackToRefresh = resolveTwoStagePullState(90f, isRefreshing = false, searchEnabled = true)
        assertEquals(TwoStagePullState.READY_TO_REFRESH, pushedBackToRefresh)
        val pushedBackToZero = resolveTwoStagePullState(0f, isRefreshing = false, searchEnabled = true)
        assertEquals(TwoStagePullState.IDLE, pushedBackToZero)
        assertEquals(TwoStagePullReleaseAction.NONE, resolveTwoStagePullRelease(pushedBackToZero))
    }

    @Test
    fun twoStagePull_searchDisabled_neverEntersSearchStage() {
        val longPullDisabled = resolveTwoStagePullState(150f, isRefreshing = false, searchEnabled = false)
        assertEquals(TwoStagePullState.READY_TO_REFRESH, longPullDisabled)
        assertEquals(TwoStagePullReleaseAction.REFRESH, resolveTwoStagePullRelease(longPullDisabled))
        assertEquals(0f, computePullSearchPreviewProgress(150f, searchEnabled = false), 0.001f)
    }

    @Test
    fun twoStagePull_previewProgress_smoothOnlyAfterRefreshThreshold() {
        assertEquals(0f, computePullSearchPreviewProgress(0f, searchEnabled = true), 0.001f)
        assertEquals(0f, computePullSearchPreviewProgress(TwoStageRefreshThresholdDp, searchEnabled = true), 0.001f)
        val mid = computePullSearchPreviewProgress(
            (TwoStageRefreshThresholdDp + TwoStageSearchThresholdDp) * 0.5f,
            searchEnabled = true,
        )
        assertTrue("Preview should warm up between refresh and search thresholds, got $mid", mid in 0.2f..0.6f)
        val atSearch = computePullSearchPreviewProgress(TwoStageSearchThresholdDp, searchEnabled = true)
        assertTrue("Preview at search threshold should be strong, got $atSearch", atSearch >= 0.7f)
        val pastSearch = computePullSearchPreviewProgress(TwoStageMaxVisualOffsetDp, searchEnabled = true)
        assertTrue("Preview past search threshold should approach 1f, got $pastSearch", pastSearch in 0.9f..1f)
    }

    @Test
    fun liquidPullMorph_restingToPullingToSearch_continuousAndSmooth() {
        // 1. 静止态在页面顶部：纤细液态玻璃拉手，无内容文字，距下方卡片保底 7dp 净空不压边
        val resting = computeLiquidPullMorphSpec(
            visualOffsetDp = 0f,
            stage = TwoStagePullState.IDLE,
            searchEnabled = true,
            restingVisible = true,
        )
        assertEquals(LiquidPullRestingWidthDp, resting.widthDp, 0.01f)
        assertEquals(LiquidPullRestingHeightDp, resting.heightDp, 0.01f)
        assertEquals(0f, resting.contentAlpha, 0.001f)
        assertEquals(0f, resting.contentShiftDp, 0.001f)
        assertTrue("Resting hint should be gently visible at top", resting.pillAlpha in 0.7f..1f)
        val restingGapToCard = LiquidPullAnchorAboveContentDp - resting.heightDp
        assertTrue("Resting handle must keep >= 7dp gap above first card, got $restingGapToCard", restingGapToCard >= 7f)

        // 2. 列表滚离顶部时，静止拉手必须淡出至 0 绝不遮挡滚动内容
        val scrolledAway = computeLiquidPullMorphSpec(
            visualOffsetDp = 0f,
            stage = TwoStagePullState.IDLE,
            searchEnabled = true,
            restingVisible = false,
        )
        assertEquals(0f, scrolledAway.pillAlpha, 0.001f)

        // 3. 从 0 -> 168dp 下拉全程：宽高严格单调增长，且下方内容真实平移量始终保证胶囊底边与卡片顶边零重叠（≥ 14dp 净空）
        val sampleTopInset = 196f
        var prevW = resting.widthDp
        var prevH = resting.heightDp
        for (offset in listOf(16f, 28f, 44f, 64f, 92f, 122f, 145f, 168f)) {
            val st = resolveTwoStagePullState(offset, isRefreshing = false, searchEnabled = true)
            val m = computeLiquidPullMorphSpec(offset, st, searchEnabled = true, restingVisible = true)
            assertTrue("Width must grow monotonically at offset=$offset", m.widthDp >= prevW)
            assertTrue("Height must grow monotonically at offset=$offset", m.heightDp >= prevH)
            assertEquals(1f, m.pillAlpha, 0.001f)
            val capsuleBottom = (sampleTopInset - LiquidPullAnchorAboveContentDp) + m.translationYDp + m.heightDp
            val shiftedCardTop = sampleTopInset + m.contentShiftDp
            assertTrue(
                "Capsule must NEVER overlap content at offset=$offset (capsuleBottom=$capsuleBottom, cardTop=$shiftedCardTop)",
                shiftedCardTop - capsuleBottom >= 14f,
            )
            prevW = m.widthDp
            prevH = m.heightDp
        }

        // 4. 短拉刷新段应展现第二行「继续下拉打开搜索」，进入搜索段后隐藏第二行并拉伸至搜索胶囊尺度
        val refreshStage = computeLiquidPullMorphSpec(68f, TwoStagePullState.READY_TO_REFRESH, true, true)
        assertTrue("Refresh stage should show content", refreshStage.contentAlpha >= 0.99f)
        assertTrue("Refresh stage should show sub-hint", refreshStage.subHintAlpha > 0.7f)
        assertTrue("Refresh stage shadow should match floating liquid glass", refreshStage.ambientShadowAlpha >= 0.99f)

        val searchStage = computeLiquidPullMorphSpec(128f, TwoStagePullState.READY_TO_SEARCH, true, true)
        assertTrue("Search stage should be wider than refresh stage", searchStage.widthDp > refreshStage.widthDp + 30f)
        assertEquals(0f, searchStage.subHintAlpha, 0.001f)
        assertTrue("Search stage optical glass strength should reach 1f", searchStage.glassOpticalStrength >= 0.99f)

        // 5. 正在刷新态：紧凑液态胶囊且内容保持下移，数学保证与首项卡片零重叠（≥ 14dp 净空）
        val refreshing = computeLiquidPullMorphSpec(56f, TwoStagePullState.REFRESHING, true, true)
        assertEquals(1f, refreshing.contentAlpha, 0.001f)
        assertEquals(0f, refreshing.subHintAlpha, 0.001f)
        val refreshCapsuleBottom = (sampleTopInset - LiquidPullAnchorAboveContentDp) + refreshing.translationYDp + refreshing.heightDp
        val refreshCardTop = sampleTopInset + refreshing.contentShiftDp
        assertTrue(
            "Refreshing capsule must not overlap content (capsuleBottom=$refreshCapsuleBottom, cardTop=$refreshCardTop)",
            refreshCardTop - refreshCapsuleBottom >= 14f,
        )
    }

    @Test
    fun twoStagePull_topInsetGuard_rejectsUnmeasuredScaffoldTopBarFrame() {
        // Scaffold 首帧未测量出 TopBar 时 auraContentPadding 仅返回 4dp，必须拦截防止静止拉手漂到状态栏顶部
        assertFalse(isValidPullIndicatorTopInsetDp(topInsetDp = 0f, statusBarTopDp = 36f, hasTopBar = true))
        assertFalse(isValidPullIndicatorTopInsetDp(topInsetDp = 4f, statusBarTopDp = 36f, hasTopBar = true))
        assertFalse(isValidPullIndicatorTopInsetDp(topInsetDp = 36f, statusBarTopDp = 36f, hasTopBar = true))
        // 完成测量后（statusBar + TopBar + SoftGlassHeaderTabs ≈ 190dp）正常放行
        assertTrue(isValidPullIndicatorTopInsetDp(topInsetDp = 192f, statusBarTopDp = 36f, hasTopBar = true))
        assertTrue(isValidPullIndicatorTopInsetDp(topInsetDp = 160f, statusBarTopDp = 24f, hasTopBar = true))
        // 无顶栏场景（横屏分栏等）仅要求 > 1dp
        assertTrue(isValidPullIndicatorTopInsetDp(topInsetDp = 12f, statusBarTopDp = 0f, hasTopBar = false))
    }

    @Test
    fun searchMiniPlayerState_docksAtBottomWhenImeHiddenAndHidesCleanlyWithImeOrFlight() {
        // 1. 主页静止态：原位可见、位于导航栏上方、不在搜索浮层之上
        val home = resolveSearchMiniPlayerState(
            visualProgress = 0f,
            searchMounted = false,
            searchExpanded = false,
            imeVisible = false,
            wasVisibleBeforeClose = false,
        )
        assertEquals(0f, home.hideProgress, 0.001f)
        assertEquals(0f, home.dockProgress, 0.001f)
        assertFalse(home.aboveSearchOverlay)

        // 2. 搜索展开飞行中（p=0.5）：隐退且严格处于搜索浮层之下，绝不压盖飞行胶囊
        val flying = resolveSearchMiniPlayerState(
            visualProgress = 0.5f,
            searchMounted = true,
            searchExpanded = true,
            imeVisible = false,
            wasVisibleBeforeClose = false,
        )
        assertEquals(1f, flying.hideProgress, 0.001f)
        assertFalse(flying.aboveSearchOverlay)

        // 3. 搜索页落位 + 软键盘弹出：就位于底部黄金停靠位但保持隐藏，不与软键盘打架
        val withIme = resolveSearchMiniPlayerState(
            visualProgress = 1f,
            searchMounted = true,
            searchExpanded = true,
            imeVisible = true,
            wasVisibleBeforeClose = false,
        )
        assertEquals(1f, withIme.hideProgress, 0.001f)
        assertEquals(1f, withIme.dockProgress, 0.001f)
        assertFalse(withIme.aboveSearchOverlay)

        // 4. 搜索结果浏览态（落位 + 软键盘收起）：底部黄金位完整显示且升至搜索列表之上可控播
        val browsingResults = resolveSearchMiniPlayerState(
            visualProgress = 1f,
            searchMounted = true,
            searchExpanded = true,
            imeVisible = false,
            wasVisibleBeforeClose = true,
        )
        assertEquals(0f, browsingResults.hideProgress, 0.001f)
        assertEquals(1f, browsingResults.dockProgress, 0.001f)
        assertTrue(browsingResults.aboveSearchOverlay)

        // 5. 从搜索结果态点「取消」收起：全程保持可见（零闪灭），dockProgress 随进度顺滑从 1 -> 0 上移回主页导航栏上方
        val closingMid = resolveSearchMiniPlayerState(
            visualProgress = 0.5f,
            searchMounted = true,
            searchExpanded = false,
            imeVisible = false,
            wasVisibleBeforeClose = true,
        )
        assertEquals(0f, closingMid.hideProgress, 0.001f)
        assertTrue("Dock progress should interpolate smoothly back toward home, got ${closingMid.dockProgress}", closingMid.dockProgress in 0.3f..0.7f)
        assertFalse(closingMid.aboveSearchOverlay)

        // 6. 从键盘弹出态点「取消」收起：保持隐藏，待末段与主导航栏同步浮现
        val closingFromIme = resolveSearchMiniPlayerState(
            visualProgress = 0.5f,
            searchMounted = true,
            searchExpanded = false,
            imeVisible = false,
            wasVisibleBeforeClose = false,
        )
        assertEquals(1f, closingFromIme.hideProgress, 0.001f)
    }

    @Test
    fun searchDockedMiniBottom_alignsTightlyAboveGestureBarWithoutFloatingGap() {
        // 隐藏手势条全屏（nav=0dp）：贴合屏幕底部安全区 14dp
        assertEquals(14f, computeSearchDockedMiniBottomDp(0f), 0.01f)
        // 一加等矮手势条（nav=16dp，小白条顶在 ~11dp）：落于 22dp（距小白条约 11dp）
        assertEquals(22f, computeSearchDockedMiniBottomDp(16f), 0.01f)
        // 标准手势导航（nav=24dp，小白条顶在 ~11dp）：落于 24dp（距小白条约 13dp，不叠加额外 navigationOffset）
        assertEquals(24f, computeSearchDockedMiniBottomDp(24f), 0.01f)
        // 经典三键导航栏（nav=48dp）：导航栏上沿额外保留 8dp 呼吸间距
        assertEquals(56f, computeSearchDockedMiniBottomDp(48f), 0.01f)
    }

    @Test
    fun groupedPlayingRowGeometry_isStrictlyConcentricWithOuterCardAndConsistentWithLocalRows() {
        val outerR = SearchDesignTokens.CardCornerRadiusDp // 22dp
        val inset = SearchDesignTokens.PlayingRowInsetDp   // 6dp
        val expectedConcentric = outerR - inset            // 16dp

        // 1. 首项（多条列表）：顶边内缩 == 左右内缩 == 6dp，顶部圆角严格同心 16dp，底边柔和衔接
        val first = computeGroupedPlayingRowGeometry(index = 0, itemCount = 5)
        assertEquals(inset, first.horizontalInsetDp, 0.01f)
        assertEquals(inset, first.topInsetDp, 0.01f)
        assertEquals(expectedConcentric, first.topCornerRadiusDp, 0.01f)
        assertEquals(SearchDesignTokens.PlayingRowInnerVerticalGapDp, first.bottomInsetDp, 0.01f)

        // 2. 中间项：左右统一 6dp（保证封面/文字与首尾项 X 坐标 100% 对齐），上下轻盈 2dp
        val middle = computeGroupedPlayingRowGeometry(index = 2, itemCount = 5)
        assertEquals(inset, middle.horizontalInsetDp, 0.01f)
        assertEquals(SearchDesignTokens.PlayingRowInnerVerticalGapDp, middle.topInsetDp, 0.01f)
        assertEquals(SearchDesignTokens.PlayingRowInnerVerticalGapDp, middle.bottomInsetDp, 0.01f)
        assertEquals(middle.topCornerRadiusDp, middle.bottomCornerRadiusDp, 0.01f)

        // 3. 尾项：底边内缩 == 左右内缩 == 6dp，底部圆角严格同心 16dp
        val last = computeGroupedPlayingRowGeometry(index = 4, itemCount = 5)
        assertEquals(inset, last.horizontalInsetDp, 0.01f)
        assertEquals(inset, last.bottomInsetDp, 0.01f)
        assertEquals(expectedConcentric, last.bottomCornerRadiusDp, 0.01f)

        // 4. 唯一项：四边等距 6dp，四角全部严格同心 16dp
        val single = computeGroupedPlayingRowGeometry(index = 0, itemCount = 1)
        assertEquals(inset, single.topInsetDp, 0.01f)
        assertEquals(inset, single.bottomInsetDp, 0.01f)
        assertEquals(expectedConcentric, single.topCornerRadiusDp, 0.01f)
        assertEquals(expectedConcentric, single.bottomCornerRadiusDp, 0.01f)

        // 5. 本地曲库独立歌曲行圆角与搜索分组同心圆角保持一致（16dp）
        assertEquals(expectedConcentric, SearchDesignTokens.StandalonePlayingRowCornerRadiusDp, 0.01f)
    }

    @Test
    fun playingSongRows_neverPrefixSongTitleWithBulletDot() {
        val root = File(".").canonicalFile
        val projectRoot = if (File(root, "app/src/main/java/btm/m/auraplayer/ui/HomeSearchOverlay.kt").exists()) root else root.parentFile
        val overlaySrc = File(projectRoot, "app/src/main/java/btm/m/auraplayer/ui/HomeSearchOverlay.kt").readText()
        val rowBody = overlaySrc.substringAfter("private fun AppleMusicSearchResultRow(")
            .substringBefore("private fun SearchErrorContent(")
        assertFalse(
            "AppleMusicSearchResultRow must not draw a leading bullet/dot before playing song titles",
            rowBody.contains(".size(7.dp)") || rowBody.contains("●"),
        )
        val librarySrc = File(projectRoot, "app/src/main/java/btm/m/auraplayer/ui/LibraryPages.kt").readText()
        val songRowBody = librarySrc.substringAfter("fun SongRow(").substringBefore("fun SectionTitle(")
        assertTrue(
            "Local SongRow in HYPER style must render unified playingSongRowBackgroundColor",
            songRowBody.contains("playingSongRowBackgroundColor("),
        )
    }
}
