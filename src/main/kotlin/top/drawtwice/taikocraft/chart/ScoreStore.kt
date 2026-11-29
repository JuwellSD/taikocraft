package top.drawtwice.taikocraft.chart

import top.drawtwice.taikocraft.TaikoCraft
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * 成绩记录（本地暂存）。
 *
 * ## 存放位置（坠尔要求）
 * ```
 * .minecraft/taikocraft/opentaiko/score/
 * ```
 * 每首歌一个 `<曲名>.txt`，一行一次成绩。以后做服务器排行时，
 * 这套记录原样上传即可（字段已经齐了）。
 *
 * ## 文件格式（TSV，一行一局）
 * ```
 * 时间\t曲名\t难度\t等级\t分数\t良\t可\t不可\tMiss\t最大连击\t通关状态\t分数等级
 * ```
 * 用制表符分隔，方便以后解析和导入数据库。
 */
object ScoreStore {

    /** 成绩根目录：`.minecraft/taikocraft/opentaiko/score/` */
    fun scoreDir(): Path = SongLibrary.root().resolve("opentaiko").resolve("score")

    private val TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    /** 一次成绩的全部字段 */
    data class Record(
        val title: String,
        val difficulty: String,
        val level: Int,
        val score: Long,
        val perfect: Int,
        val good: Int,
        val poor: Int,
        val miss: Int,
        val maxCombo: Int,
        val clearStatus: String,
        val scoreRank: String,
    )

    /**
     * 追加一条成绩。
     *
     * 文件名用曲名清洗：去掉 Windows/Linux 都不允许的字符，
     * 避免 `:` `?` 之类的曲名导致写文件失败。
     */
    fun append(record: Record) {
        runCatching {
            val dir = scoreDir()
            Files.createDirectories(dir)
            val file = dir.resolve(sanitize(record.title) + ".txt")

            val header = if (!Files.exists(file)) {
                "# 时间\t曲名\t难度\t等级\t分数\t良\t可\t不可\tMiss\t最大连击\t通关状态\t分数等级\n"
            } else ""

            val line = buildString {
                append(LocalDateTime.now().format(TIME_FMT)); append('\t')
                append(record.title); append('\t')
                append(record.difficulty); append('\t')
                append(record.level); append('\t')
                append(record.score); append('\t')
                append(record.perfect); append('\t')
                append(record.good); append('\t')
                append(record.poor); append('\t')
                append(record.miss); append('\t')
                append(record.maxCombo); append('\t')
                append(record.clearStatus); append('\t')
                append(record.scoreRank); append('\n')
            }
            Files.writeString(
                file, header + line, Charsets.UTF_8,
                java.nio.file.StandardOpenOption.CREATE,
                java.nio.file.StandardOpenOption.APPEND,
            )
        }.onFailure { TaikoCraft.LOGGER.warn("成绩记录失败：{}", it.message) }
    }

    /** 清洗文件名：Windows 禁止 `\ / : * ? " < > |`，另外去掉控制字符 */
    private fun sanitize(name: String): String {
        val cleaned = name.map { c ->
            if (c in "\\/:*?\"<>|" || c.code < 0x20) '_' else c
        }.joinToString("").trim().trimEnd('.')
        return cleaned.ifBlank { "unknown" }
    }

    /** 读取某首歌的全部成绩（以后排行/最佳成绩用） */
    fun readAll(title: String): List<String> {
        val file = scoreDir().resolve(sanitize(title) + ".txt")
        if (!Files.exists(file)) return emptyList()
        return runCatching {
            Files.readAllLines(file, Charsets.UTF_8).filter { it.isNotBlank() && !it.startsWith("#") }
        }.getOrDefault(emptyList())
    }
}
