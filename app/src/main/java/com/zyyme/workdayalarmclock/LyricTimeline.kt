package com.zyyme.workdayalarmclock

internal data class LyricSong(val id: String, val source: String) {
    val supportsLyrics: Boolean get() = source in listOf("netease", "qq", "kugou")

    companion object {
        // Older Go builds send only the ID. Newer ones append the music source.
        fun fromProtocol(payload: String): LyricSong? {
            val fields = payload.trim().split(Regex("\\s+"), limit = 2)
            val source = fields.getOrNull(1)?.lowercase() ?: "netease"
            val rawId = fields[0]
            val id = if (source == "netease") {
                rawId.toLongOrNull()?.takeIf { it > 0 }?.toString() ?: return null
            } else {
                rawId.takeIf { it.isNotEmpty() && it.length <= 128 } ?: return null
            }
            return LyricSong(id, source)
        }
    }
}

internal class LyricTimeline private constructor(private val lines: List<Line>) {
    private data class Line(val timeMs: Int, val text: String)

    val isEmpty: Boolean get() = lines.isEmpty()

    data class Frame(val text: String, val elapsedMs: Int, val durationMs: Int?, val playing: Boolean) {
        fun scrollFraction(deltaMs: Long): Float {
            val duration = durationMs ?: return 0f
            val lead = minOf(400, duration / 8)
            val tail = minOf(500, duration / 8)
            return ((elapsedMs + deltaMs - lead).toFloat() / (duration - lead - tail)).coerceIn(0f, 1f)
        }
    }

    fun textAt(positionMs: Int): String? = frameAt(positionMs)?.text

    fun frameAt(positionMs: Int, trackDurationMs: Int = 0, playing: Boolean = false): Frame? {
        val result = lines.binarySearchBy(positionMs.toLong() + ADVANCE_MS) { it.timeMs.toLong() }
        val index = if (result >= 0) result else -result - 2
        val line = lines.getOrNull(index) ?: return null
        val start = (line.timeMs - ADVANCE_MS).coerceAtLeast(0)
        val next = lines.getOrNull(index + 1)?.let { it.timeMs - ADVANCE_MS }
        val end = if (trackDurationMs > start) minOf(next ?: trackDurationMs, trackDurationMs) else next
        return Frame(line.text, (positionMs - start).coerceAtLeast(0), end?.minus(start)?.takeIf { it > 0 }, playing)
    }

    companion object {
        private const val ADVANCE_MS = 200
        val EMPTY = LyricTimeline(emptyList())
        private val timeTag = Regex("\\[(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?]")
        private val offsetTag = Regex("\\[offset:([+-]?\\d+)]", RegexOption.IGNORE_CASE)

        fun fromLrc(original: String, translated: String = ""): LyricTimeline {
            val lines = parse(original)
            val translations = parse(translated)
            if (translations.isEmpty()) return LyricTimeline(lines)
            if (lines.isEmpty()) return LyricTimeline(translations)
            val byTime = translations.associateBy { it.timeMs }
            return LyricTimeline(lines.map { line ->
                val translation = byTime[line.timeMs]?.text
                if (translation == line.text) line else line.copy(text = line.text + "\n" + translation.orEmpty())
            })
        }

        private fun parse(lrc: String): List<Line> {
            val offset = offsetTag.find(lrc)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val byTime = mutableMapOf<Int, Line>()
            for (row in lrc.lineSequence()) {
                val tags = timeTag.findAll(row).toList()
                val lastTag = tags.lastOrNull() ?: continue
                val text = row.substring(lastTag.range.last + 1).trim()
                // Empty markers may appear mid-song or duplicate a real line's timestamp.
                if (text.isEmpty()) continue
                for (tag in tags) {
                    val (_, minutes, seconds, fraction) = tag.groupValues
                    val timeMs = (minutes.toLong() * 60000 + seconds.toInt() * 1000 +
                        fraction.padEnd(3, '0').toInt() + offset).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
                    byTime[timeMs] = Line(timeMs, text)
                }
            }
            return byTime.values.sortedBy { it.timeMs }
        }
    }
}
