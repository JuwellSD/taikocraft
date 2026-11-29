package top.drawtwice.taikocraft.client

import net.minecraft.client.gui.GuiGraphics
import kotlin.math.roundToInt

/**
 * 平面鼓的四个判定区高亮。
 *
 * ## 为什么不用贴图
 * MC 1.21.1 的 `GuiGraphics.blit` 走 `RenderType.guiTextured()`，
 * 该 RenderType 的顶点格式不含 COLOR，**贴图的 alpha 通道在 GUI 里被当成不透明处理**
 * （实测：21 档从全透明到全不透明的精灵表，画出来一模一样）。
 *
 * 而 `GuiGraphics.fill(x1,y1,x2,y2,argb)` 把颜色作为**顶点色**传进 buffer
 * （字节码：`fbm.a:(I)Lfbm`），alpha 完全生效。
 *
 * 所以鼓高亮改成**按行扫描填色**：把 `ka.png` / `don.png` 的轮廓预先提取成
 * 一系列 (y, x1, x2) 段，运行时用 `fill` 画，alpha 直接乘到颜色里。
 *
 * ## 形状来源
 * 直接从 `ka.png`（中空环 = 鼓边）/ `don.png`（实心圆 = 鼓面）的 alpha 通道提取，
 * 每 2 行合并成一段，所以轮廓是原图真实的，不是自己画的圆。
 */
object DrumHighlight {

    /** 原图尺寸（形状坐标基于此） */
    private const val SRC_W = 180
    private const val SRC_H = 200

    /**
     * 鼓边轮廓（来自 ka.png，每段 = y, x1, x2）。
     * 这是**中空环**，中心是空的 —— 与原图一致。
     */
    private val KA_SHAPE = intArrayOf(
        18,73,110, 20,66,117, 22,60,123, 24,55,128, 26,51,132, 28,48,135, 30,45,138, 32,42,141,
        34,40,143, 36,37,146, 38,35,148, 40,33,150, 42,31,152, 44,30,153, 46,28,155, 48,27,156,
        50,25,158, 52,24,159, 54,23,160, 56,22,161, 58,21,162, 60,20,163, 62,19,164, 64,19,164,
        66,18,165, 68,17,166, 70,17,166, 72,16,167, 74,16,167, 76,16,167, 78,16,167, 80,16,167,
        82,16,167, 84,16,167, 86,16,167, 88,16,167, 90,16,167, 92,16,167, 94,16,167, 96,17,166,
        98,17,166, 100,18,165, 102,19,164, 104,19,164, 106,20,163, 108,21,162, 110,22,161, 112,23,160,
        114,24,159, 116,25,158, 118,27,156, 120,28,155, 122,30,153, 124,31,152, 126,33,150, 128,35,148,
        130,37,146, 132,40,143, 134,42,141, 136,45,138, 138,48,135, 140,51,132, 142,55,128, 144,60,123,
        146,66,117, 148,73,110,
    )

    /**
     * 鼓边环的**内圈**轮廓（同一批 y，但只有环带的内边界）。
     * ka.png 是中空环，所以每个 y 段要画左右两小块，而不是整条。
     */
    private val KA_INNER = intArrayOf(
        22,83,100, 26,78,106, 30,71,112, 34,65,118, 38,59,124, 42,54,129, 46,49,134, 50,45,138,
        54,41,142, 58,38,145, 62,35,148, 66,33,150, 70,31,152, 74,30,153, 78,29,154, 82,29,154,
        86,29,154, 90,29,154, 94,29,154, 98,30,153, 102,31,152, 106,33,150, 110,35,148, 114,38,145,
        118,41,142, 122,45,138, 126,49,134, 130,54,129, 134,60,123, 138,66,117, 142,73,110,
    )

    /** 鼓面轮廓（来自 don.png，实心圆） */
    private val DON_SHAPE = intArrayOf(
        30,75,108, 32,68,115, 34,63,120, 36,59,124, 38,56,127, 40,53,130, 42,50,133, 44,48,135,
        46,45,138, 48,43,140, 50,42,141, 52,40,143, 54,39,144, 56,37,146, 58,36,147, 60,35,148,
        62,34,149, 64,33,150, 66,32,151, 68,32,151, 70,31,152, 72,31,152, 74,30,153, 76,30,153,
        78,30,153, 80,29,154, 82,29,154, 84,29,154, 86,29,154, 88,30,153, 90,30,153, 92,30,153,
        94,31,152, 96,31,152, 98,32,151, 100,32,151, 102,33,150, 104,34,149, 106,35,148, 108,36,147,
        110,37,146, 112,39,144, 114,40,143, 116,42,141, 118,43,140, 120,45,138, 122,48,135, 124,50,133,
        126,53,130, 128,56,127, 130,59,124, 132,63,120, 134,68,115, 136,75,108,
    )

    /** 鼓边颜色（青色） */
    const val KA_COLOR = 0x6FEBFF
    /** 鼓面颜色（红色） */
    const val DON_COLOR = 0xFF6E5A

    /**
     * 画鼓面高亮（实心圆）。
     *
     * @param alpha 0..1
     */
    fun drawDon(g: GuiGraphics, ox: Int, oy: Int, w: Int, h: Int, alpha: Float, leftHalf: Boolean) {
        if (alpha <= 0f) return
        val a = (alpha.coerceIn(0f, 1f) * 255).toInt()
        if (a <= 0) return
        val color = (a shl 24) or DON_COLOR
        drawSegments(g, DON_SHAPE, ox, oy, w, h, color, leftHalf, modelW = SRC_W, modelH = SRC_H)
    }

    /**
     * 画鼓边高亮（中空环）。
     *
     * 环带 = 外轮廓 - 内轮廓，每个 y 段画左右两个矩形。
     */
    fun drawKa(g: GuiGraphics, ox: Int, oy: Int, w: Int, h: Int, alpha: Float, leftHalf: Boolean) {
        if (alpha <= 0f) return
        val a = (alpha.coerceIn(0f, 1f) * 255).toInt()
        if (a <= 0) return
        val color = (a shl 24) or KA_COLOR

        // 用外轮廓 + 内轮廓求环带
        val outer = segmentMap(KA_SHAPE)
        val inner = segmentMap(KA_INNER)
        val sx = w.toFloat() / SRC_W
        val sy = h.toFloat() / SRC_H

        for ((y, o) in outer) {
            val i = inner[y] ?: continue
            val y0 = oy + (y * sy).roundToInt()
            val y1 = oy + ((y + 2) * sy).roundToInt()
            if (y1 <= y0) continue

            if (leftHalf) {
                // 左块：从外轮廓左边界到内轮廓左边界
                val x0 = ox + (o[0] * sx).roundToInt()
                val x1 = ox + (i[0] * sx).roundToInt()
                if (x1 > x0) g.fill(x0, y0, x1, y1, color)
            } else {
                // 右块：从内轮廓右边界到外轮廓右边界
                val x0 = ox + (i[1] * sx).roundToInt()
                val x1 = ox + (o[1] * sx).roundToInt()
                if (x1 > x0) g.fill(x0, y0, x1, y1, color)
            }
        }
    }

    private fun segmentMap(shape: IntArray): Map<Int, IntArray> {
        val m = HashMap<Int, IntArray>()
        var i = 0
        while (i + 2 < shape.size) {
            m[shape[i]] = intArrayOf(shape[i + 1], shape[i + 2])
            i += 3
        }
        return m
    }

    /**
     * 按轮廓段绘制（实心）。
     *
     * @param leftHalf true = 只画左半边（x < 模型中心），false = 只画右半边
     */
    private fun drawSegments(
        g: GuiGraphics,
        shape: IntArray,
        ox: Int, oy: Int, w: Int, h: Int,
        color: Int,
        leftHalf: Boolean,
        modelW: Int, modelH: Int,
    ) {
        val sx = w.toFloat() / modelW
        val sy = h.toFloat() / modelH
        // 鼓面实测中心 x=91（不是 180/2=90），左右分界按 91 切
        val midX = 91
        var i = 0
        while (i + 2 < shape.size) {
            val y = shape[i]
            val x1 = shape[i + 1]
            val x2 = shape[i + 2]
            i += 3

            val y0 = oy + (y * sy).roundToInt()
            val y1 = oy + ((y + 2) * sy).roundToInt()
            if (y1 <= y0) continue

            val segX1 = if (leftHalf) x1.coerceAtMost(midX) else x1.coerceAtLeast(midX)
            val segX2 = if (leftHalf) x2.coerceAtMost(midX) else x2.coerceAtLeast(midX)
            if (segX2 <= segX1) continue

            val px1 = ox + (segX1 * sx).roundToInt()
            val px2 = ox + (segX2 * sx).roundToInt()
            if (px2 > px1) g.fill(px1, y0, px2, y1, color)
        }
    }
}
