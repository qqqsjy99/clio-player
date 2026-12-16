package btm.m.auraplayer.widget

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetStartupPresenceTest {
    @Test
    fun reusesCachedPresenceForPlayerEventsOnlyAfterFirstQuery() {
        assertTrue(shouldReuseCachedLyricWidgetPresence(forceFull = false, presenceQueried = true, cachedPresent = true))
        assertTrue(shouldReuseCachedLyricWidgetPresence(forceFull = false, presenceQueried = true, cachedPresent = false))
        // 首次同步必须先查一次，不能把默认状态当作“没有组件”。
        assertFalse(shouldReuseCachedLyricWidgetPresence(forceFull = false, presenceQueried = false, cachedPresent = true))
        assertFalse(shouldReuseCachedLyricWidgetPresence(forceFull = false, presenceQueried = false, cachedPresent = false))
        // 组件增删广播产生的 forceFull 同步必须重新查询。
        assertFalse(shouldReuseCachedLyricWidgetPresence(forceFull = true, presenceQueried = true, cachedPresent = true))
        // 广播失效缓存后必须重新查询。
        assertFalse(shouldReuseCachedLyricWidgetPresence(forceFull = false, presenceQueried = true, cachedPresent = null))
    }
}
