package com.bompotis.etesian.launcher

import com.bompotis.etesian.launcher.SearchFinds.APPS
import com.bompotis.etesian.launcher.SearchFinds.HIDDEN
import com.bompotis.etesian.launcher.SearchFinds.OPEN
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What each search in the launcher finds ([SearchFinds]), and the open applications among it ([OpenMatches]). */
class SearchFindsTest {
    private val all = SearchFinds.ALL.map { it.id }.toSet()
    private fun chosen(glance: Boolean = true, everything: Boolean = true, hidden: Boolean = false, vararg stored: Pair<String, Boolean>) =
        SearchFinds.chosen(glance, everything, hidden) { stored.toMap()[it] }

    @Test fun beforeAChoiceItFindsWhatItDidAndOpenApplications() {
        assertEquals(all - HIDDEN, chosen())
        assertEquals(setOf(APPS, OPEN, HIDDEN), chosen(everything = false, hidden = true))
        assertEquals("without Glance only the launcher's own", setOf(APPS, OPEN), chosen(glance = false))
    }

    @Test fun onlyOpenApplicationsIsAChoice() {
        val only = chosen(stored = all.map { it to (it == OPEN) }.toTypedArray())
        assertEquals(setOf(OPEN), only)
        assertTrue(SearchFinds.kinds(only).isEmpty())
        assertEquals("Search open applications", SearchFinds.hint(only))
    }

    @Test fun nothingAtAllIsApplications() =
        assertEquals(setOf(APPS), chosen(stored = all.map { it to false }.toTypedArray()))

    @Test fun hiddenOnesAreNotFoundWithoutApplications() =
        assertFalse(HIDDEN in chosen(stored = arrayOf(APPS to false, HIDDEN to true)))

    @Test fun theTwoSearchesAreApart() {
        assertEquals(2, listOf(true, false).map { SearchFinds.key(OPEN, it) }.toSet().size)
    }

    @Test fun everyKindGlanceKnowsIsAChoice() =
        assertEquals(Glance.KINDS.toSet(), SearchFinds.ALL.flatMap { it.kinds }.toSet())

    @Test fun openApplicationsMatchByNameThoseThatBeginWithItFirst() {
        val open = listOf("Google Maps", "Maps", "Καιρός", "Mail")
        assertEquals(listOf("Maps", "Google Maps"), OpenMatches.matching(open, " ma", { it }).filter { "aps" in it })
        assertEquals(listOf("Καιρός"), OpenMatches.matching(open, "καιρος", { it }))
        assertTrue(OpenMatches.matching(open, "zzz", { it }).isEmpty())
    }

    @Test fun everySectionHasAPlaceAndANewOneItsOwn() {
        assertEquals(SearchFinds.SECTIONS, SearchFinds.order(null))
        assertEquals(all - HIDDEN, SearchFinds.SECTIONS.toSet())
        assertEquals("what is open stays in view at the end", OPEN, SearchFinds.SECTIONS.last())
        val mine = SearchFinds.order("web,gone,hidden,web,contacts,apps")
        assertEquals(SearchFinds.SECTIONS.toSet(), mine.toSet()); assertEquals(SearchFinds.SECTIONS.size, mine.size)
        assertEquals(listOf("web", "inapps"), mine.take(2))
        assertTrue(mine.indexOf("contacts") < mine.indexOf(APPS))
    }

    @Test fun enterOpensTheFirstOfTheUsersOrder() {
        val order = listOf("contacts", APPS, "web")
        fun top(vararg has: String, pending: Set<String> = emptySet(), time: Boolean = true) = SearchFinds.top(order, { it in has }, { it in pending }, time)
        assertEquals("contacts", top("contacts", APPS, "web"))
        assertEquals("one that is on its way is waited for", SearchFinds.WAIT, top(APPS, "web", pending = setOf("contacts")))
        assertEquals("but not for ever", APPS, top(APPS, "web", pending = setOf("contacts"), time = false))
        assertEquals("what is under it holds nothing up", APPS, top(APPS, pending = setOf("web")))
        assertEquals(null, top(pending = setOf("web"), time = false))
    }

    @Test fun whateverGlanceFindsHasASection() {
        assertEquals(listOf("news", "web", "web", "inapps", "contacts"), listOf("FEED", "ASK", "CHAT", "SEARCH_IN", "CONTACT").map { SearchFinds.section(it) })
    }
}
