package ai.antigem.data.local

/** Parses the available 1 KiB blocks reported by POSIX df -Pk for a Linux filesystem. */
object LinuxDiskSpace {
    fun availableBytes(lines: List<String>): Long? {
        for (line in lines.asReversed()) {
            val fields = line.trim().split(Regex("\\s+"))
            val percent = fields.indexOfFirst { it.endsWith("%") && it.dropLast(1).toIntOrNull() != null }
            if (percent < 3 || fields.size <= percent + 1) continue
            if (fields[percent - 2].toLongOrNull() == null || fields[percent - 3].toLongOrNull() == null) continue
            val blocks = fields[percent - 1].toLongOrNull() ?: continue
            if (blocks > Long.MAX_VALUE / 1024) return null
            return blocks.coerceAtLeast(0) * 1024
        }
        return null
    }
}
