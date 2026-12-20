package com.gauthierhien.split.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.gauthierhien.split.SplitApp
import com.gauthierhien.split.logic.Money
import com.gauthierhien.split.model.Person
import com.gauthierhien.split.share.ShareStatus
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.textentry.LightTextEditResult
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp
import java.util.Currency
import java.util.Locale

/** The gear of the feed (spec 6.4): the two names, the currency, and sharing with the other phone. */
class SettingsScreen(sealedActivity: SealedLightActivity) : LightScreen<Unit, AppViewModel<Unit>>(sealedActivity) {
    @Suppress("UNCHECKED_CAST")
    override val viewModelClass = AppViewModel::class.java as Class<AppViewModel<Unit>>
    override fun createViewModel() = AppViewModel<Unit>(SplitApp.get(lightContext))

    private val repo get() = viewModel.app.repo

    @Composable
    override fun Content() {
        val data by repo.data.collectAsState()
        val me by viewModel.app.identity.me.collectAsState()
        val sharing by viewModel.app.sharing.status.collectAsState()
        Scaffold {
            LightTopBar(
                leftButton = LightBarButton.LightIcon(icon = LightIcons.BACK, contentDescription = "Back", onClick = { goBack() }),
                center = LightTopBarCenter.Text("Settings"),
            )
            ScrollColumn(Modifier.weight(1f).swipeBack { goBack() }) {
                Column(verticalArrangement = Arrangement.spacedBy(0.4f.gridUnitsAsDp())) {
                    NameField("Me", me, data.nameFor(me, me))
                    NameField("Other", me.other, data.nameFor(me.other, me))
                    ValueField("Currency", data.currency) { pickCurrency(data.currency) }
                    ValueField("Sharing", if (sharing is ShareStatus.Off) "Off" else "On") { navigateTo({ ShareScreen(it) }) }
                }
            }
        }
    }

    @Composable
    private fun NameField(label: String, person: Person, name: String) {
        ValueField(label, name) {
            editText(title = label, text = name, singleLine = true, submitLabel = "DONE") { result ->
                // A blank name is refused and the old one kept (rule 13).
                if (result is LightTextEditResult.Submitted) repo.rename(person, result.text)
            }
        }
    }

    private fun pickCurrency(current: String) {
        val codes = Money.currencies()
        val options = codes.mapIndexed { i, code ->
            listOfNotNull(
                if (i == Money.COMMON.size) Option("", "Other currencies", header = true) else null,
                Option(code, Currency.getInstance(code).getDisplayName(Locale.US), hint = code),
            )
        }.flatten()
        navigateTo({ ChoiceScreen(it, "Currency", options, current) }) { picked ->
            if (picked != null) repo.setCurrency(picked)
        }
    }
}
