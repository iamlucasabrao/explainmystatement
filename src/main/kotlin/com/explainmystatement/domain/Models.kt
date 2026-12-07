package com.explainmystatement.domain

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import java.time.LocalDate
import java.time.YearMonth

object LocalDateSerializer : KSerializer<LocalDate> {
    override val descriptor = PrimitiveSerialDescriptor("LocalDate", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: LocalDate) = encoder.encodeString(value.toString())
    override fun deserialize(decoder: Decoder): LocalDate = LocalDate.parse(decoder.decodeString())
}

object YearMonthSerializer : KSerializer<YearMonth> {
    override val descriptor = PrimitiveSerialDescriptor("YearMonth", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: YearMonth) = encoder.encodeString(value.toString())
    override fun deserialize(decoder: Decoder): YearMonth = YearMonth.parse(decoder.decodeString())
}

/** "x/y" installment marker, e.g. 3/10 means the 3rd of 10 installments. */
@Serializable
data class Installment(val current: Int, val total: Int) {
    init {
        require(total in 2..99) { "Installment total must be between 2 and 99" }
        require(current in 1..total) { "Installment current must be between 1 and total" }
    }

    val remaining: Int get() = total - current

    override fun toString() = "$current/$total"
}

@Serializable
enum class TransactionKind { PURCHASE, PAYMENT_OR_CREDIT }

/** All money values are integer cents (BRL) to avoid floating point errors. */
@Serializable
data class Transaction(
    val id: String,
    @Serializable(with = LocalDateSerializer::class) val date: LocalDate,
    val description: String,
    val amountCents: Long,
    val installment: Installment? = null,
    val lowConfidence: Boolean = false,
    val lowConfidenceReason: String? = null,
    val editedByUser: Boolean = false,
) {
    val kind: TransactionKind
        get() = if (amountCents < 0) TransactionKind.PAYMENT_OR_CREDIT else TransactionKind.PURCHASE
}

@Serializable
data class Statement(
    val id: String,
    val issuer: String,
    val cardLast4: String?,
    @Serializable(with = LocalDateSerializer::class) val dueDate: LocalDate,
    val dueDateInferred: Boolean,
    val printedTotalCents: Long?,
    val transactions: List<Transaction>,
    val fingerprint: String,
) {
    /** Cards are identified by issuer and last four digits only (never the full number). */
    val cardId: String get() = "$issuer-${cardLast4 ?: "????"}"

    /** The billing month this statement is paid in. */
    val referenceMonth: YearMonth get() = YearMonth.from(dueDate)

    val extractedTotalCents: Long get() = transactions.sumOf { it.amountCents }
}
