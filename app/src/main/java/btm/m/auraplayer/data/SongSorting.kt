package btm.m.auraplayer.data

import btm.m.auraplayer.locallibrary.LocalSort
import btm.m.auraplayer.locallibrary.NaturalText

enum class SongSort(val key: String) {
    DEFAULT("default"), TITLE_ASC("title_asc"), TITLE_DESC("title_desc"), ARTIST("artist"), ALBUM("album"),
    YEAR("year"), DATE_ADDED("date_added"), DATE_MODIFIED("date_modified"), COMPOSER("composer"), ALBUM_ARTIST("album_artist"), DURATION("duration"),
    FILE_NAME("file_name"), FOLDER("folder"), SIZE("size"), TIMES_PLAYED("times_played"),
    DATE_ADDED_ASC("date_added_asc"), DATE_MODIFIED_ASC("date_modified_asc"), DURATION_ASC("duration_asc");

    internal val localSort: LocalSort?
        get() = when (this) {
            DEFAULT, TITLE_ASC -> LocalSort.TITLE
            TITLE_DESC -> LocalSort.TITLE
            ARTIST -> LocalSort.ARTIST
            ALBUM -> LocalSort.ALBUM
            YEAR -> LocalSort.YEAR_DESC
            DATE_ADDED -> LocalSort.ADDED_DESC
            DATE_MODIFIED -> LocalSort.MODIFIED_DESC
            DURATION -> LocalSort.DURATION_DESC
            FILE_NAME -> LocalSort.FILE_NAME
            FOLDER -> LocalSort.FOLDER
            SIZE -> LocalSort.SIZE_DESC
            TIMES_PLAYED -> LocalSort.TIMES_PLAYED_DESC
            DATE_ADDED_ASC -> LocalSort.ADDED_ASC
            DATE_MODIFIED_ASC -> LocalSort.MODIFIED_ASC
            DURATION_ASC -> LocalSort.DURATION_ASC
            COMPOSER, ALBUM_ARTIST -> null
        }

    fun apply(songs: List<Song>): List<Song> {
        if (songs.size < 2) return songs
        if (this == DEFAULT || this == TITLE_ASC || this == TITLE_DESC) {
            val descending = this == TITLE_DESC
            return songs.sortedWith(
                Comparator { left, right ->
                    val byTitle = TitleSortKey.compareTitles(left.title, right.title, descending)
                    if (byTitle != 0) byTitle else NaturalText.compare(left.key, right.key)
                },
            )
        }
        if (this == COMPOSER || this == ALBUM_ARTIST) {
            val selector: (Song) -> String = if (this == COMPOSER) Song::composer else Song::albumArtist
            return songs.sortedWith(naturalBy(selector).thenBy { it.key })
        }
        val order = localSort ?: return songs
        val comparator = order.comparator()
        return songs
            .map { song -> song to song.toLocalTrack() }
            .sortedWith(Comparator { left, right -> comparator.compare(left.second, right.second) })
            .map { it.first }
    }

    fun applyToPlaylist(songs: List<Song>): List<Song> = if (this == DEFAULT) songs else apply(songs)

    companion object {
        fun fromKey(key: String) = entries.firstOrNull { it.key == key } ?: DEFAULT

        private fun naturalBy(selector: (Song) -> String): Comparator<Song> =
            Comparator { left, right ->
                val result = NaturalText.compare(selector(left), selector(right))
                if (result != 0) result else NaturalText.compare(left.title, right.title)
            }
    }
}
