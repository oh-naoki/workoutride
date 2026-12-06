package app.cardbinder.ocr

import app.cardbinder.model.CardKind

/** カード領域を 0..1 に正規化した矩形（左上原点）。 */
data class NormRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
}

/** OCR の 1 行。[box] が null の場合は位置情報なしとして扱う。 */
data class OcrLine(val text: String, val box: NormRect? = null)

/** OCR から推定したカード情報。読めなかった項目は null。 */
data class ParsedCard(
    val name: String? = null,
    val setCode: String? = null,
    val number: String? = null,
    val rarity: String? = null,
    val kind: CardKind? = null,
) {
    val isEmpty: Boolean get() = name == null && setCode == null && number == null
}

/**
 * ML Kit / Vision の認識結果からカード名・弾記号・カード番号・レアリティを推定する。
 * プラットフォーム非依存の純粋ロジックなので iOS(Vision) からもそのまま使える。
 */
object CardTextParser {

    private val KnownRarities = setOf(
        "C", "U", "R", "RR", "RRR", "AR", "SR", "SAR", "UR", "HR", "ACE", "S", "SSR",
        "CHR", "CSR", "K", "PR", "TR", "A", "MA", "BWR", "MUR",
    )

    // 例: SV8a / SV4K / S12a / SM11b / M1L / 5V8a(誤認識) / GSV8a(レギュレーションマーク付き)
    private val SetCodeRegex = Regex(
        """(?<![A-Za-z0-9])[D-J]?(SV|SM|XY|BW|5V|S|M)([0-9OBIl]{1,2})([a-zA-Z]?)(?=$|[^A-Za-z]|[0-9]{1,3}\s*/)""",
    )
    private val PromoCodeRegex = Regex("""(?<![A-Za-z0-9])(SV|SM|S|M)-P(?![A-Za-z])""")

    // 例: 123/187, 0O1/l87(誤認識), 001/SV-P
    private val NumberRegex = Regex(
        """(?<![0-9])([0-9OoIl]{1,3})\s*/\s*([0-9OoIl]{2,3}|(?:SV|SM|S|M)-P)(?![0-9])""",
    )
    private val RarityAfterNumberRegex = Regex("""^\s*([A-Za-z]{1,3})(?![A-Za-z])""")

    private val HpRegex = Regex("""HP\s*[0-9]{2,3}""")
    private val TrainerWords = listOf("サポート", "グッズ", "スタジアム", "どうぐ", "トレーナーズ")
    private val NameNoiseWords = listOf(
        "HP", "たね", "1進化", "2進化", "進化", "サポート", "グッズ", "スタジアム", "ポケモンのどうぐ",
        "トレーナーズ", "基本", "特殊",
    )

    fun parse(rawLines: List<OcrLine>): ParsedCard {
        val lines = rawLines
            .map { it.copy(text = normalize(it.text)) }
            .filter { it.text.isNotBlank() }
        if (lines.isEmpty()) return ParsedCard()

        val numberHit = findNumber(lines)
        val setCode = findSetCode(lines)
        val kind = findKind(lines)
        val name = findName(lines, kind)
        return ParsedCard(
            name = name,
            setCode = setCode,
            number = numberHit?.first,
            rarity = numberHit?.second,
            kind = kind,
        )
    }

    /** 全角英数字→半角、余計な空白の整理。 */
    fun normalize(text: String): String = buildString {
        for (c in text) {
            append(
                when (c) {
                    in '！'..'～' -> (c.code - 0xFEE0).toChar()
                    '　' -> ' '
                    'ー' -> if (isEmpty() || !last().isJapanese()) '-' else c
                    else -> c
                },
            )
        }
    }.replace(Regex("""\s+"""), " ").trim()

    // ---- 弾記号 ----

    private fun findSetCode(lines: List<OcrLine>): String? {
        data class Candidate(val code: String, val score: Float)

        val candidates = mutableListOf<Candidate>()
        for (line in lines) {
            val positionScore = bottomLeftScore(line.box)
            PromoCodeRegex.findAll(line.text).forEach {
                candidates += Candidate(it.value.uppercase(), positionScore + 0.5f)
            }
            SetCodeRegex.findAll(line.text).forEach { m ->
                val rawDigits = m.groupValues[2]
                val prefix = m.groupValues[1].uppercase().replace("5V", "SV")
                // "SMILE" などの誤検出防止：SV 以外は本物の数字を最低 1 つ要求
                if (prefix != "SV" && rawDigits.none { it.isDigit() }) return@forEach
                val digits = rawDigits.map { fixDigit(it) }.joinToString("")
                if (digits.startsWith("0")) return@forEach
                val suffix = m.groupValues[3]
                val code = prefix + digits + suffix
                // 'S' 1 文字 + 数字だけ、のような短いものは位置が下部でないと採用しない
                val shortPenalty = if (prefix.length == 1 && suffix.isEmpty()) 0.3f else 0f
                candidates += Candidate(code, positionScore - shortPenalty)
            }
        }
        return candidates.filter { it.score > 0.2f || lines.all { l -> l.box == null } }
            .maxByOrNull { it.score }?.code
    }

    // ---- カード番号 + レアリティ ----

    private fun findNumber(lines: List<OcrLine>): Pair<String, String?>? {
        data class Candidate(val number: String, val rarity: String?, val score: Float)

        val candidates = mutableListOf<Candidate>()
        for (line in lines) {
            for (m in NumberRegex.findAll(line.text)) {
                val left = m.groupValues[1].map { fixDigit(it) }.joinToString("")
                val rightRaw = m.groupValues[2]
                if (m.groupValues[1].none { it.isDigit() }) continue
                val right = if (rightRaw.contains("-P")) {
                    rightRaw.uppercase()
                } else {
                    if (rightRaw.none { it.isDigit() }) continue
                    rightRaw.map { fixDigit(it) }.joinToString("").padStart(3, '0')
                }
                val leftNum = left.toIntOrNull() ?: continue
                if (leftNum == 0) continue
                val number = "${left.padStart(3, '0')}/$right"
                val tail = line.text.substring(m.range.last + 1)
                val rarity = RarityAfterNumberRegex.find(tail)?.groupValues?.get(1)?.uppercase()
                    ?.takeIf { it in KnownRarities }
                val score = bottomScore(line.box) + if (rarity != null) 0.2f else 0f
                candidates += Candidate(number, rarity, score)
            }
        }
        val best = candidates.filter { it.score > 0.3f || lines.all { l -> l.box == null } }
            .maxByOrNull { it.score } ?: return null
        return best.number to best.rarity
    }

    // ---- 種類 ----

    private fun findKind(lines: List<OcrLine>): CardKind? {
        val header = lines.filter { (it.box?.top ?: 0f) < 0.22f }
        val headerText = header.joinToString(" ") { it.text }
        return when {
            HpRegex.containsMatchIn(headerText.replace(" ", "")) -> CardKind.MONSTER
            TrainerWords.any { headerText.contains(it) } -> CardKind.TRAINER
            headerText.contains("エネルギー") -> CardKind.ENERGY
            lines.any { HpRegex.containsMatchIn(it.text.replace(" ", "")) } -> CardKind.MONSTER
            else -> null
        }
    }

    // ---- カード名 ----

    private fun findName(lines: List<OcrLine>, kind: CardKind?): String? {
        val hasBoxes = lines.any { it.box != null }
        val pool = if (hasBoxes) {
            lines.filter { it.box != null && it.box.top < 0.25f && it.box.centerX < 0.85f }
        } else {
            lines.take(6)
        }
        val candidates = pool.mapNotNull { line ->
            if (line.text.contains("から進化") || line.text.contains("進化させる")) return@mapNotNull null
            val cleaned = cleanName(line.text)
            if (cleaned.length < 2) return@mapNotNull null
            val japaneseRatio = cleaned.count { it.isJapanese() }.toFloat() / cleaned.length
            if (japaneseRatio < 0.5f && !cleaned.endsWith("ex", ignoreCase = true)) return@mapNotNull null
            line to cleaned
        }
        if (candidates.isEmpty()) return null
        if (!hasBoxes) return candidates.first().second
        // 名前は上部で一番大きい文字
        return candidates.maxByOrNull { (line, _) ->
            val h = line.box!!.height
            // トレーナーズ/エネルギーはヘッダー(種類名)より少し下に大きく名前がある
            val kindBonus = if (kind != CardKind.MONSTER && line.box.top > 0.04f) 0.01f else 0f
            h + kindBonus
        }?.second
    }

    private fun cleanName(text: String): String {
        var t = text
        t = t.replace(HpRegex, " ")
        for (w in NameNoiseWords) t = t.replace(w, " ")
        // 先頭・末尾の記号や数字（HP の残骸、タイプアイコンの誤認識など）
        t = t.replace(Regex("""[0-9]{2,}"""), " ")
        t = t.trim { !it.isJapanese() && !it.isLetter() }
        return t.replace(Regex("""\s+"""), "").trim()
    }

    // ---- helpers ----

    private fun fixDigit(c: Char): Char = when (c) {
        'O', 'o' -> '0'
        'I', 'l' -> '1'
        'B' -> '8'
        else -> c
    }

    /** カード下部ほど高スコア（0..1）。位置なしは 0.5。 */
    private fun bottomScore(box: NormRect?): Float = when {
        box == null -> 0.5f
        else -> box.centerY.coerceIn(0f, 1f)
    }

    /** カード左下ほど高スコア。 */
    private fun bottomLeftScore(box: NormRect?): Float = when {
        box == null -> 0.5f
        else -> box.centerY.coerceIn(0f, 1f) - 0.3f * box.left.coerceIn(0f, 1f)
    }

    private fun Char.isJapanese(): Boolean =
        this in '぀'..'ゟ' || // ひらがな
            this in '゠'..'ヿ' || // カタカナ
            this in '一'..'鿿' || // 漢字
            this == '・' || this == 'ー'
}

/**
 * ライブプレビューで毎フレーム得られる結果を蓄積し、最も多く読めた値を採用する。
 * 1 フレームの誤読に引きずられないようにするため。
 */
class ScanAccumulator(private val maxFrames: Int = 12) {
    private val frames = ArrayDeque<ParsedCard>()

    fun add(parsed: ParsedCard): ParsedCard {
        if (!parsed.isEmpty) {
            frames.addLast(parsed)
            while (frames.size > maxFrames) frames.removeFirst()
        }
        return best()
    }

    fun best(): ParsedCard = ParsedCard(
        name = mode { it.name },
        setCode = mode { it.setCode },
        number = mode { it.number },
        rarity = mode { it.rarity },
        kind = mode { it.kind },
    )

    fun reset() = frames.clear()

    private fun <T> mode(selector: (ParsedCard) -> T?): T? =
        frames.mapNotNull(selector).groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
}

/** 撮影結果 + 自動で埋めた値を合成する（撮影時の OCR を優先、欠けた項目はライブ結果で補完）。 */
fun ParsedCard.mergeWith(fallback: ParsedCard): ParsedCard = ParsedCard(
    name = name ?: fallback.name,
    setCode = setCode ?: fallback.setCode,
    number = number ?: fallback.number,
    rarity = rarity ?: fallback.rarity,
    kind = kind ?: fallback.kind,
)
