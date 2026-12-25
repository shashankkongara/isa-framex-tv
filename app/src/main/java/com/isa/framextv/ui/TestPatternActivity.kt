package com.isa.framextv.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.KeyEvent
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.isa.framextv.R
import com.isa.framextv.core.Presets
import com.isa.framextv.service.FrameXStatus
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * A stand-in for a film, to try the zoom without a streaming app and to test the whole app.
 *
 * To the rest of the system it looks like a real player: a video surface, a media session with a
 * title that says "playing" or "paused", and sound going out while it plays. The picture is a test
 * card with pure black bars: a one-pixel white edge, a coloured square in each corner, a centre
 * cross, a circle, the shape as text, a frame counter and a ball that moves while the film plays.
 *
 * Launch extras, all optional. Every launch describes the film in full: an extra that is left out
 * takes its default again, also when the film is already running.
 * - [EXTRA_ASPECT] (float, default 2.39): picture width divided by height. Text such as "16:9"
 *   is understood too.
 * - [EXTRA_LAYOUT] (string): [LAYOUT_BAKED] (default) fills the screen with the video and draws
 *   the bars into it; [LAYOUT_VIEW] gives the video view the picture's shape and leaves the rest
 *   of the screen black.
 * - [EXTRA_SECURE] (boolean, default false): hide the video from screenshots, like protected video.
 * - [EXTRA_TITLE] (string, default "FrameX test film").
 * - [EXTRA_SESSION] (boolean, default true): publish a media session. False: none at all.
 * - [EXTRA_SOUND] (boolean, default true): play silence while the film plays.
 * - [EXTRA_PLAYING] (boolean, default true): start playing. False: start paused.
 * - [EXTRA_SUBS] (boolean, default false): show a sample subtitle line low in the frame.
 *
 * Remote: OK, Enter, Space and the play/pause key play or pause. Left and right step through the
 * preset shapes. Up and down swap the two layouts. Any button shows a small card with the title
 * and state for a few seconds. Back leaves.
 *
 * The film only runs while this screen is in front; behind another screen it pauses itself, as
 * players do.
 */
class TestPatternActivity : Activity() {

    private val main = Handler(Looper.getMainLooper())
    private val hideCard = Runnable { stage?.card?.visibility = View.GONE }

    /**
     * Runs one turn of the main thread after [onPause]. Android also pauses this screen for an
     * instant just to hand it a new launch, and resumes it within the same turn. That must not
     * make the film stop, or tell the system that it paused. By the time this runs without
     * [onResume] having taken it back, the pause is a real one.
     */
    private val leaveFront = Runnable {
        safely("step back") {
            inFront = false
            main.removeCallbacks(hideCard)
            hideCard.run()
            sync()
        }
        tellService(filmInFront = false)
    }

    /** What the last launch and the remote asked for. */
    private var options = TestPatternOptions()

    /** Where the film is. Runs only while [options] say "playing" and this screen is in front. */
    private var clock = TestPatternClock()

    /** This screen is the one the viewer is looking at. See [leaveFront] for when that ends. */
    private var inFront = false

    private var stage: TestPatternStage? = null
    private var video: SurfaceView? = null
    private var videoSecure = false
    private var renderer: TestPatternRenderer? = null
    private var session: TestPatternSession? = null
    private var sound: TestPatternSound? = null

    /** Builds the screen and starts the film as the launch (or the state saved earlier) describes it. */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

            // A screen that Android rebuilds carries on from what it showed, not from its launch.
            options = readOptions(savedInstanceState ?: intent?.extras)
            clock = TestPatternClock(frame = max(0L, savedInstanceState?.getLong(STATE_FRAME) ?: 0L))

            val stage = TestPatternStage(this)
            stage.onResize = { safely("fit a new screen size") { sync() } }
            setContentView(stage)
            hideSystemBars()

            this.stage = stage
            renderer = TestPatternRenderer(getString(R.string.testbed_frame))
            sound = TestPatternSound()
            sync()
        } catch (e: Exception) {
            Log.e(TEST_PATTERN_TAG, "Test film: could not start", e)
            finish()
        }
    }

    /** A launch while the film is already on screen: take the new values. */
    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        safely("take a new launch") {
            setIntent(intent)
            options = readOptions(intent?.extras)
            sync()
        }
    }

    /** In front: the film may run. */
    override fun onResume() {
        super.onResume()
        safely("come to the front") {
            main.removeCallbacks(leaveFront)
            inFront = true
            sync()
        }
        // After the film has its media session, so that the zoom service finds it when it looks.
        tellService(filmInFront = true)
    }

    /**
     * No longer in front: the film pauses itself, and with it the drawing, the sound and what the
     * media session says. It does so a moment later, for the reason given at [leaveFront].
     */
    override fun onPause() {
        main.post(leaveFront)
        super.onPause()
    }

    /**
     * Notes whether the film is in front and has the zoom service look again when that changed:
     * it cannot see the difference between this screen and the app's pages by itself.
     */
    private fun tellService(filmInFront: Boolean) {
        if (OwnScreens.filmInFront == filmInFront) return
        OwnScreens.filmInFront = filmInFront
        safely("tell the zoom service what is in front") { FrameXStatus.handle?.refresh() }
    }

    /** Keeps the film's settings and place, so a rebuilt screen carries on where this one was. */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        safely("save its state") {
            val o = options
            outState.putFloat(EXTRA_ASPECT, o.aspect)
            outState.putString(EXTRA_LAYOUT, o.layout.key)
            outState.putBoolean(EXTRA_SECURE, o.secure)
            outState.putString(EXTRA_TITLE, o.title)
            outState.putBoolean(EXTRA_SESSION, o.session)
            outState.putBoolean(EXTRA_SOUND, o.sound)
            outState.putBoolean(EXTRA_PLAYING, o.playing)
            outState.putBoolean(EXTRA_SUBS, o.subs)
            outState.putLong(STATE_FRAME, clock.frameAt(SystemClock.uptimeMillis()))
        }
    }

    /** Ends the drawing thread, the sound and the media session. */
    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        // Only when leaveFront did not get its turn: by now another test film may be the one in front.
        if (inFront) tellService(filmInFront = false)
        inFront = false
        // Cleared first, so a late call finds nothing left to do.
        val oldRenderer = renderer
        val oldSession = session
        val oldSound = sound
        renderer = null
        session = null
        sound = null
        stage = null
        video = null
        safely("stop drawing") { oldRenderer?.release() }
        safely("close its media session") { oldSession?.release() }
        safely("stop its sound") { oldSound?.release() }
        super.onDestroy()
    }

    /** Android shows its bars again whenever it likes; hide them each time this screen gets focus. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) safely("hide the system bars") { hideSystemBars() }
    }

    /**
     * The remote. Every button comes through here first, because nothing on this screen takes
     * focus. Buttons that are not the film's go on to Android, so Back and the volume still work.
     */
    override fun dispatchKeyEvent(event: KeyEvent?): Boolean {
        if (event == null) return false
        var ours = false
        safely("handle a button") { ours = onButton(event) }
        return ours || super.dispatchKeyEvent(event)
    }

    /** Returns true when the button is one of the film's and must not go any further. */
    private fun onButton(event: KeyEvent): Boolean {
        val key = TestPatternKey.of(event.keyCode)
        if (key == TestPatternKey.LEAVE) return false
        if (event.action == KeyEvent.ACTION_DOWN) {
            // A held button repeats; only the first press counts.
            if (event.repeatCount == 0 && key != TestPatternKey.OTHER) {
                val o = options
                options = when (key) {
                    TestPatternKey.TOGGLE -> o.copy(playing = !o.playing)
                    TestPatternKey.PLAY -> o.copy(playing = true)
                    TestPatternKey.PAUSE -> o.copy(playing = false)
                    TestPatternKey.WIDER -> o.copy(aspect = TestPatternGeometry.step(o.aspect, wider = true))
                    TestPatternKey.NARROWER -> o.copy(aspect = TestPatternGeometry.step(o.aspect, wider = false))
                    TestPatternKey.LAYOUT -> o.copy(layout = o.layout.other())
                    TestPatternKey.LEAVE, TestPatternKey.OTHER -> o
                }
                sync()
            }
            showCard()
        }
        return key != TestPatternKey.OTHER
    }

    /**
     * Makes everything match [options] and whether this screen is in front: the film's clock, the
     * video view, the picture, the media session and the sound. It only touches what differs, so
     * it is called after every change, however small.
     */
    private fun sync() {
        val stage = stage ?: return
        val renderer = renderer ?: return
        val o = options
        val now = SystemClock.uptimeMillis()
        val running = o.playing && inFront
        clock = if (running) clock.started(now) else clock.stopped(now)

        showVideo(stage, renderer, o.secure)
        stage.arrange(o.aspect, o.layout, o.subs)
        renderer.show(TestPatternRenderer.Scene(o.aspect, stage.width, stage.height, clock))
        syncSession(o, running, now)
        sound?.setPlaying(o.sound && running)
        if (stage.card.visibility == View.VISIBLE) fillCard(stage.card)
    }

    private fun showVideo(stage: TestPatternStage, renderer: TestPatternRenderer, secure: Boolean) {
        if (video != null && videoSecure == secure) return
        // Android reads the "secure" mark when it makes the view's surface, so a change needs a new view.
        renderer.detach()
        val view = SurfaceView(this)
        view.setSecure(secure)
        // Opaque, eight bits a colour: the bars come out exactly black and nothing shows through.
        view.holder.setFormat(PixelFormat.RGBX_8888)
        renderer.attach(view.holder)
        stage.setVideo(view)
        video = view
        videoSecure = secure
    }

    private fun syncSession(o: TestPatternOptions, running: Boolean, now: Long) {
        try {
            if (!o.session) {
                val old = session
                session = null
                old?.release()
                return
            }
            // First made when the film is in front, so it never starts out as "paused" for a moment.
            val current = session ?: if (inFront) {
                // The app's own context: a session has no use for this screen and must not hold on to it.
                TestPatternSession(applicationContext, main) { play -> setPlaying(play) }.also { session = it }
            } else {
                return
            }
            current.show(o.title, running, clock.positionAt(now))
        } catch (e: RuntimeException) {
            // The film still plays; the system just is not told about it.
            Log.w(TEST_PATTERN_TAG, "Test film: trouble with the media session", e)
        }
    }

    /** Something outside (another app, a voice command) asked through the media session. */
    private fun setPlaying(playing: Boolean) {
        if (options.playing == playing) return
        options = options.copy(playing = playing)
        sync()
    }

    private fun showCard() {
        val card = stage?.card ?: return
        fillCard(card)
        card.visibility = View.VISIBLE
        main.removeCallbacks(hideCard)
        main.postDelayed(hideCard, CARD_MS)
    }

    private fun fillCard(card: TestPatternCard) {
        val o = options
        val layout = getString(
            if (o.layout == TestPatternLayout.BAKED) R.string.testbed_layout_baked else R.string.testbed_layout_view,
        )
        card.show(
            title = o.title,
            state = getString(if (clock.playing) R.string.testbed_playing else R.string.testbed_paused),
            detail = getString(R.string.testbed_detail, Presets.label(o.aspect), layout),
            note = if (o.secure) getString(R.string.testbed_protected) else null,
        )
    }

    // The untyped getter is on its way out, but the typed ones cannot tell "sent as another type"
    // from "not sent", and command lines get the types wrong all the time.
    @Suppress("DEPRECATION")
    private fun readOptions(from: Bundle?): TestPatternOptions {
        val fallbackTitle = getString(R.string.testbed_default_title)
        return try {
            TestPatternOptions.from(fallbackTitle) { name -> from?.get(name) }
        } catch (e: RuntimeException) {
            // Any app may launch this screen, with extras this app cannot even unpack.
            Log.w(TEST_PATTERN_TAG, "Test film: could not read the launch extras, using the defaults", e)
            TestPatternOptions.from(fallbackTitle) { null }
        }
    }

    private fun hideSystemBars() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Lay the film out over the whole screen, also where the bars were. Android only does
            // this by itself for apps built for Android 15 or newer; this one is built for 14.
            @Suppress("DEPRECATION")
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let {
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                it.hide(WindowInsets.Type.systemBars())
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                )
        }
    }

    /** Android calls into this screen from its own code; a fault here must not take the app down. */
    private inline fun safely(what: String, block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            Log.e(TEST_PATTERN_TAG, "Test film: could not $what", e)
        }
    }

    /** The names of the launch extras and the values [EXTRA_LAYOUT] takes. */
    companion object {
        /** Float extra: picture width divided by height. Default 2.39. Text such as "16:9" works too. */
        const val EXTRA_ASPECT = "aspect"

        /** String extra: [LAYOUT_BAKED] (default) or [LAYOUT_VIEW]. */
        const val EXTRA_LAYOUT = "layout"

        /** Boolean extra: hide the video from screenshots, like protected video. Default false. */
        const val EXTRA_SECURE = "secure"

        /** String extra: the film's title. Default "FrameX test film". */
        const val EXTRA_TITLE = "title"

        /** Boolean extra: publish a media session. Default true. */
        const val EXTRA_SESSION = "session"

        /** Boolean extra: play silence while the film plays, so the system sees sound. Default true. */
        const val EXTRA_SOUND = "sound"

        /** Boolean extra: start playing (true, the default) or paused. */
        const val EXTRA_PLAYING = "playing"

        /** Boolean extra: show a sample subtitle line. Default false. */
        const val EXTRA_SUBS = "subs"

        /** [EXTRA_LAYOUT] value: the video fills the screen and the bars are part of its picture. */
        const val LAYOUT_BAKED = "baked"

        /** [EXTRA_LAYOUT] value: the video view has the picture's shape, with black screen around it. */
        const val LAYOUT_VIEW = "view"

        private const val STATE_FRAME = "frame"

        /** How long the card with the title stays after a button press. */
        private const val CARD_MS = 3_000L
    }
}

/**
 * The film's screen: black, with the video view where the layout puts it, the subtitle line low
 * in the frame and the title card in the top left corner.
 *
 * It places its three children itself, in whole pixels worked out by [TestPatternGeometry], so the
 * picture lands on exactly the same pixels whether the bars are drawn into the video or left
 * around it.
 */
private class TestPatternStage(context: Context) : ViewGroup(context) {

    /** The card with the title, shown for a few seconds after a button press. */
    val card = TestPatternCard(context)

    /** Called whenever the screen area this view fills gets another size. */
    var onResize: (() -> Unit)? = null

    private val subtitle = TestPatternSubtitle(context)
    private var video: View? = null
    private var aspect = TestPatternOptions.DEFAULT_ASPECT
    private var bars = TestPatternLayout.BAKED

    init {
        setBackgroundColor(Color.BLACK)
        subtitle.visibility = GONE
        card.visibility = GONE
        addView(subtitle)
        addView(card)
    }

    /** Puts [view] in as the video, under everything else, in place of the one before. */
    fun setVideo(view: View) {
        video?.let { removeView(it) }
        video = view
        addView(view, 0)
    }

    /** Sets the picture's shape, where the bars come from and whether the subtitle line shows. */
    fun arrange(aspect: Float, bars: TestPatternLayout, subtitles: Boolean) {
        subtitle.visibility = if (subtitles) VISIBLE else GONE
        if (aspect == this.aspect && bars == this.bars) return
        this.aspect = aspect
        this.bars = bars
        requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = getDefaultSize(0, widthMeasureSpec)
        val height = getDefaultSize(0, heightMeasureSpec)
        setMeasuredDimension(width, height)

        val videoBox = TestPatternGeometry.video(width, height, aspect, bars)
        video?.measure(exactly(videoBox.width), exactly(videoBox.height))
        val subtitleBox = TestPatternGeometry.subtitle(width, height)
        subtitle.measure(exactly(subtitleBox.width), exactly(subtitleBox.height))
        card.measure(atMost((width * CARD_MAX_WIDTH).roundToInt()), atMost(height / 2))
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val width = right - left
        val height = bottom - top
        val videoBox = TestPatternGeometry.video(width, height, aspect, bars)
        video?.layout(videoBox.left, videoBox.top, videoBox.right, videoBox.bottom)
        val subtitleBox = TestPatternGeometry.subtitle(width, height)
        subtitle.layout(subtitleBox.left, subtitleBox.top, subtitleBox.right, subtitleBox.bottom)
        // Inside the part of the picture every television shows.
        val cardLeft = (width * SAFE_MARGIN).roundToInt()
        val cardTop = (height * SAFE_MARGIN).roundToInt()
        card.layout(cardLeft, cardTop, cardLeft + card.measuredWidth, cardTop + card.measuredHeight)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        onResize?.invoke()
    }

    private fun exactly(size: Int) = MeasureSpec.makeMeasureSpec(max(0, size), MeasureSpec.EXACTLY)

    private fun atMost(size: Int) = MeasureSpec.makeMeasureSpec(max(0, size), MeasureSpec.AT_MOST)

    private companion object {
        const val SAFE_MARGIN = 0.05f
        const val CARD_MAX_WIDTH = 0.45f
    }
}

/**
 * One line of subtitle text, drawn by an ordinary view on top of the video, which is how
 * streaming apps show theirs. The letters scale with the view, so the line looks the same on any
 * screen.
 */
private class TestPatternSubtitle(context: Context) : View(context) {

    private val text = context.getString(R.string.testbed_subtitle)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        paint.textSize = h * TEXT_HEIGHT
        // A dark edge keeps the line readable where it lies over the picture.
        paint.setShadowLayer(h * SHADOW, 0f, 0f, Color.BLACK)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val baseline = (height - paint.ascent() - paint.descent()) / 2f
        canvas.drawText(text, width / 2f, baseline, paint)
    }

    private companion object {
        const val TEXT_HEIGHT = 0.72f
        const val SHADOW = 0.08f
    }
}

/**
 * The small card a player shows when a button is pressed: the film's title, whether it is playing,
 * and what cannot be seen from the picture alone (where the bars come from, whether the video is
 * protected). An ordinary view over the video; it never takes focus.
 */
private class TestPatternCard(context: Context) : LinearLayout(context) {

    private val title = line(TITLE_SP, Color.WHITE, Typeface.DEFAULT_BOLD, 1)
    private val state = line(STATE_SP, Color.WHITE, Typeface.DEFAULT, 1)
    private val detail = line(SMALL_SP, SOFT_WHITE, Typeface.DEFAULT, 2)
    private val note = line(SMALL_SP, SOFT_WHITE, Typeface.DEFAULT, 2)

    init {
        orientation = VERTICAL
        val sideways = dp(SIDE_PADDING_DP)
        val upright = dp(TOP_PADDING_DP)
        setPadding(sideways, upright, sideways, upright)
        background = GradientDrawable().apply {
            setColor(BACKING)
            cornerRadius = dp(CORNER_DP).toFloat()
        }
    }

    /** Fills in the card. [note] is an extra line, left out when null. */
    fun show(title: String, state: String, detail: String, note: String?) {
        this.title.text = title
        this.state.text = state
        this.detail.text = detail
        this.note.text = note
        this.note.visibility = if (note == null) GONE else VISIBLE
    }

    private fun line(sizeSp: Float, color: Int, face: Typeface, lines: Int): TextView {
        val view = TextView(context)
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        view.setTextColor(color)
        view.typeface = face
        view.maxLines = lines
        view.ellipsize = TextUtils.TruncateAt.END
        addView(view, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        return view
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    private companion object {
        const val TITLE_SP = 18f
        const val STATE_SP = 16f
        const val SMALL_SP = 13f
        const val SIDE_PADDING_DP = 16
        const val TOP_PADDING_DP = 12
        const val CORNER_DP = 8
        const val BACKING = 0xD9000000.toInt()
        const val SOFT_WHITE = 0xFFD0D0D0.toInt()
    }
}
