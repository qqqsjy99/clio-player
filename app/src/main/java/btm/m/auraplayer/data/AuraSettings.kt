package btm.m.auraplayer.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import btm.m.auraplayer.BuildConfig
import btm.m.auraplayer.R
import org.json.JSONArray
import org.json.JSONObject

internal val homeContentSources = listOf("local", "netease", PROVIDER_QQ, "split")

internal fun defaultHomeContent(carEdition: Boolean = BuildConfig.CLIO_CAR_EDITION): String =
    if (carEdition) "local" else "split"

internal fun normalizeHomeContent(
    value: String?,
    default: String = defaultHomeContent(),
) = when (value) {
    "cloud", "netease" -> "netease"
    PROVIDER_QQ -> PROVIDER_QQ
    "split" -> "split"
    "local" -> "local"
    else -> default
}

internal val NAVIGATION_OFFSET_DP_RANGE = -64..96
internal val LOCAL_BANNER_HEIGHT_DP_RANGE = 80..360
internal val HOME_BACKGROUND_BLUR_DP_RANGE = 8..120

enum class LocalBannerStyle {
    NONE,
    ROUNDED_CARD,
    IMMERSIVE,
    IMMERSIVE_GLASS,
    GLASS_POSTER,
    AURORA_AMBIENT,
}

enum class HomeBackgroundStyle {
    DEFAULT,
    COLOR,
    COLOR_BLUR,
}

enum class ColorExtractionMode(val prefValue: String) {
    OFF("off"),
    OKLAB("oklab"),
    MONET("monet");

    companion object {
        fun fromPref(raw: String?, legacyMonet: Boolean = false): ColorExtractionMode = when (raw) {
            "off" -> OFF
            "oklab" -> OKLAB
            "monet" -> MONET
            else -> if (legacyMonet) MONET else OFF
        }
    }
}

enum class BannerMotionPlayMode {
    OFF,
    ONCE,
    REVERSE,
    LOOP,
}

enum class HomeBannerTarget(val imagePrefix: String) {
    LOCAL("banner"),
    NETEASE("netease-banner"),
    QQ("qq-banner"),
}

enum class HomeSectionTarget {
    NETEASE,
    QQ,
}

internal val NETEASE_HOME_SECTION_IDS = listOf(
    "daily_radar",
    "singles",
    "recent",
    "recommend",
    "charts",
    "banners",
    "follow",
    "discover_albums",
)

internal val QQ_HOME_SECTION_IDS = listOf(
    "singles",
    "banners",
    "new_songs",
    "hot_playlists",
    "new_albums",
    "charts",
    "playlists",
)

internal fun defaultHomeSectionOrder(target: HomeSectionTarget): List<String> = when (target) {
    HomeSectionTarget.NETEASE -> NETEASE_HOME_SECTION_IDS
    HomeSectionTarget.QQ -> QQ_HOME_SECTION_IDS
}

data class HomeSectionLayoutConfig(
    val order: List<String> = emptyList(),
    val hidden: Set<String> = emptySet(),
) {
    fun normalized(target: HomeSectionTarget): HomeSectionLayoutConfig {
        val defaults = defaultHomeSectionOrder(target)
        val valid = defaults.toSet()
        val seen = LinkedHashSet<String>(defaults.size)
        order.forEach { if (it in valid) seen.add(it) }
        // Put newly introduced sections where they belong in the default order instead of
        // appending them far below a layout that was saved by an older version.
        defaults.forEachIndexed { index, sectionId ->
            if (sectionId in seen) return@forEachIndexed
            val anchor = defaults.subList(0, index).lastOrNull { it in seen }
            if (anchor == null) {
                seen.add(sectionId)
            } else {
                val reordered = seen.toMutableList()
                reordered.add(reordered.indexOf(anchor) + 1, sectionId)
                seen.clear()
                seen.addAll(reordered)
            }
        }
        val normalizedHidden = hidden.filterTo(LinkedHashSet()) { it in valid }
        val visibleOrder = seen.filter { it !in normalizedHidden }
        val hiddenOrder = seen.filter { it in normalizedHidden }
        return HomeSectionLayoutConfig(
            order = visibleOrder + hiddenOrder,
            hidden = normalizedHidden,
        )
    }
}

data class HomeBannerConfig(
    val style: LocalBannerStyle = LocalBannerStyle.NONE,
    val imagePath: String = "",
    val motionPlayMode: BannerMotionPlayMode = BannerMotionPlayMode.LOOP,
    val styleConfigs: Map<LocalBannerStyle, LocalBannerStyleConfig> = emptyMap(),
) {
    fun styleConfig(targetStyle: LocalBannerStyle = style): LocalBannerStyleConfig =
        (styleConfigs[targetStyle] ?: defaultLocalBannerStyleConfig(targetStyle)).normalized()

    fun withStyleConfig(
        targetStyle: LocalBannerStyle = style,
        transform: (LocalBannerStyleConfig) -> LocalBannerStyleConfig,
    ): HomeBannerConfig {
        val updated = transform(styleConfig(targetStyle)).normalized()
        return copy(styleConfigs = styleConfigs + (targetStyle to updated))
    }
}

data class LocalBannerStyleConfig(
    val heightDp: Int = 180,
    val glassRefraction: Int = 100,
    val glassBlur: Int = 100,
    val glassOpacity: Int = 100,
    val glassHighlight: Int = 100,
    val glassCorner: Int = 0,
    val glassDispersion: Boolean = true,
    val backgroundStyle: HomeBackgroundStyle = HomeBackgroundStyle.DEFAULT,
    val backgroundBlurDp: Int = 36,
) {
    fun normalized(): LocalBannerStyleConfig = copy(
        heightDp = heightDp.coerceIn(LOCAL_BANNER_HEIGHT_DP_RANGE),
        glassRefraction = glassRefraction.coerceIn(0, 200),
        glassBlur = glassBlur.coerceIn(0, 300),
        glassOpacity = glassOpacity.coerceIn(0, 250),
        glassHighlight = glassHighlight.coerceIn(0, 200),
        glassCorner = glassCorner.coerceIn(-64, 96),
        backgroundBlurDp = backgroundBlurDp.coerceIn(HOME_BACKGROUND_BLUR_DP_RANGE),
    )
}

internal fun defaultLocalBannerHeightDp(style: LocalBannerStyle): Int = when (style) {
    LocalBannerStyle.NONE -> LOCAL_BANNER_HEIGHT_DP_RANGE.first
    LocalBannerStyle.ROUNDED_CARD -> 180
    LocalBannerStyle.IMMERSIVE -> 210
    LocalBannerStyle.IMMERSIVE_GLASS -> 220
    LocalBannerStyle.GLASS_POSTER -> 206
    LocalBannerStyle.AURORA_AMBIENT -> 96
}

internal fun defaultLocalBannerStyleConfig(style: LocalBannerStyle): LocalBannerStyleConfig =
    LocalBannerStyleConfig(heightDp = defaultLocalBannerHeightDp(style)).normalized()

internal const val LEGACY_CLIO_CAPSULE_NAVIGATION = "clio_capsule"

internal fun normalizeNavigationStyle(raw: String?): String = when (raw?.trim()) {
    null, "", LEGACY_CLIO_CAPSULE_NAVIGATION -> "liquid_glass"
    else -> raw.trim()
}

data class Appearance(
    val navigation: String = "liquid_glass",
    val navigationOffsetDp: Int = 12,
    val labels: String = "icon_only",
    val predictive: Boolean = false,
    val maxBackProgress: Float = .48f,
    val theme: String = "system",
    val uiStyle: String = "hyper",
    val colorExtractionMode: ColorExtractionMode = ColorExtractionMode.MONET,
    val color: String = "blue",
    val customColor: Int = 0xFF7962D9.toInt(),
    val palette: Int = 1,
    val colorSpec: Int = 0,
    val language: String = "zh",
    val homeContent: String = defaultHomeContent(),
    /** Last viewed cloud source in split home mode: "netease" or "qq". */
    val homeSplitSource: String = "netease",
    val whitelist: Boolean = false,
    val durationFilter: Boolean = false,
    val minimumSeconds: Int = 0,
    val blacklist: Set<String> = emptySet(),
    val filenameBlockRules: FilenameBlockRules = FilenameBlockRules(),
    val disableAdvancedMaterial: Boolean = false,
    val adaptIrregularCovers: Boolean = true,
    /** Which cloud provider(s) the Cloud tab shows: "netease", "qq" or "all". */
    val cloudSource: String = "all",
    /** Cloud search provider, independent of the providers displayed in the Cloud tab. */
    val cloudSearchSource: String = "netease",
    /** Pure local player mode: hides and disables every cloud feature. */
    val cloudDisabled: Boolean = false,
    val heartbeatEnabled: Boolean = true,
    val neteaseScrobbleEnabled: Boolean = true,
    val neteaseShowVipBadge: Boolean = false,
    val qqShowVipBadge: Boolean = false,
    val localAvatarPath: String = "",
    val localUserName: String = "",
    val localHomeSignature: String = "",
    val localBannerStyle: LocalBannerStyle = LocalBannerStyle.NONE,
    val localBannerPath: String = "",
    val localBannerMotionPlayMode: BannerMotionPlayMode = BannerMotionPlayMode.LOOP,
    val localBannerGlassRefraction: Int = 100,
    val localBannerGlassBlur: Int = 100,
    val localBannerGlassOpacity: Int = 100,
    val localBannerGlassHighlight: Int = 100,
    val localBannerGlassCorner: Int = 0,
    val localBannerGlassDispersion: Boolean = true,
    val localBannerStyleConfigs: Map<LocalBannerStyle, LocalBannerStyleConfig> = emptyMap(),
    val neteaseBannerConfig: HomeBannerConfig = HomeBannerConfig(),
    val qqBannerConfig: HomeBannerConfig = HomeBannerConfig(),
    val neteaseHomeLayout: HomeSectionLayoutConfig = HomeSectionLayoutConfig().normalized(HomeSectionTarget.NETEASE),
    val qqHomeLayout: HomeSectionLayoutConfig = HomeSectionLayoutConfig().normalized(HomeSectionTarget.QQ),
) {
    val monet: Boolean get() = colorExtractionMode == ColorExtractionMode.MONET
    val isOklabColor: Boolean get() = colorExtractionMode == ColorExtractionMode.OKLAB
    val dynamicColorEnabled: Boolean get() = colorExtractionMode != ColorExtractionMode.OFF

    fun bannerStyleConfig(style: LocalBannerStyle): LocalBannerStyleConfig =
        (localBannerStyleConfigs[style] ?: defaultLocalBannerStyleConfig(style)).normalized()

    fun withBannerStyleConfig(
        style: LocalBannerStyle,
        transform: (LocalBannerStyleConfig) -> LocalBannerStyleConfig,
    ): Appearance {
        val updated = transform(bannerStyleConfig(style)).normalized()
        return copy(localBannerStyleConfigs = localBannerStyleConfigs + (style to updated))
    }

    fun bannerConfig(target: HomeBannerTarget): HomeBannerConfig = when (target) {
        HomeBannerTarget.LOCAL -> HomeBannerConfig(
            style = localBannerStyle,
            imagePath = localBannerPath,
            motionPlayMode = localBannerMotionPlayMode,
            styleConfigs = localBannerStyleConfigs,
        )
        HomeBannerTarget.NETEASE -> neteaseBannerConfig
        HomeBannerTarget.QQ -> qqBannerConfig
    }

    fun withBannerConfig(
        target: HomeBannerTarget,
        transform: (HomeBannerConfig) -> HomeBannerConfig,
    ): Appearance = when (target) {
        HomeBannerTarget.LOCAL -> {
            val next = transform(bannerConfig(HomeBannerTarget.LOCAL))
            copy(
                localBannerStyle = next.style,
                localBannerPath = next.imagePath,
                localBannerMotionPlayMode = next.motionPlayMode,
                localBannerStyleConfigs = next.styleConfigs.mapValues { (_, cfg) -> cfg.normalized() },
            )
        }
        HomeBannerTarget.NETEASE -> {
            val next = transform(neteaseBannerConfig)
            copy(neteaseBannerConfig = next.copy(styleConfigs = next.styleConfigs.mapValues { (_, cfg) -> cfg.normalized() }))
        }
        HomeBannerTarget.QQ -> {
            val next = transform(qqBannerConfig)
            copy(qqBannerConfig = next.copy(styleConfigs = next.styleConfigs.mapValues { (_, cfg) -> cfg.normalized() }))
        }
    }

    fun homeLayout(target: HomeSectionTarget): HomeSectionLayoutConfig = when (target) {
        HomeSectionTarget.NETEASE -> neteaseHomeLayout.normalized(HomeSectionTarget.NETEASE)
        HomeSectionTarget.QQ -> qqHomeLayout.normalized(HomeSectionTarget.QQ)
    }

    fun withHomeLayout(
        target: HomeSectionTarget,
        transform: (HomeSectionLayoutConfig) -> HomeSectionLayoutConfig,
    ): Appearance = when (target) {
        HomeSectionTarget.NETEASE -> copy(
            neteaseHomeLayout = transform(homeLayout(HomeSectionTarget.NETEASE)).normalized(HomeSectionTarget.NETEASE),
        )
        HomeSectionTarget.QQ -> copy(
            qqHomeLayout = transform(homeLayout(HomeSectionTarget.QQ)).normalized(HomeSectionTarget.QQ),
        )
    }
}

class AuraSettings(context: Context) {
    private val appContext = context.applicationContext
    var previewColor by mutableStateOf<Int?>(null)
    private val prefs = context.getSharedPreferences("aura.settings", Context.MODE_PRIVATE)
    var value by mutableStateOf(read()); private set

    /**
     * New installs start on Monet. Installs that already stored a choice keep it, including the
     * legacy "monet" boolean written before "colorExtractionMode" existed.
     */
    private fun storedColorExtractionMode(): ColorExtractionMode {
        val hasStoredChoice = prefs.contains("colorExtractionMode") || prefs.contains("monet")
        return if (hasStoredChoice) {
            ColorExtractionMode.fromPref(
                raw = prefs.getString("colorExtractionMode", null),
                legacyMonet = prefs.getBoolean("monet", false),
            )
        } else {
            ColorExtractionMode.MONET
        }
    }

    private fun read(): Appearance {
        val legacyRefraction = prefs.getInt("localBannerGlassRefraction", 100).coerceIn(0, 200)
        val legacyBlur = prefs.getInt("localBannerGlassBlur", 100).coerceIn(0, 300)
        val legacyOpacity = prefs.getInt("localBannerGlassOpacity", 100).coerceIn(0, 250)
        val legacyHighlight = prefs.getInt("localBannerGlassHighlight", 100).coerceIn(0, 200)
        val legacyCorner = prefs.getInt("localBannerGlassCorner", 0).coerceIn(-64, 96)
        val legacyDispersion = prefs.getBoolean("localBannerGlassDispersion", true)
        val hasLegacyGlassOverrides = prefs.contains("localBannerGlassRefraction") ||
            prefs.contains("localBannerGlassBlur") ||
            prefs.contains("localBannerGlassOpacity") ||
            prefs.contains("localBannerGlassHighlight") ||
            prefs.contains("localBannerGlassCorner") ||
            prefs.contains("localBannerGlassDispersion")
        val legacyGlassTemplate = LocalBannerStyleConfig(
            glassRefraction = legacyRefraction,
            glassBlur = legacyBlur,
            glassOpacity = legacyOpacity,
            glassHighlight = legacyHighlight,
            glassCorner = legacyCorner,
            glassDispersion = legacyDispersion,
        )
        val styleConfigs = decodeBannerStyleConfigs(
            raw = prefs.getString("localBannerStyleConfigs", null),
            legacyGlassTemplate = if (hasLegacyGlassOverrides) legacyGlassTemplate else null,
        )
        val savedQqLayout = decodeHomeSectionLayout(prefs.getString("qqHomeLayout", null), HomeSectionTarget.QQ)
        val qqHomeLayout = if (prefs.getInt("qqHomeLayoutRevision", 1) < 2) {
            // The first 1.0.20 build appended the new QQ sections after the old layout. Move
            // them into their intended positions once, while keeping later custom ordering.
            val legacyAppended = listOf(
                "singles", "playlists", "new_songs", "hot_playlists", "new_albums", "charts",
            )
            prefs.edit().putInt("qqHomeLayoutRevision", 2).apply()
            if (savedQqLayout.order == legacyAppended) {
                HomeSectionLayoutConfig(defaultHomeSectionOrder(HomeSectionTarget.QQ), savedQqLayout.hidden)
            } else {
                savedQqLayout
            }
        } else {
            savedQqLayout
        }
        val rawNavigation = prefs.getString("navigation", "liquid_glass")
        val normalizedNavigation = normalizeNavigationStyle(rawNavigation)
        if (rawNavigation == LEGACY_CLIO_CAPSULE_NAVIGATION) {
            // 将旧版已选的独立 clio_capsule 安全迁移回默认液态玻璃，不动其余任何偏好。
            prefs.edit().putString("navigation", normalizedNavigation).apply()
        }
        return Appearance(
            navigation = normalizedNavigation,
            navigationOffsetDp = prefs.getInt("navigationOffsetDp", 12).coerceIn(NAVIGATION_OFFSET_DP_RANGE),
            labels = prefs.getString("labels", "icon_only")!!,
            predictive = prefs.getBoolean("predictive", false),
            maxBackProgress = prefs.getFloat("backMaximum", .48f).coerceIn(.1f, 1f),
            theme = prefs.getString("theme", "system")!!,
            uiStyle = normalizeUiStyle(prefs.getString("uiStyle", "hyper")),
            colorExtractionMode = storedColorExtractionMode(),
            color = prefs.getString("color", "blue")!!,
            customColor = prefs.getInt("customColor", 0xFF7962D9.toInt()),
            palette = prefs.getInt("palette", 1), colorSpec = prefs.getInt("colorSpec", 0),
            language = prefs.getString("language", "zh")!!,
            homeContent = normalizeHomeContent(prefs.getString("homeContent", null)),
            homeSplitSource = prefs.getString("homeSplitSource", "netease")!!
                .takeIf { it in setOf("netease", PROVIDER_QQ) } ?: "netease",
            whitelist = prefs.getBoolean("whitelist", false),
            durationFilter = prefs.getBoolean("durationFilter", false),
            minimumSeconds = prefs.getInt("minimumSeconds", 0).coerceIn(SCAN_MINIMUM_SECONDS_RANGE),
            blacklist = prefs.getStringSet("blacklist", emptySet())!!.toSet(),
            filenameBlockRules = FilenameBlockRules(
                enabled = prefs.getBoolean("filenameBlockEnabled", true),
                keywords = prefs.getString("filenameBlockKeywords", "").orEmpty(),
                patterns = prefs.getString("filenameBlockPatterns", "").orEmpty(),
            ),
            disableAdvancedMaterial = prefs.getBoolean("disableAdvancedMaterial", false),
            adaptIrregularCovers = prefs.getBoolean("adaptIrregularCovers", true),
            cloudSource = prefs.getString("cloudSource", "all")!!
                .takeIf { it in setOf("all", "netease", PROVIDER_QQ) } ?: "all",
            cloudSearchSource = normalizeCloudSearchSource(
                prefs.getString("cloudSearchSource", null)
                    ?: appContext.getString(R.string.default_cloud_search_source),
                prefs.getString("cloudSource", "all"),
            ),
            cloudDisabled = prefs.getBoolean("cloudDisabled", false),
            heartbeatEnabled = prefs.getBoolean("heartbeatEnabled", true),
            neteaseScrobbleEnabled = prefs.getBoolean("neteaseScrobbleEnabled", true),
            neteaseShowVipBadge = prefs.getBoolean("neteaseShowVipBadge", false),
            qqShowVipBadge = prefs.getBoolean("qqShowVipBadge", false),
            localAvatarPath = prefs.getString("localAvatarPath", "").orEmpty(),
            localUserName = prefs.getString("localUserName", "").orEmpty(),
            localHomeSignature = prefs.getString("localHomeSignature", "").orEmpty(),
            localBannerStyle = LocalBannerStyle.entries.firstOrNull { it.name == prefs.getString("localBannerStyle", null) }
                ?: LocalBannerStyle.NONE,
            localBannerPath = prefs.getString("localBannerPath", "").orEmpty(),
            localBannerMotionPlayMode = BannerMotionPlayMode.entries.firstOrNull {
                it.name == prefs.getString("localBannerMotionPlayMode", null)
            } ?: BannerMotionPlayMode.LOOP,
            localBannerGlassRefraction = legacyRefraction,
            localBannerGlassBlur = legacyBlur,
            localBannerGlassOpacity = legacyOpacity,
            localBannerGlassHighlight = legacyHighlight,
            localBannerGlassCorner = legacyCorner,
            localBannerGlassDispersion = legacyDispersion,
            localBannerStyleConfigs = styleConfigs,
            neteaseBannerConfig = decodeHomeBannerConfig(prefs.getString("neteaseBannerConfig", null)),
            qqBannerConfig = decodeHomeBannerConfig(prefs.getString("qqBannerConfig", null)),
            neteaseHomeLayout = decodeHomeSectionLayout(prefs.getString("neteaseHomeLayout", null), HomeSectionTarget.NETEASE),
            qqHomeLayout = qqHomeLayout,
        )
    }
    fun update(transform: (Appearance) -> Appearance) {
        val v = transform(value).let {
            it.copy(uiStyle = normalizeUiStyle(it.uiStyle), cloudSearchSource = normalizeCloudSearchSource(it.cloudSearchSource),
                navigationOffsetDp = it.navigationOffsetDp.coerceIn(NAVIGATION_OFFSET_DP_RANGE),
                minimumSeconds = it.minimumSeconds.coerceIn(SCAN_MINIMUM_SECONDS_RANGE),
                localBannerGlassRefraction = it.localBannerGlassRefraction.coerceIn(0, 200),
                localBannerGlassBlur = it.localBannerGlassBlur.coerceIn(0, 300),
                localBannerGlassOpacity = it.localBannerGlassOpacity.coerceIn(0, 250),
                localBannerGlassHighlight = it.localBannerGlassHighlight.coerceIn(0, 200),
                localBannerGlassCorner = it.localBannerGlassCorner.coerceIn(-64, 96),
                localBannerStyleConfigs = it.localBannerStyleConfigs.mapValues { (_, cfg) -> cfg.normalized() },
                neteaseBannerConfig = it.neteaseBannerConfig.copy(
                    styleConfigs = it.neteaseBannerConfig.styleConfigs.mapValues { (_, cfg) -> cfg.normalized() },
                ),
                qqBannerConfig = it.qqBannerConfig.copy(
                    styleConfigs = it.qqBannerConfig.styleConfigs.mapValues { (_, cfg) -> cfg.normalized() },
                ),
                neteaseHomeLayout = it.neteaseHomeLayout.normalized(HomeSectionTarget.NETEASE),
                qqHomeLayout = it.qqHomeLayout.normalized(HomeSectionTarget.QQ))
        }
        prefs.edit().putString("navigation", v.navigation).putString("labels", v.labels)
            .putInt("navigationOffsetDp", v.navigationOffsetDp)
            .putBoolean("predictive", v.predictive).putFloat("backMaximum", v.maxBackProgress)
            .putString("theme", v.theme).putString("uiStyle", v.uiStyle)
            .putString("colorExtractionMode", v.colorExtractionMode.prefValue)
            .putBoolean("monet", v.colorExtractionMode == ColorExtractionMode.MONET)
            .putString("color", v.color)
            .putInt("customColor", v.customColor).putInt("palette", v.palette).putInt("colorSpec", v.colorSpec)
            .putString("language", v.language).putBoolean("whitelist", v.whitelist)
            .putString("homeContent", v.homeContent)
            .putString("homeSplitSource", v.homeSplitSource)
            .putBoolean("durationFilter", v.durationFilter).putInt("minimumSeconds", v.minimumSeconds)
            .putStringSet("blacklist", v.blacklist)
            .putBoolean("filenameBlockEnabled", v.filenameBlockRules.enabled)
            .putString("filenameBlockKeywords", v.filenameBlockRules.keywords)
            .putString("filenameBlockPatterns", v.filenameBlockRules.patterns)
            .putBoolean("disableAdvancedMaterial", v.disableAdvancedMaterial)
            .putBoolean("adaptIrregularCovers", v.adaptIrregularCovers)
            .putString("cloudSource", v.cloudSource).putString("cloudSearchSource", v.cloudSearchSource)
            .putBoolean("cloudDisabled", v.cloudDisabled).putBoolean("heartbeatEnabled", v.heartbeatEnabled)
            .putBoolean("neteaseScrobbleEnabled", v.neteaseScrobbleEnabled)
            .putBoolean("neteaseShowVipBadge", v.neteaseShowVipBadge)
            .putBoolean("qqShowVipBadge", v.qqShowVipBadge)
            .putString("localAvatarPath", v.localAvatarPath)
            .putString("localUserName", v.localUserName)
            .putString("localHomeSignature", v.localHomeSignature)
            .putString("localBannerStyle", v.localBannerStyle.name)
            .putString("localBannerPath", v.localBannerPath)
            .putString("localBannerMotionPlayMode", v.localBannerMotionPlayMode.name)
            .putInt("localBannerGlassRefraction", v.localBannerGlassRefraction)
            .putInt("localBannerGlassBlur", v.localBannerGlassBlur)
            .putInt("localBannerGlassOpacity", v.localBannerGlassOpacity)
            .putInt("localBannerGlassHighlight", v.localBannerGlassHighlight)
            .putInt("localBannerGlassCorner", v.localBannerGlassCorner)
            .putBoolean("localBannerGlassDispersion", v.localBannerGlassDispersion)
            .putString("localBannerStyleConfigs", encodeBannerStyleConfigs(v.localBannerStyleConfigs))
            .putString("neteaseBannerConfig", encodeHomeBannerConfig(v.neteaseBannerConfig))
            .putString("qqBannerConfig", encodeHomeBannerConfig(v.qqBannerConfig))
            .putString("neteaseHomeLayout", encodeHomeSectionLayout(v.neteaseHomeLayout, HomeSectionTarget.NETEASE))
            .putString("qqHomeLayout", encodeHomeSectionLayout(v.qqHomeLayout, HomeSectionTarget.QQ))
            .apply()
        value = v
        if (!btm.m.auraplayer.BuildConfig.CLIO_CAR_EDITION) {
            btm.m.auraplayer.widget.WidgetUpdateCoordinator.requestUpdate(appContext)
            btm.m.auraplayer.widget.WidgetUpdateCoordinator.requestLyricUpdate(appContext, full = true)
        }
    }

    companion object {
        internal fun decodeBannerStyleConfigs(
            raw: String?,
            legacyGlassTemplate: LocalBannerStyleConfig? = null,
        ): Map<LocalBannerStyle, LocalBannerStyleConfig> {
            val json = raw?.takeIf { it.isNotBlank() }?.let { runCatching { JSONObject(it) }.getOrNull() }
            return LocalBannerStyle.entries.filter { it != LocalBannerStyle.NONE }.associateWith { style ->
                val defaults = defaultLocalBannerStyleConfig(style)
                val base = if (legacyGlassTemplate != null &&
                    (style == LocalBannerStyle.GLASS_POSTER || style == LocalBannerStyle.IMMERSIVE_GLASS)
                ) {
                    legacyGlassTemplate.copy(heightDp = defaults.heightDp).normalized()
                } else {
                    defaults
                }
                val item = json?.optJSONObject(style.name) ?: return@associateWith base
                val bgStyle = HomeBackgroundStyle.entries.firstOrNull {
                    it.name == item.optString("backgroundStyle")
                } ?: base.backgroundStyle
                base.copy(
                    heightDp = item.optInt("heightDp", base.heightDp),
                    glassRefraction = item.optInt("glassRefraction", base.glassRefraction),
                    glassBlur = item.optInt("glassBlur", base.glassBlur),
                    glassOpacity = item.optInt("glassOpacity", base.glassOpacity),
                    glassHighlight = item.optInt("glassHighlight", base.glassHighlight),
                    glassCorner = item.optInt("glassCorner", base.glassCorner),
                    glassDispersion = item.optBoolean("glassDispersion", base.glassDispersion),
                    backgroundStyle = bgStyle,
                    backgroundBlurDp = item.optInt("backgroundBlurDp", base.backgroundBlurDp),
                ).normalized()
            }
        }

        internal fun encodeBannerStyleConfigs(configs: Map<LocalBannerStyle, LocalBannerStyleConfig>): String =
            encodeBannerStyleConfigsJson(configs).toString()

        private fun encodeBannerStyleConfigsJson(configs: Map<LocalBannerStyle, LocalBannerStyleConfig>): JSONObject =
            JSONObject().apply {
                LocalBannerStyle.entries.filter { it != LocalBannerStyle.NONE }.forEach { style ->
                    val cfg = (configs[style] ?: defaultLocalBannerStyleConfig(style)).normalized()
                    put(style.name, JSONObject().apply {
                        put("heightDp", cfg.heightDp)
                        put("glassRefraction", cfg.glassRefraction)
                        put("glassBlur", cfg.glassBlur)
                        put("glassOpacity", cfg.glassOpacity)
                        put("glassHighlight", cfg.glassHighlight)
                        put("glassCorner", cfg.glassCorner)
                        put("glassDispersion", cfg.glassDispersion)
                        put("backgroundStyle", cfg.backgroundStyle.name)
                        put("backgroundBlurDp", cfg.backgroundBlurDp)
                    })
                }
            }

        internal fun decodeHomeBannerConfig(raw: String?): HomeBannerConfig {
            val json = raw?.takeIf { it.isNotBlank() }?.let { runCatching { JSONObject(it) }.getOrNull() }
                ?: return HomeBannerConfig()
            val style = LocalBannerStyle.entries.firstOrNull { it.name == json.optString("style") }
                ?: LocalBannerStyle.NONE
            val imagePath = json.optString("imagePath", "")
            val motionPlayMode = BannerMotionPlayMode.entries.firstOrNull {
                it.name == json.optString("motionPlayMode")
            } ?: BannerMotionPlayMode.LOOP
            val styleConfigs = decodeBannerStyleConfigs(json.optJSONObject("styleConfigs")?.toString())
            return HomeBannerConfig(
                style = style,
                imagePath = imagePath,
                motionPlayMode = motionPlayMode,
                styleConfigs = styleConfigs,
            )
        }

        internal fun encodeHomeBannerConfig(config: HomeBannerConfig): String =
            JSONObject().apply {
                put("style", config.style.name)
                put("imagePath", config.imagePath)
                put("motionPlayMode", config.motionPlayMode.name)
                put("styleConfigs", encodeBannerStyleConfigsJson(config.styleConfigs))
            }.toString()

        internal fun decodeHomeSectionLayout(raw: String?, target: HomeSectionTarget): HomeSectionLayoutConfig {
            val json = raw?.takeIf { it.isNotBlank() }?.let { runCatching { JSONObject(it) }.getOrNull() }
                ?: return HomeSectionLayoutConfig().normalized(target)
            val orderArray = json.optJSONArray("order")
            val order = buildList {
                if (orderArray != null) {
                    for (i in 0 until orderArray.length()) {
                        orderArray.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                    }
                }
            }
            val hiddenArray = json.optJSONArray("hidden")
            val hidden = buildSet {
                if (hiddenArray != null) {
                    for (i in 0 until hiddenArray.length()) {
                        hiddenArray.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                    }
                }
            }
            return HomeSectionLayoutConfig(order = order, hidden = hidden).normalized(target)
        }

        internal fun encodeHomeSectionLayout(config: HomeSectionLayoutConfig, target: HomeSectionTarget): String {
            val normalized = config.normalized(target)
            return JSONObject().apply {
                put("order", JSONArray(normalized.order))
                put("hidden", JSONArray(normalized.hidden.toList()))
            }.toString()
        }
        fun normalizeCloudSearchSource(raw: String?, previousDisplaySource: String? = null): String = when (raw) {
            "qq" -> "qq"
            "netease" -> "netease"
            "kuwo" -> "kuwo"
            "kugou" -> "kugou"
            "all" -> "all"
            null -> if (previousDisplaySource == "qq") "qq" else "netease"
            else -> "netease"
        }

        /** 将持久化或外部传入的界面风格值规范化为已支持的选项。 */
        @JvmStatic
        fun normalizeUiStyle(raw: String?): String = when (raw) {
            "material" -> "material"
            "one" -> "one"
            else -> "hyper"
        }
    }
}

internal data class LibraryPlaybackStatsSnapshot(
    val favorites: Set<String>,
    val lastPlayed: Map<String, Long>,
    val counts: Map<String, Int>,
)

internal fun decodeLibraryPlaybackStats(
    allEntries: Map<String, *>,
): Pair<MutableMap<String, Long>, MutableMap<String, Int>> {
    val recent = HashMap<String, Long>()
    val counts = HashMap<String, Int>()
    for ((key, value) in allEntries) {
        when {
            key.startsWith("recent.") -> {
                val ts = (value as? Number)?.toLong() ?: 0L
                if (ts > 0L) recent[key.substring(7)] = ts
            }
            key.startsWith("count.") -> {
                val c = (value as? Number)?.toInt() ?: 0
                if (c > 0) counts[key.substring(6)] = c
            }
        }
    }
    return recent to counts
}

class LibraryHistory(context: Context) {
    private val prefs = context.getSharedPreferences("aura.library", Context.MODE_PRIVATE)
    var revision by mutableStateOf(0); private set
    /** 仅在播放历史或歌曲收藏变化时递增，避免无关歌单/专辑收藏写入触发主页整库重算。 */
    var homeRevision by mutableIntStateOf(0); private set
    private var favoriteKeys by mutableStateOf(prefs.getStringSet("favorites", emptySet()).orEmpty().toSet())
    private val statsLock = Any()
    private var statsLoaded = false
    private var recentCache: MutableMap<String, Long> = HashMap()
    private var countCache: MutableMap<String, Int> = HashMap()

    private fun ensureStatsLoadedLocked() {
        if (statsLoaded) return
        val (recent, counts) = decodeLibraryPlaybackStats(prefs.all)
        recentCache = recent
        countCache = counts
        statsLoaded = true
    }

    fun favorites(): Set<String> = favoriteKeys
    fun toggle(song: Song) {
        val key = song.key
        val updated = if (key in favoriteKeys) favoriteKeys - key else favoriteKeys + key
        prefs.edit().putStringSet("favorites", updated).apply()
        favoriteKeys = updated
        revision++
        homeRevision++
    }
    fun favoriteAlbums(): Set<String> = prefs.getStringSet("favorite_albums", emptySet())!!.toSet()
    fun setFavoriteAlbum(key: String, favorite: Boolean) {
        val old = favoriteAlbums()
        val updated = if (favorite) old + key else old - key
        prefs.edit().putStringSet("favorite_albums", updated).apply()
        revision++
    }
    fun record(song: Song) {
        val now = System.currentTimeMillis()
        val nextCount = synchronized(statsLock) {
            ensureStatsLoadedLocked()
            val c = (countCache[song.key] ?: 0) + 1
            recentCache[song.key] = now
            countCache[song.key] = c
            c
        }
        prefs.edit().putLong("recent.${song.key}", now)
            .putInt("count.${song.key}", nextCount).apply()
        revision++
        homeRevision++
    }
    fun recent(song: Song): Long = synchronized(statsLock) {
        ensureStatsLoadedLocked()
        recentCache[song.key] ?: 0L
    }
    fun count(song: Song): Int = synchronized(statsLock) {
        ensureStatsLoadedLocked()
        countCache[song.key] ?: 0
    }

    /** 一次性返回主页所需的收藏、最近播放和播放次数不可变快照，避免逐曲重复查询 SharedPreferences。 */
    internal fun playbackStatsSnapshot(): LibraryPlaybackStatsSnapshot = synchronized(statsLock) {
        ensureStatsLoadedLocked()
        LibraryPlaybackStatsSnapshot(
            favorites = favoriteKeys,
            lastPlayed = HashMap(recentCache),
            counts = HashMap(countCache),
        )
    }

    fun playlists(): List<LocalPlaylist> = runCatching {
        val array = JSONArray(prefs.getString("playlists", "[]"))
        List(array.length()) { i -> array.getJSONObject(i).let { o ->
            val ids = o.getJSONArray("songs")
            LocalPlaylist(o.getString("id"), o.getString("name"), List(ids.length()) { ids.getString(it) })
        } }
    }.getOrDefault(emptyList())
    fun savePlaylists(playlists: List<LocalPlaylist>) {
        val data = JSONArray()
        playlists.forEach { data.put(JSONObject().put("id", it.id).put("name", it.name).put("songs", JSONArray(it.songKeys))) }
        prefs.edit().putString("playlists", data.toString()).apply()
        revision++
    }
}
