package com.phoneuse.overlay

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.*
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.*
import android.view.*
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.*
import com.phoneuse.app.AppGraph
import com.phoneuse.live.*
import com.phoneuse.service.PhoneUseAccessibilityService
import com.phoneuse.ui.avatar.AvatarBitmaps
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlin.math.*

/** A non-modal accessibility window. It never engages the task dock or captures background taps. */

/** Maps a finished run explicitly: failures and service loss show an error, cancellation clears the bubble. */
internal fun bubbleFinished(current: LiveState, text: String?, outcome: com.phoneuse.app.RunOutcome): LiveState {
    val answer = text?.takeIf(String::isNotBlank) ?: current.answer
    return when (outcome) {
        com.phoneuse.app.RunOutcome.FINISHED -> current.copy(phase = Phase.READY, answer = answer, micActive = false)
        com.phoneuse.app.RunOutcome.FAILED, com.phoneuse.app.RunOutcome.SERVICE_LOST ->
            current.copy(phase = Phase.ERROR, answer = answer, micActive = false)
        com.phoneuse.app.RunOutcome.CANCELLED -> LiveState()
    }
}

object LiveBubble {
    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val normal = MutableStateFlow(LiveState())
    private val device = MutableStateFlow(false)
    private var bound = false
    private var capture = 0
    private var bubble: BubbleWindow? = null
    private var last = LiveState()
    private var dismissed = false
    private var allow = false
    private var live = false
    private val revision = java.util.concurrent.atomic.AtomicLong()

    fun start() {
        device.value = false
        normal.value = LiveState(phase=Phase.THINK, serial=revision.incrementAndGet())
        main.launch {
            dismissed = false
            attach()
            if (!live) { last = normal.value; draw() }
        }
    }

    fun reset() { normal.update { it.copy(phase=Phase.THINK, answer="") } }
    /** Full wipe: the normal bubble forgets whatever it showed. */
    fun clearForWipe() { normal.value = LiveState() }
    fun delta(text:String) { normal.update { it.copy(phase=Phase.STREAM, answer=text) } }
    fun finish(text:String?, outcome:com.phoneuse.app.RunOutcome) {
        normal.update { bubbleFinished(it, text, outcome) }
    }
    fun deviceUse() { device.value = true }

    internal fun attach() {
        if (bound) return
        bound = true
        main.launch {
            val visibility = combine(AppGraph.uiVisible, Live.panelVisible, PhoneUseAccessibilityService.connected, Live.state.map { it.active }.distinctUntilChanged()) { app, panel, connected, voiceOn ->
                (!app || voiceOn) && !panel && connected
            }
            val safe = combine(visibility, device, AppGraph.runner.running) { visible, using, running ->
                visible && !(using && running)
            }
            // The stream clears at end-of-run. Explicit final events remain authoritative.
            combine(safe, normal, Live.state) { show, regular, voice -> Triple(show, regular, voice) }
                .conflate().collect { (show, regular, voice) ->
                    if (live != voice.active) {
                        dismissed = false
                        normal.value = LiveState()
                        if (!voice.active) {
                            bubble?.dispose()
                            bubble = null
                        }
                        live = voice.active
                    }
                    last = when {
                        live && voice.paused && regular.active && regular.answer.isNotBlank() ->
                            voice.copy(question = "", answer = regular.answer, serial = -regular.serial)
                        live -> voice
                        else -> normal.value
                    }
                    allow = show && last.active && last.phase != Phase.TRAIN
                    draw()
                    if (last.phase == Phase.STREAM) delay(36)
                }
        }
    }

    private fun draw() {
        val service = PhoneUseAccessibilityService.instance
        if (!allow || dismissed || service == null || bubble?.service?.let { it !== service } == true) {
            bubble?.dispose()
            bubble = null
        }
        if (service == null || !allow || dismissed) return
        val w = bubble ?: BubbleWindow(service, {
            dismissed = true
            normal.value = LiveState()
            draw()
        }).also { bubble = it }
        w.display(last, live, capture > 0)
    }

    internal fun detach(service: PhoneUseAccessibilityService) {
        if (bubble?.service === service) {
            bubble?.dispose()
            bubble = null
        }
    }

    /** This is called even for screen reads that happen before the task dock has engaged. */
    internal suspend fun <T> hiding(block: suspend () -> T): T {
        val changed = withContext(Dispatchers.Main.immediate + NonCancellable) {
            capture++
            bubble?.hideForCapture() == true
        }
        try {
            if (changed) delay(55)
            return block()
        } finally {
            withContext(Dispatchers.Main.immediate + NonCancellable) {
                capture--
                draw()
            }
        }
    }
}

@SuppressLint("SetTextI18n", "ClickableViewAccessibility")
private class BubbleWindow(val service: PhoneUseAccessibilityService, val close: () -> Unit) {
    private val wm = service.getSystemService(WindowManager::class.java)
    private val keyguard = service.getSystemService(KeyguardManager::class.java)
    private val power = service.getSystemService(PowerManager::class.java)
    private val prefs = LivePrefs(service)
    private val place = service.getSharedPreferences("live_bubble", Context.MODE_PRIVATE)
    private val density = service.resources.displayMetrics.density
    private fun dp(n: Int) = (n * density).roundToInt()
    private val handler = Handler(Looper.getMainLooper())
    private val params = WindowManager.LayoutParams(-2, -2, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_SECURE, PixelFormat.TRANSLUCENT).apply {
                gravity = Gravity.TOP or Gravity.LEFT
                softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                y = place.getInt("y", dp(125))
                title = "MDeskV1 · Live"
            }
    private val accent = Color.rgb(161, 219, 255)
    private val root = LinearLayout(service).apply { orientation=LinearLayout.VERTICAL }
    private val avatar = FrameLayout(service)
    private val avatarA = ImageView(service).apply { scaleType = ImageView.ScaleType.FIT_CENTER; alpha = 0f }
    private val avatarB = ImageView(service).apply { scaleType = ImageView.ScaleType.FIT_CENTER; alpha = 0f }
    private var avatarOnA = true
    private var shownReaction: AvatarReaction? = null
    private var avatarAnimator: AnimatorSet? = null
    private var avatarMotion: AvatarMotion? = null
    private val panel = LinearLayout(service).apply { orientation=LinearLayout.VERTICAL }
    private val top = LinearLayout(service).apply { gravity=Gravity.CENTER_VERTICAL }
    private val status = label(13, accent).apply { setTypeface(null, Typeface.BOLD) }
    private val meter = LevelBars(service)
    private val question = label(14, accent).apply { maxLines=3; setPadding(0,dp(6),0,dp(6)) }
    private val answer = label(prefs.size, Color.WHITE).apply { setLineSpacing(dp(2).toFloat(),1f) }
    private val scroll = object: ScrollView(service) {
        override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int) {
            val limit = min(dp(216), wm.currentWindowMetrics.bounds.height()/3)
            super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(limit, View.MeasureSpec.AT_MOST))
        }
    }
    private var expanded = true
    private var right = place.getBoolean("right",false)
    private var pinned = place.getBoolean("pin",false)
    private var displayed = LiveState()
    private var voice = false
    private var hidden = false
    private var attached = false
    private var disposed = false
    private var rendered = false
    private var dragging = false
    private var snapAnimator: ValueAnimator? = null
    private val fold = Runnable { if (!pinned && !dragging) expand(false) }
    private val pin = action(if (pinned) "Lepas" else "Pin") {
        pinned = !pinned
        place.edit().putBoolean("pin",pinned).apply()
        updatePin()
        scheduleFold()
    }
    private val foldButton = action("Kecil") { if (voice) expand(false) else close() }
    private val copy = action("Salin") {
        if (!keyguard.isKeyguardLocked && displayed.answer.isNotBlank()) {
            service.getSystemService(ClipboardManager::class.java)
                .setPrimaryClip(ClipData.newPlainText("MDeskV1",displayed.answer))
            if (Build.VERSION.SDK_INT < 33) Toast.makeText(service,"Disalin", Toast.LENGTH_SHORT).show()
        }
    }
    private val talk = action("Cakap") { Live.service?.talk() }
    private val pause = action("Jeda") {
        if (displayed.paused) {
            runCatching { service.startActivity(Intent(service, LiveActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        } else Live.service?.pause()
    }
    private val stop = action("Henti") { Live.service?.finishSession() }.apply { setTextColor(Color.rgb(255,179,174)) }
    private val liveButtons = LinearLayout(service)
    private val screen = object: BroadcastReceiver() {
        override fun onReceive(context:Context, intent:Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) { expand(false); remove() }
            else {
                if (intent.action == Intent.ACTION_CONFIGURATION_CHANGED) {
                    panel.layoutParams = panel.layoutParams.apply { width = panelWidth() }
                    position()
                }
                display(displayed,voice,hidden)
            }
        }
    }
    private fun label(sp:Int,color:Int) = TextView(service).apply { setTextColor(color); textSize=sp.toFloat() }
    private fun action(name:String, tap:()->Unit) = label(14,accent).apply {
        text=name
        gravity=Gravity.CENTER
        minHeight=dp(42)
        setTypeface(null,Typeface.BOLD)
        background=GradientDrawable().apply { cornerRadius=dp(14).toFloat(); setColor(0x225CA9FF) }
        setOnClickListener { if (!keyguard.isKeyguardLocked) { tap(); scheduleFold() } }
    }
    private fun row(view:LinearLayout, vararg buttons:TextView) {
        for (button in buttons) view.addView(button, LinearLayout.LayoutParams(0,-2,1f).apply { setMargins(dp(2),dp(4),dp(2),0) })
    }
    private fun updatePin() { pin.text=if (pinned) "Lepas" else "Pin" }

    init {
        avatar.contentDescription="MDeskV1 · MALZ · Ketuk untuk buka atau kecilkan, seret untuk alih"
        avatar.background=GradientDrawable(GradientDrawable.Orientation.TL_BR,intArrayOf(0xFF306496.toInt(),0xFF0F2444.toInt())).apply {
            shape=GradientDrawable.OVAL
            setStroke(dp(1),accent)
        }
        avatar.setOnClickListener { expand(!expanded) }
        avatar.addView(avatarA, FrameLayout.LayoutParams(-1, -1))
        avatar.addView(avatarB, FrameLayout.LayoutParams(-1, -1))
        drag()
        val alpha = prefs.opacity * 255 / 100
        panel.background=GradientDrawable(GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.argb(alpha,26,56,93),Color.argb(alpha,9,21,42))).apply {
                cornerRadius=dp(23).toFloat()
                setStroke(dp(1),Color.argb(120,155,218,255))
            }
        panel.setPadding(dp(12),dp(13),dp(12),dp(12))
        top.addView(status,LinearLayout.LayoutParams(0,-2,1f))
        top.addView(meter,dp(48),dp(24))
        panel.addView(top)
        panel.addView(question)
        scroll.addView(answer)
        scroll.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_DOWN) handler.removeCallbacks(fold)
            if (event.action == MotionEvent.ACTION_UP) scheduleFold()
            false
        }
        panel.addView(scroll)
        row(liveButtons, talk, pause, stop)
        panel.addView(liveButtons)
        val bottom=LinearLayout(service)
        row(bottom,copy,pin,foldButton)
        panel.addView(bottom)
        root.addView(avatar,dp(52),dp(52))
        root.addView(panel,panelWidth(),-2)
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> if (!dragging && snapAnimator == null) position() }
        service.registerReceiver(screen,IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_CONFIGURATION_CHANGED)
        })
    }

    private fun panelWidth() = min(dp(302), max(dp(180),wm.currentWindowMetrics.bounds.width()-dp(24)))

    private fun position() {
        val metrics=wm.currentWindowMetrics
        val insets=metrics.windowInsets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
        val w=metrics.bounds.width()-insets.left-insets.right
        val h=metrics.bounds.height()-insets.top-insets.bottom
        val width=if (expanded) panelWidth() else dp(52)
        val x=if(right) max(0,w-width-dp(6)) else dp(6)
        val y=params.y.coerceIn(0,max(0,h-root.height-dp(6)))
        val changed=x!=params.x || y!=params.y
        params.x=x
        params.y=y
        root.gravity=if(right) Gravity.RIGHT else Gravity.LEFT
        if (changed && attached) runCatching { wm.updateViewLayout(root,params) }
    }

    private fun cancelSnap() {
        val anim = snapAnimator ?: return
        snapAnimator = null
        anim.removeAllUpdateListeners()
        anim.removeAllListeners()
        anim.cancel()
    }

    /** Magnetic edge snap with a small spring overshoot after the bubble is released. */
    private fun snapTo(targetRight: Boolean) {
        cancelSnap()
        root.gravity = if (targetRight) Gravity.RIGHT else Gravity.LEFT
        if (prefs.reduced || !attached) { position(); return }
        val metrics = wm.currentWindowMetrics
        val insets = metrics.windowInsets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
        val w = metrics.bounds.width() - insets.left - insets.right
        val h = metrics.bounds.height() - insets.top - insets.bottom
        val width = if (expanded) panelWidth() else dp(52)
        val leftMax = max(0, w - width)
        val targetX = if (targetRight) max(0, leftMax - dp(6)) else min(leftMax, dp(6))
        val targetY = params.y.coerceIn(0, max(0, h - root.height - dp(6)))
        val fromX = params.x
        val fromY = params.y
        if (fromX == targetX && fromY == targetY) { position(); return }
        val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 300
            interpolator = OvershootInterpolator(1.05f)
        }
        anim.addUpdateListener { v ->
            val t = v.animatedValue as Float
            params.x = (fromX + (targetX - fromX) * t).roundToInt().coerceIn(0, leftMax)
            params.y = (fromY + (targetY - fromY) * t).roundToInt().coerceIn(0, max(0, h - root.height))
            if (attached) runCatching { wm.updateViewLayout(root, params) }
        }
        anim.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (snapAnimator === animation) {
                    snapAnimator = null
                    position()
                }
            }
        })
        snapAnimator = anim
        anim.start()
    }

    private fun drag() {
        var x=0f; var y=0f; var left=0; var start=0
        avatar.setOnTouchListener { v,e ->
            when(e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    handler.removeCallbacks(fold)
                    cancelSnap()
                    x=e.rawX; y=e.rawY; left=params.x; start=params.y; dragging=false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx=e.rawX-x; val dy=e.rawY-y
                    if (dragging || hypot(dx,dy)>dp(7)) {
                        dragging=true
                        params.x=left+dx.toInt()
                        params.y=start+dy.toInt()
                        if (attached) runCatching { wm.updateViewLayout(root,params) }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        dragging=false
                        right=e.rawX > wm.currentWindowMetrics.bounds.width()/2f
                        place.edit().putBoolean("right",right).putInt("y",params.y).apply()
                        snapTo(right)
                    } else if (e.actionMasked==MotionEvent.ACTION_UP) v.performClick()
                    scheduleFold()
                }
            }
            true
        }
    }

    private fun expand(show:Boolean) {
        val change=expanded!=show
        if (change) cancelSnap()
        expanded=show
        if (change) panel.animate().cancel()
        if (change && !show && attached && !prefs.reduced) {
            panel.animate().scaleX(.94f).scaleY(.9f).alpha(0f).setDuration(125)
                .setInterpolator(android.view.animation.AccelerateInterpolator()).withEndAction {
                    if (!expanded) { panel.visibility=View.GONE; position() }
                }.start()
            scheduleFold()
            return
        }
        panel.visibility=if(show) View.VISIBLE else View.GONE
        position()
        if (change && show && !prefs.reduced) {
            panel.pivotX=if(right) panelWidth().toFloat() else 0f
            panel.pivotY=0f
            panel.scaleX=.92f; panel.scaleY=.87f; panel.alpha=.45f
            panel.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(245).setInterpolator(OvershootInterpolator(1.1f)).start()
        }
        if (show && prefs.reduced) {
            panel.scaleX=1f; panel.scaleY=1f; panel.alpha=1f
        }
        scheduleFold()
    }
    private fun scheduleFold() {
        handler.removeCallbacks(fold)
        if (!disposed && expanded && !pinned && prefs.collapse>0 && !displayed.responds)
            handler.postDelayed(fold,prefs.collapse*1000L)
    }

    private fun applyAvatar(reaction: AvatarReaction) {
        if (shownReaction != reaction) {
            val incoming = if (avatarOnA) avatarA else avatarB
            val outgoing = if (avatarOnA) avatarB else avatarA
            val first = shownReaction == null
            shownReaction = reaction
            avatarOnA = !avatarOnA
            if (!first && !prefs.reduced) {
                incoming.alpha = 0f
                incoming.setImageBitmap(AvatarBitmaps.load(service, reaction))
                incoming.bringToFront()
                incoming.animate().cancel()
                outgoing.animate().cancel()
                incoming.animate().alpha(1f).setDuration(200)
                    .setInterpolator(AccelerateDecelerateInterpolator()).start()
                outgoing.animate().alpha(0f).setDuration(200)
                    .setInterpolator(AccelerateDecelerateInterpolator()).start()
            } else {
                incoming.animate().cancel()
                outgoing.animate().cancel()
                incoming.setImageBitmap(AvatarBitmaps.load(service, reaction))
                incoming.bringToFront()
                incoming.alpha = 1f
                outgoing.alpha = 0f
            }
        }
        startAvatarMotion(reaction.motion)
    }

    private fun startAvatarMotion(motion: AvatarMotion) {
        if (avatarMotion == motion && avatarAnimator?.isRunning == true) return
        avatarMotion = motion
        avatarAnimator?.cancel()
        avatarAnimator = null
        avatar.scaleX = 1f
        avatar.scaleY = 1f
        avatar.translationX = 0f
        avatar.translationY = 0f
        avatar.rotation = 0f
        if (prefs.reduced) return
        val breathX = ObjectAnimator.ofFloat(avatar, View.SCALE_X, 1f, 1.024f).apply {
            duration = 1700; repeatCount = ValueAnimator.INFINITE; repeatMode = ValueAnimator.REVERSE
        }
        val breathY = ObjectAnimator.ofFloat(avatar, View.SCALE_Y, 1f, 1.024f).apply {
            duration = 1700; repeatCount = ValueAnimator.INFINITE; repeatMode = ValueAnimator.REVERSE
        }
        val float = if (motion == AvatarMotion.HAPPY) {
            ObjectAnimator.ofFloat(avatar, View.TRANSLATION_Y, 0f, -dp(4).toFloat()).apply {
                duration = 600; repeatCount = ValueAnimator.INFINITE; repeatMode = ValueAnimator.REVERSE
            }
        } else {
            ObjectAnimator.ofFloat(avatar, View.TRANSLATION_Y, -dp(2).toFloat(), dp(2).toFloat()).apply {
                duration = 2600; repeatCount = ValueAnimator.INFINITE; repeatMode = ValueAnimator.REVERSE
            }
        }
        val animations = mutableListOf<Animator>(breathX, breathY, float)
        if (motion == AvatarMotion.THINKING) {
            animations += ObjectAnimator.ofFloat(avatar, View.ROTATION, -3.5f, 3.5f).apply {
                duration = 1500; repeatCount = ValueAnimator.INFINITE; repeatMode = ValueAnimator.REVERSE
            }
        }
        if (motion == AvatarMotion.ERROR) {
            animations += ObjectAnimator.ofFloat(avatar, View.TRANSLATION_X, -dp(2).toFloat(), dp(2).toFloat()).apply {
                duration = 95; repeatCount = ValueAnimator.INFINITE; repeatMode = ValueAnimator.REVERSE
            }
        }
        for (animator in animations) {
            (animator as ObjectAnimator).interpolator = AccelerateDecelerateInterpolator()
        }
        val set = AnimatorSet().apply { playTogether(*animations.toTypedArray()) }
        set.start()
        avatarAnimator = set
    }

    private fun stopAvatarMotion() {
        avatarAnimator?.cancel()
        avatarAnimator = null
        avatarMotion = null
        avatar.animate().cancel()
        avatarA.animate().cancel()
        avatarB.animate().cancel()
        if (shownReaction != null) {
            val active = if (avatarOnA) avatarB else avatarA
            val other = if (avatarOnA) avatarA else avatarB
            active.alpha = 1f
            other.alpha = 0f
        }
        avatar.scaleX = 1f
        avatar.scaleY = 1f
        avatar.translationX = 0f
        avatar.translationY = 0f
        avatar.rotation = 0f
    }
    fun display(s:LiveState,isVoice:Boolean,hide:Boolean) {
        if (disposed) return
        val old=displayed
        displayed=s
        hidden=hide
        voice=isVoice
        if (hide || !power.isInteractive || keyguard.isKeyguardLocked || s.phase==Phase.LOCKED) { remove(); return }
        if (!attached) {
            panel.layoutParams.width=panelWidth()
            position()
            attached=runCatching { wm.addView(root,params) }.isSuccess
            if (!attached) return
        }
        if (rendered && old.copy(level=s.level)==s && answer.text.toString()==s.answer) {
            meter.sample(s.level)
            return
        }
        val title=s.note.ifBlank { s.phase.label }
        val micActive=isVoice && s.micShown
        status.text=(if (micActive) "● " else "") + "MDeskV1  ·  $title"
        rendered=true
        meter.visibility=if (micActive) View.VISIBLE else View.GONE
        meter.sample(s.level)
        foldButton.text=if (isVoice) "Kecil" else "Tutup"
        liveButtons.visibility=if (isVoice) View.VISIBLE else View.GONE
        talk.text=if (s.phase == Phase.SPEAK) "Celah" else if (s.responds) "Batal" else "Cakap"
        talk.isEnabled=!s.paused
        talk.alpha=if (s.paused) .42f else 1f
        pause.text=if (s.paused) "Buka" else "Jeda"
        copy.isEnabled=s.answer.isNotBlank()
        copy.alpha=if(copy.isEnabled) 1f else .45f
        question.visibility=if(s.question.isBlank()) View.GONE else View.VISIBLE
        if (question.text.toString()!=s.question) question.text=s.question
        if (s.answer!=old.answer || answer.text.toString()!=s.answer) {
            val follow=scroll.scrollY+scroll.height>=answer.height-dp(32) || old.answer.isEmpty()
            answer.text=s.answer
            if (follow) scroll.post { if (attached) scroll.fullScroll(View.FOCUS_DOWN) }
        }
        scroll.visibility=if (s.answer.isBlank()) View.GONE else View.VISIBLE
        applyAvatar(reactionForLive(s))
        if (s.serial!=old.serial || s.phase==Phase.ERROR && old.phase!=Phase.ERROR) expand(true)
        if (s.phase!=old.phase || s.answer!=old.answer) scheduleFold()
    }
    private fun remove() {
        cancelSnap()
        stopAvatarMotion()
        panel.animate().cancel()
        panel.visibility=if (expanded) View.VISIBLE else View.GONE
        panel.scaleX=1f; panel.scaleY=1f; panel.alpha=1f
        if (attached) runCatching { wm.removeViewImmediate(root) }
        attached=false
        rendered=false
    }
    fun hideForCapture():Boolean {
        val was=attached
        hidden=true
        remove()
        return was
    }
    fun dispose() {
        disposed=true
        cancelSnap()
        handler.removeCallbacksAndMessages(null)
        runCatching { service.unregisterReceiver(screen) }
        remove()
    }
}

private class LevelBars(context:Context):View(context) {
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=Color.rgb(118,210,255); strokeCap=Paint.Cap.ROUND }
    private val bars=FloatArray(9)
    fun sample(level:Float) {
        bars.copyInto(bars,0,1,bars.size)
        bars[bars.lastIndex]=level
        if (isShown) postInvalidateOnAnimation()
    }
    override fun onDraw(canvas:Canvas) {
        val step=width.toFloat()/bars.size
        paint.strokeWidth=step*.54f
        bars.forEachIndexed { i,v ->
            val h=(.05f+.38f*v)*height
            val x=(i+.5f)*step
            canvas.drawLine(x,height*.5f-h,x,height*.5f+h,paint)
        }
    }
}
