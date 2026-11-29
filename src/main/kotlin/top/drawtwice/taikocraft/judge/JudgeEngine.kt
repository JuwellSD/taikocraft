package top.drawtwice.taikocraft.judge

import top.drawtwice.taikocraft.chart.BalloonSegment
import top.drawtwice.taikocraft.chart.Chart
import top.drawtwice.taikocraft.chart.Note
import top.drawtwice.taikocraft.chart.NoteColor
import top.drawtwice.taikocraft.chart.RollSegment
import kotlin.math.abs
import kotlin.math.ceil

/**
 * 判定引擎（纯逻辑）。
 *
 * 计分（SCOREMODE 2）：良 300 / 可 100 / 不可 50，大音符 ×2。
 * 同侧 20ms 冷却防连打误触。
 */
class JudgeEngine(
    private val chart: Chart,
    private val config: JudgeConfig = JudgeConfig(),
) {
    private val notes: List<Note> = chart.notes.sortedBy { it.timeMs }
    private val rolls: List<RollSegment> = chart.rolls.sortedBy { it.startMs }
    private val balloons: List<BalloonSegment> = chart.balloons.sortedBy { it.startMs }

    private val judged = BooleanArray(notes.size)
    private var advanceCursor = 0
    private val balloonHits = IntArray(balloons.size)

    // ================= 官方 100 万分制（OpenTaiko TYPE-B / 太鼓达人标准）=================
    //
    // 来源：OpenTaiko `CStagePlayScreenCommon.GetAddScoreGen4ShinUchi`：
    // ```
    // base = ceil((1000000 - 气球数×100 - 连打毫秒×16.6/1000×100) / 总音符数 / 10) × 10
    // ```
    // 然后每命中一个音符得 base 分：
    //   良 = base，可 = base/2，不可 = base/4
    // 气球每次 100 分，连打按 16.6 次/秒 × 100 分。
    // 总分上限 1000000。

    /** 连打每秒得分次数（官方 16.6） */
    private val rollPerSec = 16.6

    /** 连打总时长（毫秒） */
    private val totalRollMs: Double =
        rolls.sumOf { it.durationMs }

    /** 气球总需求点击数 */
    private val totalBalloonHits: Int =
        balloons.sumOf { it.requiredHits }

    /**
     * 每个音符的基础分（官方算法）。
     *
     * `base = ceil((1000000 - 气球分 - 连打分) / 音符数 / 10) * 10`
     */
    val baseScorePerNote: Int = run {
        if (notes.isEmpty()) return@run 0
        val balloonScore = totalBalloonHits * 100.0
        val rollScore = rollPerSec * totalRollMs / 1000.0 * 100.0
        val remain = (1000000.0 - balloonScore - rollScore).coerceAtLeast(0.0)
        (ceil(remain / notes.size / 10.0) * 10).toInt()
    }

    /** 理论满分（官方 `GetCeilingGen4ShinUchiScore`，至少 1000000） */
    val maxScore: Int = maxOf(
        1000000,
        baseScorePerNote * notes.size +
            totalBalloonHits * 100 +
            (ceil(rollPerSec * totalRollMs / 1000.0 / 10.0) * 100 * 10).toInt(),
    )

    /**
     * 气球状态（坠尔要求的行为）：
     * - [BalloonState.IDLE] 还没到判定点，正在飞过来
     * - [BalloonState.HELD] 到判定点停住，等玩家点击（或时间到飞走）
     * - [BalloonState.POPPING] 玩家点够了，正在爆开
     * - [BalloonState.FLED] 时间到没点够，飞走了
     */
    enum class BalloonState { IDLE, HELD, POPPING, FLED }

    private val balloonStates = Array(balloons.size) { BalloonState.IDLE }
    private val balloonPopAtMs = DoubleArray(balloons.size) { -1.0 }

    fun balloonStateOf(i: Int): BalloonState =
        if (i in balloonStates.indices) balloonStates[i] else BalloonState.IDLE

    fun balloonPopAtOf(i: Int): Double =
        if (i in balloonPopAtMs.indices) balloonPopAtMs[i] else -1.0

    fun balloonIndexOf(b: BalloonSegment): Int = balloons.indexOf(b)

    private val pendingBig = HashMap<Int, PendingBig>()
    private val lastPressAt = HashMap<Side, Double>()

    /**
     * 连打变红等级（每条连打独立）。
     *
     * 官方逻辑（`CStagePlayScreenCommon.tRollProcess`）：
     * ```
     * 每打中一下： RollEffectLevel += 10（上限 100）
     *              RollInputTime = 150ms（满 100 时 = 1500ms）
     * 计时到点：   每帧 RollEffectLevel -= 1（60fps）
     * ```
     * 颜色（`CStagePlayDrumsScreen`）：
     * ```
     * f = 1 - 0.95 * (RollEffectLevel / 100)
     * R = 1, G = B = f      // 越红 = f 越小
     * ```
     */
    private val rollEffectLevel = IntArray(rolls.size)
    /** 每条连打的衰减计时（谱面毫秒，到 0 时开始掉等级） */
    private val rollInputTime = DoubleArray(rolls.size)
    /** 每条连打的连续击打数（显示用） */
    private val rollHitCount = IntArray(rolls.size)

    fun rollEffectOf(index: Int): Int =
        if (index in rollEffectLevel.indices) rollEffectLevel[index] else 0

    fun rollHitCountOf(index: Int): Int =
        if (index in rollHitCount.indices) rollHitCount[index] else 0

    /**
     * 连打变红的着色因子（1.0 = 原色，0.05 = 最红）。
     */
    fun rollTintFactor(index: Int): Float {
        val level = rollEffectOf(index).coerceIn(0, 100)
        return (1.0 - 0.95 * level / 100.0).toFloat()
    }

    private var combo = 0
    private var maxCombo = 0
    private var score = 0L

    // ================= 魂条（官方 Normal 魂条）=================
    //
    // 来源：OpenTaiko `CActPlayGaugeCommon.Init` + `HGaugeMethods`
    //
    // ```
    // gaugeRate   = fGaugeMaxRate[等级段]      // 1~7:70.7  8:70  9+:75
    // maxCombo    = 音符数 × gaugeRate / 100  // 打满魂条所需的「良」数
    // 每良增量    = 100 / maxCombo
    // 每可增量    = 每良增量 × 0.5
    // 每不可减量  = 每良增量 × damageRate      // 等级 ≤8: 0.625  等级 ≥9: 2.0
    // ```
    //
    // 通关线 `norma`（等级优先于难度）：
    // ```
    // 等级 11 → 88   等级 12 → 92   等级 13+ → 96
    // 否则按难度：Easy 60 / Normal 70 / Hard 70 / Oni 80 / Edit 80
    // ```

    /** 打满魂条的音符比例（OpenTaiko `fGaugeMaxRate`） */
    private val gaugeRate: Double = when {
        chart.level <= 7 -> 70.7
        chart.level == 8 -> 70.0
        else -> 75.0
    }

    /** 不可的扣血倍率（等级 ≥9 翻三倍多） */
    private val damageRate: Double = if (chart.level >= 9) 2.0 else 0.625

    /** 一个「良」增加的魂条百分比 */
    private val gaugePerNote: Double =
        if (notes.isEmpty()) 0.0 else 100.0 / (notes.size * gaugeRate / 100.0)

    /** 通关线（魂条百分比） */
    val norma: Double = when {
        chart.level >= 13 -> 96.0
        chart.level == 12 -> 92.0
        chart.level == 11 -> 88.0
        chart.course == 0 -> 60.0
        chart.course >= 3 -> 80.0
        else -> 70.0
    }

    /** 当前魂条值 0..100 */
    var gauge: Double = 0.0
        private set

    /** 演奏结束时的通关判定（按当前魂条） */
    val isCleared: Boolean get() = gauge >= norma

    // ================= 结算统计（官方评价用）=================
    /** 「良」的数量 */
    var perfectCount = 0
        private set
    /** 「可」的数量 */
    var goodCount = 0
        private set
    /** 「不可」的数量 */
    var poorCount = 0
        private set
    /** 完全没打到的数量 */
    var missCount = 0
        private set
    /** 连打总击打次数（结算显示用） */
    var rollCount = 0
        private set
    /** 气球爆开的数量（结算显示用） */
    var balloonPopCount = 0
        private set

    val currentCombo: Int get() = combo
    val maxComboSeen: Int get() = maxCombo
    val currentScore: Long get() = score

    private data class PendingBig(val firstTimeMs: Double, val color: NoteColor, val judgment: Judgment)

    fun press(event: InputEvent): JudgeResult? {
        val last = lastPressAt[event.side]
        if (last != null && event.timeMs - last < 20.0) return null
        lastPressAt[event.side] = event.timeMs

        tryCompleteBig(event)?.let { return it }

        // 连打：每下 100 分（官方按 ~16.6 次/秒累计，手感上等价），**不加连击**
        rolls.firstOrNull { event.timeMs in it.startMs..it.endMs }?.let { roll ->
            score += 100
            rollCount++
            val ri = rolls.indexOf(roll)
            if (ri >= 0) {
                rollEffectLevel[ri] = (rollEffectLevel[ri] + 10).coerceAtMost(100)
                // 满 100 后保持 1500ms，否则 150ms
                rollInputTime[ri] = if (rollEffectLevel[ri] >= 100) 1500.0 else 150.0
                rollHitCount[ri]++
            }
            return JudgeResult(
                Judgment.PERFECT, null, event.color, roll.big, fromRollOrBalloon = true,
                side = event.side, player = roll.player,
            )
        }

        // 气球：只在 HELD 状态（到达判定点后停住）才接受点击
        run {
            val bi = balloons.indexOfFirst { event.timeMs in it.startMs..it.endMs }
            if (bi >= 0) {
                val b = balloons[bi]
                if (balloonStates[bi] == BalloonState.HELD) {
                    if (balloonHits[bi] < b.requiredHits) {
                        balloonHits[bi]++
                        score += 100
                        // 点够了 → 进入爆开状态
                        if (balloonHits[bi] >= b.requiredHits) {
                            balloonStates[bi] = BalloonState.POPPING
                            balloonPopAtMs[bi] = event.timeMs
                            balloonPopCount++
                        }
                        return JudgeResult(
                            Judgment.PERFECT, null, NoteColor.DON, false, fromRollOrBalloon = true,
                            balloonHits = balloonHits[bi], balloonRequired = b.requiredHits,
                            side = event.side, player = b.player,
                        )
                    }
                }
                // IDLE / POPPING / FLED 状态下点击气球 -> 无反应（不消耗，不影响别的判定）
            }
        }

        // 只匹配**同色**音符。
        // 打错颜色 = **完全无反应**（音符不动、不判、不断连击）——
        // 这是太鼓达人原版行为。OpenTaiko 有「严格模式」会把错色判不可，
        // 此项留待设置里将来加开关。
        val best = findBest(event.timeMs, event.color) ?: return null
        val (idx, delta) = best
        val note = notes[idx]
        val d = abs(delta)
        val judgment = when {
            d <= config.perfectMs -> Judgment.PERFECT
            d <= config.goodMs -> Judgment.GOOD
            d <= config.poorMs -> Judgment.POOR
            else -> return null
        }
        judged[idx] = true
        val result = JudgeResult(
            judgment, note.timeMs, note.color, note.big, bigCompleted = !note.big,
            side = event.side, player = note.player,
        )
        if (note.big) pendingBig[idx] = PendingBig(event.timeMs, note.color, judgment)
        register(result, note)
        return result
    }

    private fun tryCompleteBig(event: InputEvent): JudgeResult? {
        if (pendingBig.isEmpty()) return null
        for ((idx, p) in pendingBig.entries.toList()) {
            if (p.color != event.color) continue
            if (event.timeMs - p.firstTimeMs > config.bigPairWindowMs) continue
            pendingBig.remove(idx)
            val note = notes[idx]
            val r = JudgeResult(
                p.judgment, note.timeMs, note.color, true, bigCompleted = true,
                side = event.side, player = note.player,
            )
            register(r, note)
            return r
        }
        return null
    }

    /** 在判定窗口内找最近的**同色**未判定音符 */
    private fun findBest(timeMs: Double, color: NoteColor): Pair<Int, Double>? {
        var bestIdx = -1
        var bestDelta = Double.MAX_VALUE
        var i = lowerBound(timeMs - config.poorMs)
        while (i < notes.size) {
            val n = notes[i]
            if (n.timeMs > timeMs + config.poorMs) break
            if (!judged[i] && n.color == color) {
                val d = timeMs - n.timeMs
                if (abs(d) < abs(bestDelta)) { bestDelta = d; bestIdx = i }
            }
            i++
        }
        return if (bestIdx < 0) null else bestIdx to bestDelta
    }

    /**
     * 找判定窗口内最近的**异色**未判定音符 —— 保留给将来的「严格模式」使用。
     * 默认不启用：打错色应当完全无反应。
     */
    @Suppress("unused")
    private fun findWrongColor(timeMs: Double, color: NoteColor): Int? {
        var bestIdx = -1
        var bestDelta = Double.MAX_VALUE
        var i = lowerBound(timeMs - config.poorMs)
        while (i < notes.size) {
            val n = notes[i]
            if (n.timeMs > timeMs + config.poorMs) break
            if (!judged[i] && n.color != color) {
                val d = abs(timeMs - n.timeMs)
                if (d < bestDelta) { bestDelta = d; bestIdx = i }
            }
            i++
        }
        return if (bestIdx < 0) null else bestIdx
    }

    private fun lowerBound(target: Double): Int {
        var lo = 0; var hi = notes.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (notes[mid].timeMs < target) lo = mid + 1 else hi = mid
        }
        return lo
    }

    /** 上次 advanceTo 的谱面时间（用于按真实时间差衰减，不能假设 60fps） */
    private var lastAdvanceMs = -1.0

    fun advanceTo(timeMs: Double) {
        while (advanceCursor < notes.size) {
            val i = advanceCursor
            if (notes[i].timeMs + config.poorMs >= timeMs) break
            advanceCursor++
            if (judged[i]) continue
            judged[i] = true
            pendingBig.remove(i)
            combo = 0
            missCount++
        }

        // 连打变红衰减。
        //
        // 官方是 60fps 下每帧 -1；这里是 MC，帧率可能 60 也可能 200+，
        // 所以按**真实经过时间**折算：每 16.67ms 掉 1 级。
        // RollInputTime 是「保持多久不掉」的窗口，窗口没走完就不掉。
        val dt = if (lastAdvanceMs < 0) 0.0 else (timeMs - lastAdvanceMs).coerceIn(0.0, 200.0)
        lastAdvanceMs = timeMs
        if (dt > 0.0) {
            for (i in rollEffectLevel.indices) {
                if (rollEffectLevel[i] <= 0) continue
                if (rollInputTime[i] > 0.0) {
                    rollInputTime[i] -= dt
                    if (rollInputTime[i] > 0.0) continue
                    // 窗口刚好走完，多余的时间用来衰减
                    val overflow = -rollInputTime[i]
                    rollInputTime[i] = 0.0
                    val steps = (overflow / 16.67).toInt()
                    if (steps > 0) rollEffectLevel[i] = (rollEffectLevel[i] - steps).coerceAtLeast(0)
                } else {
                    val steps = (dt / 16.67).toInt()
                    if (steps > 0) rollEffectLevel[i] = (rollEffectLevel[i] - steps).coerceAtLeast(0)
                }
            }
        }

        // 气球状态迁移
        for (i in balloons.indices) {
            val b = balloons[i]
            when (balloonStates[i]) {
                BalloonState.IDLE ->
                    // 到达判定点 → 停住等点击
                    if (timeMs >= b.startMs) balloonStates[i] = BalloonState.HELD
                BalloonState.HELD ->
                    // 时间到还没点够 → 飞走（一下没点也一样）
                    if (timeMs > b.endMs) balloonStates[i] = BalloonState.FLED
                BalloonState.POPPING -> {
                    // 爆开动画 500ms 后结束
                    if (timeMs > balloonPopAtMs[i] + 500.0) balloonStates[i] = BalloonState.FLED
                }
                BalloonState.FLED -> { /* 终态 */ }
            }
        }
    }

    private fun register(r: JudgeResult, note: Note) {
        // 官方 100 万分制：良 = base，可 = base/2，不可 = 0
        when (r.judgment) {
            Judgment.PERFECT -> {
                combo++
                perfectCount++
                score += if (note.big && r.bigCompleted) baseScorePerNote * 2 else baseScorePerNote
                gauge = (gauge + gaugePerNote).coerceAtMost(100.0)
            }
            Judgment.GOOD -> {
                combo++
                goodCount++
                score += (baseScorePerNote / 2) * if (note.big) 2 else 1
                gauge = (gauge + gaugePerNote * 0.5).coerceAtMost(100.0)
            }
            // 不可 → **断连击**、得 0 分（官方）
            Judgment.POOR -> {
                combo = 0
                poorCount++
                gauge = (gauge - gaugePerNote * damageRate).coerceAtLeast(0.0)
            }
            Judgment.MISS -> {
                combo = 0
                missCount++
                // 完全没打到 = 魂条也扣（与不可同量）
                gauge = (gauge - gaugePerNote * damageRate).coerceAtLeast(0.0)
            }
        }
        maxCombo = maxOf(maxCombo, combo)
    }

    fun notesSnapshot(): List<Note> = notes
    fun isJudged(i: Int): Boolean = i in judged.indices && judged[i]

    /** 是否所有音符都已结算（advanceCursor 走到底） */
    fun allSettled(): Boolean = advanceCursor >= notes.size
    fun balloonHitsOf(b: BalloonSegment): Int = balloons.indexOf(b).let { if (it >= 0) balloonHits[it] else 0 }
}
