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
  exportAgentMemory: id => fetch("/api/v1/agents/" + encodeURIComponent(id) + "/memory/export").then(kbJson),
  importAgentMemory: (id, mode, file) => kbPost(
    "/api/v1/agents/" + encodeURIComponent(id) + "/memory/import?mode=" + encodeURIComponent(mode), file),
  userMemory: () => fetch("/api/v1/account/memory").then(kbJson),
  addUserMemoryFact: body => kbPost("/api/v1/account/memory/facts", body),
  updateUserMemoryFact: (factId, body) => fetch(
    "/api/v1/account/memory/facts/" + encodeURIComponent(factId),
    { method: "PATCH", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body) }).then(kbJson),
  deleteUserMemoryFact: factId => fetch(
    "/api/v1/account/memory/facts/" + encodeURIComponent(factId),
    { method: "DELETE" }).then(kbJson),
  exportUserMemory: () => fetch("/api/v1/account/memory/export").then(kbJson),
  importUserMemory: (mode, file) => kbPost("/api/v1/account/memory/import?mode=" + encodeURIComponent(mode), file),
});

const memEl = {
  drawer: document.getElementById("memDrawer"),
  title: document.getElementById("memTitle"),
  meta: document.getElementById("memMeta"),
  view: document.getElementById("memView"),
  digests: document.getElementById("memDigests"),
  tabs: document.getElementById("memTabs"),
  form: document.getElementById("memForm"),
  category: document.getElementById("memCategory"),
  text: document.getElementById("memText"),
  add: document.getElementById("memAdd"),
  distill: document.getElementById("memDistill"),
  exportBtn: document.getElementById("memExport"),
  importBtn: document.getElementById("memImport"),
  cancel: document.getElementById("memCancel"),
};
let memAgent = null;
let memState = null;
let memPoll = null;
let memEditing = null; // the fact being edited, null while adding
let memTab = "facts";

// The open agent's memory; a click event is not an agent.
async function openMemory(agent) {
  const target = agent && agent.id ? agent : activeAgent;
  if (!target) return;
  memAgent = target;
  memEl.title.textContent = L("mem.title", { name: memAgent.name });
  memEl.form.hidden = true;
  memSetTab("facts");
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
  const editing = !memEl.form.hidden;
  memEl.meta.textContent = s.distilling ? L("mem.distilling")
    : [s.updatedAt ? L("mem.updated", { time: formatDateTime(s.updatedAt) }) : "",
      facts.length ? L("mem.count", { n: facts.length }) : "",
    ].filter(Boolean).join(" · ");
  memEl.distill.disabled = s.distilling;
  memEl.distill.hidden = !s.canEdit || editing;
  memEl.add.hidden = !s.canEdit || editing;
  memEl.exportBtn.hidden = !s.canEdit || editing;
  memEl.importBtn.hidden = !s.canEdit || editing;
  memEl.view.hidden = memTab !== "facts";
  memEl.digests.hidden = memTab !== "digests";
  renderMemFacts(facts, s.canEdit);
  renderMemDigests();
}

function renderMemFacts(facts, canEdit) {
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
    list.forEach(f => ul.appendChild(memFactRow(f, canEdit)));
    box.appendChild(ul);
    memEl.view.appendChild(box);
  });
}

/** L1 distillation records, newest first: what each batch of conversation was boiled down to, read-only. */
function renderMemDigests() {
  memEl.digests.innerHTML = "";
  const digests = (memState.digests || []).slice().sort((a, b) =>
    String(b.toAt || b.createdAt || "").localeCompare(String(a.toAt || a.createdAt || "")));
  if (!digests.length) {
    const p = document.createElement("p");
    p.className = "kb-empty";
    p.textContent = L("mem.digestsEmpty");
    memEl.digests.appendChild(p);
    return;
  }
  digests.forEach(d => {
    const box = document.createElement("section");
    box.className = "mem-cat";
    const h = document.createElement("h4");
    h.className = "mem-cat__title";
    h.textContent = L("mem.digestRange", { from: formatDateTime(d.fromAt), to: formatDateTime(d.toAt) });
    box.appendChild(h);
    const text = document.createElement("p");
    text.className = "mem-fact__text";
    text.textContent = d.digestText;
    const meta = document.createElement("span");
    meta.className = "mem-fact__meta";
    meta.textContent = [L("mem.digestMessages", { n: d.messageCount }),
      d.status === "PENDING_MERGE" ? L("mem.digestPending") : L("mem.digestProduced"),
      d.createdAt ? formatDateTime(d.createdAt) : ""].filter(Boolean).join(" · ");
    box.append(text, meta);
    memEl.digests.appendChild(box);
  });
}

function memSetTab(tab) {
  memTab = tab === "digests" ? "digests" : "facts";
  memEl.tabs.querySelectorAll("[data-mem-tab]").forEach(b =>
    b.classList.toggle("is-active", b.dataset.memTab === memTab));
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
  memSetTab("facts");
  memEl.category.value = fact ? fact.category : "";
  memEl.text.value = fact ? fact.text : "";
  memEl.form.hidden = false;
  renderMemory();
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
memEl.tabs.querySelectorAll("[data-mem-tab]").forEach(b => b.addEventListener("click", () => {
  memSetTab(b.dataset.memTab);
  if (memState) renderMemory();
}));
memEl.distill.addEventListener("click", async () => {
  try { memState = await api.distillAgentMemory(memAgent.id); } catch (e) { showToast(e.message, true); return; }
  if (!memState.distilling) showToast(L("mem.nothingNew"), false);
  renderMemory();
  loadMemory();
});
memEl.exportBtn.addEventListener("click", async () => {
  const agent = memAgent;
  if (!agent) return;
  let file;
  try { file = await api.exportAgentMemory(agent.id); } catch (e) { showToast(e.message, true); return; }
  memDownload("agent-" + (agent.name || agent.id) + "-memory-" + memDate() + ".json", file);
  showToast(L("mem.exportDone", { facts: (file.facts || []).length, digests: (file.digests || []).length }), false);
});
memEl.importBtn.addEventListener("click", () => {
  const agent = memAgent;
  if (!agent) return;
  memOpenImport(async (mode, data) => {
    const result = await api.importAgentMemory(agent.id, mode, data);
    memImportDone(result);
    if (memAgent === agent) await loadMemory();
  });
});

// ---------- memory export / import (shared with company memory in settings.js) ----------
function memDate() { return new Date().toISOString().slice(0, 10); }

function memDownload(name, data) {
  const blob = new Blob([JSON.stringify(data, null, 2)], { type: "application/json" });
  const url = URL.createObjectURL(blob);
  const a = document.createElement("a");
  a.href = url;
  a.download = name.replace(/[\\/:*?"<>|]+/g, "_");
  document.body.appendChild(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

const memImportEl = {
  modal: document.getElementById("memImportModal"),
  source: document.getElementById("memImportSource"),
  counts: document.getElementById("memImportCounts"),
  mode: document.getElementById("memImportMode"),
  error: document.getElementById("memImportError"),
  confirm: document.getElementById("memImportConfirm"),
};
let memImportAction = null;

/** Picks a memory file, then asks before anything is written. */
function memOpenImport(onConfirm) {
  const input = document.createElement("input");
  input.type = "file";
  input.accept = ".json,application/json";
  input.addEventListener("change", async () => {
    const file = input.files && input.files[0];
    if (!file) return;
    let data;
    try { data = JSON.parse(await file.text()); } catch (e) { data = null; }
    if (!data || typeof data !== "object" || Array.isArray(data)) {
      showToast(L("mem.importBadJson"), true);
      return;
    }
    memShowImport(data, onConfirm);
  });
  input.click();
}

function memShowImport(data, onConfirm) {
  const src = data.source || {};
  memImportEl.source.textContent = src.agentName
    ? L("mem.importFromAgent", { company: src.companyId || "—", agent: src.agentName })
    : (src.companyId ? L("mem.importFromCompany", { company: src.companyId }) : L("mem.importFromUnknown"));
  memImportEl.counts.textContent = L("mem.importCounts", {
    facts: Array.isArray(data.facts) ? data.facts.length : 0,
    digests: Array.isArray(data.digests) ? data.digests.length : 0,
  });
  memImportEl.mode.value = "merge";
  memImportEl.error.hidden = true;
  memImportEl.error.textContent = "";
  memImportAction = mode => onConfirm(mode, data);
  memImportEl.modal.hidden = false;
}

function closeMemImport() {
  memImportEl.modal.hidden = true;
  memImportAction = null;
}

function memImportDone(result) {
  const r = result || {};
  let msg = L("mem.importDone", { added: r.added || 0, updated: r.updated || 0, skipped: r.skipped || 0 });
  const unresolved = r.unresolvedRefs || [];
  if (unresolved.length) msg += " " + L("mem.importUnresolved", { refs: unresolved.join(", ") });
  showToast(msg, false);
}

memImportEl.modal.querySelectorAll("[data-close]").forEach(x => x.addEventListener("click", closeMemImport));
memImportEl.confirm.addEventListener("click", async () => {
  const action = memImportAction;
  if (!action) return;
  memImportEl.confirm.disabled = true;
  memImportEl.error.hidden = true;
  try {
    await action(memImportEl.mode.value);
    closeMemImport();
  } catch (e) {
    memImportEl.error.textContent = e.message || String(e);
    memImportEl.error.hidden = false;
  } finally {
    memImportEl.confirm.disabled = false;
  }
});

// ---------- user (personal) memory — account pane ----------
let umemState = null;
let umemEditing = null;

async function umemLoad() {
  try { umemState = await api.userMemory(); } catch (e) { showToast(e.message, true); return; }
  umemRender();
}

function umemRender() {
  const s = umemState || { facts: [] };
  const facts = s.facts || [];
  const container = document.getElementById("umemFacts");
  container.innerHTML = "";
  if (!facts.length) {
    const p = document.createElement("p");
    p.className = "kb-empty";
    p.textContent = L("umem.empty");
    const first = document.createElement("button");
    first.type = "button";
    first.className = "link-btn";
    first.textContent = L("umem.emptyAdd");
    first.addEventListener("click", () => umemForm(null));
    p.append(" ", first);
    container.appendChild(p);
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
    list.forEach(f => ul.appendChild(umemFactRow(f)));
    box.appendChild(ul);
    container.appendChild(box);
  });
}

function umemFactRow(f) {
  const li = document.createElement("li");
  li.className = "mem-fact";
  const text = document.createElement("p");
  text.className = "mem-fact__text";
  text.textContent = f.text;
  const meta = document.createElement("span");
  meta.className = "mem-fact__meta";
  meta.textContent = [f.useCount ? L("mem.used", { n: f.useCount }) : "", f.updatedAt ? formatDateTime(f.updatedAt) : ""]
    .filter(Boolean).join(" · ");
  const actions = document.createElement("span");
  actions.className = "mem-fact__actions";
  const edit = document.createElement("button");
  edit.type = "button";
  edit.className = "link-btn";
  edit.textContent = L("common.edit");
  edit.addEventListener("click", () => umemForm(f));
  const del = document.createElement("button");
  del.type = "button";
  del.className = "link-btn link-btn--danger";
  del.textContent = L("common.delete");
  del.addEventListener("click", () => umemDelete(f));
  actions.append(edit, del);
  li.append(text, meta, actions);
  return li;
}

function umemForm(fact) {
  umemEditing = fact || null;
  document.getElementById("umemCategory").value = fact ? fact.category : "";
  document.getElementById("umemText").value = fact ? fact.text : "";
  document.getElementById("umemForm").hidden = false;
  document.getElementById("umemActions").hidden = true;
  document.getElementById("umemText").focus();
}

function umemCloseForm() {
  umemEditing = null;
  document.getElementById("umemForm").hidden = true;
  document.getElementById("umemActions").hidden = false;
}

async function umemSave(e) {
  e.preventDefault();
  const body = {
    category: document.getElementById("umemCategory").value.trim(),
    text: document.getElementById("umemText").value.trim(),
  };
  try {
    umemState = umemEditing
      ? await api.updateUserMemoryFact(umemEditing.id, body)
      : await api.addUserMemoryFact(body);
  } catch (err) { showToast(err.message, true); return; }
  umemEditing = null;
  document.getElementById("umemForm").hidden = true;
  document.getElementById("umemActions").hidden = false;
  showToast(L("umem.saved"), false);
  umemRender();
}

async function umemDelete(fact) {
  if (!window.confirm(L("mem.deleteConfirm", { text: fact.text }))) return;
  try { umemState = await api.deleteUserMemoryFact(fact.id); } catch (e) { showToast(e.message, true); return; }
  showToast(L("umem.deleted"), false);
  umemRender();
}

document.getElementById("umemAdd").addEventListener("click", () => umemForm(null));
document.getElementById("umemCancel").addEventListener("click", umemCloseForm);
document.getElementById("umemForm").addEventListener("submit", umemSave);
document.getElementById("umemExport").addEventListener("click", async () => {
  let file;
  try { file = await api.exportUserMemory(); } catch (e) { showToast(e.message, true); return; }
  memDownload("user-memory-" + memDate() + ".json", file);
  showToast(L("mem.exportDone", { facts: (file.facts || []).length, digests: 0 }), false);
});
document.getElementById("umemImport").addEventListener("click", () => {
  memOpenImport(async (mode, data) => {
    const result = await api.importUserMemory(mode, data);
    memImportDone(result);
    await umemLoad();
  });
});
