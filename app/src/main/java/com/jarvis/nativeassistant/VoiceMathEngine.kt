package com.jarvis.nativeassistant

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/**
 * Offline calculator for spoken Hindi, Hinglish and English expressions.
 * It never asks an LLM to calculate arithmetic.
 */
internal object VoiceMathEngine {
    private val units = mapOf(
        "zero" to 0, "oh" to 0, "शून्य" to 0, "जीरो" to 0, "ज़ीरो" to 0,
        "one" to 1, "एक" to 1, "दो" to 2, "two" to 2, "तीन" to 3, "three" to 3,
        "चार" to 4, "four" to 4, "पांच" to 5, "पाँच" to 5, "five" to 5,
        "छह" to 6, "छः" to 6, "six" to 6, "सात" to 7, "seven" to 7,
        "आठ" to 8, "eight" to 8, "नौ" to 9, "nine" to 9,
        "ten" to 10, "दस" to 10, "eleven" to 11, "ग्यारह" to 11,
        "twelve" to 12, "बारह" to 12, "thirteen" to 13, "तेरह" to 13,
        "fourteen" to 14, "चौदह" to 14, "fifteen" to 15, "पंद्रह" to 15, "पन्द्रह" to 15,
        "sixteen" to 16, "सोलह" to 16, "seventeen" to 17, "सत्रह" to 17,
        "eighteen" to 18, "अठारह" to 18, "nineteen" to 19, "उन्नीस" to 19,
        "twenty" to 20, "बीस" to 20, "इक्कीस" to 21, "बाईस" to 22, "तेईस" to 23,
        "चौबीस" to 24, "पच्चीस" to 25, "छब्बीस" to 26, "सत्ताईस" to 27,
        "अट्ठाईस" to 28, "उनतीस" to 29, "thirty" to 30, "तीस" to 30,
        "इकतीस" to 31, "बत्तीस" to 32, "तैंतीस" to 33, "चौंतीस" to 34, "पैंतीस" to 35,
        "छत्तीस" to 36, "सैंतीस" to 37, "अड़तीस" to 38, "उनतालीस" to 39,
        "चालीस" to 40, "forty" to 40, "इकतालीस" to 41, "बयालीस" to 42, "तैंतालीस" to 43,
        "चवालीस" to 44, "पैंतालीस" to 45, "छियालीस" to 46, "सैंतालीस" to 47,
        "अड़तालीस" to 48, "उनचास" to 49, "पचास" to 50, "fifty" to 50,
        "इक्यावन" to 51, "बावन" to 52, "तिरपन" to 53, "चौवन" to 54, "पचपन" to 55,
        "छप्पन" to 56, "सत्तावन" to 57, "अट्ठावन" to 58, "उनसठ" to 59,
        "साठ" to 60, "sixty" to 60, "इकसठ" to 61, "बासठ" to 62, "तिरसठ" to 63,
        "चौंसठ" to 64, "पैंसठ" to 65, "छियासठ" to 66, "सड़सठ" to 67, "अड़सठ" to 68,
        "उनहत्तर" to 69, "सत्तर" to 70, "seventy" to 70, "इकहत्तर" to 71, "बहत्तर" to 72,
        "तिहत्तर" to 73, "चौहत्तर" to 74, "पचहत्तर" to 75, "छिहत्तर" to 76,
        "सतहत्तर" to 77, "अठहत्तर" to 78, "उन्नासी" to 79, "अस्सी" to 80, "eighty" to 80,
        "इक्यासी" to 81, "बयासी" to 82, "तिरासी" to 83, "चौरासी" to 84, "पचासी" to 85,
        "छियासी" to 86, "सतासी" to 87, "अट्ठासी" to 88, "नवासी" to 89,
        "नब्बे" to 90, "ninety" to 90, "इक्यानवे" to 91, "बानवे" to 92, "तिरानवे" to 93,
        "चौरानवे" to 94, "पंचानवे" to 95, "छियानवे" to 96, "सत्तानवे" to 97,
        "अट्ठानवे" to 98, "निन्यानवे" to 99
    )

    private val scales = mapOf(
        "hundred" to 100L, "सौ" to 100L,
        "thousand" to 1_000L, "thousands" to 1_000L, "हजार" to 1_000L, "हज़ार" to 1_000L,
        "lakh" to 100_000L, "लाख" to 100_000L,
        "million" to 1_000_000L, "मिलियन" to 1_000_000L,
        "crore" to 10_000_000L, "करोड़" to 10_000_000L, "करोड" to 10_000_000L
    )

    private val multiplyWords = setOf("multiply", "multiplied", "times", "into", "गुने", "गुणा", "गुना", "गुना")
    private val divideWords = setOf("divide", "divided", "over", "भाग", "बांटा")
    private val subtractWords = setOf("minus", "subtract", "less", "घटा", "घटाओ", "घटाना", "माइनस")
    private val addWords = setOf("plus", "add", "जोड़", "जोड़ो", "जमा", "प्लस")
    private val allOperators = multiplyWords + divideWords + subtractWords + addWords

    fun isMathRequest(spoken: String): Boolean {
        val tokens = tokenize(spoken)
        val percent = tokens.any { it == "%" || it == "percent" || it == "percentage" || it == "प्रतिशत" }
        return (percent || tokens.any { isOperator(it) }) && extractNumbers(tokens).size >= 2
    }

    fun calculate(spoken: String): String? {
        val tokens = tokenize(spoken)
        val numbers = extractNumbers(tokens)
        if (numbers.size < 2) return null

        val hasPercent = tokens.any { it == "%" || it == "percent" || it == "percentage" || it == "प्रतिशत" }
        val operators = tokens.filter(::isOperator).map(::operatorSymbol)
        if (!hasPercent && operators.isEmpty()) return null

        return try {
            if (hasPercent) {
                val first = numbers[0]
                val second = numbers[1]
                val baseFirst = listOf("ka", "ki", "ke", "का", "की", "के").any { it in tokens }
                val percentFirst = tokens.contains("of") || !baseFirst
                val percent = if (percentFirst) first else second
                val base = if (percentFirst) second else first
                val result = base.multiply(percent).divide(BigDecimal(100), MathContext.DECIMAL128)
                return "${format(percent)}% of ${format(base)} = ${format(result)}"
            }

            val effectiveOps = if (operators.size >= numbers.size - 1) {
                operators.take(numbers.size - 1)
            } else {
                operators + List(numbers.size - 1 - operators.size) { operators.last() }
            }
            val workingValues = numbers.toMutableList()
            val workingOps = effectiveOps.toMutableList()

            // Evaluate multiplication/division before addition/subtraction.
            var index = workingOps.lastIndex
            while (index >= 0) {
                val op = workingOps[index]
                if (op == "×" || op == "÷") {
                    val left = workingValues[index]
                    val right = workingValues[index + 1]
                    if (op == "÷" && right.compareTo(BigDecimal.ZERO) == 0) {
                        return "शून्य से भाग नहीं किया जा सकता।"
                    }
                    val combined = if (op == "×") left.multiply(right)
                        else left.divide(right, MathContext.DECIMAL128)
                    workingValues[index] = combined
                    workingValues.removeAt(index + 1)
                    workingOps.removeAt(index)
                }
                index--
            }

            var result = workingValues.first()
            for (i in workingOps.indices) {
                result = when (workingOps[i]) {
                    "+" -> result.add(workingValues[i + 1])
                    "−" -> result.subtract(workingValues[i + 1])
                    else -> result
                }
            }
            val expression = numbers.indices.joinToString(" ") { i ->
                if (i == 0) format(numbers[i]) else "${effectiveOps[i - 1]} ${format(numbers[i])}"
            }
            "$expression = ${format(result)}"
        } catch (_: ArithmeticException) {
            "यह गणना नहीं हो सकी। संख्या दोबारा बताइए।"
        } catch (_: IndexOutOfBoundsException) {
            "यह गणना समझ नहीं आई। कृपया expression दोबारा बोलें।"
        }
    }

    private fun isOperator(token: String): Boolean =
        token in allOperators || token in setOf("+", "-", "*", "×", "/", "÷")

    private fun operatorSymbol(token: String): String = when {
        token in multiplyWords || token == "*" || token == "×" -> "×"
        token in divideWords || token == "/" || token == "÷" -> "÷"
        token in subtractWords || token == "-" -> "−"
        else -> "+"
    }

    private fun tokenize(value: String): List<String> =
        value.lowercase(Locale.ROOT)
            .replace("multiplied by", "multiplied")
            .replace("divided by", "divided")
            .replace("दशमलव", " point ")
            .replace(Regex("([+*/×÷=%])"), " $1 ")
            .replace(Regex("[,।!?;]+"), " ")
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }

    private fun extractNumbers(tokens: List<String>): List<BigDecimal> {
        val result = mutableListOf<BigDecimal>()
        val words = mutableListOf<String>()
        fun flushWords() {
            if (words.isEmpty()) return
            parseNumberWords(words)?.let(result::add)
            words.clear()
        }

        for (token in tokens) {
            val digit = token.replace(",", "").toBigDecimalOrNull()
            when {
                digit != null -> {
                    flushWords()
                    result.add(digit)
                }
                token in units || token in scales || token == "and" || token == "point" -> words.add(token)
                else -> flushWords()
            }
        }
        flushWords()
        return result
    }

    private fun parseNumberWords(tokens: List<String>): BigDecimal? {
        val pointIndex = tokens.indexOf("point")
        val wholeTokens = if (pointIndex >= 0) tokens.take(pointIndex) else tokens
        val fractionalTokens = if (pointIndex >= 0) tokens.drop(pointIndex + 1) else emptyList()
        var total = 0L
        var group = 0L
        var seen = false
        for (token in wholeTokens) {
            when {
                token == "and" -> Unit
                units.containsKey(token) -> {
                    group += units.getValue(token).toLong()
                    seen = true
                }
                scales.containsKey(token) -> {
                    val scale = scales.getValue(token)
                    if (scale == 100L) {
                        if (group == 0L) group = 1L
                        group *= scale
                    } else {
                        if (group == 0L) group = 1L
                        total += group * scale
                        group = 0L
                    }
                    seen = true
                }
            }
        }
        if (!seen) return null
        val whole = total + group
        if (pointIndex < 0) return BigDecimal(whole)
        val decimalDigits = fractionalTokens.mapNotNull { token ->
            units[token]?.takeIf { it in 0..9 }?.toString()
                ?: token.toIntOrNull()?.takeIf { it in 0..9 }?.toString()
        }.joinToString("")
        return if (decimalDigits.isBlank()) BigDecimal(whole) else BigDecimal("$whole.$decimalDigits")
    }

    private fun format(value: BigDecimal): String {
        val clean = value.stripTrailingZeros()
        val formatter = DecimalFormat("#,##0.################", DecimalFormatSymbols(Locale.US)).apply {
            isGroupingUsed = true
            roundingMode = RoundingMode.HALF_UP
        }
        return formatter.format(clean)
    }
}
