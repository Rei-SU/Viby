package space.ondavi.android

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity

@OptIn(ExperimentalSharedTransitionApi::class)
internal class PlayerTransition(val shared: SharedTransitionScope, val visibility: AnimatedVisibilityScope)

internal val LocalPlayerTransition = staticCompositionLocalOf<PlayerTransition?> { null }

@Composable
@OptIn(ExperimentalSharedTransitionApi::class)
internal fun OndaviPlayerExpansion(
    expanded: Boolean,
    player: @Composable () -> Unit,
    browse: @Composable () -> Unit
) {
    val browseState = rememberSaveableStateHolder()
    SharedTransitionLayout(Modifier.fillMaxSize()) {
        val sharedScope = this
        AnimatedContent(
            targetState = expanded,
            modifier = Modifier.fillMaxSize(),
            transitionSpec = {
                (fadeIn(OndaviMotion.player()) togetherWith fadeOut(OndaviMotion.player())).apply {
                    targetContentZIndex = if (targetState) 1f else -1f
                }.using(null)
            },
            label = "Now Playing expansion"
        ) { showPlayer ->
            CompositionLocalProvider(LocalPlayerTransition provides PlayerTransition(sharedScope, this)) {
                if (showPlayer) player() else browseState.SaveableStateProvider("browse", browse)
            }
        }
    }
}

@Composable
@OptIn(ExperimentalSharedTransitionApi::class)
internal fun Modifier.sharedPlayerPart(mediaId: String, part: String, artwork: Boolean = false): Modifier {
    val transition = LocalPlayerTransition.current ?: return this
    return with(transition.shared) {
        val state = rememberSharedContentState(key = mediaId to part)
        val bounds = BoundsTransform { _, _ -> OndaviMotion.player<Rect>() }
        if (artwork) {
            sharedElement(state, transition.visibility, boundsTransform = bounds)
        } else {
            sharedBounds(
                state, transition.visibility, boundsTransform = bounds,
                enter = fadeIn(OndaviMotion.player()), exit = fadeOut(OndaviMotion.player())
            )
        }
    }
}

@Composable
internal fun Modifier.ondaviPageEntry(destination: Any): Modifier {
    val progress = remember { Animatable(1f) }
    val previous = remember { mutableStateOf(destination) }
    val distance = with(LocalDensity.current) { OndaviSpace.medium.toPx() }
    LaunchedEffect(destination) {
        if (destination != previous.value) {
            previous.value = destination
            progress.snapTo(0f)
            progress.animateTo(1f, OndaviMotion.screen())
        }
    }
    return graphicsLayer {
        alpha = progress.value
        translationY = distance * (1f - progress.value)
    }
}

@Composable
internal fun Modifier.ondaviSheetEntry(): Modifier {
    val progress = remember { Animatable(0f) }
    val distance = with(LocalDensity.current) { OndaviSpace.screen.toPx() }
    LaunchedEffect(Unit) { progress.animateTo(1f, OndaviMotion.sheet()) }
    return graphicsLayer {
        alpha = progress.value
        translationY = distance * (1f - progress.value)
    }
}
