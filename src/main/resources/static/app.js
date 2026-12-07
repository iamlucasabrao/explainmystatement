"use strict";

const $ = (sel) => document.querySelector(sel);
const esc = (s) => String(s ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
const brl = (cents) => (cents / 100).toLocaleString("pt-BR", { style: "currency", currency: "BRL" });
const MONTHS = ["jan", "fev", "mar", "abr", "mai", "jun", "jul", "ago", "set", "out", "nov", "dez"];
const monthLabel = (ym) => { const [y, m] = ym.split("-"); return `${MONTHS[+m - 1]}/${y}`; };
const dateLabel = (iso) => { const [y, m, d] = iso.split("-"); return `${d}/${m}/${y}`; };
/** Parses "1.234,56", "1234.56" or "1234" into cents; returns null when invalid. */
function toCents(text) {
  if (!text || !text.trim()) return null;
  let t = text.replace(/[R$\s]/g, "");
  if (t.includes(",")) t = t.replace(/\./g, "").replace(",", ".");
  const n = Number(t);
  return Number.isFinite(n) ? Math.round(n * 100) : null;
}
const CATEGORY_LABELS = { SUBSCRIPTION: "Assinatura", ANNUAL_FEE: "Anuidade", FEE: "Tarifa", INSURANCE: "Seguro", IOF: "IOF", INTEREST: "Juros / encargos", PRICE_INCREASE: "Aumento de preço" };
const cardLabel = (c) => `${c.issuer} final ${c.last4 ?? c.cardLast4 ?? "????"}`;

let session = null;
let statements = [];

async function api(path, options = {}) {
  const res = await fetch(path, { credentials: "same-origin", ...options });
  if (res.status === 204) return null;
  const body = await res.json().catch(() => null);
  if (!res.ok) {
    const err = new Error(body?.message || "Erro inesperado.");
    err.code = body?.code;
    throw err;
  }
  return body;
}
const json = (method, body) => ({ method, headers: { "Content-Type": "application/json" }, body: JSON.stringify(body) });

function showStatus(message, isError = false) {
  const el = $("#status");
  el.textContent = message;
  el.className = "status" + (isError ? " error" : "");
  el.hidden = !message;
}

// ---------- navigation ----------
const renderers = {
  statements: renderStatements, charges: renderCharges, forecast: renderForecast,
  simulate: renderSimulateForm, history: renderHistory,
};
function openTab(name) {
  document.querySelectorAll(".tabs button").forEach((b) => {
    if (b.dataset.tab === name) b.setAttribute("aria-current", "page"); else b.removeAttribute("aria-current");
  });
  document.querySelectorAll(".panel").forEach((p) => { p.hidden = p.id !== `tab-${name}`; });
  showStatus("");
  renderers[name]?.().catch((e) => showStatus(e.message, true));
}
document.querySelectorAll(".tabs button").forEach((b) => b.addEventListener("click", () => openTab(b.dataset.tab)));

// ---------- session, consent and upload ----------
async function loadSession() {
  session = await api("/api/session");
  $("#consent-version").textContent = session.currentConsentVersion;
  const consented = session.consentVersion === session.currentConsentVersion;
  $("#consent-form").hidden = consented;
  $("#upload-form").hidden = !consented;
}

$("#consent-form").addEventListener("submit", async (e) => {
  e.preventDefault();
  try {
    await api("/api/consent", json("POST", { version: session.currentConsentVersion, accepted: true }));
    await loadSession();
  } catch (err) { showStatus(err.message, true); }
});

$("#upload-form").addEventListener("submit", async (e) => {
  e.preventDefault();
  const file = $("#file").files[0];
  if (!file) return;
  const form = new FormData();
  form.append("file", file);
  const pwd = $("#password").value;
  if (pwd) form.append("password", pwd);
  showStatus("Lendo a fatura…");
  $("#issuer-form").hidden = true;
  try {
    const result = await api("/api/statements", { method: "POST", body: form });
    $("#password").value = "";
    $("#password-row").hidden = true;
    $("#upload-form").reset();
    const s = result.statement;
    showStatus(`Fatura ${s.issuer} com vencimento em ${dateLabel(s.dueDate)} lida: ${s.transactions.length} lançamentos.`);
    $("#upload-warnings").innerHTML = result.warnings.map((w) => `<p class="warn">${esc(w)}</p>`).join("") +
      `<p><button type="button" class="primary" data-go="forecast">Ver previsão</button> <button type="button" data-go="charges">Ver cobranças</button> <button type="button" data-go="statements">Conferir lançamentos</button></p>`;
    $("#upload-warnings").querySelectorAll("[data-go]").forEach((b) => b.addEventListener("click", () => openTab(b.dataset.go)));
  } catch (err) {
    if (err.code === "PASSWORD_REQUIRED" || err.code === "PASSWORD_INVALID") {
      $("#password-row").hidden = false;
      $("#password").focus();
    }
    if (err.code === "UNSUPPORTED_STATEMENT") $("#issuer-form").hidden = false;
    showStatus(err.message, true);
  }
});

$("#issuer-form").addEventListener("submit", async (e) => {
  e.preventDefault();
  try {
    const r = await api("/api/issuer-requests", json("POST", { issuer: $("#issuer").value }));
    showStatus(`Pedido registrado para ${r.issuer}. Obrigado!`);
    $("#issuer-form").hidden = true;
  } catch (err) { showStatus(err.message, true); }
});

// ---------- statements ----------
async function renderStatements() {
  statements = await api("/api/statements");
  const el = $("#statements");
  if (!statements.length) { el.innerHTML = `<p>Nenhuma fatura enviada ainda.</p>`; return; }
  el.innerHTML = statements.map((s) => `
    <article class="card">
      <h2>${esc(cardLabel(s))} · vencimento ${dateLabel(s.dueDate)}</h2>
      <p>Total impresso: <strong>${s.printedTotalCents == null ? "não encontrado" : brl(s.printedTotalCents)}</strong> ·
         Soma dos lançamentos: <strong>${brl(s.extractedTotalCents)}</strong>
         ${s.totalsMatch === false ? `<span class="tag" role="note">⚠ divergente</span>` : s.totalsMatch ? `<span class="tag">✓ confere</span>` : ""}</p>
      <div class="table-scroll"><table>
        <caption class="muted">Lançamentos da fatura</caption>
        <thead><tr><th>Data</th><th>Descrição</th><th>Parcela</th><th class="num">Valor</th><th>Ações</th></tr></thead>
        <tbody>${s.transactions.map((t) => `
          <tr>
            <td>${dateLabel(t.date)}</td>
            <td>${t.lowConfidence ? `<span title="${esc(t.lowConfidenceReason)}" aria-label="Leitura incerta: ${esc(t.lowConfidenceReason)}">⚠ </span>` : ""}${esc(t.description)}
              <br><span class="muted">${esc(t.decoded.merchant ?? "")}${t.decoded.merchant ? " · " : ""}${esc(t.decoded.explanation)}</span></td>
            <td>${t.installment ? `${t.installment.current}/${t.installment.total}` : "—"}</td>
            <td class="num">${brl(t.amountCents)}</td>
            <td><button type="button" class="small" data-edit="${s.id}|${t.id}">Editar</button></td>
          </tr>`).join("")}</tbody>
      </table></div>
      <button type="button" class="danger small" data-remove="${s.id}">Remover esta fatura</button>
    </article>`).join("");
  el.querySelectorAll("[data-edit]").forEach((b) => b.addEventListener("click", () => editTransaction(...b.dataset.edit.split("|"))));
  el.querySelectorAll("[data-remove]").forEach((b) => b.addEventListener("click", async () => {
    await api(`/api/statements/${b.dataset.remove}`, { method: "DELETE" });
    renderStatements();
  }));
}

function editTransaction(statementId, txId) {
  const t = statements.find((s) => s.id === statementId).transactions.find((x) => x.id === txId);
  $("#dialog-body").innerHTML = `
    <h2>Corrigir lançamento</h2>
    <label for="ed-desc">Descrição</label><input id="ed-desc" value="${esc(t.description)}">
    <label for="ed-amount">Valor (R$)</label><input id="ed-amount" inputmode="decimal" value="${(t.amountCents / 100).toFixed(2).replace(".", ",")}">
    <label for="ed-cur">Parcela atual (vazio = à vista)</label><input id="ed-cur" type="number" min="1" max="99" value="${t.installment?.current ?? ""}">
    <label for="ed-tot">Total de parcelas</label><input id="ed-tot" type="number" min="2" max="99" value="${t.installment?.total ?? ""}">`;
  $("#dialog-ok").hidden = false;
  const dialog = $("#dialog");
  dialog.onclose = async () => {
    $("#dialog-ok").hidden = true;
    if (dialog.returnValue !== "ok") return;
    const cur = $("#ed-cur").value, tot = $("#ed-tot").value;
    const body = { description: $("#ed-desc").value, amountCents: toCents($("#ed-amount").value) };
    if (cur && tot) Object.assign(body, { installmentCurrent: +cur, installmentTotal: +tot });
    else if (!cur && !tot) body.removeInstallment = true;
    try {
      await api(`/api/statements/${statementId}/transactions/${txId}`, json("PATCH", body));
      showStatus("Lançamento corrigido. Previsão e cobranças foram recalculadas.");
      renderStatements();
    } catch (err) { showStatus(err.message, true); }
  };
  dialog.showModal();
}

// ---------- charges and alerts ----------
async function renderCharges() {
  const [report, alerts] = await Promise.all([api("/api/charges"), api("/api/alerts" + budgetQuery())]);
  $("#alerts").innerHTML = alerts.alerts.map((a) => `<div class="warn" role="note"><strong>${esc(a.title)}</strong><br>${esc(a.message)}</div>`).join("") +
    (alerts.alerts.length ? `<p class="muted">${esc(alerts.disclaimer)}</p>` : "");
  const el = $("#charges");
  if (!report.statementCount) { el.innerHTML = `<p>Envie uma fatura para ver as cobranças.</p>`; return; }
  el.innerHTML = `
    <div class="card"><p>Total em possíveis cobranças por mês</p><p class="big">${brl(report.totalMonthlyCents)}/mês</p>
      ${report.statementCount < 2 ? `<p class="muted">Envie a fatura do próximo mês para descobrir se alguma assinatura subiu de preço.</p>` : ""}
      ${report.ignoredCount ? `<p class="muted">${report.ignoredCount} item(ns) ignorado(s) por você.</p>` : ""}</div>
    ${report.items.length ? "" : "<p>Nenhuma cobrança suspeita encontrada.</p>"}
    ${report.items.map((c) => `
      <article class="card">
        <h2>${esc(c.title)}: ${esc(c.description)}</h2>
        <p><span class="tag">${esc(CATEGORY_LABELS[c.category] ?? c.category)}</span> <strong>${brl(c.monthlyCents)}/mês</strong>
          ${c.previousCents != null ? ` · antes ${brl(c.previousCents)}` : ""}</p>
        <p class="muted">Motivo: ${esc(c.reason)}</p>
        <button type="button" class="small" data-ignore="${esc(c.key)}">Reconheço, ignorar</button>
        <button type="button" class="small" data-letter="${c.statementId}|${c.transactionId}|CANCEL">Texto para cancelar</button>
        <button type="button" class="small" data-letter="${c.statementId}|${c.transactionId}|DISPUTE">Texto para contestar</button>
      </article>`).join("")}`;
  el.querySelectorAll("[data-ignore]").forEach((b) => b.addEventListener("click", async () => {
    await api("/api/charges/ignore", json("POST", { key: b.dataset.ignore }));
    renderCharges();
  }));
  el.querySelectorAll("[data-letter]").forEach((b) => b.addEventListener("click", async () => {
    const [statementId, transactionId, kind] = b.dataset.letter.split("|");
    const letter = await api("/api/letters", json("POST", { statementId, transactionId, kind }));
    $("#dialog-body").innerHTML = `<h2>${esc(letter.subject)}</h2><pre class="letter" id="letter-text">${esc(letter.body)}</pre>
      <p class="muted">${esc(letter.guidance)}</p><button type="button" id="copy-letter">Copiar texto</button>`;
    $("#copy-letter").addEventListener("click", async () => {
      await navigator.clipboard.writeText(letter.body);
      $("#copy-letter").textContent = "Copiado!";
    });
    $("#dialog").onclose = null;
    $("#dialog").showModal();
  }));
}

// ---------- forecast ----------
function budgetQuery() {
  const cents = toCents($("#fc-budget").value);
  return cents ? `?monthlyBudgetCents=${cents}` : "";
}
$("#forecast-form").addEventListener("submit", (e) => { e.preventDefault(); renderForecast().catch((err) => showStatus(err.message, true)); });

async function renderForecast() {
  const q = new URLSearchParams({ months: $("#fc-months").value, includeRecurring: $("#fc-recurring").checked });
  const budget = toCents($("#fc-budget").value);
  if (budget) q.set("monthlyBudgetCents", budget);
  const f = await api(`/api/forecast?${q}`);
  const el = $("#forecast");
  if (!f.cards.length) { el.innerHTML = `<p>${esc(f.notes[0])}</p>`; return; }
  const max = Math.max(1, ...f.months.map((m) => m.totalCents));
  el.innerHTML = `
    ${f.notes.map((n) => `<p class="${n.includes("desatualizados") ? "warn" : "muted"}">${esc(n)}</p>`).join("")}
    <div class="table-scroll"><table>
      <caption class="muted">Valor já comprometido por mês e por cartão</caption>
      <thead><tr><th>Fatura de</th>${f.cards.map((c) => `<th class="num">${esc(cardLabel(c))}</th>`).join("")}
        <th class="num">Total</th><th aria-hidden="true"></th></tr></thead>
      <tbody>${f.months.map((m) => `
        <tr>
          <th scope="row">${monthLabel(m.month)}${m.overBudget ? ` <span class="tag">acima do limite</span>` : ""}</th>
          ${f.cards.map((c) => `<td class="num">${brl(m.perCardCents[c.cardId] ?? 0)}</td>`).join("")}
          <td class="num"><strong>${brl(m.totalCents)}</strong>${m.recurringCents ? `<br><span class="muted">inclui ${brl(m.recurringCents)} recorrente</span>` : ""}</td>
          <td aria-hidden="true"><div class="bar" style="width:${(m.totalCents / max) * 100}%"></div></td>
        </tr>`).join("")}</tbody>
    </table></div>`;
}

// ---------- simulator ----------
async function renderSimulateForm() {
  const f = await api("/api/forecast?months=1");
  $("#sim-card").innerHTML = f.cards.map((c) => `<option value="${esc(c.cardId)}">${esc(cardLabel(c))}</option>`).join("");
  if (!f.cards.length) $("#simulation").innerHTML = `<p>Envie uma fatura para simular.</p>`;
}

$("#simulate-form").addEventListener("submit", async (e) => {
  e.preventDefault();
  const rateText = $("#sim-rate").value.trim().replace(",", ".");
  const body = {
    amountCents: toCents($("#sim-amount").value),
    installments: +$("#sim-n").value,
    cardId: $("#sim-card").value,
    monthlyInterestPercent: rateText ? Number(rateText) : null,
  };
  try {
    const r = await api("/api/simulate", json("POST", body));
    const max = Math.max(1, ...r.months.map((m) => m.withPurchaseCents));
    $("#simulation").innerHTML = `
      <div class="card"><p>Parcela: <strong>${brl(r.installmentCents)}</strong> · Total pago: <strong>${brl(r.totalPaidCents)}</strong></p>
        ${r.notes.map((n) => `<p class="muted">${esc(n)}</p>`).join("")}</div>
      <div class="table-scroll"><table>
        <caption class="muted">Faturas com e sem a compra (todos os cartões)</caption>
        <thead><tr><th>Fatura de</th><th class="num">Sem a compra</th><th class="num">Com a compra</th><th class="num">Aumento</th><th class="num">Neste cartão</th><th aria-hidden="true"></th></tr></thead>
        <tbody>${r.months.map((m) => `
          <tr><th scope="row">${monthLabel(m.month)}</th>
            <td class="num">${brl(m.withoutPurchaseCents)}</td><td class="num"><strong>${brl(m.withPurchaseCents)}</strong></td>
            <td class="num">${m.increaseCents ? "+" + brl(m.increaseCents) : "—"}</td>
            <td class="num">${brl(m.cardWithPurchaseCents)}</td>
            <td aria-hidden="true"><div class="bars"><div class="bar" style="width:${(m.withoutPurchaseCents / max) * 100}%"></div><div class="bar extra" style="width:${(m.increaseCents / max) * 100}%"></div></div></td>
          </tr>`).join("")}</tbody>
      </table></div>`;
  } catch (err) { showStatus(err.message, true); }
});

// ---------- history ----------
async function renderHistory() {
  const h = await api("/api/history");
  const el = $("#history");
  if (!h.statements.length) { el.innerHTML = `<p>Nenhuma fatura enviada ainda.</p>`; return; }
  el.innerHTML = `
    <div class="table-scroll"><table>
      <caption class="muted">Faturas enviadas</caption>
      <thead><tr><th>Fatura de</th><th>Cartão</th><th class="num">Total</th><th class="num">Compras</th><th class="num">Lançamentos</th></tr></thead>
      <tbody>${h.statements.map((s) => `<tr><th scope="row">${monthLabel(s.referenceMonth)}</th><td>${esc(s.cardId)}</td>
        <td class="num">${brl(s.totalCents)}</td><td class="num">${brl(s.purchasesCents)}</td><td class="num">${s.transactionCount}</td></tr>`).join("")}</tbody>
    </table></div>
    <h2>Assinaturas ao longo do tempo</h2>
    ${h.recurring.length ? `<ul class="plain">${h.recurring.map((r) => `<li><strong>${esc(r.merchant)}</strong> (${esc(r.cardId)}): ${r.points.map((p) => `${monthLabel(p.month)} ${brl(p.amountCents)}`).join(" → ")}</li>`).join("")}</ul>` : `<p>Nenhuma assinatura encontrada.</p>`}`;
}

// ---------- privacy ----------
$("#delete-data").addEventListener("click", async () => {
  await api("/api/data", { method: "DELETE" });
  statements = [];
  $("#upload-warnings").innerHTML = "";
  await loadSession();
  showStatus("Todos os seus dados foram apagados.");
});

loadSession().catch((e) => showStatus(e.message, true));
