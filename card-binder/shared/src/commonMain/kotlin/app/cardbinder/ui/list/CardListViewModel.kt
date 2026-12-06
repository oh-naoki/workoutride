package app.cardbinder.ui.list

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.cardbinder.data.CardRepository
import app.cardbinder.data.SaveResult
import app.cardbinder.model.Card
import app.cardbinder.model.SortOrder
import app.cardbinder.util.CardCsv
import app.cardbinder.util.NaturalOrder
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CollectionStats(val totalQuantity: Int = 0, val kinds: Int = 0, val totalPrice: Long = 0)

data class CardListUiState(
    val cards: List<Card> = emptyList(),
    val query: String = "",
    val selectedSet: String? = null,
    val sets: List<String> = emptyList(),
    val sort: SortOrder = SortOrder.ADDED,
    val stats: CollectionStats = CollectionStats(),
    val filteredStats: CollectionStats? = null,
    val isLoading: Boolean = true,
    val isCollectionEmpty: Boolean = false,
)

/** Snackbar に出すメッセージ。[actionLabel] があれば操作可能。 */
data class UiMessage(
    val text: String,
    val actionLabel: String? = null,
    val onAction: () -> Unit = {},
    val onDismiss: () -> Unit = {},
)

private data class Filter(val query: String = "", val set: String? = null, val sort: SortOrder = SortOrder.ADDED)

class CardListViewModel(private val repository: CardRepository) : ViewModel() {

    private val filter = MutableStateFlow(Filter())
    private val _messages = Channel<UiMessage>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()

    val uiState: StateFlow<CardListUiState> = combine(repository.observeCards(), filter) { all, f ->
        val sets = all.map { it.setCode }.filter { it.isNotBlank() }.distinct().sortedWith(NaturalOrder)
        val selectedSet = f.set?.takeIf { it in sets }
        val q = f.query.trim()
        val filtered = all.asSequence()
            .filter { selectedSet == null || it.setCode == selectedSet }
            .filter { q.isEmpty() || it.matches(q) }
            .toList()
            .sortedWith(comparatorFor(f.sort))
        val isFiltered = selectedSet != null || q.isNotEmpty()
        CardListUiState(
            cards = filtered,
            query = f.query,
            selectedSet = selectedSet,
            sets = sets,
            sort = f.sort,
            stats = all.stats(),
            filteredStats = if (isFiltered) filtered.stats() else null,
            isLoading = false,
            isCollectionEmpty = all.isEmpty(),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CardListUiState())

    fun onQueryChange(query: String) = filter.update { it.copy(query = query) }
    fun onSetSelected(set: String?) = filter.update { it.copy(set = set) }
    fun onSortChange(sort: SortOrder) = filter.update { it.copy(sort = sort) }

    /** 削除（Snackbar から取り消し可能）。画像ファイルは取り消し期限後に消す。 */
    fun delete(card: Card) {
        viewModelScope.launch {
            repository.delete(card)
            _messages.send(
                UiMessage(
                    text = "「${card.name.ifBlank { "カード" }}」を削除しました",
                    actionLabel = "元に戻す",
                    onAction = { viewModelScope.launch { repository.restore(card) } },
                    onDismiss = { repository.purgeImage(card) },
                ),
            )
        }
    }

    fun onSaved(result: SaveResult) {
        val name = result.card.name.ifBlank { "カード" }
        val text = if (result.merged) {
            "同じカードがあったので枚数を加算しました（$name ×${result.card.quantity}）"
        } else {
            "「$name」を保存しました"
        }
        _messages.trySend(UiMessage(text))
    }

    fun showMessage(text: String) {
        _messages.trySend(UiMessage(text))
    }

    /** 全カード（絞り込みに関係なく）を CSV 化する。 */
    suspend fun buildCsv(formatDate: (Long) -> String): String =
        CardCsv.build(repository.getAll().sortedWith(comparatorFor(SortOrder.SET_NUMBER)), formatDate)

    private fun Card.matches(q: String): Boolean =
        name.contains(q, ignoreCase = true) ||
            setCode.contains(q, ignoreCase = true) ||
            number.contains(q) ||
            rarity.equals(q, ignoreCase = true) ||
            note.contains(q, ignoreCase = true)

    private fun List<Card>.stats() = CollectionStats(
        totalQuantity = sumOf { it.quantity },
        kinds = size,
        totalPrice = sumOf { it.totalPrice },
    )

    companion object {
        fun comparatorFor(sort: SortOrder): Comparator<Card> = when (sort) {
            SortOrder.ADDED -> compareByDescending<Card> { it.createdAt }.thenByDescending { it.id }
            SortOrder.SET_NUMBER -> Comparator<Card> { a, b ->
                val emptyA = a.setCode.isBlank()
                val emptyB = b.setCode.isBlank()
                if (emptyA != emptyB) return@Comparator if (emptyA) 1 else -1
                NaturalOrder.compare(a.setCode, b.setCode)
            }.then(compareBy { it.number.substringBefore('/').toIntOrNull() ?: Int.MAX_VALUE })
                .thenBy { it.name }
            SortOrder.NAME -> compareBy<Card> { it.name.isBlank() }.thenBy { it.name }
            SortOrder.PRICE -> compareByDescending<Card> { it.price ?: -1 }.thenBy { it.name }
            SortOrder.QUANTITY -> compareByDescending<Card> { it.quantity }.thenBy { it.name }
        }
    }
}
