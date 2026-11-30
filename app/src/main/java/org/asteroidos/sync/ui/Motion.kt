/*
 * AsteroidOSSync
 * Copyright (c) 2026 AsteroidOS
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */

package org.asteroidos.sync.ui

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntOffset
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch

/** How one screen takes the place of another */
enum class Move { FORWARD, BACK, UP, DOWN, FADE }

/** Not on a screen that is on its way out: it takes no input and shows what it has shown */
val LocalScreenActive = compositionLocalOf { true }

/** [value] as it was when the screen began to leave */
@Composable
fun <T> whileActive(value: T): T {
    val kept = remember { arrayOfNulls<Any?>(1).also { it[0] = value } }
    if (LocalScreenActive.current) kept[0] = value
    @Suppress("UNCHECKED_CAST")
    return kept[0] as T
}

/** From here on a transition only rings out */
private const val SETTLED = 0.6f

/** A part of the width, for both of the screens */
private const val SLIDE = 5

private class Specs(val slide: FiniteAnimationSpec<IntOffset>, val enter: FiniteAnimationSpec<Float>, val exit: FiniteAnimationSpec<Float>)

private fun AnimatedContentTransitionScope<*>.transform(move: Move, specs: Specs): ContentTransform {
    val towards = when (move) {
        Move.FORWARD -> SlideDirection.Start
        Move.BACK -> SlideDirection.End
        Move.UP -> SlideDirection.Up
        Move.DOWN -> SlideDirection.Down
        Move.FADE -> return fadeIn(specs.enter) togetherWith fadeOut(specs.exit) using null
    }
    return fadeIn(specs.enter) + slideIntoContainer(towards, specs.slide) { it / SLIDE } togetherWith
            fadeOut(specs.exit) + slideOutOfContainer(towards, specs.slide) { it / SLIDE } using null
}

/**
 * Shows [target] and moves to it from what was shown before. Each screen keeps its saved state as long as
 * [keep] says so. The back gesture draws [back] in under the finger and ends in [onBack]; without [back]
 * it is not taken.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun <S : Enum<S>> ScreenHost(
    target: S,
    move: (from: S, to: S) -> Move,
    modifier: Modifier = Modifier,
    back: S? = null,
    onBack: () -> Unit = {},
    keep: (S) -> Boolean = { true },
    content: @Composable (S) -> Unit
) {
    val state = remember { SeekableTransitionState(target) }
    val transition = rememberTransition(state)
    val holder = rememberSaveableStateHolder()
    val shown = remember { mutableSetOf<S>() }
    val parentActive = LocalScreenActive.current

    // The screen that the gesture began on; it only counts while that is still the target
    var seekingFrom by remember { mutableStateOf<S?>(null) }
    val seeking = seekingFrom == target
    val currentTarget by rememberUpdatedState(target)
    val currentBack by rememberUpdatedState(back)
    val currentActive by rememberUpdatedState(parentActive)
    val currentOnBack by rememberUpdatedState(onBack)
    val currentKeep by rememberUpdatedState(keep)

    val scheme = MaterialTheme.motionScheme
    val own = remember(scheme) { Specs(scheme.defaultSpatialSpec(), scheme.defaultEffectsSpec(), scheme.fastEffectsSpec()) }
    // The finger gives the time, and the same way for the same distance
    val finger = remember { Specs(tween(easing = LinearEasing), tween(easing = LinearEasing), tween(easing = LinearEasing)) }
    val settle = remember(scheme) { scheme.defaultSpatialSpec<Float>() }

    PredictiveBackHandler(back != null && parentActive) { events ->
        val from = currentTarget
        val to = currentBack
        val animated = (currentCoroutineContext()[MotionDurationScale]?.scaleFactor ?: 1f) > 0f
        // Decided once, so that nothing jumps to a finger that was not followed before
        var led: Boolean? = null
        try {
            events.collect { event ->
                if (!animated || to == null || currentTarget != from) return@collect
                if (led == null) {
                    val coming = state.targetState == from && state.currentState != from
                    led = if (coming) state.fraction >= SETTLED else state.targetState == from || state.targetState == to
                    if (led == true) {
                        seekingFrom = from
                        // What is left of its way cannot be seen
                        if (coming) state.snapTo(from)
                    }
                }
                if (led == true) state.seekTo(event.progress.coerceIn(0f, 1f), to)
            }
            // What the gesture was about can be gone
            if (currentTarget == from && currentActive) currentOnBack()
        } finally {
            seekingFrom = null
        }
    }
    LaunchedEffect(target, seeking) {
        if (seeking) return@LaunchedEffect
        if (state.currentState != target) state.animateTo(target)
        else if (state.targetState != target) {
            // Given up, or turned round on the way
            animate(state.fraction, 0f, animationSpec = settle) { value, _ ->
                if (value > 0f) launch { state.seekTo(value.coerceAtMost(1f)) }
            }
            state.snapTo(target)
        }
    }
    LaunchedEffect(target, state.currentState) {
        shown += target
        if (state.currentState != target) return@LaunchedEffect
        shown.filter { it != target && !currentKeep(it) }.forEach {
            holder.removeState(it.name)
            shown -= it
        }
    }

    // Under the finger the screen that may stay lies above, and takes the taps if it does
    val layers = remember { HashMap<S, Float>() }
    transition.AnimatedContent(
        modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceContainer),
        transitionSpec = {
            val led = seekingFrom != null
            transform(move(initialState, targetState), if (led) finger else own).also {
                it.targetContentZIndex = (layers[initialState] ?: 0f) - (if (led) 1f else 0f)
                layers[targetState] = it.targetContentZIndex
            }
        }
    ) { screen ->
        val active = parentActive && screen == target
        CompositionLocalProvider(LocalScreenActive provides active) {
            Box(if (active) Modifier.fillMaxSize() else Modifier.fillMaxSize().leaving()) {
                holder.SaveableStateProvider(screen.name) { content(screen) }
            }
        }
    }
}

/** Neither touched nor read out any more */
private fun Modifier.leaving() = clearAndSetSemantics {}.pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
    }
}

/** One thing in the place of another, where nothing moves */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun <T> Fade(
    target: T,
    modifier: Modifier = Modifier,
    key: (T) -> Any? = { it },
    alignment: Alignment = Alignment.TopStart,
    content: @Composable (T) -> Unit
) {
    val scheme = MaterialTheme.motionScheme
    AnimatedContent(
        target, modifier,
        transitionSpec = {
            fadeIn(scheme.defaultEffectsSpec()) togetherWith fadeOut(scheme.fastEffectsSpec()) using
                    SizeTransform(clip = false) { _, _ -> scheme.defaultSpatialSpec() }
        },
        contentAlignment = alignment, contentKey = key
    ) { content(it) }
}

/** An entry of a lazy list that comes, goes or moves */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LazyItemScope.entryMotion() = with(MaterialTheme.motionScheme) {
    Modifier.animateItem(defaultEffectsSpec(), defaultSpatialSpec(), fastEffectsSpec())
}

/** The same in a grid */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LazyGridItemScope.entryMotion() = with(MaterialTheme.motionScheme) {
    Modifier.animateItem(defaultEffectsSpec(), defaultSpatialSpec(), fastEffectsSpec())
}
