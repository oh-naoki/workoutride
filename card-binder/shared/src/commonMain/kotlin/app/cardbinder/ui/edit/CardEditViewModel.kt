package app.cardbinder.ui.edit

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.cardbinder.data.CardRepository
import app.cardbinder.data.SaveResult
import app.cardbinder.model.Card
import app.cardbinder.model.CardCondition
import app.cardbinder.model.CardKind
import app.cardbinder.platform.ImageStorage
import app.cardbinder.platform.ScanOutcome
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CardEditUiState(
    val isNew: Boolean = true,
    val isLoading: Boolean = false,
    val isSaving: Boolean = false,
    val name: String = "",
    val setCode: String = "",
    val number: String = "",
    val rarity: String = "",
    val kind: CardKind = CardKind.UNKNOWN,
    val condition: CardCondition = CardCondition.NEAR_MINT,
    val quantity: Int = 1,
    val priceText: String = "",
    val note: String = "",
    val imagePath: String? = null,
    val rawText: String = "",
    /** OCR で自動入力できた項目（UI でハイライト）。 */
    val autoFilled: Set<String> = emptySet(),
    val fromScan: Boolean = false,
    val original: Card? = null,
) {
    val canSave: Boolean get() = !isSaving && (name.isNotBlank() || (setCode.isNotBlank() && number.isNotBlank()))
}

class CardEditViewModel(
    private val repository: CardRepository,
    private val imageStorage: ImageStorage,
) : ViewModel() {

    private val _state = MutableStateFlow(CardEditUiState())
    val state: StateFlow<CardEditUiState> = _state.asStateFlow()

    /** 新規登録を開始（スキャン結果があれば初期値に）。 */
    fun startNew(outcome: ScanOutcome?) {
        val p = outcome?.parsed
        _state.value = CardEditUiState(
            isNew = true,
            name = p?.name.orEmpty(),
            setCode = p?.setCode.orEmpty(),
            number = p?.number.orEmpty(),
            rarity = p?.rarity.orEmpty(),
            kind = p?.kind ?: CardKind.UNKNOWN,
            imagePath = outcome?.imagePath,
            rawText = outcome?.rawText.orEmpty(),
            fromScan = outcome != null,
            autoFilled = buildSet {
                if (p?.name != null) add("name")
                if (p?.setCode != null) add("setCode")
                if (p?.number != null) add("number")
                if (p?.rarity != null) add("rarity")
                if (p?.kind != null) add("kind")
            },
        )
    }

    fun load(id: Long) {
        _state.value = CardEditUiState(isNew = false, isLoading = true)
        viewModelScope.launch {
            val card = repository.find(id) ?: return@launch
            _state.value = CardEditUiState(
                isNew = false,
                name = card.name,
                setCode = card.setCode,
                number = card.number,
                rarity = card.rarity,
                kind = card.kind,
                condition = card.condition,
                quantity = card.quantity,
                priceText = card.price?.toString().orEmpty(),
                note = card.note,
                imagePath = card.imagePath,
                original = card,
            )
        }
    }

    fun onName(v: String) = _state.update { it.copy(name = v, autoFilled = it.autoFilled - "name") }
    fun onSetCode(v: String) = _state.update { it.copy(setCode = v, autoFilled = it.autoFilled - "setCode") }
    fun onNumber(v: String) = _state.update { it.copy(number = v, autoFilled = it.autoFilled - "number") }
    fun onRarity(v: String) = _state.update { it.copy(rarity = v.uppercase(), autoFilled = it.autoFilled - "rarity") }
    fun onKind(v: CardKind) = _state.update { it.copy(kind = v, autoFilled = it.autoFilled - "kind") }
    fun onCondition(v: CardCondition) = _state.update { it.copy(condition = v) }
    fun onQuantity(v: Int) = _state.update { it.copy(quantity = v.coerceIn(1, 999)) }
    fun onPrice(v: String) = _state.update { it.copy(priceText = v.filter { c -> c.isDigit() }.take(9)) }
    fun onNote(v: String) = _state.update { it.copy(note = v) }

    fun save(onDone: (SaveResult) -> Unit) {
        val s = _state.value
        if (!s.canSave) return
        _state.update { it.copy(isSaving = true) }
        viewModelScope.launch {
            val base = s.original ?: Card()
            val card = base.copy(
                name = s.name,
                setCode = s.setCode,
                number = s.number,
                rarity = s.rarity,
                kind = s.kind,
                condition = s.condition,
                quantity = s.quantity,
                price = s.priceText.toIntOrNull(),
                note = s.note,
                imagePath = s.imagePath,
            )
            val result = if (s.isNew) repository.addOrMerge(card) else repository.update(card)
            // 保存したので、この画面の状態を破棄しても画像は消さない
            _state.value = CardEditUiState()
            onDone(result)
        }
    }

    /** 保存せずに閉じる。新規スキャンで作った画像は不要なので削除。 */
    fun discard() {
        val s = _state.value
        if (s.isNew) s.imagePath?.let { imageStorage.delete(it) }
        _state.value = CardEditUiState()
    }

    /** 削除用に現在のカードを返す（実際の削除と取り消しは一覧側）。 */
    fun currentForDelete(): Card? {
        val card = _state.value.original
        _state.value = CardEditUiState()
        return card
    }
}
