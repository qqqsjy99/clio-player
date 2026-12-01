package btm.m.auraplayer.folderscan

object AudioFileTypes {
    val extensions: Set<String> = setOf(
        "mp3", "mp2", "mp1", "flac", "m4a", "mp4", "caf", "ogg", "oga", "opus",
        "wav", "wave", "aac", "wma", "aif", "aiff", "aifc", "ac3", "ec3", "eac3",
        "mka", "webm", "amr", "3gp", "dsf", "dts", "mlp", "thd",
    )

    fun isAudio(mimeType: String, displayName: String): Boolean {
        if (mimeType.startsWith("audio/", ignoreCase = true) ||
            mimeType.equals("application/ogg", ignoreCase = true)
        ) {
            return true
        }
        return displayName.substringAfterLast('.', "").lowercase() in extensions
    }
}
