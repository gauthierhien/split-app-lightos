package com.gauthierhien.split.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.gridUnitsAsDp

/**
 * LightOS has no dialogs: a question on its own screen, CANCEL on the left and the action on
 * the right (the Subscriptions DeleteScreen). Returns true when confirmed.
 */
class ConfirmScreen(
    sealedActivity: SealedLightActivity,
    private val question: String,
    private val action: String,
) : SimpleLightScreen<Boolean>(sealedActivity) {

    @Composable
    override fun Content() {
        Scaffold {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 1f.gridUnitsAsDp()),
                contentAlignment = Alignment.Center,
            ) {
                LightText(text = question, variant = LightTextVariant.Copy, align = TextAlign.Center)
            }
            LightBottomBar(
                items = listOf(
                    LightBarButton.Text(text = "CANCEL", onClick = { goBack(false) }),
                    null,
                    LightBarButton.Text(text = action, onClick = { goBack(true) }),
                ),
            )
        }
    }
}
