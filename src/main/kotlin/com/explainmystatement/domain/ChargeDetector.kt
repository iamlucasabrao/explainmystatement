package com.explainmystatement.domain

import kotlinx.serialization.Serializable

@Serializable
enum class ChargeCategory(val label: String) {
    SUBSCRIPTION("Assinatura"),
    ANNUAL_FEE("Anuidade"),
    FEE("Tarifa"),
    INSURANCE("Seguro"),
    IOF("IOF"),
    INTEREST("Juros / encargos"),
    PRICE_INCREASE("Aumento de preço"),
}

@Serializable
data class DetectedCharge(
    /** Stable key used to ignore an item ("reconheço, ignorar") across statements. */
    val key: String,
    val category: ChargeCategory,
    val title: String,
    val reason: String,
    val description: String,
    val statementId: String,
    val transactionId: String,
    val cardId: String,
    val monthlyCents: Long,
    val previousCents: Long? = null,
)

@Serializable
data class ChargesReport(
    val items: List<DetectedCharge>,
    val totalMonthlyCents: Long,
    val ignoredCount: Int,
    val statementCount: Int,
)

/**
 * Flags subscriptions, fees, insurance, IOF, interest and price increases. Favors precision:
 * every item is phrased as "possível" and carries the reason it was flagged.
 */
object ChargeDetector {
    private val CATEGORY_RULES: List<Pair<ChargeCategory, Regex>> = listOf(
        ChargeCategory.ANNUAL_FEE to Regex("""(?i)\banuidade\b"""),
        ChargeCategory.IOF to Regex("""(?i)\biof\b"""),
        ChargeCategory.INTEREST to Regex("""(?i)\b(juros|encargos|rotativo|multa|mora)\b"""),
        ChargeCategory.INSURANCE to Regex("""(?i)\b(seguro|prote[cç][aã]o|perda e roubo)\b"""),
        ChargeCategory.FEE to Regex("""(?i)\b(tarifa|taxa)\b"""),
        ChargeCategory.SUBSCRIPTION to Regex(
            """(?i)netflix|spotify|amazon\s?prime|prime\s?video|amznprime|disney|hbo|max\.com|globoplay|youtube|apple\.com|itunes|google\s?one|microsoft|xbox|openai|chatgpt|smart\s?fit|gympass|wellhub|assinatura|mensalidade|deezer|paramount|crunchyroll|icloud""",
        ),
    )

    fun categorize(description: String): ChargeCategory? =
        CATEGORY_RULES.firstOrNull { (_, regex) -> regex.containsMatchIn(description) }?.first

    fun detect(statements: List<Statement>, ignoredKeys: Set<String>): ChargesReport {
        val ordered = statements.sortedBy { it.dueDate }
        val latestPerCard = ordered.groupBy { it.cardId }.mapValues { it.value.last() }
        val all = mutableListOf<DetectedCharge>()

        // Category items come from each card's most recent statement (the "current" charges).
        for (statement in latestPerCard.values) {
            for (tx in statement.transactions) {
                if (tx.amountCents <= 0) continue
                val category = categorize(tx.description) ?: continue
                all += DetectedCharge(
                    key = "${category.name}:${statement.cardId}:${DescriptorDecoder.merchantKey(tx.description)}",
                    category = category,
                    title = "Possível ${category.label.lowercase()}",
                    reason = reasonFor(category, tx),
                    description = tx.description,
                    statementId = statement.id,
                    transactionId = tx.id,
                    cardId = statement.cardId,
                    monthlyCents = monthlyCents(category, tx),
                )
            }
        }

        all += detectPriceIncreases(ordered)

        val visible = all.filter { it.key !in ignoredKeys }
        return ChargesReport(
            items = visible.sortedByDescending { it.monthlyCents },
            totalMonthlyCents = visible.filter { it.category != ChargeCategory.PRICE_INCREASE }.sumOf { it.monthlyCents },
            ignoredCount = all.size - visible.size,
            statementCount = statements.size,
        )
    }

    private fun monthlyCents(category: ChargeCategory, tx: Transaction): Long =
        // A lump-sum annual fee costs 1/12 per month; when already split into installments the installment is the monthly cost.
        if (category == ChargeCategory.ANNUAL_FEE && tx.installment == null) tx.amountCents / 12 else tx.amountCents

    private fun reasonFor(category: ChargeCategory, tx: Transaction): String = when (category) {
        ChargeCategory.SUBSCRIPTION -> "O descritor \"${tx.description}\" corresponde a um serviço de assinatura conhecido."
        ChargeCategory.ANNUAL_FEE -> if (tx.installment == null) {
            "Lançamento com a palavra \"anuidade\"; o valor mensal equivale a 1/12 do total."
        } else {
            "Lançamento com a palavra \"anuidade\", parcelado em ${tx.installment.total} vezes."
        }
        ChargeCategory.FEE -> "Lançamento com a palavra \"tarifa\" ou \"taxa\"."
        ChargeCategory.INSURANCE -> "Lançamento com a palavra \"seguro\" ou \"proteção\"; seguros costumam ser incluídos sem o cliente perceber."
        ChargeCategory.IOF -> "Imposto (IOF) cobrado em compras internacionais ou operações de crédito."
        ChargeCategory.INTEREST -> "Lançamento de juros, multa ou encargos, normalmente por pagamento parcial ou atraso."
        ChargeCategory.PRICE_INCREASE -> ""
    }

    /** Needs at least two statements of the same card; never asserted from a single statement. */
    private fun detectPriceIncreases(ordered: List<Statement>): List<DetectedCharge> {
        val result = mutableListOf<DetectedCharge>()
        for ((cardId, cardStatements) in ordered.groupBy { it.cardId }) {
            if (cardStatements.size < 2) continue
            val latest = cardStatements.last()
            val previous = cardStatements[cardStatements.size - 2]
            val previousByMerchant = previous.transactions
                .filter { it.amountCents > 0 && it.installment == null }
                .groupBy { DescriptorDecoder.merchantKey(it.description) }
            for (tx in latest.transactions) {
                if (tx.amountCents <= 0 || tx.installment != null) continue
                val category = categorize(tx.description)
                if (category != ChargeCategory.SUBSCRIPTION && category != ChargeCategory.INSURANCE && category != ChargeCategory.FEE) continue
                val merchant = DescriptorDecoder.merchantKey(tx.description)
                val before = previousByMerchant[merchant]?.maxOfOrNull { it.amountCents } ?: continue
                if (tx.amountCents > before) {
                    result += DetectedCharge(
                        key = "PRICE_INCREASE:$cardId:$merchant",
                        category = ChargeCategory.PRICE_INCREASE,
                        title = "Possível aumento de preço",
                        reason = "O mesmo comerciante cobrou menos na fatura de ${previous.referenceMonth} do que na de ${latest.referenceMonth}.",
                        description = tx.description,
                        statementId = latest.id,
                        transactionId = tx.id,
                        cardId = cardId,
                        monthlyCents = tx.amountCents - before,
                        previousCents = before,
                    )
                }
            }
        }
        return result
    }
}
