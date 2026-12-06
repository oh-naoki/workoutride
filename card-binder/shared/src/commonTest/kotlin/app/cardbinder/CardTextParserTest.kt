package app.cardbinder

import app.cardbinder.model.CardKind
import app.cardbinder.ocr.CardTextParser
import app.cardbinder.ocr.NormRect
import app.cardbinder.ocr.OcrLine
import app.cardbinder.ocr.ScanAccumulator
import app.cardbinder.ocr.ParsedCard
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CardTextParserTest {

    private fun line(text: String, top: Float, left: Float = 0.05f, height: Float = 0.03f, right: Float = 0.6f) =
        OcrLine(text, NormRect(left, top, right, top + height))

    @Test
    fun parsesMonsterCard() {
        val result = CardTextParser.parse(
            listOf(
                line("たね", top = 0.03f, height = 0.02f, right = 0.15f),
                line("ピカチュウex", top = 0.04f, left = 0.18f, height = 0.05f),
                line("HP 200", top = 0.04f, left = 0.7f, height = 0.04f, right = 0.9f),
                line("このポケモンは、ダメージを受けない。", top = 0.6f),
                line("G SV8a 123/187 SAR", top = 0.95f, height = 0.015f),
            ),
        )
        assertEquals("ピカチュウex", result.name)
        assertEquals("SV8a", result.setCode)
        assertEquals("123/187", result.number)
        assertEquals("SAR", result.rarity)
        assertEquals(CardKind.MONSTER, result.kind)
    }

    @Test
    fun fixesCommonOcrConfusions() {
        val result = CardTextParser.parse(
            listOf(
                line("ナンジャモ", top = 0.08f, height = 0.06f),
                line("サポート", top = 0.03f, height = 0.02f),
                line("5VBa", top = 0.94f, height = 0.015f, right = 0.15f),
                line("O9l/l87 SR", top = 0.94f, left = 0.17f, height = 0.015f),
            ),
        )
        assertEquals("SV8a", result.setCode)
        assertEquals("091/187", result.number)
        assertEquals("SR", result.rarity)
        assertEquals("ナンジャモ", result.name)
        assertEquals(CardKind.TRAINER, result.kind)
    }

    @Test
    fun fullWidthAndPromo() {
        val result = CardTextParser.parse(
            listOf(
                line("リザードン", top = 0.05f, height = 0.05f),
                line("ＨＰ１８０", top = 0.05f, left = 0.7f, right = 0.95f),
                line("０４５／ＳＶ－Ｐ", top = 0.95f, height = 0.015f),
            ),
        )
        assertEquals("045/SV-P", result.number)
        assertEquals("リザードン", result.name)
    }

    @Test
    fun ignoresWordsThatLookLikeCodes() {
        val result = CardTextParser.parse(listOf(line("SMILE", top = 0.95f)))
        assertNull(result.setCode)
    }

    @Test
    fun withoutPositions() {
        val result = CardTextParser.parse(
            listOf(OcrLine("ミュウツー"), OcrLine("HP130"), OcrLine("SV2a 150/165 R")),
        )
        assertEquals("ミュウツー", result.name)
        assertEquals("SV2a", result.setCode)
        assertEquals("150/165", result.number)
        assertEquals("R", result.rarity)
    }

    @Test
    fun accumulatorPicksMostFrequent() {
        val acc = ScanAccumulator()
        acc.add(ParsedCard(setCode = "SV8a", number = "123/187"))
        acc.add(ParsedCard(setCode = "SV8", number = "123/187"))
        val best = acc.add(ParsedCard(setCode = "SV8a", number = "128/187"))
        assertEquals("SV8a", best.setCode)
        assertEquals("123/187", best.number)
    }
}
