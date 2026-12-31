package com.bompotis.etesian.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

/** Where a dragged settings row lands ([DragRows.target]): past a row once over its middle, rows of any height. */
class DragRowsTest {
    private val rows = listOf(0 to 100, 100 to 200, 300 to 100, 400 to 100)

    @Test fun itStaysUntilOverTheNextRowsMiddle() {
        assertEquals(0, DragRows.target(rows, 0, 0f))
        assertEquals(0, DragRows.target(rows, 0, 99f))
        assertEquals(1, DragRows.target(rows, 0, 101f))
    }

    @Test fun itPassesSeveral() {
        assertEquals(3, DragRows.target(rows, 0, 400f))
        assertEquals(0, DragRows.target(rows, 3, 0f))
        assertEquals(1, DragRows.target(rows, 3, 150f))
    }
}
