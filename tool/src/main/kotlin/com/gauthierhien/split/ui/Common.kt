package com.gauthierhien.split.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.thelightphone.sdk.ui.LightScrollBarPosition
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightTextField
import com.thelightphone.sdk.ui.LightTextFieldUnderlineStyle
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.gridUnitsAsDp

@Composable
fun Scaffold(content: @Composable ColumnScope.() -> Unit) {
    val themeColors by LightThemeController.colors.collectAsState()
    LightTheme(colors = themeColors) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(LightThemeTokens.colors.background),
            content = content,
        )
    }
}

/**
 * Scroll view with the same margin left and right, wide enough for the LightOS scrollbar
 * (same as Countdowns and Babylog).
 */
@Composable
fun ScrollColumn(
    modifier: Modifier = Modifier,
    scrollState: ScrollState = rememberScrollState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    LightScrollView(
        modifier = modifier.fillMaxWidth().padding(start = SCROLL_MARGIN_UNITS.gridUnitsAsDp()),
        scrollBarPosition = LightScrollBarPosition.Inside,
        scrollState = scrollState,
    ) {
        val end = if (scrollState.maxValue > 0) (SCROLLBAR_CENTER_UNITS + SCROLL_MARGIN_UNITS).gridUnitsAsDp() + SCROLLBAR_THUMB_HALF
        else SCROLL_MARGIN_UNITS.gridUnitsAsDp()
        Column(Modifier.fillMaxWidth().padding(end = end), content = content)
    }
}

private val FULL_UNDERLINE = LightTextFieldUnderlineStyle(widthFraction = 1f)

/** A labelled value that opens its own editor when tapped (the Countdowns/Babylog/Subscriptions form field). */
@Composable
fun ValueField(label: String, value: String, placeholder: String = "", onClick: (() -> Unit)?) {
    LightTextField(
        label = "$label:",
        value = value,
        placeholder = placeholder,
        underlineStyleOverrides = FULL_UNDERLINE,
        onClick = onClick ?: {},
    )
}

private const val SCROLL_MARGIN_UNITS = 1.3f
private const val SCROLLBAR_CENTER_UNITS = 1f
private val SCROLLBAR_THUMB_HALF = 2.5.dp

/**
 * Swipe right to go back, as in the LightOS tools. The drag must cover two grid units
 * (the Countdowns detail threshold); vertical scrolling is left alone.
 */
@Composable
fun Modifier.swipeBack(onBack: () -> Unit): Modifier {
    val distance = SWIPE_BACK_UNITS.gridUnitsAsDp()
    return pointerInput(Unit) {
        var dragged = 0f
        val threshold = distance.toPx()
        detectHorizontalDragGestures(
            onDragStart = { dragged = 0f },
            onHorizontalDrag = { _, amount -> dragged += amount },
            onDragEnd = { if (dragged > threshold) onBack() },
        )
    }
}

private const val SWIPE_BACK_UNITS = 2f
