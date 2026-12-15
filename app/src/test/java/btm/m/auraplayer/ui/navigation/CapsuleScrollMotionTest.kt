// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.auraplayer.ui.navigation

import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import btm.m.auraplayer.data.normalizeNavigationStyle
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CapsuleScrollMotionTest {
    @Test
    fun shortDragAndCancellationReturnToThePreviousState() {
        assertEquals(0f, capsuleSettleTarget(0f, .31f, 0f, atTop = false, cancelled = false))
        assertEquals(1f, capsuleSettleTarget(1f, .68f, 0f, atTop = false, cancelled = false))
        assertEquals(0f, capsuleSettleTarget(0f, .93f, 1f, atTop = false, cancelled = true))
        assertEquals(1f, capsuleSettleTarget(1f, .15f, -1f, atTop = false, cancelled = true))
    }

    @Test
    fun directionAndTopOverrideTheDistanceWhenAppropriate() {
        assertEquals(1f, capsuleSettleTarget(0f, .62f, 0f, atTop = false, cancelled = false))
        assertEquals(0f, capsuleSettleTarget(1f, .39f, 0f, atTop = false, cancelled = false))
        assertEquals(1f, capsuleSettleTarget(0f, .20f, 1f, atTop = false, cancelled = false))
        assertEquals(0f, capsuleSettleTarget(1f, .81f, -1f, atTop = false, cancelled = false))
        assertEquals(0f, capsuleSettleTarget(1f, .81f, 0f, atTop = true, cancelled = false))
    }

    @Test
    fun scrollObserverLeavesAllScrollAndFlingWithTheContent() = runBlocking {
        val motion = CapsuleScrollMotion(this, travelPx = 76f, minimumFlingTravelPx = 10f, flingVelocityPx = 720f)
        motion.reduceMotion = true
        assertEquals(Offset.Zero, motion.onPostScroll(Offset(-90f, -2f), Offset.Zero, NestedScrollSource.UserInput))
        assertEquals(Velocity.Zero, motion.onPreFling(Velocity(-1000f, -30f)))
        assertEquals(0f, motion.progress)

        assertEquals(Offset.Zero, motion.onPostScroll(Offset(0f, -12f), Offset.Zero, NestedScrollSource.UserInput))
        assertEquals(0f, motion.progress)
        assertEquals(Velocity.Zero, motion.onPreFling(Velocity(0f, -960f)))
        assertEquals(1f, motion.progress)

        assertEquals(Offset.Zero, motion.onPostScroll(Offset.Zero, Offset(0f, 18f), NestedScrollSource.UserInput))
        assertEquals(Velocity.Zero, motion.onPreFling(Velocity.Zero))
        assertEquals(0f, motion.progress)
    }

    @Test
    fun anInterruptedDragFollowsBothDirectionsAndReturnsToItsAnchor() = runBlocking {
        val motion = CapsuleScrollMotion(this, travelPx = 100f, minimumFlingTravelPx = 10f, flingVelocityPx = 720f)
        motion.onPostScroll(Offset(0f, -42f), Offset.Zero, NestedScrollSource.UserInput)
        assertEquals(.42f, motion.progress, .001f)
        motion.onPostScroll(Offset(0f, 22f), Offset.Zero, NestedScrollSource.UserInput)
        assertEquals(.20f, motion.progress, .001f)
        motion.onPostScroll(Offset(0f, -31f), Offset.Zero, NestedScrollSource.UserInput)
        assertEquals(.51f, motion.progress, .001f)
        motion.reduceMotion = true
        motion.finishTouch(cancelled = true)
        assertEquals(0f, motion.progress)
    }

    @Test
    fun portraitDockSharesARowWithoutOverlappingDuringTheTransition() {
        for (width in listOf(320.dp, 360.dp, 363.dp, 393.dp, 480.dp)) {
            for (tabs in 2..3) {
                val dock = ClioDockGeometry(width, tabs, null, 0.dp, hasMini = true)
                val fractions = (0..100).map { it / 100f }
                fractions.forEach {
                    val nav = dock.navigation(it)
                    val mini = dock.mini(it)
                    val search = dock.search(it)
                    assertTrue("Nav touch target >= 48dp", nav.width >= 48.dp)
                    assertTrue("Search touch target >= 48dp", search.width >= 48.dp)
                    assertTrue("Search stays inside the pane", search.start + search.width <= width)
                    val hitsNav = mini.bottom < nav.bottom + nav.height &&
                        mini.start < nav.start + nav.width && mini.start + mini.width > nav.start
                    val hitsSearch = mini.bottom < search.bottom + search.height &&
                        mini.start < search.start + search.width && mini.start + mini.width > search.start
                    assertTrue("Mini player intersects navigation at ${width.value}/$tabs/$it", !hitsNav)
                    assertTrue("Mini player intersects search at ${width.value}/$tabs/$it", !hitsSearch)
                }
                val compactNav = dock.navigation(1f)
                val compactMini = dock.mini(1f)
                val compactSearch = dock.search(1f)
                assertEquals(50.dp, compactMini.height)
                assertEquals(compactNav.bottom, compactMini.bottom)
                assertEquals(compactSearch.bottom, compactMini.bottom)
                assertTrue("Left nav anchor sits before center mini", compactNav.start + compactNav.width < compactMini.start)
                assertTrue("Center mini sits before right search", compactMini.start + compactMini.width < compactSearch.start)
                assertTrue("Center mini gets priority width on ${width.value}dp", compactMini.width >= 192.dp)
                assertTrue("Left nav collapses to single anchor", compactNav.width <= 50.dp)
            }
        }
    }

    @Test
    fun noSongKeepsMultiTabCompactCapsuleAndUltraNarrowStacksSafely() {
        val noSong = ClioDockGeometry(363.dp, 3, null, 0.dp, hasMini = false)
        assertEquals(false, noSong.collapsesToSingleAnchor)
        val nav = noSong.navigation(1f)
        val search = noSong.search(1f)
        assertTrue("No-song compact keeps all tab targets", nav.width >= (48 * 3 + 10).dp)
        assertTrue(nav.start + nav.width < search.start)
        assertTrue(search.start + search.width <= 363.dp)

        val ultraNarrow = ClioDockGeometry(260.dp, 3, null, 0.dp, hasMini = true)
        assertEquals(false, ultraNarrow.inlineMini)
        val narrowMini = ultraNarrow.mini(1f)
        val narrowNav = ultraNarrow.navigation(1f)
        assertTrue("Ultra-narrow stacks mini above nav without overlap", narrowMini.bottom >= narrowNav.bottom + narrowNav.height)
    }

    @Test
    fun landscapeDockShrinksBothSurfacesAndKeepsTheSameBottomEdge() {
        val dock = ClioDockGeometry(504.dp, 3, 225.dp, 22.dp, hasMini = true)
        for (step in 0..100) {
            val progress = step / 100f
            val nav = dock.navigation(progress)
            val mini = dock.mini(progress)
            assertEquals(482f, (nav.start + nav.width).value, .001f)
            assertEquals(nav.bottom, mini.bottom)
            assertEquals(nav.height, mini.height)
            assertTrue(mini.start + mini.width < nav.start)
        }
        assertEquals(50.dp, dock.mini(1f).height)
        assertEquals(50.dp, dock.navigation(1f).width)
        assertTrue("Landscape mini keeps generous width for metadata and controls", dock.mini(1f).width >= 225.dp)
    }

    @Test
    fun playerMorphRevealsTheDockMonotonicallyOnReturn() {
        val reveal = (0..100).map { capsuleChromeReveal(it / 100f) }
        assertEquals(1f, reveal.first())
        assertTrue(reveal[25] in 0.30f..0.80f)
        assertEquals(0f, reveal.last())
        assertTrue(reveal.zipWithNext().all { (previous, next) -> previous >= next })
    }

    @Test
    fun aFlickIntoTheBottomBoundaryCannotCollapseTheDockWithoutConsumedMotion() = runBlocking {
        val motion = CapsuleScrollMotion(this, travelPx = 88f, minimumFlingTravelPx = 10f, flingVelocityPx = 700f)
        motion.reduceMotion = true
        motion.beginTouch()
        motion.onPostScroll(Offset.Zero, Offset(0f, -30f), NestedScrollSource.UserInput)
        motion.onPreFling(Velocity(0f, -1500f))
        motion.finishTouch(cancelled = false)
        assertEquals(0f, motion.progress)
    }

    @Test
    fun springCancellationStartsAtTheVisiblePositionAndReturnsThroughIntermediateFrames() {
        val clock = BroadcastFrameClock()
        runBlocking(clock) {
            val motion = CapsuleScrollMotion(this, travelPx = 100f, minimumFlingTravelPx = 10f, flingVelocityPx = 700f)
            motion.beginTouch()
            motion.onPostScroll(Offset(0f, -83f), Offset.Zero, NestedScrollSource.UserInput)
            motion.finishTouch(cancelled = true)
            assertEquals(.83f, motion.progress, .001f)
            yield()
            clock.sendFrame(0L)
            yield()
            clock.sendFrame(64_000_000L)
            yield()
            assertTrue(motion.progress in 0.1f..0.8f)
            motion.beginTouch()
            val interrupted = motion.progress
            motion.onPostScroll(Offset(0f, -12f), Offset.Zero, NestedScrollSource.UserInput)
            assertEquals(interrupted + .12f, motion.progress, .001f)
            motion.finishTouch(cancelled = true)
            yield()
            repeat(80) {
                clock.sendFrame((5 + it) * 16_000_000L)
                yield()
            }
            assertEquals(0f, motion.progress, .002f)
        }
    }

    @Test
    fun holdingForPlayerFreezesDockProgressAndExpandAnimatesSmoothly() {
        val clock = BroadcastFrameClock()
        runBlocking(clock) {
            val motion = CapsuleScrollMotion(this, travelPx = 104f, minimumFlingTravelPx = 10f, flingVelocityPx = 700f)
            motion.beginTouch()
            motion.onPostScroll(Offset(0f, -104f), Offset.Zero, NestedScrollSource.UserInput)
            motion.onPreFling(Velocity(0f, -900f))
            motion.finishTouch(cancelled = false)
            assertEquals(1f, motion.progress, .001f)

            motion.holdForPlayer(true)
            motion.onPostScroll(Offset(0f, 80f), Offset(0f, 40f), NestedScrollSource.UserInput)
            assertEquals(1f, motion.progress, .001f)

            motion.holdForPlayer(false)
            assertEquals(1f, motion.progress, .001f)

            motion.expand()
            yield()
            clock.sendFrame(0L)
            yield()
            clock.sendFrame(128_000_000L)
            yield()
            assertTrue("expand stays gracefully mid-flight at 128ms", motion.progress in 0.25f..0.92f)
            var minOvershoot = 0f
            repeat(70) {
                clock.sendFrame((9 + it) * 16_000_000L)
                yield()
                if (motion.overshoot < minOvershoot) minOvershoot = motion.overshoot
            }
            assertTrue("expand produces gentle natural rebound overshoot", minOvershoot < -0.005f)
            assertEquals(0f, motion.progress, .002f)
            assertEquals(0f, motion.overshoot, .002f)
        }
    }

    @Test
    fun fastFlickCannotTeleportAndSettlesWithGentleBounce() {
        val clock = BroadcastFrameClock()
        runBlocking(clock) {
            val motion = CapsuleScrollMotion(this, travelPx = 104f, minimumFlingTravelPx = 10f, flingVelocityPx = 700f)
            motion.beginTouch()
            motion.onPostScroll(Offset(0f, -18f), Offset.Zero, NestedScrollSource.UserInput)
            motion.onPreFling(Velocity(0f, -4500f))
            motion.finishTouch(cancelled = false)
            yield()
            clock.sendFrame(0L)
            yield()
            clock.sendFrame(128_000_000L)
            yield()
            assertTrue("fast flick remains visibly in motion at 128ms: ${motion.progress}", motion.progress in 0.20f..0.85f)
            var maxOvershoot = 0f
            repeat(70) {
                clock.sendFrame((9 + it) * 16_000_000L)
                yield()
                if (motion.overshoot > maxOvershoot) maxOvershoot = motion.overshoot
            }
            assertTrue("collapse settles with subtle natural cushion bounce", maxOvershoot > 0.005f)
            assertEquals(1f, motion.progress, .002f)
            assertEquals(0f, motion.overshoot, .002f)
        }
    }

    @Test
    fun legacyClioCapsulePreferenceSafelyMigratesToLiquidGlassWithoutAlteringOthers() {
        assertEquals("liquid_glass", normalizeNavigationStyle("clio_capsule"))
        assertEquals("liquid_glass", normalizeNavigationStyle(null))
        assertEquals("liquid_glass", normalizeNavigationStyle(""))
        assertEquals("liquid_glass", normalizeNavigationStyle("liquid_glass"))
        assertEquals("hyper_os_floating", normalizeNavigationStyle("hyper_os_floating"))
        assertEquals("harmony_os_floating", normalizeNavigationStyle("harmony_os_floating"))
        assertEquals("material", normalizeNavigationStyle("material"))
        assertEquals("one", normalizeNavigationStyle("one"))
    }
}
