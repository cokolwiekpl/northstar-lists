package pl.northstar.lists.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import pl.northstar.lists.AppContainer
import pl.northstar.lists.R
import pl.northstar.lists.data.HistoryEntity
import pl.northstar.lists.data.rankHistory

/**
 * The words remembered for suggestions, shared by all lists, the most strongly suggested first.
 * Tapping a word opens correcting and deleting it; neither changes the items on the lists.
 */
@Composable
fun HistoryScreen(container: AppContainer, onBack: () -> Unit) {
    val repo = container.repo
    val history by repo.history.collectAsStateWithLifecycle(initialValue = null as List<HistoryEntity>?)
    val words = remember(history) { history?.let { rankHistory(it, System.currentTimeMillis()) } }
    var editing by remember { mutableStateOf<HistoryEntity?>(null) }
    var clearing by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            AppBar(stringResource(R.string.history_title), onBack = onBack) {
                IconButton(onClick = { clearing = true }, enabled = !words.isNullOrEmpty()) {
                    Icon(AppIcons.DeleteSweep, stringResource(R.string.history_clear))
                }
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            OfflineBanner(container)
            when {
                words == null -> Unit
                words.isEmpty() -> Text(
                    stringResource(R.string.history_empty),
                    modifier = Modifier.fillMaxWidth().padding(32.dp),
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(words, key = { it.id }) { word ->
                        WordRow(word.text, onClick = { editing = word })
                    }
                }
            }
        }
    }

    editing?.let { word ->
        TextDialog(
            title = stringResource(R.string.history_edit),
            initial = word.text,
            confirmLabel = stringResource(R.string.save),
            onConfirm = { repo.editHistory(word.id, it) },
            onDismiss = { editing = null },
            onDelete = { repo.deleteHistory(word.id) },
        )
    }
    if (clearing) {
        ConfirmDialog(
            title = stringResource(R.string.history_clear_title),
            text = stringResource(R.string.history_clear_text),
            confirmLabel = stringResource(R.string.clear),
            onConfirm = repo::clearHistory,
            onDismiss = { clearing = false },
        )
    }
}

@Composable
private fun WordRow(text: String, onClick: () -> Unit) {
    val palette = LocalPalette.current
    Surface(
        color = palette.card,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, palette.cardBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Box(
            contentAlignment = Alignment.CenterStart,
            modifier = Modifier
                .clickable(onClickLabel = stringResource(R.string.action_edit), onClick = onClick)
                .heightIn(min = 56.dp)
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Text(text, fontSize = 17.sp, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}
