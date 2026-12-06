package app.cardbinder.ui.list

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.cardbinder.model.Card
import app.cardbinder.model.SortOrder
import app.cardbinder.ui.components.CardImage
import app.cardbinder.ui.theme.BinderColors
import app.cardbinder.util.formatYen

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CardListScreen(
    state: CardListUiState,
    snackbarHostState: SnackbarHostState,
    onQueryChange: (String) -> Unit,
    onSetSelected: (String?) -> Unit,
    onSortChange: (SortOrder) -> Unit,
    onCardClick: (Card) -> Unit,
    onScanClick: () -> Unit,
    onGalleryClick: () -> Unit,
    onManualAddClick: () -> Unit,
    onExportCsv: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Scaffold(
        containerColor = BinderColors.Leather,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("カードバインダー", fontWeight = FontWeight.Bold) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BinderColors.LeatherDark),
                actions = {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "メニュー")
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("CSV エクスポート") },
                            leadingIcon = { Icon(Icons.Default.FileDownload, null) },
                            enabled = !state.isCollectionEmpty,
                            onClick = { menuOpen = false; onExportCsv() },
                        )
                        DropdownMenuItem(
                            text = { Text("手入力で追加") },
                            leadingIcon = { Icon(Icons.Default.EditNote, null) },
                            onClick = { menuOpen = false; onManualAddClick() },
                        )
                    }
                },
            )
        },
        floatingActionButton = {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SmallFloatingActionButton(
                    onClick = onGalleryClick,
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                ) { Icon(Icons.Default.PhotoLibrary, contentDescription = "ギャラリーから登録") }
                ExtendedFloatingActionButton(
                    onClick = onScanClick,
                    icon = { Icon(Icons.Default.PhotoCamera, null) },
                    text = { Text("スキャン") },
                )
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            StatsBar(state)
            SearchField(state.query, onQueryChange)
            FilterRow(state, onSetSelected, onSortChange)
            when {
                state.isLoading -> Unit
                state.isCollectionEmpty -> EmptyBinder(Modifier.weight(1f), onScanClick)
                state.cards.isEmpty() -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text("条件に合うカードがありません", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                else -> BinderGrid(state.cards, onCardClick, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun StatsBar(state: CardListUiState) {
    val stats = state.stats
    Surface(color = BinderColors.LeatherDark) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                StatItem("合計枚数", "${stats.totalQuantity}枚")
                StatItem("種類数", "${stats.kinds}種")
                StatItem("価格合計", formatYen(stats.totalPrice))
            }
            state.filteredStats?.let { f ->
                Text(
                    "表示中: ${f.kinds}種 / ${f.totalQuantity}枚 / ${formatYen(f.totalPrice)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun StatItem(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium, color = BinderColors.Gold, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun SearchField(query: String, onQueryChange: (String) -> Unit) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        placeholder = { Text("名前・弾・番号・メモで検索") },
        leadingIcon = { Icon(Icons.Default.Search, null) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) { Icon(Icons.Default.Clear, "クリア") }
            }
        },
        singleLine = true,
        shape = RoundedCornerShape(24.dp),
        colors = OutlinedTextFieldDefaults.colors(
            unfocusedContainerColor = BinderColors.Page,
            focusedContainerColor = BinderColors.Page,
        ),
    )
}

@Composable
private fun FilterRow(
    state: CardListUiState,
    onSetSelected: (String?) -> Unit,
    onSortChange: (SortOrder) -> Unit,
) {
    var sortOpen by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        LazyRow(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item {
                FilterChip(
                    selected = state.selectedSet == null,
                    onClick = { onSetSelected(null) },
                    label = { Text("すべて") },
                )
            }
            items(state.sets) { set ->
                FilterChip(
                    selected = state.selectedSet == set,
                    onClick = { onSetSelected(if (state.selectedSet == set) null else set) },
                    label = { Text(set) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    ),
                )
            }
        }
        Box {
            TextButton(onClick = { sortOpen = true }) {
                Icon(Icons.AutoMirrored.Filled.Sort, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(state.sort.label)
            }
            DropdownMenu(expanded = sortOpen, onDismissRequest = { sortOpen = false }) {
                SortOrder.entries.forEach { order ->
                    DropdownMenuItem(
                        text = { Text(order.label) },
                        trailingIcon = { if (order == state.sort) Icon(Icons.Default.Check, null) },
                        onClick = { sortOpen = false; onSortChange(order) },
                    )
                }
            }
        }
    }
}

@Composable
private fun BinderGrid(cards: List<Card>, onCardClick: (Card) -> Unit, modifier: Modifier) {
    // バインダーのページ：縫い目風の破線枠の中に 3 列のポケット
    Box(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .background(BinderColors.Page, RoundedCornerShape(12.dp))
            .drawBehind {
                val inset = 5.dp.toPx()
                drawRoundRect(
                    color = BinderColors.Stitch,
                    topLeft = Offset(inset, inset),
                    size = size.copy(width = size.width - inset * 2, height = size.height - inset * 2),
                    cornerRadius = CornerRadius(9.dp.toPx()),
                    style = Stroke(width = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))),
                )
            },
    ) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 140.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(cards, key = { it.id }) { card ->
                BinderPocket(card, onClick = { onCardClick(card) })
            }
        }
    }
}

@Composable
private fun BinderPocket(card: Card, onClick: () -> Unit) {
    Column(Modifier.clickable(onClick = onClick)) {
        Box {
            CardImage(
                path = card.imagePath,
                placeholderText = card.name.ifBlank { "${card.setCode} ${card.number}" },
                modifier = Modifier.fillMaxWidth(),
                maxSizePx = 360,
            )
            if (card.quantity > 1) {
                Text(
                    "×${card.quantity}",
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .background(BinderColors.Gold, RoundedCornerShape(8.dp))
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                    color = BinderColors.OnGold,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
            if (card.rarity.isNotBlank()) {
                Text(
                    card.rarity,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(4.dp)
                        .background(BinderColors.LeatherDark.copy(alpha = 0.8f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = BinderColors.Gold,
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            card.name.ifBlank { "（名前なし）" },
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            listOf(card.setCode, card.number).filter { it.isNotBlank() }.joinToString(" "),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

@Composable
private fun EmptyBinder(modifier: Modifier, onScanClick: () -> Unit) {
    Column(
        modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Default.PhotoCamera, null, tint = BinderColors.Gold, modifier = Modifier.size(56.dp))
        Spacer(Modifier.height(12.dp))
        Text("バインダーは空です", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        Text(
            "「スキャン」でカードをカメラにかざすと、\n弾記号・番号・名前を読み取って登録できます",
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
        TextButton(onClick = onScanClick) { Text("スキャンをはじめる") }
    }
}
