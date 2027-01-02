// SuperAgent UI — Observability, quality tab: how the tasks that ended turned out, by model, project or person.
// Classic script sharing one global scope; loaded after observability.js (whose helpers it uses).
"use strict";

let obsOutcomeRows = [];
let obsProjectNames = null; // project id → name, loaded the first time rows are grouped by project

/** A label when the key has one, else the fallback (L gives the key itself back when it has none). */
const obsLabelOr = (key, fallback) => {
  const v = L(key, {});
  return v && v !== key ? v : fallback;
};
const obsFlowName = f => obsLabelOr("plugin.label." + f, obsLabelOr("tasks.kind_" + f, f));
const obsShare = (n, of) => of ? Math.round(n * 100 / of) + "%" : "—";

async function obsLoadOutcomes() {
  const by = document.getElementById("obsOutcomeBy").value || "model";
  try {
    if (by === "project" && !obsProjectNames) {
      const res = await fetch("/api/v1/projects").then(r => r.json());
      obsProjectNames = Object.fromEntries(((res && res.data) || []).map(p => [p.id, p.name]));
    }
    obsOutcomeRows = (await obsFetch("/quality/outcomes" + obsRangeQuery() + "&by=" + by)) || [];
  } catch (e) {
    obsOutcomeRows = [];
    showToast(e.message, true);
  }
  obsFillOutcomeFlows();
  obsRenderOutcomes();
}

/** The kinds of work in the rows: those that say how they were delivered first, then by how many tasks ended. */
function obsFillOutcomeFlows() {
  const sel = document.getElementById("obsOutcomeFlow");
  const totals = {};
  obsOutcomeRows.forEach(r => {
    const t = totals[r.flow] || (totals[r.flow] = { ended: 0, delivered: 0 });
    t.ended += r.ended;
    t.delivered += r.delivered;
  });
  const flows = Object.keys(totals).sort((a, b) =>
    (totals[b].delivered > 0) - (totals[a].delivered > 0) || totals[b].ended - totals[a].ended);
  const keep = sel.value;
  sel.replaceChildren(...flows.map(f => new Option(obsFlowName(f), f)));
  sel.value = flows.includes(keep) ? keep : flows[0] || "";
  sel.hidden = !flows.length;
}

function obsOutcomeName(by, key) {
  if (by === "user") return personName(key);
  if (by === "project") return (obsProjectNames && obsProjectNames[key]) || key;
  return key;
}

function obsRenderOutcomes() {
  const flow = document.getElementById("obsOutcomeFlow").value;
  const by = document.getElementById("obsOutcomeBy").value || "model";
  document.getElementById("obsOutcomeTasks").replaceChildren();
  document.getElementById("obsOutcomeTrace").replaceChildren();
  const rows = obsOutcomeRows.filter(r => r.flow === flow);
  // A kind of work that never says how it was delivered has no issues or clashes to count: "—", not a 0.
  const reports = rows.some(r => r.delivered > 0);
  obsFill("obsOutcomes", [L("obs.outcome.by." + by), L("obs.outcome.ended"), L("obs.outcome.firstPass"),
    L("obs.outcome.withIssues"), L("obs.outcome.specClash"), L("obs.outcome.accepted")],
  rows.map(r => [
    obsOutcomeName(by, r.key),
    L("obs.outcome.endedValue", { ended: r.ended, done: r.done }),
    obsShare(r.firstPass, r.verified),
    !reports || !r.delivered ? "—" : !r.withIssues ? "0%" : obsOutcomeDrill(r, by, "delivered_with_issues",
      L("obs.outcome.issuesValue", { share: obsShare(r.withIssues, r.delivered), n: r.withIssues,
        avg: (r.issuesLeft / r.withIssues).toFixed(1) })),
    !reports ? "—" : r.specClashes ? obsOutcomeDrill(r, by, "spec_clash", String(r.specClashes)) : "0",
    r.decisions ? r.accepted + "/" + r.decisions : "—",
  ]));
}

function obsOutcomeDrill(r, by, type, text) {
  const b = document.createElement("button");
  b.type = "button";
  b.className = "link-btn";
  b.textContent = text;
  b.addEventListener("click", () => obsLoadOutcomeTasks(r, by, type));
  return b;
}

/** The tasks behind one count, each opening its full record (the task's trace) below. */
async function obsLoadOutcomeTasks(r, by, type) {
  const box = document.getElementById("obsOutcomeTasks");
  const trace = document.getElementById("obsOutcomeTrace");
  trace.replaceChildren();
  try {
    const tasks = (await obsFetch("/quality/outcomes/tasks" + obsRangeQuery() + "&flow=" + encodeURIComponent(r.flow)
      + "&by=" + by + "&key=" + encodeURIComponent(r.key) + "&type=" + type)) || [];
    const title = document.createElement("h3");
    title.className = "obs-subtitle";
    title.textContent = L("obs.outcome.tasksOf", { what: L("obs.quality." + type), who: obsOutcomeName(by, r.key) });
    box.replaceChildren(title, obsTableCard([L("obs.subject"), L("obs.outcome.value." + type), L("obs.outcome.endedAt"), ""],
      tasks.map(t => {
        const open = document.createElement("button");
        open.type = "button";
        open.className = "link-btn";
        open.textContent = L("obs.view");
        open.addEventListener("click", () => obsShowTraceIn(trace, "/trace?id=" + encodeURIComponent(t.traceId)));
        return [t.title, t.value, t.endedAt ? new Date(t.endedAt).toLocaleString() : "", open];
      })));
  } catch (e) {
    showToast(e.message, true);
  }
}

document.getElementById("obsOutcomeFlow").addEventListener("change", obsRenderOutcomes);
document.getElementById("obsOutcomeBy").addEventListener("change", obsLoadOutcomes);
