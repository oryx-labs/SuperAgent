// SuperAgent UI — Observability: task X-ray, company overview, models, quality and cost.
// Classic script sharing one global scope; loaded after views.js and before automations.js.
"use strict";

const OBS = "/api/v1/observability";
let obsTab = "overview";
let obsDays = 7;

const obsFetch = path => fetch(OBS + path).then(kbJson);
/** Token counts in tables, digits grouped; the prefix cache table is about magnitudes, not exact pennies. */
const obsTok = n => Number(n || 0).toLocaleString();
const obsMoney = v => "$" + Number(v || 0).toFixed(4);
const obsMs = v => v == null || v === 0 ? "—" : v >= 1000 ? (v / 1000).toFixed(1) + "s" : Math.round(v) + "ms";
/** Longer stretches, for time spent on Workers: hours or minutes, not thousands of seconds. */
const obsHm = v => v == null || v === 0 ? "—" : v >= 3600000 ? (v / 3600000).toFixed(1) + "h"
  : v >= 60000 ? Math.round(v / 60000) + "m" : obsMs(v);
/** Stored bytes, in the unit storage is sold in: GB (10^9), then TB past 1000. */
const obsGb = v => {
  const gb = Number(v || 0) / 1e9;
  if (gb <= 0) return "—";
  return gb >= 1000 ? (gb / 1000).toFixed(2) + " TB" : gb >= 1 ? gb.toFixed(2) + " GB" : (gb * 1000).toFixed(0) + " MB";
};
const obsPct = v => ((v || 0) * 100).toFixed(1) + "%";

function obsRangeQuery() {
  const to = new Date();
  const from = new Date(to.getTime() - obsDays * 86400000);
  return "?from=" + encodeURIComponent(from.toISOString()) + "&to=" + encodeURIComponent(to.toISOString());
}

function obsTable(headers, rows) {
  const table = document.createElement("table");
  table.className = "ctable";
  const thead = document.createElement("thead");
  const hr = document.createElement("tr");
  headers.forEach(h => {
    const th = document.createElement("th");
    th.textContent = h;
    hr.appendChild(th);
  });
  thead.appendChild(hr);
  table.appendChild(thead);
  const tbody = document.createElement("tbody");
  rows.forEach(cells => {
    const tr = document.createElement("tr");
    cells.forEach(value => {
      const td = document.createElement("td");
      if (value instanceof Node) td.appendChild(value);
      else td.textContent = value == null || value === "" ? "—" : String(value);
      tr.appendChild(td);
    });
    tbody.appendChild(tr);
  });
  table.appendChild(tbody);
  return table;
}

/** The table inside its bordered, scrollable card (for boxes that aren't a .table-wrap already). */
function obsTableCard(headers, rows) {
  const wrap = document.createElement("div");
  wrap.className = "table-wrap";
  wrap.appendChild(obsTable(headers, rows));
  return wrap;
}

function obsCard(value, label, hint) {
  const card = document.createElement("div");
  card.className = "obs-card";
  const b = document.createElement("b");
  b.textContent = value;
  const span = document.createElement("span");
  span.textContent = label;
  card.append(b, span);
  if (hint) {
    const small = document.createElement("span");
    small.className = "obs-card__hint";
    small.textContent = hint;
    card.appendChild(small);
  }
  return card;
}

function obsShowTab(tab) {
  obsTab = tab;
  document.querySelectorAll("[data-obs-tab]").forEach(b => {
    const on = b.dataset.obsTab === tab;
    b.classList.toggle("is-active", on);
    b.setAttribute("aria-selected", String(on));
  });
  document.querySelectorAll("[data-obs-panel]").forEach(p => { p.hidden = p.dataset.obsPanel !== tab; });
}

async function loadObservability() {
  obsDays = Number(document.getElementById("obsRange").value || 7);
  obsShowTab(obsTab);
  if (obsTab === "trace") await obsLoadTraceList();
  else if (obsTab === "experiments") await obsLoadExperiments();
  else if (obsTab === "settings") await obsLoadSettings();
  else await obsLoad();
}

async function obsLoadTraceList() {
  try {
    const iso = document.getElementById("obsTraceIsolation");
    const extra = iso && iso.value ? "&isolation=" + encodeURIComponent(iso.value) : "";
    obsRenderTraceList(await obsFetch("/traces" + obsRangeQuery() + "&limit=50" + extra));
  } catch (e) {
    showToast(e.message, true);
  }
}

function obsRenderTraceList(rows) {
  const box = document.getElementById("obsTrace");
  if (!rows || !rows.length) {
    box.textContent = L("obs.noData");
    return;
  }
  box.replaceChildren(obsTableCard(
    [L("obs.subject"), L("obs.status"), L("obs.duration"), L("obs.cost"), L("obs.user"), ""],
    rows.map(t => {
      const open = document.createElement("button");
      open.type = "button";
      open.className = "link-btn";
      open.textContent = L("obs.view");
      open.addEventListener("click", () => obsLoadTraceById(t.id));
      const cost = t.summary && t.summary.costUsd != null ? obsMoney(t.summary.costUsd) : "—";
      const what = t.kind === "CHAT" ? L("obs.kindChat") + " · " + ((t.summary && t.summary.title) || "")
        : (t.summary && t.summary.title) || t.subjectId || t.id;
      return [what, t.status, obsMs(t.durationMs), cost, t.userId || "—", open];
    }),
  ));
}

async function obsLoad() {
  const query = obsRangeQuery();
  try {
    const [summary, models, quality, costs, slo] = await Promise.all([
      obsFetch("/summary" + query), obsFetch("/models" + query), obsFetch("/quality" + query),
      obsFetch("/costs" + query), obsFetch("/slo"),
    ]);
    obsRenderSummary(summary);
    obsRenderSlo(slo);
    obsLoadInsights(query);
    obsRenderModels(models);
    obsRenderQuality(quality);
    obsRenderCosts(costs);
  } catch (e) {
    showToast(e.message, true);
  }
}

function obsRenderSummary(s) {
  const box = document.getElementById("obsOverview");
  box.replaceChildren(
    obsCard(String(s.traces || 0), L("obs.tracesLabel"), L("obs.doneHint", { done: s.done || 0, failed: s.failed || 0, running: s.running || 0 })),
    obsCard(obsPct(s.successRate), L("obs.successRate"), L("obs.successHint")),
    obsCard(obsMoney(s.costUsd), L("obs.cost"), L("obs.costHint", { in: s.tokensIn || 0, out: s.tokensOut || 0 })),
    obsCard(obsMs(s.p95Ms), L("obs.p95"), L("obs.p95Hint")),
  );
  const notes = [];
  if (s.fromRollups) notes.push(L("obs.fromRollups"));
  if (s.droppedWrites > 0) notes.push(L("obs.dropped", { n: s.droppedWrites }));
  if (notes.length) {
    const p = document.createElement("p");
    p.className = "obs-muted obs-note";
    p.textContent = notes.join(" ");
    box.appendChild(p);
  }
}

/** The views beyond the basic tables; each one failing leaves the rest of the page as it is. */
function obsLoadInsights(query) {
  const by = document.getElementById("obsBreakdownBy").value || "user";
  obsFetch("/breakdown" + query + "&by=" + by).then(obsRenderBreakdown).catch(() => {});
  obsFetch("/trend?days=" + Math.max(30, obsDays)).then(obsRenderTrend).catch(() => {});
  obsFetch("/routing" + query).then(obsRenderRouting).catch(() => {});
  obsFetch("/flows" + query).then(obsRenderFlows).catch(() => {});
  obsFetch("/baseline" + query).then(obsRenderBaseline).catch(() => {});
  obsFetch("/cache" + query).then(obsRenderCache).catch(() => {});
  obsFetch("/quality/breakdown" + query).then(obsRenderQualityBreakdown).catch(() => {});
  obsLoadOutcomes(); // obs-outcomes.js
  obsFetch("/costs/insights" + query).then(obsRenderCostInsights).catch(() => {});
}

function obsFill(id, headers, rows) {
  const box = document.getElementById(id);
  if (!rows || !rows.length) { box.textContent = L("obs.noData"); return; }
  box.replaceChildren(obsTable(headers, rows));
}

function obsRenderBreakdown(rows) {
  obsFill("obsBreakdown", [L("obs.key"), L("obs.tracesLabel"), L("obs.done"), L("obs.failed"), L("obs.cost"), L("obs.p95")],
    (rows || []).map(r => [r.key, r.traces, r.done, r.failed, obsMoney(r.costUsd), obsMs(r.p95Ms)]));
}

function obsRenderTrend(rows) {
  obsFill("obsTrend", [L("obs.day"), L("obs.calls"), L("obs.cost"), L("obs.tracesLabel"), L("obs.p95")],
    (rows || []).slice().reverse().map(r => [String(r.day).slice(0, 10), r.calls, obsMoney(r.costUsd), r.runs, obsMs(r.p95Ms)]));
}

function obsRenderRouting(d) {
  obsFill("obsRouting", [L("obs.routedBy"), L("obs.model"), L("obs.tier"), L("obs.count"), L("obs.done"), L("obs.failed")],
    ((d && d.rows) || []).map(r => [L("obs.by." + r.by, {}) || r.by, r.model, r.tier, r.count, r.done, r.failed]));
  if (d && d.truncated) {
    const p = document.createElement("p");
    p.className = "obs-muted obs-note";
    p.textContent = L("obs.routingTruncated", { n: d.tasksCounted });
    document.getElementById("obsRouting").appendChild(p);
  }
}

function obsRenderFlows(rows) {
  obsFill("obsFlows", [L("obs.flow"), L("obs.routedBy"), L("obs.tracesLabel"), L("obs.done"), L("obs.failed"),
    L("obs.cost"), L("obs.p95")],
    (rows || []).map(r => [r.flow, L("obs.by." + r.routing, {}) || r.routing, r.traces, r.done, r.failed,
      obsMoney(r.costUsd), obsMs(r.p95Ms)]));
}

function obsRenderCache(rows) {
  obsFill("obsCache", [L("obs.model"), L("obs.calls"), L("obs.cacheReuse"), L("obs.cacheRead"),
    L("obs.cacheWrite"), L("obs.cacheInput")],
    (rows || []).map(r => [r.model, r.calls, obsPct(r.reuseRate), obsTok(r.cacheRead),
      obsTok(r.cacheWrite), obsTok(r.input)]));
}

function obsRenderBaseline(b) {
  if (!b) return;
  obsFill("obsBaseline", [L("obs.flow"), L("obs.tracesLabel"), L("obs.successRate"), L("obs.perSuccess"),
    L("obs.escalated"), L("obs.reworkShort"), L("obs.p95"), L("obs.advice"), L("obs.suggested")],
    (b.rows || []).map(r => [r.flow, r.tasks, obsPct(r.successRate), obsMoney(r.perSuccessUsd),
      obsPct(r.escalatedShare), obsPct(r.reworkShare), obsMs(r.p95Ms),
      (r.advice || []).map(a => L("obs.advice." + a)).join(" · ") || L("obs.advice.none"),
      obsSuggestion(r)]));
  const rv = b.review || {};
  obsFill("obsReview", [L("obs.reviewRounds"), L("obs.value")], [
    [L("obs.reviewTasks"), rv.tasks || 0],
    [L("obs.reviewMedian"), rv.medianRounds || 0],
    [L("obs.reviewP95"), rv.p95Rounds || 0],
    [L("obs.reviewSuggested"), rv.suggestedRounds ? L("obs.reviewSuggestedHint", { n: rv.suggestedRounds })
      : L("obs.advice.none")],
  ]);
}

/** The settings this kind of work's numbers point at: a starting tier, a round cap, a spend cap. */
function obsSuggestion(r) {
  const parts = [];
  if (r.suggestedTier) parts.push(L("obs.suggestedTier", { tier: L("obs.tier." + r.suggestedTier) }));
  if (r.suggestedRounds) parts.push(L("obs.reviewSuggestedHint", { n: r.suggestedRounds }));
  if (r.suggestedCapUsd) parts.push(L("obs.suggestedCap", { usd: obsMoney(r.suggestedCapUsd) }));
  return parts.join(" · ") || "—";
}

// Signals whose value is how many, not yes (1) or no (0): their average is a number per task, not a share.
const OBS_COUNTED_QUALITY = new Set(["delivered_with_issues"]);

function obsRenderQualityBreakdown(rows) {
  obsFill("obsQualityBreakdown", [L("obs.flow"), L("obs.model"), L("obs.type"), L("obs.count"), L("obs.rate")],
    (rows || []).map(r => [r.flow, r.model, L("obs.quality." + r.type, {}) || r.type, r.count,
      OBS_COUNTED_QUALITY.has(r.type) ? L("obs.perTask", { n: Number(r.rate || 0).toFixed(1) }) : obsPct(r.rate)]));
}

function obsRenderCostInsights(c) {
  if (!c) return;
  document.getElementById("obsCostInsights").replaceChildren(
    obsCard(obsMoney(c.totalUsd), L("obs.cost")),
    obsCard(obsMoney(c.wasteUsd), L("obs.waste"), L("obs.wasteHint", { failed: obsMoney(c.failedRunUsd), errors: obsMoney(c.errorCallUsd) })),
    obsCard(obsMoney(c.costPerSuccessUsd), L("obs.perSuccess"), L("obs.perSuccessHint", { n: c.successes })),
    obsCard(obsMoney(c.medianTaskUsd), L("obs.median")),
    obsCard(obsHm(c.workerMs), L("obs.worker"), L("obs.workerHint", { runs: c.workerRuns || 0, spans: c.workerSpans || 0 })),
  );
  const total = Number(c.totalUsd || 0);
  obsFill("obsPools", [L("obs.pool"), L("obs.calls"), L("obs.cost"), L("obs.share")],
    (c.pools || []).map(p => [L("obs.pool." + p.pool) || p.pool, p.calls, obsMoney(p.costUsd),
      total > 0 ? Math.round(p.costUsd * 100 / total) + "%" : "—"]));
  obsFill("obsResources", [L("obs.resource"), L("obs.amount"), L("obs.estimated")], [
    [L("obs.resource.storage"), obsGb(c.storageBytes), c.storageUsd > 0 ? obsMoney(c.storageUsd) + L("obs.perMonth") : L("obs.unpriced")],
    [L("obs.resource.external"), L("obs.externalHint", { mcp: c.externalMcp || 0, http: c.externalHttp || 0 }),
      c.externalUsd > 0 ? obsMoney(c.externalUsd) : L("obs.unpriced")],
  ]);
  obsFill("obsAnomalies", [L("obs.task"), L("obs.cost"), L("obs.timesMedian"), ""],
    (c.anomalies || []).map(a => {
      const open = document.createElement("button");
      open.type = "button";
      open.className = "link-btn";
      open.textContent = L("obs.view");
      open.addEventListener("click", () => { obsShowTab("trace"); obsLoadTraceById(a.traceId); });
      return [a.title, obsMoney(a.costUsd), a.timesMedian.toFixed(1) + "×", open];
    }));
}

function obsRenderSlo(s) {
  const box = document.getElementById("obsSlo");
  if (!s) {
    box.hidden = true;
    return;
  }
  box.hidden = false;
  box.className = "obs-slo obs-slo--" + s.status;
  const title = document.createElement("b");
  title.textContent = L("obs.slo.status." + s.status);
  const detail = document.createElement("span");
  detail.textContent = L("obs.slo.detail", {
    days: s.windowDays,
    success: obsPct(s.successRate),
    target: obsPct(s.targetSuccessRate),
    p95: obsMs(s.p95Ms),
    budget: obsMs(s.p95BudgetMs),
  });
  const budget = document.createElement("span");
  budget.textContent = L("obs.slo.budget", { value: obsPct(s.errorBudgetRemaining) });
  box.replaceChildren(title, detail, budget);
}

async function obsLoadExperiments() {
  try {
    const [rows, config, verdicts] = await Promise.all([
      obsFetch("/experiments" + obsRangeQuery()), obsFetch("/experiment"),
      obsFetch("/experiments/verdict" + obsRangeQuery()).catch(() => []),
    ]);
    obsRenderExperimentConfig(config);
    obsRenderExperiments(rows);
    obsRenderExperimentVerdicts(verdicts);
  } catch (e) {
    showToast(e.message, true);
  }
}

/** The cohorts' verdict, and the one action that closes an experiment: turning it off. */
function obsRenderExperimentVerdicts(verdicts) {
  obsFill("obsExpVerdicts", [L("obs.exp.key"), L("obs.exp.verdict"), L("obs.exp.a"), L("obs.exp.b"), ""],
    (verdicts || []).map(v => {
      const side = (model, per, err) => (model || "—") + " · " + obsMoney(per) + " · " + obsPct(err);
      const reason = ((v.reasons || [])[0]) || "";
      const reasonText = reason ? L("obs.exp.reason." + reason) : "";
      const close = document.createElement("button");
      close.type = "button";
      close.className = "link-btn";
      close.textContent = L("obs.exp.close");
      close.disabled = v.verdict === "INSUFFICIENT";
      close.addEventListener("click", () => obsCloseExperiment());
      const action = document.createElement("span");
      action.append(close);
      if (v.winnerModel) {
        const hint = document.createElement("span");
        hint.className = "obs-muted";
        hint.textContent = " " + L("obs.exp.winnerHint", { model: v.winnerModel });
        action.append(hint);
      }
      return [v.experiment, L("obs.exp.verdict." + v.verdict) + (reasonText ? " · " + reasonText : ""),
        side(v.aModel, v.aPerSuccessUsd, v.aErrorRate), side(v.bModel, v.bPerSuccessUsd, v.bErrorRate), action];
    }));
}

/** Ends the running experiment: switched off, its models kept for the record. */
async function obsCloseExperiment() {
  try {
    const c = await obsFetch("/experiment");
    await fetch(OBS + "/experiment", {
      method: "PUT", headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ key: c.key, enabled: false, modelA: c.modelA, modelB: c.modelB, shareB: c.shareB }),
    }).then(kbJson);
    showToast(L("obs.exp.closed"));
    await obsLoadExperiments();
  } catch (e) {
    showToast(e.message, true);
  }
}

function obsRenderExperimentConfig(c) {
  if (!c) return;
  document.getElementById("obsExpKey").value = c.key || "default";
  document.getElementById("obsExpModelA").value = c.modelA || "";
  document.getElementById("obsExpModelB").value = c.modelB || "";
  document.getElementById("obsExpShare").value = Math.round((c.shareB == null ? 0.5 : c.shareB) * 100);
  document.getElementById("obsExpEnabled").checked = !!c.enabled;
}

async function obsSaveExperiment() {
  const body = {
    key: document.getElementById("obsExpKey").value.trim() || "default",
    enabled: document.getElementById("obsExpEnabled").checked,
    modelA: document.getElementById("obsExpModelA").value.trim(),
    modelB: document.getElementById("obsExpModelB").value.trim(),
    shareB: Number(document.getElementById("obsExpShare").value || 0) / 100,
  };
  try {
    await fetch(OBS + "/experiment", {
      method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body),
    }).then(kbJson);
    showToast(L("obs.exp.saved"));
    await obsLoadExperiments();
  } catch (e) {
    showToast(e.message, true);
  }
}

function obsRenderExperiments(rows) {
  const box = document.getElementById("obsExperiments");
  if (!rows || !rows.length) {
    box.textContent = L("obs.noData");
    return;
  }
  box.replaceChildren(obsTable(
    [L("obs.experiment"), L("obs.variant"), L("obs.model"), L("obs.tracesLabel"), L("obs.done"), L("obs.failed"),
      L("obs.cost"), L("obs.errors"), L("obs.p95")],
    rows.map(r => [r.experiment, r.variant.toUpperCase(), r.model, r.runs, r.done, r.failed, obsMoney(r.costUsd),
      obsPct(r.errorRate), obsMs(r.p95Ms)]),
  ));
}

function obsRenderModels(rows) {
  const box = document.getElementById("obsModels");
  if (!rows || !rows.length) {
    box.textContent = L("obs.noData");
    return;
  }
  box.replaceChildren(obsTable(
    [L("obs.model"), L("obs.calls"), L("obs.cost"), "tokens in / out", L("obs.errors"), L("obs.avg"), L("obs.p95")],
    rows.map(r => [r.model, r.calls, obsMoney(r.costUsd), (r.tokensIn || 0) + " / " + (r.tokensOut || 0),
      obsPct(r.errorRate), obsMs(r.avgMs), obsMs(r.p95Ms)]),
  ));
}

function obsRenderQuality(rows) {
  const box = document.getElementById("obsQuality");
  if (!rows || !rows.length) {
    box.textContent = L("obs.noData");
    return;
  }
  box.replaceChildren(obsTable([L("obs.type"), L("obs.count"), L("obs.sum")],
    rows.map(r => [L("obs.quality." + r.type, {}) || r.type, r.count, r.sum])));
}

function obsRenderCosts(rows) {
  const box = document.getElementById("obsCosts");
  if (!rows || !rows.length) {
    box.textContent = L("obs.noData");
    return;
  }
  box.replaceChildren(obsTable([L("obs.model"), L("obs.calls"), L("obs.tokens"), L("obs.cost")],
    rows.map(r => [r.key, r.calls, r.tokens, obsMoney(r.costUsd)])));
}

async function obsLoadTrace() {
  const input = document.getElementById("obsTaskId");
  const id = input.value.trim();
  if (!id) return;
  await obsLoadTraceFor(id);
}

async function obsLoadTraceById(traceId) {
  try {
    obsRenderTrace(await obsFetch("/trace?id=" + encodeURIComponent(traceId)));
  } catch (e) {
    showToast(e.message, true);
  }
}

/** One trace into {@code box}, for the task's X-ray tab and under a chat reply; a missing trace says so. */
async function obsShowTraceIn(box, path) {
  box.textContent = L("obs.loading");
  try {
    obsRenderTrace(await obsFetch(path), box);
  } catch (e) {
    box.textContent = L("obs.traceNone");
  }
}

async function obsLoadTraceFor(id) {
  if (!id) return;
  try {
    obsRenderTrace(await obsFetch("/tasks/" + encodeURIComponent(id) + "/trace"));
  } catch (e) {
    showToast(e.message, true);
    document.getElementById("obsTrace").textContent = "";
  }
}

/** A step kind in words (model, tool, queue …); the raw name when there is no translation. */
function obsKindLabel(k) {
  const key = "obs.kind." + String(k || "").toLowerCase();
  return L(key) === key ? (k || "") : L(key);
}

/** A step's task step in words, as the task page names it. */
function obsStepLabel(step) {
  if (!step) return "";
  const key = "hn.step." + step;
  return L(key) === key ? step : L(key);
}

function obsRenderTrace(t, box = document.getElementById("obsTrace")) {
  const cost = t.summary && t.summary.costUsd != null ? Number(t.summary.costUsd)
    : (t.modelCalls || []).reduce((n, c) => n + Number(c.costUsd || 0), 0);
  const spans = (t.spans || []).slice().sort((a, b) => String(a.startedAt).localeCompare(String(b.startedAt)));
  const head = document.createElement("div");
  head.className = "obs-trace-head";
  head.append(obsCard(t.status, L("obs.status"), t.kind), obsCard(obsMs(t.durationMs), L("obs.duration")),
    obsCard(obsMoney(cost), L("obs.cost")), obsCard(String(spans.length), L("obs.spans")));

  const parts = [head];
  const hint = document.createElement("p");
  hint.className = "obs-trace-hint";
  hint.textContent = L("obs.xrayHint");
  parts.push(hint);

  // The top-level steps make the summary; steps inside a model call would count the same time twice.
  const PRIMARY = ["queue", "schedule", "model", "human_wait", "deliver"];
  const primary = spans.filter(s => !s.parentSpanId && PRIMARY.includes(String(s.kind || "").toLowerCase()));
  const primaryMs = primary.reduce((n, s) => n + (s.durationMs || 0), 0);
  const kinds = new Map();
  primary.forEach(s => {
    const k = String(s.kind || "").toLowerCase();
    const a = kinds.get(k) || { kind: k, count: 0, ms: 0 };
    a.count++;
    a.ms += s.durationMs || 0;
    kinds.set(k, a);
  });
  const ranked = [...kinds.values()].sort((a, b) => b.ms - a.ms);
  if (spans.length) {
    const errors = spans.filter(s => s.status === "error").length;
    const summary = document.createElement("p");
    summary.className = "obs-trace-summary";
    const bits = ranked.filter(x => x.ms > 0).slice(0, 4).map(x => obsKindLabel(x.kind) + " " + obsMs(x.ms)
      + (primaryMs > 0 ? "（" + Math.round(x.ms / primaryMs * 100) + "%）" : ""));
    summary.textContent = L("obs.xraySummary", { n: spans.length, parts: bits.join(" · ") || "—" })
      + (errors ? " " + L("obs.xrayErrors", { n: errors }) : "");
    parts.push(summary);
    if (ranked.length) {
      const title = document.createElement("h3");
      title.className = "obs-subtitle";
      title.textContent = L("obs.xrayKinds");
      parts.push(title, obsTableCard([L("obs.type"), L("obs.count"), L("obs.duration"), L("obs.share")],
        ranked.map(x => [obsKindLabel(x.kind), String(x.count), obsMs(x.ms),
          primaryMs > 0 ? Math.round(x.ms / primaryMs * 100) + "%" : "—"])));
    }
  }

  // The timeline: each top-level step, with what happened inside it (starting the CLI, tools) indented under it.
  const byId = new Map(spans.map(s => [s.id, s]));
  const children = new Map();
  spans.forEach(s => {
    const parent = s.parentSpanId && byId.has(s.parentSpanId) ? s.parentSpanId : "";
    if (!children.has(parent)) children.set(parent, []);
    children.get(parent).push(s);
  });
  const max = Math.max(1, ...spans.map(s => s.durationMs || 0));
  const timeline = document.createElement("div");
  timeline.className = "obs-timeline";
  if (!spans.length) {
    timeline.textContent = L("obs.traceEmpty");
  }
  const addRows = (list, depth) => list.forEach(s => {
    const row = document.createElement("div");
    row.className = "obs-span" + (depth ? " is-child" : "");
    const kind = document.createElement("span");
    kind.className = "obs-kind is-" + String(s.kind || "").toLowerCase();
    kind.textContent = obsKindLabel(s.kind);
    const name = document.createElement("span");
    const step = obsStepLabel(s.step);
    name.textContent = (s.name || "") + (step && step !== s.name ? " · " + step : "") + (s.attempt > 1 ? " ×" + s.attempt : "");
    const bar = document.createElement("i");
    bar.className = "obs-bar";
    bar.style.width = Math.max(2, Math.round((s.durationMs || 0) / max * 100)) + "%";
    const ms = document.createElement("span");
    ms.textContent = obsMs(s.durationMs);
    const status = document.createElement("span");
    status.className = s.status === "error" ? "obs-bad" : "obs-muted";
    status.textContent = s.status;
    row.append(kind, name, bar, ms, status);
    timeline.appendChild(row);
    const kids = children.get(s.id);
    if (kids && kids.length) addRows(kids, depth + 1);
  });
  if (spans.length) addRows(children.get("") || [], 0);
  const tlTitle = document.createElement("h3");
  tlTitle.className = "obs-subtitle";
  tlTitle.textContent = L("obs.xrayTimeline");
  parts.push(tlTitle, timeline);

  if (t.modelCalls && t.modelCalls.length) {
    const title = document.createElement("h3");
    title.className = "obs-subtitle";
    title.textContent = L("obs.modelCalls");
    parts.push(title, obsTableCard([L("obs.model"), "tokens in / out", L("obs.cost"), L("obs.duration")],
      t.modelCalls.map(c => [c.model, c.tokensIn + " / " + c.tokensOut, obsMoney(c.costUsd),
        obsMs(c.totalMs)])));
  }
  if (t.quality && t.quality.length) {
    const title = document.createElement("h3");
    title.className = "obs-subtitle";
    title.textContent = L("obs.qualitySignals");
    parts.push(title, obsTableCard([L("obs.type"), L("obs.value")],
      t.quality.map(q => [L("obs.quality." + q.type, {}) || q.type, q.value])));
  }
  box.replaceChildren(...parts);
}

document.getElementById("obsTabs").addEventListener("click", e => {
  const b = e.target.closest("[data-obs-tab]");
  if (!b) return;
  obsShowTab(b.dataset.obsTab);
  if (obsTab === "trace") obsLoadTraceList();
  else if (obsTab === "experiments") obsLoadExperiments();
  else if (obsTab === "settings") obsLoadSettings();
  else obsLoad();
});
document.getElementById("obsRefresh").addEventListener("click", loadObservability);
document.getElementById("obsRange").addEventListener("change", loadObservability);
document.getElementById("obsTraceLoad").addEventListener("click", obsLoadTrace);
document.getElementById("obsTraceIsolation").addEventListener("change", obsLoadTraceList);
document.getElementById("obsTaskId").addEventListener("keydown", e => { if (e.key === "Enter") obsLoadTrace(); });
document.getElementById("obsExpSave").addEventListener("click", obsSaveExperiment);
document.getElementById("obsBreakdownBy").addEventListener("change", () =>
  obsFetch("/breakdown" + obsRangeQuery() + "&by=" + document.getElementById("obsBreakdownBy").value)
    .then(obsRenderBreakdown).catch(e => showToast(e.message, true)));
document.getElementById("obsSettingsForm").addEventListener("submit", e => { e.preventDefault(); obsSaveSettings(); });

const obsVal = id => document.getElementById(id);

async function obsLoadSettings() {
  try {
    const [s, slo] = await Promise.all([obsFetch("/settings"), obsFetch("/slo")]);
    obsVal("obsSetCost").value = s.alertCostUsd || 0;
    obsVal("obsSetCostRise").value = s.alertCostRiseRatio || 0;
    obsVal("obsSetTaskCost").value = s.alertTaskCostUsd || 0;
    obsVal("obsSetFailure").value = Math.round((s.alertFailureRate || 0) * 100);
    obsVal("obsSetMin").value = s.alertMinTraces || 20;
    obsVal("obsSetLatency").value = s.alertLatencyRatio || 0;
    obsVal("obsSetProvider").value = Math.round((s.alertProviderErrorRate || 0) * 100);
    obsVal("obsSetOtlp").checked = !!s.otlpEnabled;
    obsVal("obsSetEndpoint").value = s.otlpEndpoint || "";
    obsVal("obsSetHeaders").value = "";
    obsVal("obsSetClearHeaders").checked = false;
    const names = s.otlpHeaderNames || [];
    obsVal("obsSetHeaderNames").textContent = names.length ? L("obs.set.savedHeaders", { names: names.join(", ") }) : "";
    obsVal("obsSetDetail").value = s.detailRetentionDays;
    obsVal("obsSetRollup").value = s.rollupRetentionDays;
    obsVal("obsSetStoragePrice").value = s.costStorageGbMonthUsd || 0;
    obsVal("obsSetExternalPrice").value = s.costExternalCallUsd || 0;
    obsVal("obsSetQualityDrop").value = Math.round((s.alertQualityDrop || 0) * 100);
    obsVal("obsSloName").value = slo.name || "";
    obsVal("obsSloWindow").value = slo.windowDays;
    obsVal("obsSloTarget").value = Math.round(slo.targetSuccessRate * 1000) / 10;
    obsVal("obsSloP95").value = Math.round((slo.p95BudgetMs || 0) / 1000);
    obsVal("obsSloEnabled").checked = !!slo.enabled;
  } catch (e) {
    showToast(e.message, true);
  }
}

function obsParseHeaders(text) {
  const out = {};
  text.split("\n").map(l => l.trim()).filter(Boolean).forEach(line => {
    const i = line.indexOf(":");
    if (i <= 0) throw new Error(L("obs.set.badHeader", { line }));
    out[line.slice(0, i).trim()] = line.slice(i + 1).trim();
  });
  return out;
}

async function obsSaveSettings() {
  try {
    const typed = obsVal("obsSetHeaders").value.trim();
    const headers = obsVal("obsSetClearHeaders").checked ? {} : typed ? obsParseHeaders(typed) : null;
    const put = (path, body) => fetch(OBS + path, {
      method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body),
    }).then(kbJson);
    await put("/settings", {
      alertCostUsd: Number(obsVal("obsSetCost").value || 0),
      alertCostRiseRatio: Number(obsVal("obsSetCostRise").value || 0),
      alertTaskCostUsd: Number(obsVal("obsSetTaskCost").value || 0),
      alertFailureRate: Number(obsVal("obsSetFailure").value || 0) / 100,
      alertMinTraces: Number(obsVal("obsSetMin").value || 20),
      alertLatencyRatio: Number(obsVal("obsSetLatency").value || 0),
      alertProviderErrorRate: Number(obsVal("obsSetProvider").value || 0) / 100,
      otlpEnabled: obsVal("obsSetOtlp").checked,
      otlpEndpoint: obsVal("obsSetEndpoint").value.trim(),
      otlpHeaders: headers,
      detailRetentionDays: Number(obsVal("obsSetDetail").value || 30),
      rollupRetentionDays: Number(obsVal("obsSetRollup").value || 396),
      costStorageGbMonthUsd: Number(obsVal("obsSetStoragePrice").value || 0),
      costExternalCallUsd: Number(obsVal("obsSetExternalPrice").value || 0),
      alertQualityDrop: Number(obsVal("obsSetQualityDrop").value || 0) / 100,
    });
    await put("/slo", {
      name: obsVal("obsSloName").value.trim(),
      windowDays: Number(obsVal("obsSloWindow").value || 7),
      targetSuccessRate: Number(obsVal("obsSloTarget").value || 95) / 100,
      p95BudgetMs: Number(obsVal("obsSloP95").value || 0) * 1000,
      enabled: obsVal("obsSloEnabled").checked,
    });
    showToast(L("obs.set.saved"));
    await obsLoadSettings();
  } catch (e) {
    showToast(e.message, true);
  }
}
