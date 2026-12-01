package btm.m.auraplayer.folderscan

data class SavedFolder(
    val id: String,
    val uri: String,
    val displayName: String,
    val addedAt: Long,
    val lastScanAt: Long = 0L,
    val lastCount: Int = 0,
)

data class IndexedAudio(
    val stableId: Long,
    val uri: String,
    val displayName: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val track: Int,
    val year: Int,
    val relativePath: String,
    val externalRelativePath: String,
    val modified: Long,
    val size: Long = 0,
)

data class FolderScanResult(
    val volume: String,
    val relativePrefix: String,
    val audios: List<IndexedAudio>,
    val truncated: Boolean = false,
)
