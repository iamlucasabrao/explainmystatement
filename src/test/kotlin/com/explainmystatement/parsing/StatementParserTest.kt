package com.explainmystatement.parsing

import com.explainmystatement.domain.Installment
import com.explainmystatement.support.Fixtures
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StatementParserTest {
    private val parser = StatementParser(Fixtures.clock)
    private val due = LocalDate.of(2026, 4, 10)

    @Test
    fun `parses header fields of a statement`() {
        val result = parser.parse(Fixtures.NUBANK_APRIL)
        val s = result.statement
        assertEquals("Nubank", s.issuer)
        assertEquals("4321", s.cardLast4)
        assertEquals(due, s.dueDate)
        assertFalse(s.dueDateInferred)
        assertEquals(131_730L, s.printedTotalCents)
        assertEquals(9, s.transactions.size)
    }

    @Test
    fun `extracted total matching the printed total produces no warning`() {
        val result = parser.parse(Fixtures.NUBANK_APRIL)
        assertEquals(131_730L, result.statement.extractedTotalCents)
        assertTrue(result.warnings.isEmpty(), "unexpected warnings: ${result.warnings}")
    }

    @Test
    fun `warns when extracted total differs from printed total`() {
        val text = Fixtures.NUBANK_APRIL.replace("Total da fatura R$ 1.317,30", "Total da fatura R$ 1.400,00")
        val result = parser.parse(text)
        assertEquals(1, result.warnings.size)
        assertTrue(result.warnings.single().contains("difere do total impresso"))
    }

    @Test
    fun `reads installments in x-slash-y and 'parcela x de y' formats`() {
        val txs = parser.parse(Fixtures.NUBANK_APRIL).statement.transactions
        val fridge = txs.single { it.description == "MAGALU GELADEIRA" }
        assertEquals(Installment(3, 10), fridge.installment)
        assertEquals(25_000L, fridge.amountCents)
        val clothes = txs.single { it.description == "LOJA DE ROUPAS" }
        assertEquals(Installment(2, 4), clothes.installment)
    }

    @Test
    fun `reads month-name dates and infers year from the due date`() {
        val txs = parser.parse(Fixtures.NUBANK_APRIL).statement.transactions
        assertEquals(LocalDate.of(2026, 3, 20), txs.single { it.description.startsWith("SEGURO") }.date)
        // A December purchase on an April statement belongs to the previous year.
        val december = parser.parseTransactionLine("15/12 LOJA ANTIGA 10,00", due)!!
        assertEquals(LocalDate.of(2025, 12, 15), december.date)
    }

    @Test
    fun `parses explicit four-digit year dates`() {
        val tx = parser.parseTransactionLine("15/03/2026 PADARIA CENTRAL 8,50", due)!!
        assertEquals(LocalDate.of(2026, 3, 15), tx.date)
        assertEquals("PADARIA CENTRAL", tx.description)
    }

    @Test
    fun `payments and credits are negative`() {
        val payment = parser.parse(Fixtures.NUBANK_APRIL).statement.transactions.single { it.description == "Pagamento recebido" }
        assertEquals(-50_000L, payment.amountCents)
    }

    @Test
    fun `parses brazilian amount formats`() {
        assertEquals(123_456L, StatementParser.parseAmount("1.234,56"))
        assertEquals(1_290L, StatementParser.parseAmount("R$ 12,90"))
        assertEquals(-1_290L, StatementParser.parseAmount("-12,90"))
        assertEquals(-1_290L, StatementParser.parseAmount("12,90-"))
        assertEquals(100_000_000L, StatementParser.parseAmount("1.000.000,00"))
        assertNull(StatementParser.parseAmount("12.90"))
    }

    @Test
    fun `formats cents as BRL`() {
        assertEquals("R$ 1.234,56", StatementParser.formatBrl(123_456))
        assertEquals("-R$ 0,05", StatementParser.formatBrl(-5))
    }

    @Test
    fun `ignores summary rows that look like transactions`() {
        assertNull(parser.parseTransactionLine("10/04 Total da fatura 1.317,30", due))
        assertNull(parser.parseTransactionLine("10/04 Pagamento mínimo 131,73", due))
        assertNull(parser.parseTransactionLine("Some random line 12,00", due))
    }

    @Test
    fun `masks CPF and full card numbers in descriptions`() {
        val tx = parser.parseTransactionLine("05/03 PIX JOAO 123.456.789-00 CARTAO 1234 5678 9012 3456 10,00", due)!!
        assertFalse(tx.description.contains("123.456.789-00"))
        assertFalse(tx.description.contains("9012"))
    }

    @Test
    fun `flags low confidence lines`() {
        val tx = parser.parseTransactionLine("05/03 X1 10,00", due)!!
        assertTrue(tx.lowConfidence)
        assertTrue(tx.lowConfidenceReason!!.isNotBlank())
    }

    @Test
    fun `invalid installment markers are kept as part of the description`() {
        val (description, installment) = StatementParser.extractInstallment("LOJA 12/03")
        assertNull(installment) // 12 of 3 is impossible
        assertEquals("LOJA 12/03", description)
    }

    @Test
    fun `missing due date falls back to today with a warning`() {
        val text = Fixtures.NUBANK_APRIL.lines().filterNot { it.contains("vencimento") }.joinToString("\n")
        val result = parser.parse(text)
        assertTrue(result.statement.dueDateInferred)
        assertEquals(LocalDate.of(2026, 4, 1), result.statement.dueDate)
        assertTrue(result.warnings.any { it.contains("vencimento") })
    }

    @Test
    fun `text without transactions is unsupported`() {
        val e = assertFailsWith<UnsupportedStatementException> { parser.parse("Banco Santander\nOlá, sua fatura está disponível.") }
        assertEquals("Santander", e.detectedIssuer)
    }

    @Test
    fun `same content yields the same fingerprint`() {
        val a = parser.parse(Fixtures.NUBANK_APRIL).statement
        val b = parser.parse(Fixtures.NUBANK_APRIL).statement
        assertEquals(a.fingerprint, b.fingerprint)
        val c = parser.parse(Fixtures.NUBANK_APRIL.replace("39,90", "45,90")).statement
        assertTrue(a.fingerprint != c.fingerprint)
    }
}
