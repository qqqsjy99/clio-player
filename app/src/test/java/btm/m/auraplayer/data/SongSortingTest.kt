package btm.m.auraplayer.data

import org.junit.Assert.*
import org.junit.Test
import btm.m.auraplayer.locallibrary.NaturalText

class SongSortingTest {
    private val a = Song(1, "Alpha", "Zed", "Beta", uri = "local:1", added = 30, year = 2020, modified = 10, duration = 1000, composer = "Z", albumArtist = "A")
    private val b = Song(2, "Beta", "Alpha", "Zed", uri = "local:2", added = 10, year = 2024, modified = 30, duration = 3000, composer = "A", albumArtist = "Z")
    @Test fun sortsEveryRetroFieldWithCorrectDirection() {
        val expectedFirst = mapOf(SongSort.DEFAULT to a, SongSort.TITLE_ASC to a, SongSort.TITLE_DESC to b,
            SongSort.ARTIST to b, SongSort.ALBUM to a, SongSort.YEAR to b, SongSort.DATE_ADDED to a,
            SongSort.DATE_MODIFIED to b, SongSort.COMPOSER to b, SongSort.ALBUM_ARTIST to a, SongSort.DURATION to b)
        expectedFirst.forEach { (sort, first) -> assertEquals(sort.key, first, sort.apply(listOf(b, a)).first()) }
    }
    @Test fun breaksFieldTiesWithTitleAndKeepsMissingMetadata() {
        val missing = b.copy(title = "Alpha", year = 0, albumArtist = "")
        assertEquals(listOf(missing, b.copy(year = 0)), SongSort.YEAR.apply(listOf(b.copy(year = 0), missing)))
        assertEquals(2, SongSort.ALBUM_ARTIST.apply(listOf(a, missing)).size)
        assertEquals(SongSort.DEFAULT, SongSort.fromKey("removed-option"))
    }
    @Test fun supportsSaltStyleFieldsAndNaturalFileNames() {
        val bigger = a.copy(fileName = "Track 10.mp3", size = 300, playCount = 9, relativePath = "Music/Rock/")
        val smaller = b.copy(fileName = "Track 2.mp3", size = 100, playCount = 1, relativePath = "Music/Acoustic/")
        assertEquals(smaller, SongSort.FILE_NAME.apply(listOf(bigger, smaller)).first())
        assertEquals(bigger, SongSort.SIZE.apply(listOf(smaller, bigger)).first())
        assertEquals(smaller, SongSort.FOLDER.apply(listOf(bigger, smaller)).first())
        assertEquals(bigger, SongSort.TIMES_PLAYED.apply(listOf(smaller, bigger)).first())
        assertEquals(smaller, SongSort.DATE_ADDED_ASC.apply(listOf(bigger, smaller)).first())
        assertEquals(bigger, SongSort.DATE_MODIFIED_ASC.apply(listOf(bigger, smaller)).first())
        assertEquals(bigger, SongSort.DURATION_ASC.apply(listOf(bigger, smaller)).first())
    }

    @Test fun ordersEnglishTitlesByLetterBeforeMixedChineseSuffixes() {
        val expected = listOf(
            "C'est La Vie",
            "Fly Away",
            "Hello",
            "Kiss Goodbye (Live)",
            "Last Dance",
            "One Night In 北京",
            "ONE 一个",
            "VIP",
        )
        val shuffled = expected.reversed().shuffled(java.util.Random(7))
        assertEquals(expected, shuffled.sortedWith(Comparator(NaturalText::compare)))
    }

    @Test fun keepsNaturalNumbersAndChinesePinyinOrder() {
        assertEquals(
            listOf("Track 2", "Track 10", "Track 100"),
            listOf("Track 100", "Track 2", "Track 10").sortedWith(Comparator(NaturalText::compare)),
        )
        assertEquals("爱你", listOf("爱情讯息", "爱你").sortedWith(Comparator(NaturalText::compare)).first())
    }
}
