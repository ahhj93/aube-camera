package app.aube.camera

import app.aube.camera.ui.Align
import app.aube.camera.ui.Btn
import app.aube.camera.ui.Canvas
import app.aube.camera.ui.Color
import app.aube.camera.ui.Face
import app.aube.camera.ui.Gradient
import app.aube.camera.ui.Image
import app.aube.camera.ui.Path
import app.aube.camera.ui.Pointer
import app.aube.camera.ui.Touch
import kotlin.math.abs
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Runs the whole app against a simulated phone, camera and photo library. */
class FirmwareTest {
    private val phone = Phone()
    private val camera = FakeCamera(phone)
    private val library = Library()

    private fun start(vararg settings: Pair<String, Any>): Firmware {
        phone.store.values.putAll(settings)
        return Firmware(phone, camera, library, phone.store).also {
            it.hud.resize(480f, 360f); it.grip.resize(160f, 360f); it.covers.forEach { c -> c.resize(480f, 360f) }
            it.hud.image.set(0f, 0f, 480f, 360f)
            it.resume()
            phone.advance(1000)
        }
    }

    private val Firmware.state get() = hud.s

    @Test fun showsWhatThePhoneMeters() {
        val f = start("mode" to "P")
        assertEquals("1/125", f.state.speed); assertEquals("100", f.state.iso); assertEquals("F1.8", f.state.aperture)
        assertTrue(camera.params.autoExposure)
    }

    @Test fun shutterPriorityFindsTheIso() {
        // The scene is well exposed at 1/125 s, ISO 100: two stops faster needs ISO 400.
        val f = start("mode" to "TV", "speedNs" to 2_000_000L)
        phone.advance(6000)
        assertFalse(camera.params.autoExposure)
        assertEquals(2_000_000L, camera.params.ns)
        assertTrue(camera.params.iso in 340..470, "ISO ${camera.params.iso}")
        assertEquals("1/500", f.state.speed)
    }

    @Test fun manualModeShowsTheOffset() {
        val f = start("mode" to "M", "speedNs" to 2_000_000L, "mIso" to 100)
        phone.advance(6000)
        assertEquals(100, camera.params.iso)
        assertTrue(abs(f.state.ev + 2) < 0.3, "offset ${f.state.ev}")
    }

    @Test fun shutterButtonFocusesThenFires() {
        val f = start("mode" to "P")
        f.onShutterDown()
        assertEquals(listOf("half"), camera.log)
        f.onShutterUp(true)
        assertEquals(listOf("half", "full", "release"), camera.log)
        assertNotNull(f.state.review); assertEquals("IMG_0001.JPG", f.state.reviewName)
        phone.advance(2500)
        assertNull(f.state.review, "the review ends on its own")
    }

    @Test fun slidingOffTheShutterCancels() {
        val f = start("mode" to "P")
        f.onShutterDown(); f.onShutterUp(false)
        assertEquals(listOf("half", "release"), camera.log)
    }

    @Test fun burstLastsAsLongAsThePress() {
        val f = start("drive" to "BURST")
        f.onShutterDown()
        assertEquals(listOf("half", "burst"), camera.log)
        f.onShutterUp(true)
        assertEquals("release", camera.log.last())
    }

    @Test fun selfTimerCountsDownAndCanBeCancelled() {
        val f = start("drive" to "TIMER2")
        f.onShutterDown(); f.onShutterUp(true)
        phone.advance(1500)
        assertFalse("full" in camera.log); assertEquals(1, f.state.countdown)
        phone.advance(1000)
        assertTrue("full" in camera.log)

        camera.log.clear()
        f.onShutterDown(); f.onShutterUp(true)
        phone.advance(500)
        f.onShutterDown(); f.onShutterUp(true)
        phone.advance(5000)
        assertFalse("full" in camera.log)
    }

    @Test fun shutterLeavesTheMenuWithoutFiring() {
        val f = start()
        f.onButton(Btn.MENU, true)
        assertNotNull(f.cover)
        f.onShutterDown(); f.onShutterUp(true)
        assertNull(f.cover); assertTrue(camera.log.isEmpty())
    }

    @Test fun reopensALostCameraAFewTimes() {
        val f = start()
        repeat(4) { camera.lose(); phone.advance(6000) }
        assertEquals(5, camera.opened)
        camera.lose()
        phone.advance(20_000)
        assertEquals(5, camera.opened, "stops insisting")
        f.onImageTap(0.5f, 0.5f)
        assertEquals(6, camera.opened, "a tap tries again")
    }

    @Test fun limitedPhonesKeepToAutomaticModes() {
        camera.lens.manual = false
        val f = start("mode" to "TV")
        assertEquals(ShootMode.P, f.state.mode)
        f.onButton(Btn.MODE, true); f.onMainDial(1); f.onButton(Btn.SET, true)
        assertEquals(ShootMode.P, f.state.mode); assertNotNull(f.state.message)
    }

    @Test fun waitsForPermission() {
        phone.allowed = false
        val f = start()
        assertEquals(0, camera.opened)
        phone.allowed = true
        f.onPermission()
        assertEquals(1, camera.opened)
    }

    /** Opens every screen in both languages: nothing may crash, and touches must reach what is drawn. */
    @Test fun everyScreenDraws() {
        for (french in listOf(false, true)) {
            Lang.french = french
            val f = start("mode" to "M", "speedNs" to 8_000_000L)
            val c = NullCanvas()
            for (b in listOf(Btn.MODE, Btn.MENU, Btn.PLAY)) {
                f.onButton(b, true)
                repeat(9) { f.cover!!.draw(c); f.onMainDial(1); f.onQuickDial(1) }
                f.onShutterDown(); f.onShutterUp(true)
            }
            for (i in f.state.items.indices) { f.onQuickOpen(i); f.hud.draw(c) }
            f.onQuickClose()
            for (p in listOf(Param.SPEED, Param.ISO)) { f.onSelectParam(p); f.hud.draw(c) }
            f.grip.draw(c); f.hud.draw(c)
        }
        Lang.french = false
        assertEquals(0, nullDepth)
    }

    @Test fun draggingTheRulerChangesTheSpeed() {
        val f = start("mode" to "TV", "speedNs" to 5_000_000L)
        f.onSelectParam(Param.SPEED)
        f.hud.draw(NullCanvas())
        fun touch(type: Touch.Type, x: Float) = f.hud.touch(Touch(type, listOf(Pointer(0, x, 295f)), 0, 0))
        touch(Touch.Type.DOWN, 300f)
        for (x in 290 downTo 170 step 10) touch(Touch.Type.MOVE, x.toFloat())
        touch(Touch.Type.UP, 170f)
        assertEquals("1/320", f.state.speed)
    }

    @Test fun quickDialTurnsWithTheFinger() {
        val f = start("mode" to "M", "speedNs" to 8_000_000L, "mIso" to 200)
        fun touch(type: Touch.Type, degrees: Double) {
            val a = degrees * kotlin.math.PI / 180
            f.grip.touch(Touch(type, listOf(Pointer(0, (80 + 48 * kotlin.math.cos(a)).toFloat(), (238 + 48 * kotlin.math.sin(a)).toFloat())), 0, 0))
        }
        touch(Touch.Type.DOWN, 0.0)
        for (d in 5..60 step 5) touch(Touch.Type.MOVE, d.toDouble())
        touch(Touch.Type.UP, 60.0)
        assertEquals("400", f.state.iso, "three clicks up")
    }

    // ------------------------------------------------------------------ simulated phone

    private class Phone : Host {
        class Memory : Store {
            val values = HashMap<String, Any>()
            override fun string(key: String, def: String) = values[key] as String? ?: def
            override fun int(key: String, def: Int) = values[key] as Int? ?: def
            override fun long(key: String, def: Long) = values[key] as Long? ?: def
            override fun bool(key: String, def: Boolean) = values[key] as Boolean? ?: def
            override fun put(key: String, value: Any) { values[key] = value }
        }

        private class Task(val at: Long, val block: () -> Unit) { var live = true }

        val store = Memory()
        var allowed = true
        var time = 0L
        private val tasks = ArrayList<Task>()

        fun advance(ms: Long) {
            val end = time + ms
            while (true) {
                val next = tasks.filter { it.live && it.at <= end }.minByOrNull { it.at } ?: break
                tasks.remove(next)
                time = next.at
                next.block()
            }
            time = end
        }

        override fun schedule(delayMs: Long, block: () -> Unit): () -> Unit {
            val t = Task(time + delayMs, block)
            tasks += t
            return { t.live = false }
        }

        override fun background(block: () -> Unit) = block()
        override fun main(block: () -> Unit) = block()
        override fun play(sound: Sound) {}
        override fun haptic(tick: Boolean) {}
        override fun watchTilt(on: Boolean) {}
        override fun granted() = allowed
        override fun askPermission() {}
        override fun newImage(pixels: IntArray, width: Int, height: Int): Image = Picture(width, height)
        override fun formatDate(ms: Long) = "$ms"
        override fun setRatio(ratio: Float) {}
        override fun screenChanged() {}
    }

    private class Picture(override val width: Int, override val height: Int) : Image

    private class FakeLens : CameraCaps {
        var manual = true
        override val id = "0"
        override val front = false
        override val manualSensor get() = manual
        override val nsRange = 20_000L..1_000_000_000L
        override val isoRange = 50..3200
        override val aperture = 1.8f
        override val equivalent = 26
        override val hasAf = true
        override val hasContinuousAf = true
        override val afRegions = true
        override val manualFocus = true
        override val faces = true
        override val aeLock = true
        override val flash = true
        override val evStep = 1 / 3.0
        override val evRange = -9..9
        override val raw = true
        override val maxZoom = 8f
        override val aspects = Aspect.entries.toList()
        override val level = "TEST"
        override fun supports(wb: Wb) = true
        override fun supports(style: Style) = true
        override fun photoSize(q: Quality, aspect: Aspect) = Dim(4000, (4000 / aspect.ratio).toInt())
        override fun focusLabel(position: Float) = "$position"
    }

    /** Films an even grey scene, well exposed at 1/125 s and ISO 100. */
    private class FakeCamera(private val phone: Phone) : CameraDriver {
        val lens = FakeLens()
        val log = ArrayList<String>()
        var opened = 0
        var params = CamParams()
        private var live = false
        override var listener: CameraDriver.Listener? = null
        override var nextNumber: () -> Int = { 1 }

        override fun cameras() = listOf(lens)

        override fun open(caps: CameraCaps, photo: Dim, quality: Quality, params: CamParams): Boolean {
            opened++; live = true; this.params = params
            listener!!.onSessionReady()
            frame()
            return true
        }

        fun lose() { live = false; listener!!.onCameraLost("lost") }

        private fun ns() = if (params.autoExposure) 8_000_000L else params.previewNs
        private fun iso() = if (params.autoExposure) 100 else params.previewIso

        private fun frame() {
            if (!live) return
            listener!!.onFrame(FrameInfo(ns(), iso(), 1.8f, emptyList()))
            phone.schedule(100) { frame() }
        }

        override fun close() { live = false }
        override fun update(p: CamParams) { params = p }
        override fun halfPress() { log += "half"; listener!!.onAf(AfUi.OK) }
        override fun release() { log += "release" }
        override fun buffer(quality: Quality) = 10
        override fun followRotation() {}
        override fun isCurrent(frame: PreviewFrame) = true

        override fun fullPress(continuous: Boolean) {
            log += if (continuous) "burst" else "full"
            listener!!.onExposureStart()
            listener!!.onSaved(SavedPhoto("IMG_000${nextNumber()}.JPG") { Picture(it, it) })
            listener!!.onCaptureDone(true)
        }

        override fun grab(size: Int): PreviewFrame {
            val linear = (0.18 * ns() * iso() / 8e8).coerceAtMost(1.0)
            val v = (255 * (1.055 * linear.pow(1 / 2.4) - 0.055)).toInt().coerceIn(0, 255)
            val h = size * 3 / 4
            return PreviewFrame(IntArray(size * h) { Color.rgb(v, v, v) }, size, h, 0)
        }
    }

    private class Library : PhotoLibrary {
        private val photos = List(20) { Photo("$it", "IMG_$it.JPG", it * 1000L, 5_000_000, it % 2 == 0) }
        override fun list() = photos
        override fun decode(p: Photo, maxSide: Int): Image = Picture(maxSide, maxSide * 3 / 4)
        override fun info(p: Photo) = PhotoInfo("1/125", "F1.8", "100", "±0", "4.2 mm", 4000, 3000)
        override fun histogram(p: Photo) = IntArray(64) { it }
        override fun nextFree(last: Int) = last + 1
        override fun remaining(size: Dim, raw: Boolean) = 999
        override fun delete(p: Photo, done: (Boolean) -> Unit) = done(true)
        override fun share(p: Photo) {}
    }

    private var nullDepth = 0

    private inner class NullCanvas : Canvas {
        override fun save() { nullDepth++ }
        override fun restore() { nullDepth-- }
        override fun translate(dx: Float, dy: Float) {}
        override fun scale(sx: Float, sy: Float) {}
        override fun rotate(degrees: Float, cx: Float, cy: Float) {}
        override fun clip(l: Float, t: Float, r: Float, b: Float) {}
        override fun rect(l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int) {}
        override fun rect(l: Float, t: Float, r: Float, b: Float, radius: Float, gradient: Gradient) {}
        override fun frame(l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int, width: Float) {}
        override fun circle(cx: Float, cy: Float, radius: Float, color: Int) {}
        override fun circle(cx: Float, cy: Float, radius: Float, gradient: Gradient) {}
        override fun arc(l: Float, t: Float, r: Float, b: Float, start: Float, sweep: Float, color: Int, width: Float, butt: Boolean) {}
        override fun line(x1: Float, y1: Float, x2: Float, y2: Float, color: Int, width: Float) {}
        override fun fill(path: Path, color: Int) {}
        override fun stroke(path: Path, color: Int, width: Float) {}
        override fun text(s: String, x: Float, cy: Float, size: Float, color: Int, align: Align, face: Face, squeeze: Float, shadow: Boolean) =
            assertFalse('{' in s, "unfilled text: $s")
        override fun textWidth(s: String, size: Float, face: Face) = s.length * size * 0.5f
        override fun image(image: Image, l: Float, t: Float, r: Float, b: Float) {}
    }
}
