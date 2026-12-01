package btm.m.auraplayer.locallibrary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalLibraryTest {
    @Test
    fun acceptsOnlyLargeSupportedFilesOutsideHiddenFolders() {
        assertTrue(AudioFileRules.accepts("song.mp3", 1000, 61_000))
        assertFalse(AudioFileRules.accepts("song.mp3", 999, 61_000))
        assertFalse(AudioFileRules.accepts("song.mid", 10_000, 61_000))
        assertFalse(AudioFileRules.accepts("song.FLAC", 10_000, 61_000, folderPath = "Music/.hidden"))
        assertFalse(AudioFileRules.accepts("song.flac", 10_000, 59_000, minimumSeconds = 60))
        assertTrue(AudioFileRules.accepts("song.flac", 10_000, 60_000, minimumSeconds = 60))
    }

    @Test
    fun keepsAuraWiderExtensionsOptIn() {
        val wider = AudioFileRules.SALT_EXTENSIONS + "dsf"
        assertTrue(AudioFileRules.accepts("track.dsf", 10_000, 0, extensions = wider))
        assertFalse(AudioFileRules.accepts("track.dsf", 10_000, 0))
    }

    @Test
    fun sortsWithNaturalNumbers() {
        val tracks = listOf(track("10", "Music/Track 10.mp3"), track("2", "Music/Track 2.mp3"))
        val sorted = LocalSort.TITLE.apply(tracks)
        assertEquals(listOf("2", "10"), sorted.map { it.key })
    }

    @Test
    fun sortsEnglishTitlesWithoutCaseSplittingTheAlphabet() {
        val tracks = listOf(
            track("banana", "Music/Banana.mp3").copy(title = "Banana"),
            track("apple", "Music/apple.mp3").copy(title = "apple"),
            track("cherry", "Music/Cherry.mp3").copy(title = "Cherry"),
            track("apricot", "Music/Apricot.mp3").copy(title = "Apricot"),
        )
        assertEquals(
            listOf("apple", "apricot", "banana", "cherry"),
            LocalSort.TITLE.apply(tracks).map { it.key },
        )
    }

    @Test
    fun coversEveryObservedSortDirection() {
        val first = track("first", "Music/a.mp3").copy(
            title = "Alpha", artist = "Zed", album = "Beta", addedAt = 30, sizeBytes = 300,
            modifiedAt = 40, year = 2024, durationMs = 3000, playCount = 9, trackNumber = 2,
        )
        val second = track("second", "Music/b.mp3").copy(
            title = "Beta", artist = "Alpha", album = "Zed", addedAt = 10, sizeBytes = 100,
            modifiedAt = 20, year = 2020, durationMs = 1000, playCount = 1, trackNumber = 1,
        )
        val expectedFirst = mapOf(
            LocalSort.TITLE to first,
            LocalSort.ARTIST to second,
            LocalSort.ALBUM to first,
            LocalSort.ADDED_DESC to first,
            LocalSort.SIZE_DESC to first,
            LocalSort.MODIFIED_DESC to first,
            LocalSort.YEAR_DESC to first,
            LocalSort.FILE_NAME to first,
            LocalSort.MODIFIED_ASC to second,
            LocalSort.ADDED_ASC to second,
            LocalSort.DURATION_ASC to second,
            LocalSort.DURATION_DESC to first,
            LocalSort.TIMES_PLAYED_DESC to first,
        )
        expectedFirst.forEach { (sort, expected) ->
            assertEquals(sort.key, expected.key, sort.apply(listOf(second, first)).first().key)
        }
        assertEquals("first", LocalSort.FOLDER.apply(listOf(second, first)).first().key)
        assertEquals(listOf("second", "first"), LocalSort.NONE.apply(listOf(second, first)).map { it.key })
    }

    @Test
    fun breaksTiesStably() {
        val a = track("b", "Music/z.mp3").copy(title = "Same")
        val b = track("a", "Music/a.mp3").copy(title = "Same")
        assertEquals(listOf("a", "b"), LocalSort.TITLE.apply(listOf(a, b)).map { it.key })
    }

    @Test
    fun buildsAlphabetSectionsAndFindsNearestPopulatedLetter() {
        assertEquals("A", AlphabetIndex.bucket("alpha"))
        assertEquals("Z", AlphabetIndex.bucket("Zed"))
        assertEquals("#", AlphabetIndex.bucket("7 rings"))
        assertEquals("#", AlphabetIndex.bucket("   "))
        assertEquals("C", AlphabetIndex.nearestAvailable("B", setOf("A", "C", "#")))
        assertEquals("#", AlphabetIndex.nearestAvailable("Z", setOf("A", "#")))
        assertEquals(null, AlphabetIndex.nearestAvailable("A", emptySet()))
    }

    @Test
    fun mapsAlphabetSectionsToLazyRows() {
        val targets = AlphabetIndex.rowTargets(listOf("A", "A", "B", "C", "C", "#"), columns = 2)
        assertEquals(mapOf("A" to 0, "B" to 1, "C" to 1, "#" to 2), targets)
    }

    private fun track(key: String, path: String) = LocalTrack(
        key = key,
        title = path.substringAfterLast('/'),
        fileName = path.substringAfterLast('/'),
        folderPath = path.substringBeforeLast('/', ""),
    )
}
