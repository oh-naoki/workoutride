package app.cardbinder.model

/** アプリ内で扱うカード 1 行（= 弾・番号・状態の組み合わせ）。 */
data class Card(
    val id: Long = 0,
    val name: String = "",
    val setCode: String = "",
    val number: String = "",
    val rarity: String = "",
    val kind: CardKind = CardKind.UNKNOWN,
    val condition: CardCondition = CardCondition.NEAR_MINT,
    val quantity: Int = 1,
    /** 1 枚あたりの価格メモ（円）。未入力は null。 */
    val price: Int? = null,
    val note: String = "",
    /** 切り出したカード画像（JPEG）の絶対パス。 */
    val imagePath: String? = null,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
) {
    val totalPrice: Long get() = (price ?: 0).toLong() * quantity
}

enum class CardKind(val label: String) {
    MONSTER("ポケモン"),
    TRAINER("トレーナーズ"),
    ENERGY("エネルギー"),
    UNKNOWN("未分類");

    companion object {
        fun fromName(name: String?): CardKind = entries.firstOrNull { it.name == name } ?: UNKNOWN
    }
}

enum class CardCondition(val label: String) {
    MINT("美品"),
    NEAR_MINT("良品"),
    PLAYED("傷あり"),
    DAMAGED("ダメージ大");

    companion object {
        fun fromName(name: String?): CardCondition = entries.firstOrNull { it.name == name } ?: NEAR_MINT
    }
}

enum class SortOrder(val label: String) {
    ADDED("追加順"),
    SET_NUMBER("弾・番号順"),
    NAME("名前"),
    PRICE("価格"),
    QUANTITY("枚数"),
}

/** よく使うレアリティ候補（入力補助用）。自由入力も可。 */
val RarityPresets = listOf("C", "U", "R", "RR", "RRR", "AR", "SR", "SAR", "UR", "HR", "ACE", "S", "SSR", "CHR", "CSR", "K", "PR")
