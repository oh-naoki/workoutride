package app.cardbinder.ui.edit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.cardbinder.model.CardCondition
import app.cardbinder.model.CardKind
import app.cardbinder.model.RarityPresets
import app.cardbinder.ui.components.CardImage
import app.cardbinder.ui.theme.BinderColors

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CardEditScreen(
    state: CardEditUiState,
    vm: CardEditViewModel,
    onBack: () -> Unit,
    onSave: () -> Unit,
    onDelete: () -> Unit,
) {
    var confirmDelete by remember { mutableStateOf(false) }
    Scaffold(
        containerColor = BinderColors.Leather,
        topBar = {
            TopAppBar(
                title = { Text(if (state.isNew) "カードを登録" else "カードを編集") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "戻る") }
                },
                actions = {
                    if (!state.isNew) {
                        IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Default.Delete, "削除") }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BinderColors.LeatherDark),
            )
        },
        bottomBar = {
            Surface(color = BinderColors.LeatherDark) {
                Button(
                    onClick = onSave,
                    enabled = state.canSave,
                    modifier = Modifier.fillMaxWidth().padding(16.dp).imePadding(),
                ) {
                    if (state.isSaving) CircularProgressIndicator(Modifier.width(20.dp).height(20.dp), strokeWidth = 2.dp)
                    else Text(if (state.isNew) "保存する" else "更新する")
                }
            }
        },
    ) { padding ->
        if (state.isLoading) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.Top) {
                CardImage(
                    path = state.imagePath,
                    placeholderText = "画像なし",
                    modifier = Modifier.width(132.dp),
                    maxSizePx = 900,
                )
                Spacer(Modifier.width(12.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.fromScan) {
                        val ok = state.autoFilled.isNotEmpty()
                        AssistChip(
                            onClick = {},
                            label = { Text(if (ok) "自動入力しました" else "文字を読み取れませんでした") },
                            leadingIcon = { Icon(Icons.Default.AutoAwesome, null) },
                        )
                        Text(
                            "緑の枠は自動入力された項目です。間違いがあれば修正してから保存してください。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text("枚数", style = MaterialTheme.typography.labelMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FilledTonalIconButton(onClick = { vm.onQuantity(state.quantity - 1) }, enabled = state.quantity > 1) {
                            Icon(Icons.Default.Remove, "減らす")
                        }
                        Text(
                            "${state.quantity}",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                        FilledTonalIconButton(onClick = { vm.onQuantity(state.quantity + 1) }) {
                            Icon(Icons.Default.Add, "増やす")
                        }
                    }
                }
            }

            Field("名前", state.name, vm::onName, auto = "name" in state.autoFilled)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(
                    "弾（例: SV8a）", state.setCode, vm::onSetCode, Modifier.weight(1f),
                    auto = "setCode" in state.autoFilled, capitalization = KeyboardCapitalization.Characters,
                )
                Field(
                    "番号（例: 123/187）", state.number, vm::onNumber, Modifier.weight(1f),
                    auto = "number" in state.autoFilled, keyboardType = KeyboardType.Uri,
                )
            }

            Field(
                "レアリティ", state.rarity, vm::onRarity,
                auto = "rarity" in state.autoFilled, capitalization = KeyboardCapitalization.Characters,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                RarityPresets.forEach { r ->
                    FilterChip(selected = state.rarity == r, onClick = { vm.onRarity(r) }, label = { Text(r) })
                }
            }

            Section("種類")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CardKind.entries.forEach { k ->
                    FilterChip(selected = state.kind == k, onClick = { vm.onKind(k) }, label = { Text(k.label) })
                }
            }

            Section("状態")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CardCondition.entries.forEach { c ->
                    FilterChip(selected = state.condition == c, onClick = { vm.onCondition(c) }, label = { Text(c.label) })
                }
            }

            Field("価格メモ（1枚あたり・円）", state.priceText, vm::onPrice, keyboardType = KeyboardType.Number)
            OutlinedTextField(
                value = state.note,
                onValueChange = vm::onNote,
                label = { Text("メモ") },
                modifier = Modifier.fillMaxWidth(),
                minLines = 3,
            )

            if (state.rawText.isNotBlank()) {
                var showRaw by remember { mutableStateOf(false) }
                TextButton(onClick = { showRaw = !showRaw }) {
                    Text(if (showRaw) "読み取ったテキストを隠す" else "読み取ったテキストを見る")
                }
                if (showRaw) {
                    Surface(color = BinderColors.Page, shape = MaterialTheme.shapes.small) {
                        Text(
                            state.rawText,
                            modifier = Modifier.padding(12.dp),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("このカードを削除しますか？") },
            text = { Text("削除後、しばらくの間は一覧の「元に戻す」で取り消せます。") },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; onDelete() }) { Text("削除") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("キャンセル") } },
        )
    }
}

@Composable
private fun Section(title: String) {
    Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier.fillMaxWidth(),
    auto: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    capitalization: KeyboardCapitalization = KeyboardCapitalization.None,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        modifier = modifier,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, capitalization = capitalization),
        colors = if (auto) {
            androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                unfocusedBorderColor = BinderColors.AutoFilled,
                focusedBorderColor = BinderColors.AutoFilled,
            )
        } else {
            androidx.compose.material3.OutlinedTextFieldDefaults.colors()
        },
    )
}
