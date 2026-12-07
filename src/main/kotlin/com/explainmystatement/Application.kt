package com.explainmystatement

import com.explainmystatement.api.ErrorBody
import com.explainmystatement.api.apiRoutes
import com.explainmystatement.session.SessionStore
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.http.content.staticResources
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.forwardedheaders.XForwardedHeaders
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.sessions.Sessions
import io.ktor.server.sessions.cookie
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import java.time.Clock

@Serializable
data class UserSession(val id: String)

class ApiException(val status: HttpStatusCode, val code: String, override val message: String) : RuntimeException(message)

data class AppConfig(
    val clock: Clock = Clock.systemDefaultZone(),
    val store: SessionStore = SessionStore(),
    val maxUploadBytes: Long = 10L * 1024 * 1024,
    val consentVersion: String = "2026-12-06",
    val secureCookies: Boolean = System.getenv("SECURE_COOKIES") == "true",
)

fun main() {
    val port = System.getenv("PORT")?.toIntOrNull() ?: 8080
    val host = System.getenv("HOST")?.takeIf { it.isNotBlank() } ?: "127.0.0.1"
    embeddedServer(Netty, host = host, port = port) { module() }.start(wait = true)
}

fun Application.module(config: AppConfig = AppConfig()) {
    val log = LoggerFactory.getLogger("explainmystatement")

    // PaaS platforms terminate TLS at a proxy and forward plain HTTP to the container. Ktor only emits a
    // Secure cookie when it believes the request is HTTPS, so honor X-Forwarded-Proto/Host from the proxy.
    install(XForwardedHeaders)

    install(ContentNegotiation) {
        json(Json { ignoreUnknownKeys = true; encodeDefaults = true })
    }
    install(Sessions) {
        cookie<UserSession>("ems_session") {
            cookie.path = "/"
            cookie.httpOnly = true
            cookie.secure = config.secureCookies
            cookie.extensions["SameSite"] = "Lax"
        }
    }
    install(StatusPages) {
        exception<ApiException> { call, e -> call.respond(e.status, ErrorBody(e.code, e.message)) }
        exception<IllegalArgumentException> { call, e ->
            call.respond(HttpStatusCode.BadRequest, ErrorBody("INVALID_INPUT", e.message ?: "Dados inválidos."))
        }
        exception<BadRequestException> { call, _ ->
            call.respond(HttpStatusCode.BadRequest, ErrorBody("INVALID_INPUT", "Requisição inválida."))
        }
        exception<java.io.IOException> { call, e ->
            // Ktor raises an IOException from the multipart parser when the body exceeds formFieldLimit.
            val tooLarge = generateSequence<Throwable>(e) { it.cause }.any { it.message?.contains("formFieldLimit") == true }
            if (tooLarge) {
                call.respond(HttpStatusCode.PayloadTooLarge, ErrorBody("TOO_LARGE", "O arquivo passa do limite de 10 MB."))
            } else {
                log.warn("Upload read failed: {}", e.javaClass.name)
                call.respond(HttpStatusCode.BadRequest, ErrorBody("UPLOAD_FAILED", "Não foi possível receber o arquivo. Tente novamente."))
            }
        }
        exception<Throwable> { call, e ->
            // Only the exception type is logged: messages could echo user content.
            log.error("Unhandled error: {}", e.javaClass.name)
            call.respond(HttpStatusCode.InternalServerError, ErrorBody("INTERNAL", "Erro inesperado. Tente novamente."))
        }
    }

    routing {
        // Liveness probe for the platform: no session, no cookie.
        get("/health") { call.respondText("""{"status":"ok"}""", ContentType.Application.Json) }
        apiRoutes(config)
        staticResources("/", "static")
    }
}
