package com.explainmystatement.support

import com.explainmystatement.domain.Installment
import com.explainmystatement.domain.Statement
import com.explainmystatement.domain.Transaction
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.encryption.AccessPermission
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import java.io.ByteArrayOutputStream
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

object Fixtures {
    /** Fixed "today" used across tests: 2026-04-01. */
    val clock: Clock = Clock.fixed(LocalDate.of(2026, 4, 1).atStartOfDay().toInstant(ZoneOffset.UTC), ZoneOffset.UTC)

    /** Synthetic Nubank-like statement due 2026-04-10. Sum of lines = 1.317,30. */
    val NUBANK_APRIL = """
        Nubank
        Fatura do cartão final 4321
        Titular: MARIA DA SILVA  CPF 123.456.789-00
        Data de vencimento: 10/04/2026
        Total da fatura R$ 1.317,30
        Lançamentos
        05/03 NETFLIX.COM 39,90
        07/03 IFD*RESTAURANTE BOM 58,40
        10/03 MAGALU GELADEIRA 03/10 250,00
        15/03 LOJA DE ROUPAS Parcela 2 de 4 120,00
        20 MAR SEGURO CARTAO PROTEGIDO 12,90
        28/02 ANUIDADE 12/12 35,00
        01/03 SMART FIT MENSALIDADE 129,90
        02/03 Pagamento recebido -500,00
        03/03 AMAZON MARKETPLACE 1.171,20
    """.trimIndent()

    fun pdf(text: String, ownerPassword: String? = null, userPassword: String? = null): ByteArray {
        PDDocument().use { doc ->
            val font = PDType1Font(Standard14Fonts.FontName.HELVETICA)
            val lines = text.lines()
            lines.chunked(45).forEach { pageLines ->
                val page = PDPage()
                doc.addPage(page)
                PDPageContentStream(doc, page).use { cs ->
                    cs.beginText()
                    cs.setFont(font, 10f)
                    cs.setLeading(14f)
                    cs.newLineAtOffset(40f, 750f)
                    pageLines.forEach { line ->
                        cs.showText(line)
                        cs.newLine()
                    }
                    cs.endText()
                }
            }
            if (userPassword != null) {
                val policy = StandardProtectionPolicy(ownerPassword ?: "owner", userPassword, AccessPermission())
                policy.encryptionKeyLength = 128
                doc.protect(policy)
            }
            val out = ByteArrayOutputStream()
            doc.save(out)
            return out.toByteArray()
        }
    }

    fun tx(
        description: String,
        amountCents: Long,
        installment: Installment? = null,
        date: LocalDate = LocalDate.of(2026, 3, 5),
    ) = Transaction(UUID.randomUUID().toString(), date, description, amountCents, installment)

    fun statement(
        dueDate: LocalDate,
        transactions: List<Transaction>,
        issuer: String = "Nubank",
        last4: String? = "4321",
    ) = Statement(
        id = UUID.randomUUID().toString(),
        issuer = issuer,
        cardLast4 = last4,
        dueDate = dueDate,
        dueDateInferred = false,
        printedTotalCents = transactions.sumOf { it.amountCents },
        transactions = transactions,
        fingerprint = UUID.randomUUID().toString(),
    )
}
