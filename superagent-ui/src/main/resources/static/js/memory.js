// SuperAgent UI — An agent's long-term memory drawer.
// Classic script sharing one global scope with the others; index.html loads them in order.
"use strict";

// ---------- agent memory ----------
// Facts one line each, grouped by category, plus a summary the agent reads at the start of every new conversation.
// Members read it; its owner adds, edits and deletes facts, or has the latest conversation folded in now.
Object.assign(api, {
  agentMemory: id => fetch("/api/v1/agents/" + encodeURIComponent(id) + "/memory").then(kbJson),
  addAgentMemoryFact: (id, body) => kbPost("/api/v1/agents/" + encodeURIComponent(id) + "/memory/facts", body),
  updateAgentMemoryFact: (id, factId, body) => fetch(
    "/api/v1/agents/" + encodeURIComponent(id) + "/memory/facts/" + encodeURIComponent(factId),
    { method: "PATCH", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body) }).then(kbJson),
  deleteAgentMemoryFact: (id, factId) => fetch(
    "/api/v1/agents/" + encodeURIComponent(id) + "/memory/facts/" + encodeURIComponent(factId),
    { method: "DELETE" }).then(kbJson),
  distillAgentMemory: id => kbPost("/api/v1/agents/" + encodeURIComponent(id) + "/memory/distill", {}),
});

const memEl = {
  drawer: document.getElementById("memDrawer"),
  title: document.getElementById("memTitle"),
  meta: document.getElementById("memMeta"),
  view: document.getElementById("memView"),
  form: document.getElementById("memForm"),
  category: document.getElementById("memCategory"),
  text: document.getElementById("memText"),
  add: document.getElementById("memAdd"),
  distill: document.getElementById("memDistill"),
  cancel: document.getElementById("memCancel"),
};
let memAgent = null;
let memState = null;
let memPoll = null;
let memEditing = null; // the fact being edited, null while adding

// The open agent's memory; a click event is not an agent.
async function openMemory(agent) {
  const target = agent && agent.id ? agent : activeAgent;
  if (!target) return;
  memAgent = target;
  memEl.title.textContent = L("mem.title", { name: memAgent.name });
  memEl.form.hidden = true;
  memEl.drawer.hidden = false;
  await loadMemory();
}

async function loadMemory() {
  const agent = memAgent;
  let state;
  try { state = await api.agentMemory(agent.id); } catch (e) { showToast(e.message, true); return; }
  if (memAgent !== agent) return;
  memState = state;
  renderMemory();
  // While a run is folding conversation in, check back until it's done.
  clearTimeout(memPoll);
  if (state.distilling && !memEl.drawer.hidden) memPoll = setTimeout(loadMemory, 3000);
}

function renderMemory() {
  const s = memState;
  const facts = s.facts || [];
  memEl.meta.textContent = s.distilling ? L("mem.distilling")
    : [s.updatedAt ? L("mem.updated", { time: formatDateTime(s.updatedAt) }) : "",
      facts.length ? L("mem.count", { n: facts.length }) : "",
    ].filter(Boolean).join(" · ");
  memEl.distill.disabled = s.distilling;
  memEl.distill.hidden = !s.canEdit || !memEl.form.hidden;
  memEl.add.hidden = !s.canEdit || !memEl.form.hidden;
  memEl.view.innerHTML = "";
  if (!facts.length) {
    const p = document.createElement("p");
    p.className = "kb-empty";
    p.textContent = L("mem.empty");
    memEl.view.appendChild(p);
    return;
  }
  const groups = new Map();
  facts.forEach(f => {
    const key = f.category || L("mem.other");
    if (!groups.has(key)) groups.set(key, []);
    groups.get(key).push(f);
  });
  groups.forEach((list, category) => {
    const box = document.createElement("section");
    box.className = "mem-cat";
    const h = document.createElement("h4");
    h.className = "mem-cat__title";
    h.textContent = category;
    box.appendChild(h);
    const ul = document.createElement("ul");
    ul.className = "mem-cat__list";
    list.forEach(f => ul.appendChild(memFactRow(f, s.canEdit)));
    box.appendChild(ul);
    memEl.view.appendChild(box);
  });
}

function memFactRow(f, canEdit) {
  const li = document.createElement("li");
  li.className = "mem-fact";
  const text = document.createElement("p");
  text.className = "mem-fact__text";
  text.textContent = f.text;
  const meta = document.createElement("span");
  meta.className = "mem-fact__meta";
  meta.textContent = [memSource(f.sourceRef), f.pinned ? L("mem.pinned") : "",
    f.useCount ? L("mem.used", { n: f.useCount }) : "", f.updatedAt ? formatDateTime(f.updatedAt) : ""]
    .filter(Boolean).join(" · ");
  li.append(text, meta);
  if (canEdit) {
    const actions = document.createElement("span");
    actions.className = "mem-fact__actions";
    const edit = document.createElement("button");
    edit.type = "button";
    edit.className = "btn link-btn btn--sm";
    edit.textContent = L("common.edit");
    edit.addEventListener("click", () => memForm(f));
    const del = document.createElement("button");
    del.type = "button";
    del.className = "btn link-btn link-btn--danger btn--sm";
    del.textContent = L("common.delete");
    del.addEventListener("click", () => deleteMemFact(f));
    actions.append(edit, del);
    li.appendChild(actions);
  }
  return li;
}

/** A fact's origin: the conversation or task it came from, when it says. */
function memSource(ref) {
  if (!ref) return "";
  if (ref.startsWith("chat:")) return L("mem.fromChat");
  if (ref.startsWith("task:")) return L("mem.fromTask");
  return ref;
}

function memForm(fact) {
  memEditing = fact || null;
  memEl.category.value = fact ? fact.category : "";
  memEl.text.value = fact ? fact.text : "";
  memEl.form.hidden = false;
  memEl.add.hidden = true;
  memEl.distill.hidden = true;
  memEl.text.focus();
}

function closeMemForm() {
  memEditing = null;
  memEl.form.hidden = true;
  renderMemory();
}

async function saveMemFact() {
  const body = { category: memEl.category.value.trim(), text: memEl.text.value.trim() };
  let state;
  try {
    state = memEditing
      ? await api.updateAgentMemoryFact(memAgent.id, memEditing.id, body)
      : await api.addAgentMemoryFact(memAgent.id, body);
  } catch (e) { showToast(e.message, true); return; }
  memState = state;
  memEditing = null;
  memEl.form.hidden = true;
  showToast(L("mem.saved"), false);
  renderMemory();
}

async function deleteMemFact(fact) {
  if (!window.confirm(L("mem.deleteConfirm", { text: fact.text }))) return;
  try { memState = await api.deleteAgentMemoryFact(memAgent.id, fact.id); } catch (e) { showToast(e.message, true); return; }
  showToast(L("mem.deleted"), false);
  renderMemory();
}

function closeMemory() {
  memEl.drawer.hidden = true;
  clearTimeout(memPoll);
}

document.getElementById("agentMemoryBtn").addEventListener("click", openMemory);
memEl.drawer.querySelectorAll("[data-close]").forEach(x => x.addEventListener("click", closeMemory));
memEl.add.addEventListener("click", () => memForm(null));
memEl.cancel.addEventListener("click", () => closeMemForm());
memEl.form.addEventListener("submit", e => { e.preventDefault(); saveMemFact(); });
memEl.distill.addEventListener("click", async () => {
  try { memState = await api.distillAgentMemory(memAgent.id); } catch (e) { showToast(e.message, true); return; }
  if (!memState.distilling) showToast(L("mem.nothingNew"), false);
  renderMemory();
  loadMemory();
});
