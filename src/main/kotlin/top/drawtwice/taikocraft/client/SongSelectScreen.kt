package top.drawtwice.taikocraft.client

import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component
import top.drawtwice.taikocraft.TaikoCraft
import top.drawtwice.taikocraft.chart.SongLibrary
import kotlin.io.path.name

/**
 * 选曲界面 —— 按 OpenTaiko `song_select_core` 的真实布局与贴图复刻。
 *
 * ## 坐标来源
 * `Config/layout.json`（1920×1080 基准）：
 * ```
 * song_list.origin_x = 660, origin_y = 500
 * song_list.offset_x = 45,  offset_y = 120
 * song_list.rows_each_side = 5
 * song_list.selected_x_diff = 50
 * song_list.text_offset_x = -65, text_offset_y = 15
 * song_list.title_max_width = 525
 * song_list.barleft_x_offset = -67
 * ```
 *
 * ## 贴图用法（来自 draw_songselect.lua:259-266）
 * `bar.png`（765×130）以**中心**定位：
 * ```
 * lx = xpos - barW/2
 * ly = ypos - barH/2
 * barleft.png 画在 lx + BARLEFT_X_OFFSET(-67), ly
 * ```
 *
 * ## 绘制顺序
 * 从远到近（i = -rows..rows），近的盖住远的 —— 和 OpenTaiko 一致。
 */
class SongSelectScreen(
    private val previous: Screen? = null,
) : TaikoScreenBase(Component.literal("TaikoCraft 选曲")) {

    private var songs: List<SongLibrary.SongEntry> = emptyList()

    /** 当前显示的歌单（经过搜索过滤 + 排序） */
    private var view: List<SongLibrary.SongEntry> = emptyList()

    private var selected = 0
    private var status = ""

    // ---- 搜索 ----
    private var searchMode = false
    private var searchText = ""

    // ---- 排序 ----
    /** 排序方式（0=标题 1=等级 2=最近添加） */
    private var sortMode = 0
    private val sortNames = arrayOf("标题", "等级", "添加顺序")

    // ---- 收藏 ----
    private val favorites = mutableSetOf<String>()

    override fun init() {
        SongLibrary.ensureDirs()
        songs = runCatching { SongLibrary.listSongs() }
            .onFailure { status = "扫描失败：${it.message}"; TaikoCraft.LOGGER.error("曲库扫描失败", it) }
            .getOrDefault(emptyList())
        loadFavorites()
        rebuildView()
    }

    /** 重新计算 view（过滤 + 排序） */
    private fun rebuildView() {
        var list = songs
        if (searchText.isNotBlank()) {
            val q = searchText.lowercase()
            list = list.filter {
                it.displayTitle.lowercase().contains(q) ||
                    it.directory.name.lowercase().contains(q)
            }
        }
        list = when (sortMode) {
            1 -> list.sortedByDescending { entry -> entry.difficulties.maxOfOrNull { it.level } ?: 0 }
            2 -> list.sortedBy { it.directory.name }
            else -> list.sortedBy { it.title.lowercase() }
        }
        view = list
        selected = selected.coerceIn(0, (view.size - 1).coerceAtLeast(0))
    }

    private fun favoritesFile(): java.nio.file.Path =
        SongLibrary.root().resolve("favorites.txt")

    private fun loadFavorites() {
        runCatching {
            val f = favoritesFile()
            if (!java.nio.file.Files.exists(f)) return
            // 显式 UTF-8，避免用平台默认编码导致中文乱码
            java.nio.file.Files.readAllLines(f, Charsets.UTF_8)
                .forEach { if (it.isNotBlank()) favorites += it.trim() }
        }.onFailure { TaikoCraft.LOGGER.warn("读取收藏失败：{}", it.message) }
    }

    private fun saveFavorites() {
        runCatching {
            val f = favoritesFile()
            java.nio.file.Files.createDirectories(f.parent)
            java.nio.file.Files.write(f, favorites.toList(), Charsets.UTF_8)
        }.onFailure { TaikoCraft.LOGGER.warn("保存收藏失败：{}", it.message) }
    }

    private fun toggleFavorite() {
        val song = view.getOrNull(selected) ?: return
        val key = song.directory.name
        if (!favorites.remove(key)) favorites += key
        saveFavorites()
        status = if (key in favorites) "已收藏：${song.title}" else "已取消收藏：${song.title}"
    }

    override fun renderBackdrop(g: GuiGraphics) {
        // 背景：bg0.png（1920×1080 彩虹渐变）
        TexDraw.full(g, SongSelectTextures.bg0, 0, 0, width, height, 1920, 1080)
        // 压一层暗色，否则白色斜条在亮的背景上看不清
        g.fill(0, 0, width, height, 0x55000000)
    }

    override fun renderContent(g: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {
        val s = width / 1920f

        if (view.isEmpty()) {
            if (songs.isEmpty()) drawEmptyHint(g) else drawNoResult(g)
            drawFooter(g)
            drawSearchBar(g, s)
            return
        }

        drawSongList(g, s)
        drawSongInfo(g, s)
        drawFooter(g)
        drawSearchBar(g, s)
        if (status.isNotEmpty()) {
            g.drawString(font, status, (20 * s).toInt(), height - (100 * s).toInt(), 0xFFFF6666.toInt())
        }
    }

    private fun drawNoResult(g: GuiGraphics) {
        g.drawCenteredString(font, "没有匹配的歌曲", width / 2, height / 2 - 10, 0xFFFFFFFF.toInt())
        g.drawCenteredString(font, "搜索：$searchText", width / 2, height / 2 + 12, 0xFFAAAAAA.toInt())
    }

    /** 搜索栏（搜索模式下显示在顶部） */
    private fun drawSearchBar(g: GuiGraphics, s: Float) {
        if (!searchMode) return
        val y = (40 * s).toInt()
        val h = (70 * s).toInt()
        g.fill(0, 0, width, y + h, 0xCC000000.toInt())
        val label = "搜索：$searchText" + if ((System.currentTimeMillis() / 500) % 2 == 0L) "_" else ""
        g.drawString(font, label, (60 * s).toInt(), y + (24 * s).toInt(), 0xFFFFFFFF.toInt())
        g.drawString(
            font, "Enter 确认    ESC 取消",
            (60 * s).toInt(), y + (50 * s).toInt(), 0xFF888888.toInt(),
        )
    }

    // ================= 斜向歌单 =================

    private fun drawSongList(g: GuiGraphics, s: Float) {
        val ox = SongSelectLayout.listOriginX * s
        val oy = SongSelectLayout.listOriginY * s
        val dx = SongSelectLayout.listOffsetX * s
        val dy = SongSelectLayout.listOffsetY * s
        val rows = SongSelectLayout.listRowsEachSide
        val selDiff = SongSelectLayout.listSelectedXDiff * s

        // bar.png 尺寸（765×130），按窗口缩放
        val barW = (765 * s).toInt()
        val barH = (130 * s).toInt()

        // 从远到近：i 从大到小画？OpenTaiko 从 --rows 到 +rows，
        // 后画的（+rows，最下方）会盖住上面的。保持同样顺序。
        for (i in -rows..rows) {
            val idx = selected + i
            if (idx !in view.indices) continue
            val song = view[idx]
            val isSel = i == 0

            val xpos = (ox + i * dx + if (isSel) selDiff else 0f).toInt()
            val ypos = (oy + i * dy).toInt()

            // 选中/未选中用预烘焙的两套贴图（setShaderColor 对 blit 无效）
            val barTex = if (isSel) SongSelectTextures.barSelected else SongSelectTextures.barDim
            TexDraw.full(
                g, barTex,
                xpos - barW / 2, ypos - barH / 2, barW, barH,
                765, 130,
            )

            // barleft.png（左侧装饰，x 偏移 -67）
            val blX = xpos - barW / 2 + (SongSelectLayout.barLeftXOffset * s).toInt()
            val blW = (120 * s).toInt()
            TexDraw.full(
                g, SongSelectTextures.barLeft, blX, ypos - barH / 2, blW, barH, 120, 130,
            )

            // 标题（text_offset_x = -65, text_offset_y = 15）
            val tx = xpos + (SongSelectLayout.listTextOffsetX * s).toInt()
            val ty = ypos + (SongSelectLayout.listTextOffsetY * s).toInt() - (barH / 2)
            val label = song.displayTitle
            val maxPx = (SongSelectLayout.listTitleMaxWidth * s).toInt()
            val shown = truncateToWidth(label, maxPx)
            // 收藏标记
            val fav = if (song.directory.name in favorites) "★ " else ""
            g.drawString(
                font, fav + shown, tx, ty,
                if (isSel) 0xFFFFFFFF.toInt() else 0xFF444444.toInt(),
            )
        }
    }

    // ================= 右侧歌曲信息 =================

    private fun drawSongInfo(g: GuiGraphics, s: Float) {
        val song = view.getOrNull(selected) ?: return

        // bg_songinfo.png（1006×1080）贴在右侧
        val infoX = (1920 - 1006) * s
        TexDraw.full(
            g, SongSelectTextures.bgSongInfo,
            infoX.toInt(), 0, (1006 * s).toInt(), height, 1006, 1080,
        )

        // 难度列表（difficulties_origin_x = 1790, y = 154, gap_y = 130）
        val diffs = song.difficulties
        for ((i, d) in diffs.take(4).withIndex()) {
            val dx = (1790 * s).toInt()
            val dy = ((154 + i * 130) * s).toInt()
            // sinfo_difficulties_N.png（120×100）
            val tex = when (d.course.coerceIn(0, 4)) {
                0 -> SongSelectTextures.sinfoDiff0
                1 -> SongSelectTextures.sinfoDiff1
                2 -> SongSelectTextures.sinfoDiff2
                3 -> SongSelectTextures.sinfoDiff3
                else -> SongSelectTextures.sinfoDiff4
            }
            TexDraw.full(g, tex, dx, dy, (120 * s).toInt(), (100 * s).toInt(), 120, 100)
            // 等级数字
            g.drawString(
                font, d.level.toString(),
                dx + (30 * s).toInt(), dy + (40 * s).toInt(),
                0xFFFFFFFF.toInt(),
            )
        }

        // 曲名（右上）
        g.drawString(
            font, song.displayTitle,
            (1100 * s).toInt(), (60 * s).toInt(),
            0xFF222222.toInt(),
        )
        // 难度名 + 等级
        val diffText = diffs.joinToString("  ") { "${it.name} ${it.level}" }
        if (diffText.isNotEmpty()) {
            g.drawString(
                font, diffText,
                (1100 * s).toInt(), (120 * s).toInt(),
                0xFF555555.toInt(),
            )
        }
    }

    // ================= 底部 =================

    private fun drawEmptyHint(g: GuiGraphics) {
        g.drawCenteredString(font, "曲库为空", width / 2, height / 2 - 20, 0xFFFFFFFF.toInt())
        g.drawCenteredString(
            font, "把曲目文件夹放到：${SongLibrary.songsDir()}",
            width / 2, height / 2, 0xFFAAAAAA.toInt(),
        )
        g.drawCenteredString(
            font, "每个文件夹放 .tja/.osu + 音频（ogg/mp3/wav）",
            width / 2, height / 2 + 18, 0xFF888888.toInt(),
        )
    }

    private fun drawFooter(g: GuiGraphics) {
        val s = width / 1920f
        val y = height - (46 * s).toInt()
        val lh = (22 * s).toInt().coerceAtLeast(12)

        g.drawString(
            font, "↑↓ 选择   Enter 开始   F1 搜索   F2 收藏   F3 排序   C 校准   K 键位   T 风格",
            (24 * s).toInt(), y, 0xFF888888.toInt(),
        )
        if (view.isNotEmpty()) {
            g.drawString(
                font, "${selected + 1} / ${view.size}" +
                    if (searchText.isNotBlank()) "（搜索：$searchText）" else "",
                (24 * s).toInt(), y - lh, 0xFFAAAAAA.toInt(),
            )
        }
        g.drawString(
            font,
            "排序 ${sortNames[sortMode]}   目押 ${TaikoCraftClient.visualOffsetMs.toInt()}ms   音押 ${TaikoCraftClient.audioOffsetMs.toInt()}ms   风格 ${NoteStyleManager.current.displayName}",
            (24 * s).toInt(), y - lh * 2, 0xFF7FE87F.toInt(),
        )
    }

    /** 按像素宽度截断字符串（用字体宽度而不是字符数） */
    private fun truncateToWidth(text: String, maxPx: Int): String {
        if (font.width(text) <= maxPx) return text
        var end = text.length
        while (end > 0 && font.width(text.take(end) + "…") > maxPx) end--
        return if (end <= 0) "…" else text.take(end) + "…"
    }

    override fun keyPressed(keyCode: Int, scanCode: Int, modifiers: Int): Boolean {
        // ---- 搜索模式：所有输入都进搜索框 ----
        if (searchMode) {
            when (keyCode) {
                256 -> { searchMode = false; return true }                    // Esc 取消搜索
                257, 335 -> { searchMode = false; rebuildView(); return true } // Enter 确认
                259, 261 -> {                                                 // Backspace / Delete
                    if (searchText.isNotEmpty()) {
                        searchText = searchText.dropLast(1)
                        rebuildView()
                    }
                    return true
                }
            }
            return super.keyPressed(keyCode, scanCode, modifiers)
        }

        when (keyCode) {
            // ---- 搜索（F1）----
            290 -> {
                searchMode = true
                searchText = ""
                rebuildView()
                return true
            }
            // ---- 收藏（F2）----
            291 -> { toggleFavorite(); return true }
            // ---- 排序（F3 循环）----
            292 -> {
                sortMode = (sortMode + 1) % sortNames.size
                val prev = view.getOrNull(selected)?.directory
                rebuildView()
                // 排序后尽量保持选中同一首歌
                if (prev != null) {
                    val newIdx = view.indexOfFirst { it.directory == prev }
                    if (newIdx >= 0) selected = newIdx
                }
                status = "排序：${sortNames[sortMode]}"
                return true
            }
            // ---- 导航 ----
            265 -> { if (selected > 0) selected--; return true }
            264 -> { if (selected < view.size - 1) selected++; return true }
            266, 267 -> { if (selected > 0) selected = (selected - 10).coerceAtLeast(0); return true }
            268, 269 -> { if (selected < view.size - 1) selected = (selected + 10).coerceAtMost(view.size - 1); return true }
            // ---- 开始 ----
            257, 335 -> { startSelected(); return true }
            // ---- 其他界面 ----
            67 -> { minecraft?.setScreen(CalibrationScreen(this)); return true }
            75 -> { minecraft?.setScreen(KeyBindScreen(this)); return true }
            84 -> {
                val next = if (NoteStyleManager.current == NoteStyle.SIMPLE) NoteStyle.MC else NoteStyle.SIMPLE
                TaikoCraftClient.setNoteStyle(next)
                return true
            }
            256 -> { minecraft?.setScreen(previous); return true }
        }
        return super.keyPressed(keyCode, scanCode, modifiers)
    }

    /**
     * 字符输入（搜索用）。
     *
     * `Screen.charTyped` 在 GLFW 层面是 `charTyped(char, modifiers)`，
     * Kotlin 里重写 `charTyped` 即可接收玩家敲的字母。
     */
    override fun charTyped(codePoint: Char, modifiers: Int): Boolean {
        if (searchMode && codePoint.isLetterOrDigit()) {
            searchText += codePoint
            rebuildView()
            return true
        }
        return super.charTyped(codePoint, modifiers)
    }

    private fun startSelected() {
        val song = view.getOrNull(selected) ?: return
        if (song.difficulties.isEmpty()) { status = "这首歌没有可玩难度"; return }
        minecraft?.setScreen(DifficultySelectScreen(song, this))
    }

    override fun isPauseScreen(): Boolean = false
}
