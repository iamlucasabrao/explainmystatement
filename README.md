# explainmystatement (Predictive Financial Assistant)

MVP of a web app for the Brazilian market. The user uploads a credit card statement PDF ("fatura") and
the app explains every charge, points out charges they may not have noticed, and shows how much of the
coming bills is already committed through installments. No bank connection is involved and the PDF is
never stored.

The user interface is intentionally in Brazilian Portuguese. Code, tests and documentation are in English.
Product requirements: [docs/requisitos-mvp.md](docs/requisitos-mvp.md) (pt-BR). Market research:
[docs/research/analise-mercado.md](docs/research/analise-mercado.md) (pt-BR).

## Features

- **Upload and extraction**: PDF upload (up to 10 MB, 30 pages), password-protected PDFs supported (the
  password is used once and not stored). Extracts date, description, amount, installment `x/y`, printed
  total, due date, issuer and the card's last four digits.
- **Review and correction**: low-confidence lines are flagged; the user can edit description, amount and
  installment. Forecast and detections are recomputed from the edited data.
- **Descriptor decoding**: rule-based explanation of obscure descriptors (`IFD*`, `MP *`, `EBN*`,
  `NETFLIX.COM`, ...) with a confidence level; unknown descriptors are reported as "Não identificado".
- **Possible hidden charges**: subscriptions, annual fee, fees, insurance, IOF, interest, and price increases
  (only with 2+ statements of the same card), each with a reason and a R$/month value. Items can be ignored
  ("Reconheço, ignorar").
- **Forecast**: remaining installments projected month by month, per card and summed across cards
  (1 to 24 months, default 12). Optional estimate of recurring subscriptions, optional monthly budget.
  Stale cards are flagged.
- **Installment purchase simulator**: monthly impact with and without a new purchase, interest-free or with
  a monthly rate (Price table).
- **Cancel / dispute letters**: copy-ready pt-BR texts; no merchant contact channel is ever invented.
- **Revolving-credit alerts**: informative alerts for interest/fees in the latest statement and for forecast
  months above the user's budget, always with a "not financial advice" disclaimer.
- **History**: totals per statement and the evolution of subscriptions across uploads in the session.
- **Duplicate detection**: the same statement uploaded twice in a session is rejected.
- **Consent and deletion**: versioned consent before the first upload; one call deletes all session data.
- **Issuer request**: when a statement cannot be read, the user can register the issuer as a request
  (counted in memory).

## Privacy model

- The PDF is processed in memory only: it is never written to disk, cache or logs, and the reference is
  dropped right after text extraction, on success or failure.
- CPF and full card numbers are masked in descriptions; only the issuer and the last four digits identify
  a card. Header data such as the cardholder name is not kept (only transaction lines are stored).
- No accounts: derived data (transactions, consent record, ignored items) lives in server memory tied to an
  anonymous `ems_session` cookie and expires after 2 hours without activity. Nothing is persisted, and a
  server restart discards everything.
- `DELETE /api/data` deletes the session's data immediately and clears the cookie.
- Logs record only exception types, never statement content. No data is sent to AI providers or third parties.

## Quick start

Requirements: JDK 21 (the Gradle toolchain targets Java 21). The Gradle wrapper (9.5.1) is included.

```bash
./gradlew run        # starts the server on http://localhost:8080
./gradlew test       # runs the test suite
```

On Windows use `gradlew.bat run` and `gradlew.bat test`.

Open http://localhost:8080, accept the privacy terms and upload a statement PDF.

Stack: Kotlin 2.4.21, Ktor 3.6.2 (Netty), kotlinx.serialization, Apache PDFBox 3.0.5, Logback; vanilla
HTML/CSS/JS frontend served as static resources.

## Configuration

| Environment variable | Default | Effect |
|---|---|---|
| `HOST` | `127.0.0.1` | Bind address. The default makes the app reachable only from this machine. Use `0.0.0.0` to accept connections from other hosts (the Docker image does this). |
| `PORT` | `8080` | HTTP port. |
| `SECURE_COOKIES` | unset (`false`) | Set to `true` to mark the session cookie `Secure`. Use it whenever the app is served over HTTPS (e.g. behind a TLS-terminating proxy). |

Other limits are set in code (`AppConfig` in `Application.kt`): 10 MB upload limit, consent version
`2026-12-06`. The 2-hour idle timeout is the `SessionStore` default.

## Project layout

```
build.gradle.kts, settings.gradle.kts, gradlew, gradlew.bat, gradle/
src/main/kotlin/com/explainmystatement/
  Application.kt            entry point, AppConfig, plugins (JSON, sessions, error mapping), routing
  api/Routes.kt             all /api endpoints
  api/Dto.kt                request/response DTOs and views
  domain/Models.kt          Statement, Transaction, Installment (money in integer cents)
  domain/DescriptorDecoder.kt   descriptor explanations and merchant keys
  domain/ChargeDetector.kt  possible hidden charges and price increases
  domain/Forecast.kt        forecast and purchase simulator
  domain/Letters.kt         cancel/dispute letters and revolving-credit alerts
  parsing/PdfTextExtractor.kt   in-memory PDF to text (PDFBox)
  parsing/StatementParser.kt    heuristic statement parser
  session/SessionStore.kt   in-memory anonymous sessions
src/main/resources/static/  index.html, app.js, styles.css (pt-BR UI)
src/main/resources/logback.xml
src/test/kotlin/...         unit and API tests (synthetic PDFs generated with PDFBox)
docs/
```

## Deployment

The app ships as a Docker image (works on Render, Fly.io, Railway, Cloud Run, etc.).

```
docker build -t explainmystatement .
docker run --rm -p 8080:8080 explainmystatement
```

Environment variables:

- `HOST` (default `127.0.0.1`, i.e. only this machine; the Docker image sets `0.0.0.0` so the container port can be
  published): bind address.
- `PORT` (default `8080`): HTTP port; most platforms inject it automatically.
- `SECURE_COOKIES` (`true` in the image): marks the session cookie `Secure`. Requires HTTPS at the platform edge;
  `X-Forwarded-Proto` from the proxy is honored. Set to `false` only for plain-HTTP local runs.
- `JAVA_OPTS` (image default `-XX:MaxRAMPercentage=75`): extra JVM flags.

Health check: `GET /health` returns `200 {"status":"ok"}`, with no session and no cookie.

**Single instance only.** Sessions live in process memory. A restart, redeploy or scale-to-zero drops all
sessions, and running more than one instance breaks them (requests land on an instance that does not know the
session). Run exactly one instance and disable autoscaling and scale-to-zero.

## Documentation

- [docs/architecture.md](docs/architecture.md): components, upload flow, data model, parsing heuristics,
  forecast/simulator and charge rules, privacy decisions, user story coverage.
- [docs/api.md](docs/api.md): HTTP API reference with request/response shapes and error codes.

## Known limitations / not yet implemented

- **The parser is heuristic and has not been validated against real issuer PDFs.** The parsing pilot
  (requirements section 7) is pending; all tests use synthetic PDFs. The issuers listed in the UI (Nubank,
  Itaú, Bradesco, Santander, C6, Inter) are only detected by name, not verified layouts.
- Not implemented: email reminders (US-10), share image (US-12), email notification for issuer requests
  (US-13 is partial), accounts/login and account deletion, persistence beyond the in-memory session,
  print/photo upload and OCR, "reconheço / não reconheço" marking on decoded descriptors.
- No rate limiting, no malicious-PDF scanning beyond the `%PDF-` header check, page and size limits.
- Single-instance only: sessions and issuer request counts are in process memory.
- Legal review (LGPD, not being credit advice) is pending; consent and privacy texts are product drafts.
