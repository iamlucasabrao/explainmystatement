package com.explainmystatement.api

import com.explainmystatement.domain.ChargeCategory
import com.explainmystatement.domain.ChargeDetector
import com.explainmystatement.domain.DecodedDescriptor
import com.explainmystatement.domain.DescriptorDecoder
import com.explainmystatement.domain.Installment
import com.explainmystatement.domain.LetterKind
import com.explainmystatement.domain.LocalDateSerializer
import com.explainmystatement.domain.Statement
import com.explainmystatement.domain.Transaction
import com.explainmystatement.domain.YearMonthSerializer
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.YearMonth

@Serializable
data class ErrorBody(val code: String, val message: String)

@Serializable
data class ConsentRequest(val version: String, val accepted: Boolean)

@Serializable
data class SessionInfo(
    val consentVersion: String?,
    val currentConsentVersion: String,
    val statementCount: Int,
    val idleTimeoutMinutes: Long,
)

@Serializable
data class TransactionView(
    val id: String,
    @Serializable(with = LocalDateSerializer::class) val date: LocalDate,
    val description: String,
    val amountCents: Long,
    val installment: Installment?,
    val lowConfidence: Boolean,
    val lowConfidenceReason: String?,
    val editedByUser: Boolean,
    val decoded: DecodedDescriptor,
    val category: ChargeCategory?,
) {
    companion object {
        fun of(tx: Transaction) = TransactionView(
            id = tx.id,
            date = tx.date,
            description = tx.description,
            amountCents = tx.amountCents,
            installment = tx.installment,
            lowConfidence = tx.lowConfidence,
            lowConfidenceReason = tx.lowConfidenceReason,
            editedByUser = tx.editedByUser,
            decoded = DescriptorDecoder.decode(tx.description),
            category = if (tx.amountCents > 0) ChargeDetector.categorize(tx.description) else null,
        )
    }
}

@Serializable
data class StatementView(
    val id: String,
    val issuer: String,
    val cardId: String,
    val cardLast4: String?,
    @Serializable(with = LocalDateSerializer::class) val dueDate: LocalDate,
    val dueDateInferred: Boolean,
    @Serializable(with = YearMonthSerializer::class) val referenceMonth: YearMonth,
    val printedTotalCents: Long?,
    val extractedTotalCents: Long,
    val totalsMatch: Boolean?,
    val transactions: List<TransactionView>,
) {
    companion object {
        fun of(s: Statement) = StatementView(
            id = s.id,
            issuer = s.issuer,
            cardId = s.cardId,
            cardLast4 = s.cardLast4,
            dueDate = s.dueDate,
            dueDateInferred = s.dueDateInferred,
            referenceMonth = s.referenceMonth,
            printedTotalCents = s.printedTotalCents,
            extractedTotalCents = s.extractedTotalCents,
            totalsMatch = s.printedTotalCents?.let { it == s.extractedTotalCents },
            transactions = s.transactions.sortedBy { it.date }.map(TransactionView::of),
        )
    }
}

@Serializable
data class UploadResponse(val statement: StatementView, val warnings: List<String>)

@Serializable
data class EditTransactionRequest(
    val description: String? = null,
    val amountCents: Long? = null,
    val installmentCurrent: Int? = null,
    val installmentTotal: Int? = null,
    val removeInstallment: Boolean = false,
)

@Serializable
data class IgnoreChargeRequest(val key: String)

@Serializable
data class LetterRequest(val statementId: String, val transactionId: String, val kind: LetterKind)

@Serializable
data class IssuerRequest(val issuer: String)

@Serializable
data class IssuerRequestResponse(val issuer: String, val requests: Int)

@Serializable
data class HistoryEntry(
    val statementId: String,
    val cardId: String,
    @Serializable(with = YearMonthSerializer::class) val referenceMonth: YearMonth,
    val totalCents: Long,
    val purchasesCents: Long,
    val transactionCount: Int,
)

@Serializable
data class RecurringPoint(
    @Serializable(with = YearMonthSerializer::class) val month: YearMonth,
    val amountCents: Long,
)

@Serializable
data class RecurringSeries(val merchant: String, val cardId: String, val points: List<RecurringPoint>)

@Serializable
data class HistoryReport(val statements: List<HistoryEntry>, val recurring: List<RecurringSeries>)
