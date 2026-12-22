package com.bompotis.etesian.launcher

import com.bompotis.etesian.launcher.GestureDeck.Action
import com.bompotis.etesian.launcher.GestureDeck.Card
import com.bompotis.etesian.launcher.GestureDeck.Type
import com.bompotis.etesian.launcher.HomeGestures.Gesture
import com.bompotis.etesian.launcher.HomeTouch.Fingers
import com.bompotis.etesian.launcher.HomeTouch.Pt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream

/**
 * The home screen's own gestures ([HomeGestures], [HomeSwipes]): what they are stored as ([HomeTarget]), and telling
 * a pinch, a swipe with two or three fingers, a double tap and a single tap apart ([HomeTouch]) from made-up touches.
 */
class HomeGesturesTest {

    // ------------------------------------------------------------ what is stored

    private val all = listOf(
        HomeTarget.Act(Action.TORCH), HomeTarget.Act(Action.STATUS), HomeTarget.View(Card(Type.EVENTS)),
        HomeTarget.View(Card(Type.APPS)), HomeTarget.View(Card(Type.TASKS)), HomeTarget.View(Card(Type.GLANCE)),
        HomeTarget.View(Card(Type.WIDGETS, 0)), HomeTarget.View(Card(Type.WIDGETS, 2)),
        HomeTarget.View(Card(Type.HOME, 0)), HomeTarget.View(Card(Type.HOME, 3)), HomeTarget.Search, HomeTarget.Settings,
        HomeTarget.App("com.example.app/com.example.app.Main\$Inner"), HomeTarget.App("com.a/.Main"),
    )

    @Test fun everyTargetIsReadBackAsStored() {
        for (t in all) assertEquals(t, HomeTarget.of(t.id))
        assertEquals(
            listOf("torch", "status", "view:events", "view:apps", "view:tasks", "view:glance", "view:widgets#0", "view:widgets#2", "view:home#0", "view:home#3",
                "search", "settings", "app:com.example.app/com.example.app.Main\$Inner", "app:com.a/.Main"),
            all.map { it.id })
        // every action a home swipe could always do is still a target under its old id
        for (a in HomeSwipes.CHOICES) assertEquals(HomeTarget.Act(a), HomeTarget.of(a.id))
    }

    @Test fun whatCannotBeReadIsNothing() {
        for (bad in listOf(null, "", "nope", "close", "back", "view:", "view:nope", "view:events#1", "view:widgets", "view:widgets#x", "view:home", "view:home#x",
            "view:widgets#-1", "app:", "app:nocomponent", "app:a/b,c", "app:a/b=c", "app:a b/c", "Search"))
            assertNull(bad, HomeTarget.of(bad))
    }

    /** What the swipes stored before they had places to open: an action's id alone. */
    @Test fun swipesStoredByAnOlderVersionStillLoad() {
        val old = "apps.2.up=torch,tasks.3.left=status,apps.3.down=onehand,apps.2.left=media"
        val m = HomeSwipes.parse(old)
        assertEquals(mapOf(
            "apps.2.up" to HomeTarget.Act(Action.TORCH), "tasks.3.left" to HomeTarget.Act(Action.STATUS),
            "apps.3.down" to HomeTarget.Act(Action.ONE_HAND), "apps.2.left" to HomeTarget.Act(Action.MEDIA)), m)
        assertEquals(old, HomeTarget.serialiseMap(m))
        // and with the new places among them
        val now = "apps.2.up=torch,apps.2.down=search,tasks.2.up=view:widgets#1,tasks.3.up=app:com.a/com.a.Main,apps.3.up=settings"
        assertEquals(now, HomeTarget.serialiseMap(HomeSwipes.parse(now)))
        assertEquals(HomeTarget.View(Card(Type.WIDGETS, 1)), HomeSwipes.parse(now)["tasks.2.up"])
    }

    @Test fun gesturesAreNothingUntilSet() {
        assertEquals(emptyMap<Gesture, HomeTarget>(), HomeGestures.parse(null))
        assertEquals(emptyMap<Gesture, HomeTarget>(), HomeGestures.parse(""))
        assertEquals("", HomeGestures.serialise(emptyMap()))
    }

    @Test fun gesturesRoundTrip() {
        val m = mapOf(Gesture.DOUBLE_TAP to HomeTarget.Search, Gesture.PINCH_IN to HomeTarget.View(Card(Type.TASKS)),
            Gesture.PINCH_OUT to HomeTarget.App("com.a/com.a.Main"))
        val s = HomeGestures.serialise(m)
        assertEquals("doubletap=search,pinchin=view:tasks,pinchout=app:com.a/com.a.Main", s)
        assertEquals(m, HomeGestures.parse(s))
        // unknown gestures and unreadable targets are dropped, the rest kept
        assertEquals(mapOf(Gesture.PINCH_OUT to HomeTarget.Act(Action.LOCK)),
            HomeGestures.parse("swipeup=torch,pinchout=lock,doubletap=close,pinchin,bad=bad"))
    }

    // ------------------------------------------------------------ backup

    private class Launcher(val prefs: MutableMap<String, Map<String, Any>> = mutableMapOf()) : LauncherBackup.Source, LauncherBackup.Target {
        override val appVersion = "1.2.3"
        override val edition = LauncherBackup.EDITION_STANDALONE
        override val canWriteSecure = false
        override fun prefsFiles() = prefs.keys.toList()
        override fun prefs(name: String): Map<String, Any?> = prefs.getValue(name)
        override fun secure() = emptyMap<String, String>()
        override fun widgetProvider(id: Int): String? = null
        override fun files() = emptyList<String>()
        override fun open(path: String): InputStream = ByteArrayInputStream(ByteArray(0))
        override fun writePrefs(name: String, values: Map<String, Any>) { prefs[name] = values }
        override fun writeSecure(values: Map<String, String>) {}
        override fun clearWidgets() {}
        override fun bindWidget(widget: LauncherBackup.Widget): LauncherBackup.Bound? = null
        override fun stageFile(path: String): OutputStream = ByteArrayOutputStream()
        override fun commitFiles(ok: Boolean) {}
    }

    /** The gestures and the swipes live in the launcher's own settings file, which a backup carries whole. */
    @Test fun aBackupCarriesTheGesturesAndTheSwipes() {
        val file = "com.bompotis.etesian.launcher_preferences"
        val gestures = HomeGestures.serialise(mapOf(Gesture.DOUBLE_TAP to HomeTarget.Search,
            Gesture.PINCH_IN to HomeTarget.View(Card(Type.WIDGETS, 1)), Gesture.PINCH_OUT to HomeTarget.App("com.a/com.a.Main")))
        val swipes = "apps.2.up=torch,tasks.3.left=view:events,apps.2.down=app:com.a/com.a.Main"
        val from = Launcher(mutableMapOf(file to mapOf(HomeGestures.KEY to gestures, HomeSwipes.KEY to swipes)))
        val zip = ByteArrayOutputStream().also { LauncherBackup.write(from, it) }.toByteArray()
        val to = Launcher(mutableMapOf(file to mapOf(HomeGestures.KEY to "doubletap=torch")))
        LauncherBackup.restore(ByteArrayInputStream(zip), to)
        assertEquals(gestures, to.prefs.getValue(file)[HomeGestures.KEY])
        assertEquals(swipes, to.prefs.getValue(file)[HomeSwipes.KEY])
        assertEquals(HomeTarget.View(Card(Type.WIDGETS, 1)), HomeGestures.parse(to.prefs.getValue(file)[HomeGestures.KEY] as String)[Gesture.PINCH_IN])
    }

    // ------------------------------------------------------------ two and three fingers: a swipe or a pinch

    private val d = 2.5f
    private fun dp(v: Float) = v * d
    /** Two fingers side by side, [gap] dp apart, about the middle of a phone's screen. */
    private fun two(gap: Float = 120f) = listOf(Pt(dp(120f), dp(400f)), Pt(dp(120f + gap), dp(400f)))
    private fun List<Pt>.by(vararg move: Pair<Float, Float>) = mapIndexed { i, p -> Pt(p.x + dp(move[i].first), p.y + dp(move[i].second)) }

    /**
     * The whole touch, a step at a time as the detector sees it: the first answer that is not Wait. [steps] at about
     * 4 dp a move, as a finger's moves arrive.
     */
    private fun run(start: List<Pt>, pinch: Boolean, vararg move: Pair<Float, Float>): Fingers {
        val steps = 60
        for (k in 1..steps) {
            val f = k / steps.toFloat()
            val r = HomeTouch.fingers(start, start.by(*move.map { it.first * f to it.second * f }.toTypedArray()), d, pinch)
            if (r != Fingers.Wait) return r
        }
        return Fingers.Wait
    }

    @Test fun fingersMovingApartAreAPinchOut() {
        assertEquals(Fingers.Pinch(out = true), run(two(), true, -60f to 0f, 60f to 0f))
        assertEquals(Fingers.Pinch(out = true), run(two(60f), true, -40f to -40f, 40f to 40f))
        // one finger still, the other moving away (a thumb and a finger)
        assertEquals(Fingers.Pinch(out = true), run(two(), true, 0f to 0f, 90f to 0f))
    }

    @Test fun fingersMovingTogetherAreAPinchIn() {
        assertEquals(Fingers.Pinch(out = false), run(two(200f), true, 60f to 0f, -60f to 0f))
        assertEquals(Fingers.Pinch(out = false), run(two(200f), true, 0f to 0f, -90f to 0f))
        // up and down the screen
        val upright = listOf(Pt(dp(180f), dp(200f)), Pt(dp(180f), dp(500f)))
        assertEquals(Fingers.Pinch(out = false), run(upright, true, 0f to 70f, 0f to -70f))
    }

    /** Every swipe, with and without a pinch assigned, and however unevenly the fingers go: never a pinch. */
    @Test fun aSwipeIsNeverAPinch() {
        val ways = mapOf(HomeSwipes.Dir.UP to (0f to -1f), HomeSwipes.Dir.DOWN to (0f to 1f),
            HomeSwipes.Dir.LEFT to (-1f to 0f), HomeSwipes.Dir.RIGHT to (1f to 0f))
        for (pinch in listOf(true, false)) for ((dir, w) in ways) {
            fun m(len: Float, dx: Float = 0f, dy: Float = 0f) = w.first * len + dx to w.second * len + dy
            assertEquals("$dir", Fingers.Swipe(dir), run(two(), pinch, m(150f), m(150f)))
            // one finger ahead of the other, and drifting apart a little as a hand does
            assertEquals("$dir uneven", Fingers.Swipe(dir), run(two(), pinch, m(130f), m(170f)))
            assertEquals("$dir drifting", Fingers.Swipe(dir), run(two(), pinch, m(150f, -6f, -6f), m(150f, 6f, 6f)))
            // three fingers
            val three = two() + Pt(dp(360f), dp(420f))
            assertEquals("$dir three", Fingers.Swipe(dir), run(three, pinch, m(150f), m(150f), m(150f)))
        }
    }

    /** Every pinch, whichever way the fingers lie and with the hand drifting: never a swipe. */
    @Test fun aPinchIsNeverASwipe() {
        val lies = listOf(two(), two(200f), listOf(Pt(dp(180f), dp(200f)), Pt(dp(180f), dp(420f))), listOf(Pt(dp(80f), dp(200f)), Pt(dp(260f), dp(420f))))
        for (start in lies) for (out in listOf(true, false)) for (drift in listOf(0f to 0f, 12f to 0f, 0f to -12f, 10f to 10f)) {
            // along the line between the fingers, 70 dp each
            val ax = start[1].x - start[0].x; val ay = start[1].y - start[0].y
            val len = kotlin.math.hypot(ax, ay)
            val s = if (out) 70f else -70f
            if (!out && len / d < 200f) continue   // no room to come 140 dp closer
            val ux = ax / len * s; val uy = ay / len * s
            val r = run(start, true, -ux + drift.first to -uy + drift.second, ux + drift.first to uy + drift.second)
            assertEquals("$out $drift", Fingers.Pinch(out), r)
            // with no pinch assigned the same touch is the view's own, as it always was: never a swipe
            assertEquals(Fingers.HandBack, run(start, false, -ux + drift.first to -uy + drift.second, ux + drift.first to uy + drift.second))
        }
    }

    @Test fun aSmallPinchWaitsAndIsNothing() {
        // 30 dp of change: past where a swipe ends, short of a pinch
        assertEquals(Fingers.Wait, run(two(), true, -15f to 0f, 15f to 0f))
        // barely moving
        assertEquals(Fingers.Wait, run(two(), true, 3f to 2f, -2f to 3f))
        assertEquals(Fingers.Wait, run(two(), false, 3f to 2f, -2f to 3f))
    }

    @Test fun whatIsNeitherGoesBackToTheView() {
        // fingers turning about their middle (a twist), as far apart as they began: neither, however long it goes on
        assertEquals(Fingers.Wait, run(listOf(Pt(dp(100f), dp(400f)), Pt(dp(260f), dp(400f))), true, 18.7f to -51.4f, -18.7f to 51.4f))
        // spreading while moving a long way: neither a clean swipe nor a pinch
        assertEquals(Fingers.HandBack, run(two(), true, 60f to 0f, 120f to 0f))
        // three fingers spreading is never our pinch
        assertEquals(Fingers.HandBack, run(two() + Pt(dp(180f), dp(520f)), true, -60f to 0f, 60f to 0f, 0f to 60f))
    }

    @Test fun aPinchIsTwiceASwipesTolerance() {
        assertTrue(HomeTouch.PINCH_DP >= 2 * HomeTouch.SPREAD_DP)
        assertTrue(HomeTouch.PINCH_RATIO > 1f)
    }

    // ------------------------------------------------------------ double tap

    private fun taps() = HomeTouch.DoubleTap(slop = 20f, near = 250f)
    /** A tap: down at [t], up [held] ms later. */
    private fun HomeTouch.DoubleTap.tap(t: Long, x: Float = 500f, y: Float = 1500f, held: Long = 60, empty: Boolean = true): Boolean {
        down(t, x, y, empty)
        return up(t + held)
    }

    @Test fun twoTapsOnEmptySpaceAreADoubleTap() {
        val t = taps()
        assertFalse(t.tap(1000))
        assertTrue(t.tap(1200, x = 530f, y = 1480f))
    }

    @Test fun aSingleTapIsNotOne() {
        val t = taps()
        assertFalse(t.tap(1000))
        // the next tap much later starts again
        assertFalse(t.tap(1000 + 60 + HomeTouch.DoubleTap.GAP_MS + 1))
        assertTrue(t.tap(1000 + 60 + HomeTouch.DoubleTap.GAP_MS + 200))
    }

    @Test fun threeTapsAreOneDoubleTap() {
        val t = taps()
        assertFalse(t.tap(1000)); assertTrue(t.tap(1150)); assertFalse(t.tap(1300))
    }

    @Test fun tapsOnAnIconOrFarApartAreNotOne() {
        val t = taps()
        assertFalse(t.tap(1000, empty = false)); assertFalse(t.tap(1150))            // the first on an icon
        assertFalse(taps().run { tap(1000); tap(1150, empty = false) })              // the second on an icon
        assertFalse(taps().run { tap(1000); tap(1150, x = 900f) })                   // far apart
    }

    @Test fun aHoldOrADragIsNotATap() {
        // held: edit mode's long press
        assertFalse(taps().run { tap(1000); tap(1150, held = 450) })
        assertFalse(taps().run { tap(1000, held = 450); tap(1600) })
        // the second touch moves: a scroll or the views' swipe
        val t = taps()
        t.tap(1000)
        t.down(1150, 500f, 1500f, true); t.move(500f, 1530f)
        assertFalse(t.up(1200))
        assertFalse(t.tap(1250))   // and it does not count as a first tap either
        // a move within the slop is still a tap
        val s = taps()
        s.tap(1000)
        s.down(1150, 500f, 1500f, true); s.move(505f, 1510f)
        assertTrue(s.up(1200))
    }

    @Test fun aSecondFingerOrACancelIsNotATap() {
        val t = taps()
        t.tap(1000)
        t.down(1150, 500f, 1500f, true); t.cancel()   // a second finger came down
        assertFalse(t.up(1200))
        assertFalse(t.tap(1260))
    }
}
