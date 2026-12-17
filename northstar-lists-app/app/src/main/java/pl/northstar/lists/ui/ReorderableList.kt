package pl.northstar.lists.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import pl.northstar.lists.data.positionBetween
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

/**
 * A list whose rows can be reordered by dragging a handle.
 *
 * While dragging, rows only move on screen. On drop, [onMoved] receives the id of the moved row
 * and its new position (a number between its neighbours' positions), so only that one row
 * has to be saved.
 *
 * @param row draws a row; `handle` is the modifier for the element the user drags.
 */
@Composable
fun <T> ReorderableList(
    items: List<T>,
    key: (T) -> String,
    position: (T) -> Double,
    onMoved: (id: String, position: Double) -> Unit,
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    spacing: Dp = 0.dp,
    row: @Composable (item: T, dragging: Boolean, handle: Modifier) -> Unit,
) {
    // On-screen order: applies from the start of a drag until the database returns the new order.
    var pending by remember { mutableStateOf<List<T>?>(null) }
    var dragging by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(items) {
        if (!dragging) pending = null
    }

    val reorder = rememberReorderableLazyListState(state) { from, to ->
        pending = (pending ?: items).toMutableList().apply { add(to.index, removeAt(from.index)) }
    }

    fun drop(id: String) {
        dragging = false
        val order = pending ?: return
        val index = order.indexOfFirst { key(it) == id }
        if (index < 0) {
            pending = null
            return
        }
        val current = position(order[index])
        val target = positionBetween(
            previous = order.getOrNull(index - 1)?.let(position),
            next = order.getOrNull(index + 1)?.let(position),
            current = current,
        )
        if (target == current) {
            pending = null
            return
        }
        onMoved(id, target)
        // Safety net: if the save did not change the data, do not keep the on-screen order forever.
        scope.launch {
            delay(1500)
            if (!dragging) pending = null
        }
    }

    LazyColumn(
        modifier = modifier,
        state = state,
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(spacing),
    ) {
        items(pending ?: items, key = { key(it) }) { item ->
            ReorderableItem(reorder, key = key(item)) { isDragging ->
                val handle = Modifier.draggableHandle(
                    onDragStarted = { dragging = true },
                    onDragStopped = { drop(key(item)) },
                )
                row(item, isDragging, handle)
            }
        }
    }
}
