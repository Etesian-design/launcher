package com.bompotis.etesian.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AiDeskTest {
    private class Kept : AiDesk.Keep { override var text = "" }
    private val kept = Kept()
    private var boot = 1
    private var ai = AiDesk(kept) { boot }
    private fun desk(id: Int, vararg tasks: Int) = Platform.Desk(id, emptyList(), tasks = tasks.toList())

    @Test fun noneUntilOneIsMade() {
        assertNull(ai.of(listOf(desk(1, 10), desk(2))))
        ai.take(2)
        assertEquals(2, ai.of(listOf(desk(1, 10), desk(2)))?.id)
    }

    @Test fun itsNumberHoldsWhateverIsMovedIntoIt() {
        ai.take(2)
        assertEquals(listOf(10, 11), ai.of(listOf(desk(1), desk(2, 10, 11)))?.tasks)
        assertEquals(2, ai.of(listOf(desk(1, 10, 11), desk(2)))?.id)
    }

    @Test fun homeStartsAnew() {
        ai.take(2); ai.of(listOf(desk(1), desk(2, 10)))
        ai = AiDesk(kept) { boot }
        assertEquals(2, ai.of(listOf(desk(1), desk(2, 10)))?.id)
    }

    @Test fun anotherNumberIsKnownByItsWindows() {
        ai.take(2); ai.of(listOf(desk(1, 9), desk(2, 10, 11)))
        assertEquals(7, ai.of(listOf(desk(6, 9), desk(7, 10)))?.id)
        // from then on by its number
        assertEquals(7, ai.of(listOf(desk(6, 9), desk(7, 10, 12)))?.id)
    }

    @Test fun oneWithAWindowThatWasNeverInItIsNotTakenForIt() {
        ai.take(2); ai.of(listOf(desk(1, 9), desk(2, 10, 11)))
        assertNull(ai.of(listOf(desk(7, 9, 10, 11))))
        assertNull(ai.of(listOf(desk(7), desk(8))))
    }

    @Test fun afterARestartNoWindowIsTakenForOneOfThem() {
        ai.take(2); ai.of(listOf(desk(1, 9), desk(2, 10, 11)))
        boot = 2
        // the device gives the numbers to windows anew: 10 may be any
        assertNull(ai.of(listOf(desk(1, 9), desk(2, 10))))
        assertNull(ai.of(listOf(desk(7, 10, 11))))
        ai.take(7)
        assertEquals(7, ai.of(listOf(desk(2, 10), desk(7, 12)))?.id)
    }

    @Test fun removedItIsGoneAndANewOneCanBeMade() {
        ai.take(2); ai.of(listOf(desk(1), desk(2)))
        assertNull(ai.of(listOf(desk(1, 5))))
        ai.take(8)
        assertEquals(8, ai.of(listOf(desk(1, 5), desk(8)))?.id)
    }

    @Test fun turnedOffItsWindowsAreNobodysAgain() {
        ai.take(2); ai.of(listOf(desk(1), desk(2, 10)))
        ai.forget()
        assertNull(ai.of(listOf(desk(1), desk(2, 10))))
    }

    @Test fun aFullScreenWindowIsNoWorkspaceOfItsOwn() {
        ai.take(2); ai.of(listOf(desk(2, 10)))
        assertNull(ai.of(listOf(Platform.Desk(-10, emptyList(), "an.app", tasks = listOf(10)))))
    }
}
