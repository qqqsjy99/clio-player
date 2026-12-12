import java.util.Properties

plugins {
    id("com.android.application") version "9.2.1" apply false
    id("com.android.library") version "9.2.1" apply false
    id("org.jetbrains.kotlin.jvm") version "2.3.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.3.21" apply false
}

val versionFile = layout.projectDirectory.file("version.properties")

fun readVersionProperties(): Properties = Properties().apply {
    require(versionFile.asFile.isFile) {
        "Missing ${versionFile.asFile}; restore version.properties before building."
    }
    versionFile.asFile.inputStream().use(::load)
}

tasks.register("bumpVersion") {
    group = "release"
    description = "Increment Clio Player's semantic patch version and monotonic versionCode."
    val bumpPart = providers.gradleProperty("bumpPart").orElse("patch")

    doLast {
        val props = readVersionProperties()
        val currentName = props.getProperty("versionName")?.trim()
            ?: error("version.properties is missing versionName")
        val currentCode = props.getProperty("versionCode")?.trim()?.toLongOrNull()
            ?: error("version.properties is missing a numeric versionCode")
        val semver = Regex("""^(\d+)\.(\d+)\.(\d+)$""").matchEntire(currentName)
            ?: error("versionName must be MAJOR.MINOR.PATCH, got '$currentName'")

        var major = semver.groupValues[1].toInt()
        var minor = semver.groupValues[2].toInt()
        var patch = semver.groupValues[3].toInt()
        when (val part = bumpPart.get().lowercase()) {
            "major" -> {
                major += 1
                minor = 0
                patch = 0
            }
            "minor" -> {
                minor += 1
                patch = 0
            }
            "patch" -> patch += 1
            else -> error("bumpPart must be major, minor, or patch; got '$part'")
        }

        val nextName = "$major.$minor.$patch"
        val nextCode = currentCode + 1
        require(nextCode > currentCode) { "versionCode must increase monotonically" }
        versionFile.asFile.writeText(
            "versionCode=$nextCode\nversionName=$nextName\n",
        )
        logger.lifecycle(
            "Clio Player version bumped: $currentName ($currentCode) -> $nextName ($nextCode)",
        )
    }
}
