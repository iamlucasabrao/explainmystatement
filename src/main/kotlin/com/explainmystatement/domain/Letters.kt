package com.explainmystatement.domain

import com.explainmystatement.parsing.StatementParser
import kotlinx.serialization.Serializable
import java.time.format.DateTimeFormatter

@Serializable
enum class LetterKind { CANCEL, DISPUTE }

@Serializable
data class Letter(val kind: LetterKind, val subject: String, val body: String, val guidance: String)

/** Copy-ready cancellation / dispute texts. Never invents merchant contact channels. */
object LetterGenerator {
    private val DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy")

    fun generate(kind: LetterKind, statement: Statement, tx: Transaction): Letter {
        val amount = StatementParser.formatBrl(tx.amountCents)
        val date = tx.date.format(DATE)
        val card = "cartão ${statement.issuer} final ${statement.cardLast4 ?: "____"}"
        val merchant = DescriptorDecoder.decode(tx.description).merchant
        val merchantLine = if (merchant != null) " (provavelmente $merchant)" else ""
        val guidance = "Envie pelo canal oficial do emissor do cartão (app, chat ou SAC) ou pelo canal oficial do comerciante. " +
            "Guarde o número de protocolo. Este texto é um modelo e não substitui orientação jurídica."

        return when (kind) {
            LetterKind.CANCEL -> Letter(
                kind = kind,
                subject = "Pedido de cancelamento de cobrança recorrente",
                body = """
                    |Olá,
                    |
                    |Solicito o cancelamento imediato do serviço/assinatura cobrado no meu $card com o descritor "${tx.description}"$merchantLine, no valor de $amount, lançado em $date.
                    |
                    |Peço que nenhuma nova cobrança seja feita a partir desta data e que me enviem a confirmação do cancelamento com número de protocolo.
                    |
                    |Obrigado(a).
                """.trimMargin(),
                guidance = guidance,
            )
            LetterKind.DISPUTE -> Letter(
                kind = kind,
                subject = "Contestação de cobrança não reconhecida",
                body = """
                    |Olá,
                    |
                    |Não reconheço a cobrança abaixo no meu $card e solicito a contestação e o estorno do valor:
                    |
                    |- Descritor: ${tx.description}$merchantLine
                    |- Data do lançamento: $date
                    |- Valor: $amount
                    |- Fatura com vencimento em ${statement.dueDate.format(DATE)}
                    |
                    |Peço que a cobrança seja analisada, que o valor seja estornado caso não seja comprovada a minha autorização e que me informem o número de protocolo.
                    |
                    |Obrigado(a).
                """.trimMargin(),
                guidance = guidance,
            )
        }
    }
}

@Serializable
data class Alert(val title: String, val message: String, val amountCents: Long? = null, val month: String? = null)

@Serializable
data class AlertsReport(val alerts: List<Alert>, val disclaimer: String)

/** Informative revolving-credit risk alerts. No offers and no credit product recommendations. */
object RevolvingAlerts {
    const val DISCLAIMER = "Informação educativa sobre a sua fatura. Não é consultoria financeira nem oferta de crédito."

    private val INTEREST = Regex("""(?i)\b(juros|rotativo|encargos|multa|mora)\b""")
    private val PARTIAL_PAYMENT = Regex("""(?i)pagamento\s+(parcial|m[ií]nimo)|saldo\s+financiado|financiamento\s+(da|de)\s+fatura""")

    fun evaluate(statements: List<Statement>, forecast: ForecastReport, monthlyBudgetCents: Long?): AlertsReport {
        val alerts = mutableListOf<Alert>()
        val latestPerCard = statements.groupBy { it.cardId }.mapValues { (_, l) -> l.maxBy { it.dueDate } }
        for (statement in latestPerCard.values) {
            val interest = statement.transactions.filter { it.amountCents > 0 && INTEREST.containsMatchIn(it.description) }
            val partial = statement.transactions.any { PARTIAL_PAYMENT.containsMatchIn(it.description) }
            if (interest.isNotEmpty() || partial) {
                val total = interest.sumOf { it.amountCents }
                alerts += Alert(
                    title = "Juros de rotativo ou atraso na fatura ${statement.issuer} final ${statement.cardLast4 ?: "????"}",
                    message = "Esta fatura tem ${StatementParser.formatBrl(total)} em juros, multa ou encargos. " +
                        "Isso costuma acontecer quando a fatura anterior não foi paga integralmente. " +
                        "O rotativo do cartão está entre as formas de crédito mais caras.",
                    amountCents = total,
                )
            }
        }
        if (monthlyBudgetCents != null) {
            forecast.months.filter { it.overBudget }.forEach {
                alerts += Alert(
                    title = "Previsão acima do seu limite em ${it.month}",
                    message = "As parcelas já assumidas somam ${StatementParser.formatBrl(it.totalCents)}, acima do valor " +
                        "de ${StatementParser.formatBrl(monthlyBudgetCents)} que você informou para pagar faturas por mês.",
                    amountCents = it.totalCents,
                    month = it.month.toString(),
                )
            }
        }
        return AlertsReport(alerts, DISCLAIMER)
    }
}
