// SuperAgent UI — Admin insights: the dashboard, usage analytics and security analytics.
// Classic script sharing one global scope with the others; index.html loads it after usage.js.
"use strict";

// ---------- shared helpers ----------

let insDisplay = { currency: "USD", rate: 1 };
const insSym = c => c === "CNY" ? "¥" : "$";
function insTakeDisplay(d) {
  if (d && d.displayCurrency) insDisplay = { currency: d.displayCurrency, rate: d.displayRate ?? 1 };
  return d;
}
function insMoney(v, digits) {
  if (v == null) return "—";
  const x = Number(v) * insDisplay.rate;
  const d = digits != null ? digits : Math.abs(x) >= 100 ? 0 : 2;
  return insSym(insDisplay.currency) + x.toLocaleString(undefined, { minimumFractionDigits: d, maximumFractionDigits: d });
}
function insNum(n) { return Number(n || 0).toLocaleString(); }
function insShortTokens(n) {
  const v = Number(n || 0);
  if (v >= 1e9) return (v / 1e9).toFixed(1) + "B";
  if (v >= 1e6) return (v / 1e6).toFixed(1) + "M";
  if (v >= 1e3) return (v / 1e3).toFixed(1) + "K";
  return String(v);
}
function insPct(x) { return Math.round((x || 0) * 100) + "%"; }
function insTime(at, withDate) {
  if (!at) return "—";
  const d = new Date(at);
  return withDate ? d.toLocaleString() : d.toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" });
}
function insEl(tag, cls, text) {
  const el = document.createElement(tag);
  if (cls) el.className = cls;
  if (text != null) el.textContent = text;
  return el;
}
/** A delta line: spending up is red, down is green (the mock's colours), flat stays muted. */
function insDelta(cur, prev, labelKey) {
  if (prev == null || prev === 0) {
    const span = insEl("span", "db-flat", cur > 0 ? L("db.noComparison") : "—");
    return span;
  }
  const pct = Math.round((cur - prev) / prev * 100);
  const up = pct > 0;
  const cls = pct === 0 ? "db-flat" : up ? "db-up" : "db-down";
  const arrow = pct === 0 ? "" : up ? "↑ " : "↓ ";
  return insEl("span", cls, arrow + Math.abs(pct) + "% " + L(labelKey));
}
function insPill(text, cls) {
  const span = insEl("span", "ins-pill" + (cls ? " " + cls : ""), text);
  return span;
}
async function insFetch(url, options) {
  let res;
  try {
    res = await fetch(url, options).then(r => r.json());
  } catch (e) {
    showToast(String(e.message || e), true);
    return null;
  }
  if (!res || res.data == null) {
    if (res && (res.message || res.error)) showToast(res.message || res.error, true);
    return null;
  }
  return insTakeDisplay(res.data);
}
function insTable(headers, rows, opts) {
  const wrap = insEl("div", "us-scroll");
  const table = insEl("table", "ctable ins-table");
  const thead = document.createElement("thead");
  const tr = document.createElement("tr");
  headers.forEach(h => {
    const th = document.createElement("th");
    th.textContent = typeof h === "string" ? h : h.label;
    if (h && h.num) th.className = "num";
    if (h && h.sortKey) {
      th.classList.add("is-sortable");
      th.addEventListener("click", () => h.onSort && h.onSort(h.sortKey));
    }
    tr.appendChild(th);
  });
  thead.appendChild(tr);
  table.appendChild(thead);
  const tbody = document.createElement("tbody");
  rows.forEach(cells => {
    const row = document.createElement("tr");
    cells.forEach((c, i) => {
      const td = document.createElement("td");
      const h = headers[i];
      if (h && h.num) td.className = "num";
      if (c instanceof window.Node) td.appendChild(c); else td.textContent = c == null ? "—" : String(c);
      row.appendChild(td);
    });
    tbody.appendChild(row);
  });
  table.appendChild(tbody);
  wrap.appendChild(table);
  if (opts && opts.empty && !rows.length) {
    wrap.replaceChildren(insEl("p", "admin__empty", opts.empty));
  }
  return wrap;
}
function insEmpty(text) { return insEl("p", "admin__empty", text); }
function insLink(text, handler) {
  const a = document.createElement("a");
  a.href = "#";
  a.className = "link-btn";
  a.textContent = text;
  a.addEventListener("click", e => { e.preventDefault(); e.stopPropagation(); handler(e); });
  return a;
}
function insSourceLabel(key) {
  return typeof usSource === "function" ? usSource(key) : key;
}
function insSystemLabel(system) {
  const k = "sa.sys." + system;
  const v = L(k);
  return v === k ? (system || "—") : v;
}
function insRunKindLabel(kind) {
  if (!kind) return "";
  const k = "sa.kind." + kind;
  const v = L(k);
  return v === k ? kind : v;
}

// ---------- shared filter options (people, departments, agents, models) ----------

let insOptions = null;
async function insEnsureOptions() {
  if (insOptions) return insOptions;
  const o = await insFetch("/api/v1/admin/usage/options");
  if (!o) return null;
  insOptions = o;
  const fill = (select, items, keepFirst) => {
    if (!select) return;
    const first = select.options[0];
    select.replaceChildren();
    if (first) select.appendChild(first);
    items.forEach(it => {
      const opt = document.createElement("option");
      opt.value = it.id;
      opt.textContent = it.label + (it.sub ? " · " + it.sub : "");
      select.appendChild(opt);
    });
    if (keepFirst && keepFirst !== "") select.value = keepFirst;
  };
  fill(document.getElementById("uaUser"), o.users || [], uaState.user);
  fill(document.getElementById("uaDept"), o.depts || [], uaState.dept);
  fill(document.getElementById("uaAgent"), o.agents || [], uaState.agent);
  const modelSelect = document.getElementById("uaModel");
  if (modelSelect) {
    const first = modelSelect.options[0];
    modelSelect.replaceChildren();
    if (first) modelSelect.appendChild(first);
    (o.models || []).forEach(id => {
      const opt = document.createElement("option");
      opt.value = id;
      opt.textContent = id;
      modelSelect.appendChild(opt);
    });
    modelSelect.value = uaState.model || "";
  }
  const saAgent = document.getElementById("saAgent");
  if (saAgent) {
    const first = saAgent.options[0];
    saAgent.replaceChildren();
    if (first) saAgent.appendChild(first);
    (o.agents || []).forEach(a => {
      const opt = document.createElement("option");
      opt.value = a.id;
      opt.textContent = a.label + (a.sub ? " · " + a.sub : "");
      saAgent.appendChild(opt);
    });
    saAgent.value = secState.agent || "";
  }
  return insOptions;
}

// =====================================================================================
// Dashboard
// =====================================================================================

// The selected range for the overview's metrics; the 30-day chart stays fixed.
let dbState = { period: remembered("superagent.db.period", "3") || "3" };

async function loadDashboard() {
  const d = await insFetch("/api/v1/admin/dashboard?period=" + encodeURIComponent(dbState.period));
  if (!d) return false;
  dbRenderCards(d);
  dbRenderBars(d.daily30 || []);
  dbRenderStack(d.bySource || []);
  dbRenderRank("dbModels", (d.topModels || []).map(m => ({ key: m.key, label: insSourceLabel(m.key), sub: insPct(m.share), costUsd: m.costUsd })), m => {
    uaState.tab = "models"; uaState.model = m.key; setView("usage-analytics"); showUaTab("models");
  });
  dbRenderRank("dbPeople", (d.topPeople || []).map(p => ({ label: p.label, sub: p.sub, key: p.key, costUsd: p.costUsd })), p => {
    uaState.tab = "people"; uaState.peopleGroup = "user"; uaState.user = p.key; setView("usage-analytics"); showUaTab("people");
  });
  dbRenderRank("dbAgents", (d.topAgents || []).map(a => ({
    label: a.kind === "task" ? "#" + String(a.key).slice(0, 4) + " " + a.label
      : a.kind === "project" ? L("db.kindProject") + " · " + a.label : a.label,
    sub: a.kind === "task" ? L("db.kindTask") : a.kind === "project" ? L("db.kindProject") : a.sub,
    key: a.key, kind: a.kind, costUsd: a.costUsd,
  })), a => {
    if (a.kind === "task") { location.hash = "#tasks/" + encodeURIComponent(a.key); return; }
    uaState.tab = "agents"; uaState.project = a.kind === "project" ? a.key : ""; setView("usage-analytics"); showUaTab("agents");
  });
  dbRenderActivity(d.activity || {}, d.alerts || []);
  dbRenderAlerts(d.alerts || []);
  return true;
}

function dbRenderCards(d) {
  const s = d.spend || {}, a = d.activity || {};
  const box = document.getElementById("dbCards");
  const card = (label, value, small, delta) => {
    const c = insEl("div", "db-card db-kpi");
    c.appendChild(insEl("div", "db-k", label));
    const v = insEl("div", "db-v");
    v.appendChild(document.createTextNode(value));
    if (small) v.appendChild(insEl("small", null, small));
    c.appendChild(v);
    if (delta) c.appendChild(delta);
    return c;
  };
  box.replaceChildren(
    card(L("db.spend"), insMoney(s.costUsd), null, insDelta(s.costUsd || 0, s.previousUsd, "db.vsPrevPeriod")),
    card(L("db.tokens"), insShortTokens(s.totalTokens), null, insDelta(s.totalTokens || 0, s.previousTokens, "db.vsPrevPeriod")),
    card(L("db.activeAgents"), String(a.activeAgents || 0), " / " + L("db.peopleUsing", { n: a.activePeople || 0 })),
    card(L("db.turnsTasks"), insNum(a.chatReplies), " · " + L("db.tasksCount", { n: a.tasks || 0 }))
  );
}

function dbRenderBars(days) {
  const bars = document.getElementById("dbBars");
  const axis = document.getElementById("dbAxis");
  const max = Math.max(0.0001, ...days.map(d => d.costUsd || 0));
  bars.replaceChildren(...days.map((d, i) => {
    const bar = document.createElement("i");
    const h = Math.max(2, (d.costUsd || 0) / max * 100);
    bar.style.height = h + "%";
    bar.title = d.date + " · " + insMoney(d.costUsd);
    if (i === days.length - 1) bar.classList.add("is-today");
    else if (i === days.length - 2) bar.classList.add("is-yday");
    return bar;
  }));
  axis.replaceChildren();
  if (days.length) {
    const first = insEl("span", null, days[0].date.slice(5));
    const mid = insEl("span", null, days[Math.floor(days.length / 2)].date.slice(5));
    const yday = insEl("span", null, days.length > 1 ? L("db.yesterday") : "");
    const today = insEl("span", null, L("db.todayShort"));
    axis.append(first, mid, yday, today);
  }
}

function dbRenderStack(slices) {
  const stack = document.getElementById("dbStack");
  const legend = document.getElementById("dbLegend");
  stack.replaceChildren();
  legend.replaceChildren();
  slices.slice(0, 4).forEach(s => {
    const color = chartSourceColor(s.key);
    const seg = document.createElement("i");
    seg.style.width = Math.max(0, s.share * 100) + "%";
    seg.style.background = color;
    seg.title = insSourceLabel(s.key) + " · " + insMoney(s.costUsd) + " · " + insPct(s.share);
    stack.appendChild(seg);
    const item = insEl("span", null, insSourceLabel(s.key) + " " + insPct(s.share));
    item.style.setProperty("--c", color);
    legend.appendChild(item);
  });
  if (!slices.length) {
    stack.appendChild(insEl("i", null, ""));
    legend.appendChild(insEl("span", null, L("db.noSpend")));
  }
}

function dbRenderRank(id, items, onClick) {
  const box = document.getElementById(id);
  box.replaceChildren();
  if (!items.length) {
    box.appendChild(insEl("p", "admin__empty", L("db.noSpend")));
    return;
  }
  const max = Math.max(0.0001, ...items.map(i => i.costUsd || 0));
  items.forEach((it, i) => {
    const n = insEl("span", "db-rank__n", String(i + 1));
    const nm = insEl("span", "db-rank__nm");
    const name = insEl("span", "db-rank__name", it.label);
    const bar = insEl("span", "db-rank__bar");
    const fill = document.createElement("i");
    fill.style.width = Math.max(2, (it.costUsd || 0) / max * 100) + "%";
    bar.appendChild(fill);
    nm.append(name, bar);
    if (it.sub) nm.appendChild(insEl("span", "db-rank__sub", it.sub));
    const amt = insEl("span", "db-rank__amt", insMoney(it.costUsd));
    if (onClick) {
      [n, nm, amt].forEach(el => { el.classList.add("is-clickable"); el.addEventListener("click", () => onClick(it)); });
    }
    box.append(n, nm, amt);
  });
}

function dbRenderActivity(a, alerts) {
  const box = document.getElementById("dbActivity");
  const card = (label, value, small, sub) => {
    const c = insEl("div", "db-card db-kpi");
    c.appendChild(insEl("div", "db-k", label));
    const v = insEl("div", "db-v");
    v.appendChild(document.createTextNode(value));
    if (small) v.appendChild(insEl("small", null, small));
    c.appendChild(v);
    if (sub) c.appendChild(sub);
    return c;
  };
  const writable = Object.entries(a.writesBySystem || {})
    .map(([k, n]) => insSystemLabel(k) + " " + n).join(" · ");
  const blockedSub = insEl("span", "db-flat", L("db.vsPrevN", { n: a.blockedPrevious || 0 }));
  const high = (alerts || []).filter(x => x.severity === "high").length;
  box.replaceChildren(
    card(L("db.externalWrites"), insNum(a.externalWrites), null, insEl("span", "db-flat", writable || L("db.noneYet"))),
    card(L("db.blockedOps"), insNum(a.blockedOps), null, blockedSub),
    card(L("db.deniedOps"), insNum(a.deniedOps)),
    card(L("db.needsYou"), String((alerts || []).length), null,
      high ? insEl("span", "db-up", L("db.highCount", { n: high })) : null)
  );
}

function dbRenderAlerts(alerts) {
  const box = document.getElementById("dbAlerts");
  box.replaceChildren();
  if (!alerts.length) {
    box.appendChild(insEl("p", "admin__empty", L("db.allQuiet")));
    return;
  }
  alerts.forEach(a => {
    const row = insEl("div", "db-al");
    const sev = a.severity === "high" ? L("db.sevHigh") : a.severity === "medium" ? L("db.sevMedium") : L("db.sevLow");
    row.appendChild(insEl("span", "db-sev db-sev--" + a.severity, sev));
    const text = insEl("div", "db-al__text");
    text.appendChild(insEl("div", null, a.title));
    text.appendChild(insEl("span", "db-al__detail", a.detail || ""));
    row.appendChild(text);
    row.appendChild(insLink(L("db.view"), () => insOpenTarget(a.target)));
    box.appendChild(row);
  });
}

function insOpenTarget(target) {
  if (!target) return;
  const [view, qs] = target.split("?");
  const params = new URLSearchParams(qs || "");
  if (view === "usage-people") {
    uaState.tab = "people"; uaState.peopleGroup = "user"; uaState.user = params.get("user") || "";
    setView("usage-analytics"); ensureUaOptionsApplied(); showUaTab("people");
  } else if (view === "usage-agents") {
    uaState.tab = "agents"; uaState.agent = params.get("agent") || "";
    setView("usage-analytics"); ensureUaOptionsApplied(); showUaTab("agents");
  } else if (view === "security-actions") {
    secState.tab = "actions";
    secState.system = params.get("system") || "";
    secState.agent = params.get("agent") || "";
    secState.outcome = params.get("outcome") || "";
    secState.actionsMode = secState.outcome === "blocked" || secState.outcome === "denied" ? "all" : "writes";
    setView("security-analytics"); syncSecFilters(); showSaTab("actions");
  } else if (view === "security-confirmations") {
    secState.tab = "confirm";
    setView("security-analytics"); showSaTab("confirm");
  } else if (view === "audit") {
    secState.tab = "audit";
    setView("security-analytics"); showSaTab("audit");
    if (typeof auEl !== "undefined" && auEl.action) { auEl.action.value = params.get("action") || ""; auditPageNo = 1; loadAudit(); }
  }
}
function ensureUaOptionsApplied() {
  const s = document.getElementById("uaUser");
  if (s && insOptions) { s.value = uaState.user || ""; document.getElementById("uaDept").value = uaState.dept || ""; document.getElementById("uaAgent").value = uaState.agent || ""; document.getElementById("uaModel").value = uaState.model || ""; }
}

// =====================================================================================
// Usage analytics
// =====================================================================================

let uaState = {
  period: remembered("superagent.ua.period", "7") || "7", from: "", to: "",
  tab: "overview", peopleGroup: "user", page: 1,
  user: "", dept: "", agent: "", model: "", project: "",
};

function uaParams() {
  const p = new URLSearchParams();
  if (uaState.period === "custom") {
    if (uaState.from) p.set("from", new Date(uaState.from + "T00:00:00").toISOString());
    if (uaState.to) p.set("to", new Date(new Date(uaState.to + "T00:00:00").getTime() + 86400000).toISOString());
  } else {
    p.set("period", uaState.period);
  }
  ["user", "dept", "agent", "model"].forEach(k => { if (uaState[k]) p.set(k, uaState[k]); });
  return p;
}

const UA_TABS = ["overview", "people", "agents", "tasks", "models", "detail"];
function showUaTab(tab) {
  if (!UA_TABS.includes(tab)) tab = "overview";
  uaState.tab = tab;
  if (currentView === "usage-analytics") setDetailHash("usage-analytics", tab);
  const tabs = document.getElementById("uaTabs");
  tabs.querySelectorAll("[data-ua-tab]").forEach(b => {
    const on = b.dataset.uaTab === tab;
    b.classList.toggle("is-active", on);
    b.setAttribute("aria-selected", String(on));
  });
  document.querySelector('[data-pane="usage-analytics"]').querySelectorAll("[data-ua-panel]").forEach(p => {
    p.hidden = p.dataset.uaPanel !== tab;
  });
  loadUaTab(tab);
}
function loadUsageAnalytics(pendingDetail) {
  uaSyncControls();
  insEnsureOptions().then(() => { uaSyncControls(); });
  if (pendingDetail && UA_TABS.includes(pendingDetail)) uaApplyTab(pendingDetail);
  else showUaTab(uaState.tab || "overview");
}
function uaApplyTab(tab) {
  if (!UA_TABS.includes(tab)) return;
  uaState.tab = tab;
  const tabs = document.getElementById("uaTabs");
  if (tabs) {
    tabs.querySelectorAll("[data-ua-tab]").forEach(b => {
      const on = b.dataset.uaTab === tab;
      b.classList.toggle("is-active", on);
      b.setAttribute("aria-selected", String(on));
    });
    document.querySelector('[data-pane="usage-analytics"]').querySelectorAll("[data-ua-panel]").forEach(p => {
      p.hidden = p.dataset.uaPanel !== tab;
    });
    loadUaTab(tab);
  }
}
function uaSyncControls() {
  const period = document.getElementById("uaPeriod");
  if (period) {
    period.value = uaState.period;
    document.getElementById("uaFromField").hidden = uaState.period !== "custom";
    document.getElementById("uaToField").hidden = uaState.period !== "custom";
    if (uaState.from) document.getElementById("uaFrom").value = uaState.from;
    if (uaState.to) document.getElementById("uaTo").value = uaState.to;
  }
  ["uaUser:user", "uaDept:dept", "uaAgent:agent", "uaModel:model"].forEach(pair => {
    const [id, key] = pair.split(":");
    const el = document.getElementById(id);
    if (el) el.value = uaState[key] || "";
  });
  document.querySelectorAll("#uaPeopleGroup [data-group]").forEach(b => {
    b.classList.toggle("is-active", b.dataset.group === uaState.peopleGroup);
  });
}
function loadUaTab(tab) {
  if (tab === "overview") uaLoadOverview();
  else if (tab === "people") uaLoadPeople();
  else if (tab === "agents") uaLoadAgents();
  else if (tab === "tasks") uaLoadTasks();
  else if (tab === "models") uaLoadModels();
  else if (tab === "detail") uaLoadDetail();
}
async function uaReload() { uaState.page = 1; loadUaTab(uaState.tab || "overview"); }

function uaStatCard(label, value, small, sub) {
  const c = insEl("div", "stat-card");
  c.appendChild(insEl("span", "stat-card__value", value));
  c.appendChild(insEl("span", "stat-card__label", label));
  if (small) c.appendChild(insEl("span", "stat-card__sub", small));
  if (sub) c.appendChild(sub);
  return c;
}

function uaTrend(title, points, labelFn) {
  const card = insEl("section", "db-card");
  card.appendChild(insEl("h3", "db-card__title", title));
  if (!points.length) {
    card.appendChild(insEl("p", "admin__empty", L("ua.noRows")));
    return card;
  }
  const chart = insEl("div", "db-trend");
  const max = Math.max(0.0001, ...points.map(p => p.costUsd || 0));
  const step = Math.max(1, Math.ceil(points.length / 8)); // 30/90 days: label about 8 bars, not all
  points.forEach((p, i) => {
    const col = insEl("div", "db-trend__col");
    col.title = p.key + " · " + insMoney(p.costUsd);
    const bar = document.createElement("i");
    bar.style.height = Math.max(2, (p.costUsd || 0) / max * 100) + "%";
    col.appendChild(bar);
    const show = i === 0 || i === points.length - 1 || (i % step === 0 && points.length - 1 - i >= step);
    col.appendChild(insEl("span", "db-trend__label", show && labelFn ? labelFn(p.key) : ""));
    chart.appendChild(col);
  });
  card.appendChild(chart);
  return card;
}

async function uaLoadOverview() {
  const box = document.getElementById("uaOverview");
  box.replaceChildren(insEl("p", "admin__empty", L("common.loading") || "…"));
  const d = await insFetch("/api/v1/admin/usage/summary?" + uaParams());
  if (!d) { box.replaceChildren(insEmpty(L("ua.loadFailed"))); return; }
  const cards = insEl("div", "stat-cards");
  const prev = d.previous ? d.previous.costUsd : null;
  cards.appendChild(uaStatCard(L("ua.spend"), insMoney(d.total.costUsd), null,
    insDelta(d.total.costUsd || 0, prev, "ua.vsPrev")));
  cards.appendChild(uaStatCard(L("ua.cacheHit"), insPct(d.cacheHitRate),
    d.cacheSavingsUsd != null ? L("ua.cacheSaved", { value: insMoney(d.cacheSavingsUsd) }) : null));
  cards.appendChild(uaStatCard(L("ua.tokens"), insShortTokens(d.total.total || 0),
    L("ua.tokenSplit", { input: insShortTokens(d.input), read: insShortTokens(d.cacheRead),
      write: insShortTokens(d.cacheWrite), output: insShortTokens(d.output) })));
  const tc = d.taskCounts || { created: 0, done: 0, failed: 0 };
  cards.appendChild(uaStatCard(L("ua.tasks"), insNum(tc.created),
    L("ua.tasksSub", { done: tc.done, failed: tc.failed })));
  box.replaceChildren(cards);

  const hourly = (d.byHour || []).length > 0;
  const points = hourly ? d.byHour : (d.byDay || []);
  box.appendChild(uaTrend(hourly ? L("ua.trendHour") : L("ua.trendDay"), points, k => {
    if (hourly) return k.slice(11, 16);
    return k.slice(5);
  }));

  // Panels keep their own row: never mixed with the chart, so their heights line up with each other.
  const panels = insEl("div", "db-grid db-grid--2");
  const sources = insEl("section", "db-card");
  sources.appendChild(insEl("h3", "db-card__title", L("ua.bySource")));
  const totalCost = d.total.costUsd || 0;
  (d.bySource || []).forEach(s => {
    const row = insEl("div", "db-row");
    const name = insEl("span", "db-row__name", insSourceLabel(s.key));
    name.title = name.textContent;
    row.appendChild(name);
    const bar = insEl("span", "db-row__bar");
    const fill = document.createElement("i");
    fill.style.width = (totalCost > 0 ? (s.costUsd || 0) / totalCost * 100 : 0) + "%";
    fill.style.background = chartSourceColor(s.key);
    bar.appendChild(fill);
    row.appendChild(bar);
    row.appendChild(insEl("span", "db-row__amt", insMoney(s.costUsd) + " · " + insPct(totalCost > 0 ? (s.costUsd || 0) / totalCost : 0)));
    sources.appendChild(row);
  });
  const models = insEl("section", "db-card");
  models.appendChild(insEl("h3", "db-card__title", L("ua.byModelTitle")));
  (d.byModel || []).forEach(s => {
    const row = insEl("div", "db-row db-row--model");
    const name = insEl("span", "db-row__name", s.key || "—");
    name.title = name.textContent;
    row.appendChild(name);
    row.appendChild(insEl("span", "db-row__amt", insMoney(s.costUsd) + " · " + insNum(s.runs) + " " + L("ua.runs")));
    models.appendChild(row);
  });
  panels.append(sources, models);
  box.appendChild(panels);
}

function uaSparkline(values) {
  const box = insEl("span", "ins-spark");
  const max = Math.max(0.0001, ...(values || []).map(v => v || 0));
  (values || []).forEach((v, i) => {
    const bar = document.createElement("i");
    bar.style.height = Math.max(2, (v || 0) / max * 100) + "%";
    bar.title = insMoney(v);
    box.appendChild(bar);
  });
  return box;
}

async function uaLoadPeople() {
  const box = document.getElementById("uaPeople");
  box.replaceChildren(insEmpty(L("common.loading") || "…"));
  const p = new URLSearchParams(uaParams());
  p.set("group", uaState.peopleGroup);
  const d = await insFetch("/api/v1/admin/usage/people?" + p);
  if (!d) { box.replaceChildren(insEmpty(L("ua.loadFailed"))); return; }
  const headers = [
    { label: uaState.peopleGroup === "dept" ? L("ua.dept") : L("ua.person") },
    { label: L("ua.dept"), num: false },
    { label: L("ua.spend"), num: true },
    { label: L("ua.vsPrev"), num: true },
    { label: L("ua.last7"), num: false },
    { label: L("ua.quota"), num: false },
    { label: L("ua.where"), num: false },
    { label: "", num: false },
  ];
  if (uaState.peopleGroup === "dept") headers[1] = { label: "", num: false };
  const rows = (d.items || []).map(it => {
    const name = insEl("span", null, it.name || it.key);
    if (it.dept && uaState.peopleGroup === "user") name.title = it.dept;
    const delta = insDelta(it.costUsd || 0, it.previousUsd, "ua.vsPrevShort");
    let quota = insEl("span", null, "—");
    if (it.quotaPct != null) quota = insPill(Math.round(it.quotaPct) + "%", it.quotaPct >= 100 ? "ins-pill--x" : it.quotaPct >= 80 ? "ins-pill--w" : "");
    const sources = (it.bySource || []).slice(0, 2).map(s => {
      const share = it.costUsd ? (s.costUsd || 0) / it.costUsd : 0;
      return insSourceLabel(s.key) + " " + insPct(share);
    }).join(" · ");
    const detail = insLink(L("ua.detail"), () => {
      if (uaState.peopleGroup === "dept") { uaState.dept = it.key; uaState.user = ""; }
      else { uaState.user = it.key; }
      uaSyncControls();
      showUaTab("detail");
    });
    return [name, uaState.peopleGroup === "dept" ? null : (it.dept || "—"), insMoney(it.costUsd), delta,
      uaSparkline(it.daily), quota, sources || "—", detail];
  });
  box.replaceChildren(insTable(headers, rows, { empty: L("ua.noRows") }));
}

async function uaLoadAgents() {
  const box = document.getElementById("uaAgents");
  box.replaceChildren(insEmpty(L("common.loading") || "…"));
  const d = await insFetch("/api/v1/admin/usage/agents?" + uaParams());
  if (!d) { box.replaceChildren(insEmpty(L("ua.loadFailed"))); return; }
  const agentRows = (d.agents || []).map(a => [
    a.name || a.key || L("ua.system"), a.ownerName || "—",
    a.kind === "superagent" ? insPill(L("ua.superAgent")) : a.kind === "system" ? insPill(L("ua.system")) : insPill(L("ua.agent")),
    insMoney(a.costUsd), insNum(a.runs), insNum(a.replies), a.avgPerReply == null ? "—" : insMoney(a.avgPerReply, 4),
  ]);
  const projectRows = (d.projects || []).map(p => [
    p.name || p.key, insMoney(p.costUsd), insNum(p.runs), insNum(p.replies),
    p.avgPerReply == null ? "—" : insMoney(p.avgPerReply, 4),
  ]);
  const hash = insEl("div", "ins-section-head", L("ua.total") + " " + insMoney(d.costUsd));
  const a1 = insTable([L("ua.agent"), L("ua.owner"), L("ua.kind"), { label: L("ua.spend"), num: true },
    { label: L("ua.runs"), num: true }, { label: L("ua.replies"), num: true }, { label: L("ua.avgPerReply"), num: true }],
    agentRows, { empty: L("ua.noRows") });
  const a2 = insTable([L("ua.project"), { label: L("ua.spend"), num: true }, { label: L("ua.runs"), num: true },
    { label: L("ua.replies"), num: true }, { label: L("ua.avgPerReply"), num: true }], projectRows, { empty: L("ua.noRows") });
  const sec1 = insEl("section", "db-card");
  sec1.appendChild(insEl("h3", "db-card__title", L("ua.agentsTitle")));
  sec1.appendChild(a1);
  const sec2 = insEl("section", "db-card");
  sec2.appendChild(insEl("h3", "db-card__title", L("ua.projectsTitle")));
  sec2.appendChild(a2);
  box.replaceChildren(hash, sec1, sec2);
}

async function uaLoadTasks() {
  const box = document.getElementById("uaTasks");
  box.replaceChildren(insEmpty(L("common.loading") || "…"));
  const p = new URLSearchParams(uaParams());
  p.set("limit", "20");
  const d = await insFetch("/api/v1/admin/usage/tasks?" + p);
  if (!d) { box.replaceChildren(insEmpty(L("ua.loadFailed"))); return; }
  const rows = (d.items || []).map(t => {
    const a = document.createElement("a");
    a.href = "#tasks/" + encodeURIComponent(t.taskId);
    a.textContent = t.title || t.taskId;
    return [a, t.userName || t.user || "—", t.status || "—", insMoney(t.costUsd), insNum(t.runs),
      (t.models || []).length ? usModels(t.models) : "—", L("ua.durationMin", { n: Math.round(t.durationMs || 0) / 60000 })];
  });
  box.replaceChildren(insTable([L("ua.task"), L("ua.person"), L("ua.status"), { label: L("ua.spend"), num: true },
    { label: L("ua.runs"), num: true }, L("ua.models"), { label: L("ua.duration"), num: true }], rows, { empty: L("ua.noRows") }));
}

async function uaLoadModels() {
  const box = document.getElementById("uaModels");
  box.replaceChildren(insEmpty(L("common.loading") || "…"));
  const d = await insFetch("/api/v1/admin/usage/models?" + uaParams());
  if (!d) { box.replaceChildren(insEmpty(L("ua.loadFailed"))); return; }
  const tierNames = { basic: L("ua.tierBasic"), standard: L("ua.tierStandard"), advanced: L("ua.tierAdvanced"), other: L("ua.tierOther") };
  const tierRows = (d.tiers || []).map(t => [
    tierNames[t.tier] || t.tier, insMoney(t.costUsd), insNum(t.runs), insPct(t.share),
  ]);
  const modelRows = (d.items || []).map(m => [
    m.model || "—", tierNames[m.tier] || m.tier, insMoney(m.costUsd), insNum(m.runs), insPct(m.share),
    m.avgCostUsd == null ? "—" : insMoney(m.avgCostUsd, 4), insShortTokens(m.totalTokens),
  ]);
  const sec1 = insEl("section", "db-card");
  sec1.appendChild(insEl("h3", "db-card__title", L("ua.tiersTitle")));
  sec1.appendChild(insTable([L("ua.tier"), { label: L("ua.spend"), num: true }, { label: L("ua.runs"), num: true },
    { label: L("ua.share"), num: true }], tierRows, { empty: L("ua.noRows") }));
  const sec2 = insEl("section", "db-card");
  sec2.appendChild(insEl("h3", "db-card__title", L("ua.modelsTitle")));
  sec2.appendChild(insTable([L("ua.model"), L("ua.tier"), { label: L("ua.spend"), num: true }, { label: L("ua.runs"), num: true },
    { label: L("ua.share"), num: true }, { label: L("ua.avgCost"), num: true }, { label: L("ua.tokens"), num: true }],
    modelRows, { empty: L("ua.noRows") }));
  box.replaceChildren(sec1, sec2);
}

async function uaLoadDetail() {
  const box = document.getElementById("uaDetail");
  box.replaceChildren(insEmpty(L("common.loading") || "…"));
  const p = new URLSearchParams(uaParams());
  p.set("page", String(uaState.page || 1));
  p.set("size", "50");
  const d = await insFetch("/api/v1/admin/usage/detail?" + p);
  if (!d) { box.replaceChildren(insEmpty(L("ua.loadFailed"))); return; }
  const rows = (d.items || []).map(r => {
    let task = "—";
    if (r.taskId) {
      task = document.createElement("a");
      task.href = "#tasks/" + encodeURIComponent(r.taskId);
      task.textContent = r.taskId.slice(0, 8);
    }
    return [insTime(r.at, true), r.user || "—", insSourceLabel(r.source), r.agentName || r.agentId || "—",
      r.model || "—", insShortTokens(r.input), insShortTokens(r.cacheRead), insShortTokens(r.cacheWrite),
      insShortTokens(r.output), insMoney4(r.costUsd), task];
  });
  box.replaceChildren(insTable([L("ua.time"), L("ua.person"), L("ua.source"), L("ua.agent"), L("ua.model"),
    { label: L("ua.input"), num: true }, { label: L("ua.cacheRead"), num: true }, { label: L("ua.cacheWrite"), num: true },
    { label: L("ua.output"), num: true }, { label: L("ua.spend"), num: true }, L("ua.task")], rows,
    { empty: L("ua.noRows") }));
  const pages = Math.max(1, Math.ceil((d.total || 0) / (d.size || 50)));
  const pager = document.getElementById("uaDetailPager");
  pager.hidden = pages <= 1;
  document.getElementById("uaDetailInfo").textContent = L("ua.pager", { total: d.total, page: d.page, pages });
  document.getElementById("uaDetailPrev").disabled = d.page <= 1;
  document.getElementById("uaDetailNext").disabled = d.page >= pages;
}
function insMoney4(v) { return insMoney(v, 4); }

// =====================================================================================
// Security analytics
// =====================================================================================

let secState = {
  period: "today", system: "", agent: "", outcome: "", tab: "overview",
  actionsMode: "writes", page: 1, sortKey: "blocked", sortDir: -1,
};

const SA_TABS = ["overview", "actions", "blocked", "confirm", "audit"];
function secQuery(extra) {
  const p = new URLSearchParams();
  p.set("period", secState.period);
  if (extra && extra.system && secState.system) p.set("system", secState.system);
  if (extra && extra.agent && secState.agent) p.set("agent", secState.agent);
  return p;
}
function showSaTab(tab) {
  if (!SA_TABS.includes(tab)) tab = "overview";
  secState.tab = tab;
  if (currentView === "security-analytics") setDetailHash("security-analytics", tab);
  const tabs = document.getElementById("saTabs");
  if (!tabs) return;
  tabs.querySelectorAll("[data-sa-tab]").forEach(b => {
    const on = b.dataset.saTab === tab;
    b.classList.toggle("is-active", on);
    b.setAttribute("aria-selected", String(on));
  });
  document.querySelector('[data-pane="security-analytics"]').querySelectorAll("[data-sa-panel]").forEach(p => {
    p.hidden = p.dataset.saPanel !== tab;
  });
  loadSaTab(tab);
}
function syncSecFilters() {
  ["saPeriod:period", "saSystem:system", "saAgent:agent", "saOutcome:outcome"].forEach(pair => {
    const [id, key] = pair.split(":");
    const el = document.getElementById(id);
    if (el) el.value = secState[key] || "";
  });
}
function loadSecurityAnalytics(pendingDetail) {
  syncSecFilters();
  insEnsureOptions().then(() => { const el = document.getElementById("saAgent"); if (el) el.value = secState.agent || ""; });
  if (pendingDetail && SA_TABS.includes(pendingDetail)) {
    secState.tab = pendingDetail;
    const tabs = document.getElementById("saTabs");
    if (tabs) {
      tabs.querySelectorAll("[data-sa-tab]").forEach(b => {
        const on = b.dataset.saTab === pendingDetail;
        b.classList.toggle("is-active", on);
        b.setAttribute("aria-selected", String(on));
      });
      document.querySelector('[data-pane="security-analytics"]').querySelectorAll("[data-sa-panel]").forEach(p => {
        p.hidden = p.dataset.saPanel !== pendingDetail;
      });
      loadSaTab(pendingDetail);
    }
  } else {
    showSaTab(secState.tab || "overview");
  }
}
function loadSaTab(tab) {
  if (tab === "overview") saLoadOverview();
  else if (tab === "actions") saLoadActions();
  else if (tab === "blocked") saLoadBlocked();
  else if (tab === "confirm") saLoadConfirm();
  else if (tab === "audit") {
    if (typeof renderAuditChrome === "function") renderAuditChrome();
    if (typeof loadAudit === "function") loadAudit();
  }
}
function saReload() { loadSaTab(secState.tab || "overview"); }

function saAgentLink(agentId, name) {
  if (!agentId) return document.createTextNode(name || "—");
  const a = document.createElement("a");
  a.href = "#";
  a.className = "link-btn";
  a.textContent = name || agentId;
  a.addEventListener("click", e => { e.preventDefault(); e.stopPropagation(); saOpenProfile(agentId); });
  return a;
}
function saOutcomePill(outcome) {
  const map = { ok: ["sa.ocOk", "ins-pill--ok"], failed: ["sa.ocFailed", "ins-pill--w"], denied: ["sa.ocDenied", "ins-pill--x"],
    blocked: ["sa.ocBlocked", "ins-pill--x"], confirmed: ["sa.ocConfirmed", "ins-pill--w"] };
  const [key, cls] = map[outcome] || [outcome || "—", ""];
  const text = map[outcome] ? L(key) : (outcome || "—");
  return insPill(text, cls);
}
function saSystemLabel(system) {
  const k = "sa.sys." + system;
  const v = L(k);
  return v === k ? (system || "—") : v;
}

async function saLoadOverview() {
  const box = document.getElementById("saOverview");
  box.replaceChildren(insEmpty(L("common.loading") || "…"));
  const p = secQuery({ system: false, agent: true });
  if (secState.agent) p.set("agent", secState.agent);
  const d = await insFetch("/api/v1/admin/security/agents?" + p);
  if (!d) { box.replaceChildren(insEmpty(L("ua.loadFailed"))); return; }
  const headers = [
    L("ua.agent"), L("sa.owner"), { label: L("sa.collaborators"), num: true },
    { label: L("sa.turns"), num: true, sortKey: "turns", onSort: saSort }, { label: L("sa.tasks"), num: true },
    { label: L("sa.reads"), num: true }, { label: L("sa.writes"), num: true, sortKey: "externalWrites", onSort: saSort },
    { label: L("sa.blocked"), num: true, sortKey: "blocked", onSort: saSort }, { label: L("sa.failed"), num: true },
    { label: L("sa.confirmed"), num: true }, { label: L("ua.spend"), num: true },
    { label: L("sa.lastActivity"), num: false },
  ];
  const sorted = [...(d.items || [])].sort((x, y) => {
    const k = secState.sortKey;
    const vx = x[k] || 0, vy = y[k] || 0;
    return (vx - vy) * secState.sortDir;
  }).map(a => [
    saAgentLink(a.agentId, a.name), a.ownerName || a.owner || "—",
    a.status === "SUSPENDED" ? insPill(L("sa.suspendedTag"), "ins-pill--x") : String(a.collaborators || 0),
    insNum(a.turns), insNum(a.tasks), insNum(a.externalReads), insNum(a.externalWrites),
    a.blocked ? insPill(String(a.blocked), "ins-pill--x") : "0", insNum(a.failed), insNum(a.confirmed),
    insMoney(a.costUsd), a.lastActivity ? insTime(a.lastActivity, true) : "—",
  ]);
  const wrap = insEl("div");
  wrap.appendChild(insTable(headers, sorted, { empty: L("sa.noAgents") }));
  if (d.dropped) wrap.appendChild(insEl("p", "admin__sub", L("sa.dropped", { n: insNum(d.dropped) })));
  box.replaceChildren(wrap);
}
function saSort(key) {
  if (secState.sortKey === key) secState.sortDir = -secState.sortDir;
  else { secState.sortKey = key; secState.sortDir = -1; }
  saLoadOverview();
}

async function saLoadActions() {
  const box = document.getElementById("saActions");
  box.replaceChildren(insEmpty(L("common.loading") || "…"));
  const p = secQuery({ system: true, agent: true });
  p.set("page", String(secState.page || 1));
  p.set("size", "50");
  if (secState.actionsMode === "writes") p.set("access", "write");
  if (secState.outcome) p.set("outcome", secState.outcome);
  document.getElementById("saWritesOnly").classList.toggle("is-active", secState.actionsMode === "writes");
  document.getElementById("saAllActions").classList.toggle("is-active", secState.actionsMode === "all");
  const d = await insFetch("/api/v1/admin/security/actions?" + p);
  if (!d) { box.replaceChildren(insEmpty(L("ua.loadFailed"))); return; }
  const rows = (d.items || []).map(a => {
    const source = a.taskId ? (() => {
      const link = document.createElement("a");
      link.href = "#tasks/" + encodeURIComponent(a.taskId);
      link.textContent = L("sa.fromTask") + " #" + a.taskId.slice(0, 4);
      return link;
    })() : (a.runKind ? document.createTextNode(insRunKindLabel(a.runKind)) : "—");
    return [insTime(a.at, true), saAgentLink(a.agentId, a.agentName || a.agentId || L("ua.system")),
      a.userName || a.userId || "—", saSystemLabel(a.system), (a.tool || "—") + (a.access === "read" ? " · " + L("sa.read") : " · " + L("sa.write")),
      a.target || "—", saOutcomePill(a.outcome), a.reason || "—", source];
  });
  box.replaceChildren(insTable([L("ua.time"), L("ua.agent"), L("ua.person"), L("sa.system"), L("sa.operation"),
    L("sa.target"), L("sa.result"), L("sa.reason"), L("sa.source")], rows, { empty: L("sa.noActions") }));
  const pages = Math.max(1, Math.ceil((d.total || 0) / (d.size || 50)));
  const pager = document.getElementById("saActionsPager");
  pager.hidden = pages <= 1;
  document.getElementById("saActionsInfo").textContent = L("ua.pager", { total: d.total, page: d.page, pages });
  document.getElementById("saActionsPrev").disabled = d.page <= 1;
  document.getElementById("saActionsNext").disabled = d.page >= pages;
}

async function saLoadBlocked() {
  const box = document.getElementById("saBlocked");
  box.replaceChildren(insEmpty(L("common.loading") || "…"));
  const outcomes = secState.outcome === "blocked" || secState.outcome === "denied"
    ? [secState.outcome] : ["blocked", "denied"];
  const all = [];
  for (const outcome of outcomes) {
    const p = secQuery({ system: true, agent: true });
    p.set("outcome", outcome);
    p.set("size", "200");
    const d = await insFetch("/api/v1/admin/security/actions?" + p);
    if (d) all.push(...(d.items || []));
  }
  const groups = new Map();
  all.forEach(a => {
    const key = [a.agentId || "", a.system || "", a.tool || "", a.outcome, a.reason || ""].join("|");
    const g = groups.get(key);
    if (g) { g.count++; if (a.at > g.at) g.at = a.at; }
    else groups.set(key, { agentId: a.agentId, agentName: a.agentName, system: a.system, tool: a.tool, outcome: a.outcome, reason: a.reason, count: 1, at: a.at });
  });
  const rows = [...groups.values()].sort((x, y) => y.count - x.count).map(g => [
    saAgentLink(g.agentId, g.agentName || g.agentId || L("ua.system")), saSystemLabel(g.system),
    g.tool || "—", saOutcomePill(g.outcome), g.reason || "—", insNum(g.count), insTime(g.at, true),
  ]);
  box.replaceChildren(insTable([L("ua.agent"), L("sa.system"), L("sa.tool"), L("sa.result"), L("sa.reason"),
    { label: L("sa.count"), num: true }, L("sa.lastAt")], rows, { empty: L("sa.noBlocked") }));
}

async function saLoadConfirm() {
  const box = document.getElementById("saConfirm");
  box.replaceChildren(insEmpty(L("common.loading") || "…"));
  const p = new URLSearchParams();
  p.set("period", secState.period);
  const d = await insFetch("/api/v1/admin/security/confirmations?" + p);
  if (!d) { box.replaceChildren(insEmpty(L("ua.loadFailed"))); return; }
  const proxyRows = (d.proxy || []).map(r => [
    insTime(r.at, true), r.ownerName || r.owner || "—", r.type || "—", r.objectName || r.objectId || "—",
    r.reason || "—", r.revocable ? L("sa.revocable") : "—",
    r.status === "revoked" ? insPill(L("sa.revoked"), "ins-pill--w") : insPill(L("sa.confirmedTag"), "ins-pill--ok"),
  ]);
  const handRows = (d.handovers || []).map(h => {
    const link = document.createElement("a");
    link.href = "#tasks/" + encodeURIComponent(h.taskId);
    link.textContent = h.title || h.taskId;
    return [link, h.userName || h.user || "—", insRunKindLabel(h.waitKind) || h.waitKind || "—", h.reason || "—",
      insTime(h.updatedAt, true)];
  });
  const s1 = insEl("section", "db-card");
  s1.appendChild(insEl("h3", "db-card__title", L("sa.proxyTitle")));
  s1.appendChild(insTable([L("ua.time"), L("ua.person"), L("sa.type"), L("sa.object"), L("sa.reason"),
    L("sa.revocable"), L("sa.status")], proxyRows, { empty: L("sa.noConfirm") }));
  const s2 = insEl("section", "db-card");
  s2.appendChild(insEl("h3", "db-card__title", L("sa.handoverTitle")));
  s2.appendChild(insTable([L("ua.task"), L("ua.person"), L("sa.kind"), L("sa.reason"), L("sa.lastAt")],
    handRows, { empty: L("sa.noHandover") }));
  box.replaceChildren(s1, s2);
}

// --- agent profile drawer ---

let saProfile = null;
async function saOpenProfile(agentId) {
  const p = await insFetch("/api/v1/admin/security/agents/" + encodeURIComponent(agentId));
  if (!p) return;
  saProfile = p;
  saRenderProfile(p);
  document.getElementById("saDrawer").hidden = false;
}
function saRenderProfile(p) {
  document.getElementById("saDrawerTitle").textContent = p.name || p.agentId;
  document.getElementById("saDrawerSub").textContent = [
    p.ownerName ? L("sa.profileOwner", { name: p.ownerName + (p.dept ? " · " + p.dept : "") }) : null,
    L("sa.collaboratorsN", { n: p.collaborators || 0 }),
    p.model ? L("sa.profileModel", { model: p.model }) : null,
    p.status === "SUSPENDED" ? L("sa.suspendedTag") : null,
  ].filter(Boolean).join(" · ");
  const body = document.getElementById("saDrawerBody");
  body.replaceChildren();

  const caps = insEl("section", "db-card");
  caps.appendChild(insEl("h3", "db-card__title", L("sa.canDo")));
  const capList = insEl("div", "sa-caps");
  (p.capabilities || []).forEach(c => {
    const label = c.kind === "model" ? L("sa.capModel") + "：" + (c.text || "—")
      : c.kind === "skill" ? L("sa.capSkill") + "：" + c.text
      : c.kind === "connector" ? L("sa.capConnector") + "：" + c.text
      : c.kind === "connector_missing" ? L("sa.capConnectorMissing") + "：" + c.text
      : c.kind === "change" ? L("sa.capChange") + "：" + c.text : c.text;
    capList.appendChild(insEl("span", "sa-cap sa-cap--" + c.kind, label));
  });
  if (!(p.capabilities || []).length) capList.appendChild(insEl("span", "db-flat", "—"));
  caps.appendChild(capList);
  body.appendChild(caps);

  const stats = p.stats7d || {};
  const stat = insEl("section", "db-card");
  stat.appendChild(insEl("h3", "db-card__title", L("sa.last7Title")));
  const statGrid = insEl("div", "sa-stats");
  [
    [L("sa.turns"), insNum(stats.turns)],
    [L("sa.tasks"), insNum(stats.tasks)],
    [L("ua.spend"), insMoney(stats.costUsd)],
    [L("sa.writes"), insNum(stats.externalWrites)],
    [L("sa.reads"), insNum(stats.externalReads)],
    [L("sa.blocked"), insNum(stats.blocked)],
    [L("sa.confirmed"), insNum(stats.confirmed)],
  ].forEach(([label, value]) => {
    const cell = insEl("div", "sa-stat");
    cell.appendChild(insEl("span", "db-k", label));
    cell.appendChild(insEl("span", "sa-stat__v", value));
    statGrid.appendChild(cell);
  });
  stat.appendChild(statGrid);
  body.appendChild(stat);

  if ((p.blockedReasons || []).length) {
    const blocked = insEl("section", "db-card");
    blocked.appendChild(insEl("h3", "db-card__title", L("sa.blockedReasons")));
    (p.blockedReasons || []).forEach(r => {
      const row = insEl("div", "sa-reason");
      row.appendChild(insEl("span", null, saSystemLabel(r.system) + " · " + (r.tool || "—") + " · " + saOutcomePill(r.outcome).textContent));
      row.appendChild(insEl("span", "db-flat", (r.reason || "") + " × " + r.count));
      blocked.appendChild(row);
    });
    body.appendChild(blocked);
  }

  const tl = insEl("section", "db-card");
  tl.appendChild(insEl("h3", "db-card__title", L("sa.timeline")));
  const list = insEl("div", "sa-timeline");
  (p.timeline || []).forEach(t => {
    const row = insEl("div", "sa-timeline__row");
    row.appendChild(insEl("span", "sa-timeline__time", insTime(t.at, true)));
    row.appendChild(insEl("span", "sa-timeline__dot sa-timeline__dot--" + (t.kind === "action" ? (t.outcome || "ok") : "log")));
    const text = insEl("div", "sa-timeline__text");
    text.appendChild(insEl("div", null, t.title || ""));
    if (t.detail) text.appendChild(insEl("span", "db-al__detail", t.detail));
    row.appendChild(text);
    if (t.taskId) {
      const link = document.createElement("a");
      link.href = "#tasks/" + encodeURIComponent(t.taskId);
      link.textContent = L("sa.fromTask");
      row.appendChild(link);
    }
    list.appendChild(row);
  });
  if (!(p.timeline || []).length) list.appendChild(insEl("p", "admin__empty", L("sa.noTimeline")));
  tl.appendChild(list);
  body.appendChild(tl);

  const suspendBtn = document.getElementById("saDrawerSuspend");
  suspendBtn.disabled = p.status === "SUSPENDED";
  suspendBtn.textContent = p.status === "SUSPENDED" ? L("sa.suspendedTag") : L("sa.suspend");
  suspendBtn.onclick = () => {
    kbOpenModal({
      title: L("sa.suspendTitle", { name: p.name }),
      submit: L("sa.suspend"),
      message: L("sa.suspendMsg"),
      action: async () => {
        const res = await fetch("/api/v1/admin/security/agents/" + encodeURIComponent(p.agentId) + "/suspend",
          { method: "POST" }).then(r => r.json()).catch(() => null);
        if (res && res.data) {
          saProfile = res.data;
          saRenderProfile(res.data);
          showToast(L("sa.suspended"));
          saReload();
        } else {
          showToast(L("sa.suspendFailed"), true);
        }
      },
    });
  };
}
document.getElementById("saDrawerClose").addEventListener("click", () => {
  document.getElementById("saDrawer").hidden = true;
});
document.getElementById("saDrawerUsage").addEventListener("click", () => {
  if (!saProfile) return;
  uaState.tab = "overview"; uaState.agent = saProfile.agentId; uaState.period = "7";
  setView("usage-analytics");
  ensureUaOptionsApplied();
  uaSyncControls();
  showUaTab("overview");
});

// =====================================================================================
// Event wiring
// =====================================================================================

const dbPeriodEl = document.getElementById("dbPeriod");
if (dbPeriodEl) {
  dbPeriodEl.value = dbState.period;
  dbPeriodEl.addEventListener("change", () => {
    dbState.period = dbPeriodEl.value;
    remember("superagent.db.period", dbState.period);
    loadDashboard();
  });
}
document.getElementById("dbAllPeople").addEventListener("click", e => {
  e.preventDefault(); uaState.tab = "people"; uaState.peopleGroup = "user"; setView("usage-analytics"); showUaTab("people");
});
document.getElementById("dbAllAgents").addEventListener("click", e => {
  e.preventDefault(); uaState.tab = "agents"; setView("usage-analytics"); showUaTab("agents");
});

// Usage analytics controls
const uaPeriodEl = document.getElementById("uaPeriod");
if (uaPeriodEl) uaPeriodEl.value = uaState.period;
uaPeriodEl.addEventListener("change", () => {
  uaState.period = uaPeriodEl.value;
  remember("superagent.ua.period", uaState.period);
  document.getElementById("uaFromField").hidden = uaState.period !== "custom";
  document.getElementById("uaToField").hidden = uaState.period !== "custom";
  uaReload();
});
document.getElementById("uaFrom").addEventListener("change", e => { uaState.from = e.target.value; uaReload(); });
document.getElementById("uaTo").addEventListener("change", e => { uaState.to = e.target.value; uaReload(); });
[["uaUser", "user"], ["uaDept", "dept"], ["uaAgent", "agent"], ["uaModel", "model"]].forEach(([id, key]) => {
  document.getElementById(id).addEventListener("change", e => { uaState[key] = e.target.value; uaReload(); });
});
document.getElementById("uaTabs").addEventListener("click", e => {
  const b = e.target.closest("[data-ua-tab]");
  if (b) showUaTab(b.dataset.uaTab);
});
document.getElementById("uaPeopleGroup").addEventListener("click", e => {
  const b = e.target.closest("[data-group]");
  if (!b) return;
  uaState.peopleGroup = b.dataset.group;
  uaSyncControls();
  uaLoadPeople();
});
document.getElementById("uaDetailPrev").addEventListener("click", () => { if (uaState.page > 1) { uaState.page--; uaLoadDetail(); } });
document.getElementById("uaDetailNext").addEventListener("click", () => { uaState.page++; uaLoadDetail(); });
document.getElementById("uaSearch").addEventListener("click", () => { uaReload(); });
document.getElementById("uaExport").addEventListener("click", () => {
  window.location = "/api/v1/admin/usage/export?" + uaParams();
});

// Security analytics controls
["saPeriod:period", "saSystem:system", "saAgent:agent", "saOutcome:outcome"].forEach(pair => {
  const [id, key] = pair.split(":");
  const el = document.getElementById(id);
  if (!el) return;
  el.addEventListener("change", () => {
    secState[key] = el.value;
    secState.page = 1;
    if (key === "outcome") secState.actionsMode = "all";
    saReload();
  });
});
document.getElementById("saSearch").addEventListener("click", () => { secState.page = 1; saReload(); });
document.getElementById("saTabs").addEventListener("click", e => {
  const b = e.target.closest("[data-sa-tab]");
  if (b) { secState.page = 1; showSaTab(b.dataset.saTab); }
});
document.getElementById("saWritesOnly").addEventListener("click", () => {
  secState.actionsMode = "writes"; secState.page = 1; saLoadActions();
});
document.getElementById("saAllActions").addEventListener("click", () => {
  secState.actionsMode = "all"; secState.page = 1; saLoadActions();
});
document.getElementById("saActionsPrev").addEventListener("click", () => { if (secState.page > 1) { secState.page--; saLoadActions(); } });
document.getElementById("saActionsNext").addEventListener("click", () => { secState.page++; saLoadActions(); });
