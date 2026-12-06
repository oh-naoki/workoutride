package app.cardbinder.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.cardbinder.AppGraph
import app.cardbinder.platform.PlatformBackHandler
import app.cardbinder.platform.ScanOutcome
import app.cardbinder.platform.rememberCsvSharer
import app.cardbinder.platform.rememberGalleryScanner
import app.cardbinder.ui.edit.CardEditScreen
import app.cardbinder.ui.edit.CardEditViewModel
import app.cardbinder.ui.list.CardListScreen
import app.cardbinder.ui.list.CardListViewModel
import app.cardbinder.ui.scan.ScanScreen
import app.cardbinder.ui.theme.CardBinderTheme
import app.cardbinder.util.formatDateTime
import kotlinx.coroutines.launch

private enum class Screen { LIST, SCAN, EDIT }

@Composable
fun App() {
    CardBinderTheme {
        val listVm = viewModel { CardListViewModel(AppGraph.repository) }
        val editVm = viewModel { CardEditViewModel(AppGraph.repository, AppGraph.imageStorage) }
        val listState by listVm.uiState.collectAsStateWithLifecycle()
        val editState by editVm.state.collectAsStateWithLifecycle()
        val snackbar = remember { SnackbarHostState() }
        val scope = rememberCoroutineScope()

        var screen by rememberSaveable { mutableStateOf(Screen.LIST) }
        var processing by remember { mutableStateOf(false) }

        LaunchedEffect(Unit) {
            listVm.messages.collect { msg ->
                // 新しいメッセージが来たら前のものは閉じる（=取り消し期限切れ扱い）
                snackbar.currentSnackbarData?.dismiss()
                scope.launch {
                    val result = snackbar.showSnackbar(
                        message = msg.text,
                        actionLabel = msg.actionLabel,
                        withDismissAction = msg.actionLabel != null,
                        duration = if (msg.actionLabel != null) SnackbarDuration.Long else SnackbarDuration.Short,
                    )
                    if (result == SnackbarResult.ActionPerformed) msg.onAction() else msg.onDismiss()
                }
            }
        }

        fun openEditorWith(outcome: ScanOutcome?) {
            editVm.startNew(outcome)
            screen = Screen.EDIT
        }

        val launchGallery = rememberGalleryScanner(
            onProcessing = { processing = it },
            onResult = { outcome -> if (outcome != null) openEditorWith(outcome) },
        )
        val shareCsv = rememberCsvSharer()

        Box(Modifier.fillMaxSize()) {
            when (screen) {
                Screen.LIST -> CardListScreen(
                    state = listState,
                    snackbarHostState = snackbar,
                    onQueryChange = listVm::onQueryChange,
                    onSetSelected = listVm::onSetSelected,
                    onSortChange = listVm::onSortChange,
                    onCardClick = { card ->
                        editVm.load(card.id)
                        screen = Screen.EDIT
                    },
                    onScanClick = { screen = Screen.SCAN },
                    onGalleryClick = launchGallery,
                    onManualAddClick = { openEditorWith(null) },
                    onExportCsv = {
                        scope.launch {
                            val csv = listVm.buildCsv(::formatDateTime)
                            shareCsv("cards_${formatDateTime(app.cardbinder.platform.currentTimeMillis(), compact = true)}.csv", csv)
                        }
                    },
                )

                Screen.SCAN -> {
                    PlatformBackHandler { screen = Screen.LIST }
                    ScanScreen(
                        onClose = { screen = Screen.LIST },
                        onScanned = { openEditorWith(it) },
                        onGallery = launchGallery,
                        onError = { listVm.showMessage(it); screen = Screen.LIST },
                    )
                }

                Screen.EDIT -> {
                    val back = {
                        editVm.discard()
                        screen = Screen.LIST
                    }
                    PlatformBackHandler(onBack = back)
                    CardEditScreen(
                        state = editState,
                        vm = editVm,
                        onBack = back,
                        onSave = {
                            editVm.save { result ->
                                listVm.onSaved(result)
                                screen = Screen.LIST
                            }
                        },
                        onDelete = {
                            editVm.currentForDelete()?.let(listVm::delete)
                            screen = Screen.LIST
                        },
                    )
                }
            }

            if (processing) {
                Box(
                    Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(12.dp))
                        Text("画像を読み取っています…", color = Color.White)
                    }
                }
            }
        }
    }
}
