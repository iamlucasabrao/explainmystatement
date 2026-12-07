package com.explainmystatement.domain

import com.explainmystatement.support.Fixtures
import com.explainmystatement.support.Fixtures.statement
import com.explainmystatement.support.Fixtures.tx
import java.time.LocalDate
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ForecastServiceTest {
    private val service = ForecastService(Fixtures.clock)
    private val april = LocalDate.of(2026, 4, 10)

    private val nubank = statement(
        april,
        listOf(
            tx("GELADEIRA", 25_000, Installment(3, 10)), // 7 remaining: May..Nov
            tx("ROUPAS", 12_000, Installment(2, 4)), // 2 remaining: May, Jun
            tx("NETFLIX.COM", 3_990),
            tx("ANUIDADE", 3_500, Installment(12, 12)), // last one, nothing remaining
        ),
    )
    private val itau = statement(april, listOf(tx("TV", 10_000, Installment(1, 3))), issuer = "Itaú", last4 = "9999")

    @Test
    fun `projects remaining installments month by month starting after the statement`() {
        val f = service.forecast(listOf(nubank), horizonMonths = 12)
        assertEquals(YearMonth.of(2026, 5), f.months.first().month)
        assertEquals(37_000L, f.months[0].totalCents) // May
        assertEquals(37_000L, f.months[1].totalCents) // Jun
        assertEquals(25_000L, f.months[2].totalCents) // Jul
        assertEquals(25_000L, f.months[6].totalCents) // Nov
        assertEquals(0L, f.months[7].totalCents) // Dec
    }

    @Test
    fun `sums cards and keeps the per-card breakdown`() {
        val f = service.forecast(listOf(nubank, itau))
        val may = f.months[0]
        assertEquals(37_000L, may.perCardCents["Nubank-4321"])
        assertEquals(10_000L, may.perCardCents["Itaú-9999"])
        assertEquals(47_000L, may.totalCents)
        assertEquals(25_000L, f.months[2].totalCents) // Itaú TV ends in June
    }

    @Test
    fun `recurring subscriptions are only included when requested and are labeled`() {
        assertEquals(0L, service.forecast(listOf(nubank)).months[0].recurringCents)
        val withRecurring = service.forecast(listOf(nubank), includeRecurring = true)
        assertEquals(3_990L, withRecurring.months[0].recurringCents)
        assertEquals(40_990L, withRecurring.months[0].totalCents)
        assertTrue(withRecurring.notes.any { it.contains("estimativa") })
    }

    @Test
    fun `uses only the latest statement of each card`() {
        val march = statement(LocalDate.of(2026, 3, 10), listOf(tx("GELADEIRA", 25_000, Installment(2, 10))))
        val f = service.forecast(listOf(march, nubank))
        assertEquals(37_000L, f.months[0].totalCents)
    }

    @Test
    fun `flags stale cards`() {
        val old = statement(LocalDate.of(2026, 1, 10), listOf(tx("TV", 10_000, Installment(1, 10))), last4 = "0001")
        val f = service.forecast(listOf(old, nubank))
        assertTrue(f.cards.single { it.last4 == "0001" }.stale)
        assertFalse(f.cards.single { it.last4 == "4321" }.stale)
        assertTrue(f.notes.any { it.contains("desatualizados") })
    }

    @Test
    fun `marks months above the monthly budget`() {
        val f = service.forecast(listOf(nubank), monthlyBudgetCents = 30_000)
        assertTrue(f.months[0].overBudget)
        assertFalse(f.months[2].overBudget)
    }

    @Test
    fun `empty forecast without statements`() {
        val f = service.forecast(emptyList())
        assertTrue(f.months.isEmpty())
        assertTrue(f.cards.isEmpty())
    }

    @Test
    fun `interest-free simulation splits evenly and puts the remainder in the first installment`() {
        assertEquals(listOf(3_334L, 3_333L, 3_333L), ForecastService.installmentValues(10_000, 3, 0.0))
    }

    @Test
    fun `price table installment with interest`() {
        // 1000.00 in 10x at 2% a month = 111.33 per month (standard Price table value).
        val values = ForecastService.installmentValues(100_000, 10, 2.0)
        assertEquals(11_133L, values.first())
        assertEquals(10, values.size)
    }

    @Test
    fun `simulation shows the monthly impact with and without the purchase`() {
        val r = service.simulate(listOf(nubank, itau), SimulationRequest(120_000, 3, "Nubank-4321"))
        assertTrue(r.interestFree)
        assertEquals(40_000L, r.installmentCents)
        assertEquals(120_000L, r.totalPaidCents)
        val may = r.months.first { it.month == YearMonth.of(2026, 5) }
        assertEquals(47_000L, may.withoutPurchaseCents)
        assertEquals(87_000L, may.withPurchaseCents)
        assertEquals(40_000L, may.increaseCents)
        assertEquals(77_000L, may.cardWithPurchaseCents)
        val august = r.months.first { it.month == YearMonth.of(2026, 8) }
        assertEquals(0L, august.increaseCents)
        assertTrue(r.notes.any { it.contains("sem juros") })
        assertTrue(r.notes.any { it.contains("não é recomendação") })
    }

    @Test
    fun `long simulations cover every installment`() {
        val r = service.simulate(listOf(nubank), SimulationRequest(480_000, 48, "Nubank-4321"))
        assertEquals(48, r.months.count { it.increaseCents > 0 })
    }

    @Test
    fun `simulation validates input`() {
        assertFailsWith<IllegalArgumentException> { service.simulate(listOf(nubank), SimulationRequest(0, 3, "Nubank-4321")) }
        assertFailsWith<IllegalArgumentException> { service.simulate(listOf(nubank), SimulationRequest(1000, 0, "Nubank-4321")) }
        assertFailsWith<IllegalArgumentException> { service.simulate(listOf(nubank), SimulationRequest(1000, 3, "unknown")) }
        assertFailsWith<IllegalArgumentException> { service.simulate(listOf(nubank), SimulationRequest(1000, 3, "Nubank-4321", 50.0)) }
    }
}
