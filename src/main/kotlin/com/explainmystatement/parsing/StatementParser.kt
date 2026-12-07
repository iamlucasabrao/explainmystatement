package com.explainmystatement.parsing

import com.explainmystatement.domain.Installment
import com.explainmystatement.domain.Statement
import com.explainmystatement.domain.Transaction
import java.security.MessageDigest
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

class UnsupportedStatementException(val detectedIssuer: String?) :
    RuntimeException("No credit card transactions could be read from this document")

data class ParseResult(val statement: Statement, val warnings: List<String>)

/**
 * Heuristic, layout-agnostic parser for Brazilian credit card statements (pt-BR text).
 *
 * It reads lines shaped like `DD/MM DESCRIPTION [x/y] 1.234,56` (also `DD MMM` and `DD/MM/YYYY`),
 * the printed total, the due date, the issuer and the card's last four digits.
 * Personal data that is not needed (CPF, full card numbers) is never kept.
 */
class StatementParser(private val clock: Clock = Clock.systemDefaultZone()) {

    fun parse(text: String): ParseResult {
        val lines = text.lines().map { it.replace(' ', ' ').trim() }.filter { it.isNotEmpty() }
        val issuer = detectIssuer(text)
        val warnings = mutableListOf<String>()

        val due = findDueDate(lines)
        val dueDate = due ?: LocalDate.now(clock).also {
            warnings += "Data de vencimento não encontrada; usamos a data de hoje como referência."
        }

        val transactions = lines.mapNotNull { parseTransactionLine(it, dueDate) }
        if (transactions.isEmpty()) throw UnsupportedStatementException(issuer)

        val printedTotal = findPrintedTotal(lines)
        val statementWithoutId = Statement(
            id = UUID.randomUUID().toString(),
            issuer = issuer ?: "Desconhecido",
            cardLast4 = findCardLast4(text),
            dueDate = dueDate,
            dueDateInferred = due == null,
            printedTotalCents = printedTotal,
            transactions = transactions,
            fingerprint = "",
        )
        val statement = statementWithoutId.copy(fingerprint = fingerprint(statementWithoutId))

        if (printedTotal == null) {
            warnings += "Total da fatura não encontrado; não foi possível conferir a soma dos lançamentos."
        } else if (printedTotal != statement.extractedTotalCents) {
            warnings += "A soma dos lançamentos lidos (${formatBrl(statement.extractedTotalCents)}) " +
                "difere do total impresso (${formatBrl(printedTotal)}). Confira as linhas sinalizadas."
        }
        return ParseResult(statement, warnings)
    }

    internal fun parseTransactionLine(line: String, dueDate: LocalDate): Transaction? {
        val match = TRANSACTION_LINE.matchEntire(line) ?: return null
        val day = match.groupValues[1].toInt()
        val month = match.groupValues[2].takeIf { it.isNotEmpty() }?.toInt()
            ?: MONTHS[match.groupValues[3].uppercase()]
            ?: return null
        val explicitYear = match.groupValues[4].takeIf { it.isNotEmpty() }?.let { normalizeYear(it.toInt()) }
        val rawDescription = match.groupValues[5].trim()
        val amount = parseAmount(match.groupValues[6]) ?: return null

        if (IGNORED_DESCRIPTIONS.containsMatchIn(rawDescription)) return null
        val year = explicitYear ?: if (month <= dueDate.monthValue) dueDate.year else dueDate.year - 1
        val date = runCatching { LocalDate.of(year, month, day) }.getOrNull() ?: return null

        val (description, installment) = extractInstallment(sanitize(rawDescription))
        val reason = lowConfidenceReason(description, amount)
        return Transaction(
            id = UUID.randomUUID().toString(),
            date = date,
            description = description,
            amountCents = amount,
            installment = installment,
            lowConfidence = reason != null,
            lowConfidenceReason = reason,
        )
    }

    private fun lowConfidenceReason(description: String, amount: Long): String? = when {
        description.length < 3 -> "Descrição muito curta"
        description.count { it.isLetter() } < 2 -> "Descrição sem letras"
        amount == 0L -> "Valor zerado"
        kotlin.math.abs(amount) > 5_000_000L -> "Valor muito alto (acima de R$ 50.000)"
        else -> null
    }

    private fun normalizeYear(y: Int) = if (y < 100) 2000 + y else y

    private fun detectIssuer(text: String): String? =
        ISSUERS.firstOrNull { (_, pattern) -> pattern.containsMatchIn(text) }?.first

    private fun findDueDate(lines: List<String>): LocalDate? {
        for (line in lines) {
            DUE_DATE_NUMERIC.find(line)?.let { m ->
                val (d, mo, y) = m.destructured
                runCatching { return LocalDate.of(normalizeYear(y.toInt()), mo.toInt(), d.toInt()) }
            }
            DUE_DATE_NAMED.find(line)?.let { m ->
                val (d, mo, y) = m.destructured
                val month = MONTHS[mo.uppercase()] ?: return@let
                runCatching { return LocalDate.of(y.toInt(), month, d.toInt()) }
            }
        }
        return null
    }

    private fun findPrintedTotal(lines: List<String>): Long? =
        lines.firstNotNullOfOrNull { line -> TOTAL_LINE.find(line)?.let { parseAmount(it.groupValues[1]) } }

    private fun findCardLast4(text: String): String? =
        CARD_LAST4.firstNotNullOfOrNull { it.find(text)?.groupValues?.get(1) }

    private fun fingerprint(s: Statement): String {
        val canonical = buildString {
            append(s.issuer).append('|').append(s.cardLast4).append('|').append(s.dueDate).append('|')
            append(s.printedTotalCents).append('|')
            s.transactions.map { "${it.date}|${it.description}|${it.amountCents}|${it.installment}" }
                .sorted().forEach { append(it).append(';') }
        }
        return MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }

    companion object {
        private val MONTHS = mapOf(
            "JAN" to 1, "FEV" to 2, "MAR" to 3, "ABR" to 4, "MAI" to 5, "JUN" to 6,
            "JUL" to 7, "AGO" to 8, "SET" to 9, "OUT" to 10, "NOV" to 11, "DEZ" to 12,
        )

        private const val AMOUNT = """-?\s?(?:R\$\s?)?-?\s?(?:\d{1,3}(?:\.\d{3})+|\d+),\d{2}(?:\s?-)?"""

        private val TRANSACTION_LINE = Regex(
            """^(\d{1,2})(?:/(\d{1,2})|\s+([A-Za-z]{3}))(?:/(\d{2}|\d{4}))?\s+(.+?)\s+($AMOUNT)$""",
        )

        private val TOTAL_LINE = Regex(
            """(?i)(?:total\s+(?:d[ae]\s+|desta\s+)?fatura|valor\s+total(?:\s+d[ae]\s+fatura)?|total\s+a\s+pagar)\D{0,30}?($AMOUNT)""",
        )

        private val DUE_DATE_NUMERIC = Regex("""(?i)vencimento\D{0,20}?(\d{1,2})/(\d{1,2})/(\d{4}|\d{2})""")
        private val DUE_DATE_NAMED = Regex("""(?i)vencimento\D{0,20}?(\d{1,2})\s+(?:de\s+)?([A-Za-z]{3})[a-zç]*\.?\s+(?:de\s+)?(\d{4})""")

        /** Lines that look like transactions but are summary rows. */
        private val IGNORED_DESCRIPTIONS = Regex(
            """(?i)\b(total|vencimento|saldo\s+anterior|limite|pagamento\s+m[ií]nimo|valor\s+m[ií]nimo)\b""",
        )

        private val CARD_LAST4 = listOf(
            Regex("""(?i)final\s*:?\s*(\d{4})\b"""),
            Regex("""(?i)terminado\s+em\s+(\d{4})\b"""),
            Regex("""(?:[*xX•]{4}[\s.]?){1,3}(\d{4})\b"""),
        )

        private val ISSUERS = listOf(
            "Nubank" to Regex("""(?i)\bnubank\b|nu\s+pagamentos"""),
            "Itaú" to Regex("""(?i)\bita[uú]\b|itaucard"""),
            "Bradesco" to Regex("""(?i)\bbradesco\b|bradescard"""),
            "Santander" to Regex("""(?i)\bsantander\b"""),
            "C6" to Regex("""(?i)\bc6\s*bank\b|banco\s+c6"""),
            "Inter" to Regex("""(?i)banco\s+inter\b|inter&co"""),
        )

        private val INSTALLMENT_PATTERNS = listOf(
            Regex("""(?i)\s*-?\s*parc(?:ela)?\.?\s*(\d{1,2})\s*(?:/|de)\s*(\d{1,2})\s*$"""),
            Regex("""\s*-?\s*\(?(\d{1,2})\s*/\s*(\d{1,2})\)?\s*$"""),
        )

        private val CPF = Regex("""\b\d{3}\.?\d{3}\.?\d{3}-?\d{2}\b""")
        private val CARD_NUMBER = Regex("""\b\d{4}[\s.-]?\d{4}[\s.-]?\d{4}[\s.-]?\d{4}\b""")

        /** Removes personal identifiers that must never be stored. */
        fun sanitize(description: String): String =
            description.replace(CARD_NUMBER, "****").replace(CPF, "***").replace(Regex("\\s+"), " ").trim()

        fun extractInstallment(description: String): Pair<String, Installment?> {
            for (pattern in INSTALLMENT_PATTERNS) {
                val m = pattern.find(description) ?: continue
                val current = m.groupValues[1].toInt()
                val total = m.groupValues[2].toInt()
                if (total in 2..99 && current in 1..total) {
                    val cleaned = description.substring(0, m.range.first).trim().trimEnd('-').trim()
                    if (cleaned.isNotEmpty()) return cleaned to Installment(current, total)
                }
            }
            return description to null
        }

        /** Parses "1.234,56", "R$ 12,90", "-12,90" and "12,90-" into cents. */
        fun parseAmount(raw: String): Long? {
            val negative = raw.contains('-')
            val digits = raw.replace(Regex("""[^\d,]"""), "")
            val parts = digits.split(',')
            if (parts.size != 2 || parts[1].length != 2 || parts[0].isEmpty()) return null
            val cents = parts[0].toLong() * 100 + parts[1].toLong()
            return if (negative) -cents else cents
        }

        fun formatBrl(cents: Long): String {
            val abs = kotlin.math.abs(cents)
            val reais = "%,d".format(java.util.Locale.ROOT, abs / 100).replace(',', '.')
            return (if (cents < 0) "-" else "") + "R$ $reais,${"%02d".format(abs % 100)}"
        }
    }
}
