package com.bompotis.etesian.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

/** The order of Events' sections, and the user's groups as they are stored. */
class EventsSectionsTest {
    private fun order(stored: String?, feedFirst: Boolean = false, vararg groups: String) = EventsSections.order(stored, feedFirst, groups.toList())

    @Test fun theCalendarIsFirstUntilTheUserChooses() {
        assertEquals(listOf("calendar", "notifications", "feed"), order(null))
        assertEquals(listOf("calendar", "notifications", "g1", "g2", "feed"), order(null, false, "g1", "g2"))
    }

    @Test fun anEarlierFeedFirstIsKept() = assertEquals(listOf("feed", "calendar", "notifications", "g1"), order(null, true, "g1"))

    @Test fun theUsersOrderIsKept() =
        assertEquals(listOf("g1", "feed", "notifications", "calendar"), order("g1,feed,notifications,calendar", true, "g1"))

    @Test fun aNewGroupComesAfterTheNotificationsAndARemovedOneIsGone() {
        assertEquals(listOf("feed", "notifications", "g2", "calendar"), order("feed,notifications,g1,calendar", false, "g2"))
        assertEquals(listOf("notifications", "calendar", "feed"), order("notifications,low,nonsense,calendar,calendar,feed"))
    }

    @Test fun nothingIsEverLost() = assertEquals(setOf("calendar", "notifications", "feed", "g1"), order("", false, "g1").toSet())
}
