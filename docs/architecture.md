# Architecture

Status: MVP, version 0.1.0. This document describes the code as it is; requirements live in
[requisitos-mvp.md](requisitos-mvp.md) (pt-BR).

## 1. Overview

A single Kotlin/Ktor process serves both the JSON API (`/api/*`) and a static vanilla-JS frontend (`/`).
There is no database: all derived data lives in an in-memory, per-session store. The PDF never leaves the
request handler.

```mermaid
flowchart LR
    Browser["Browser<br/>static/index.html + app.js (pt-BR)"]
    subgraph Server["Ktor / Netty process"]
        Routes["api/Routes.kt<br/>/api endpoints"]
        Extract["parsing/PdfTextExtractor<br/>(PDFBox, in memory)"]
        Parser["parsing/StatementParser<br/>(heuristics)"]
        Domain["domain/<br/>DescriptorDecoder, ChargeDetector,<br/>ForecastService, LetterGenerator, RevolvingAlerts"]
        Store["session/SessionStore<br/>(ConcurrentHashMap, 2h idle)"]
        Static["staticResources('/', 'static')"]
    end
    Browser -- "JSON + multipart, cookie ems_session" --> Routes
    Browser -- "GET /" --> Static
    Routes --> Extract --> Parser
    Routes --> Domain
    Routes <--> Store
```

### Components

| Component | File | Responsibility |
|---|---|---|
| Bootstrap | `Application.kt` | `main` (reads `PORT`), `AppConfig` (clock, store, 10 MB limit, consent version, `SECURE_COOKIES`), plugins: ContentNegotiation (JSON, `ignoreUnknownKeys`, `encodeDefaults`), Sessions (cookie `ems_session`, `HttpOnly`, `SameSite=Lax`, `Path=/`), StatusPages (error mapping). |
| HTTP API | `api/Routes.kt`, `api/Dto.kt` | Endpoints, session lookup/creation, consent gate, upload handling, DTO views. See [api.md](api.md). |
| PDF extraction | `parsing/PdfTextExtractor.kt` | Checks `%PDF-` header, loads bytes with PDFBox (optional password), rejects > 30 pages, returns text sorted by position. |
| Parser | `parsing/StatementParser.kt` | Text to `Statement`: transactions, installments, due date, printed total, issuer, last 4, fingerprint, warnings. Also `sanitize`, `parseAmount`, `formatBrl`. |
| Descriptor decoder | `domain/DescriptorDecoder.kt` | Ordered regex rules to merchant + plain-language explanation + confidence; `merchantKey` for cross-statement matching. |
| Charge detector | `domain/ChargeDetector.kt` | Categorizes charges, builds the "possible charges" report, price increases. |
| Forecast / simulator | `domain/Forecast.kt` | `ForecastService`: card list, installment schedule, forecast, purchase simulation. |
| Letters / alerts | `domain/Letters.kt` | `LetterGenerator` (cancel/dispute texts), `RevolvingAlerts` (interest and budget alerts). |
| Session store | `session/SessionStore.kt` | Anonymous sessions in a `ConcurrentHashMap`, idle timeout (default 2 h), issuer request counters. |
| Frontend | `resources/static/` | Tabs: upload, transactions, charges (+alerts, letters), forecast, simulator, history, privacy (delete). |

## 2. Upload request flow

```mermaid
sequenceDiagram
    participant B as Browser
    participant R as Routes (POST /api/statements)
    participant S as SessionStore
    participant X as PdfTextExtractor
    participant P as StatementParser
    B->>R: multipart: file, password?
    R->>S: get/create session (cookie ems_session)
    R-->>B: 403 CONSENT_REQUIRED if consent missing or outdated
    R-->>B: 413 TOO_LARGE if Content-Length or part > 10 MB
    R->>X: extract(bytes, password)
    X-->>R: text (or INVALID_PDF / PASSWORD_REQUIRED / PASSWORD_INVALID)
    R->>P: parse(text)
    P-->>R: ParseResult(statement, warnings) (or UNSUPPORTED_STATEMENT)
    Note over R: PDF bytes only in a local variable, released here
    R->>S: synchronized: reject if fingerprint exists (409 DUPLICATE), else append
    R-->>B: 201 UploadResponse(statement view, warnings)
```

Every other endpoint reads the session's statement list (copied under `synchronized(data)`) and computes
its result on the fly. Nothing is cached, so edits (`PATCH`) and deletions are reflected immediately in
charges, forecast, alerts and history.

## 3. Data model

All money is `Long` integer cents (BRL). Dates are ISO strings (`LocalDate` as `2026-04-10`, `YearMonth`
as `2026-04`).

```mermaid
classDiagram
    class SessionData {
      lastSeen: Instant
      consent: Consent?
      statements: List~Statement~
      ignoredChargeKeys: Set~String~
    }
    class Consent { version: String; acceptedAt: Instant }
    class Statement {
      id, issuer, cardLast4?, dueDate, dueDateInferred
      printedTotalCents?, transactions, fingerprint
      cardId = issuer-last4 (derived)
      referenceMonth = YearMonth(dueDate) (derived)
      extractedTotalCents = sum(amountCents) (derived)
    }
    class Transaction {
      id, date, description, amountCents
      installment?, lowConfidence, lowConfidenceReason?, editedByUser
      kind = PURCHASE or PAYMENT_OR_CREDIT (amount < 0)
    }
    class Installment { current; total; remaining = total - current }
    SessionData --> Consent
    SessionData --> "*" Statement
    Statement --> "*" Transaction
    Transaction --> "0..1" Installment
```

- `cardId` is `"<issuer>-<last4>"`, or `"<issuer>-????"` when the last four digits were not found. The
  issuer is `"Desconhecido"` when not detected.
- `Installment` enforces `total` in 2..99 and `current` in 1..total.
- Payments and credits are negative amounts.

## 4. Parsing heuristics (`StatementParser`)

The parser is layout-agnostic and works on the text produced by PDFBox (`sortByPosition = true`). It has
only been exercised with synthetic PDFs.

1. **Normalization**: non-breaking spaces become spaces, lines are trimmed, blank lines dropped.
2. **Issuer**: first matching name pattern among Nubank, Itaú, Bradesco, Santander, C6, Inter;
   otherwise `"Desconhecido"`.
3. **Due date**: first line with `vencimento` followed by `DD/MM/YYYY` (or `YY`), or by
   `DD [de] <month name> [de] YYYY` (pt-BR three-letter month prefix). If none is found, today's date is
   used, `dueDateInferred = true` and a warning is added.
4. **Transaction line shape**: the whole line must match
   `DATE DESCRIPTION AMOUNT`, where DATE is `DD/MM`, `DD MMM` (`JAN`, `FEV`, ... `DEZ`) or either one with
   `/YY` or `/YYYY`, and AMOUNT is a Brazilian amount (`1.234,56`, `R$ 12,90`, `-12,90`, `12,90-`).
   A minus sign anywhere in the amount makes it negative.
5. **Ignored rows**: lines whose description contains `total`, `vencimento`, `saldo anterior`, `limite`,
   `pagamento mínimo` or `valor mínimo` are treated as summary rows and skipped.
6. **Year inference**: an explicit year wins (2-digit years become 20YY). Otherwise the year is the due
   date's year if the transaction month is less than or equal to the due month, else the previous year
   (handles December purchases on a January statement). Invalid dates drop the line.
7. **Sanitization**: 16-digit card numbers become `****`, CPFs become `***`, whitespace is collapsed.
8. **Installments**: a trailing `Parc 3/10`, `Parcela 2 de 4`, `03/10` or `(3/10)` is removed from the
   description and stored as `Installment` when `total` is 2..99 and `current` is 1..total; otherwise the
   text stays in the description.
9. **Low confidence**: a transaction is flagged with a reason when the description has fewer than 3
   characters, fewer than 2 letters, the amount is zero, or the absolute amount exceeds R$ 50.000.
10. **No transactions** found: `UnsupportedStatementException` (API `UNSUPPORTED_STATEMENT`) and nothing is
    stored, so there are no partial results.
11. **Printed total**: first line matching `total da/de/desta fatura`, `valor total [da fatura]` or
    `total a pagar` followed by an amount.
12. **Total check**: `extractedTotalCents` (sum of all transactions, payments included) is compared with
    the printed total. A mismatch, or a missing printed total, produces a warning; `totalsMatch` in the
    view is `true`, `false` or `null` (no printed total).
13. **Card last 4**: `final 1234`, `final: 1234`, `terminado em 1234`, or a masked number such as
    `**** **** **** 1234`.
14. **Fingerprint (duplicates)**: SHA-256 over issuer, last 4, due date, printed total and the sorted list of
    `date|description|amount|installment` of all transactions. Transaction ids are random, so the
    fingerprint depends only on content. It is computed at upload time and not recomputed after edits, so
    re-uploading an edited statement is still detected as a duplicate. Duplicates are checked within the
    session only.

## 5. Descriptor decoding (`DescriptorDecoder`)

Ordered list of case-insensitive regex rules; the first match wins. Issuer charges (annual fee, IOF,
interest, insurance, fees) and payments/credits come first, then known subscriptions, then
marketplaces/apps and payment processors (`MP *`, `PAG*`, `PAYPAL`, `EBN*`, `DL*`, `PG*`, `SUMUP*`,
`STONE*`/`TON*`, which are `MEDIUM` confidence). No match returns `merchant = null`, confidence `NONE`
and "Não identificado...".

`merchantKey` returns the lower-cased brand name when the match is `HIGH` confidence and a real brand
(not an issuer fee or "via" entity); otherwise the description lower-cased with digits and punctuation
removed. It is used to match the same merchant across statements (price increases, history, ignore keys).

## 6. Charge detection rules (`ChargeDetector`)

- **Categories** (first match): `ANNUAL_FEE` (`anuidade`), `IOF` (`iof`), `INTEREST` (`juros`,
  `encargos`, `rotativo`, `multa`, `mora`), `INSURANCE` (`seguro`, `proteção`, `perda e roubo`), `FEE`
  (`tarifa`, `taxa`), `SUBSCRIPTION` (known services plus `assinatura`, `mensalidade`, ...).
- **Scope**: only positive amounts from the most recent statement of each card.
- **Monthly value**: the transaction amount, except a lump-sum annual fee (no installment), which counts as
  1/12 per month.
- **Price increase**: requires at least 2 statements of the same card. Compares the latest with the previous
  statement, non-installment `SUBSCRIPTION`, `INSURANCE` or `FEE` items with the same `merchantKey`; flags
  when the latest amount is higher than the previous maximum. `monthlyCents` is the difference and
  `previousCents` the old value. Never asserted from a single statement or across cards.
- **Wording**: every title is "Possível ..." and every item has a `reason`.
- **Ignore**: each item has a `key` (`CATEGORY:cardId:merchantKey`, or
  `PRICE_INCREASE:cardId:merchantKey`). Ignored keys are stored in the session and removed
  from `items` and the total; `ignoredCount` reports how many were hidden.
- **Total**: `totalMonthlyCents` sums visible items except `PRICE_INCREASE` (to avoid double counting).

## 7. Forecast and simulator rules (`ForecastService`)

- **Source data**: only the most recent statement (by due date) of each card.
- **Schedule**: for each positive transaction with installment `current/total`, the same amount is added
  to each of the next `remaining = total - current` months after the statement's reference month.
- **Horizon**: starts the month after the earliest "latest reference month" among cards; API accepts
  1..24 months (default 12).
- **Per month**: `perCardCents` (by `cardId`), `installmentsCents`, `recurringCents`, `totalCents`,
  `overBudget` (`totalCents > monthlyBudgetCents` when a budget is given).
- **Recurring estimate** (opt-in, `includeRecurring=true`): adds the latest statement's non-installment
  `SUBSCRIPTION` total for each month after that card's reference month, with an explanatory note.
- **Stale card**: latest reference month + 1 is before the current month; a note warns that the data may
  be outdated.
- **Notes** always state that new purchases are not included.
- **Simulator**: validates amount > 0, installments 1..48, monthly interest 0..30 % and that the card
  exists in the session. The first installment lands in the month after the card's latest statement.
  - Interest-free (rate null or 0): `amount / n`, remainder cents added to the first installment.
  - With interest: Price table (French amortization), constant payment
    `PMT = PV * i * (1+i)^n / ((1+i)^n - 1)`, computed with `BigDecimal` (DECIMAL64) and rounded half-up to
    cents.
  - Output per month: totals with and without the purchase (all cards, installments only), the increase,
    and the chosen card's installment totals with and without the purchase. Notes state the interest
    assumption, the first month, and that this is not a purchase recommendation.

## 8. Letters and alerts (`Letters.kt`)

- **Letters**: `CANCEL` or `DISPUTE` for any transaction of a statement in the session. Body includes the
  card (issuer + last 4), descriptor, probable merchant (if decoded), amount, date and, for disputes, the
  due date. `guidance` points to the issuer's or merchant's official channel; no contact data is invented.
- **Revolving alerts** (latest statement per card): alert when there are positive interest/fee lines
  (`juros`, `rotativo`, `encargos`, `multa`, `mora`) or a partial-payment line (`pagamento parcial/mínimo`,
  `saldo financiado`, `financiamento da/de fatura`), with the interest total. With `monthlyBudgetCents`,
  one alert per forecast month above the budget. Every report carries a fixed disclaimer.

## 9. Privacy and security decisions

| Decision | Implementation |
|---|---|
| PDF never stored | Bytes are a local variable in the upload handler; PDFBox loads from a byte array; no disk, cache or log writes. |
| Password never stored | Form field passed to PDFBox only. |
| Data minimization | Only transaction lines, totals, due date, issuer and last 4 are kept; CPF and full card numbers are masked in descriptions. |
| Account-free sessions | Random UUID session id in an `HttpOnly`, `SameSite=Lax` cookie (`Secure` with `SECURE_COOKIES=true`). Data in memory, 2 h idle timeout; expired sessions are removed on access and on new session creation. |
| Consent | Required before upload; must match the current version (`2026-12-06`); version and timestamp recorded in the session. |
| Deletion | `DELETE /api/data` removes the session immediately and clears the cookie. Single statements can be removed with `DELETE /api/statements/{id}`. |
| Logs | Unhandled errors log only the exception class; PDFBox logging set to `ERROR`. |
| Input limits | 10 MB upload (checked on `Content-Length` and on the part), `%PDF-` header, max 30 pages, simulator and edit validation. |
| No third parties | No AI/OCR provider or external service is called. |
| No advice | Simulator and alerts include "not financial advice" wording; no product offers. |

Not in place yet: rate limiting, TLS termination (expected from a reverse proxy), encryption at rest
(nothing is persisted), multi-instance session sharing.

## 10. User story coverage

| Story | Status | Notes |
|---|---|---|
| US-01 Upload and extraction | Partial | Upload, extraction, totals check with warning, clear errors without partial results, password prompt (not stored), PDF never stored, issuer request option. Not validated on real issuer PDFs; a total mismatch only produces a warning and does not itself mark specific lines (only the independent low-confidence flags exist). |
| US-02 Review and correction | Implemented | `PATCH` edits description, amount and installment; everything is recomputed on read. Low-confidence lines flagged. Transaction date is not editable. |
| US-03 Descriptor decoding | Partial | Merchant, explanation, confidence, "Não identificado". The "reconheço / não reconheço" marking is not implemented for decoded descriptors (only "ignore" on detected charges). |
| US-04 Hidden charges | Implemented | Categories, R$/month, total, "Possível" wording with reason, price increase only with 2+ statements, ignore. Caveat: a price-increase key includes the month, so an ignored increase can reappear on the next statement. |
| US-05 Forecast | Implemented | Per card and total, notes about scope, recurring only when opted in and labeled, stale-card warning. |
| US-06 Simulator | Implemented | With/without purchase per month, per card, interest optional and explicit, no recommendation. |
| US-07 Cancel/dispute text | Implemented | Copy-ready pt-BR text with date, amount, descriptor; no invented contact. |
| US-08 Revolving alert | Implemented | Interest/partial-payment alert with amount, optional budget alert, disclaimer. |
| US-09 History and duplicates | Partial | History of totals per statement/card and subscription evolution; duplicates rejected. Limited to the in-memory session (no retention across sessions). |
| US-10 Email reminder | Not implemented | No email, no closing-date capture. |
| US-11 Consent and deletion | Partial | Account-free mode with versioned consent and immediate deletion. No accounts, so no account deletion or deletion confirmation email; legal review pending. |
| US-12 Share result | Not implemented | |
| US-13 Issuer request | Partial | Requests counted in memory (lost on restart); no email notification. |
