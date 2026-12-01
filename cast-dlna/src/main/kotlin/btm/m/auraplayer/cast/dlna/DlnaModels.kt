package btm.m.auraplayer.cast.dlna

data class DlnaDevice(
    val id: String,
    val friendlyName: String,
    val modelName: String = "",
    val manufacturer: String = "",
    val location: String,
    val avTransportControlUrl: String,
    val renderingControlUrl: String = "",
)

data class DlnaTransportInfo(
    val state: String,
    val status: String,
)
