package top.drawtwice.taikocraft.client

import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component
import top.drawtwice.taikocraft.client.input.KeyScheme
import top.drawtwice.taikocraft.client.input.TaikoKeyConfig
import top.drawtwice.taikocraft.client.input.TaikoKeys

/**
 * 键位设置界面。
 *
 * ## 结构（坠尔要求）
 * 上方三个预设选项：新手键位 / 老手键位 / 自定义
 * 下方展示当前方案对应的四个按键：
 * ```
 *   左咔    左咚    右咚    右咔
 * ```
 * - 选「新手」→ 显示 D / F / J / K（只读）
 * - 选「老手」→ 显示 R / F / J / I（只读）
 * - 选「自定义」→ 可以用方向键选中某一格，按 ENTER 后按下任意键绑定
 *
 * ## 预设定义
 * | 方案 | 左咔 | 左咚 | 右咚 | 右咔 |
 * |---|---|---|---|---|
 * | 新手 | D | F | J | K |
 * | 老手 | R | F | J | I |
 *
 * 即「鼓面 = F/J，鼓边 = D/K 或 R/I」。
 */
class KeyBindScreen(
    private val previous: Screen? = null,
) : TaikoScreenBase(Component.literal("键位设置")) {

    /** 当前选中的预设索引：0=新手 1=老手 2=自定义 */
    private var schemeIndex = 0

    /** 自定义按键（4 个：左咔/左咚/右咚/右咔） */
    private var custom = TaikoKeys(leftDon = 70, leftKa = 68, rightDon = 74, rightKa = 75)

    /** 当前高亮的格（0..3），仅自定义模式下有意义 */
    private var cursor = 0

    /** 正在等待玩家按键？ */
    private var waitingForKey = false

    private var status = ""

    /** 四个格子的显示顺序：左咔 / 左咚 / 右咚 / 右咔 */
    private val slots = listOf(
        "左咔（鼓边）" to 0,
        "左咚（鼓面）" to 1,
        "右咚（鼓面）" to 2,
        "右咔（鼓边）" to 3,
    )

    override fun init() {
        // 从当前配置恢复
        schemeIndex = when (TaikoKeyConfig.scheme) {
            KeyScheme.BEGINNER -> 0
            KeyScheme.EXPERT -> 1
            KeyScheme.CUSTOM -> 2
        }
        // 自定义槽位以当前生效的映射为起点
        custom = TaikoKeyConfig.mapping
        // 如果本来就是自定义，视为已初始化，避免切换时被覆盖
        customInitialized = schemeIndex == 2
    }

    override fun renderBackdrop(g: GuiGraphics) {
        g.fill(0, 0, width, height, 0xFF101014.toInt())
    }

    override fun renderContent(g: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {
        val s = width / 1920f
        fun px(v: Int) = (v * s).toInt()
        fun py(v: Int) = (v * s).toInt()

        // ---- 标题 ----
        g.drawCenteredString(font, "键位设置", width / 2, py(70), 0xFFFFFFFF.toInt())

        // ---- 三个预设选项 ----
        val names = arrayOf("新手键位", "老手键位", "自定义")
        val bw = px(260)
        val gap = px(30)
        val totalW = names.size * bw + (names.size - 1) * gap
        val startX = width / 2 - totalW / 2
        val optionY = py(150)

        for (i in names.indices) {
            val bx = startX + i * (bw + gap)
            val sel = i == schemeIndex
            g.fill(bx, optionY, bx + bw, optionY + py(56),
                if (sel) 0xFF48D268.toInt() else 0x99202020.toInt())
            g.drawCenteredString(
                font, names[i], bx + bw / 2, optionY + py(20),
                if (sel) 0xFF000000.toInt() else 0xFFDDDDDD.toInt(),
            )
        }

        // ---- 四个按键格子 ----
        val mapping = when (schemeIndex) {
            0 -> TaikoKeys.of(KeyScheme.BEGINNER)
            1 -> TaikoKeys.of(KeyScheme.EXPERT)
            else -> custom
        }

        val cellW = px(230)
        val cellH = px(150)
        val cellGap = px(28)
        val gridW = 4 * cellW + 3 * cellGap
        val gridX = width / 2 - gridW / 2
        val gridY = py(300)

        for (i in slots.indices) {
            val cx = gridX + i * (cellW + cellGap)
            val isCustom = schemeIndex == 2
            val isCursor = isCustom && i == cursor
            val isWaiting = isCursor && waitingForKey

            // 格子背景
            g.fill(cx, gridY, cx + cellW, gridY + cellH,
                if (isCursor) 0xCC2A4A2E.toInt() else 0x99202020.toInt())
            if (isCursor) {
                val c = if (isWaiting) 0xFFFFD24A.toInt() else 0xFF48D268.toInt()
                g.fill(cx, gridY, cx + cellW, gridY + py(3), c)
                g.fill(cx, gridY + cellH - py(3), cx + cellW, gridY + cellH, c)
                g.fill(cx, gridY, cx + px(3), gridY + cellH, c)
                g.fill(cx + cellW - px(3), gridY, cx + cellW, gridY + cellH, c)
            }

            // 槽位名
            g.drawCenteredString(
                font, slots[i].first, cx + cellW / 2, gridY + py(28),
                0xFFAAAAAA.toInt(),
            )
            // 按键名
            val keyCode = when (i) {
                0 -> mapping.leftKa
                1 -> mapping.leftDon
                2 -> mapping.rightDon
                else -> mapping.rightKa
            }
            val keyText = if (isWaiting) "按任意键…" else TaikoKeys.keyName(keyCode)
            g.drawCenteredString(
                font, keyText, cx + cellW / 2, gridY + py(85),
                if (isWaiting) 0xFFFFD24A.toInt()
                else if (isCustom) 0xFFFFFFFF.toInt()
                else 0xFFCCCCCC.toInt(),
            )
        }

        // 自定义模式下，光标左右移动（这里用左右方向键）
        if (schemeIndex == 2 && !waitingForKey) {
            // 提示
            g.drawCenteredString(
                font, "← → 选择格子    Enter 修改    Esc 返回",
                width / 2, py(500), 0xFF888888.toInt(),
            )
        } else if (waitingForKey) {
            g.drawCenteredString(
                font, "请按下要绑定的键（Esc 取消）",
                width / 2, py(500), 0xFFFFD24A.toInt(),
            )
        }

        // ---- 底部说明 ----
        g.drawString(
            font, "鼓面 = 左咚 / 右咚（F / J），鼓边 = 左咔 / 右咔（D / K 或 R / I）",
            px(24), height - py(60), 0xFF777777.toInt(),
        )
        if (status.isNotEmpty()) {
            g.drawString(font, status, px(24), height - py(90), 0xFFFF6666.toInt())
        }
    }

    override fun keyPressed(keyCode: Int, scanCode: Int, modifiers: Int): Boolean {
        // ---- 自定义模式等待按键 ----
        if (waitingForKey) {
            if (keyCode == 256) { waitingForKey = false; return true }   // Esc 取消
            // 不接受 Esc 以外的修饰键（Ctrl/Shift/Alt 单独按下时 keyCode 是修饰键码）
            if (keyCode in 340..347) return true   // 跳过修饰键
            bindKey(keyCode)
            waitingForKey = false
            return true
        }

        when (keyCode) {
            263 -> {                                                     // ←
                if (schemeIndex > 0) { schemeIndex--; syncScheme() }
                return true
            }
            262 -> {                                                     // →
                if (schemeIndex < 2) { schemeIndex++; syncScheme() }
                return true
            }
            265 -> {                                                     // ↑ 上一格
                if (schemeIndex == 2 && cursor > 0) cursor--
                return true
            }
            264 -> {                                                     // ↓ 下一格
                if (schemeIndex == 2 && cursor < 3) cursor++
                return true
            }
            257, 335 -> {                                                // Enter
                if (schemeIndex == 2) waitingForKey = true
                else applyScheme()
                return true
            }
            256 -> {                                                     // Esc：保存并退出
                applyScheme()
                minecraft?.setScreen(previous)
                return true
            }
        }
        return super.keyPressed(keyCode, scanCode, modifiers)
    }

    /** 是否已经从已保存的配置初始化过自定义槽位 */
    private var customInitialized = false

    /**
     * 切换预设。
     *
     * ⚠️ 只在**第一次**进入「自定义」时用当前生效的映射初始化 custom。
     * 否则在界面里改完自定义键、切到新手再切回来，改动会被覆盖掉。
     */
    private fun syncScheme() {
        if (schemeIndex == 2 && !customInitialized) {
            val current = when (TaikoKeyConfig.scheme) {
                KeyScheme.BEGINNER -> TaikoKeys.of(KeyScheme.BEGINNER)
                KeyScheme.EXPERT -> TaikoKeys.of(KeyScheme.EXPERT)
                KeyScheme.CUSTOM -> TaikoKeyConfig.mapping
            }
            custom = current
            customInitialized = true
        }
        status = ""
    }

    private fun bindKey(keyCode: Int) {
        // 检查是否与其他槽位冲突
        val others = listOf(custom.leftKa, custom.leftDon, custom.rightDon, custom.rightKa)
            .toMutableList()
        // 移除当前槽位的旧值
        val old = when (cursor) {
            0 -> custom.leftKa
            1 -> custom.leftDon
            2 -> custom.rightDon
            else -> custom.rightKa
        }
        others.remove(old)
        if (keyCode in others) {
            status = "该键已被其他区域占用"
            return
        }

        custom = when (cursor) {
            0 -> custom.copy(leftKa = keyCode)
            1 -> custom.copy(leftDon = keyCode)
            2 -> custom.copy(rightDon = keyCode)
            else -> custom.copy(rightKa = keyCode)
        }
        status = "已绑定 ${TaikoKeys.keyName(keyCode)}"
    }

    private fun applyScheme() {
        val scheme = when (schemeIndex) {
            0 -> KeyScheme.BEGINNER
            1 -> KeyScheme.EXPERT
            else -> KeyScheme.CUSTOM
        }
        val mapping = when (schemeIndex) {
            0 -> TaikoKeys.of(KeyScheme.BEGINNER)
            1 -> TaikoKeys.of(KeyScheme.EXPERT)
            else -> custom
        }
        TaikoCraftClient.setKeyBinding(scheme, mapping)
    }

    override fun isPauseScreen(): Boolean = false
}
