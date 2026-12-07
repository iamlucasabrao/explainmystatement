package com.explainmystatement.domain

import com.explainmystatement.support.Fixtures
import com.explainmystatement.support.Fixtures.statement
import com.explainmystatement.support.Fixtures.tx
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LettersAndAlertsTest {
    private val april = LocalDate.of(2026, 4, 10)

    @Test
    fun `cancellation letter includes date, amount and descriptor`() {
        val t = tx("NETFLIX.COM", 3_990, date = LocalDate.of(2026, 3, 5))
        val letter = LetterGenerator.generate(LetterKind.CANCEL, statement(april, listOf(t)), t)
        assertTrue(letter.body.contains("05/03/2026"))
        assertTrue(letter.body.contains("R$ 39,90"))
        assertTrue(letter.body.contains("NETFLIX.COM"))
        assertTrue(letter.body.contains("final 4321"))
        assertTrue(letter.body.contains("cancelamento"))
    }

    @Test
    fun `dispute letter never invents a merchant contact channel`() {
        val t = tx("XPTO COMERCIO", 15_000)
        val letter = LetterGenerator.generate(LetterKind.DISPUTE, statement(april, listOf(t)), t)
        assertTrue(letter.body.contains("Não reconheço"))
        assertFalse(letter.body.contains("@"))
        assertFalse(Regex("""\(\d{2}\)|0800""").containsMatchIn(letter.body + letter.guidance))
        assertTrue(letter.guidance.contains("canal oficial do emissor"))
    }

    @Test
    fun `alerts on interest charges with the amount and a disclaimer`() {
        val s = statement(april, listOf(tx("JUROS ROTATIVO", 8_750), tx("MULTA ATRASO", 1_200), tx("PADARIA", 800)))
        val forecast = ForecastService(Fixtures.clock).forecast(listOf(s))
        val report = RevolvingAlerts.evaluate(listOf(s), forecast, null)
        assertEquals(1, report.alerts.size)
        assertEquals(9_950L, report.alerts.single().amountCents)
        assertTrue(report.disclaimer.contains("Não é consultoria financeira"))
    }

    @Test
    fun `alerts on months above the declared budget`() {
        val s = statement(april, listOf(tx("TV", 50_000, Installment(1, 3))))
        val forecast = ForecastService(Fixtures.clock).forecast(listOf(s), monthlyBudgetCents = 40_000)
        val report = RevolvingAlerts.evaluate(listOf(s), forecast, 40_000)
        assertEquals(listOf("2026-05", "2026-06"), report.alerts.map { it.month })
    }

    @Test
    fun `no alerts for a clean statement`() {
        val s = statement(april, listOf(tx("PADARIA", 800)))
        val report = RevolvingAlerts.evaluate(listOf(s), ForecastService(Fixtures.clock).forecast(listOf(s)), null)
        assertTrue(report.alerts.isEmpty())
    }
}
