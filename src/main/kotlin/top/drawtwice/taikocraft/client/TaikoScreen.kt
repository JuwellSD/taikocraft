package top.drawtwice.taikocraft.client

import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component
import top.drawtwice.taikocraft.chart.BarLine
import top.drawtwice.taikocraft.chart.Note
import top.drawtwice.taikocraft.chart.NoteColor
import top.drawtwice.taikocraft.judge.JudgeEngine
import top.drawtwice.taikocraft.judge.Judgment
import top.drawtwice.taikocraft.judge.Side
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 游戏界面 —— **完全按 OpenTaiko 皮肤包布局重做**。
 *
 * ## 所有数值来源（不是自己编的）
 * `OpenTaiko/System/Open-World Memories/GameConfig.ini`：
 * ```
 * Game_Lane_X=499,499      Game_Lane_Y=287,552
 * Game_ScrollField_X=523   Game_ScrollField_Y=286
 * Game_Notes_Size=195,195
 * Game_Notes_Interval=960        <- 每 4 拍的像素数
 * Game_Taiko_X=303         Game_Taiko_Y=324
 * Game_Judge_X=554         Game_Judge_Y=234
 * Game_Taiko_Combo_X=391   Game_Taiko_Combo_Y=406
 * ```
 *
 * ## 音符滚动公式（`NotesManager.getN4Beats` + `PxFromN4BeatsX`）
 * ```
 * n4Beats = Δms × bpm / 240000        (EScrollMode.Normal)
 * x = n4Beats × Game_Notes_Interval × screenScale
 * ```
 *
 * ## 慢音符不许「从中间冒出」
 * 可见性不能用一个基于 `maxBpm` 的时间窗一刀切 —— 慢 BPM 的音符走得慢，
 * 在同样的时间窗里它**已经进入屏幕**了，却被时间窗截掉不画，下一帧才出现在中间。
 * 正确做法：时间窗按 **minBpm**（走得最慢的）算，再对每个音符单独判断是否已出屏。
 *
 * ## 左侧鼓的四个判定区
 * OpenTaiko 的 `Don.png` / `Ka.png` 是**整张 180×200 的鼓面高亮图**：
 * - `Don.png` 左半 → 左咚，右半 → 右咚
 * - `Ka.png` 左半 → 左咔，右半 → 右咔
 * 按 `nBrightness × 73` 作不透明度贴到鼓上，四个区域天然分开。
 * 厚度由图片本身决定 —— **不再用代码画圈**，所以鼓边自然很细。
 */
class TaikoScreen(
    private val session: PlaySession,
    private val previous: Screen? = null,
) : TaikoScreenBase(Component.literal("TaikoCraft")) {

    private var scale = 1f
    private fun sx(v: Int) = (v * scale).toInt()

    private var noteOriginX = 0
    private var noteOriginY1P = 0
    private var noteOriginY2P = 0
    private var noteSize = 0
    private var interval = 1f
    private var laneX = 0
    private var laneY1P = 0
    private var laneY2P = 0
    private var show2P = false

    /** 谱面最慢 BPM（时间窗用它算，保证慢音符提前出现） */
    private val minBpm: Double by lazy {
        session.chart.notes.minOfOrNull { it.bpmAtNote } ?: session.chart.bpm
    }

    override fun init() {
        super.init()
        session.start()
    }

    override fun renderBackdrop(g: GuiGraphics) {
        g.fill(0, 0, width, height, 0xFF000000.toInt())
    }

    override fun renderContent(g: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {
        session.tick()
        val now = session.renderTimeMs
        val judgeNow = session.judgeTimeMs
        val notes = session.judge.notesSnapshot()

        scale = TaikoGameLayout.scaleFor(width)
        noteOriginX = sx(TaikoGameLayout.SCROLL_FIELD_X)
        noteOriginY1P = sx(TaikoGameLayout.SCROLL_FIELD_Y)
        noteOriginY2P = noteOriginY1P + sx(TaikoGameLayout.P2_DY)
        noteSize = sx(TaikoGameLayout.NOTES_SIZE)
        interval = (TaikoGameLayout.NOTES_INTERVAL * TaikoGameLayout.SCROLL_MULTIPLIER * scale).toFloat()
        laneX = sx(TaikoGameLayout.LANE_X)
        laneY1P = sx(TaikoGameLayout.LANE_Y)
        laneY2P = sx(TaikoGameLayout.LANE_Y + TaikoGameLayout.P2_DY)
        show2P = notes.any { it.player == 2 }

        // ---- 图层顺序（坠尔要求，由下到上）----
        // 1. 轨道底
        drawLanes(g)
        // 2. 打击圈 —— **永远在所有物件之下**
        drawHitCircle(g, 1)
        if (show2P) drawHitCircle(g, 2)
        // 3. 爆开特效 —— 只高于打击圈，低于所有物件
        drawExplosions(g, judgeNow)
        // 4. 物件：小节线 / 长条 / 气球 / 音符
        drawBarLines(g, now)
        drawRolls(g, now)
        drawBalloons(g, now)
        drawNotes(g, now, notes)
        // 5. UI：平面鼓 / 判定文字 / 分数
        drawFlatDrum(g, 1)
        if (show2P) drawFlatDrum(g, 2)
        drawJudgeText(g, judgeNow)
        drawComboAndScore(g)
        drawGauge(g)
        drawDebug(g, now)
        drawPauseOverlay(g)

        // 结算检查（DONE 时跳转，每帧检查但只触发一次）
        checkFinish()
    }

    /** 暂停遮罩 */
    private fun drawPauseOverlay(g: GuiGraphics) {
        if (!session.isPaused) return
        g.fill(0, 0, width, height, 0xB0000000.toInt())
        g.drawCenteredString(font, "已暂停", width / 2, height / 2 - 30, 0xFFFFFFFF.toInt())
        g.drawCenteredString(
            font, "ESC 继续    Enter 结束演奏",
            width / 2, height / 2 + 10, 0xFFAAAAAA.toInt(),
        )
    }

    // ================= 轨道 =================

    private fun drawLanes(g: GuiGraphics) {
        val w = sx(1422)
        val h = sx(195)
        TexDraw.full(g, TaikoGameTextures.laneMain, laneX, laneY1P, w, h, 1422, 195)
        if (show2P) TexDraw.full(g, TaikoGameTextures.laneMain, laneX, laneY2P, w, h, 1422, 195)

        val subW = sx(1421)
        val subH = sx(39)
        TexDraw.full(
            g, TaikoGameTextures.laneSub, laneX,
            sx(TaikoGameLayout.LANE_SUB_Y), subW, subH, 1421, 39,
        )
        if (show2P) TexDraw.full(
            g, TaikoGameTextures.laneSub, laneX,
            sx(TaikoGameLayout.LANE_SUB_Y + TaikoGameLayout.P2_DY), subW, subH, 1421, 39,
        )
    }

    private fun drawBarLines(g: GuiGraphics, now: Double) {
        val barW = max(1, sx(4))
        for (bar in session.chart.barLines) {
            for (player in 1..2) {
                if (player == 2 && !show2P) continue
                val mult = bpmMultOf(session.chart.barLines, bar)
                val n4 = (bar.timeMs - now) * bar.bpmAtBar / 240000.0
                @Suppress("UNUSED_VARIABLE") val unused = mult
                val x = noteOriginX + (n4 * interval).toInt() + noteSize / 2 - barW / 2
                if (x < laneX || x > width) continue
                TexDraw.full(
                    g, TaikoGameTextures.barLine, x,
                    if (player == 1) noteOriginY1P else noteOriginY2P,
                    barW, noteSize, 4, 270,
                )
            }
        }
    }

    @Suppress("UNUSED_PARAMETER")
    private fun bpmMultOf(list: List<BarLine>, bar: BarLine): Double = 1.0

    // ================= 判定圈 =================

    private fun drawHitCircle(g: GuiGraphics, player: Int) {
        val y = if (player == 1) noteOriginY1P else noteOriginY2P
        // 用预烘焙的 55% 透明版本（setShaderColor 对 blit 无效）
        TexDraw.full(
            g, TaikoGameTextures.hitCircleDim, noteOriginX, y,
            noteSize, noteSize, 195, 195,
        )
    }

    // ================= 音符 =================

    /**
     * 绘制音符。
     *
     * ## 图层顺序：**左边盖住右边**
     * 后画的会盖住先画的。所以要**从右往左**（时间从晚到早）画，
     * 这样最左边的音符最后画、位于最上层 —— 与真实太鼓一致：
     * 接近判定线的音符压住后面的音符。
     */
    private fun drawNotes(g: GuiGraphics, now: Double, notes: List<Note>) {
        // 时间窗按最慢 BPM 算 → 慢音符不会被截掉
        val maxN4 = if (interval <= 0f) 0.0 else (width - noteOriginX) / interval.toDouble()
        val aheadMs = 240000.0 * maxN4 / minBpm.coerceAtLeast(1.0)

        val skin = NoteStyleManager.skin()
        val first = lowerBound(notes, now - 250.0)

        // 先找出范围内的上界（时间 > now+ahead 就停）
        var last = first
        while (last < notes.size && notes[last].timeMs <= now + aheadMs) last++

        // ★ 从右往左画：索引大的（时间晚、位置靠右）先画，索引小的后画 → 左边在上
        for (i in (last - 1) downTo first) {
            val n = notes[i]
            if (n.player == 2 && !show2P) continue
            if (session.judge.isJudged(i)) continue // 已打中：消失

            val d = n.timeMs - now
            val x = noteOriginX + (d * n.bpmAtNote / 240000.0 * interval).toInt()
            if (x > width || x < noteOriginX - noteSize) continue

            val y = if (n.player == 1) noteOriginY1P else noteOriginY2P
            val col = when {
                n.color == NoteColor.DON && n.big -> 2
                n.color == NoteColor.KA && n.big -> 3
                n.color == NoteColor.DON -> 0
                else -> 1
            }
            TexDraw.sub(
                g, skin.notes, x, y, noteSize, noteSize,
                col * skin.noteCell, 0, skin.noteCell, skin.noteCell,
                skin.notesCols * skin.noteCell, skin.noteCell,
            )
        }
    }

    // ================= 连打 / 气球 =================

    private fun drawRolls(g: GuiGraphics, now: Double) {
        val skin = NoteStyleManager.skin()
        for ((i, roll) in session.chart.rolls.withIndex()) {
            if (roll.endMs < now - 300) continue
            if (roll.player == 2 && !show2P) continue
            val y = if (roll.player == 1) noteOriginY1P else noteOriginY2P

            // 变红档位（0..10）：level 0..100 每 10 一档
            val tintStep = (session.judge.rollEffectOf(i) / 10)
                .coerceIn(0, TaikoGameTextures.ROLL_TINT_STEPS - 1)
            val tex = if (tintStep == 0) skin.rolls else skin.rollsTint
            val vOffset = if (tintStep == 0) 0 else tintStep * skin.noteCell
            val texH = if (tintStep == 0) skin.noteCell
            else skin.noteCell * TaikoGameTextures.ROLL_TINT_STEPS

            drawSegment(
                g, now, roll.startMs, roll.endMs,
                tex, skin.rollsCols,
                if (roll.big) 1 else 0, y, bpmAt(roll.startMs),
                skin.rollsCols * skin.noteCell, texH, vOffset,
            )

            // 连打计数（正在敲的连打才显示）
            val hits = session.judge.rollHitCountOf(i)
            if (hits > 0 && now >= roll.startMs && now <= roll.endMs + 300) {
                drawRollCount(g, hits, y)
            }
        }
    }

    /**
     * 连打计数。
     *
     * 贴图：`number_roll.png`（950×113 = 10 列 × 1 行，0-9）。
     * 坐标来源 `GameConfig.ini`：
     * ```
     * Game_Balloon_Roll_Number_X = 383,383
     * Game_Balloon_Roll_Number_Y = 209,986
     * Game_Balloon_Number_Interval = 83,0
     * ```
     * OpenTaiko 的 `tTextDisplay` 以**中心**为基准向两边展开每一位。
     */
    /**
     * 连打计数 —— 画在连打头部**正上方**。
     *
     * 贴图：`number_roll.png`（950×113 = 10 列 × 1 行，0-9）。
     *
     * ## 位序（照 OpenTaiko `CConversion.SeparateDigits`）
     * 官方返回的是**个位在前**的数组（`digits[0] = num % 10`），
     * 所以 `offset = j - len/2` 时 j=0（个位）拿到最左的偏移。
     * 等一下 —— 那岂不是个位在最左？不对：
     *
     * `offset = j - len/2`，j 越大 offset 越大，
     * `x = centerX - interval * offset` → j 越大 x 越小（越靠左）。
     * 而 j 越大是**更高位**。所以高位在左、个位在右 —— 正常读数顺序。
     *
     * 我之前的实现用 `digits.withIndex()` 遍历**字符串**（高位在前），
     * 导致 j=0 是高位却拿到最左偏移，正好反了。
     */
    private fun drawRollCount(g: GuiGraphics, count: Int, noteY: Int) {
        val cellW = 95          // 950 / 10
        val cellH = 113

        // 拆位：个位在前（照 CConversion.SeparateDigits）
        val digits = mutableListOf<Int>()
        var v = count
        if (v == 0) digits += 0
        while (v > 0) { digits += v % 10; v /= 10 }

        val scale = noteSize / 195f          // 设计像素 → 屏幕像素
        val cx = noteOriginX + noteSize / 2  // 连打头中心
        val cy = noteY - (noteSize * 0.45f).toInt()   // 头部上方
        val interval = 83 * scale

        val n = digits.size
        for ((j, idx) in digits.withIndex()) {
            if (idx !in 0..9) continue
            val offset = j - (n / 2.0f)
            val x = cx - (interval * offset).toInt()
            val dw = (cellW * scale * 0.85f).toInt()
            val dh = (cellH * scale * 0.85f).toInt()
            if (dw <= 0 || dh <= 0) continue
            TexDraw.sub(
                g, TaikoGameTextures.numberRoll,
                x - dw / 2, cy - dh / 2, dw, dh,
                idx * cellW, 0, cellW, cellH, 950, 113,
            )
        }
    }

    /**
     * 气球。
     *
     * ## 贴图结构（实测）
     * `balloons.png` 每 **2 格一组**（390px 宽）：
     * - 第 0-1 格：气球本体（左圆球 + 右拖尾，宽 268px）
     * - 第 2-3 格：久寿玉
     * - 第 4-6 格：导火索
     *
     * ## 行为（坠尔要求）
     * 1. IDLE：贴着轨道从右往左飞，用 2 格宽的普通气球图
     * 2. HELD（到判定点停住）：改用 `Breaking.png` 的 6 帧膨胀图，
     *    **按已击打次数比例选帧** —— 打得越多气球越大
     * 3. POPPING / FLED：**直接消失**（点够就没了，不残留爆开动画）
     */
    private fun drawBalloons(g: GuiGraphics, now: Double) {
        val skin = NoteStyleManager.skin()
        for ((i, b) in session.chart.balloons.withIndex()) {
            if (b.player == 2 && !show2P) continue
            val state = session.judge.balloonStateOf(i)
            // 点够 / 时间到 → 直接消失
            if (state == JudgeEngine.BalloonState.POPPING ||
                state == JudgeEngine.BalloonState.FLED
            ) continue

            val y = if (b.player == 1) noteOriginY1P else noteOriginY2P
            val bpm = bpmAt(b.startMs)

            // IDLE 跟着时间飞；HELD 停在判定点
            val x = if (state == JudgeEngine.BalloonState.IDLE) {
                noteOriginX + (((b.startMs - now) * bpm / 240000.0) * interval).toInt()
            } else {
                noteOriginX
            }
            if (x < noteOriginX - noteSize * 2 || x > width) continue

            if (state == JudgeEngine.BalloonState.HELD) {
                drawBalloonInflating(g, skin, i, b, x, y)
            } else {
                // IDLE：2 格宽的普通气球（拖尾在右边）
                val balloonW = noteSize * 2
                TexDraw.sub(
                    g, skin.balloon, x, y, balloonW, noteSize,
                    0, 0, skin.noteCell * 2, skin.noteCell,
                    skin.balloonCols * skin.noteCell, skin.noteCell,
                )
            }
        }
    }

    /**
     * 停住的气球：用 `Breaking.png` 的 6 帧按击打进度膨胀。
     *
     * ## 帧选取
     * ```
     * frame = round(hits / required * (6-1))     // 0 = 刚停下，5 = 快爆
     * ```
     * 打得越多帧越大，点够（hits == required）时气球直接消失。
     *
     * ## 原地膨胀（关键）
     * `Breaking.png` 里气球是**向右长大**的，每帧 bbox 中心都不一样：
     * ```
     * 帧  0    1    2    3    4    5
     * cx 134  149  149  161  168  180
     * cy 216  210  210  209  211  209
     * ```
     * 直接用固定左上角绘制会让气球一边变大一边往右下跑。
     * 所以按帧查表补偿：把气球中心钉在判定点上。
     */
    private fun drawBalloonInflating(
        g: GuiGraphics,
        skin: NoteSkinSet,
        index: Int,
        b: top.drawtwice.taikocraft.chart.BalloonSegment,
        x: Int,
        y: Int,
    ) {
        val hits = session.judge.balloonHitsOf(b).coerceIn(0, b.requiredHits)
        val required = b.requiredHits.coerceAtLeast(1)
        val frames = NoteStyleManager.BALLOON_BREAKING_FRAMES
        val frame = ((hits.toFloat() / required) * (frames - 1) + 0.5f)
            .toInt().coerceIn(0, frames - 1)

        val cell = NoteStyleManager.BALLOON_BREAKING_CELL          // 420
        val side = (cell * noteSize / 195f).toInt()                // 按音符尺寸等比缩放
        if (side <= 0) return

        // 判定点（气球停住的地方）。普通气球是 2 格宽，中心在 +1 格。
        val anchorX = x + noteSize
        val anchorY = y + noteSize / 2

        // 逐帧 bbox 中心（从两套贴图实测取平均，单位 = 420 帧内像素）
        val cx = FRAME_CX[frame] * side / cell
        val cy = FRAME_CY[frame] * side / cell
        val fx = anchorX - cx.toInt()
        val fy = anchorY - cy.toInt()

        TexDraw.sub(
            g, skin.balloonBreaking,
            fx, fy, side, side,
            0, frame * cell, cell, cell,
            cell, cell * frames,
        )

        // 剩余击打数（叠在气球中心）
        val remain = (b.requiredHits - hits).coerceAtLeast(0)
        if (remain > 0) {
            g.drawCenteredString(
                font, remain.toString(),
                anchorX, anchorY - 4,
                0xFFFFFFFF.toInt(),
            )
        }
        @Suppress("UNUSED_VARIABLE") val unused = index
    }

    /**
     * 画「头 + 身 + 尾」。
     *
     * `rolls.png` / `balloons.png` 每 3 列一组：`[头, 身, 尾]`，第 n 组起始列 = n×3。
     *
     * ## 关键：身和尾必须**拉伸**，不能平铺
     * 贴图的身列是左右无留白的纯色带，尾列是左端圆角、右端平齐。
     * 所以身体是一整段被水平拉伸的，尾部单独贴在末端 —— 平铺会看到
     * 一格一格的接缝（坠尔截图里那条「一段一段」的长条）。
     */
    private fun drawSegment(
        g: GuiGraphics,
        now: Double,
        startMs: Double,
        endMs: Double,
        tex: net.minecraft.resources.ResourceLocation,
        cols: Int,
        group: Int,
        y: Int,
        bpm: Double,
        texW: Int,
        texH: Int,
        /** 源图纵向偏移（变红档位用） */
        vOffset: Int = 0,
    ) {
        val headX = noteOriginX + (((startMs - now) * bpm / 240000.0) * interval).toInt()
        val tailX = noteOriginX + (((endMs - now) * bpm / 240000.0) * interval).toInt()
        val headCol = group * 3
        val bodyCol = headCol + 1
        val tailCol = headCol + 2
        val cell = 195   // 贴图单元格边长固定（变红表也是 195）

        // 身：从头部**中心**到尾部，拉伸
        val bodyLeft = max(headX + noteSize / 2, noteOriginX)
        val bodyRight = min(tailX + noteSize / 2, width)
        if (bodyRight > bodyLeft) {
            TexDraw.sub(
                g, tex, bodyLeft, y, bodyRight - bodyLeft, noteSize,
                bodyCol * cell, vOffset, cell, cell, texW, texH,
            )
        }
        // 头
        if (headX > noteOriginX - noteSize && headX < width) {
            TexDraw.sub(g, tex, headX, y, noteSize, noteSize, headCol * cell, vOffset, cell, cell, texW, texH)
        }
        // 尾（贴一次，不再重复）
        if (tailX > noteOriginX - noteSize && tailX < width) {
            TexDraw.sub(g, tex, tailX, y, noteSize, noteSize, tailCol * cell, vOffset, cell, cell, texW, texH)
        }
        @Suppress("UNUSED_VARIABLE") val unused = cols
    }

    /** 取某个时刻的 BPM（沿用小节线记录的 BPM） */
    private fun bpmAt(t: Double): Double {
        val bars = session.chart.barLines
        if (bars.isEmpty()) return session.chart.bpm
        var lo = 0
        var hi = bars.size - 1
        var best = 0
        while (lo <= hi) {
            val m = (lo + hi) ushr 1
            if (bars[m].timeMs <= t) { best = m; lo = m + 1 } else hi = m - 1
        }
        return bars[best].bpmAtBar
    }

    // ================= 打击特效 =================

    /**
     * 打击特效。
     *
     * `explosion.png` 是 **7 列 × 2 行**的精灵表（每格 390×390）：
     * - 第 0 行 = 良（紫）
     * - 第 1 行 = 可（白）
     * - 不可 **不画特效**（OpenTaiko `CActImplFireworks.cs:184` 的 Miss/Bad 分支是空的）
     *
     * ## 结尾自然消失
     * 实测各帧平均 alpha：30 → 30 → 28 → 28 → 27 → 18 → 13，
     * 最后一帧仍有 13（约 5%），硬切会看到「突然没了」。
     * 所以只播到第 6 帧（alpha 13），并用 `EXPLOSION_FADE_TAIL` 让最后一段
     * 快速跳过 —— 视觉上等同于淡出。
     */
    private fun drawExplosions(g: GuiGraphics, judgeNow: Double) {
        val skin = NoteStyleManager.skin()
        for (fx in session.hitFx) {
            val age = judgeNow - fx.startMs
            if (age < 0 || age > NoteStyleManager.EXPLOSION_MS) continue
            val t = (age / NoteStyleManager.EXPLOSION_MS).coerceIn(0.0, 0.9999)
            val cy = if (fx.player == 1) noteOriginY1P else noteOriginY2P
            val cx = noteOriginX + noteSize / 2
            val centerY = cy + noteSize / 2

            // 前 80% 时间播完 7 帧，后 20% 只显示最淡的一帧直到结束
            val frame = if (t < 0.8) {
                (t / 0.8 * skin.explosionCols).toInt().coerceIn(0, skin.explosionCols - 1)
            } else {
                skin.explosionCols - 1
            }
            val row = if (fx.judgment == Judgment.PERFECT) 0 else 1
            val size = (noteSize * if (fx.big) 1.9f else 1.5f).toInt()
            TexDraw.sub(
                g, skin.explosion,
                cx - size / 2, centerY - size / 2, size, size,
                frame * skin.explosionCell, row * skin.explosionCell,
                skin.explosionCell, skin.explosionCell,
                skin.explosionCols * skin.explosionCell,
                skin.explosionRows * skin.explosionCell,
            )
        }
    }

    // ================= 左侧平面太鼓（四个判定区）=================

    /**
     * 左侧平面太鼓（**四个判定区**）。
     *
     * ## 高亮来源（2026-11-28 修正）
     * **只看玩家实际按了哪个键**（`session.padPresses`），不看音符、不看判定。
     * 敲错色、空打、敲到没有音符的位置 —— 都照样亮。
     * 这才是「键位示意」应有的语义。
     *
     * ## 渐隐（坠尔要求）
     * 每次按键记录 `System.nanoTime()`，亮度按
     * `1 - 经过时间 / 400ms` 线性淡出，不再突兀地「啪」一下消失。
     *
     * ## 贴图结构（实测像素 alpha）
     * - `don.png`（180×200）：**实心圆**，alpha 集中在核心 r<40 → 鼓面
     * - `ka.png`（180×200）：**中空环**，alpha 集中在外环 60~85，中心透明 → 鼓边
     *
     * ## 四区怎么来的
     * OpenTaiko `CActImplMtaiko.cs:407-420` 把左右两半分别贴在原位置，
     * 两次拼起来正好是整张图 —— 左半边亮 = 左手，右半边亮 = 右手。
     */
    private fun drawFlatDrum(g: GuiGraphics, player: Int) {
        val ox = sx(TaikoGameLayout.TAIKO_X)
        val oy = sx(TaikoGameLayout.TAIKO_Y + TaikoGameLayout.playerYOffset(player))
        val w = sx(180)
        val h = sx(200)

        TexDraw.full(g, TaikoGameTextures.drumBase, ox, oy, w, h, 180, 200)

        // 计算四个区各自的渐隐亮度 0f..1f
        val bright = FloatArray(4)
        val now = System.nanoTime()
        for (p in session.padPresses) {
            if (p.player != player) continue
            val age = (now - p.atNanos) / 1_000_000.0
            if (age < 0 || age > PAD_FADE_MS) continue
            // 坠尔要求：**亮起的第一刻就开始减不透明度**，0.5 秒内完全消失。
            val level = (1.0 - age / PAD_FADE_MS).coerceIn(0.0, 1.0)
            // 0 左咔 / 1 右咔 / 2 左咚 / 3 右咚
            val idx = when {
                p.color == NoteColor.KA && p.side == Side.LEFT -> 0
                p.color == NoteColor.KA -> 1
                p.side == Side.LEFT -> 2
                else -> 3
            }
            if (level > bright[idx]) bright[idx] = level.toFloat()
        }

        // 鼓边（Ka）：区域 0 左、1 右
        // 用 g.fill 按轮廓段绘制 —— GUI 的 blit 不认贴图 alpha，
        // 但 fill 的顶点色 alpha 完全生效（已由字节码验证）。
        for (i in 0..1) {
            val level = bright[i]
            if (level <= 0f) continue
            DrumHighlight.drawKa(g, ox, oy, w, h, level, leftHalf = i == 0)
        }
        // 鼓面（Don）：区域 2 左、3 右
        for (i in 0..1) {
            val level = bright[2 + i]
            if (level <= 0f) continue
            DrumHighlight.drawDon(g, ox, oy, w, h, level, leftHalf = i == 0)
        }
    }

    private companion object {
        /** 平面太鼓渐隐时长（毫秒）—— 坠尔要求 0.5 秒内完全消失 */
        const val PAD_FADE_MS = 300.0

        /**
         * `Breaking.png` 6 帧里气球 bbox 的中心 X（单位：420 帧内像素）。
         *
         * 气球是**向右长大**的，中心从 134 漂到 180 ——
         * 不做补偿的话，气球会边变大边往右下跑（坠尔截图里的偏移）。
         * 数值由 alpha 通道实测（两套贴图取平均）。
         */
        val FRAME_CX = intArrayOf(135, 150, 150, 163, 170, 181)

        /** 同上，中心 Y —— 基本稳定在 210 附近 */
        val FRAME_CY = intArrayOf(216, 211, 211, 210, 211, 209)
    }

    // ================= 判定文字 / 调试 =================

    private fun drawJudgeText(g: GuiGraphics, judgeNow: Double) {
        val r = session.lastResult ?: return
        val age = judgeNow - session.lastResultAtMs
        if (age < 0 || age > 700) return
        val text = when (r.judgment) {
            Judgment.PERFECT -> "良"
            Judgment.GOOD -> "可"
            Judgment.POOR -> "不可"
            Judgment.MISS -> "不可"
        }
        val c = when (r.judgment) {
            Judgment.PERFECT -> 0xFFFFD24A.toInt()
            Judgment.GOOD -> 0xFFFFFFFF.toInt()
            Judgment.POOR -> 0xFFAAAAAA.toInt()
            Judgment.MISS -> 0xFFFF5555.toInt()
        }
        // 淡出靠把 alpha 直接算进颜色里（drawString 支持带 alpha 的颜色值），
        // 不用 TexDraw.tinted —— 那个对 blit 无效。
        val fade = if (age > 500) ((700 - age) / 200.0).coerceIn(0.0, 1.0) else 1.0
        val x = sx(TaikoGameLayout.JUDGE_X)
        val y = sx(TaikoGameLayout.JUDGE_Y)
        val alphaBits = (fade * 255).toInt().coerceIn(0, 255) shl 24
        val fadedColor = alphaBits or (c and 0x00FFFFFF)
        g.drawString(font, text, x, y, fadedColor)

        // 调试：早/晚多少 ms（坠尔要求保留）
        val nt = r.noteTimeMs ?: return
        val off = session.lastResultAtMs - nt
        if (abs(off) > 400) return
        val sign = if (off >= 0) "+" else "−"
        val col = if (abs(off) <= 25) 0xFFFFD24A.toInt() else 0xFF999999.toInt()
        g.drawString(font, "$sign${"%.1f".format(abs(off))}ms", x, y + 14, col)
    }

    /**
     * 魂条（血条）。
     *
     * ## 贴图与坐标（GameConfig.ini）
     * ```
     * Game_Gauge_X = 719,719   Game_Gauge_Y = 208,796
     * Game_Gauge_Rect = 0,0,1050,76
     * ```
     * `gauge_base.png` 是底，`gauge_fill.png` 是填充 —— 两张都是 1050×112，
     * 但可见区域只有前 76 像素高。
     *
     * ## 为什么按宽度裁贴图而不按 alpha 渐变
     * 血条是**从左往右填**，直接缩窄 `blit` 的目标宽度 + 源宽度即可，
     * 不涉及透明度，`blit` 的 `POSITION_TEX` 顶点格式没有影响。
     */
    private fun drawGauge(g: GuiGraphics) {
        val gx = sx(TaikoGameLayout.GAUGE_X)
        val gy = sx(TaikoGameLayout.GAUGE_Y)
        val gw = sx(TaikoGameLayout.GAUGE_W)
        val gh = sx(TaikoGameLayout.GAUGE_H)

        // 底
        TexDraw.sub(
            g, TaikoGameTextures.gaugeBase,
            gx, gy, gw, gh,
            0, 0, 1050, 76, 1050, 112,
        )

        // 填充（按百分比裁宽度）
        val pct = (session.judge.gauge / 100.0).coerceIn(0.0, 1.0)
        if (pct <= 0.0) return
        val fillSrcW = (1050 * pct).toInt()
        val fillDstW = (gw * pct).toInt()
        if (fillSrcW <= 0 || fillDstW <= 0) return
        TexDraw.sub(
            g, TaikoGameTextures.gaugeFill,
            gx, gy, fillDstW, gh,
            0, 0, fillSrcW, 76, 1050, 112,
        )
        // 通关线标记（norma，一条细竖线）
        val normaX = gx + (gw * (session.judge.norma / 100.0)).toInt()
        g.fill(normaX - 1, gy, normaX + 1, gy + gh, 0xCCFFFFFF.toInt())
    }

    private fun drawComboAndScore(g: GuiGraphics) {
        val combo = session.judge.currentCombo
        if (combo > 0) {
            g.drawString(
                font, combo.toString(),
                sx(TaikoGameLayout.COMBO_X), sx(TaikoGameLayout.COMBO_Y),
                0xFFFFD24A.toInt(),
            )
        }
        g.drawString(
            font, session.judge.currentScore.toString(),
            sx(TaikoGameLayout.SCORE_X), sx(TaikoGameLayout.SCORE_Y),
            0xFFFFFFFF.toInt(),
        )
    }

    /** 调试信息（坠尔要求保留） */
    private fun drawDebug(g: GuiGraphics, now: Double) {
        var y = 4
        g.drawString(font, "谱面 ${"%.0f".format(now)}ms", 4, y, 0xFF88FF88.toInt()); y += 10
        g.drawString(font, "音频 ${"%.0f".format(session.clock.songPositionMs)}ms", 4, y, 0xFF88FF88.toInt()); y += 10
        g.drawString(font, "目 ${session.clock.visualOffsetMs.toInt()} 音 ${session.clock.audioOffsetMs.toInt()}", 4, y, 0xFF888888.toInt()); y += 10
        g.drawString(font, "分数 ${session.judge.currentScore}  连击 ${session.judge.currentCombo}", 4, y, 0xFFFFD24A.toInt()); y += 10
        val st = session.audioStatus
        if (st.isNotEmpty()) g.drawString(font, st, 4, y, 0xFFFF6666.toInt())
    }

    private fun lowerBound(notes: List<Note>, t: Double): Int {
        var lo = 0
        var hi = notes.size
        while (lo < hi) {
            val m = (lo + hi) ushr 1
            if (notes[m].timeMs < t) lo = m + 1 else hi = m
        }
        return lo
    }

    override fun isPauseScreen(): Boolean = false

    override fun onClose() {
        session.stop()
        minecraft?.setScreen(previous ?: SongSelectScreen(null))
    }

    override fun keyPressed(keyCode: Int, scanCode: Int, modifiers: Int): Boolean {
        // ESC：暂停 / 继续（不退出）
        if (keyCode == 256) {
            if (session.isPaused) session.resume() else session.pause()
            return true
        }
        // 暂停时按 Enter 结束本次演奏回选曲
        if (session.isPaused && (keyCode == 257 || keyCode == 335)) {
            session.stop()
            minecraft?.setScreen(previous ?: SongSelectScreen(null))
            return true
        }
        return super.keyPressed(keyCode, scanCode, modifiers)
    }

    /** 结算跳转（每帧检查一次，只在 DONE 时触发一次） */
    private fun checkFinish() {
        if (session.isDone && !resultShown) {
            resultShown = true
            val prev = previous
            minecraft?.setScreen(
                ResultScreen(
                    judge = session.judge,
                    assisted = session.autoPlay,
                    songTitle = session.songTitle,
                    difficultyName = session.difficultyName,
                    course = session.chart.course,
                    level = session.chart.level,
                    previous = prev,
                ),
            )
        }
    }

    private var resultShown = false
}
