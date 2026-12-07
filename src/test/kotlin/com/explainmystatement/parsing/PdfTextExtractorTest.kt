package com.explainmystatement.parsing

import com.explainmystatement.support.Fixtures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PdfTextExtractorTest {
    @Test
    fun `extracts text that the parser can read`() {
        val text = PdfTextExtractor.extract(Fixtures.pdf(Fixtures.NUBANK_APRIL))
        val statement = StatementParser(Fixtures.clock).parse(text).statement
        assertEquals(9, statement.transactions.size)
        assertEquals(131_730L, statement.printedTotalCents)
    }

    @Test
    fun `rejects files that are not PDFs`() {
        assertFailsWith<InvalidPdfException> { PdfTextExtractor.extract("hello".toByteArray()) }
        assertFailsWith<InvalidPdfException> { PdfTextExtractor.extract(ByteArray(0)) }
    }

    @Test
    fun `rejects corrupted PDFs`() {
        assertFailsWith<InvalidPdfException> { PdfTextExtractor.extract("%PDF-1.7 garbage".toByteArray()) }
    }

    @Test
    fun `asks for a password when the PDF is protected`() {
        val bytes = Fixtures.pdf(Fixtures.NUBANK_APRIL, userPassword = "12345")
        val missing = assertFailsWith<PasswordRequiredException> { PdfTextExtractor.extract(bytes) }
        assertFalse(missing.wrongPassword)
        val wrong = assertFailsWith<PasswordRequiredException> { PdfTextExtractor.extract(bytes, "nope") }
        assertTrue(wrong.wrongPassword)
        assertTrue(PdfTextExtractor.extract(bytes, "12345").contains("NETFLIX"))
    }
}
