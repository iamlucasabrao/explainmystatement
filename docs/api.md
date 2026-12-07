# HTTP API

Base path: `/api`. JSON in and out (`Content-Type: application/json`) except the upload, which is
`multipart/form-data`. User-facing `message` strings are in pt-BR.

Conventions:

- **Money** is always an integer number of cents (BRL), e.g. `129900` = R$ 1.299,00. Negative amounts are
  payments or credits.
- **Dates**: `LocalDate` as `"YYYY-MM-DD"`, months (`YearMonth`) as `"YYYY-MM"`.
- **Enums** are serialized by name (`"SUBSCRIPTION"`, `"HIGH"`, `"CANCEL"`).
- Nullable fields are always present (`null` when absent). Unknown request fields are ignored.
- **Session**: an anonymous session is identified by the `ems_session` cookie (`HttpOnly`, `SameSite=Lax`,
  `Secure` when `SECURE_COOKIES=true`). Every endpoint except `POST /api/issuer-requests` and
  `DELETE /api/data` creates a new session (and sets the cookie) when the cookie is missing or the session
  expired (2 h idle). Data is visible only to its own session.

## Errors

Every error response has the body:

```json
{ "code": "NOT_FOUND", "message": "Fatura não encontrada." }
```

| HTTP | `code` | When |
|---|---|---|
| 400 | `INVALID_INPUT` | Malformed or missing JSON fields, failed validation (simulator, edit, ignore key, issuer name). |
| 400 | `CONSENT_INVALID` | `POST /consent` with `accepted: false` or a version other than the current one. |
| 400 | `FILE_MISSING` | Upload without a `file` part. |
| 400 | `UPLOAD_FAILED` | Multipart body could not be read (and it was not a size problem). |
| 403 | `CONSENT_REQUIRED` | Upload before accepting the current consent version. |
| 404 | `NOT_FOUND` | Statement or transaction id not found in this session. |
| 409 | `DUPLICATE` | The uploaded statement has the same fingerprint as one already in the session. |
| 413 | `TOO_LARGE` | File above 10 MB (declared `Content-Length` above limit + 64 KB, or the file part above 10 MB). |
| 422 | `INVALID_PDF` | Not a PDF (`%PDF-` header missing), unreadable/corrupted, or more than 30 pages. |
| 422 | `PASSWORD_REQUIRED` | PDF is password protected and no password was sent. |
| 422 | `PASSWORD_INVALID` | The password sent is wrong. |
| 422 | `UNSUPPORTED_STATEMENT` | No transaction lines could be read. The message includes the detected issuer if any. |
| 500 | `INTERNAL` | Unexpected error. |

## Shared shapes

**StatementView**

```json
{
  "id": "uuid",
  "issuer": "Nubank",
  "cardId": "Nubank-4321",
  "cardLast4": "4321",
  "dueDate": "2026-04-10",
  "dueDateInferred": false,
  "referenceMonth": "2026-04",
  "printedTotalCents": 131730,
  "extractedTotalCents": 131730,
  "totalsMatch": true,
  "transactions": [ TransactionView ]
}
```

- `cardLast4`, `printedTotalCents`: nullable. `issuer` is `"Desconhecido"` when not detected; `cardId` is
  `"<issuer>-<last4>"` or `"<issuer>-????"`.
- `totalsMatch`: `null` when no printed total was found.
- `transactions` are sorted by date.

**TransactionView**

```json
{
  "id": "uuid",
  "date": "2026-03-10",
  "description": "MAGALU GELADEIRA",
  "amountCents": 25000,
  "installment": { "current": 3, "total": 10 },
  "lowConfidence": false,
  "lowConfidenceReason": null,
  "editedByUser": false,
  "decoded": { "merchant": "Magazine Luiza", "explanation": "Compra no Magazine Luiza.", "confidence": "HIGH" },
  "category": null
}
```

- `installment`: nullable.
- `decoded.merchant`: nullable; `decoded.confidence`: `HIGH` | `MEDIUM` | `NONE`.
- `category`: `SUBSCRIPTION` | `ANNUAL_FEE` | `FEE` | `INSURANCE` | `IOF` | `INTEREST`, or `null` (not a
  flagged category, or amount <= 0).

## Endpoints

### GET /api/session

Session status. Response `200`:

```json
{ "consentVersion": null, "currentConsentVersion": "2026-12-06", "statementCount": 0, "idleTimeoutMinutes": 120 }
```

`consentVersion` is the version accepted in this session, or `null`.

### POST /api/consent

Request: `{ "version": "2026-12-06", "accepted": true }`. Response `204`.
Errors: `400 CONSENT_INVALID`, `400 INVALID_INPUT`.

### POST /api/statements

Uploads and parses a statement. `multipart/form-data` with:

| Part | Type | Required | Notes |
|---|---|---|---|
| `file` | file | yes | PDF, at most 10 MB and 30 pages. |
| `password` | text | no | Used only to open the PDF; never stored. Empty value is ignored. |

Response `201`:

```json
{ "statement": StatementView, "warnings": ["A soma dos lançamentos lidos (...) difere do total impresso (...). ..."] }
```

`warnings` (pt-BR) may report: due date not found (today used), printed total not found, or extracted
total different from the printed total.

Errors: `403 CONSENT_REQUIRED`, `413 TOO_LARGE`, `400 FILE_MISSING`, `400 UPLOAD_FAILED`,
`422 INVALID_PDF`, `422 PASSWORD_REQUIRED`, `422 PASSWORD_INVALID`, `422 UNSUPPORTED_STATEMENT`,
`409 DUPLICATE`. On any error nothing is stored.

### GET /api/statements

Response `200`: `[ StatementView ]`, sorted by `dueDate` descending.

### GET /api/statements/{id}

Response `200`: `StatementView`. Errors: `404 NOT_FOUND`.

### DELETE /api/statements/{id}

Removes one statement from the session. Response `204`. Errors: `404 NOT_FOUND`.

### PATCH /api/statements/{id}/transactions/{txId}

Corrects a transaction. All fields optional:

```json
{ "description": "NOVA DESCRICAO", "amountCents": 12000, "installmentCurrent": 2, "installmentTotal": 4, "removeInstallment": false }
```

- `description`: sanitized (CPF / card numbers masked); blank keeps the old value.
- `amountCents`: replaces the amount when present.
- Installment: `removeInstallment: true` clears it; otherwise `installmentCurrent` and `installmentTotal`
  must be sent together (`total` 2..99, `current` 1..total); neither keeps the current installment.
- The edited transaction gets `lowConfidence: false`, `lowConfidenceReason: null`, `editedByUser: true`.

Response `200`: the updated `StatementView`. All derived results (charges, forecast, alerts, history) use
the edited data on the next call. Errors: `404 NOT_FOUND` (statement or transaction), `400 INVALID_INPUT`.

### GET /api/charges

Possible hidden charges across the session. Response `200`:

```json
{
  "items": [
    {
      "key": "SUBSCRIPTION:Nubank-4321:netflix",
      "category": "SUBSCRIPTION",
      "title": "Possível assinatura",
      "reason": "O descritor \"NETFLIX.COM\" corresponde a um serviço de assinatura conhecido.",
      "description": "NETFLIX.COM",
      "statementId": "uuid",
      "transactionId": "uuid",
      "cardId": "Nubank-4321",
      "monthlyCents": 3990,
      "previousCents": null
    }
  ],
  "totalMonthlyCents": 21770,
  "ignoredCount": 0,
  "statementCount": 1
}
```

- `category` also includes `PRICE_INCREASE`; for those, `previousCents` is the previous amount and
  `monthlyCents` the increase.
- `items` sorted by `monthlyCents` descending. `totalMonthlyCents` excludes `PRICE_INCREASE` items and
  ignored items.

### POST /api/charges/ignore

Request: `{ "key": "<DetectedCharge.key>" }` (non-blank, at most 300 characters). Response `204`.
The key stays ignored for the rest of the session. Errors: `400 INVALID_INPUT`.

### GET /api/forecast

Query parameters:

| Name | Default | Notes |
|---|---|---|
| `months` | `12` | Clamped to 1..24; non-numeric values fall back to 12. |
| `includeRecurring` | `false` | `true` adds an estimate of subscriptions (repeats the latest statement's value). |
| `monthlyBudgetCents` | none | Positive integer; marks months above it. Invalid or <= 0 is ignored. |

Response `200`:

```json
{
  "months": [
    {
      "month": "2026-05",
      "perCardCents": { "Nubank-4321": 37000 },
      "installmentsCents": 37000,
      "recurringCents": 0,
      "totalCents": 37000,
      "overBudget": false
    }
  ],
  "cards": [
    { "cardId": "Nubank-4321", "issuer": "Nubank", "last4": "4321", "latestReferenceMonth": "2026-04", "stale": false }
  ],
  "includesRecurring": false,
  "notes": ["A previsão considera apenas parcelas já assumidas nas faturas enviadas; não inclui compras novas."]
}
```

With no statements: `months` and `cards` are empty and `notes` asks the user to upload a statement.

### POST /api/simulate

Request:

```json
{ "amountCents": 120000, "installments": 10, "cardId": "Nubank-4321", "monthlyInterestPercent": 2.5 }
```

- `amountCents` > 0; `installments` 1..48; `cardId` must be a card in the session (see `/forecast` `cards`).
- `monthlyInterestPercent`: percent per month (not cents), 0..30; `null` or `0` means interest-free.

Response `200`:

```json
{
  "months": [
    {
      "month": "2026-05",
      "withoutPurchaseCents": 37000,
      "withPurchaseCents": 47000,
      "increaseCents": 10000,
      "cardWithoutPurchaseCents": 37000,
      "cardWithPurchaseCents": 47000
    }
  ],
  "installmentCents": 10000,
  "totalPaidCents": 60000,
  "interestFree": true,
  "notes": ["Simulação sem juros (nenhuma taxa informada).", "..."]
}
```

`installmentCents` is the first installment (interest-free remainder cents go there). Totals are
installments only (no recurring estimate). Errors: `400 INVALID_INPUT` (validation or unknown card).

### POST /api/letters

Request: `{ "statementId": "uuid", "transactionId": "uuid", "kind": "CANCEL" }` (`kind`: `CANCEL` |
`DISPUTE`).

Response `200`:

```json
{ "kind": "CANCEL", "subject": "Pedido de cancelamento de cobrança recorrente", "body": "Olá, ...", "guidance": "Envie pelo canal oficial do emissor ..." }
```

Errors: `404 NOT_FOUND` (statement or transaction), `400 INVALID_INPUT` (e.g. unknown `kind`).

### GET /api/alerts

Query: `monthlyBudgetCents` (optional, same rules as `/forecast`). Uses a 12-month forecast without
recurring estimates. Response `200`:

```json
{
  "alerts": [
    { "title": "Previsão acima do seu limite em 2026-05", "message": "...", "amountCents": 37000, "month": "2026-05" }
  ],
  "disclaimer": "Informação educativa sobre a sua fatura. Não é consultoria financeira nem oferta de crédito."
}
```

`amountCents` and `month` are nullable; interest alerts have `month: null`.

### GET /api/history

Response `200`:

```json
{
  "statements": [
    { "statementId": "uuid", "cardId": "Nubank-4321", "referenceMonth": "2026-04", "totalCents": 131730, "purchasesCents": 181730, "transactionCount": 9 }
  ],
  "recurring": [
    { "merchant": "netflix", "cardId": "Nubank-4321", "points": [ { "month": "2026-04", "amountCents": 3990 } ] }
  ]
}
```

- `statements` sorted by due date ascending; `totalCents` is the printed total, or the extracted total
  when none was printed; `purchasesCents` sums positive amounts.
- `recurring`: non-installment subscriptions grouped by merchant key and card, one point per month.

### POST /api/issuer-requests

Registers demand for an unsupported issuer. Does not require a session or consent.
Request: `{ "issuer": "Banco XPTO" }` (non-blank). Response `200`:

```json
{ "issuer": "Banco XPTO", "requests": 1 }
```

`requests` is the in-memory count for that name (case-insensitive, first 60 characters). Errors:
`400 INVALID_INPUT`.

### DELETE /api/data

Deletes all data of the current session (statements, consent, ignored keys) immediately and clears the
session cookie. Response `204`, also when there was no session.
