// SuperAgent UI — where time went: a line under each chat reply (opening its breakdown), and the task's "Time" tab.
// Classic script sharing one global scope with the others; index.html loads them in order.
"use strict";

Object.assign(api, {
  agentTimings: id => fetch("/api/v1/agents/" + encodeURIComponent(id) + "/timings").then(kbJson),
  taskTiming: id => fetch("/api/v1/tasks/" + encodeURIComponent(id) + "/timing").then(kbJson),
});

// Visible stages; save time remains included in the total, but is not shown as a separate stage.
const TM_STAGES = ["prep", "retry", "dispatch", "startup", "model", "tools", "output"];

function tmDuration(ms) {
  if (ms < 1000) return L("tm.s", { n: (ms / 1000).toFixed(1) });
  if (ms < 60000) return L("tm.s", { n: (ms / 1000).toFixed(ms < 10000 ? 1 : 0) });
  const m = Math.floor(ms / 60000);
  const s = Math.round((ms % 60000) / 1000);
  return m >= 60 ? L("tm.hm", { h: Math.floor(m / 60), m: m % 60 }) : L("tm.ms", { m, s });
}

const tmStageMs = t => ({ prep: t.prepMs, retry: t.retryMs, dispatch: t.dispatchMs || 0, startup: t.startupMs, model: t.modelMs, tools: t.toolsMs,
  output: t.outputMs, save: t.saveMs });

// One stacked bar: each stage's share of the turn.
function tmBar(t) {
  const bar = document.createElement("div");
  bar.className = "tm-bar";
  const ms = tmStageMs(t);
  const total = Math.max(1, t.totalMs);
  TM_STAGES.forEach(k => {
    if (!ms[k]) return;
    const seg = document.createElement("span");
    seg.className = "tm-bar__seg tm-" + k;
    seg.style.width = (ms[k] / total * 100) + "%";
    seg.title = L("tm.stage." + k) + " " + tmDuration(ms[k]);
    bar.appendChild(seg);
  });
  return bar;
}

// The breakdown: every stage with its share, then each tool with its calls.
function tmDetail(t) {
  const box = document.createElement("div");
  box.className = "tm-detail";
  box.appendChild(tmBar(t));
  const list = document.createElement("dl");
  list.className = "tm-stages";
  const ms = tmStageMs(t);
  TM_STAGES.forEach(k => {
    if (!ms[k] && k !== "model") return;
    const dt = document.createElement("dt");
    const dot = document.createElement("i");
    dot.className = "tm-dot tm-" + k;
    dt.append(dot, document.createTextNode(L("tm.stage." + k)));
    const dd = document.createElement("dd");
    dd.textContent = tmDuration(ms[k]) + " · " + Math.round(ms[k] / Math.max(1, t.totalMs) * 100) + "%";
    list.append(dt, dd);
  });
  box.appendChild(list);
  if ((t.tools || []).length) {
    const tools = document.createElement("ul");
    tools.className = "tm-toollist";
    t.tools.forEach(x => {
      const li = document.createElement("li");
      const name = document.createElement("span");
      name.textContent = x.name.replace(/^mcp__superagent__/, "");
      name.title = x.name;
      const v = document.createElement("span");
      v.textContent = L("tm.toolCalls", { n: x.count }) + " · " + tmDuration(x.ms);
      li.append(name, v);
      tools.appendChild(li);
    });
    box.appendChild(tools);
  }
  if (t.attempts > 1) {
    const p = document.createElement("p");
    p.className = "tm-note";
    p.textContent = L("tm.retried", { n: t.attempts - 1 });
    box.appendChild(p);
  }
  return box;
}

// The stages that took real time, biggest first, for the tip beside the reply's total.
function tmParts(t) {
  const ms = tmStageMs(t);
  const total = Math.max(1, t.totalMs);
  return TM_STAGES.filter(k => ms[k] >= 500).sort((a, b) => ms[b] - ms[a]).map(k => ({
    key: k,
    label: k === "tools" && t.tools.length
      ? L("tm.toolsShort", { n: t.tools.reduce((n, x) => n + x.count, 0), d: tmDuration(ms[k]) })
      : L("tm.stage." + k) + " " + tmDuration(ms[k]),
    pct: Math.round(ms[k] / total * 100),
  }));
}

/** The one line under a reply: "⏱ 38s" and a tip whose bubble carries the rest (time by stage, cost). */
function replyMetaLine(msg) {
  let line = msg.querySelector(".tm-line");
  if (!line) {
    line = document.createElement("div");
    line.className = "tm-line";
    msg.appendChild(line);
  }
  return line;
}

function replyMetaBubble(msg) {
  const line = replyMetaLine(msg);
  let tip = line.querySelector(".tm-tip");
  if (!tip) {
    tip = document.createElement("span");
    tip.className = "tip tm-tip";
    tip.tabIndex = 0;
    tip.setAttribute("role", "button");
    tip.setAttribute("aria-label", L("tm.open"));
    tip.textContent = "i";
    const bubble = document.createElement("span");
    bubble.className = "tip__bubble tm-tip__bubble";
    tip.appendChild(bubble);
    line.appendChild(tip);
  }
  return tip.querySelector(".tm-tip__bubble");
}

// Under each reply on screen: just the total and the tip (a click opens the full breakdown).
async function attachTimings(agentId) {
  if (!agentId) return;
  const list = await api.agentTimings(agentId).catch(() => null);
  if (!list || activeAgentId !== agentId) return;
  const pinned = atMessageBottom(240); // each line adds height under its reply
  list.forEach(t => {
    const msg = el.messages.querySelector('.msg[data-mid="' + CSS.escape(t.messageId) + '"]');
    if (!msg || msg.querySelector(".tm-line__btn")) return;
    const line = replyMetaLine(msg);
    const btn = document.createElement("button");
    btn.type = "button";
    btn.className = "tm-line__btn";
    btn.setAttribute("aria-expanded", "false");
    const total = document.createElement("b");
    total.className = "tm-line__total";
    total.textContent = "⏱ " + tmDuration(t.totalMs);
    btn.appendChild(total);
    btn.title = L("tm.open");
    let detail = null;
    btn.addEventListener("click", () => {
      if (detail) { detail.remove(); detail = null; btn.setAttribute("aria-expanded", "false"); return; }
      detail = tmDetail(t);
      if (t.sessionId && t.messageId) {
        const xray = document.createElement("button");
        xray.type = "button";
        xray.className = "link-btn tm-xray";
        xray.textContent = L("obs.xrayOpen");
        const box = document.createElement("div");
        box.className = "obs-xray";
        xray.addEventListener("click", () => {
          xray.remove();
          detail.appendChild(box);
          obsShowTraceIn(box, "/trace?id=" + encodeURIComponent("turn:" + t.sessionId + ":" + t.messageId));
        });
        detail.appendChild(xray);
      }
      line.appendChild(detail);
      btn.setAttribute("aria-expanded", "true");
    });
    line.insertBefore(btn, line.firstChild);
    const bubble = replyMetaBubble(msg);
    let when = bubble.querySelector(".tm-tip__when");
    if (!when) {
      when = document.createElement("div");
      when.className = "tm-tip__when";
      tmParts(t).forEach(part => {
        const row = document.createElement("div");
        row.className = "tm-tip__line";
        const dot = document.createElement("i");
        dot.className = "tm-dot tm-" + part.key;
        const label = document.createElement("span");
        label.textContent = part.label;
        const pct = document.createElement("span");
        pct.className = "tm-tip__pct";
        pct.textContent = part.pct + "%";
        row.append(dot, label, pct);
        when.appendChild(row);
      });
      bubble.prepend(when);
    }
  });
  if (pinned) scrollToBottomSoon();
}

// ---------- the task's "Time" tab ----------
function tmPct(ms, base) {
  return base > 0 ? Math.round(ms / base * 100) + "%" : "—";
}

/** A task's time table: labels on the left, the numbers (from {@code numFrom}) right-aligned. */
function tmTable(title, head, rows, numFrom) {
  const sec = document.createElement("section");
  sec.className = "tm-table";
  const h = document.createElement("h3");
  h.className = "panel__title";
  h.textContent = title;
  sec.appendChild(h);
  const scroll = document.createElement("div");
  scroll.className = "us-scroll";
  const table = document.createElement("table");
  table.className = "ctable us-ctable tm-ctable";
  const thead = document.createElement("thead");
  const htr = document.createElement("tr");
  head.forEach((x, i) => {
    const th = document.createElement("th");
    if (i >= numFrom) th.className = "num";
    th.textContent = x;
    htr.appendChild(th);
  });
  thead.appendChild(htr);
  const body = document.createElement("tbody");
  rows.forEach(cells => {
    const tr = document.createElement("tr");
    cells.forEach((c, i) => {
      const td = document.createElement("td");
      if (i >= numFrom) td.className = "num";
      if (c instanceof Node) td.appendChild(c); else td.textContent = c;
      tr.appendChild(td);
    });
    body.appendChild(tr);
  });
  table.append(thead, body);
  scroll.appendChild(table);
  sec.appendChild(scroll);
  return sec;
}

/** A turn's step label, as the task page names it; the raw label when there is no such step. */
function tmPhaseLabel(label) {
  if (!label) return "—";
  // A turn on a cheaper model is labelled "resolve · qwen3.8-max": the step, then the model.
  const at = label.indexOf(" · ");
  const step = at < 0 ? label : label.slice(0, at);
  const model = at < 0 ? "" : label.slice(at);
  for (const key of ["hn.step." + step, "tm.phase." + step]) {
    if (L(key) !== key) return L(key) + model;
  }
  return label;
}

async function loadTaskTiming(id) {
  const box = document.getElementById("taskTiming");
  const d = await api.taskTiming(id).catch(() => null);
  if (!d || task.id !== id) return;
  const turns = d.segments.filter(s => s.kind === "turn");
  const sum = kind => d.segments.filter(s => s.kind === kind).reduce((n, s) => n + s.ms, 0);
  const total = d.segments.reduce((n, s) => n + s.ms, 0);
  const machine = sum("turn") + sum("running");
  const turnsMs = sum("turn");

  const head = document.createElement("div");
  head.className = "tm-task__head";
  const stat = (label, ms, showPct) => {
    const c = document.createElement("div");
    c.className = "tm-task__stat";
    const b = document.createElement("b");
    b.textContent = tmDuration(ms);
    const s = document.createElement("span");
    s.textContent = label + (showPct && total > 0 ? " · " + tmPct(ms, total) : "");
    c.append(b, s);
    head.appendChild(c);
  };
  stat(L(d.open ? "tm.soFar" : "tm.whole"), total, false);
  stat(L("tm.machine"), machine, true);
  stat(L("tm.waitStart"), sum("wait_start") + sum("wait_queue"), true);
  stat(L("tm.waitUser"), sum("wait_user"), true);
  if (sum("wait_subtasks")) stat(L("tm.waitSubtasks"), sum("wait_subtasks"), true);

  const sections = [head];
  if (!d.segments.length) {
    const p = document.createElement("p");
    p.className = "tm-note";
    p.textContent = L("tm.none");
    sections.push(p);
    box.replaceChildren(...sections);
    return;
  }

  // All turns together: what the runs themselves spent their time on.
  const parts = { prepMs: 0, retryMs: 0, dispatchMs: 0, startupMs: 0, modelMs: 0, toolsMs: 0, outputMs: 0, saveMs: 0 };
  const tools = new Map();
  let attempts = 0;
  turns.forEach(s => {
    Object.keys(parts).forEach(k => { parts[k] += s.turn[k] || 0; });
    attempts += s.turn.attempts || 1;
    (s.turn.tools || []).forEach(x => {
      const a = tools.get(x.name) || { name: x.name, count: 0, ms: 0 };
      a.count += x.count; a.ms += x.ms; tools.set(x.name, a);
    });
  });

  if (turns.length) {
    const stages = { prepMs: "prep", retryMs: "retry", dispatchMs: "dispatch", startupMs: "startup",
      modelMs: "model", toolsMs: "tools", outputMs: "output", saveMs: "save" };
    const rows = Object.entries(stages).filter(([k, key]) => parts[k] > 0 || key === "model")
      .sort((a, b) => parts[b[0]] - parts[a[0]])
      .map(([k, key]) => {
        const name = document.createElement("span");
        name.className = "tm-stage";
        const dot = document.createElement("i");
        dot.className = "tm-dot tm-" + key;
        name.append(dot, document.createTextNode(L("tm.stage." + key)));
        return [name, tmDuration(parts[k]), tmPct(parts[k], turnsMs)];
      });
    sections.push(tmTable(L("tm.runsTitle"), [L("tm.colStage"), L("tm.colDuration"), L("tm.colShare")], rows, 1));
    if (attempts > turns.length) {
      const p = document.createElement("p");
      p.className = "tm-note";
      p.textContent = L("tm.retried", { n: attempts - turns.length });
      sections.push(p);
    }
  }

  const toolList = [...tools.values()].sort((a, b) => b.ms - a.ms);
  if (toolList.length) {
    const rows = toolList.map(x => {
      const name = document.createElement("span");
      name.textContent = x.name.replace(/^mcp__superagent__/, "");
      name.title = x.name;
      return [name, String(x.count), tmDuration(x.ms), tmPct(x.ms, parts.toolsMs)];
    });
    sections.push(tmTable(L("tm.toolsTitle"), [L("tm.colTool"), L("tm.colCalls"), L("tm.colDuration"), L("tm.colShare")],
      rows, 1));
  }

  if (turns.length) {
    const rows = turns.map((s, i) => [String(i + 1), tmPhaseLabel(s.turn.label), formatDateTime(s.startedAt),
      tmDuration(s.ms), tmPct(s.ms, machine || total)]);
    sections.push(tmTable(L("tm.turnsTitle"), [L("tm.colTurn"), L("tm.colPhase"), L("tm.colStart"), L("tm.colDuration"),
      L("tm.colShare")], rows, 3));
  }

  box.replaceChildren(...sections);
}
