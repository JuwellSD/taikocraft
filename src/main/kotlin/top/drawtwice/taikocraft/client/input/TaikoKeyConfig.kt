package top.drawtwice.taikocraft.client.input

import com.mojang.blaze3d.platform.InputConstants
import top.drawtwice.taikocraft.chart.NoteColor
import top.drawtwice.taikocraft.judge.Side

/**
 * 键位方案。
 *
 * | 方案 | 左咔（鼓边） | 左咚（鼓面） | 右咚（鼓面） | 右咔（鼓边） |
 * |---|---|---|---|---|
 * | 新手 | D | F | J | K |
 * | 老手 | R | F | J | I |
 * | 自定义 | 玩家自定 | | | |
 *
 * 即「鼓面固定 F / J，鼓边新手用 D / K、老手用 R / I」。
 */
enum class KeyScheme(val displayName: String) {
    BEGINNER("新手键位（鼓面 F J / 鼓边 D K）"),
    EXPERT("老手键位（鼓面 F J / 鼓边 R I）"),
    CUSTOM("自定义");

    companion object {
        fun fromName(n: String?): KeyScheme = entries.firstOrNull { it.name.equals(n, true) } ?: BEGINNER
    }
}

data class TaikoKeys(
    val leftDon: Int, val leftKa: Int, val rightDon: Int, val rightKa: Int,
) {
    fun toColorSide(key: Int): Pair<NoteColor, Side>? = when (key) {
        leftDon -> NoteColor.DON to Side.LEFT
        leftKa -> NoteColor.KA to Side.LEFT
        rightDon -> NoteColor.DON to Side.RIGHT
        rightKa -> NoteColor.KA to Side.RIGHT
        else -> null
    }

    companion object {
        private const val D = 68
        private const val F = 70
        private const val I = 73
        private const val J = 74
        private const val K = 75
        private const val R = 82

        fun of(scheme: KeyScheme): TaikoKeys = when (scheme) {
            KeyScheme.BEGINNER -> TaikoKeys(leftDon = F, leftKa = D, rightDon = J, rightKa = K)
            KeyScheme.EXPERT -> TaikoKeys(leftDon = F, leftKa = R, rightDon = J, rightKa = I)
            KeyScheme.CUSTOM -> TaikoKeys(leftDon = F, leftKa = D, rightDon = J, rightKa = K)
        }

        fun keyName(glfwKey: Int): String =
            runCatching { InputConstants.getKey(glfwKey, -1).displayName.string }.getOrDefault("键$glfwKey")
    }
}

/** 运行时键位（由设置修改） */
object TaikoKeyConfig {
    var scheme: KeyScheme = KeyScheme.BEGINNER
    var mapping: TaikoKeys = TaikoKeys.of(KeyScheme.BEGINNER)

    fun apply(scheme: KeyScheme) {
        this.scheme = scheme
        mapping = TaikoKeys.of(scheme)
    }
}
