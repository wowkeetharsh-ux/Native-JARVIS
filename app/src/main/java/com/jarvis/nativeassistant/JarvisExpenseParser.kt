package com.jarvis.nativeassistant

/** Small Hindi/English expense phrase parser; amount is returned in paise. */
internal object JarvisExpenseParser {
    data class ParsedExpense(val amountPaise: Long, val category: String, val note: String)

    fun parse(text: String): ParsedExpense? {
        val clean = text.trim()
        val amountMatch = Regex("(?:₹\\s*)?(\\d+(?:[.,]\\d{1,2})?)\\s*(?:rs\\.?|rupees?|रुपये|रुपया|रु\\.?|bucks)?", RegexOption.IGNORE_CASE)
            .find(clean) ?: return null
        val amount = amountMatch.groupValues[1].replace(",", ".").toBigDecimalOrNull() ?: return null
        val paise = runCatching { amount.multiply(java.math.BigDecimal(100)).longValueExact() }.getOrNull() ?: return null
        if (paise <= 0L || paise > 100_000_000L) return null
        val lower = clean.lowercase()
        val category = when {
            listOf("chai", "tea", "coffee", "नाश्ता", "चाय", "कॉफी", "food", "lunch", "dinner", "खाना").any { lower.contains(it) } -> "Food"
            listOf("petrol", "diesel", "fuel", "पेट्रोल", "डीजल").any { lower.contains(it) } -> "Fuel"
            listOf("bus", "train", "auto", "cab", "taxi", "यात्रा", "ऑटो").any { lower.contains(it) } -> "Travel"
            listOf("bill", "recharge", "electricity", "बिल", "रिचार्ज").any { lower.contains(it) } -> "Bills"
            else -> "Other"
        }
        return ParsedExpense(paise, category, clean.take(240))
    }
}
