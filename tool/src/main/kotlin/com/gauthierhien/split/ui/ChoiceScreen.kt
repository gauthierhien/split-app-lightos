package com.gauthierhien.split.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.text.style.TextOverflow
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.lightClickable

/** One line of a choice list: [label] on the left, [hint] (e.g. a currency code) on the right. */
data class Option(val key: String, val label: String, val hint: String? = null, val header: Boolean = false)

/**
 * Options as a plain list; the current one is underlined, like the chosen day in the date
 * picker, and the list opens scrolled to it. Returns the picked key, or null when closed.
 */
class ChoiceScreen(
    sealedActivity: SealedLightActivity,
    private val title: String,
    private val options: List<Option>,
    private val current: String?,
) : SimpleLightScreen<String?>(sealedActivity) {

    @Composable
    override fun Content() {
        val scrollState = rememberScrollState()
        var currentTop by remember { mutableIntStateOf(-1) }
        LaunchedEffect(currentTop) {
            if (currentTop > 0) scrollState.scrollTo(currentTop)
        }
        Scaffold {
            LightTopBar(center = LightTopBarCenter.Text(title))
            ScrollColumn(Modifier.weight(1f), scrollState) {
                options.forEach { option ->
                    if (option.header) {
                        LightText(
                            text = option.label,
                            variant = LightTextVariant.Fine,
                            lighten = true,
                            modifier = Modifier.padding(top = 1f.gridUnitsAsDp(), bottom = 0.3f.gridUnitsAsDp()),
                        )
                        return@forEach
                    }
                    val selected = option.key == current
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(if (selected) Modifier.onGloballyPositioned { currentTop = it.positionInParent().y.toInt() } else Modifier)
                            .lightClickable { goBack(option.key) }
                            .padding(vertical = 0.5f.gridUnitsAsDp()),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LightText(
                            text = option.label,
                            variant = LightTextVariant.Copy,
                            underline = selected,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (option.hint != null) {
                            LightText(text = option.hint, variant = LightTextVariant.Fine, lighten = true, maxLines = 1)
                        }
                    }
                }
            }
            LightBottomBar(
                items = listOf(LightBarButton.LightIcon(icon = LightIcons.CLOSE, contentDescription = "Cancel", onClick = { goBack(null) })),
            )
        }
    }
}
