package com.explainmystatement.api

import com.explainmystatement.ApiException
import com.explainmystatement.AppConfig
import com.explainmystatement.UserSession
import com.explainmystatement.domain.ChargeCategory
import com.explainmystatement.domain.ChargeDetector
import com.explainmystatement.domain.DescriptorDecoder
import com.explainmystatement.domain.ForecastService
import com.explainmystatement.domain.Installment
import com.explainmystatement.domain.LetterGenerator
import com.explainmystatement.domain.RevolvingAlerts
import com.explainmystatement.domain.SimulationRequest
import com.explainmystatement.parsing.InvalidPdfException
import com.explainmystatement.parsing.PasswordRequiredException
import com.explainmystatement.parsing.PdfTextExtractor
import com.explainmystatement.parsing.StatementParser
import com.explainmystatement.parsing.UnsupportedStatementException
import com.explainmystatement.session.Consent
import com.explainmystatement.session.SessionData
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.PartData
import io.ktor.http.content.forEachPart
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.contentLength
import io.ktor.server.request.receive
import io.ktor.server.request.receiveMultipart
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.server.sessions.clear
import io.ktor.server.sessions.get
import io.ktor.server.sessions.sessions
import io.ktor.server.sessions.set
import io.ktor.utils.io.readRemaining
import kotlinx.io.readByteArray

fun Route.apiRoutes(config: AppConfig) {
    val store = config.store
    val parser = StatementParser(config.clock)
    val forecastService = ForecastService(config.clock)

    /** Returns the caller's session, creating an anonymous one (and its cookie) when needed. */
    fun ApplicationCall.sessionData(): SessionData {
        sessions.get<UserSession>()?.let { s -> store.get(s.id)?.let { return it } }
        val id = store.create()
        sessions.set(UserSession(id))
        return store.get(id)!!
    }

    fun ApplicationCall.budgetParam(): Long? =
        request.queryParameters["monthlyBudgetCents"]?.toLongOrNull()?.takeIf { it > 0 }

    route("/api") {
        get("/session") {
            val data = call.sessionData()
            call.respond(
                SessionInfo(
                    consentVersion = data.consent?.version,
                    currentConsentVersion = config.consentVersion,
                    statementCount = synchronized(data) { data.statements.size },
                    idleTimeoutMinutes = store.idleTimeout.toMinutes(),
                ),
            )
        }

        post("/consent") {
            val data = call.sessionData()
            val body = call.receive<ConsentRequest>()
            if (!body.accepted || body.version != config.consentVersion) {
                throw ApiException(HttpStatusCode.BadRequest, "CONSENT_INVALID", "Aceite a versão atual do termo de privacidade.")
            }
            synchronized(data) { data.consent = Consent(body.version, config.clock.instant()) }
            call.respond(HttpStatusCode.NoContent)
        }

        post("/statements") {
            val data = call.sessionData()
            if (data.consent?.version != config.consentVersion) {
                throw ApiException(HttpStatusCode.Forbidden, "CONSENT_REQUIRED", "Aceite o termo de privacidade antes de enviar uma fatura.")
            }
            var bytes: ByteArray? = null
            var password: String? = null
            val tooLargeError = ApiException(HttpStatusCode.PayloadTooLarge, "TOO_LARGE", "O arquivo passa do limite de 10 MB.")
            // Reject early when the declared body is clearly above the limit (64 KB slack for multipart headers).
            val declared = call.request.contentLength()
            if (declared != null && declared > config.maxUploadBytes + 64 * 1024) throw tooLargeError
            var tooLarge = false
            // A part above formFieldLimit makes Ktor raise an IOException; StatusPages maps it to 413 TOO_LARGE.
            call.receiveMultipart(formFieldLimit = config.maxUploadBytes + 1).forEachPart { part ->
                try {
                    when (part) {
                        is PartData.FileItem -> if (part.name == "file") {
                            val content = part.provider().readRemaining(config.maxUploadBytes + 1).readByteArray()
                            if (content.size > config.maxUploadBytes) tooLarge = true else bytes = content
                        }
                        is PartData.FormItem -> if (part.name == "password") password = part.value.takeIf { it.isNotEmpty() }
                        else -> Unit
                    }
                } finally {
                    part.dispose()
                }
            }
            if (tooLarge) throw tooLargeError
            val pdf = bytes ?: throw ApiException(HttpStatusCode.BadRequest, "FILE_MISSING", "Envie o PDF da fatura no campo \"file\".")

            // The PDF only exists in this local variable; it is never persisted and is released after parsing.
            val result = try {
                parser.parse(PdfTextExtractor.extract(pdf, password))
            } catch (e: PasswordRequiredException) {
                throw ApiException(
                    HttpStatusCode.UnprocessableEntity,
                    if (e.wrongPassword) "PASSWORD_INVALID" else "PASSWORD_REQUIRED",
                    if (e.wrongPassword) "Senha incorreta. Tente novamente." else "Este PDF tem senha. Informe a senha para abrir (ela não é armazenada).",
                )
            } catch (e: InvalidPdfException) {
                throw ApiException(HttpStatusCode.UnprocessableEntity, "INVALID_PDF", "Não foi possível ler este arquivo como PDF de fatura.")
            } catch (e: UnsupportedStatementException) {
                val issuer = e.detectedIssuer?.let { " ($it)" } ?: ""
                throw ApiException(
                    HttpStatusCode.UnprocessableEntity,
                    "UNSUPPORTED_STATEMENT",
                    "Não conseguimos ler os lançamentos desta fatura$issuer. Você pode registrar o emissor como pedido.",
                )
            }

            val statement = result.statement
            synchronized(data) {
                if (data.statements.any { it.fingerprint == statement.fingerprint }) {
                    throw ApiException(HttpStatusCode.Conflict, "DUPLICATE", "Esta fatura já foi enviada e não será contada duas vezes.")
                }
                data.statements += statement
            }
            call.respond(HttpStatusCode.Created, UploadResponse(StatementView.of(statement), result.warnings))
        }

        get("/statements") {
            val data = call.sessionData()
            val list = synchronized(data) { data.statements.toList() }
            call.respond(list.sortedByDescending { it.dueDate }.map(StatementView::of))
        }

        get("/statements/{id}") {
            val data = call.sessionData()
            val statement = synchronized(data) { data.statements.firstOrNull { it.id == call.parameters["id"] } }
                ?: throw ApiException(HttpStatusCode.NotFound, "NOT_FOUND", "Fatura não encontrada.")
            call.respond(StatementView.of(statement))
        }

        delete("/statements/{id}") {
            val data = call.sessionData()
            val removed = synchronized(data) { data.statements.removeIf { it.id == call.parameters["id"] } }
            if (!removed) throw ApiException(HttpStatusCode.NotFound, "NOT_FOUND", "Fatura não encontrada.")
            call.respond(HttpStatusCode.NoContent)
        }

        patch("/statements/{id}/transactions/{txId}") {
            val data = call.sessionData()
            val body = call.receive<EditTransactionRequest>()
            val updated = synchronized(data) {
                val index = data.statements.indexOfFirst { it.id == call.parameters["id"] }
                if (index < 0) throw ApiException(HttpStatusCode.NotFound, "NOT_FOUND", "Fatura não encontrada.")
                val statement = data.statements[index]
                val tx = statement.transactions.firstOrNull { it.id == call.parameters["txId"] }
                    ?: throw ApiException(HttpStatusCode.NotFound, "NOT_FOUND", "Lançamento não encontrado.")
                val installment = when {
                    body.removeInstallment -> null
                    body.installmentCurrent != null && body.installmentTotal != null ->
                        Installment(body.installmentCurrent, body.installmentTotal)
                    body.installmentCurrent != null || body.installmentTotal != null ->
                        throw IllegalArgumentException("Informe a parcela atual e o total de parcelas.")
                    else -> tx.installment
                }
                val description = body.description?.let { StatementParser.sanitize(it) }?.takeIf { it.isNotBlank() } ?: tx.description
                val newTx = tx.copy(
                    description = description,
                    amountCents = body.amountCents ?: tx.amountCents,
                    installment = installment,
                    lowConfidence = false,
                    lowConfidenceReason = null,
                    editedByUser = true,
                )
                val newStatement = statement.copy(transactions = statement.transactions.map { if (it.id == tx.id) newTx else it })
                data.statements[index] = newStatement
                newStatement
            }
            call.respond(StatementView.of(updated))
        }

        get("/charges") {
            val data = call.sessionData()
            val (statements, ignored) = synchronized(data) { data.statements.toList() to data.ignoredChargeKeys.toSet() }
            call.respond(ChargeDetector.detect(statements, ignored))
        }

        post("/charges/ignore") {
            val data = call.sessionData()
            val body = call.receive<IgnoreChargeRequest>()
            require(body.key.isNotBlank() && body.key.length <= 300) { "Chave inválida." }
            synchronized(data) { data.ignoredChargeKeys += body.key }
            call.respond(HttpStatusCode.NoContent)
        }

        get("/forecast") {
            val data = call.sessionData()
            val months = call.request.queryParameters["months"]?.toIntOrNull()?.coerceIn(1, 24) ?: 12
            val includeRecurring = call.request.queryParameters["includeRecurring"] == "true"
            val statements = synchronized(data) { data.statements.toList() }
            call.respond(forecastService.forecast(statements, months, includeRecurring, call.budgetParam()))
        }

        post("/simulate") {
            val data = call.sessionData()
            val body = call.receive<SimulationRequest>()
            val statements = synchronized(data) { data.statements.toList() }
            call.respond(forecastService.simulate(statements, body))
        }

        post("/letters") {
            val data = call.sessionData()
            val body = call.receive<LetterRequest>()
            val statement = synchronized(data) { data.statements.firstOrNull { it.id == body.statementId } }
                ?: throw ApiException(HttpStatusCode.NotFound, "NOT_FOUND", "Fatura não encontrada.")
            val tx = statement.transactions.firstOrNull { it.id == body.transactionId }
                ?: throw ApiException(HttpStatusCode.NotFound, "NOT_FOUND", "Lançamento não encontrado.")
            call.respond(LetterGenerator.generate(body.kind, statement, tx))
        }

        get("/alerts") {
            val data = call.sessionData()
            val statements = synchronized(data) { data.statements.toList() }
            val budget = call.budgetParam()
            val forecast = forecastService.forecast(statements, 12, false, budget)
            call.respond(RevolvingAlerts.evaluate(statements, forecast, budget))
        }

        get("/history") {
            val data = call.sessionData()
            val statements = synchronized(data) { data.statements.toList() }.sortedBy { it.dueDate }
            val entries = statements.map {
                HistoryEntry(
                    statementId = it.id,
                    cardId = it.cardId,
                    referenceMonth = it.referenceMonth,
                    totalCents = it.printedTotalCents ?: it.extractedTotalCents,
                    purchasesCents = it.transactions.filter { t -> t.amountCents > 0 }.sumOf { t -> t.amountCents },
                    transactionCount = it.transactions.size,
                )
            }
            val recurring = statements.flatMap { s ->
                s.transactions
                    .filter { it.amountCents > 0 && it.installment == null && ChargeDetector.categorize(it.description) == ChargeCategory.SUBSCRIPTION }
                    .map { Triple(DescriptorDecoder.merchantKey(it.description) to s.cardId, s.referenceMonth, it.amountCents) }
            }.groupBy { it.first }.map { (key, points) ->
                RecurringSeries(
                    merchant = key.first,
                    cardId = key.second,
                    points = points.groupBy { it.second }.map { (month, p) -> RecurringPoint(month, p.sumOf { it.third }) }.sortedBy { it.month },
                )
            }.sortedBy { it.merchant }
            call.respond(HistoryReport(entries, recurring))
        }

        post("/issuer-requests") {
            val body = call.receive<IssuerRequest>()
            require(body.issuer.isNotBlank()) { "Informe o nome do emissor." }
            val count = store.requestIssuer(body.issuer)
            call.respond(IssuerRequestResponse(body.issuer.trim(), count))
        }

        /** Deletes every piece of derived data for this session immediately. */
        delete("/data") {
            call.sessions.get<UserSession>()?.let { store.delete(it.id) }
            call.sessions.clear<UserSession>()
            call.respond(HttpStatusCode.NoContent)
        }
    }
}
