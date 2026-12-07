package com.explainmystatement.domain

import com.explainmystatement.support.Fixtures
import com.explainmystatement.support.Fixtures.statement
import com.explainmystatement.support.Fixtures.tx
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChargeDetectorTest {
    private val march = LocalDate.of(2026, 3, 10)
    private val april = LocalDate.of(2026, 4, 10)

    @Test
    fun `categorizes descriptors`() {
        assertEquals(ChargeCategory.SUBSCRIPTION, ChargeDetector.categorize("NETFLIX.COM"))
        assertEquals(ChargeCategory.ANNUAL_FEE, ChargeDetector.categorize("ANUIDADE DIFERENCIADA"))
        assertEquals(ChargeCategory.IOF, ChargeDetector.categorize("IOF COMPRA INTERNACIONAL"))
        assertEquals(ChargeCategory.INTEREST, ChargeDetector.categorize("JUROS DE ROTATIVO"))
        assertEquals(ChargeCategory.INSURANCE, ChargeDetector.categorize("SEGURO CARTAO PROTEGIDO"))
        assertEquals(ChargeCategory.FEE, ChargeDetector.categorize("TARIFA SAQUE"))
        assertNull(ChargeDetector.categorize("PADARIA CENTRAL"))
    }

    @Test
    fun `reports each flagged item with a monthly value and a reason`() {
        val s = statement(april, listOf(tx("NETFLIX.COM", 3_990), tx("SEGURO PROTEGIDO", 1_290), tx("PADARIA", 800)))
        val report = ChargeDetector.detect(listOf(s), emptySet())
        assertEquals(2, report.items.size)
        assertEquals(5_280L, report.totalMonthlyCents)
        assertTrue(report.items.all { it.title.startsWith("Possível") && it.reason.isNotBlank() })
    }

    @Test
    fun `lump-sum annual fee counts as one twelfth per month`() {
        val s = statement(april, listOf(tx("ANUIDADE", 48_000)))
        assertEquals(4_000L, ChargeDetector.detect(listOf(s), emptySet()).totalMonthlyCents)
    }

    @Test
    fun `installment annual fee counts the installment per month`() {
        val s = statement(april, listOf(tx("ANUIDADE", 4_000, Installment(2, 12))))
        assertEquals(4_000L, ChargeDetector.detect(listOf(s), emptySet()).totalMonthlyCents)
    }

    @Test
    fun `ignored items leave the total and do not come back`() {
        val s = statement(april, listOf(tx("NETFLIX.COM", 3_990), tx("SPOTIFY", 2_190)))
        val first = ChargeDetector.detect(listOf(s), emptySet())
        val netflix = first.items.single { it.description == "NETFLIX.COM" }
        val next = statement(LocalDate.of(2026, 5, 10), listOf(tx("NETFLIX.COM", 3_990), tx("SPOTIFY", 2_190)))
        val after = ChargeDetector.detect(listOf(s, next), setOf(netflix.key))
        assertEquals(1, after.items.size)
        assertEquals(2_190L, after.totalMonthlyCents)
        assertEquals(1, after.ignoredCount)
    }

    @Test
    fun `price increase needs two statements of the same card`() {
        val single = statement(april, listOf(tx("NETFLIX.COM", 4_490)))
        assertTrue(ChargeDetector.detect(listOf(single), emptySet()).items.none { it.category == ChargeCategory.PRICE_INCREASE })

        val before = statement(march, listOf(tx("NETFLIX.COM", 3_990)))
        val report = ChargeDetector.detect(listOf(single, before), emptySet())
        val increase = report.items.single { it.category == ChargeCategory.PRICE_INCREASE }
        assertEquals(3_990L, increase.previousCents)
        assertEquals(500L, increase.monthlyCents)
        // The increase is informative and not added on top of the subscription itself.
        assertEquals(4_490L, report.totalMonthlyCents)
    }

    @Test
    fun `an ignored price increase does not come back on the next statement`() {
        val march = statement(march, listOf(tx("NETFLIX.COM", 3_990)))
        val aprilStatement = statement(april, listOf(tx("NETFLIX.COM", 4_490)))
        val key = ChargeDetector.detect(listOf(march, aprilStatement), emptySet())
            .items.single { it.category == ChargeCategory.PRICE_INCREASE }.key
        val may = statement(LocalDate.of(2026, 5, 10), listOf(tx("NETFLIX.COM", 4_990)))
        val report = ChargeDetector.detect(listOf(march, aprilStatement, may), setOf(key))
        assertTrue(report.items.none { it.category == ChargeCategory.PRICE_INCREASE })
    }

    @Test
    fun `price increase is not asserted across different cards`() {
        val a = statement(march, listOf(tx("NETFLIX.COM", 3_990)), last4 = "1111")
        val b = statement(april, listOf(tx("NETFLIX.COM", 4_490)), last4 = "2222")
        assertTrue(ChargeDetector.detect(listOf(a, b), emptySet()).items.none { it.category == ChargeCategory.PRICE_INCREASE })
    }

    @Test
    fun `only the latest statement of each card is used for current charges`() {
        val old = statement(march, listOf(tx("SPOTIFY", 2_190)))
        val new = statement(april, listOf(tx("PADARIA", 800)))
        assertTrue(ChargeDetector.detect(listOf(old, new), emptySet()).items.isEmpty())
    }

    @Test
    fun `credits are never flagged`() {
        val s = statement(april, listOf(tx("ESTORNO SEGURO", -1_290)))
        assertTrue(ChargeDetector.detect(listOf(s), emptySet()).items.isEmpty())
    }

    @Test
    fun `fixture statement flags subscription, insurance, annual fee and gym`() {
        val parsed = com.explainmystatement.parsing.StatementParser(Fixtures.clock).parse(Fixtures.NUBANK_APRIL).statement
        val categories = ChargeDetector.detect(listOf(parsed), emptySet()).items.map { it.category }.toSet()
        assertEquals(setOf(ChargeCategory.SUBSCRIPTION, ChargeCategory.INSURANCE, ChargeCategory.ANNUAL_FEE), categories)
    }
}
