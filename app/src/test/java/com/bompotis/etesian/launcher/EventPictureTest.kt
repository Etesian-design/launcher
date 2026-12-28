package com.bompotis.etesian.launcher

import com.bompotis.etesian.launcher.EventPicture.Companion.Cut
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

/** How a notification's own picture is cut to the squircle ([EventPicture]). */
class EventPictureTest {
    @Test fun aSquarePhotoFillsTheShape() = assertEquals(Cut.FULL, EventPicture.cut { _, _ -> true })
    @Test fun oneAlreadyRoundIsEnlargedToFillIt() = assertEquals(Cut.ROUND, EventPicture.cut { x, y -> hypot(x - 0.5f, y - 0.5f) <= 0.49f })
    @Test fun aSignOnNothingGetsATile() = assertEquals(Cut.SIGN, EventPicture.cut { x, y -> abs(x - 0.5f) + abs(y - 0.5f) < 0.3f })
}
