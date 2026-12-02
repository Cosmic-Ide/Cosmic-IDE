/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui.theme

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.navigation3.scene.Scene

/**
 * Provides whether system animations are disabled (`ANIMATOR_DURATION_SCALE == 0f`).
 * All custom springs, wavy progress indicators, and screen transitions should honor this flag.
 */
val LocalReducedMotion = staticCompositionLocalOf { false }

private fun readReducedMotion(context: Context): Boolean = runCatching {
    Settings.Global.getFloat(
        context.contentResolver,
        Settings.Global.ANIMATOR_DURATION_SCALE,
        1f,
    ) == 0f
}.getOrDefault(false)

/**
 * Reactively observes Android's global animator duration scale so reduced-motion mode
 * takes effect immediately without recreating the activity.
 */
@Composable
fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    var reducedMotion by remember(context) { mutableStateOf(readReducedMotion(context)) }

    DisposableEffect(context) {
        val uri = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                reducedMotion = readReducedMotion(context)
            }
        }
        val registered = runCatching {
            context.contentResolver.registerContentObserver(uri, false, observer)
            true
        }.getOrDefault(false)

        onDispose {
            if (registered) {
                runCatching { context.contentResolver.unregisterContentObserver(observer) }
            }
        }
    }

    return reducedMotion
}

/**
 * Instant [MotionScheme] fallback used whenever [LocalReducedMotion] is active.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
object ReducedMotionScheme : MotionScheme {
    override fun <T> defaultSpatialSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> fastSpatialSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> slowSpatialSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> defaultEffectsSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> fastEffectsSpec(): FiniteAnimationSpec<T> = snap()
    override fun <T> slowEffectsSpec(): FiniteAnimationSpec<T> = snap()
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
fun cosmicMotionScheme(reducedMotion: Boolean): MotionScheme =
    if (reducedMotion) ReducedMotionScheme else MotionScheme.expressive()

private val NavSpatialSpring: FiniteAnimationSpec<IntOffset> = spring(
    dampingRatio = 0.88f,
    stiffness = 440f,
)

private val NavEffectsSpring: FiniteAnimationSpec<Float> = spring(
    dampingRatio = 1f,
    stiffness = 700f,
)

fun <T : Any> expressiveNavTransitionSpec(
    reducedMotion: Boolean,
): AnimatedContentTransitionScope<Scene<T>>.() -> ContentTransform = {
    if (reducedMotion) {
        EnterTransition.None togetherWith ExitTransition.None
    } else {
        (slideInHorizontally(animationSpec = NavSpatialSpring) { fullWidth -> (fullWidth * 0.14f).toInt() } +
            fadeIn(animationSpec = NavEffectsSpring)) togetherWith
            (slideOutHorizontally(animationSpec = NavSpatialSpring) { fullWidth -> -(fullWidth * 0.06f).toInt() } +
                fadeOut(animationSpec = NavEffectsSpring))
    }
}

fun <T : Any> expressiveNavPopTransitionSpec(
    reducedMotion: Boolean,
): AnimatedContentTransitionScope<Scene<T>>.() -> ContentTransform = {
    if (reducedMotion) {
        EnterTransition.None togetherWith ExitTransition.None
    } else {
        (slideInHorizontally(animationSpec = NavSpatialSpring) { fullWidth -> -(fullWidth * 0.08f).toInt() } +
            fadeIn(animationSpec = NavEffectsSpring)) togetherWith
            (slideOutHorizontally(animationSpec = NavSpatialSpring) { fullWidth -> (fullWidth * 0.16f).toInt() } +
                fadeOut(animationSpec = NavEffectsSpring))
    }
}

fun <T : Any> expressiveNavPredictivePopTransitionSpec(
    reducedMotion: Boolean,
): AnimatedContentTransitionScope<Scene<T>>.(Int) -> ContentTransform = { _ ->
    if (reducedMotion) {
        EnterTransition.None togetherWith ExitTransition.None
    } else {
        (slideInHorizontally(animationSpec = NavSpatialSpring) { fullWidth -> -(fullWidth * 0.08f).toInt() } +
            fadeIn(animationSpec = NavEffectsSpring)) togetherWith
            (slideOutHorizontally(animationSpec = NavSpatialSpring) { fullWidth -> (fullWidth * 0.16f).toInt() } +
                fadeOut(animationSpec = NavEffectsSpring))
    }
}
