package top.drawtwice.taikocraft.client

import net.minecraft.client.gui.GuiGraphics
import kotlin.math.roundToInt

/**
 * 平面鼓的四个判定区高亮。
 *
 * ## 为什么不用贴图
 * MC 1.21.1 的 `GuiGraphics.blit` 走 `RenderType.guiTextured()`，顶点格式只有
 * `POSITION_TEX`（**不含 COLOR**），所以**贴图的 alpha 通道在 GUI 渲染里不生效**。
 * 实测：21 档从全透明到全不透明的精灵表，画出来一模一样；带数字标记测试确认
 * u 偏移正常但颜色不淡。
 *
 * `GuiGraphics.fill(x1,y1,x2,y2,argb)` 把颜色作为**顶点色**传给 buffer
 * （字节码 `fbm.a:(I)Lfbm`，接受 ARGB int），alpha 完全生效。
 *
 * ## 形状数据来源
 * 直接从 `ka.png`（中空环 = 鼓边）/ `don.png`（实心圆 = 鼓面）的 **alpha 通道**
 * 逐行扫描提取，每 2 行合并。格式：
 * ```
 * y, runCount, x1,x2 [, x1,x2 ...]
 * ```
 * 中段的行有 **2 个区间**（左环带 + 右环带），这才是真正的中空环形状。
 */
object DrumHighlight {

    private const val SRC_W = 180
    private const val SRC_H = 200

    /** 鼓面中心的 x（实测，不是 180/2=90） */
    private const val MID_X = 91

    /** 鼓边（ka.png 的中空环），66 行段 */
    private val KA_RUNS = intArrayOf(
        18, 1, 74, 109, 20, 1, 66, 117, 22, 1, 61, 122, 24, 1, 56, 127, 26, 2, 52, 78, 105, 131,
        28, 2, 48, 70, 113, 135, 30, 2, 45, 64, 119, 138, 32, 2, 42, 59, 124, 141, 34, 2, 40, 56,
        127, 143, 36, 2, 38, 52, 131, 145, 38, 2, 35, 49, 134, 148, 40, 2, 33, 47, 136, 150, 42, 2,
        32, 44, 139, 151, 44, 2, 30, 42, 141, 153, 46, 2, 28, 40, 143, 155, 48, 2, 27, 38, 145,
        156, 50, 2, 25, 36, 147, 158, 52, 2, 24, 35, 148, 159, 54, 2, 23, 34, 149, 160, 56, 2, 22,
        32, 151, 161, 58, 2, 21, 31, 152, 162, 60, 2, 20, 30, 153, 163, 62, 2, 19, 29, 154, 164,
        64, 2, 19, 28, 155, 164, 66, 2, 18, 28, 155, 165, 68, 2, 18, 27, 156, 165, 70, 2, 17, 26,
        157, 166, 72, 2, 17, 26, 157, 166, 74, 2, 16, 25, 158, 167, 76, 2, 16, 25, 158, 167, 78, 2,
        16, 25, 158, 167, 80, 2, 16, 25, 158, 167, 82, 2, 16, 24, 159, 167, 84, 2, 16, 24, 159,
        167, 86, 2, 16, 25, 158, 167, 88, 2, 16, 25, 158, 167, 90, 2, 16, 25, 158, 167, 92, 2, 16,
        25, 158, 167, 94, 2, 17, 26, 157, 166, 96, 2, 17, 26, 157, 166, 98, 2, 18, 27, 156, 165,
        100, 2, 18, 28, 155, 165, 102, 2, 19, 28, 155, 164, 104, 2, 19, 29, 154, 164, 106, 2, 20,
        30, 153, 163, 108, 2, 21, 31, 152, 162, 110, 2, 22, 32, 151, 161, 112, 2, 23, 34, 149, 160,
        114, 2, 24, 35, 148, 159, 116, 2, 25, 36, 147, 158, 118, 2, 27, 38, 145, 156, 120, 2, 28,
        40, 143, 155, 122, 2, 30, 42, 141, 153, 124, 2, 32, 44, 139, 151, 126, 2, 33, 47, 136, 150,
        128, 2, 35, 49, 134, 148, 130, 2, 38, 52, 131, 145, 132, 2, 40, 56, 127, 143, 134, 2, 42,
        59, 124, 141, 136, 2, 45, 64, 119, 138, 138, 2, 48, 70, 113, 135, 140, 2, 52, 78, 105, 131,
        142, 1, 56, 127, 144, 1, 61, 122, 146, 1, 66, 117, 148, 1, 74, 109,
    )

    /** 鼓面（don.png 的实心圆），54 行段 */
    private val DON_RUNS = intArrayOf(
        30, 1, 77, 106, 32, 1, 69, 114, 34, 1, 64, 119, 36, 1, 60, 123, 38, 1, 56, 127, 40, 1, 53,
        130, 42, 1, 51, 132, 44, 1, 48, 135, 46, 1, 46, 137, 48, 1, 44, 139, 50, 1, 42, 141, 52, 1,
        40, 143, 54, 1, 39, 144, 56, 1, 38, 145, 58, 1, 36, 147, 60, 1, 35, 148, 62, 1, 34, 149,
        64, 1, 33, 150, 66, 1, 33, 150, 68, 1, 32, 151, 70, 1, 31, 152, 72, 1, 31, 152, 74, 1, 30,
        153, 76, 1, 30, 153, 78, 1, 30, 153, 80, 1, 30, 153, 82, 1, 30, 153, 84, 1, 30, 153, 86, 1,
        30, 153, 88, 1, 30, 153, 90, 1, 30, 153, 92, 1, 30, 153, 94, 1, 31, 152, 96, 1, 31, 152,
        98, 1, 32, 151, 100, 1, 33, 150, 102, 1, 33, 150, 104, 1, 34, 149, 106, 1, 35, 148, 108, 1,
        36, 147, 110, 1, 38, 145, 112, 1, 39, 144, 114, 1, 40, 143, 116, 1, 42, 141, 118, 1, 44,
        139, 120, 1, 46, 137, 122, 1, 48, 135, 124, 1, 51, 132, 126, 1, 53, 130, 128, 1, 56, 127,
        130, 1, 60, 123, 132, 1, 64, 119, 134, 1, 69, 114, 136, 1, 77, 106,
    )

    /** 鼓边颜色（青色） */
    private const val KA_RGB = 0x6FEBFF
    /** 鼓面颜色（红色） */
    private const val DON_RGB = 0xFF6E5A

    /** 画鼓面高亮（实心圆） */
    fun drawDon(g: GuiGraphics, ox: Int, oy: Int, w: Int, h: Int, alpha: Float, leftHalf: Boolean) =
        drawRuns(g, DON_RUNS, ox, oy, w, h, alpha, leftHalf, DON_RGB)

    /** 画鼓边高亮（中空环） */
    fun drawKa(g: GuiGraphics, ox: Int, oy: Int, w: Int, h: Int, alpha: Float, leftHalf: Boolean) =
        drawRuns(g, KA_RUNS, ox, oy, w, h, alpha, leftHalf, KA_RGB)

    /**
     * 按预先提取的区间数据绘制。
     *
     * 每段格式：`y, runCount, x1,x2 [, x1,x2 ...]`
     *
     * @param leftHalf true = 只画 x < MID_X 的部分，false = 只画 x >= MID_X 的部分
     */
    private fun drawRuns(
        g: GuiGraphics,
        data: IntArray,
        ox: Int, oy: Int, w: Int, h: Int,
        alpha: Float, leftHalf: Boolean, rgb: Int,
    ) {
        if (alpha <= 0f) return
        val a = (alpha.coerceIn(0f, 1f) * 255).toInt()
        if (a <= 0) return
        val color = (a shl 24) or rgb

        val sx = w.toFloat() / SRC_W
        val sy = h.toFloat() / SRC_H

        var i = 0
        while (i + 1 < data.size) {
            val y = data[i]
            val runCount = data[i + 1]
            i += 2

            val y0 = oy + (y * sy).roundToInt()
            val y1 = oy + ((y + 2) * sy).roundToInt()
            val drawRow = y1 > y0

            for (r in 0 until runCount) {
                if (i + 1 >= data.size) break
                val x1 = data[i]
                val x2 = data[i + 1]
                i += 2
                if (!drawRow) continue

                // 按左右半边裁剪
                val cx1 = if (leftHalf) x1 else maxOf(x1, MID_X)
                val cx2 = if (leftHalf) minOf(x2, MID_X) else x2
                if (cx2 <= cx1) continue

                val px1 = ox + (cx1 * sx).roundToInt()
                val px2 = ox + (cx2 * sx).roundToInt()
                if (px2 > px1) g.fill(px1, y0, px2, y1, color)
            }
        }
    }
}
