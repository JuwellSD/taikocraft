package top.drawtwice.taikocraft.judge

/**
 * 官方太鼓达人的结算评价。
 *
 * ## 通关状态（OpenTaiko `EClearStatus`）
 * | 值 | 名称 | 条件 |
 * |---|---|---|
 * | 0 | 未通关 | 血条未达标记 |
 * | 1 | 辅助通关 | 开了辅助/自动 |
 * | 2 | 通关 | 血条达标 |
 * | 3 | 全连（FC） | 无 Miss、无地雷 |
 * | 4 | 全良（Perfect） | 无 Miss、无地雷、且无「可」 |
 *
 * ## 分数等级（OpenTaiko `CActImplScoreRank`）
 * 按总分判定，7 档：
 * | 值 | 名称 | 阈值 |
 * |---|---|---|
 * | 0 | 未取得 | < 500000 |
 * | 1 | 白粋 | ≥ 500000 |
 * | 2 | 銅粋 | ≥ 600000 |
 * | 3 | 銀粋 | ≥ 700000 |
 * | 4 | 金雅 | ≥ 800000 |
 * | 5 | 桃雅 | ≥ 900000 |
 * | 6 | 紫雅 | ≥ 950000 |
 * | 7 | 虹極 | = 理论满分 |
 */
object ResultGrade {

    /** 通关状态 */
    enum class ClearStatus(val displayName: String) {
        NOT_CLEARED("未通关"),
        ASSISTED("辅助通关"),
        CLEARED("通关"),
        FULL_COMBO("全连"),
        PERFECT("全良"),
    }

    /** 分数等级（粋 / 雅 / 極） */
    enum class ScoreRank(val displayName: String, val shortName: String) {
        NONE("未取得", "—"),
        WHITE_SUI("白粋", "粋"),
        COPPER_SUI("銅粋", "粋"),
        SILVER_SUI("銀粋", "粋"),
        GOLD_GA("金雅", "雅"),
        PEACH_GA("桃雅", "雅"),
        PURPLE_GA("紫雅", "雅"),
        RAINBOW_KYOKU("虹極", "極"),
    }

    /**
     * 分数等级阈值（下标 = 档位 - 1）。
     *
     * 来源：`CActImplScoreRank.Activate`
     * `{ 500000, 600000, 700000, 800000, 900000, 950000, maxScore }`
     */
    private val THRESHOLDS = intArrayOf(
        500_000, 600_000, 700_000, 800_000, 900_000, 950_000,
    )

    /**
     * 计算分数等级。
     *
     * @param score    实际得分
     * @param maxScore 该谱面的理论满分（用于虹極判定）
     */
    fun scoreRank(score: Long, maxScore: Int): ScoreRank {
        val s = score.toInt()
        if (s < 500_000) return ScoreRank.NONE
        var rank = ScoreRank.WHITE_SUI
        for ((i, threshold) in THRESHOLDS.withIndex()) {
            if (s >= threshold) {
                rank = ScoreRank.entries[i + 1]
            }
        }
        // 虹極：达到理论满分
        if (maxScore > 0 && s >= maxScore) return ScoreRank.RAINBOW_KYOKU
        return rank
    }

    /**
     * 计算通关状态。
     *
     * @param cleared      血条是否达标
     * @param assisted     是否开了辅助（自动演奏等）
     * @param missCount    不可 + Miss 总数
     * @param goodCount    「可」的数量
     * @param boomCount    地雷数（暂不支持，传 0）
     */
    fun clearStatus(
        cleared: Boolean,
        assisted: Boolean,
        missCount: Int,
        goodCount: Int,
        boomCount: Int = 0,
    ): ClearStatus {
        if (!cleared) return ClearStatus.NOT_CLEARED
        if (assisted) return ClearStatus.ASSISTED
        if (missCount == 0 && boomCount == 0) {
            return if (goodCount == 0) ClearStatus.PERFECT else ClearStatus.FULL_COMBO
        }
        return ClearStatus.CLEARED
    }
}
