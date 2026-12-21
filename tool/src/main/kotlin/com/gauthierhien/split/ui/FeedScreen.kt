package com.gauthierhien.split.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import com.gauthierhien.split.SplitApp
import com.gauthierhien.split.logic.Balance
import com.gauthierhien.split.logic.Entries
import com.gauthierhien.split.logic.Money
import com.gauthierhien.split.model.Entry
import com.gauthierhien.split.model.Kind
import com.gauthierhien.split.model.Person
import com.gauthierhien.split.model.SplitData
import com.gauthierhien.split.share.ShareStatus
import com.thelightphone.sdk.InitialScreen
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.lightClickable
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Every screen reaches the one repository through this. */
class AppViewModel<T>(val app: SplitApp) : LightViewModel<T>()

/** The feed (spec 6.1): the balance on top, then every expense and repayment, newest first. */
@InitialScreen
class FeedScreen(sealedActivity: SealedLightActivity) : LightScreen<Unit, AppViewModel<Unit>>(sealedActivity) {
    @Suppress("UNCHECKED_CAST")
    override val viewModelClass = AppViewModel::class.java as Class<AppViewModel<Unit>>
    override fun createViewModel() = AppViewModel<Unit>(SplitApp.get(lightContext))

    /** Opening the tool or coming back to it catches up with the other phone (spec 7.4). */
    override fun willShow() {
        viewModel.app.sync.onOpen()
    }

    override fun onAppPause() {
        viewModel.app.sharing.dismissStoppedNote()
    }

    @Composable
    override fun Content() {
        val data by viewModel.app.repo.data.collectAsState()
        val share by viewModel.app.sharing.status.collectAsState()
        val stoppedElsewhere by viewModel.app.sharing.stoppedElsewhere.collectAsState()
        val me by viewModel.app.identity.me.collectAsState()
        val feed = Entries.feed(data)
        val settlement = Balance.settlement(data.entries)

        Scaffold {
            LightTopBar(center = LightTopBarCenter.Text("Split"))

            ScrollColumn(Modifier.weight(1f)) {
                (if (stoppedElsewhere) "Sharing was stopped on the other phone." else shareNotice(share))?.let {
                    LightText(
                        text = it,
                        variant = LightTextVariant.Fine,
                        lighten = true,
                        modifier = Modifier.padding(top = 0.5f.gridUnitsAsDp()),
                    )
                }
                LightText(
                    text = Balance.sentence(data, me),
                    variant = LightTextVariant.Heading,
                    modifier = Modifier.padding(top = 0.5f.gridUnitsAsDp(), bottom = 0.5f.gridUnitsAsDp()),
                )
                if (feed.isEmpty()) {
                    LightText(
                        text = "No expenses yet.",
                        variant = LightTextVariant.Copy,
                        modifier = Modifier.padding(top = 1f.gridUnitsAsDp()),
                    )
                    if (data.people == SplitData.DEFAULT_PEOPLE) {
                        LightText(text = "Set your names in Settings.", variant = LightTextVariant.Copy, lighten = true)
                    }
                }
                feed.forEach { EntryRow(data, it, me) }
                Spacer(Modifier.height(1f.gridUnitsAsDp()))
            }

            LightBottomBar(
                items = listOf(
                    LightBarButton.LightIcon(icon = LightIcons.SETTINGS, contentDescription = "Settings", onClick = {
                        navigateTo({ SettingsScreen(it) })
                    }),
                    if (settlement == null) {
                        null
                    } else {
                        LightBarButton.Text(text = "SETTLE", contentDescription = "Settle up", onClick = {
                            navigateTo({ EntryScreen(it, id = null, kind = Kind.TRANSFER) })
                        })
                    },
                    LightBarButton.LightIcon(icon = LightIcons.ADD, contentDescription = "Add expense", onClick = {
                        navigateTo({ EntryScreen(it, id = null, kind = Kind.EXPENSE) })
                    }),
                ),
            )
        }
    }

    /** Label and amount, then the date and who paid in gray; tap to edit. */
    @Composable
    private fun EntryRow(data: SplitData, entry: Entry, me: Person) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .lightClickable(onClickLabel = "Edit") { navigateTo({ EntryScreen(it, id = entry.id, kind = entry.kind) }) }
                .padding(vertical = 0.4f.gridUnitsAsDp()),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(0.6f.gridUnitsAsDp()),
            ) {
                LightText(
                    text = Entries.title(entry),
                    variant = LightTextVariant.Copy,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                LightText(text = Money.format(entry.amountCents, data.currency), variant = LightTextVariant.Copy, maxLines = 1)
            }
            LightText(
                text = "${shortDate(entry.date)} · ${Entries.detail(data, entry, me)}",
                variant = LightTextVariant.Fine,
                lighten = true,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    private companion object {
        /** One quiet line when sharing hit a problem; nothing when all is well or not sharing. */
        fun shareNotice(status: ShareStatus): String? {
            val on = status as? ShareStatus.On ?: return null
            return when (on.problem) {
                null -> null
                ShareStatus.Problem.Offline ->
                    if (on.pending) "Offline. Your changes will be shared later." else "Offline. The expenses may not be up to date."
                ShareStatus.Problem.Unavailable -> "Sharing is unavailable right now."
                ShareStatus.Problem.Gone -> "Sharing stopped working. See Settings."
            }
        }

        /** "Dec 20", or "Dec 20, 2025" outside the current year. */
        fun shortDate(iso: String): String {
            val date = runCatching { LocalDate.parse(iso) }.getOrNull() ?: return iso
            val pattern = if (date.year == LocalDate.now().year) "MMM d" else "MMM d, yyyy"
            return date.format(DateTimeFormatter.ofPattern(pattern, Locale.US))
        }
    }
}
