package com.sumit.muzixx.utils

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize

object AnimationUtil {

    val subScreens = setOf("Auth", "Settings", "Integration", "Permissions", "ListenTogether")

    val expressiveOffsetSpring = spring<IntOffset>(
        dampingRatio = Spring.DampingRatioLowBouncy,
        stiffness = Spring.StiffnessMediumLow
    )

    val expressiveSizeSpring = spring<IntSize>(
        dampingRatio = Spring.DampingRatioLowBouncy,
        stiffness = Spring.StiffnessMediumLow
    )

    val expressiveDpSpring = spring<Dp>(
        dampingRatio = Spring.DampingRatioLowBouncy,
        stiffness = Spring.StiffnessMediumLow
    )

    val fullPlayerExitSpring = spring<IntOffset>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMedium
    )

    private val defaultFadeSpec = tween<Float>(durationMillis = 300)

    fun screenTransition(): AnimatedContentTransitionScope<String>.() -> ContentTransform = {
        when (targetState) {
            "Profile" if initialState in subScreens -> {
                slideInHorizontally(animationSpec = expressiveOffsetSpring, initialOffsetX = { -it }) +
                        fadeIn(defaultFadeSpec) togetherWith
                        slideOutHorizontally(animationSpec = expressiveOffsetSpring, targetOffsetX = { it }) +
                        fadeOut(defaultFadeSpec)
            }
            in subScreens -> {
                slideInHorizontally(animationSpec = expressiveOffsetSpring, initialOffsetX = { it }) +
                        fadeIn(defaultFadeSpec) togetherWith
                        slideOutHorizontally(animationSpec = expressiveOffsetSpring, targetOffsetX = { -it }) +
                        fadeOut(defaultFadeSpec)
            }
            "Home" -> {
                slideInHorizontally(animationSpec = expressiveOffsetSpring, initialOffsetX = { -it }) +
                        fadeIn(defaultFadeSpec) togetherWith
                        slideOutHorizontally(animationSpec = expressiveOffsetSpring, targetOffsetX = { it }) +
                        fadeOut(defaultFadeSpec)
            }
            else -> {
                slideInHorizontally(animationSpec = expressiveOffsetSpring, initialOffsetX = { it }) +
                        fadeIn(defaultFadeSpec) togetherWith
                        slideOutHorizontally(animationSpec = expressiveOffsetSpring, targetOffsetX = { -it }) +
                        fadeOut(defaultFadeSpec)
            }
        }
    }

    val bottomChromeEnter: EnterTransition =
        slideInVertically(initialOffsetY = { it }, animationSpec = expressiveOffsetSpring) +
                fadeIn(tween(200))

    val bottomChromeExit: ExitTransition =
        slideOutVertically(targetOffsetY = { it }, animationSpec = tween(150)) +
                fadeOut(tween(150))

    val bottomBarEnter: EnterTransition =
        expandVertically(
            expandFrom = Alignment.Top,
            animationSpec = expressiveSizeSpring
        ) + fadeIn(tween(200))

    val bottomBarExit: ExitTransition =
        shrinkVertically(
            shrinkTowards = Alignment.Top,
            animationSpec = expressiveSizeSpring
        ) + fadeOut(tween(150))

    val fullPlayerEnter: EnterTransition =
        slideInVertically(animationSpec = expressiveOffsetSpring, initialOffsetY = { it }) + fadeIn()

    val fullPlayerExit: ExitTransition =
        slideOutVertically(animationSpec = fullPlayerExitSpring, targetOffsetY = { it }) + fadeOut()
}