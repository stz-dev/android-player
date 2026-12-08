package dev.stz.player.library

/** One named part of a whole, for the bars in the statistics. */
data class Share(val name: String, val value: Long, val fraction: Float)

/** Groups [items] by name, adds up their weight and returns the largest [limit] parts. */
fun <T> shares(items: List<T>, limit: Int, name: (T) -> String?, weight: (T) -> Long): List<Share> {
    val sums = LinkedHashMap<String, Long>()
    for (item in items) {
        val key = name(item) ?: continue
        sums[key] = (sums[key] ?: 0) + weight(item)
    }
    val total = sums.values.sum()
    if (total <= 0) return emptyList()
    return sums.entries
        .filter { it.value > 0 }
        .sortedByDescending { it.value }
        .take(limit)
        .map { Share(it.key, it.value, it.value.toFloat() / total) }
}

/** How many of the largest values are needed to reach half of their sum. */
fun halfOfTotal(values: List<Long>): Int {
    val half = values.sum() / 2.0
    var sum = 0L
    values.sortedDescending().forEachIndexed { index, value ->
        sum += value
        if (sum >= half) return index + 1
    }
    return 0
}

fun formatName(mimeType: String): String = when (val kind = mimeType.substringAfter('/').removePrefix("x-")) {
    "mpeg" -> "MP3"
    "mp4", "mp4a-latm", "aac" -> "AAC / M4A"
    "" -> "Другое"
    else -> kind.uppercase()
}

/** Quality class by what the media index knows; lossless files are not split by bitrate. */
fun qualityName(lossless: Boolean, bitrate: Int): String = when {
    lossless -> "Без потерь"
    bitrate >= 256_000 -> "Высокое, от 256 кбит/с"
    bitrate >= 160_000 -> "Среднее, 160–255 кбит/с"
    bitrate > 0 -> "Низкое, до 160 кбит/с"
    else -> "Неизвестно"
}
