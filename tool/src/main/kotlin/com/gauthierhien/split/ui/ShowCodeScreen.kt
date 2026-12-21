package com.gauthierhien.split.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import com.gauthierhien.split.share.ShareLink
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp

/**
 * The pairing code (spec 7.3): a QR code holding the group id, the key and who shows it, for the other phone's
 * SCAN. Black modules on a white square with its quiet zone, whatever the LightOS theme, so
 * any camera reads it.
 */
class ShowCodeScreen(sealedActivity: SealedLightActivity, private val link: ShareLink) :
    SimpleLightScreen<Unit>(sealedActivity) {

    @Composable
    override fun Content() {
        val matrix = remember(link) { qr(link.toUri()) }
        Scaffold {
            LightTopBar(
                leftButton = LightBarButton.LightIcon(icon = LightIcons.BACK, contentDescription = "Back", onClick = { goBack() }),
                center = LightTopBarCenter.Text("Share Code"),
            )
            ScrollColumn(Modifier.weight(1f).swipeBack { goBack() }) {
                Box(Modifier.fillMaxWidth().padding(vertical = 0.5f.gridUnitsAsDp()), contentAlignment = Alignment.Center) {
                    QrCode(matrix, Modifier.fillMaxWidth(0.8f).aspectRatio(1f))
                }
                LightText(
                    text = "On the other Light Phone, open Split, then Settings, Sharing, SCAN.",
                    variant = LightTextVariant.Copy,
                    modifier = Modifier.padding(vertical = 0.5f.gridUnitsAsDp()),
                )
                LightText(
                    text = "Anyone who scans this code can see and change your expenses. Show it only to the person you share them with.",
                    variant = LightTextVariant.Copy,
                    lighten = true,
                    modifier = Modifier.padding(bottom = 1f.gridUnitsAsDp()),
                )
            }
        }
    }

    @Composable
    private fun QrCode(matrix: BitMatrix, modifier: Modifier) {
        Canvas(modifier) {
            val modules = matrix.width + 2 * QUIET_ZONE
            val cell = size.width / modules
            drawRect(Color.White)
            for (y in 0 until matrix.height) {
                for (x in 0 until matrix.width) {
                    if (matrix[x, y]) {
                        drawRect(
                            Color.Black,
                            topLeft = Offset((x + QUIET_ZONE) * cell, (y + QUIET_ZONE) * cell),
                            // A hair larger than the cell, so no seam shows between modules.
                            size = Size(cell + 0.5f, cell + 0.5f),
                        )
                    }
                }
            }
        }
    }

    private companion object {
        const val QUIET_ZONE = 4

        fun qr(text: String): BitMatrix =
            QRCodeWriter().encode(
                text, BarcodeFormat.QR_CODE, 0, 0,
                mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M),
            )
    }
}
