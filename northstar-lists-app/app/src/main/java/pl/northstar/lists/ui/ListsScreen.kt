package pl.northstar.lists.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import pl.northstar.lists.AppContainer
import pl.northstar.lists.R
import pl.northstar.lists.data.ListEntity
import pl.northstar.lists.data.SyncStatus
import pl.northstar.lists.data.UpdateState

/** Main screen: every list as a card with the initial of its name. */
@Composable
fun ListsScreen(container: AppContainer, onOpen: (String) -> Unit, onHistory: () -> Unit) {
    val repo = container.repo
    val palette = LocalPalette.current
    val lists by repo.lists.collectAsStateWithLifecycle(initialValue = null as List<ListEntity>?)
    var creating by remember { mutableStateOf(false) }
    var showAccount by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<ListEntity?>(null) }
    var deleting by remember { mutableStateOf<ListEntity?>(null) }

    Scaffold(
        topBar = {
            AppBar(stringResource(R.string.lists_title)) {
                IconButton(onClick = onHistory) {
                    Icon(AppIcons.History, stringResource(R.string.history_title))
                }
                IconButton(onClick = { showAccount = true }) {
                    Icon(AppIcons.Person, stringResource(R.string.sync_and_account))
                }
            }
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { creating = true },
                icon = { Icon(AppIcons.Add, null) },
                text = { Text(stringResource(R.string.new_list)) },
                shape = RoundedCornerShape(16.dp),
                containerColor = palette.accent,
                contentColor = palette.onAccent,
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            OfflineBanner(container)
            UpdateBanner(container)
            val current = lists
            when {
                current == null -> Unit
                current.isEmpty() -> Text(
                    stringResource(R.string.lists_empty),
                    modifier = Modifier.fillMaxWidth().padding(32.dp),
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> ReorderableList(
                    items = current,
                    key = { it.id },
                    position = { it.position },
                    onMoved = repo::moveList,
                    modifier = Modifier.fillMaxSize(),
                    // Bottom padding leaves room for the New list button so it does not cover the last card.
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                    spacing = 10.dp,
                ) { list, dragging, handle ->
                    ListCard(
                        list = list,
                        dragging = dragging,
                        handle = handle,
                        onOpen = { onOpen(list.id) },
                        onRename = { renaming = list },
                        onDelete = { deleting = list },
                    )
                }
            }
        }
    }

    if (creating) {
        TextDialog(
            title = stringResource(R.string.new_list),
            initial = "",
            confirmLabel = stringResource(R.string.add),
            onConfirm = repo::createList,
            onDismiss = { creating = false },
        )
    }
    renaming?.let { list ->
        TextDialog(
            title = stringResource(R.string.rename_list),
            initial = list.name,
            confirmLabel = stringResource(R.string.save),
            onConfirm = { repo.renameList(list.id, it) },
            onDismiss = { renaming = null },
        )
    }
    deleting?.let { list ->
        ConfirmDialog(
            title = stringResource(R.string.delete_list_title, list.name),
            text = stringResource(R.string.delete_list_text),
            confirmLabel = stringResource(R.string.delete),
            onConfirm = { repo.deleteList(list.id) },
            onDismiss = { deleting = null },
        )
    }
    if (showAccount) AccountDialog(container, onDismiss = { showAccount = false })
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ListCard(
    list: ListEntity,
    dragging: Boolean,
    handle: Modifier,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    val palette = LocalPalette.current
    var menu by remember { mutableStateOf(false) }

    Surface(
        color = palette.card,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(18.dp),
        border = if (dragging) null else BorderStroke(1.dp, palette.cardBorder),
        shadowElevation = if (dragging) 6.dp else 0.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Box {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .combinedClickable(
                        onClick = onOpen,
                        onLongClick = { menu = true },
                        onLongClickLabel = stringResource(R.string.more),
                    )
                    .heightIn(min = 72.dp)
                    .padding(start = 14.dp, end = 4.dp),
            ) {
                Monogram(list.name)
                Text(
                    list.name,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 18.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(start = 14.dp, top = 12.dp, bottom = 12.dp),
                )
                Icon(
                    AppIcons.DragIndicator,
                    stringResource(R.string.drag_to_reorder),
                    tint = palette.handle,
                    modifier = handle.padding(16.dp),
                )
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.rename)) },
                    leadingIcon = { Icon(AppIcons.Edit, null) },
                    onClick = { menu = false; onRename() },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.delete)) },
                    leadingIcon = { Icon(AppIcons.Delete, null) },
                    onClick = { menu = false; onDelete() },
                )
            }
        }
    }
}

/** Tile with the first letter (or digit) of the list name; makes lists easy to tell apart at a glance. */
@Composable
private fun Monogram(name: String) {
    val palette = LocalPalette.current
    val letter = name.trim().firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "•"
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(40.dp)
            .background(palette.monogram, RoundedCornerShape(12.dp)),
    ) {
        Text(letter, color = palette.onMonogram, fontWeight = FontWeight.Bold, fontSize = 18.sp)
    }
}

/** Banner saying that changes are waiting for the connection to come back. */
@Composable
fun OfflineBanner(container: AppContainer) {
    val status by container.sync.status.collectAsStateWithLifecycle()
    if (status != SyncStatus.Offline) return
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Text(
            stringResource(R.string.offline_banner),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
        )
    }
}

/** Offers a newer app build found on the server and shows how installing it is going. */
@Composable
fun UpdateBanner(container: AppContainer) {
    val state by container.updater.state.collectAsStateWithLifecycle()
    val (text, action) = when (val s = state) {
        UpdateState.None -> return
        is UpdateState.Available -> stringResource(R.string.update_available, s.release.versionName) to R.string.update_install
        is UpdateState.Downloading -> stringResource(R.string.update_downloading, s.percent) to null
        is UpdateState.Installing -> stringResource(R.string.update_installing) to null
        is UpdateState.Failed -> stringResource(R.string.update_failed) to R.string.update_retry
    }
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 14.dp, end = 4.dp)) {
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f).padding(vertical = 14.dp),
            )
            if (action != null) {
                TextButton(onClick = container.updater::install) { Text(stringResource(action)) }
            }
        }
    }
}
