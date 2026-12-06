package app.cardbinder.util

import app.cardbinder.model.Card

fun formatYen(value: Long): String {
    val negative = value < 0
    val digits = kotlin.math.abs(value).toString()
    val grouped = digits.reversed().chunked(3).joinToString(",").reversed()
    return (if (negative) "-¥" else "¥") + grouped
}

/** "SV8a" と "SV10" を自然順に並べるための比較。 */
val NaturalOrder: Comparator<String> = Comparator { a, b ->
    val ta = tokenize(a)
    val tb = tokenize(b)
    for (i in 0 until minOf(ta.size, tb.size)) {
        val x = ta[i]
        val y = tb[i]
        val xn = x.toLongOrNull()
        val yn = y.toLongOrNull()
        val c = if (xn != null && yn != null) xn.compareTo(yn) else x.compareTo(y, ignoreCase = true)
        if (c != 0) return@Comparator c
    }
    ta.size.compareTo(tb.size)
}

private fun tokenize(s: String): List<String> =
    Regex("""\d+|\D+""").findAll(s).map { it.value }.toList()

/** CSV 出力（Excel で文字化けしないよう BOM 付き UTF-8 を想定）。 */
object CardCsv {
    private val header = listOf("名前", "弾", "番号", "レアリティ", "種類", "状態", "枚数", "価格(円)", "小計(円)", "メモ", "登録日時")

    fun build(cards: List<Card>, formatDate: (Long) -> String = { it.toString() }): String = buildString {
        append('﻿')
        appendLine(header.joinToString(",") { escape(it) })
        for (c in cards) {
            val row = listOf(
                c.name, c.setCode, c.number, c.rarity, c.kind.label, c.condition.label,
                c.quantity.toString(), c.price?.toString() ?: "", c.totalPrice.toString(), c.note,
                formatDate(c.createdAt),
            )
            append(row.joinToString(",") { escape(it) })
            append("\r\n")
        }
    }

    private fun escape(v: String): String =
        if (v.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + v.replace("\"", "\"\"") + "\"" else v
}

/** epoch millis → "2026-12-06 14:05"（compact=true なら "20261206_1405"）。ローカルタイムゾーン。 */
fun formatDateTime(millis: Long, compact: Boolean = false): String {
    val p = app.cardbinder.platform.localDateTimeParts(millis)
    fun two(i: Int) = i.toString().padStart(2, '0')
    return if (compact) {
        "${p[0]}${two(p[1])}${two(p[2])}_${two(p[3])}${two(p[4])}"
    } else {
        "${p[0]}-${two(p[1])}-${two(p[2])} ${two(p[3])}:${two(p[4])}"
    }
}
