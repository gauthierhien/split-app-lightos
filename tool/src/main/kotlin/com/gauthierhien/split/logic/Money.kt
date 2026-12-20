package com.gauthierhien.split.logic

import com.gauthierhien.split.model.Entry
import java.math.BigDecimal
import java.text.NumberFormat
import java.util.Currency
import java.util.Locale

/** Amounts are hundredths of the currency; formatting follows the US locale, LightOS's only one. */
object Money {
    /** Offered first in Settings (spec 6.4), then every other two-decimal currency. */
    val COMMON = listOf("EUR", "USD", "GBP", "CHF", "CAD", "AUD")

    /** Every ISO 4217 currency with two decimals, [COMMON] first, the rest by code. */
    fun currencies(): List<String> {
        val rest = Currency.getAvailableCurrencies()
            .filter { it.defaultFractionDigits == 2 && it.currencyCode !in COMMON }
            .map { it.currencyCode }
            .sorted()
        return COMMON + rest
    }

    fun isSupported(code: String): Boolean =
        runCatching { Currency.getInstance(code).defaultFractionDigits == 2 }.getOrDefault(false)

    /** "€1,234.56", "$12.00", "CHF 5.00". */
    fun format(cents: Long, currency: String): String {
        val format = NumberFormat.getCurrencyInstance(Locale.US)
        format.currency = Currency.getInstance(currency)
        return format.format(BigDecimal.valueOf(cents, 2))
    }

    /**
     * What the keypad typed ("12", "12.5", "0.07") in hundredths; null when it isn't a valid
     * amount (empty, zero, more than two decimals, over [Entry.MAX_AMOUNT]).
     */
    fun parse(text: String): Long? {
        val t = text.trim()
        if (!AMOUNT.matches(t)) return null
        val cents = runCatching { BigDecimal(t).movePointRight(2).longValueExact() }.getOrNull() ?: return null
        return cents.takeIf { it in 1..Entry.MAX_AMOUNT }
    }

    /** The keypad text for an existing amount: "12.50", "0.07". */
    fun toInput(cents: Long): String = BigDecimal.valueOf(cents, 2).toPlainString()

    private val AMOUNT = Regex("^\\d{1,6}(\\.\\d{0,2})?$")
}

/**
 * What the keypad has typed so far (from Subscriptions): digits, one point, two decimals at
 * most, six digits before the point (up to [Entry.MAX_AMOUNT]).
 */
data class AmountEntry(val text: String = "") {
    fun type(key: Char): AmountEntry {
        val point = text.indexOf('.')
        return when {
            key == '.' -> when {
                point >= 0 -> this
                text.isEmpty() -> copy(text = "0.")
                else -> copy(text = "$text.")
            }
            !key.isDigit() -> this
            point >= 0 && text.length - point - 1 >= 2 -> this
            point < 0 && text.length >= 6 -> this
            text == "0" -> copy(text = key.toString())
            else -> copy(text = text + key)
        }
    }

    fun erase() = copy(text = text.dropLast(1))

    /** Hundredths, or null while the amount isn't valid (empty, zero). */
    val cents: Long? get() = Money.parse(text)
}
