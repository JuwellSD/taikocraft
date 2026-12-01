package top.drawtwice.taikocraft.client

import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceLocation
import top.drawtwice.taikocraft.TaikoCraft
import top.drawtwice.taikocraft.chart.ScoreStore
import top.drawtwice.taikocraft.judge.JudgeEngine
import top.drawtwice.taikocraft.judge.ResultGrade
import kotlin.math.sin

/**
 * 结算画面 —— 按 OpenTaiko `results_regular` 复刻（1P）。
 *
 * ## 数据来源（不是自己编的）
 * ```
 * Modules/ROActivities/results_regular/Config/layout.json      (1920×1080)
 * Modules/ROActivities/results_regular/Config/animation.json   (时间轴，毫秒)
 * Modules/ROActivities/results_regular/Script.lua              (绘制顺序)
 * ```
 *
 * ## 1P 关键坐标（layout.json 的 x/y 第 1 个值）
 * | 元素 | 坐标 |
 * |---|---|
 * | 曲名 | 960, 45（居中，字号 37） |
 * | 难度圈 | 338, 258（scale 1.0） |
 * | 魂条框 | 10061, 270 → 1P 实际用 `Gauge.png` 面板上的位置 |
 * | 良/可/不可 数字 | 750, 378 / 434 / 491（右对齐） |
 * | 连打 / 连击 | 750, 562 / 611 |
 * | 分数 | 465, 390（间隔 48px/位） |
 * | 分数等级徽章 | 350, 630 |
 * | 王冠 | 530, 870 |
 *
 * ## 时间轴（animation.json）
 * ```
 * 魂条   : 2000ms 开始，每 2% 一段 59ms
 * 数字   : 3000ms 开始，每行 420ms
 * 分数   : 数字行后 4 行 + 840ms
 * 徽章   : 分数 + 1000ms
 * 王冠   : 分数 + 2500ms
 * 通关   : 10275ms 开始（角色/气泡/礼花）
 * ```
 *
 * ## 跳过
 * 任意键 / 点击 → 跳到通关时刻；再按一次 → 返回选曲。
 */
class ResultScreen(
    private val judge: JudgeEngine,
    private val assisted: Boolean,
    private val songTitle: String,
    private val difficultyName: String,
    private val course: Int,
    private val level: Int,
    /**
     * 上一级界面。**当前不使用** —— 结算是「打完一首」的终点，
     * 下一步几乎总是选下一首，所以固定返回选曲界面。
     * 保留字段是为了以后加「重打本曲」时知道该回哪。
     */
    @Suppress("unused")
    private val previous: Screen? = null,
) : TaikoScreenBase(Component.literal("结算")) {

    // ================= 结算状态 =================

    private val clearStatus: ResultGrade.ClearStatus = ResultGrade.clearStatus(
        cleared = judge.isCleared,
        assisted = assisted,
        missCount = judge.poorCount + judge.missCount,
        goodCount = judge.goodCount,
    )

    private val scoreRank: ResultGrade.ScoreRank =
        ResultGrade.scoreRank(judge.currentScore, judge.maxScore)

    /** 结算动画时钟（毫秒，从进入界面开始） */
    private var clock = 0.0
    private var lastFrameNanos = System.nanoTime()

    /** 已经跳过过动画（下一次按键返回选曲） */
    private var skipped = false

    // ================= 时间轴（OpenTaiko animation.json）=================

    /** 魂条结束的段数：每段 2% */
    private val endSegments: Int = (judge.gauge / 2.0).toInt().coerceIn(0, 50)

    private val times = object {
        val numbers: Double = NUMBERS_START + endSegments * NUMBERS_GAUGE_MS
        val score: Double = numbers + NUMBERS_ROW * SCORE_AFTER_ROWS + SCORE_DELAY
        val rank: Double = score + BADGES_RANK_DELAY
        val crown: Double = score + BADGES_CROWN_DELAY
        val clear: Double = CLEAR_START + endSegments * CLEAR_GAUGE_MS
    }

    private companion object {
        // animation.json 数值
        const val GAUGE_START = 2000.0
        const val GAUGE_SEGMENT = 59.0
        const val NUMBERS_START = 3000.0
        const val NUMBERS_GAUGE_MS = 59.0
        const val NUMBERS_ROW = 420.0
        const val NUMBERS_POP = 135.0
        const val NUMBERS_POP_FROM = 1.3
        const val SCORE_AFTER_ROWS = 4
        const val SCORE_DELAY = 840.0
        const val SCORE_GROW = 270.0
        const val SCORE_GROW_BY = 0.65
        const val SCORE_SETTLE = 90.0
        const val SCORE_SETTLE_BY = 0.1
        const val BADGES_RANK_DELAY = 1000.0
        const val BADGES_CROWN_DELAY = 2500.0
        const val BADGES_FADE = 180.0
        const val BADGES_DIP = 90.0
        const val BADGES_GROW_BY = 1.4
        const val CLEAR_START = 10275.0
        const val CLEAR_GAUGE_MS = 66.0

        /** 分数位数间隔（layout.json `score.interval = [48, 0]`） */
        const val SCORE_INTERVAL = 48

        /** 数字位数间隔（layout.json `numbers.interval = [30, 0]`） */
        const val NUM_INTERVAL = 30

        /** 等级数字每位的真实宽度（Difficulty/Level/N.png） */
        val LEVEL_DIGIT_W = intArrayOf(36, 27, 34, 34, 35, 35, 36, 35, 36, 36)
    }

    /**
     * 构造时立刻记录成绩。
     *
     * ⚠️ **不能放在 `init()` 里** —— `Screen.init()` 在窗口尺寸变化时会被重新调用，
     * 放在那里会导致同一局成绩被重复写入。
     */
    init {
        ScoreStore.append(
            ScoreStore.Record(
                title = songTitle,
                difficulty = difficultyName,
                level = level,
                score = judge.currentScore,
                perfect = judge.perfectCount,
                good = judge.goodCount,
                poor = judge.poorCount,
                miss = judge.missCount,
                maxCombo = judge.maxComboSeen,
                clearStatus = clearStatus.displayName,
                scoreRank = scoreRank.displayName,
            ),
        )
        lastFrameNanos = System.nanoTime()
    }

    override fun init() {
        super.init()
        lastFrameNanos = System.nanoTime()
    }

    override fun renderBackdrop(g: GuiGraphics) {
        // 天空（Sky_1P 1920×1080）
        TexDraw.full(g, ResultTextures.sky, 0, 0, width, height, 1920, 1080)
    }

    override fun renderContent(g: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {
        // ---- 推进时钟 ----
        val now = System.nanoTime()
        val dtMs = (now - lastFrameNanos) / 1_000_000.0
        lastFrameNanos = now
        clock += dtMs.coerceIn(0.0, 100.0)
        // 未跳过时，播到通关时刻自动进入「可返回」状态
        if (!skipped && clock >= times.clear) skipped = true

        val s = width / 1920f
        fun px(v: Int) = (v * s).toInt()

        // ---- 云（缓慢横移）----
        val cloudOff = (clock / 1000.0 * 50).toInt()
        drawScrolling(g, ResultTextures.clouds, cloudOff % 1920, s)
        drawScrolling(g, ResultTextures.cloudsSmall, (cloudOff * 1.6).toInt() % 1920, s)

        // ---- 曲名（Header 顶部）----
        g.drawCenteredString(font, songTitle, width / 2, px(38), 0xFFFFFFFF.toInt())

        // ---- 面板（Panel.png 1920×1080，纯叠加层）----
        TexDraw.full(g, ResultTextures.panel, 0, 0, width, height, 1920, 1080)

        // ---- 难度圈 + 等级 ----
        drawDifficulty(g, s)

        // ---- 魂条 ----
        if (clock >= GAUGE_START) drawGauge(g, s)

        // ---- 统计数字（逐行弹出）----
        drawNumberRows(g, s)

        // ---- 分数（逐位滚动）----
        if (clock >= times.score) drawScore(g, s)

        // ---- 分数等级徽章（7 列 × 4 行精灵表）----
        if (clock >= times.rank) drawRankBadge(g, s)

        // ---- 王冠（4 列 × 4 行精灵表）----
        if (clock >= times.crown) drawCrown(g, s)

        // ---- 底部提示 ----
        g.drawCenteredString(
            font,
            if (clock < times.clear) "任意键跳过" else "Enter / ESC 返回选曲",
            width / 2, height - px(60),
            0xFF888888.toInt(),
        )
    }

    // ================= 背景 =================

    /** 横向无缝滚动的整屏贴图（贴图宽 3743，画两遍保证接缝） */
    private fun drawScrolling(g: GuiGraphics, tex: ResourceLocation, offset: Int, s: Float) {
        val dw = (3743 * s).toInt()
        TexDraw.full(g, tex, -offset, 0, dw, height, 3743, 1080)
        if (dw - offset < width) {
            TexDraw.full(g, tex, dw - offset, 0, dw, height, 3743, 1080)
        }
    }

    // ================= 难度 =================

    private fun drawDifficulty(g: GuiGraphics, s: Float) {
        val cx = (338 * s).toInt()
        val cy = (258 * s).toInt()
        val tex = when (course.coerceIn(0, 4)) {
            0 -> ResultTextures.diff0
            1 -> ResultTextures.diff1
            2 -> ResultTextures.diff2
            3 -> ResultTextures.diff3
            else -> ResultTextures.diff4
        }
        TexDraw.full(g, tex, cx - (60 * s).toInt(), cy - (50 * s).toInt(),
            (120 * s).toInt(), (100 * s).toInt(), 120, 100)

        // 等级数字（Difficulty/Level/N.png，尺寸不一，按各自真实宽度画）
        //
        // 严格照 OpenTaiko `drawDifficulty`：
        //   1. 先算整组宽度 w = Σ(prev*0.5) + 末位宽
        //   2. 起点 cx = x - w/2（**整组居中**在难度圈上）
        //   3. 每位相对前一位右移 prev*0.5（数字互相重叠一半）
        val digits = level.toString().filter { it in '0'..'9' }
        if (digits.isEmpty()) return
        var totalW = 0.0
        var prevW = 0
        for ((i, ch) in digits.withIndex()) {
            val idx = ch - '0'
            if (i > 0) totalW += prevW * 0.5
            prevW = LEVEL_DIGIT_W[idx]
        }
        totalW += prevW

        var x = cx - totalW * s / 2
        prevW = 0
        for ((i, ch) in digits.withIndex()) {
            val idx = ch - '0'
            if (i > 0) x += prevW * 0.5f * s
            val tw = LEVEL_DIGIT_W[idx]
            val dw = (tw * s).toInt()
            val dh = (51 * s).toInt()
            if (dw > 0) {
                TexDraw.full(
                    g, ResultTextures.levelDigits[idx],
                    x.toInt(), cy - dh / 2, dw, dh, tw, 51,
                )
            }
            prevW = tw
        }
    }

    // ================= 魂条 =================

    private fun drawGauge(g: GuiGraphics, s: Float) {
        // layout.json 1P：gauge.x = [152, 1022]，gauge.y = [300, 300]
        // gauge.rect = [0, 0, 750, 55] —— 可见高度 **55**（贴图 750×80，下面 25px 不用）
        val gx = (152 * s).toInt()
        val gy = (300 * s).toInt()
        val gw = (750 * s).toInt()
        val gh = (55 * s).toInt()

        // 底（只取源矩形 0,0,750,55）
        TexDraw.sub(g, ResultTextures.gaugeBase, gx, gy, gw, gh, 0, 0, 750, 55, 750, 80)

        // 填充：按段数增长
        val segs = if (clock < GAUGE_START) 0 else
            ((clock - GAUGE_START) / GAUGE_SEGMENT).toInt().coerceIn(0, endSegments)
        val pct = segs * 2 / 100.0
        if (pct > 0.0) {
            val fw = (750 * pct).toInt()
            val dw = (gw * pct).toInt()
            if (fw > 0 && dw > 0) {
                TexDraw.sub(g, ResultTextures.gauge, gx, gy, dw, gh, 0, 0, fw, 55, 750, 80)
            }
        }

        // 通关线
        val normaX = gx + (gw * (judge.norma / 100.0)).toInt()
        g.fill(normaX - 1, gy, normaX + 1, gy + gh, 0xCCFFFFFF.toInt())
    }

    // ================= 数字行 =================

    /**
     * 6 行统计数字（良 / 可 / 不可 / 连打 / 连击 / 气球）。
     *
     * 数字用的是 `Number.png`：462×100 = 11 列 × 2 行，
     * 上排 0-9 下排空白（OpenTaiko 原图如此）。
     */
    private fun drawNumberRows(g: GuiGraphics, s: Float) {
        val rows = intArrayOf(
            judge.perfectCount,
            judge.goodCount,
            judge.poorCount,
            judge.rollCount,
            judge.maxComboSeen,
            judge.balloonPopCount,
        )
        val ys = intArrayOf(378, 434, 491, 562, 611, 668)

        for ((i, value) in rows.withIndex()) {
            val t0 = times.numbers + NUMBERS_ROW * i
            if (clock < t0) break
            val pop = popAt(t0)
            drawDigits(g, 750.0, ys[i].toDouble(), value, NUM_INTERVAL.toDouble(), pop, s)
        }
    }

    /** 分数（逐位滚动） */
    private fun drawScore(g: GuiGraphics, s: Float) {
        val t = clock - times.score
        val pop = when {
            t <= SCORE_GROW -> 1 + sin(t / 1.5 * Math.PI / 180) * SCORE_GROW_BY
            t <= SCORE_GROW + SCORE_SETTLE -> 1 - sin((t - SCORE_GROW) * Math.PI / 180) * SCORE_SETTLE_BY
            else -> 1.0
        }
        val scoreText = judge.currentScore.toString()
        // Score_Number.png 700×84 = 10 列 × 1 行
        val cellW = 70
        val cellH = 84
        // OpenTaiko drawScore：中心 = (x - 48*(j-1), y + h*scale/2)
        val cy = 390.0 + cellH * pop / 2.0
        for ((j, ch) in scoreText.reversed().withIndex()) {
            val idx = ch - '0'
            val cx = 465.0 - SCORE_INTERVAL * pop * j
            if (idx !in 0..9) continue
            val dw = (cellW * s * pop).toInt()
            val dh = (cellH * s * pop).toInt()
            if (dw <= 0 || dh <= 0) continue
            TexDraw.sub(
                g, ResultTextures.scoreNumber,
                (cx * s).toInt() - dw / 2, (cy * s).toInt() - dh / 2, dw, dh,
                idx * cellW, 0, cellW, cellH, 700, 84,
            )
        }
    }

    /**
     * 数字逐位绘制（**中心定位**，严格照 OpenTaiko `drawNumber`）。
     *
     * ```lua
     * local w, h = t.Width/11, t.Height/2      -- 42, 50
     * for j, d in ipairs(digits(value)) do
     *     local dx = x - iv[1]*scale*(j-1) + w*2
     *     t:DrawRectAtAnchor(dx + w*scale/2, y + h*scale/2, ..., "center")
     * end
     * ```
     *
     * 注意：位间隔（30）**小于**字宽（42），所以数字是紧贴重叠排版的，
     * 不能按「左边缘递减 30」画，否则会越画越偏。
     *
     * @param x  layout.json 的 numbers.x（750）
     * @param y  layout.json 的 numbers.y（378 等）
     * @param interval 位间隔（30）
     * @param pop 弹出缩放
     */
    private fun drawDigits(
        g: GuiGraphics, x: Double, y: Double,
        value: Int, interval: Double, pop: Double, s: Float,
    ) {
        val cellW = 42
        val cellH = 50
        val text = value.toString()
        for ((j, ch) in text.reversed().withIndex()) {
            val idx = ch - '0'
            if (idx !in 0..9) continue
            // OpenTaiko：最低位中心 = x + 2*w，之后每位左移 interval
            val cx = x + cellW * 2 - interval * (j)
            val cy = y + cellH / 2.0
            val dw = (cellW * s * pop).toInt()
            val dh = (cellH * s * pop).toInt()
            if (dw <= 0 || dh <= 0) continue
            TexDraw.sub(
                g, ResultTextures.number,
                (cx * s).toInt() - dw / 2, (cy * s).toInt() - dh / 2, dw, dh,
                idx * cellW, 0, cellW, cellH, 462, 100,
            )
        }
    }

    /** 弹出缩放：1.3 → 1.0，135ms 内 */
    private fun popAt(t0: Double): Double {
        val t = clock - t0
        if (t < 0 || t > NUMBERS_POP) return 1.0
        return NUMBERS_POP_FROM - sin(t * 90 / NUMBERS_POP * Math.PI / 180) * (NUMBERS_POP_FROM - 1)
    }

    // ================= 徽章 =================

    /**
     * 分数等级徽章：`ScoreRankEffect.png` 2405×1164 = **7 列 × 4 行**。
     *
     * 列 = 档位（E / D / C / B / A / S / Ω），行 = 循环闪烁帧。
     * OpenTaiko 的 `drawRank` 用 `sheetCell(tex.rank, x, y, 7, 4, rank-1, flashRow, ...)`。
     *
     * 我们的档位 0..7 对应列 0..6（`NONE` 不画）。
     */
    private fun drawRankBadge(g: GuiGraphics, s: Float) {
        val rankIdx = when (scoreRank) {
            ResultGrade.ScoreRank.NONE -> return
            ResultGrade.ScoreRank.WHITE_SUI -> 0
            ResultGrade.ScoreRank.COPPER_SUI -> 1
            ResultGrade.ScoreRank.SILVER_SUI -> 2
            ResultGrade.ScoreRank.GOLD_GA -> 3
            ResultGrade.ScoreRank.PEACH_GA -> 4
            ResultGrade.ScoreRank.PURPLE_GA -> 5
            ResultGrade.ScoreRank.RAINBOW_KYOKU -> 6
        }
        val t = clock - times.rank
        val (scale, _) = badgeScale(t)
        // 闪烁行：每 40ms 换一行，循环 3000ms
        val flashRow = ((clock % 3000) / 40).toInt() % 4

        val cellW = 2405 / 7   // 343
        val cellH = 1164 / 4   // 291
        val cx = 350
        val cy = 630
        val dstW = (cellW * scale * s).toInt()
        val dstH = (cellH * scale * s).toInt()
        TexDraw.sub(
            g, ResultTextures.rankEffect,
            (cx * s).toInt() - dstW / 2, (cy * s).toInt() - dstH / 2, dstW, dstH,
            rankIdx * cellW, flashRow * cellH, cellW, cellH, 2405, 1164,
        )
    }

    /**
     * 王冠：`CrownEffect.png` 680×672 = **4 列 × 4 行**。
     *
     * 列 = 通关状态（辅助 / 通关 / 全连 / 全良），行 = 闪烁帧。
     */
    private fun drawCrown(g: GuiGraphics, s: Float) {
        val col = when (clearStatus) {
            ResultGrade.ClearStatus.NOT_CLEARED -> return
            ResultGrade.ClearStatus.ASSISTED -> 0
            ResultGrade.ClearStatus.CLEARED -> 1
            ResultGrade.ClearStatus.FULL_COMBO -> 2
            ResultGrade.ClearStatus.PERFECT -> 3
        }
        val t = clock - times.crown
        val (scale, _) = badgeScale(t)
        val flashRow = ((clock % 3000) / 40).toInt() % 4

        val cellW = 680 / 4   // 170
        val cellH = 672 / 4   // 168
        val cx = 530
        val cy = 870
        val dstW = (cellW * scale * s).toInt()
        val dstH = (cellH * scale * s).toInt()
        TexDraw.sub(
            g, ResultTextures.crownEffect,
            (cx * s).toInt() - dstW / 2, (cy * s).toInt() - dstH / 2, dstW, dstH,
            col * cellW, flashRow * cellH, cellW, cellH, 680, 672,
        )
    }

    /** 徽章入场缩放（OpenTaiko `badge()`）：0 → 1.4+ → 1 */
    private fun badgeScale(t: Double): Pair<Double, Double> {
        if (t < 0) return 1.0 to 0.0
        return if (t <= BADGES_FADE) {
            (1 + sin((t + BADGES_DIP) / 1.5 * Math.PI / 180) * BADGES_GROW_BY) to (t / BADGES_FADE)
        } else if (t <= BADGES_FADE + BADGES_DIP) {
            (0.5 + sin((t - BADGES_FADE) * Math.PI / 180) * 0.5) to 1.0
        } else {
            1.0 to 1.0
        }
    }

    // ================= 输入 =================

    override fun keyPressed(keyCode: Int, scanCode: Int, modifiers: Int): Boolean {
        // 第一次按键：跳过动画
        if (!skipped) {
            clock = times.clear
            skipped = true
            return true
        }
        // 第二次起：任意键**返回选曲**（不回难度选择，省一次按键）
        minecraft?.setScreen(SongSelectScreen(null))
        return true
    }

    override fun mouseClicked(mouseX: Double, mouseY: Double, button: Int): Boolean {
        if (!skipped) {
            clock = times.clear
            skipped = true
            return true
        }
        minecraft?.setScreen(SongSelectScreen(null))
        return true
    }

    override fun isPauseScreen(): Boolean = false
}

/**
 * 结算界面贴图。
 *
 * 全部来自 OpenTaiko `Modules/ROActivities/results_regular/Textures/`。
 */
object ResultTextures {
    /**
     * ⚠️ **路径必须全小写** —— `ResourceLocation` 只允许 `[a-z0-9/._-]`。
     *
     * OpenTaiko 的资源是 `Sky_1P.png` / `ScoreRankEffect.png` 这种大驼峰，
     * 直接拿来当 ResourceLocation 会抛
     * `ResourceLocationException: Non [a-z0-9/._-] character in path`
     * → `ExceptionInInitializerError` → 结算界面一进去就崩溃。
     * 所以 `textures/result/` 下的目录和文件全部改成了小写。
     */
    private fun tex(path: String) =
        ResourceLocation.fromNamespaceAndPath(TaikoCraft.MOD_ID, "textures/result/$path")

    // ---- 背景 ----
    val sky = tex("background/sky_1p.png")                       // 1920×1080
    val clouds = tex("background/clouds_1p.png")                 // 3743×1080
    val cloudsSmall = tex("background/clouds_small_1p.png")      // 3743×1080

    // ---- 面板 ----
    val panel = tex("panel.png")                                 // 1920×1080

    // ---- 魂条 ----
    val gauge = tex("gauge.png")                                 // 750×80
    val gaugeBase = tex("gauge_base.png")                        // 750×80

    // ---- 数字 ----
    val number = tex("number.png")                               // 462×100 = 11×2
    val scoreNumber = tex("score_number.png")                    // 700×84 = 10×1

    // ---- 徽章 ----
    val rankEffect = tex("scorerankeffect.png")                  // 2405×1164 = 7×4
    val crownEffect = tex("crowneffect.png")                     // 680×672 = 4×4

    // ---- 难度 ----
    val diff0 = tex("difficulty/0.png")
    val diff1 = tex("difficulty/1.png")
    val diff2 = tex("difficulty/2.png")
    val diff3 = tex("difficulty/3.png")
    val diff4 = tex("difficulty/4.png")

    /** 等级数字 0..9（difficulty/level/N.png，尺寸不一，统一按 36×51 画） */
    val levelDigits: Array<ResourceLocation> = Array(10) { i ->
        tex("difficulty/level/$i.png")
    }
}
