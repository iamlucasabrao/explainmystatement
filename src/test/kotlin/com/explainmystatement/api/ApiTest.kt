package com.explainmystatement.api

import com.explainmystatement.AppConfig
import com.explainmystatement.domain.AlertsReport
import com.explainmystatement.domain.ChargesReport
import com.explainmystatement.domain.ForecastReport
import com.explainmystatement.domain.Letter
import com.explainmystatement.domain.LetterKind
import com.explainmystatement.domain.SimulationRequest
import com.explainmystatement.domain.SimulationResult
import com.explainmystatement.module
import com.explainmystatement.support.Fixtures
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.client.request.delete
import io.ktor.client.request.forms.formData
import io.ktor.client.request.forms.submitFormWithBinaryData
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ApiTest {
    private val config = AppConfig(clock = Fixtures.clock, maxUploadBytes = 50_000)

    private fun ApplicationTestBuilder.setup(): HttpClient {
        application { module(config) }
        return createClient {
            install(HttpCookies)
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
    }

    @Test
    fun `health endpoint returns ok without a session cookie`() = testApplication {
        val client = setup()
        val res = client.get("/health")
        assertEquals(HttpStatusCode.OK, res.status)
        assertEquals("""{"status":"ok"}""", res.bodyAsText())
        assertEquals(null, res.headers[HttpHeaders.SetCookie])
    }

    private suspend fun HttpClient.consent() {
        val session = get("/api/session").body<SessionInfo>()
        val res = post("/api/consent") {
            contentType(ContentType.Application.Json)
            setBody(ConsentRequest(session.currentConsentVersion, true))
        }
        assertEquals(HttpStatusCode.NoContent, res.status)
    }

    private suspend fun HttpClient.upload(bytes: ByteArray, password: String? = null): HttpResponse =
        submitFormWithBinaryData(
            url = "/api/statements",
            formData = formData {
                append("file", bytes, Headers.build {
                    append(HttpHeaders.ContentType, "application/pdf")
                    append(HttpHeaders.ContentDisposition, "filename=\"fatura.pdf\"")
                })
                if (password != null) append("password", password)
            },
        )

    private suspend fun HttpResponse.errorCode() = body<ErrorBody>().code

    @Test
    fun `serves the web app`() = testApplication {
        val client = setup()
        val res = client.get("/")
        assertEquals(HttpStatusCode.OK, res.status)
        assertTrue(res.bodyAsText().contains("explainmystatement"))
        assertEquals(HttpStatusCode.OK, client.get("/app.js").status)
    }

    @Test
    fun `upload requires consent first`() = testApplication {
        val client = setup()
        val res = client.upload(Fixtures.pdf(Fixtures.NUBANK_APRIL))
        assertEquals(HttpStatusCode.Forbidden, res.status)
        assertEquals("CONSENT_REQUIRED", res.errorCode())
    }

    @Test
    fun `consent must match the current version`() = testApplication {
        val client = setup()
        val res = client.post("/api/consent") {
            contentType(ContentType.Application.Json)
            setBody(ConsentRequest("old", true))
        }
        assertEquals(HttpStatusCode.BadRequest, res.status)
    }

    @Test
    fun `full flow - upload, review, edit, charges, forecast, simulate, letters, history`() = testApplication {
        val client = setup()
        client.consent()

        val uploaded = client.upload(Fixtures.pdf(Fixtures.NUBANK_APRIL))
        assertEquals(HttpStatusCode.Created, uploaded.status)
        val upload = uploaded.body<UploadResponse>()
        val statement = upload.statement
        assertEquals(9, statement.transactions.size)
        assertEquals(true, statement.totalsMatch)
        assertEquals("iFood", statement.transactions.single { it.description.startsWith("IFD*") }.decoded.merchant)

        // Forecast: fridge (250,00 x 7 remaining) + clothes (120,00 x 2 remaining).
        val forecast = client.get("/api/forecast?months=12").body<ForecastReport>()
        assertEquals(37_000L, forecast.months.first().totalCents)

        // US-02: editing an installment recalculates the forecast.
        val fridge = statement.transactions.single { it.description == "MAGALU GELADEIRA" }
        val edited = client.patch("/api/statements/${statement.id}/transactions/${fridge.id}") {
            contentType(ContentType.Application.Json)
            setBody(EditTransactionRequest(installmentCurrent = 9, installmentTotal = 10))
        }
        assertEquals(HttpStatusCode.OK, edited.status)
        val after = client.get("/api/forecast?months=12").body<ForecastReport>()
        assertEquals(37_000L, after.months[0].totalCents)
        assertEquals(12_000L, after.months[1].totalCents) // fridge ended in May, clothes still in June
        assertEquals(0L, after.months[2].totalCents)

        // Charges and ignoring an item.
        val charges = client.get("/api/charges").body<ChargesReport>()
        val netflix = charges.items.single { it.description == "NETFLIX.COM" }
        client.post("/api/charges/ignore") {
            contentType(ContentType.Application.Json)
            setBody(IgnoreChargeRequest(netflix.key))
        }
        val chargesAfter = client.get("/api/charges").body<ChargesReport>()
        assertEquals(charges.totalMonthlyCents - 3_990, chargesAfter.totalMonthlyCents)
        assertEquals(1, chargesAfter.ignoredCount)

        // Simulator.
        val sim = client.post("/api/simulate") {
            contentType(ContentType.Application.Json)
            setBody(SimulationRequest(amountCents = 60_000, installments = 6, cardId = statement.cardId))
        }.body<SimulationResult>()
        assertEquals(10_000L, sim.installmentCents)
        assertEquals(47_000L, sim.months.first().withPurchaseCents)

        // Letters.
        val letter = client.post("/api/letters") {
            contentType(ContentType.Application.Json)
            setBody(LetterRequest(statement.id, netflix.transactionId, LetterKind.CANCEL))
        }.body<Letter>()
        assertTrue(letter.body.contains("NETFLIX.COM"))

        // Alerts with a budget lower than May's forecast.
        val alerts = client.get("/api/alerts?monthlyBudgetCents=30000").body<AlertsReport>()
        assertEquals(listOf("2026-05"), alerts.alerts.mapNotNull { it.month })

        // History.
        val history = client.get("/api/history").body<HistoryReport>()
        assertEquals(1, history.statements.size)
        assertTrue(history.recurring.any { it.merchant == "netflix" })
    }

    @Test
    fun `the same statement is not counted twice`() = testApplication {
        val client = setup()
        client.consent()
        val pdf = Fixtures.pdf(Fixtures.NUBANK_APRIL)
        assertEquals(HttpStatusCode.Created, client.upload(pdf).status)
        val again = client.upload(pdf)
        assertEquals(HttpStatusCode.Conflict, again.status)
        assertEquals("DUPLICATE", again.errorCode())
        assertEquals(1, client.get("/api/statements").body<List<StatementView>>().size)
    }

    @Test
    fun `password protected PDFs ask for the password`() = testApplication {
        val client = setup()
        client.consent()
        val pdf = Fixtures.pdf(Fixtures.NUBANK_APRIL, userPassword = "1234")
        assertEquals("PASSWORD_REQUIRED", client.upload(pdf).errorCode())
        assertEquals("PASSWORD_INVALID", client.upload(pdf, "0000").errorCode())
        assertEquals(HttpStatusCode.Created, client.upload(pdf, "1234").status)
    }

    @Test
    fun `invalid, unsupported and oversized files get clear errors without partial results`() = testApplication {
        val client = setup()
        client.consent()
        assertEquals("INVALID_PDF", client.upload("not a pdf".toByteArray()).errorCode())
        assertEquals("UNSUPPORTED_STATEMENT", client.upload(Fixtures.pdf("Banco Qualquer\nSem lançamentos aqui")).errorCode())
        val big = "%PDF-1.7\n".toByteArray() + ByteArray(config.maxUploadBytes.toInt() + 1)
        assertEquals("TOO_LARGE", client.upload(big).errorCode())
        assertEquals(0, client.get("/api/statements").body<List<StatementView>>().size)
    }

    @Test
    fun `issuer requests are counted`() = testApplication {
        val client = setup()
        val res = client.post("/api/issuer-requests") {
            contentType(ContentType.Application.Json)
            setBody(IssuerRequest("Banco XPTO"))
        }.body<IssuerRequestResponse>()
        assertEquals(1, res.requests)
    }

    @Test
    fun `deleting data wipes the session`() = testApplication {
        val client = setup()
        client.consent()
        client.upload(Fixtures.pdf(Fixtures.NUBANK_APRIL))
        assertEquals(HttpStatusCode.NoContent, client.delete("/api/data").status)
        val session = client.get("/api/session").body<SessionInfo>()
        assertEquals(0, session.statementCount)
        assertEquals(null, session.consentVersion)
    }

    @Test
    fun `sessions are isolated from each other`() = testApplication {
        val alice = setup()
        val bob = createClient {
            install(HttpCookies)
            install(ContentNegotiation) { json() }
        }
        alice.consent()
        alice.upload(Fixtures.pdf(Fixtures.NUBANK_APRIL))
        assertEquals(0, bob.get("/api/statements").body<List<StatementView>>().size)
    }

    @Test
    fun `simulation errors are reported as bad requests`() = testApplication {
        val client = setup()
        val res = client.post("/api/simulate") {
            contentType(ContentType.Application.Json)
            setBody(SimulationRequest(amountCents = 1000, installments = 3, cardId = "none"))
        }
        assertEquals(HttpStatusCode.BadRequest, res.status)
        assertEquals("INVALID_INPUT", res.errorCode())
    }

    @Test
    fun `wrong content type is a client error, not a server error`() = testApplication {
        val client = setup()
        val res = client.post("/api/simulate") {
            contentType(ContentType.Text.Plain)
            setBody("amountCents=1000")
        }
        assertTrue(res.status.value in 400..499, "expected 4xx but was ${res.status}")
    }

    @Test
    fun `session reports the configured idle timeout`() = testApplication {
        val client = setup()
        assertEquals(120L, client.get("/api/session").body<SessionInfo>().idleTimeoutMinutes)
    }
}
