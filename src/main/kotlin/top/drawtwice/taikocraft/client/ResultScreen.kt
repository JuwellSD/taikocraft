package top.drawtwice.taikocraft.client

import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component
import top.drawtwice.taikocraft.judge.JudgeEngine
import top.drawtwice.taikocraft.judge.ResultGrade

/**
 * 结算画面。
 *
 * ## 评价体系（官方太鼓达人）
 *
 * **通关状态（王冠）**
 * | 图标 | 状态 | 条件 |
 * |---|---|---|
 * | ⬜ 白 | 未通关 | 未达标 |
 * | 🟥 赤 | 通关 | 血条达标 |
 * | 🟨 金 | 全连 FC | 无「不可」/Miss |
 * | 🌈 虹 | 全良 Perfect | 无「不可」/Miss 且无「可」 |
 *
 * **分数等级（粋 / 雅 / 極）**
 * | 名称 | 阈值 |
 * |---|---|
 * | 白粋 | 500000 |
 * | 銅粋 | 600000 |
 * | 銀粋 | 700000 |
 * | 金雅 | 800000 |
 * | 桃雅 | 900000 |
 * | 紫雅 | 950000 |
 * | 虹極 | 理论满分 |
 */
class ResultScreen(
    private val judge: JudgeEngine,
    private val assisted: Boolean,
    private val previous: Screen? = null,
) : TaikoScreenBase(Component.literal("结算")) {

    private val clearStatus: ResultGrade.ClearStatus = ResultGrade.clearStatus(
        cleared = true,          // 暂不实现血条，默认达标
        assisted = assisted,
        missCount = judge.poorCount + judge.missCount,
        goodCount = judge.goodCount,
    )

    private val scoreRank: ResultGrade.ScoreRank =
        ResultGrade.scoreRank(judge.currentScore, judge.maxScore)

    override fun renderBackdrop(g: GuiGraphics) {
        g.fill(0, 0, width, height, 0xFF0A0A10.toInt())
    }

    override fun renderContent(g: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {
        val s = width / 1920f
        fun px(v: Int) = (v * s).toInt()

        val cx = width / 2
        var y = px(120)

        // ---- 标题 ----
        g.drawCenteredString(font, "演奏结果", cx, y, 0xFFFFFFFF.toInt())
        y += px(70)

        // ---- 分数 ----
        val scoreText = String.format("%,d", judge.currentScore)
        g.drawCenteredString(font, scoreText, cx, y, 0xFFFFD24A.toInt())
        y += px(50)

        // ---- 分数等级（粋 / 雅 / 極）----
        val rankColor = when (scoreRank) {
            ResultGrade.ScoreRank.NONE -> 0xFF666666.toInt()
            ResultGrade.ScoreRank.WHITE_SUI -> 0xFFFFFFFF.toInt()
            ResultGrade.ScoreRank.COPPER_SUI -> 0xFFC87941.toInt()
            ResultGrade.ScoreRank.SILVER_SUI -> 0xFFC0C0C8.toInt()
            ResultGrade.ScoreRank.GOLD_GA -> 0xFFFFD24A.toInt()
            ResultGrade.ScoreRank.PEACH_GA -> 0xFFFF9EC4.toInt()
            ResultGrade.ScoreRank.PURPLE_GA -> 0xFFB978E8.toInt()
            ResultGrade.ScoreRank.RAINBOW_KYOKU -> 0xFF7FE8FF.toInt()
        }
        g.drawCenteredString(font, scoreRank.displayName, cx, y, rankColor)
        y += px(50)

        // ---- 通关状态（王冠）----
        val crown = when (clearStatus) {
            ResultGrade.ClearStatus.NOT_CLEARED -> "⬜ 未通关"
            ResultGrade.ClearStatus.ASSISTED -> "🟦 辅助通关"
            ResultGrade.ClearStatus.CLEARED -> "🟥 通关"
            ResultGrade.ClearStatus.FULL_COMBO -> "🟨 全连"
            ResultGrade.ClearStatus.PERFECT -> "🌈 全良"
        }
        g.drawCenteredString(font, crown, cx, y, 0xFFFFFFFF.toInt())
        y += px(80)

        // ---- 判定统计 ----
        val lh = px(34)
        val leftX = cx - px(300)
        g.drawString(font, "良  ${judge.perfectCount}", leftX, y, 0xFFFFD24A.toInt())
        g.drawString(font, "可  ${judge.goodCount}", leftX + px(200), y, 0xFFFFFFFF.toInt())
        g.drawString(font, "不可 ${judge.poorCount}", leftX + px(400), y, 0xFFAAAAAA.toInt())
        y += lh
        g.drawString(font, "最大连击  ${judge.maxComboSeen}", leftX, y, 0xFF7FE87F.toInt())
        g.drawString(font, "理论满分  ${String.format("%,d", judge.maxScore)}", leftX + px(400), y, 0xFF888888.toInt())

        // ---- 底部提示 ----
        g.drawCenteredString(
            font, "Enter / ESC 返回选曲",
            cx, height - px(80), 0xFF888888.toInt(),
        )
    }

    override fun keyPressed(keyCode: Int, scanCode: Int, modifiers: Int): Boolean {
        when (keyCode) {
            257, 335, 256 -> {
                minecraft?.setScreen(previous ?: SongSelectScreen(null))
                return true
            }
        }
        return super.keyPressed(keyCode, scanCode, modifiers)
    }

    override fun isPauseScreen(): Boolean = false
}
