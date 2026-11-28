package space.ondavi.android

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

internal class QueueReorder(val list: LazyListState, private val edgePx: Float) {
    var draggedKey by mutableStateOf<String?>(null)
        private set
    private var top by mutableFloatStateOf(0f)
    private var size = 0
    private var requestedTarget: String? = null

    fun begin(key: String) {
        val item = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key } ?: return
        draggedKey = key
        top = item.offset.toFloat()
        size = item.size
        requestedTarget = null
    }

    fun dragBy(delta: Float, move: (String, String) -> Unit) {
        if (draggedKey == null) return
        top += delta
        moveAcrossRows(move)
    }

    fun translation(key: String): Float {
        if (draggedKey != key) return 0f
        val offset = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }?.offset ?: return 0f
        return top - offset
    }

    fun finish() {
        draggedKey = null
        requestedTarget = null
    }

    fun edgeScroll(): Float {
        val bounds = list.layoutInfo
        val middle = top + size / 2f
        val upper = bounds.viewportStartOffset + edgePx
        val lower = bounds.viewportEndOffset - edgePx
        return when {
            middle < upper && list.canScrollBackward -> ((middle - upper) * 0.18f).coerceAtLeast(-edgePx / 2)
            middle > lower && list.canScrollForward -> ((middle - lower) * 0.18f).coerceAtMost(edgePx / 2)
            else -> 0f
        }
    }

    fun moveAcrossRows(move: (String, String) -> Unit) {
        val current = draggedKey ?: return
        val middle = top + size / 2f
        val target = list.layoutInfo.visibleItemsInfo.firstOrNull {
            it.key is String && (it.key as String).startsWith(QUEUE_ROW_PREFIX) &&
                middle >= it.offset && middle < it.offset + it.size
        }?.key as? String ?: return
        if (current == target) {
            requestedTarget = null
        } else if (target != requestedTarget) {
            requestedTarget = target
            move(current.removePrefix(QUEUE_ROW_PREFIX), target.removePrefix(QUEUE_ROW_PREFIX))
        }
    }
}

internal const val QUEUE_ROW_PREFIX = "queue:"
private val gripIcon = playerIcon("Drag to reorder", "M8 6h1m6 0h1M8 12h1m6 0h1M8 18h1m6 0h1", filled = false)

@Composable
internal fun rememberQueueReorder(list: LazyListState, move: (String, String) -> Unit): QueueReorder {
    val edgePx = with(LocalDensity.current) { 64.dp.toPx() }
    val state = remember(list, edgePx) { QueueReorder(list, edgePx) }
    val currentMove by rememberUpdatedState(move)
    LaunchedEffect(state.draggedKey) {
        while (state.draggedKey != null) {
            val distance = state.edgeScroll()
            if (distance != 0f) {
                list.scrollBy(distance)
                state.moveAcrossRows(currentMove)
            }
            delay(16)
        }
    }
    return state
}

@Composable
internal fun QueueDragHandle(key: String, state: QueueReorder, move: (String, String) -> Unit) {
    val currentMove by rememberUpdatedState(move)
    Box(
        Modifier.size(44.dp).pointerInput(key, state) {
            detectDragGestures(
                onDragStart = { state.begin(key) },
                onDragEnd = state::finish,
                onDragCancel = state::finish
            ) { change, amount ->
                change.consume()
                state.dragBy(amount.y, currentMove)
            }
        }, contentAlignment = Alignment.Center
    ) {
        Icon(
            gripIcon, contentDescription = "Drag to reorder",
            modifier = Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
