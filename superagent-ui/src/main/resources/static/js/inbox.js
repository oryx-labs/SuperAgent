// SuperAgent UI — Message stream: what outside messages (Feishu, DingTalk) reached the user's SuperAgent, and what
// it did. The "Messages" tab of the to-do page (todo.js switches to it). Classic script sharing one global scope with the others; index.html loads
// them in order.
"use strict";

Object.assign(api, {
  ibSummary: () => fetch("/api/v1/inbox/summary").then(kbJson),
  ibEvents: () => fetch("/api/v1/inbox/events?limit=500").then(kbJson),
  ibClusters: () => fetch("/api/v1/inbox/clusters?limit=200").then(kbJson),
  ibClusterAction: (id, action, body) => fetch("/api/v1/inbox/clusters/" + encodeURIComponent(id) + "/" + action, {
    method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body || {}),
  }).then(kbJson),
});

const IB_SOURCES = { feishu: "ib.source.feishu", dingtalk: "ib.source.dingtalk", wecom: "ib.source.wecom" };
const IB_HANDLINGS = ["delivered", "notified", "todo", "task", "read", "ignored"];

const ibel = {
  events: document.getElementById("ibEvents"),
  eventsEmpty: document.getElementById("ibEventsEmpty"),
  clusters: document.getElementById("ibClusters"),
  clustersEmpty: document.getElementById("ibClustersEmpty"),
  fPriority: document.getElementById("ibFilterPriority"),
  fHandling: document.getElementById("ibFilterHandling"),
};
let ibEventList = [];
let ibClusterList = [];

async function loadInbox() {
  const [summary, list, clusters] = await Promise.all([
    api.ibSummary().catch(() => null),
    api.ibEvents().catch(e => { showToast(e.message, true); return []; }),
    api.ibClusters().catch(() => []),
  ]);
  if (summary) setTodoMessagesCount(summary.today);
  ibEventList = list || [];
  ibClusterList = clusters || [];
  fillIbFilters();
  renderIbClusters();
  renderIbEvents();
}

/** Events: the thing a conversation is about, its state, how many messages it holds, and what the owner can do. */
function renderIbClusters() {
  if (!ibel.clusters) return;
  ibel.clusters.innerHTML = "";
  ibel.clustersEmpty.hidden = ibClusterList.length > 0;
  ibClusterList.slice(0, 30).forEach(c => {
    const tr = document.createElement("tr");
    const name = document.createElement("td");
    const title = document.createElement("div");
    title.className = "ib-cluster-title";
    title.textContent = c.title || L("ib.clusterUntitled");
    name.appendChild(title);
    if (c.summary) {
      const s = document.createElement("div");
      s.className = "ib-cluster-summary";
      s.textContent = c.summary;
      name.appendChild(s);
    }
    const state = document.createElement("td");
    const badge = document.createElement("span");
    badge.className = "ib-state is-" + c.state;
    badge.textContent = L("ib.state." + c.state);
    state.appendChild(badge);
    const count = document.createElement("td");
    count.textContent = String(c.messageCount || 0);
    const when = document.createElement("td");
    when.className = "ib-time";
    when.textContent = ibWhen(c.lastActivityAt);
    when.title = formatDateTime(c.lastActivityAt);
    const actions = document.createElement("td");
    actions.className = "ctable__actions";
    actions.append(
      ibAction(c, "noise", "ib.n.actNoise"),
      ibAction(c, "reopen", "ib.n.actReopen"),
      ibAction(c, "done", "ib.n.actDone"),
      ibAction(c, "snooze", "ib.n.actSnooze", { minutes: 60 }),
    );
    tr.append(name, state, count, when, actions);
    ibel.clusters.appendChild(tr);
  });
}

function ibAction(cluster, action, labelKey, body) {
  const b = document.createElement("button");
  b.type = "button";
  b.className = "link-btn";
  b.textContent = L(labelKey);
  b.addEventListener("click", async () => {
    b.disabled = true;
    try {
      await api.ibClusterAction(cluster.id, action, body);
      ibClusterList = await api.ibClusters();
      renderIbClusters();
      showToast(L("ib.n." + action + "Done"));
    } catch (e) {
      showToast(e.message, true);
    } finally {
      b.disabled = false;
    }
  });
  return b;
}

function fillIbFilters() {
  const fill = (sel, allLabel, options) => {
    const cur = sel.value;
    sel.innerHTML = "";
    [["", L(allLabel)], ...options].forEach(([v, label]) => {
      const o = document.createElement("option");
      o.value = v;
      o.textContent = label;
      sel.appendChild(o);
    });
    sel.value = options.some(([v]) => v === cur) ? cur : "";
  };
  fill(ibel.fPriority, "ib.allPriorities", ["P0", "P1", "P2", "IGNORE"].map(p => [p, L("ib.prio." + p)]));
  fill(ibel.fHandling, "ib.allHandlings", [["waiting", L("ib.handling.waiting")], ...IB_HANDLINGS.map(h => [h, L("ib.handling." + h)])]);
}
[ibel.fPriority, ibel.fHandling].forEach(s => s.addEventListener("change", renderIbEvents));

function renderIbEvents() {
  const prio = ibel.fPriority.value, handling = ibel.fHandling.value;
  ibel.fPriority.classList.toggle("is-set", !!prio);
  ibel.fHandling.classList.toggle("is-set", !!handling);
  const shown = ibEventList.filter(ev => (!prio || ev.priority === prio) && (!handling || (ev.handling || "waiting") === handling));
  ibel.events.innerHTML = "";
  ibel.eventsEmpty.hidden = shown.length > 0;
  ibel.eventsEmpty.textContent = L(ibEventList.length ? "ib.noMatch" : "ib.eventsEmpty");
  shown.forEach(ev => ibel.events.appendChild(ibRow(ev)));
}

/** One message: who and where (with the source's mark), the text, how urgent, what SuperAgent did, when. */
function ibRow(ev) {
  const tr = document.createElement("tr");
  const cell = (cls, ...kids) => {
    const td = document.createElement("td");
    if (cls) td.className = cls;
    td.append(...kids);
    return td;
  };
  const span = (cls, text) => {
    const s = document.createElement("span");
    s.className = cls;
    s.textContent = text;
    return s;
  };

  const mark = span("ib-src ib-src--" + ev.source, ev.source === "dingtalk" ? "钉" : ev.source === "feishu" ? "飞" : "·");
  mark.title = IB_SOURCES[ev.source] ? L(IB_SOURCES[ev.source]) : ev.source;
  const who = document.createElement("div");
  who.className = "ib-who";
  who.append(span("ib-who__name", ev.senderName || "—"), span("ib-who__chat", ev.chatName || "—"));
  const fromBox = document.createElement("div");
  fromBox.className = "ib-from";
  fromBox.append(mark, who);
  const from = cell("", fromBox);

  const text = span("ib-text", ev.text || "");
  text.title = ev.text || "";
  const msg = cell("", text);

  const prio = cell("", span("ib-prio ib-prio--" + ev.priority, L("ib.prio." + ev.priority)));
  if (ev.triageReason) {
    const r = span("ib-reason", ev.triageReason);
    r.title = ev.triageReason;
    prio.appendChild(r);
  }
  const h = ev.handling || "waiting";
  const handled = cell("", span("ib-handling is-" + h, L("ib.handling." + h)));
  const when = cell("ib-time", ibWhen(ev.receivedAt));
  when.title = formatDateTime(ev.receivedAt);
  tr.append(from, msg, prio, handled, when);
  return tr;
}

/** Today: the time; this year: month/day and time; older: the date. */
function ibWhen(iso) {
  const d = new Date(iso);
  if (isNaN(d.getTime())) return "—";
  const p = n => String(n).padStart(2, "0");
  const now = new Date();
  const hm = p(d.getHours()) + ":" + p(d.getMinutes());
  if (d.toDateString() === now.toDateString()) return hm;
  if (d.getFullYear() === now.getFullYear()) return (d.getMonth() + 1) + "/" + d.getDate() + " " + hm;
  return d.getFullYear() + "/" + (d.getMonth() + 1) + "/" + d.getDate();
}
