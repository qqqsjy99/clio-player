package btm.m.auraplayer.data

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeContentDefaultsTest {
    @Test
    fun freshPhoneInstallDefaultsToCloudSplitStartingOnNetease() {
        val defaults = Appearance()
        assertEquals("split", defaults.homeContent)
        assertEquals("netease", defaults.homeSplitSource)
        assertEquals("split", normalizeHomeContent(null))
        assertEquals("split", normalizeHomeContent(""))
        assertEquals("split", defaultHomeContent(carEdition = false))
    }

    @Test
    fun savedHomeContentPreferencesAreRespected() {
        assertEquals("local", normalizeHomeContent("local"))
        assertEquals("netease", normalizeHomeContent("netease"))
        assertEquals("qq", normalizeHomeContent("qq"))
        assertEquals("split", normalizeHomeContent("split"))
    }

    @Test
    fun legacyCloudPreferenceStillOpensNetease() {
        assertEquals("netease", normalizeHomeContent("cloud"))
    }

    @Test
    fun invalidSavedHomeContentFallsBackToFreshInstallDefault() {
        assertEquals("split", normalizeHomeContent("unknown"))
        assertEquals("local", normalizeHomeContent("local", default = "split"))
    }

    @Test
    fun carEditionKeepsLocalDefaultWithoutOverridingSavedChoices() {
        val carDefault = defaultHomeContent(carEdition = true)
        assertEquals("local", carDefault)
        assertEquals("local", normalizeHomeContent(null, default = carDefault))
        assertEquals("local", normalizeHomeContent("unknown", default = carDefault))
        assertEquals("split", normalizeHomeContent("split", default = carDefault))
        assertEquals("netease", normalizeHomeContent("netease", default = carDefault))
        assertEquals("qq", normalizeHomeContent("qq", default = carDefault))
    }
}
