package pl.northstar.lists.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.map
import pl.northstar.lists.AppContainer
import pl.northstar.lists.R
import pl.northstar.lists.data.ItemEntity
import pl.northstar.lists.data.ListEntity
import pl.northstar.lists.data.historyKey
import pl.northstar.lists.data.suggest

/** Result of the first database read of a list; tells "not loaded yet" apart from "no such list". */
private class Loaded(val list: ListEntity?)

/** A single list: items to check off and the add bar at the bottom. */
@Composable
fun ListScreen(container: AppContainer, listId: String, onBack: () -> Unit) {
    val repo = container.repo
    val loaded by remember(listId) { repo.observeList(listId).map(::Loaded) }
        .collectAsStateWithLifecycle(initialValue = null as Loaded?)
    val items by remember(listId) { repo.observeItems(listId) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val history by repo.history.collectAsStateWithLifecycle(initialValue = emptyList())

    val list = loaded?.list
    // The list was deleted (possibly on another device): go back to the lists overview.
    LaunchedEffect(loaded) {
        val l = loaded
        if (l != null && (l.list == null || l.list.deleted)) onBack()
    }

    var input by rememberSaveable { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var deletingList by remember { mutableStateOf(false) }
    var deletingChecked by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<ItemEntity?>(null) }
    var scrollToTop by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val checkedCount = items.count { it.checked }
    val suggestions = remember(input, history, items) {
        val waiting = items.filter { !it.checked }.mapTo(HashSet()) { historyKey(it.text) }
        suggest(input, history, waiting, System.currentTimeMillis())
    }

    val add = { text: String ->
        if (text.isNotBlank()) {
            repo.addItem(listId, text)
            input = ""
            scrollToTop = true
        }
    }

    // A new item lands at the top; scroll there once the database returns the updated list.
    LaunchedEffect(items) {
        if (scrollToTop) {
            scrollToTop = false
            listState.animateScrollToItem(0)
        }
    }

    Scaffold(
        topBar = {
            AppBar(list?.name.orEmpty(), onBack = onBack) {
                IconButton(onClick = { deletingChecked = true }, enabled = checkedCount > 0) {
                    Icon(AppIcons.DeleteSweep, stringResource(R.string.delete_checked))
                }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(AppIcons.MoreVert, stringResource(R.string.more)) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.check_all)) },
                            leadingIcon = { Icon(AppIcons.DoneAll, null) },
                            enabled = checkedCount < items.size,
                            onClick = { menu = false; repo.setAllChecked(listId, true) },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.uncheck_all)) },
                            leadingIcon = { Icon(AppIcons.RemoveDone, null) },
                            enabled = checkedCount > 0,
                            onClick = { menu = false; repo.setAllChecked(listId, false) },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.rename_list)) },
                            leadingIcon = { Icon(AppIcons.Edit, null) },
                            onClick = { menu = false; renaming = true },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.delete_list)) },
                            leadingIcon = { Icon(AppIcons.Delete, null) },
                            onClick = { menu = false; deletingList = true },
                        )
                    }
                }
            }
        },
        bottomBar = { InputBar(input, { input = it }, suggestions, add, repo::forgetWord) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            OfflineBanner(container)
            if (items.isEmpty() && loaded != null) {
                Text(
                    stringResource(R.string.list_empty),
                    modifier = Modifier.fillMaxWidth().padding(32.dp),
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                ReorderableList(
                    items = items,
                    key = { it.id },
                    position = { it.position },
                    onMoved = repo::moveItem,
                    modifier = Modifier.fillMaxSize(),
                    state = listState,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    spacing = 6.dp,
                ) { item, dragging, handle ->
                    ItemRow(
                        item = item,
                        dragging = dragging,
                        handle = handle,
                        onToggle = { repo.setChecked(item.id, !item.checked) },
                        onEdit = { editing = item },
                    )
                }
            }
        }
    }

    if (renaming && list != null) {
        TextDialog(
            title = stringResource(R.string.rename_list),
            initial = list.name,
            confirmLabel = stringResource(R.string.save),
            onConfirm = { repo.renameList(listId, it) },
            onDismiss = { renaming = false },
        )
    }
    if (deletingList && list != null) {
        ConfirmDialog(
            title = stringResource(R.string.delete_list_title, list.name),
            text = stringResource(R.string.delete_list_text),
            confirmLabel = stringResource(R.string.delete),
            onConfirm = { repo.deleteList(listId) },
            onDismiss = { deletingList = false },
        )
    }
    if (deletingChecked) {
        ConfirmDialog(
            title = stringResource(R.string.delete_checked_title),
            text = pluralStringResource(R.plurals.delete_checked_text, checkedCount, checkedCount),
            confirmLabel = stringResource(R.string.delete),
            onConfirm = { repo.deleteChecked(listId) },
            onDismiss = { deletingChecked = false },
        )
    }
    editing?.let { item ->
        TextDialog(
            title = stringResource(R.string.edit_item),
            initial = item.text,
            confirmLabel = stringResource(R.string.save),
            onConfirm = { repo.editItem(item.id, it) },
            onDismiss = { editing = null },
            onDelete = { repo.deleteItem(item.id) },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ItemRow(
    item: ItemEntity,
    dragging: Boolean,
    handle: Modifier,
    onToggle: () -> Unit,
    onEdit: () -> Unit,
) {
    val palette = LocalPalette.current
    Surface(
        color = if (item.checked && !dragging) palette.cardDone else palette.card,
        shape = RoundedCornerShape(14.dp),
        border = if (item.checked || dragging) null else BorderStroke(1.dp, palette.cardBorder),
        shadowElevation = if (dragging) 6.dp else 0.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .combinedClickable(
                    onClick = onToggle,
                    onClickLabel = stringResource(if (item.checked) R.string.action_uncheck else R.string.action_check),
                    onLongClick = onEdit,
                    onLongClickLabel = stringResource(R.string.action_edit),
                )
                .heightIn(min = 56.dp)
                .padding(start = 14.dp),
        ) {
            RoundCheck(item.checked)
            Text(
                item.text,
                fontSize = 17.sp,
                color = if (item.checked) palette.done else MaterialTheme.colorScheme.onSurface,
                textDecoration = if (item.checked) TextDecoration.LineThrough else null,
                modifier = Modifier.weight(1f).padding(start = 14.dp, top = 12.dp, bottom = 12.dp),
            )
            Icon(
                AppIcons.DragIndicator,
                stringResource(R.string.drag_to_reorder),
                tint = palette.handle,
                modifier = handle.padding(16.dp),
            )
        }
    }
}

/** Round check mark. It does not react to touch itself: the whole item card toggles it. */
@Composable
private fun RoundCheck(checked: Boolean) {
    val palette = LocalPalette.current
    val modifier = Modifier.size(24.dp).clip(CircleShape)
    if (checked) {
        Box(contentAlignment = Alignment.Center, modifier = modifier.background(palette.done)) {
            Icon(AppIcons.Check, null, tint = palette.cardDone, modifier = Modifier.size(16.dp))
        }
    } else {
        Box(modifier.border(2.dp, palette.handle, CircleShape))
    }
}

/** A suggested word: a tap adds it to the list, a long press offers to stop suggesting it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Suggestion(text: String, onAdd: () -> Unit, onForget: () -> Unit) {
    val palette = LocalPalette.current
    var menu by remember { mutableStateOf(false) }
    // The vertical padding keeps the touch target 48 dp tall around the 32 dp pill.
    Box(Modifier.padding(vertical = 8.dp)) {
        Surface(color = palette.card, shape = CircleShape, border = BorderStroke(1.dp, palette.cardBorder)) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .combinedClickable(
                        onClick = onAdd,
                        onLongClick = { menu = true },
                        onLongClickLabel = stringResource(R.string.remove_suggestion),
                    )
                    .height(32.dp)
                    .padding(horizontal = 16.dp),
            ) {
                Text(
                    text,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
        // Not focusable, so the text field keeps the focus and the keyboard stays open.
        DropdownMenu(
            expanded = menu,
            onDismissRequest = { menu = false },
            properties = PopupProperties(focusable = false),
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.remove_suggestion)) },
                onClick = { menu = false; onForget() },
            )
        }
    }
}

/** The add bar pinned above the keyboard: a rounded field, a button and suggestions above them. */
@Composable
private fun InputBar(
    input: String,
    onInput: (String) -> Unit,
    suggestions: List<String>,
    onAdd: (String) -> Unit,
    onForget: (String) -> Unit,
) {
    val palette = LocalPalette.current
    Surface(color = MaterialTheme.colorScheme.background) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.navigationBarsPadding().imePadding().padding(vertical = 10.dp),
        ) {
            if (suggestions.isNotEmpty()) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(suggestions, key = { it }) { text ->
                        Suggestion(text, onAdd = { onAdd(text) }, onForget = { onForget(text) })
                    }
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(horizontal = 12.dp),
            ) {
                TextField(
                    value = input,
                    onValueChange = onInput,
                    placeholder = { Text(stringResource(R.string.add_item_hint), fontSize = 17.sp) },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 17.sp),
                    shape = RoundedCornerShape(28.dp),
                    modifier = Modifier
                        .weight(1f)
                        .border(1.dp, palette.cardBorder, RoundedCornerShape(28.dp)),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = palette.field,
                        unfocusedContainerColor = palette.field,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                    ),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Done,
                    ),
                    // The keyboard stays open so several items can be added in a row.
                    keyboardActions = KeyboardActions(onDone = { onAdd(input) }),
                )
                FilledIconButton(
                    onClick = { onAdd(input) },
                    enabled = input.isNotBlank(),
                    modifier = Modifier.size(52.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = palette.accent,
                        contentColor = palette.onAccent,
                        disabledContainerColor = palette.accent.copy(alpha = 0.35f),
                        disabledContentColor = palette.onAccent,
                    ),
                ) {
                    Icon(AppIcons.Add, stringResource(R.string.add_item))
                }
            }
        }
    }
}
