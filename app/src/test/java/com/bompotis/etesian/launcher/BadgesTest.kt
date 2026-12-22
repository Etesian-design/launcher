package com.bompotis.etesian.launcher

import com.bompotis.etesian.launcher.Badges.Note
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Notification badges on application icons ([Badges]): what counts, a folder's count, what the badge says. */
class BadgesTest {
    private val mail = "com.example.mail"
    private val chat = "com.example.chat"
    private val music = "com.example.music"

    @Test fun eachNotificationCountsForItsApplication() {
        assertEquals(mapOf(mail to 2, chat to 1), Badges.counts(listOf(Note(mail), Note(chat), Note(mail))))
        assertEquals(emptyMap<String, Int>(), Badges.counts(emptyList()))
    }

    @Test fun ongoingOnesGroupSummariesAndEmptyOnesDoNotCount() {
        val notes = listOf(
            Note(music, ongoing = true),                 // the player, a download, a foreground service
            Note(chat, groupSummary = true),             // the group's own line, not a message
            Note(chat), Note(chat),
            Note(mail, blank = true),                    // nothing to read
            Note(mail, ongoing = true, groupSummary = true),
        )
        assertEquals(mapOf(chat to 2), Badges.counts(notes))
    }

    @Test fun aFolderShowsItsApplicationsTogether() {
        val counts = mapOf(mail to 2, chat to 1)
        assertEquals(3, Badges.folder(counts, listOf(mail, chat, music)))
        assertEquals(0, Badges.folder(counts, listOf(music)))
        assertEquals(0, Badges.folder(counts, emptyList()))
        // two activities of one application in a folder: its notifications once
        assertEquals(2, Badges.folder(counts, listOf(mail, mail)))
    }

    @Test fun offShowsNothingADotHasNoNumberAndANumberStopsAtNinetyNine() {
        for (n in listOf(0, 1, 5, 120)) assertNull(Badges.text(Badges.OFF, n))
        assertNull(Badges.text(Badges.DOT, 0)); assertNull(Badges.text(Badges.NUMBER, 0))
        assertEquals("", Badges.text(Badges.DOT, 1)); assertEquals("", Badges.text(Badges.DOT, 40))
        assertEquals("1", Badges.text(Badges.NUMBER, 1)); assertEquals("99", Badges.text(Badges.NUMBER, 99))
        assertEquals("99+", Badges.text(Badges.NUMBER, 100))
        assertNull("a value of a later version", Badges.text("something", 3))
    }
}
