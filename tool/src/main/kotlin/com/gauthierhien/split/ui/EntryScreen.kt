package com.gauthierhien.split.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.gauthierhien.split.SplitApp
import com.gauthierhien.split.logic.Balance
import com.gauthierhien.split.logic.Draft
import com.gauthierhien.split.logic.Entries
import com.gauthierhien.split.logic.Money
import com.gauthierhien.split.model.Entry
import com.gauthierhien.split.model.Kind
import com.gauthierhien.split.model.Person
import com.gauthierhien.split.model.Split
import com.gauthierhien.split.model.SplitData
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.textentry.LightTextEditResult
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The form while it is being filled; nothing is written until SAVE. */
data class Form(
    val kind: Kind,
    val label: String = "",
    /** Hundredths, null until the keypad gives one. */
    val amountCents: Long? = null,
    val payer: Person,
    val split: Split = Split.HALF,
    val date: LocalDate,
) {
    fun draft(): Draft? = amountCents?.let { Draft(kind, label, it, payer, split, date.toString()) }

    companion object {
        fun of(e: Entry) = Form(e.kind, e.label, e.amountCents, e.payer, e.split, LocalDate.parse(e.date))
    }
}

class EntryViewModel(val app: SplitApp, private val id: String?, kind: Kind) : LightViewModel<Unit>() {
    private val repo = app.repo
    val original: Entry? = id?.let(repo::find)
    val isNew = original == null

    private val _form = MutableStateFlow(
        original?.let(Form::of) ?: run {
            val me = app.identity.me.value
            if (kind == Kind.TRANSFER) {
                // SETTLE (rule 7): the debtor repays the amount shown.
                val s = Balance.settlement(repo.data.value.entries)
                Form(Kind.TRANSFER, amountCents = s?.cents, payer = s?.debtor ?: me, split = Split.FULL, date = LocalDate.now())
            } else {
                Form(Kind.EXPENSE, payer = me, date = LocalDate.now())
            }
        },
    )
    val form = _form.asStateFlow()

    /** The keypad opens by itself once, for a new expense (spec 3.2). */
    var keypadShown = !isNew || kind == Kind.TRANSFER

    fun update(transform: (Form) -> Form) {
        _form.value = transform(_form.value)
    }

    fun save(): Boolean {
        val draft = _form.value.draft() ?: return false
        return if (id == null) repo.add(draft) != null else repo.update(id, draft)
    }

    fun delete() {
        id?.let(repo::delete)
    }
}

/**
 * Add or edit an expense (spec 6.2), or a repayment (spec 6.3, SETTLE). Each field opens its own
 * screen, as in Subscriptions: the keypad for the amount, the LightOS editor for the label, the
 * month grid for the date; who paid and the split switch on a tap.
 */
class EntryScreen(sealedActivity: SealedLightActivity, private val id: String?, private val kind: Kind) :
    LightScreen<Unit, EntryViewModel>(sealedActivity) {

    override val viewModelClass = EntryViewModel::class.java
    override fun createViewModel() = EntryViewModel(SplitApp.get(lightContext), id, kind)

    @Composable
    override fun Content() {
        val f by viewModel.form.collectAsState()
        val data by viewModel.app.repo.data.collectAsState()
        val me by viewModel.app.identity.me.collectAsState()
        val transfer = f.kind == Kind.TRANSFER

        LaunchedEffect(Unit) {
            if (!viewModel.keypadShown) {
                viewModel.keypadShown = true
                pickAmount(f, data)
            }
        }

        Scaffold {
            val title = when {
                transfer -> "Settle Up"
                viewModel.isNew -> "New Expense"
                else -> "Expense"
            }
            LightTopBar(center = LightTopBarCenter.Text(title))

            ScrollColumn(Modifier.weight(1f).swipeBack { goBack() }) {
                Column(verticalArrangement = Arrangement.spacedBy(0.4f.gridUnitsAsDp())) {
                    if (transfer) {
                        // "Sam pays Alex": tapping either side swaps them.
                        ValueField("From", who(data, f.payer, me)) { viewModel.update { it.copy(payer = it.payer.other) } }
                        ValueField("To", who(data, f.payer.other, me)) { viewModel.update { it.copy(payer = it.payer.other) } }
                    }
                    ValueField("Amount", f.amountCents?.let { Money.format(it, data.currency) } ?: "") { pickAmount(f, data) }
                    if (!transfer) {
                        ValueField("Label", f.label, placeholder = "Expense") {
                            editText(title = "Label", text = f.label, singleLine = true, submitLabel = "DONE") { result ->
                                if (result is LightTextEditResult.Submitted) {
                                    viewModel.update { it.copy(label = Entries.clean(result.text, Entry.MAX_LABEL).orEmpty()) }
                                }
                            }
                        }
                        ValueField("Paid by", who(data, f.payer, me)) { viewModel.update { it.copy(payer = it.payer.other) } }
                        ValueField("Split", if (f.split == Split.HALF) "50/50" else "For the other") {
                            viewModel.update { it.copy(split = if (it.split == Split.HALF) Split.FULL else Split.HALF) }
                        }
                    }
                    ValueField("Date", longDate(f.date)) {
                        navigateTo({ DatePickerScreen(it, f.date) }) { date ->
                            if (date != null) viewModel.update { it.copy(date = date) }
                        }
                    }
                }
            }

            LightBottomBar(
                items = listOf(
                    if (viewModel.isNew) {
                        LightBarButton.Text(text = "CANCEL", onClick = { goBack() })
                    } else {
                        LightBarButton.LightIcon(icon = LightIcons.TRASH, contentDescription = "Delete", onClick = { confirmDelete(transfer) })
                    },
                    null,
                    LightBarButton.Text(text = "SAVE", enabled = f.draft() != null, onClick = { if (viewModel.save()) goBack() }),
                ),
            )
        }
    }

    private fun pickAmount(f: Form, data: SplitData) {
        navigateTo({ AmountScreen(it, data.currency, f.amountCents?.let(Money::toInput).orEmpty()) }) { cents ->
            if (cents != null) viewModel.update { it.copy(amountCents = cents) }
        }
    }

    private fun confirmDelete(transfer: Boolean) {
        val question = if (transfer) "Delete this repayment?" else "Delete this expense?"
        navigateTo({ ConfirmScreen(it, question, "DELETE") }) { yes ->
            if (yes == true) {
                viewModel.delete()
                goBack()
            }
        }
    }

    private companion object {
        fun who(data: SplitData, person: Person, me: Person) = if (person == me) "You" else data.nameFor(person, me)

        fun longDate(date: LocalDate): String = when (date) {
            LocalDate.now() -> "Today"
            LocalDate.now().minusDays(1) -> "Yesterday"
            else -> date.format(DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.US))
        }
    }
}
