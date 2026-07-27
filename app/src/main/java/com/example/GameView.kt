package com.example

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * GameView is a high-performance Canvas-based SurfaceView game engine for Sanjoy Catch.
 *
 * Gameplay Mechanics:
 * - Player controls character "Sanjoy" horizontally via touch drag or bottom Left/Right buttons.
 * - Falling items:
 *   1. Cigarette (+10 points, combo multiplier, particle smoke effect)
 *   2. Apple (-1 Life, healthy food, splash effect)
 *   3. Banana (-1 Life, healthy food, slip effect)
 * - Game features: High score persistence, sound toggles, combo streaks, difficulty scaling,
 *   floating text indicators, dynamic particles, and rich vector visual effects.
 */
class GameView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : SurfaceView(context, attrs), SurfaceHolder.Callback, Runnable {

    enum class GameState { MENU, PLAYING, PAUSED, GAME_OVER }
    enum class ItemType(val scoreValue: Int, val isGood: Boolean) {
        CIGARETTE(10, true),
        APPLE(-1, false),
        BANANA(-1, false)
    }

    data class FallingItem(
        var x: Float,
        var y: Float,
        var speed: Float,
        var rotation: Float,
        var rotSpeed: Float,
        val type: ItemType,
        val radius: Float
    )

    data class Particle(
        var x: Float,
        var y: Float,
        var vx: Float,
        var vy: Float,
        var alpha: Float,
        val color: Int,
        var size: Float,
        val maxLife: Float,
        var currentLife: Float = 0f
    )

    data class FloatingText(
        var x: Float,
        var y: Float,
        val text: String,
        val color: Int,
        var alpha: Float = 1f,
        var vy: Float = -4f
    )

    data class Star(
        val x: Float,
        val y: Float,
        val radius: Float,
        var alpha: Float,
        val blinkSpeed: Float
    )

    // Game loop thread
    private var gameThread: Thread? = null
    @Volatile
    private var isRunning = false
    private val surfaceHolder: SurfaceHolder = holder

    // Screen dimensions
    private var screenWidth = 1080f
    private var screenHeight = 1920f

    // Game State
    var gameState = GameState.MENU
        private set
    private var score = 0
    private var highScore = 0
    private var lives = 3
    private val maxLives = 3
    private var combo = 0
    private var cigarettesCaught = 0
    private var applesDodged = 0
    private var bananasDodged = 0

    // Sound and Haptics
    private var soundEnabled = true
    private var toneGenerator: ToneGenerator? = null
    private val prefs: SharedPreferences =
        context.getSharedPreferences("sanjoy_game_prefs", Context.MODE_PRIVATE)

    // Sanjoy Character
    private var sanjoyBitmap: Bitmap? = null
    private var sanjoyX = 540f
    private var sanjoyY = 1600f
    private var sanjoyTargetX = 540f
    private var sanjoyWidth = 160f
    private var sanjoyHeight = 180f
    private var sanjoyCatchWidth = 190f
    private var catchSquishFactor = 1f

    // Controls
    private var isLeftPressed = false
    private var isRightPressed = false

    // Entities & Effects
    private val fallingItems = mutableListOf<FallingItem>()
    private val particles = mutableListOf<Particle>()
    private val floatingTexts = mutableListOf<FloatingText>()
    private val stars = mutableListOf<Star>()

    // Timing & Spawning
    private var lastSpawnTime = 0L
    private var spawnIntervalMs = 900L
    private var baseItemSpeed = 12f

    // Button Hitboxes (Screen normalized or updated on resize)
    private val btnLeftRect = RectF()
    private val btnRightRect = RectF()
    private val btnPauseRect = RectF()
    private val btnSoundRect = RectF()
    private val btnCenterRect = RectF()

    // Paints
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val groundPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val subTextPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hudBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val heartPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val buttonPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val buttonTextPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val itemPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sanjoyPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val particlePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        surfaceHolder.addCallback(this)
        highScore = prefs.getInt("high_score", 0)
        soundEnabled = prefs.getBoolean("sound_enabled", true)

        try {
            sanjoyBitmap = BitmapFactory.decodeResource(resources, R.drawable.sanjoy_player)
        } catch (_: Exception) {
            sanjoyBitmap = null
        }

        try {
            toneGenerator = ToneGenerator(AudioManager.STREAM_MUSIC, 70)
        } catch (_: Exception) {
            toneGenerator = null
        }

        setupPaints()
    }

    private fun setupPaints() {
        textPaint.apply {
            color = Color.WHITE
            textSize = 64f
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }

        subTextPaint.apply {
            color = Color.parseColor("#E0E0FF")
            textSize = 38f
            typeface = Typeface.DEFAULT
            textAlign = Paint.Align.CENTER
        }

        hudBgPaint.apply {
            color = Color.parseColor("#991A1A2E")
            style = Paint.Style.FILL
        }

        heartPaint.apply {
            color = Color.parseColor("#FF4B4B")
            style = Paint.Style.FILL
        }

        buttonPaint.apply {
            color = Color.parseColor("#2A2D48")
            style = Paint.Style.FILL
        }

        buttonTextPaint.apply {
            color = Color.WHITE
            textSize = 44f
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        initGameDimensions(width.toFloat(), height.toFloat())
        resumeThread()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        initGameDimensions(width.toFloat(), height.toFloat())
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        pauseThread()
    }

    fun resumeThread() {
        if (!isRunning) {
            isRunning = true
            gameThread = Thread(this).apply { start() }
        }
    }

    fun pauseThread() {
        isRunning = false
        try {
            gameThread?.join()
        } catch (e: InterruptedException) {
            e.printStackTrace()
        }
        gameThread = null
    }

    private fun initGameDimensions(w: Float, h: Float) {
        if (w <= 0f || h <= 0f) return
        screenWidth = w
        screenHeight = h

        sanjoyWidth = screenWidth * 0.22f
        sanjoyHeight = sanjoyWidth * 1.15f
        sanjoyCatchWidth = sanjoyWidth * 1.25f
        sanjoyY = screenHeight - sanjoyHeight - 160f
        if (sanjoyX == 540f) {
            sanjoyX = screenWidth / 2f
            sanjoyTargetX = sanjoyX
        }

        // Layout control buttons
        val btnWidth = screenWidth * 0.38f
        val btnHeight = 130f
        val btnY = screenHeight - btnHeight - 30f

        btnLeftRect.set(30f, btnY, 30f + btnWidth, btnY + btnHeight)
        btnRightRect.set(screenWidth - 30f - btnWidth, btnY, screenWidth - 30f, btnY + btnHeight)

        // Top HUD buttons
        val iconSize = 90f
        btnPauseRect.set(screenWidth - iconSize - 30f, 40f, screenWidth - 30f, 40f + iconSize)
        btnSoundRect.set(screenWidth - (iconSize * 2f) - 60f, 40f, screenWidth - iconSize - 60f, 40f + iconSize)

        // Menu / Overlay main action button
        val centerBtnWidth = screenWidth * 0.65f
        val centerBtnHeight = 140f
        btnCenterRect.set(
            (screenWidth - centerBtnWidth) / 2f,
            screenHeight * 0.72f,
            (screenWidth + centerBtnWidth) / 2f,
            screenHeight * 0.72f + centerBtnHeight
        )

        // Initialize background stars
        if (stars.isEmpty()) {
            repeat(40) {
                stars.add(
                    Star(
                        x = Random.nextFloat() * screenWidth,
                        y = Random.nextFloat() * screenHeight,
                        radius = Random.nextFloat() * 4f + 2f,
                        alpha = Random.nextFloat() * 0.8f + 0.2f,
                        blinkSpeed = Random.nextFloat() * 0.03f + 0.01f
                    )
                )
            }
        }
    }

    override fun run() {
        var lastTime = System.nanoTime()
        val targetFps = 60
        val targetTimeMs = 1000 / targetFps

        while (isRunning) {
            val now = System.nanoTime()
            val elapsedMs = (now - lastTime) / 1000000

            updateGame(elapsedMs)
            drawGame()

            val sleepTime = targetTimeMs - (System.nanoTime() - now) / 1000000
            if (sleepTime > 0) {
                try {
                    Thread.sleep(sleepTime)
                } catch (_: InterruptedException) {
                }
            }
            lastTime = now
        }
    }

    private fun startNewGame() {
        score = 0
        lives = maxLives
        combo = 0
        cigarettesCaught = 0
        applesDodged = 0
        bananasDodged = 0
        fallingItems.clear()
        particles.clear()
        floatingTexts.clear()
        sanjoyX = screenWidth / 2f
        sanjoyTargetX = sanjoyX
        spawnIntervalMs = 900L
        baseItemSpeed = screenHeight * 0.007f
        gameState = GameState.PLAYING
        playSound(ToneGenerator.TONE_PROP_BEEP)
    }

    private fun updateGame(deltaMs: Long) {
        // Update background stars
        for (star in stars) {
            star.alpha += star.blinkSpeed
            if (star.alpha > 1f || star.alpha < 0.2f) {
                star.alpha = star.alpha.coerceIn(0.2f, 1f)
            }
        }

        if (gameState != GameState.PLAYING) return

        // Smooth Sanjoy Movement
        if (isLeftPressed) {
            sanjoyTargetX -= screenWidth * 0.025f
        }
        if (isRightPressed) {
            sanjoyTargetX += screenWidth * 0.025f
        }
        sanjoyTargetX = sanjoyTargetX.coerceIn(sanjoyWidth / 2f, screenWidth - sanjoyWidth / 2f)
        sanjoyX += (sanjoyTargetX - sanjoyX) * 0.3f

        // Recovery for squish factor
        if (catchSquishFactor < 1f) {
            catchSquishFactor = min(1f, catchSquishFactor + 0.05f)
        }

        // Difficulty scaling based on score
        spawnIntervalMs = max(380L, 900L - (score * 4L))
        val currentSpeed = baseItemSpeed + (score * 0.12f)

        // Item Spawning
        val currentTime = System.currentTimeMillis()
        if (currentTime - lastSpawnTime > spawnIntervalMs) {
            lastSpawnTime = currentTime
            spawnItem(currentSpeed)
        }

        // Update Falling Items
        val iterator = fallingItems.iterator()
        while (iterator.hasNext()) {
            val item = iterator.next()
            item.y += item.speed
            item.rotation += item.rotSpeed

            // Catch Detection (at Sanjoy's tray height)
            val trayY = sanjoyY - 20f
            val isHorizontallyAligned = abs(item.x - sanjoyX) < (sanjoyCatchWidth / 2f + item.radius * 0.6f)
            val isVerticallyAligned = item.y >= trayY && item.y <= sanjoyY + sanjoyHeight * 0.4f

            if (isHorizontallyAligned && isVerticallyAligned) {
                onItemCaught(item)
                iterator.remove()
                continue
            }

            // Missed Item (Reached bottom)
            if (item.y > screenHeight - 80f) {
                if (item.type == ItemType.CIGARETTE) {
                    combo = 0 // Reset combo streak on missed cigarette
                } else {
                    // Dodged healthy fruit successfully!
                    if (item.type == ItemType.APPLE) applesDodged++
                    if (item.type == ItemType.BANANA) bananasDodged++
                }
                iterator.remove()
            }
        }

        // Update Particles
        val pIter = particles.iterator()
        while (pIter.hasNext()) {
            val p = pIter.next()
            p.x += p.vx
            p.y += p.vy
            p.currentLife += 1f
            p.alpha = max(0f, 1f - (p.currentLife / p.maxLife))
            if (p.currentLife >= p.maxLife) {
                pIter.remove()
            }
        }

        // Update Floating Text Popups
        val tIter = floatingTexts.iterator()
        while (tIter.hasNext()) {
            val txt = tIter.next()
            txt.y += txt.vy
            txt.alpha -= 0.025f
            if (txt.alpha <= 0f) {
                tIter.remove()
            }
        }
    }

    private fun spawnItem(speed: Float) {
        val radius = screenWidth * 0.055f
        val margin = radius * 2f
        val x = Random.nextFloat() * (screenWidth - margin * 2f) + margin

        // Probability: 55% Cigarettes, 25% Apples, 20% Bananas
        val rand = Random.nextFloat()
        val type = when {
            rand < 0.55f -> ItemType.CIGARETTE
            rand < 0.80f -> ItemType.APPLE
            else -> ItemType.BANANA
        }

        fallingItems.add(
            FallingItem(
                x = x,
                y = -radius * 2f,
                speed = speed * (0.9f + Random.nextFloat() * 0.3f),
                rotation = Random.nextFloat() * 360f,
                rotSpeed = (Random.nextFloat() - 0.5f) * 6f,
                type = type,
                radius = radius
            )
        )
    }

    private fun onItemCaught(item: FallingItem) {
        catchSquishFactor = 0.75f // Trigger bounce squish animation on Sanjoy

        when (item.type) {
            ItemType.CIGARETTE -> {
                combo++
                cigarettesCaught++
                val points = ItemType.CIGARETTE.scoreValue * (if (combo > 3) 2 else 1)
                score += points

                if (score > highScore) {
                    highScore = score
                    prefs.edit().putInt("high_score", highScore).apply()
                }

                val popupMsg = if (combo > 3) "+$points COMBO x2!" else "+$points"
                floatingTexts.add(FloatingText(item.x, item.y - 30f, popupMsg, Color.parseColor("#FFD700")))

                // Spawn smoke & golden particles
                repeat(12) {
                    particles.add(
                        Particle(
                            x = item.x,
                            y = item.y,
                            vx = (Random.nextFloat() - 0.5f) * 12f,
                            vy = (Random.nextFloat() - 0.8f) * 10f,
                            alpha = 1f,
                            color = if (Random.nextBoolean()) Color.parseColor("#FFD700") else Color.LTGRAY,
                            size = Random.nextFloat() * 12f + 6f,
                            maxLife = 25f
                        )
                    )
                }

                playSound(ToneGenerator.TONE_PROP_BEEP)
                triggerVibration(30)
            }

            ItemType.APPLE, ItemType.BANANA -> {
                combo = 0
                lives--

                val itemName = if (item.type == ItemType.APPLE) "Apple" else "Banana"
                floatingTexts.add(
                    FloatingText(
                        item.x,
                        item.y - 30f,
                        "-$itemName! -1 LIFE",
                        Color.parseColor("#FF3333")
                    )
                )

                // Spawn red/yellow splat particles
                val splatColor = if (item.type == ItemType.APPLE) Color.parseColor("#FF3333") else Color.parseColor("#FFEB3B")
                repeat(16) {
                    particles.add(
                        Particle(
                            x = item.x,
                            y = item.y,
                            vx = (Random.nextFloat() - 0.5f) * 16f,
                            vy = (Random.nextFloat() - 0.5f) * 16f,
                            alpha = 1f,
                            color = splatColor,
                            size = Random.nextFloat() * 14f + 8f,
                            maxLife = 30f
                        )
                    )
                }

                playSound(ToneGenerator.TONE_PROP_NACK)
                triggerVibration(150)

                if (lives <= 0) {
                    gameState = GameState.GAME_OVER
                }
            }
        }
    }

    private fun playSound(toneType: Int) {
        if (!soundEnabled) return
        try {
            toneGenerator?.startTone(toneType, 100)
        } catch (_: Exception) {
        }
    }

    private fun triggerVibration(durationMs: Long) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vibratorManager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vibratorManager?.defaultVibrator?.vibrate(
                    VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE)
                )
            } else {
                @Suppress("DEPRECATION")
                val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                @Suppress("DEPRECATION")
                vibrator?.vibrate(durationMs)
            }
        } catch (_: Exception) {
            performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        }
    }

    private fun drawGame() {
        if (!surfaceHolder.surface.isValid) return
        val canvas: Canvas = surfaceHolder.lockCanvas() ?: return

        try {
            drawBackground(canvas)

            when (gameState) {
                GameState.MENU -> drawMenuScreen(canvas)
                GameState.PLAYING, GameState.PAUSED -> {
                    drawItems(canvas)
                    drawParticles(canvas)
                    drawSanjoy(canvas)
                    drawFloatingTexts(canvas)
                    drawHUD(canvas)
                    drawControlButtons(canvas)

                    if (gameState == GameState.PAUSED) {
                        drawPauseOverlay(canvas)
                    }
                }
                GameState.GAME_OVER -> {
                    drawItems(canvas)
                    drawSanjoy(canvas)
                    drawGameOverOverlay(canvas)
                }
            }
        } finally {
            surfaceHolder.unlockCanvasAndPost(canvas)
        }
    }

    private fun drawBackground(canvas: Canvas) {
        // Night Cyber-Arcade Gradient
        val bgShader = LinearGradient(
            0f, 0f, 0f, screenHeight,
            Color.parseColor("#0F0C29"),
            Color.parseColor("#24243E"),
            Shader.TileMode.CLAMP
        )
        bgPaint.shader = bgShader
        canvas.drawRect(0f, 0f, screenWidth, screenHeight, bgPaint)
        bgPaint.shader = null

        // Render Twinkling Stars
        for (star in stars) {
            particlePaint.color = Color.WHITE
            particlePaint.alpha = (star.alpha * 255).toInt()
            canvas.drawCircle(star.x, star.y, star.radius, particlePaint)
        }

        // Ground platform
        val groundY = screenHeight - 140f
        groundPaint.color = Color.parseColor("#1B1B2F")
        canvas.drawRect(0f, groundY, screenWidth, screenHeight, groundPaint)

        // Neon ground highlight line
        groundPaint.color = Color.parseColor("#00E5FF")
        groundPaint.strokeWidth = 6f
        groundPaint.style = Paint.Style.STROKE
        canvas.drawLine(0f, groundY, screenWidth, groundY, groundPaint)
        groundPaint.style = Paint.Style.FILL
    }

    private fun drawSanjoy(canvas: Canvas) {
        val cx = sanjoyX
        val h = sanjoyHeight * catchSquishFactor
        val cy = sanjoyY + (sanjoyHeight - h)

        // Draw "SANJOY" text label centered in place of character sprite
        val textY = cy + h * 0.55f

        // Draw black outline / shadow for crisp readability
        sanjoyPaint.style = Paint.Style.STROKE
        sanjoyPaint.strokeWidth = 8f
        sanjoyPaint.color = Color.BLACK
        sanjoyPaint.textSize = 42f
        sanjoyPaint.typeface = Typeface.DEFAULT_BOLD
        sanjoyPaint.textAlign = Paint.Align.CENTER
        canvas.drawText("SANJOY", cx, textY, sanjoyPaint)

        // Draw white text fill
        sanjoyPaint.style = Paint.Style.FILL
        sanjoyPaint.color = Color.WHITE
        canvas.drawText("SANJOY", cx, textY, sanjoyPaint)

        // Outstretched Catching Tray/Hands
        val trayY = cy - 10f
        val trayWidth = sanjoyCatchWidth
        val trayHeight = 24f
        val trayRect = RectF(cx - trayWidth / 2f, trayY, cx + trayWidth / 2f, trayY + trayHeight)

        // Catching Tray (Golden metallic rim)
        sanjoyPaint.color = Color.parseColor("#FFD700")
        canvas.drawRoundRect(trayRect, 12f, 12f, sanjoyPaint)

        sanjoyPaint.color = Color.parseColor("#FF6D00")
        val trayInner = RectF(cx - trayWidth / 2f + 8f, trayY + 4f, cx + trayWidth / 2f - 8f, trayY + trayHeight - 4f)
        canvas.drawRoundRect(trayInner, 8f, 8f, sanjoyPaint)
    }

    private fun drawItems(canvas: Canvas) {
        for (item in fallingItems) {
            canvas.save()
            canvas.translate(item.x, item.y)
            canvas.rotate(item.rotation)

            when (item.type) {
                ItemType.CIGARETTE -> drawCigaretteSprite(canvas, item.radius)
                ItemType.APPLE -> drawAppleSprite(canvas, item.radius)
                ItemType.BANANA -> drawBananaSprite(canvas, item.radius)
            }

            canvas.restore()
        }
    }

    private fun drawCigaretteSprite(canvas: Canvas, r: Float) {
        val w = r * 1.8f
        val h = r * 0.5f

        // White paper tube
        itemPaint.color = Color.WHITE
        val paperRect = RectF(-w / 2f, -h / 2f, w / 2f - w * 0.25f, h / 2f)
        canvas.drawRoundRect(paperRect, 6f, 6f, itemPaint)

        // Orange Filter
        itemPaint.color = Color.parseColor("#FF9800")
        val filterRect = RectF(w / 2f - w * 0.25f, -h / 2f, w / 2f, h / 2f)
        canvas.drawRoundRect(filterRect, 6f, 6f, itemPaint)

        // Glowing burning tip
        itemPaint.color = Color.parseColor("#FF3D00")
        canvas.drawCircle(-w / 2f, 0f, h * 0.55f, itemPaint)

        itemPaint.color = Color.parseColor("#FFEA00")
        canvas.drawCircle(-w / 2f, 0f, h * 0.3f, itemPaint)
    }

    private fun drawAppleSprite(canvas: Canvas, r: Float) {
        // Red juicy body
        itemPaint.color = Color.parseColor("#FF1744")
        canvas.drawCircle(-r * 0.25f, 0f, r * 0.75f, itemPaint)
        canvas.drawCircle(r * 0.25f, 0f, r * 0.75f, itemPaint)

        // Glossy White Highlight
        itemPaint.color = Color.parseColor("#80FFFFFF")
        canvas.drawCircle(-r * 0.3f, -r * 0.3f, r * 0.25f, itemPaint)

        // Brown Stem
        itemPaint.color = Color.parseColor("#5D4037")
        itemPaint.strokeWidth = 6f
        itemPaint.style = Paint.Style.STROKE
        canvas.drawLine(0f, -r * 0.6f, 5f, -r * 1.1f, itemPaint)
        itemPaint.style = Paint.Style.FILL

        // Green Leaf
        itemPaint.color = Color.parseColor("#00E676")
        val leafPath = Path().apply {
            moveTo(3f, -r * 0.9f)
            quadTo(r * 0.6f, -r * 1.2f, r * 0.5f, -r * 0.7f)
            quadTo(0f, -r * 0.6f, 3f, -r * 0.9f)
        }
        canvas.drawPath(leafPath, itemPaint)
    }

    private fun drawBananaSprite(canvas: Canvas, r: Float) {
        // Bright Yellow Curved Banana
        itemPaint.color = Color.parseColor("#FFEA00")
        val bananaPath = Path().apply {
            moveTo(-r * 0.9f, -r * 0.4f)
            quadTo(0f, r * 0.9f, r * 0.9f, -r * 0.3f)
            quadTo(0f, r * 0.4f, -r * 0.9f, -r * 0.4f)
        }
        canvas.drawPath(bananaPath, itemPaint)

        // Stem details
        itemPaint.color = Color.parseColor("#8D6E63")
        canvas.drawCircle(-r * 0.85f, -r * 0.35f, 5f, itemPaint)
        canvas.drawCircle(r * 0.85f, -r * 0.25f, 5f, itemPaint)
    }

    private fun drawParticles(canvas: Canvas) {
        for (p in particles) {
            particlePaint.color = p.color
            particlePaint.alpha = (p.alpha * 255).toInt()
            canvas.drawCircle(p.x, p.y, p.size, particlePaint)
        }
    }

    private fun drawFloatingTexts(canvas: Canvas) {
        for (ft in floatingTexts) {
            textPaint.color = ft.color
            textPaint.alpha = (ft.alpha * 255).toInt()
            textPaint.textSize = 48f
            canvas.drawText(ft.text, ft.x, ft.y, textPaint)
        }
    }

    private fun drawHUD(canvas: Canvas) {
        // Top HUD Panel
        val hudRect = RectF(20f, 20f, screenWidth - 20f, 130f)
        canvas.drawRoundRect(hudRect, 24f, 24f, hudBgPaint)

        // Score Text
        textPaint.color = Color.WHITE
        textPaint.textSize = 46f
        textPaint.textAlign = Paint.Align.LEFT
        canvas.drawText("SCORE: $score", 50f, 85f, textPaint)

        // High Score
        subTextPaint.textSize = 28f
        subTextPaint.textAlign = Paint.Align.LEFT
        canvas.drawText("BEST: $highScore", 50f, 115f, subTextPaint)

        // Lives (Hearts)
        val heartStartX = screenWidth - 360f
        val heartY = 75f
        for (i in 0 until maxLives) {
            val hx = heartStartX + i * 55f
            if (i < lives) {
                heartPaint.color = Color.parseColor("#FF1744")
                drawHeartIcon(canvas, hx, heartY, 20f, true)
            } else {
                heartPaint.color = Color.parseColor("#555555")
                drawHeartIcon(canvas, hx, heartY, 20f, false)
            }
        }

        // Sound Icon Button
        buttonPaint.color = if (soundEnabled) Color.parseColor("#00E676") else Color.parseColor("#757575")
        canvas.drawRoundRect(btnSoundRect, 18f, 18f, buttonPaint)
        buttonTextPaint.textSize = 36f
        canvas.drawText(if (soundEnabled) "🔊" else "🔇", btnSoundRect.centerX(), btnSoundRect.centerY() + 12f, buttonTextPaint)

        // Pause Icon Button
        buttonPaint.color = Color.parseColor("#3F51B5")
        canvas.drawRoundRect(btnPauseRect, 18f, 18f, buttonPaint)
        canvas.drawText("⏸", btnPauseRect.centerX(), btnPauseRect.centerY() + 12f, buttonTextPaint)
    }

    private fun drawHeartIcon(canvas: Canvas, cx: Float, cy: Float, size: Float, filled: Boolean) {
        val path = Path().apply {
            moveTo(cx, cy + size * 0.6f)
            cubicTo(
                cx - size * 1.2f, cy - size * 0.4f,
                cx - size * 0.6f, cy - size * 1.2f,
                cx, cy - size * 0.4f
            )
            cubicTo(
                cx + size * 0.6f, cy - size * 1.2f,
                cx + size * 1.2f, cy - size * 0.4f,
                cx, cy + size * 0.6f
            )
        }
        heartPaint.style = if (filled) Paint.Style.FILL else Paint.Style.STROKE
        heartPaint.strokeWidth = 4f
        canvas.drawPath(path, heartPaint)
        heartPaint.style = Paint.Style.FILL
    }

    private fun drawControlButtons(canvas: Canvas) {
        // Left Button
        buttonPaint.color = if (isLeftPressed) Color.parseColor("#4A4E69") else Color.parseColor("#22223B")
        canvas.drawRoundRect(btnLeftRect, 28f, 28f, buttonPaint)
        buttonTextPaint.textSize = 50f
        canvas.drawText("◀ LEFT", btnLeftRect.centerX(), btnLeftRect.centerY() + 16f, buttonTextPaint)

        // Right Button
        buttonPaint.color = if (isRightPressed) Color.parseColor("#4A4E69") else Color.parseColor("#22223B")
        canvas.drawRoundRect(btnRightRect, 28f, 28f, buttonPaint)
        canvas.drawText("RIGHT ▶", btnRightRect.centerX(), btnRightRect.centerY() + 16f, buttonTextPaint)
    }

    private fun drawMenuScreen(canvas: Canvas) {
        // Main Title
        textPaint.color = Color.parseColor("#FFD700")
        textPaint.textSize = 76f
        textPaint.textAlign = Paint.Align.CENTER
        canvas.drawText("SANJOY CATCH", screenWidth / 2f, screenHeight * 0.22f, textPaint)

        // Subtitle
        subTextPaint.textSize = 36f
        canvas.drawText("Arcade Canvas Catching Game", screenWidth / 2f, screenHeight * 0.27f, subTextPaint)

        // Draw Sanjoy Preview Illustration
        sanjoyX = screenWidth / 2f
        drawSanjoy(canvas)

        // Instructions Card
        val cardRect = RectF(60f, screenHeight * 0.46f, screenWidth - 60f, screenHeight * 0.68f)
        hudBgPaint.color = Color.parseColor("#CC121226")
        canvas.drawRoundRect(cardRect, 32f, 32f, hudBgPaint)

        subTextPaint.color = Color.WHITE
        subTextPaint.textSize = 34f
        canvas.drawText("HOW TO PLAY:", screenWidth / 2f, screenHeight * 0.51f, subTextPaint)

        subTextPaint.color = Color.parseColor("#76FF03")
        canvas.drawText("🚬 Cigarette: Catch for +10 Points!", screenWidth / 2f, screenHeight * 0.57f, subTextPaint)

        subTextPaint.color = Color.parseColor("#FF5252")
        canvas.drawText("🍎 Apple & 🍌 Banana: Lose 1 Life!", screenWidth / 2f, screenHeight * 0.63f, subTextPaint)

        // High score badge
        subTextPaint.color = Color.parseColor("#FFD700")
        canvas.drawText("🏆 HIGH SCORE: $highScore", screenWidth / 2f, screenHeight * 0.70f, subTextPaint)

        // Start Play Button
        buttonPaint.color = Color.parseColor("#00E676")
        canvas.drawRoundRect(btnCenterRect, 36f, 36f, buttonPaint)
        buttonTextPaint.color = Color.parseColor("#0F0C29")
        buttonTextPaint.textSize = 52f
        canvas.drawText("TAP TO PLAY", btnCenterRect.centerX(), btnCenterRect.centerY() + 18f, buttonTextPaint)
    }

    private fun drawPauseOverlay(canvas: Canvas) {
        // Darkened glass overlay
        hudBgPaint.color = Color.parseColor("#D9000000")
        canvas.drawRect(0f, 0f, screenWidth, screenHeight, hudBgPaint)

        textPaint.color = Color.WHITE
        textPaint.textSize = 68f
        canvas.drawText("GAME PAUSED", screenWidth / 2f, screenHeight * 0.40f, textPaint)

        // Resume Button
        buttonPaint.color = Color.parseColor("#2979FF")
        canvas.drawRoundRect(btnCenterRect, 36f, 36f, buttonPaint)
        buttonTextPaint.color = Color.WHITE
        buttonTextPaint.textSize = 48f
        canvas.drawText("RESUME", btnCenterRect.centerX(), btnCenterRect.centerY() + 16f, buttonTextPaint)
    }

    private fun drawGameOverOverlay(canvas: Canvas) {
        hudBgPaint.color = Color.parseColor("#E60A0A1A")
        canvas.drawRect(0f, 0f, screenWidth, screenHeight, hudBgPaint)

        textPaint.color = Color.parseColor("#FF1744")
        textPaint.textSize = 72f
        canvas.drawText("GAME OVER", screenWidth / 2f, screenHeight * 0.24f, textPaint)

        // Final Score
        textPaint.color = Color.WHITE
        textPaint.textSize = 54f
        canvas.drawText("FINAL SCORE: $score", screenWidth / 2f, screenHeight * 0.33f, textPaint)

        // New High Score Notification
        if (score >= highScore && score > 0) {
            subTextPaint.color = Color.parseColor("#FFD700")
            subTextPaint.textSize = 38f
            canvas.drawText("🎉 NEW HIGH SCORE! 🎉", screenWidth / 2f, screenHeight * 0.39f, subTextPaint)
        } else {
            subTextPaint.color = Color.LTGRAY
            subTextPaint.textSize = 34f
            canvas.drawText("BEST SCORE: $highScore", screenWidth / 2f, screenHeight * 0.39f, subTextPaint)
        }

        // Stats summary card
        val statsRect = RectF(70f, screenHeight * 0.44f, screenWidth - 70f, screenHeight * 0.65f)
        hudBgPaint.color = Color.parseColor("#22223B")
        canvas.drawRoundRect(statsRect, 28f, 28f, hudBgPaint)

        subTextPaint.color = Color.WHITE
        canvas.drawText("STATS SUMMARY", screenWidth / 2f, screenHeight * 0.49f, subTextPaint)

        subTextPaint.color = Color.parseColor("#E0E0FF")
        subTextPaint.textSize = 32f
        canvas.drawText("🚬 Cigarettes Caught: $cigarettesCaught", screenWidth / 2f, screenHeight * 0.55f, subTextPaint)
        canvas.drawText("🍎 Apples Dodged: $applesDodged", screenWidth / 2f, screenHeight * 0.60f, subTextPaint)

        // Replay Button
        buttonPaint.color = Color.parseColor("#00E676")
        canvas.drawRoundRect(btnCenterRect, 36f, 36f, buttonPaint)
        buttonTextPaint.color = Color.parseColor("#0F0C29")
        buttonTextPaint.textSize = 50f
        canvas.drawText("PLAY AGAIN 🔄", btnCenterRect.centerX(), btnCenterRect.centerY() + 18f, buttonTextPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.x
        val y = event.y

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                when (gameState) {
                    GameState.MENU -> {
                        if (btnCenterRect.contains(x, y)) {
                            startNewGame()
                        }
                    }
                    GameState.PLAYING -> {
                        if (btnSoundRect.contains(x, y)) {
                            soundEnabled = !soundEnabled
                            prefs.edit().putBoolean("sound_enabled", soundEnabled).apply()
                            playSound(ToneGenerator.TONE_PROP_BEEP)
                        } else if (btnPauseRect.contains(x, y)) {
                            gameState = GameState.PAUSED
                        } else if (btnLeftRect.contains(x, y)) {
                            isLeftPressed = true
                        } else if (btnRightRect.contains(x, y)) {
                            isRightPressed = true
                        } else {
                            // Touch anywhere on screen directly moves Sanjoy
                            sanjoyTargetX = x
                        }
                    }
                    GameState.PAUSED -> {
                        if (btnCenterRect.contains(x, y)) {
                            gameState = GameState.PLAYING
                        }
                    }
                    GameState.GAME_OVER -> {
                        if (btnCenterRect.contains(x, y)) {
                            startNewGame()
                        }
                    }
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (gameState == GameState.PLAYING) {
                    if (!btnLeftRect.contains(x, y) && !btnRightRect.contains(x, y) && y < btnLeftRect.top) {
                        sanjoyTargetX = x
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isLeftPressed = false
                isRightPressed = false
            }
        }
        return true
    }
}
