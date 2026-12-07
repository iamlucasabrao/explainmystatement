package com.explainmystatement.domain

import kotlinx.serialization.Serializable

@Serializable
enum class Confidence { HIGH, MEDIUM, NONE }

@Serializable
data class DecodedDescriptor(
    val merchant: String?,
    val explanation: String,
    val confidence: Confidence,
)

/**
 * Translates obscure card descriptors into plain Portuguese. When nothing matches it says
 * "Não identificado" instead of guessing.
 */
object DescriptorDecoder {
    private data class Rule(val pattern: Regex, val merchant: String?, val explanation: String, val confidence: Confidence)

    private fun rule(pattern: String, merchant: String?, explanation: String, confidence: Confidence = Confidence.HIGH) =
        Rule(Regex(pattern, RegexOption.IGNORE_CASE), merchant, explanation, confidence)

    private val RULES = listOf(
        // Fees and charges from the card issuer itself.
        rule("""\banuidade\b""", "Emissor do cartão", "Anuidade cobrada pelo emissor do cartão."),
        rule("""\biof\b""", "Receita Federal (via emissor)", "Imposto sobre compras internacionais ou crédito (IOF)."),
        rule("""\b(juros|encargos|rotativo|multa|mora)\b""", "Emissor do cartão", "Juros ou encargos por atraso, pagamento parcial ou rotativo."),
        rule("""\b(seguro|prote[cç][aã]o|perda e roubo)\b""", "Seguradora (via emissor)", "Seguro ou proteção cobrado junto com a fatura."),
        rule("""\b(tarifa|taxa)\b""", "Emissor do cartão", "Tarifa cobrada pelo emissor (ex.: saque, avaliação emergencial, segunda via)."),
        rule("""\b(pagamento|pagto|estorno|cr[eé]dito)\b""", null, "Pagamento ou crédito lançado na fatura (reduz o total)."),
        // Well-known subscriptions.
        rule("""netflix""", "Netflix", "Assinatura de streaming de vídeo Netflix."),
        rule("""spotify""", "Spotify", "Assinatura de streaming de música Spotify."),
        rule("""amazon\s?prime|prime\s?video|amznprime""", "Amazon Prime", "Assinatura Amazon Prime (frete e streaming)."),
        rule("""disney""", "Disney+", "Assinatura de streaming Disney+."),
        rule("""hbo|\bmax\.com""", "Max (HBO)", "Assinatura de streaming Max."),
        rule("""globoplay""", "Globoplay", "Assinatura de streaming Globoplay."),
        rule("""youtube|google\s?\*?\s?youtube""", "YouTube Premium", "Assinatura do YouTube (Premium ou Music)."),
        rule("""apple\.com|itunes|apple\s?bill""", "Apple", "Compra ou assinatura na Apple (App Store, iCloud, Apple Music etc.)."),
        rule("""google\s?\*|google\s?play|google\s?one""", "Google", "Compra ou assinatura no Google (Play Store, Google One etc.)."),
        rule("""microsoft|xbox|msft""", "Microsoft", "Compra ou assinatura Microsoft (Xbox, Microsoft 365 etc.)."),
        rule("""openai|chatgpt""", "OpenAI", "Assinatura de serviço de IA (ChatGPT)."),
        rule("""smart\s?fit|bluefit|gympass|wellhub""", "Academia / bem-estar", "Mensalidade de academia ou plataforma de bem-estar."),
        // Marketplaces, apps and payment processors.
        rule("""^ifd\*|ifood""", "iFood", "Pedido no iFood (o nome do restaurante pode aparecer após o asterisco)."),
        rule("""^uber|uber\s?\*""", "Uber", "Corrida ou pedido no Uber / Uber Eats."),
        rule("""^99\s?\*|99\s?app|99\s?pop""", "99", "Corrida no aplicativo 99."),
        rule("""^mp\s?\*|mercado\s?pago|mercadolivre|mercado\s?livre""", "Mercado Pago / Mercado Livre", "Compra paga pelo Mercado Pago; o vendedor aparece após o asterisco.", Confidence.MEDIUM),
        rule("""^pag\s?\*|pagseguro""", "PagSeguro (PagBank)", "Compra em maquininha ou link PagSeguro; o vendedor aparece após o asterisco.", Confidence.MEDIUM),
        rule("""^paypal\s?\*|paypal""", "PayPal", "Pagamento via PayPal; o vendedor aparece após o asterisco.", Confidence.MEDIUM),
        rule("""^ebn\s?\*|ebanx""", "EBANX", "Compra internacional processada pela EBANX (ex.: lojas e apps estrangeiros).", Confidence.MEDIUM),
        rule("""^dl\s?\*|dlocal""", "dLocal", "Compra internacional processada pela dLocal (ex.: apps e jogos estrangeiros).", Confidence.MEDIUM),
        rule("""^pg\s?\*|^pagar\.?me""", "Pagar.me", "Pagamento online processado pela Pagar.me.", Confidence.MEDIUM),
        rule("""^sumup\s?\*""", "SumUp", "Compra em maquininha SumUp; o vendedor aparece após o asterisco.", Confidence.MEDIUM),
        rule("""^stone\s?\*|^ton\s?\*""", "Stone / Ton", "Compra em maquininha Stone ou Ton.", Confidence.MEDIUM),
        rule("""shopee""", "Shopee", "Compra no marketplace Shopee."),
        rule("""aliexpress|alibaba""", "AliExpress", "Compra no AliExpress."),
        rule("""amazon|amzn""", "Amazon", "Compra na Amazon."),
        rule("""magalu|magazine\s?luiza""", "Magazine Luiza", "Compra no Magazine Luiza."),
        rule("""rappi""", "Rappi", "Pedido no aplicativo Rappi."),
    )

    fun decode(description: String): DecodedDescriptor {
        val match = RULES.firstOrNull { it.pattern.containsMatchIn(description) }
            ?: return DecodedDescriptor(null, "Não identificado. Se não reconhecer esta cobrança, marque como \"não reconheço\".", Confidence.NONE)
        return DecodedDescriptor(match.merchant, match.explanation, match.confidence)
    }

    /** Normalized merchant key used to compare the same merchant across statements. */
    fun merchantKey(description: String): String {
        val decoded = decode(description)
        val isBrand = decoded.merchant != null && !decoded.merchant.contains("emissor", ignoreCase = true) &&
            !decoded.merchant.contains("via ", ignoreCase = true)
        if (decoded.confidence == Confidence.HIGH && isBrand) return decoded.merchant!!.lowercase()
        return description.lowercase()
            .replace(Regex("""\d+"""), "")
            .replace(Regex("""[^\p{L}* ]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }
}
