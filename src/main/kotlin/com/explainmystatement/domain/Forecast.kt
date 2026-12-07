package com.explainmystatement.domain

import kotlinx.serialization.Serializable
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.Clock
import java.time.YearMonth

@Serializable
data class CardInfo(
    val cardId: String,
    val issuer: String,
    val last4: String?,
    @Serializable(with = YearMonthSerializer::class) val latestReferenceMonth: YearMonth,
    val stale: Boolean,
)

@Serializable
data class ForecastMonth(
    @Serializable(with = YearMonthSerializer::class) val month: YearMonth,
    val perCardCents: Map<String, Long>,
    val installmentsCents: Long,
    /** Only filled when recurring charges were explicitly requested; always labeled as an estimate. */
    val recurringCents: Long,
    val totalCents: Long,
    val overBudget: Boolean,
)

@Serializable
data class ForecastReport(
    val months: List<ForecastMonth>,
    val cards: List<CardInfo>,
    val includesRecurring: Boolean,
    val notes: List<String>,
)

@Serializable
data class SimulationRequest(
    val amountCents: Long,
    val installments: Int,
    val cardId: String,
    /** Monthly interest rate in percent (e.g. 2.5). Null or 0 means interest-free. */
    val monthlyInterestPercent: Double? = null,
)

@Serializable
data class SimulationMonth(
    @Serializable(with = YearMonthSerializer::class) val month: YearMonth,
    val withoutPurchaseCents: Long,
    val withPurchaseCents: Long,
    val increaseCents: Long,
    val cardWithoutPurchaseCents: Long,
    val cardWithPurchaseCents: Long,
)

@Serializable
data class SimulationResult(
    val months: List<SimulationMonth>,
    val installmentCents: Long,
    val totalPaidCents: Long,
    val interestFree: Boolean,
    val notes: List<String>,
)

class ForecastService(private val clock: Clock = Clock.systemDefaultZone()) {

    fun cards(statements: List<Statement>): List<CardInfo> {
        val now = YearMonth.now(clock)
        return statements.groupBy { it.cardId }.map { (cardId, list) ->
            val latest = list.maxBy { it.dueDate }
            CardInfo(
                cardId = cardId,
                issuer = latest.issuer,
                last4 = latest.cardLast4,
                latestReferenceMonth = latest.referenceMonth,
                // More than one billing cycle behind the current month.
                stale = latest.referenceMonth.plusMonths(1).isBefore(now),
            )
        }.sortedBy { it.cardId }
    }

    /** Remaining installments per card and month, using each card's most recent statement. */
    fun installmentSchedule(statements: List<Statement>): Map<String, Map<YearMonth, Long>> =
        latestPerCard(statements).mapValues { (_, statement) ->
            val schedule = sortedMapOf<YearMonth, Long>()
            for (tx in statement.transactions) {
                val inst = tx.installment ?: continue
                if (tx.amountCents <= 0) continue
                for (k in 1..inst.remaining) {
                    schedule.merge(statement.referenceMonth.plusMonths(k.toLong()), tx.amountCents, Long::plus)
                }
            }
            schedule
        }

    fun forecast(
        statements: List<Statement>,
        horizonMonths: Int = 12,
        includeRecurring: Boolean = false,
        monthlyBudgetCents: Long? = null,
    ): ForecastReport {
        val cards = cards(statements)
        if (cards.isEmpty()) return ForecastReport(emptyList(), emptyList(), includeRecurring, listOf("Envie uma fatura para ver a previsão."))

        val schedule = installmentSchedule(statements)
        val recurringPerCard = if (includeRecurring) recurringPerCard(statements) else emptyMap()
        val start = cards.minOf { it.latestReferenceMonth }.plusMonths(1)

        val months = (0 until horizonMonths.coerceIn(1, 72)).map { offset ->
            val month = start.plusMonths(offset.toLong())
            val perCard = cards.associate { card ->
                val installments = schedule[card.cardId]?.get(month) ?: 0L
                val recurring = if (month.isAfter(card.latestReferenceMonth)) recurringPerCard[card.cardId] ?: 0L else 0L
                card.cardId to installments + recurring
            }
            val installmentsTotal = cards.sumOf { schedule[it.cardId]?.get(month) ?: 0L }
            val total = perCard.values.sum()
            ForecastMonth(
                month = month,
                perCardCents = perCard,
                installmentsCents = installmentsTotal,
                recurringCents = total - installmentsTotal,
                totalCents = total,
                overBudget = monthlyBudgetCents != null && total > monthlyBudgetCents,
            )
        }

        val notes = buildList {
            add("A previsão considera apenas parcelas já assumidas nas faturas enviadas; não inclui compras novas.")
            if (includeRecurring) add("Assinaturas recorrentes foram incluídas como estimativa, repetindo o valor da última fatura.")
            cards.filter { it.stale }.forEach {
                add("Os dados do cartão ${it.issuer} final ${it.last4 ?: "????"} podem estar desatualizados (última fatura: ${it.latestReferenceMonth}).")
            }
        }
        return ForecastReport(months, cards, includeRecurring, notes)
    }

    fun simulate(statements: List<Statement>, request: SimulationRequest, horizonMonths: Int = 12): SimulationResult {
        require(request.amountCents > 0) { "O valor da compra deve ser maior que zero." }
        require(request.installments in 1..48) { "O número de parcelas deve estar entre 1 e 48." }
        val rate = request.monthlyInterestPercent ?: 0.0
        require(rate in 0.0..30.0) { "Os juros mensais devem estar entre 0% e 30%." }
        val card = cards(statements).firstOrNull { it.cardId == request.cardId }
            ?: throw IllegalArgumentException("Cartão não encontrado. Envie uma fatura desse cartão antes de simular.")

        val installmentValues = installmentValues(request.amountCents, request.installments, rate)
        val firstMonth = card.latestReferenceMonth.plusMonths(1)
        val base = forecast(statements, maxOf(horizonMonths, request.installments) + 12)
        val cardSchedule = installmentSchedule(statements)[card.cardId].orEmpty()

        val months = base.months.map { m ->
            val index = (firstMonth.until(m.month, java.time.temporal.ChronoUnit.MONTHS)).toInt()
            val extra = installmentValues.getOrNull(index)?.takeIf { index >= 0 } ?: 0L
            val cardBase = cardSchedule[m.month] ?: 0L
            SimulationMonth(
                month = m.month,
                withoutPurchaseCents = m.totalCents,
                withPurchaseCents = m.totalCents + extra,
                increaseCents = extra,
                cardWithoutPurchaseCents = cardBase,
                cardWithPurchaseCents = cardBase + extra,
            )
        }.filter { it.month.isBefore(firstMonth.plusMonths(maxOf(horizonMonths, request.installments).toLong())) }

        val notes = buildList {
            if (rate == 0.0) add("Simulação sem juros (nenhuma taxa informada).")
            else add("Simulação com juros de ${"%.2f".format(java.util.Locale.ROOT, rate)}% ao mês (tabela Price).")
            add("A primeira parcela foi considerada na fatura de $firstMonth do cartão ${card.issuer} final ${card.last4 ?: "????"}.")
            add("Este resultado mostra apenas o impacto nas faturas; não é recomendação de compra nem consultoria financeira.")
        }
        return SimulationResult(
            months = months,
            installmentCents = installmentValues.first(),
            totalPaidCents = installmentValues.sum(),
            interestFree = rate == 0.0,
            notes = notes,
        )
    }

    private fun latestPerCard(statements: List<Statement>): Map<String, Statement> =
        statements.groupBy { it.cardId }.mapValues { (_, list) -> list.maxBy { it.dueDate } }

    private fun recurringPerCard(statements: List<Statement>): Map<String, Long> =
        latestPerCard(statements).mapValues { (_, statement) ->
            statement.transactions
                .filter { it.amountCents > 0 && it.installment == null && ChargeDetector.categorize(it.description) == ChargeCategory.SUBSCRIPTION }
                .sumOf { it.amountCents }
        }

    companion object {
        /** Splits the amount into installments. Interest-free: remainder cents go to the first installment. */
        fun installmentValues(amountCents: Long, n: Int, monthlyRatePercent: Double): List<Long> {
            if (monthlyRatePercent <= 0.0) {
                val base = amountCents / n
                val remainder = amountCents - base * n
                return List(n) { i -> if (i == 0) base + remainder else base }
            }
            val mc = MathContext.DECIMAL64
            val i = BigDecimal.valueOf(monthlyRatePercent).divide(BigDecimal(100), mc)
            val factor = BigDecimal.ONE.add(i).pow(n, mc)
            val pmt = BigDecimal(amountCents).multiply(i).multiply(factor, mc)
                .divide(factor.subtract(BigDecimal.ONE), mc)
                .setScale(0, RoundingMode.HALF_UP).toLong()
            return List(n) { pmt }
        }
    }
}
