// SuperAgent UI — System settings (admin).
// Classic script sharing one global scope with the others; index.html loads them in order.
"use strict";

// ---------- system settings (admin) ----------
Object.assign(api, {
  getSettings: () => fetch("/api/v1/settings").then(r => r.json()),
  updateSettings: body => fetch("/api/v1/settings", {
    method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body),
  }).then(r => r.json()),
  getInboxSettings: () => fetch("/api/v1/settings/inbox").then(r => r.json()),
  getInboxSuggestions: () => fetch("/api/v1/inbox/rule-suggestions").then(r => r.json()),
  getPersonalWorkers: () => fetch("/api/v1/settings/personal-workers").then(r => r.json()),
  putPersonalWorkers: body => fetch("/api/v1/settings/personal-workers", {
    method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body),
  }).then(r => r.json()),
  updateInboxSettings: body => fetch("/api/v1/settings/inbox", {
    method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body),
  }).then(r => r.json()),
  getMediaSettings: () => fetch("/api/v1/media/transcribe-settings").then(kbJson),
  putMediaSettings: body => fetch("/api/v1/media/transcribe-settings", {
    method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body),
  }).then(kbJson),
  companyMemory: () => fetch("/api/v1/company/memory").then(r => r.json()),
  addCompanyMemoryFact: body => fetch("/api/v1/company/memory/facts", {
    method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body),
  }).then(r => r.json()),
  updateCompanyMemoryFact: (id, body) => fetch("/api/v1/company/memory/facts/" + encodeURIComponent(id), {
    method: "PATCH", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body),
  }).then(r => r.json()),
  deleteCompanyMemoryFact: id => fetch("/api/v1/company/memory/facts/" + encodeURIComponent(id),
    { method: "DELETE" }).then(r => r.json()),
  companyInsights: () => fetch("/api/v1/company/memory/insights").then(r => r.json()),
  promoteCompanyInsight: text => fetch("/api/v1/company/memory/insights/promote", {
    method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ text }),
  }).then(r => r.json()),
});

const listOf = value => (value || "").split(",").map(s => s.trim()).filter(Boolean);

/** What people's own corrections suggest: adding a source to the blocked list is a click, then Save. */
async function renderInboxSuggestions() {
  if (!sel.inboxSuggestions) return;
  let list = [];
  try {
    const res = await api.getInboxSuggestions();
    list = (res && res.data) || [];
  } catch (e) {
    list = [];
  }
  sel.inboxSuggestionList.innerHTML = "";
  sel.inboxSuggestions.hidden = list.length === 0;
  list.forEach(s => {
    const li = document.createElement("li");
    const text = document.createElement("span");
    text.textContent = s.suggestion;
    const apply = document.createElement("button");
    apply.type = "button";
    apply.className = "link-btn";
    apply.textContent = L("settings.inboxSuggestionApply");
    apply.addEventListener("click", () => {
      if (s.kind === "keyword") {
        const words = listOf(sel.inboxBlockedKeywords.value);
        if (!words.includes(s.value)) words.push(s.value);
        sel.inboxBlockedKeywords.value = words.join(", ");
      } else if (s.kind === "dnd") {
        const [start, end] = String(s.value).split("-");
        sel.inboxDndStart.value = start || "";
        sel.inboxDndEnd.value = end || "";
      } else {
        const values = listOf(sel.inboxBlockedSources.value);
        if (!values.includes(s.value)) values.push(s.value);
        sel.inboxBlockedSources.value = values.join(", ");
      }
      apply.disabled = true;
      apply.textContent = L("settings.inboxSuggestionApplied");
    });
    li.append(text, apply);
    sel.inboxSuggestionList.appendChild(li);
  });
}

// Default model: a single-choice dropdown in the same style as the ones below, grouped by tier. Keeps the value
// itself ("" = no model picked), because it is no longer a native select.
const agentModelPick = {
  root: document.getElementById("sfAgentModel"),
  trigger: document.getElementById("sfAgentModelTrigger"),
  menu: document.getElementById("sfAgentModelMenu"),
  rows: [], // {group} headings and {value,label} choices, in the order shown
  value: "",
  placeholder: "",
  disabled: false,
  render() {
    const nodes = [];
    let last = null;
    this.rows.forEach(r => {
      if (r.group !== undefined) {
        if (r.group && r.group !== last) {
          const h = document.createElement("p");
          h.className = "multi-select__group";
          h.textContent = r.group;
          nodes.push(h);
        }
        last = r.group;
        return;
      }
      const b = document.createElement("button");
      b.type = "button";
      b.className = "multi-select__option multi-select__option--single" + (r.value === this.value ? " is-current" : "");
      b.setAttribute("role", "option");
      b.setAttribute("aria-selected", String(r.value === this.value));
      const name = document.createElement("span");
      name.className = "multi-select__name";
      name.textContent = r.label;
      const check = document.createElement("span");
      check.className = "multi-select__check";
      check.textContent = r.value === this.value ? "✓" : "";
      b.append(name, check);
      b.addEventListener("click", () => {
        this.value = r.value;
        this.render();
        this.paint();
        closeAgentModelMenu();
      });
      nodes.push(b);
    });
    this.menu.replaceChildren(...nodes);
  },
  paint() {
    this.trigger.replaceChildren();
    const picked = this.rows.find(r => r.value !== undefined && r.value === this.value);
    const span = document.createElement("span");
    if (this.value) {
      span.className = "multi-select__name";
      span.textContent = picked ? picked.label : this.value;
    } else {
      span.className = "multi-select__placeholder";
      span.textContent = this.placeholder;
    }
    this.trigger.appendChild(span);
    this.trigger.disabled = this.disabled;
    this.root.classList.toggle("is-unavailable", this.disabled);
  },
};

function closeAgentModelMenu() {
  agentModelPick.menu.hidden = true;
  agentModelPick.trigger.setAttribute("aria-expanded", "false");
}

agentModelPick.trigger.addEventListener("click", () => {
  if (agentModelPick.disabled) return;
  const open = agentModelPick.menu.hidden;
  agentModelPick.menu.hidden = !open;
  agentModelPick.trigger.setAttribute("aria-expanded", String(open));
});
document.addEventListener("click", e => { if (!agentModelPick.root.contains(e.target)) closeAgentModelMenu(); });
agentModelPick.root.addEventListener("keydown", e => {
  if (e.key === "Escape" && !agentModelPick.menu.hidden) {
    e.stopPropagation();
    closeAgentModelMenu();
    agentModelPick.trigger.focus();
  }
});

const sel = {
  form: document.getElementById("settingsForm"),
  companyName: document.getElementById("sfCompanyName"),
  logoPreview: document.getElementById("sfLogoPreview"),
  logoInput: document.getElementById("sfLogoInput"),
  logoReset: document.getElementById("sfLogoReset"),
  companyShortName: document.getElementById("sfCompanyShortName"),
  userQuota: document.getElementById("sfUserQuota"),
  displayCurrency: document.getElementById("sfDisplayCurrency"),
  cnyRate: document.getElementById("sfCnyRate"),
  cnyRateField: document.getElementById("sfCnyRateField"),
  qoderCredit: document.getElementById("sfQoderCredit"),
  publicUrl: document.getElementById("sfPublicUrl"),
  chatMaxToolCalls: document.getElementById("sfChatMaxToolCalls"),
  inboxQuiet: document.getElementById("sfInboxQuiet"),
  inboxDigest: document.getElementById("sfInboxDigest"),
  inboxUpgradeNotify: document.getElementById("sfInboxUpgradeNotify"),
  inboxUpgradeTodo: document.getElementById("sfInboxUpgradeTodo"),
  inboxBlockedKeywords: document.getElementById("sfInboxBlockedKeywords"),
  inboxBlockedSources: document.getElementById("sfInboxBlockedSources"),
  inboxAutoTask: document.getElementById("sfInboxAutoTask"),
  inboxAutoTaskCreate: document.getElementById("sfInboxAutoTaskCreate"),
  inboxAutoTaskKeywords: document.getElementById("sfInboxAutoTaskKeywords"),
  inboxAutoTaskMax: document.getElementById("sfInboxAutoTaskMax"),
  inboxAutoTaskProjectMax: document.getElementById("sfInboxAutoTaskProjectMax"),
  inboxImportantPeople: document.getElementById("sfInboxImportantPeople"),
  inboxUrgentWords: document.getElementById("sfInboxUrgentWords"),
  inboxDndStart: document.getElementById("sfInboxDndStart"),
  inboxDndEnd: document.getElementById("sfInboxDndEnd"),
  inboxNotifyPerHour: document.getElementById("sfInboxNotifyPerHour"),
  inboxActionThreshold: document.getElementById("sfInboxActionThreshold"),
  inboxModelDecide: document.getElementById("sfInboxModelDecide"),
  inboxModelDecideMax: document.getElementById("sfInboxModelDecideMax"),
  inboxModelDecideModel: document.getElementById("sfInboxModelDecideModel"),
  inboxSemanticMerge: document.getElementById("sfInboxSemanticMerge"),
  inboxMergeWindowDays: document.getElementById("sfInboxMergeWindowDays"),
  inboxSuggestions: document.getElementById("sfInboxSuggestions"),
  inboxSuggestionList: document.getElementById("sfInboxSuggestionList"),
  docStyleOn: document.getElementById("sfDocStyleOn"),
  docStyleSkill: document.getElementById("sfDocStyleSkill"),
  mediaAuto: document.getElementById("sfMediaAuto"),
  mediaMaxMinutes: document.getElementById("sfMediaMaxMinutes"),
  mediaSave: document.getElementById("sfMediaSave"),
  missing: document.getElementById("sfAgentModelMissing"),
  filtered: document.getElementById("sfAgentModelFiltered"),
  status: document.getElementById("sfStatus"),
};

// ---------- tabs: one form split by kind; the requirement source tab loads when opened ----------
const settingsTabs = document.getElementById("settingsTabs");
let settingsTab = "company";

function showSettingsTab(tab) {
  if (currentView === "settings") setDetailHash("settings", tab); // a refresh comes back to this tab
  settingsTab = tab;
  settingsTabs.querySelectorAll("[data-settings-tab]").forEach(b => {
    const on = b.dataset.settingsTab === tab;
    b.classList.toggle("is-active", on);
    b.setAttribute("aria-selected", String(on));
  });
  document.querySelectorAll("[data-settings-panel]").forEach(p => { p.hidden = p.dataset.settingsPanel !== tab; });
  document.getElementById("settingsActions").hidden = tab === "notify";
  if (tab === "notify" && typeof nfLoad === "function") nfLoad();
  if (tab === "memory") cmemLoad();
}
settingsTabs.addEventListener("click", e => {
  const b = e.target.closest("[data-settings-tab]");
  if (b) showSettingsTab(b.dataset.settingsTab);
});

async function loadSystemSettings() {
  try { const res = await api.getSettings(); systemSettings = (res && res.data) || {}; } catch (e) { systemSettings = {}; }
}

async function loadSettingsForm() {
  sel.status.textContent = "";
  const [{ groups, listed, failed }] = await Promise.all([loadChatModels(), loadSystemSettings()]);
  const ok = groups.reduce((n, g) => n + g.models.length, 0);
  const current = systemSettings.agentDefaultModel || "";
  sel.companyName.value = systemSettings.companyName || "";
  loadOrgSuite();
  loadOwnerCard();
  loadCompanyStatus();
  refreshLogo();
  sel.companyShortName.value = systemSettings.companyShortName || "";
  sel.userQuota.value = systemSettings.userMonthlyQuotaUsd ?? 500;
  fillDisplayCurrency();
  sel.publicUrl.value = systemSettings.publicUrl || "";
  loadPluginSettings();
  loadMediaSettings();
  sel.chatMaxToolCalls.value = systemSettings.chatTurnMaxToolCalls ?? 0;
  sel.docStyleOn.checked = systemSettings.docStyleOn !== false;
  fillDocStyleSkills(systemSettings.docStyleSkill || "");
  try {
    const inbox = await api.getInboxSettings();
    const s = (inbox && inbox.data) || {};
    sel.inboxQuiet.value = s.quietMinutes ?? 30;
    sel.inboxDigest.value = s.digestTime || "09:00";
    sel.inboxUpgradeNotify.checked = s.upgradeNotify !== false;
    sel.inboxUpgradeTodo.checked = s.upgradeTodo !== false;
    sel.inboxBlockedKeywords.value = (s.blockedKeywords || []).join(", ");
    sel.inboxBlockedSources.value = (s.blockedSources || []).join(", ");
    sel.inboxAutoTask.checked = s.autoTask === true;
    sel.inboxAutoTaskCreate.checked = s.autoTaskCreate === true;
    sel.inboxAutoTaskKeywords.value = (s.autoTaskKeywords || []).join(", ");
    sel.inboxAutoTaskMax.value = s.autoTaskMax || 5;
    sel.inboxAutoTaskProjectMax.value = s.autoTaskProjectMax || 5;
    sel.inboxImportantPeople.value = (s.importantPeople || []).join(", ");
    sel.inboxUrgentWords.value = (s.urgentWords || []).join(", ");
    sel.inboxDndStart.value = s.dndStart || "";
    sel.inboxDndEnd.value = s.dndEnd || "";
    sel.inboxNotifyPerHour.value = s.notifyPerHour ?? 0;
    sel.inboxActionThreshold.value = s.actionThreshold ?? 0;
    sel.inboxModelDecide.checked = s.modelDecide === true;
    sel.inboxModelDecideMax.value = s.modelDecideMax ?? 100;
    sel.inboxModelDecideModel.value = s.modelDecideModel || "";
    sel.inboxSemanticMerge.checked = s.semanticMerge !== false;
    sel.inboxMergeWindowDays.value = s.mergeWindowDays ?? 7;
    renderInboxSuggestions();
  } catch (e) { /* keep the defaults */ }

  renderModelChoices(groups, listed, failed, current);
  backupModels = (systemSettings.backupModels || []).slice();
  backupGroups = groups;
  renderBackupModels();
  loadFixedModels();
  if (!failed && !ok) waitForModels();
}

/** The default-model dropdown, from the models that pass the check; {@code current} stays selected. */
function renderModelChoices(groups, listed, failed, current) {
  const ok = groups.reduce((n, g) => n + g.models.length, 0);
  const label = m => m.displayName && m.displayName !== m.id ? m.displayName + " (" + m.id + ")" : m.id;
  // Nothing picked = the most expensive model that can run; say so, or that nothing can.
  const auto = L(failed || ok ? "settings.modelAuto" : "chat.noModel");
  const rows = [{ group: null }, { value: "", label: auto }];
  tierGroups(groups).forEach(gr => {
    rows.push({ group: gr.label });
    gr.models.forEach(m => rows.push({ value: m.id, label: label(m) }));
  });
  // Keep a saved value pickable even if it no longer passes the check.
  if (current && !groups.some(g => g.models.some(m => m.id === current))) {
    rows.push({ group: L("settings.modelCurrent") }, { value: current, label: current });
  }
  agentModelPick.rows = rows;
  agentModelPick.value = current || "";
  agentModelPick.placeholder = auto;
  const none = !failed && !ok;
  agentModelPick.disabled = none && !current;
  agentModelPick.render();
  agentModelPick.paint();
  sel.missing.hidden = !none;
  sel.filtered.hidden = !ok || ok === listed;
  sel.filtered.textContent = L("settings.modelsFiltered", { ok, total: listed });
}

// Opened right after a start, the models may not have passed their check yet: look again for a while, and refresh
// only the model choices when they appear, so nothing typed into the form meanwhile is lost.
const MODEL_WAIT_MS = 5000, MODEL_WAIT_TRIES = 24;
let modelWait = null;
function waitForModels(tries = MODEL_WAIT_TRIES) {
  clearTimeout(modelWait);
  modelWait = setTimeout(async () => {
    if (document.querySelector('[data-pane="settings"]').hidden) return; // left the page: loading it again restarts this
    const { groups, listed, failed } = await loadChatModels();
    if (failed || !groups.length) {
      if (tries > 1) waitForModels(tries - 1);
      return;
    }
    renderModelChoices(groups, listed, failed, agentModelPick.value);
    backupGroups = groups;
    renderBackupModels();
    refreshFixedOffered();
  }, MODEL_WAIT_MS);
}

// Backup models: where conversations go, in order, when the default model can't run.
// A multi-select dropdown; the order models are ticked in is the order they're tried.
let backupModels = [];
let backupGroups = [];
const backupSelect = {
  root: document.getElementById("sfBackup"),
  trigger: document.getElementById("sfBackupTrigger"),
  menu: document.getElementById("sfBackupMenu"),
};
function renderBackupModels() {
  backupSelect.menu.replaceChildren();
  const offered = tierGroups(backupGroups).flatMap(g => g.models.map(m => ({ group: g.label, model: m })));
  // A saved backup that no longer passes the check stays listed, so it can be unticked.
  backupModels.filter(id => !offered.some(o => o.model.id === id))
    .forEach(id => offered.push({ group: L("settings.modelCurrent"), model: { id } }));
  if (!offered.length) {
    const p = document.createElement("p");
    p.className = "multi-select__empty";
    p.textContent = L("settings.modelsMissing");
    backupSelect.menu.appendChild(p);
  }
  let lastGroup = null;
  offered.forEach(({ group, model: m }) => {
    if (group !== lastGroup) {
      const h = document.createElement("p");
      h.className = "multi-select__group";
      h.textContent = group;
      backupSelect.menu.appendChild(h);
      lastGroup = group;
    }
    const label = document.createElement("label");
    label.className = "multi-select__option";
    label.setAttribute("role", "option");
    const cb = document.createElement("input");
    cb.type = "checkbox";
    cb.checked = backupModels.includes(m.id);
    label.setAttribute("aria-selected", String(cb.checked));
    cb.addEventListener("change", () => {
      backupModels = backupModels.filter(id => id !== m.id);
      if (cb.checked) backupModels.push(m.id);
      label.setAttribute("aria-selected", String(cb.checked));
      renderBackupTrigger();
    });
    const name = document.createElement("span");
    name.className = "multi-select__name";
    name.textContent = m.displayName && m.displayName !== m.id ? m.displayName + " (" + m.id + ")" : m.id;
    label.append(cb, name);
    backupSelect.menu.appendChild(label);
  });
  renderBackupTrigger();
}
function renderBackupTrigger() {
  backupSelect.trigger.replaceChildren();
  if (!backupModels.length) {
    const ph = document.createElement("span");
    ph.className = "multi-select__placeholder";
    ph.textContent = L("settings.backupAuto");
    backupSelect.trigger.appendChild(ph);
    return;
  }
  backupModels.forEach((id, i) => {
    const chip = document.createElement("span");
    chip.className = "multi-select__chip";
    chip.textContent = (i + 1) + ". " + id;
    backupSelect.trigger.appendChild(chip);
  });
}
function closeBackupMenu() {
  backupSelect.menu.hidden = true;
  backupSelect.trigger.setAttribute("aria-expanded", "false");
}
backupSelect.trigger.addEventListener("click", () => {
  const open = backupSelect.menu.hidden;
  backupSelect.menu.hidden = !open;
  backupSelect.trigger.setAttribute("aria-expanded", String(open));
});
document.addEventListener("click", e => { if (!backupSelect.root.contains(e.target)) closeBackupMenu(); });
backupSelect.root.addEventListener("keydown", e => { if (e.key === "Escape" && !backupSelect.menu.hidden) { e.stopPropagation(); closeBackupMenu(); backupSelect.trigger.focus(); } });

// Fixed task models: only models with "use for tasks" on can be picked; they're tried cheapest first, so they're
// listed (and numbered) in price order rather than in the order ticked.
let fixedModels = [];
let fixedOffered = []; // model-price rows with forTasks on, cheapest first
const fixedSelect = {
  on: document.getElementById("sfFixedOn"),
  field: document.getElementById("sfFixedField"),
  root: document.getElementById("sfFixed"),
  trigger: document.getElementById("sfFixedTrigger"),
  menu: document.getElementById("sfFixedMenu"),
};
async function loadFixedModels() {
  fixedModels = (systemSettings.taskFixedModels || []).slice();
  fixedSelect.on.checked = !!systemSettings.taskFixedModelsOn;
  fixedSelect.field.hidden = !fixedSelect.on.checked;
  await refreshFixedOffered();
}
/** The models tasks may be held to; the ticks made so far stay. */
async function refreshFixedOffered() {
  try { fixedOffered = ((await api.mpOverview()) || {}).models || []; } catch (e) { fixedOffered = []; }
  fixedOffered = fixedOffered.filter(m => m.forTasks && m.enabled && m.available);
  renderFixedModels();
}
const fixedOrder = () => fixedOffered.map(m => m.id).filter(id => fixedModels.includes(id))
  .concat(fixedModels.filter(id => !fixedOffered.some(m => m.id === id)));
function renderFixedModels() {
  fixedSelect.menu.replaceChildren();
  // A saved model that can't be used for tasks any more stays listed, so it can be unticked.
  const stale = fixedModels.filter(id => !fixedOffered.some(m => m.id === id));
  if (!fixedOffered.length && !stale.length) {
    const p = document.createElement("p");
    p.className = "multi-select__empty";
    p.textContent = L("settings.fixedNone");
    fixedSelect.menu.appendChild(p);
  }
  const option = (id, hint) => {
    const label = document.createElement("label");
    label.className = "multi-select__option";
    label.setAttribute("role", "option");
    const cb = document.createElement("input");
    cb.type = "checkbox";
    cb.checked = fixedModels.includes(id);
    label.setAttribute("aria-selected", String(cb.checked));
    cb.addEventListener("change", () => {
      fixedModels = fixedModels.filter(x => x !== id);
      if (cb.checked) fixedModels.push(id);
      label.setAttribute("aria-selected", String(cb.checked));
      renderFixedTrigger();
    });
    const name = document.createElement("span");
    name.className = "multi-select__name";
    name.textContent = hint ? id + " · " + hint : id;
    label.append(cb, name);
    fixedSelect.menu.appendChild(label);
  };
  // By the same tiers the chat and the default-model picker use; inside a tier, cheapest first (the order offered).
  const byCli = new Map();
  fixedOffered.forEach(m => {
    const key = m.cli || "other";
    if (!byCli.has(key)) byCli.set(key, []);
    byCli.get(key).push(m);
  });
  tierGroups([...byCli.entries()].map(([key, models]) => ({ label: key, models }))).forEach(gr => {
    const h = document.createElement("p");
    h.className = "multi-select__group";
    h.textContent = gr.label;
    fixedSelect.menu.appendChild(h);
    gr.models.forEach(m => option(m.id, [m.cli, m.input == null ? null : "$" + m.input + " / $" + m.output].filter(Boolean).join(" · ")));
  });
  if (stale.length) {
    const h = document.createElement("p");
    h.className = "multi-select__group";
    h.textContent = L("settings.fixedUnavailable");
    fixedSelect.menu.appendChild(h);
    stale.forEach(id => option(id, null));
  }
  renderFixedTrigger();
}
function renderFixedTrigger() {
  fixedSelect.trigger.replaceChildren();
  const ids = fixedOrder();
  if (!ids.length) {
    const ph = document.createElement("span");
    ph.className = "multi-select__placeholder";
    ph.textContent = L("settings.fixedPick");
    fixedSelect.trigger.appendChild(ph);
    return;
  }
  ids.forEach((id, i) => {
    const chip = document.createElement("span");
    chip.className = "multi-select__chip";
    chip.textContent = (i + 1) + ". " + id;
    fixedSelect.trigger.appendChild(chip);
  });
}
function closeFixedMenu() {
  fixedSelect.menu.hidden = true;
  fixedSelect.trigger.setAttribute("aria-expanded", "false");
}
fixedSelect.on.addEventListener("change", () => { fixedSelect.field.hidden = !fixedSelect.on.checked; });
fixedSelect.trigger.addEventListener("click", () => {
  const open = fixedSelect.menu.hidden;
  fixedSelect.menu.hidden = !open;
  fixedSelect.trigger.setAttribute("aria-expanded", String(open));
});
document.addEventListener("click", e => { if (!fixedSelect.root.contains(e.target)) closeFixedMenu(); });
fixedSelect.root.addEventListener("keydown", e => { if (e.key === "Escape" && !fixedSelect.menu.hidden) { e.stopPropagation(); closeFixedMenu(); fixedSelect.trigger.focus(); } });

function fillDisplayCurrency() {
  sel.displayCurrency.value = systemSettings.displayCurrency === "CNY" ? "CNY" : "USD";
  sel.cnyRate.value = systemSettings.cnyExchangeRate ?? 7.2;
  sel.qoderCredit.value = systemSettings.qoderCreditPriceCny ?? "";
  showCnyRate();
}
// The rate also turns the Qoder credit price (CNY) into USD.
function showCnyRate() {
  sel.cnyRateField.hidden = sel.displayCurrency.value !== "CNY" && !(Number(sel.qoderCredit.value) > 0);
}
sel.displayCurrency.addEventListener("change", showCnyRate);
sel.qoderCredit.addEventListener("input", showCnyRate);

sel.form.addEventListener("submit", async e => {
  e.preventDefault();
  sel.status.textContent = "";
  const cny = sel.displayCurrency.value === "CNY" || Number(sel.qoderCredit.value) > 0;
  const rate = Number(sel.cnyRate.value);
  if (cny && (sel.cnyRate.value.trim() === "" || !(rate > 0))) {
    sel.status.textContent = L("settings.saveFailed") + " " + L("settings.cnyRateInvalid");
    sel.cnyRate.focus();
    return;
  }
  try {
    const res = await api.updateSettings({
      // "" clears; null would keep the saved value
      agentDefaultModel: agentModelPick.value,
      companyName: sel.companyName.value.trim(),
      companyShortName: sel.companyShortName.value.trim(),
      userMonthlyQuotaUsd: sel.userQuota.value === "" ? null : Number(sel.userQuota.value),
      displayCurrency: sel.displayCurrency.value,
      cnyExchangeRate: cny ? sel.cnyRate.value.trim() : null, // not in use: the saved rate is kept
      qoderCreditPriceCny: sel.qoderCredit.value.trim() === "" ? 0 : Number(sel.qoderCredit.value), // 0 clears it
      publicUrl: sel.publicUrl.value.trim(), // "" clears it
      backupModels,
      taskFixedModelsOn: fixedSelect.on.checked,
      taskFixedModels: fixedOrder(),
      chatTurnMaxToolCalls: sel.chatMaxToolCalls.value === "" ? null : Number(sel.chatMaxToolCalls.value),
      docStyleOn: sel.docStyleOn.checked,
      docStyleSkill: sel.docStyleSkill.value,
    });
    if (!res || !res.data) throw new Error((res && res.message) || "no data");
    await savePluginSettings();
    // The inbox rules live on their own endpoint; blank digest time restores the default.
    const inbox = await api.updateInboxSettings({
      quietMinutes: sel.inboxQuiet.value === "" ? null : Number(sel.inboxQuiet.value),
      digestTime: sel.inboxDigest.value || "",
      upgradeNotify: sel.inboxUpgradeNotify.checked,
      upgradeTodo: sel.inboxUpgradeTodo.checked,
      blockedKeywords: listOf(sel.inboxBlockedKeywords.value),
      blockedSources: listOf(sel.inboxBlockedSources.value),
      autoTask: sel.inboxAutoTask.checked,
      autoTaskCreate: sel.inboxAutoTaskCreate.checked,
      autoTaskKeywords: listOf(sel.inboxAutoTaskKeywords.value),
      autoTaskMax: Number(sel.inboxAutoTaskMax.value) || 5,
      autoTaskProjectMax: Number(sel.inboxAutoTaskProjectMax.value) || 5,
      importantPeople: listOf(sel.inboxImportantPeople.value),
      urgentWords: listOf(sel.inboxUrgentWords.value),
      dndStart: sel.inboxDndStart.value || "",
      dndEnd: sel.inboxDndEnd.value || "",
      notifyPerHour: Number(sel.inboxNotifyPerHour.value) || 0,
      actionThreshold: sel.inboxActionThreshold.value === "" ? 0 : Number(sel.inboxActionThreshold.value),
      modelDecide: sel.inboxModelDecide.checked,
      modelDecideMax: Number(sel.inboxModelDecideMax.value) || 0,
      modelDecideModel: sel.inboxModelDecideModel.value.trim(),
      semanticMerge: sel.inboxSemanticMerge.checked,
      mergeWindowDays: Number(sel.inboxMergeWindowDays.value) || 7,
    });
    if (inbox && inbox.data) {
      sel.inboxQuiet.value = inbox.data.quietMinutes;
      sel.inboxDigest.value = inbox.data.digestTime;
      sel.inboxUpgradeNotify.checked = inbox.data.upgradeNotify !== false;
      sel.inboxUpgradeTodo.checked = inbox.data.upgradeTodo !== false;
    }
    systemSettings = res.data;
  sel.chatMaxToolCalls.value = systemSettings.chatTurnMaxToolCalls ?? 0;
    sel.docStyleOn.checked = systemSettings.docStyleOn !== false;
    fillDocStyleSkills(systemSettings.docStyleSkill || "");
    backupModels = (systemSettings.backupModels || []).slice();
    renderBackupModels();
    fixedModels = (systemSettings.taskFixedModels || []).slice();
    fixedSelect.on.checked = !!systemSettings.taskFixedModelsOn;
    renderFixedModels();
    fillDisplayCurrency();
    sel.status.textContent = L("settings.saved");
      if (currentMe) {
      currentMe.companyName = systemSettings.companyName;
      currentMe.companyShortName = systemSettings.companyShortName;
      renderAccount();
    }
    if (activeAgent) renderAgentPanel(activeAgent);
  } catch (err) {
    sel.status.textContent = L("settings.saveFailed") + " " + err.message;
  }
});

// ---------- voice transcription: on demand or automatic on arrival, and the length cap ----------
async function loadMediaSettings() {
  try {
    const s = await api.getMediaSettings();
    sel.mediaAuto.checked = !!s.autoChannel;
    sel.mediaMaxMinutes.value = s.maxMinutes;
  } catch (e) { showToast(e.message, true); }
}

sel.mediaSave.addEventListener("click", async () => {
  sel.mediaSave.disabled = true;
  try {
    const s = await api.putMediaSettings({
      autoChannel: sel.mediaAuto.checked,
      maxMinutes: Number(sel.mediaMaxMinutes.value),
    });
    sel.mediaAuto.checked = !!s.autoChannel;
    sel.mediaMaxMinutes.value = s.maxMinutes;
    showToast(L("common.saved"));
  } catch (e) { showToast(e.message, true); }
  finally { sel.mediaSave.disabled = false; }
});

// ---------- the company logo ----------// Applied the moment it's chosen (no Save needed); the sign-in page and the top left both show it.
Object.assign(api, {
  hasLogo: () => fetch("/api/v1/settings/logo").then(kbJson),
  setLogo: data => fetch("/api/v1/settings/logo", {
    method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ data }),
  }).then(kbJson),
  resetLogo: () => fetch("/api/v1/settings/logo", { method: "DELETE" }).then(kbJson),
});

async function refreshLogo() {
  const bust = "/api/v1/branding/logo?t=" + Date.now();
  sel.logoPreview.src = bust;
  document.getElementById("brandLogo").src = bust;
  try { sel.logoReset.hidden = !(await api.hasLogo()); } catch (e) { sel.logoReset.hidden = true; }
}

sel.logoInput.addEventListener("change", async () => {
  const file = sel.logoInput.files && sel.logoInput.files[0];
  sel.logoInput.value = "";
  if (!file) return;
  if (file.size > 1024 * 1024) { showToast(L("settings.logoTooBig"), true); return; }
  try {
    await api.setLogo(await readBase64(file));
    await refreshLogo();
    showToast(L("settings.logoSaved"), false);
  } catch (e) { showToast(e.message, true); }
});
sel.logoReset.addEventListener("click", async () => {
  try { await api.resetLogo(); await refreshLogo(); showToast(L("settings.logoResetDone"), false); }
  catch (e) { showToast(e.message, true); }
});

/** The select lists the company's skills; an empty value is the default standard (去 AI 味写作规范). */
function fillDocStyleSkills(current) {
  const select = sel.docStyleSkill;
  select.innerHTML = "";
  const def = document.createElement("option");
  def.value = "";
  def.textContent = "去 AI 味写作规范";
  select.appendChild(def);
  fetch("/api/v1/skills").then(r => r.json()).then(res => {
    ((res && res.data) || []).filter(s => s.space === "company" && s.name !== "去 AI 味写作规范").forEach(s => {
      const o = document.createElement("option");
      o.value = s.id;
      o.textContent = s.name;
      select.appendChild(o);
    });
    select.value = current;
  }).catch(() => { select.value = ""; });
}

// A "?" inside a label must only explain, not tick the checkbox or focus the field it labels.
document.querySelectorAll('[data-pane="settings"] .tip').forEach(t => t.addEventListener("click", e => e.preventDefault()));


// ---------- each plugin's settings (System settings → Tasks) ----------
// Drawn from what the plugins declare: one card per plugin, a field per setting, saved with the rest of the form.
Object.assign(api, {
  pluginSettings: () => fetch("/api/v1/admin/plugins/settings").then(kbJson),
  savePluginSettings: (kind, values) => fetch("/api/v1/admin/plugins/" + encodeURIComponent(kind) + "/settings", {
    method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify(values),
  }).then(kbJson),
});

/** A plugin writes its settings in one language; the page's dictionary overrides it where it has an entry. */
function pluginText(key, fallback) {
  const t = L(key);
  return t === key ? fallback : t;
}

async function loadPluginSettings() {
  const box = document.getElementById("sfPlugins");
  let list = [];
  try { list = (await api.pluginSettings()) || []; } catch (e) { list = []; }
  box.replaceChildren(...list.map(p => {
    const card = document.createElement("section");
    card.className = "settings-card";
    const title = document.createElement("h3");
    title.className = "settings-card__title";
    title.textContent = pluginText("plugin.label." + p.kind, p.label);
    const row = document.createElement("div");
    row.className = "field-row";
    p.settings.forEach(s => row.appendChild(pluginSettingField(p.kind, s)));
    card.append(title, row);
    return card;
  }));
}

function pluginSettingField(kind, s) {
  const label = document.createElement("label");
  label.className = "field";
  const name = document.createElement("span");
  name.className = "field__label";
  const text = document.createElement("span");
  text.textContent = pluginText("plugin." + kind + "." + s.key, s.label);
  name.appendChild(text);
  if (s.help) {
    const tip = document.createElement("span");
    tip.className = "tip";
    tip.tabIndex = 0;
    tip.setAttribute("role", "button");
    tip.setAttribute("aria-label", "?");
    tip.textContent = "?";
    const bubble = document.createElement("span");
    bubble.className = "tip__bubble";
    bubble.setAttribute("role", "tooltip");
    bubble.textContent = pluginText("plugin." + kind + "." + s.key + ".help", s.help);
    tip.appendChild(bubble);
    name.appendChild(tip);
  }
  let input;
  if (s.type === "paths" || s.type === "text") {
    input = document.createElement("textarea");
    input.rows = 3;
    input.spellcheck = false;
  } else if (s.type === "boolean") {
    input = document.createElement("input");
    input.type = "checkbox";
    input.checked = s.value === "true";
  } else {
    input = document.createElement("input");
    input.type = "number";
    if (s.min != null) input.min = s.min;
    if (s.max != null) input.max = s.max;
    input.step = s.type === "integer" ? "1" : "any";
  }
  if (s.type !== "boolean") input.value = s.value ?? "";
  input.id = "sfPlugin-" + kind + "-" + s.key;
  input.dataset.plugin = kind;
  input.dataset.key = s.key;
  label.append(name, input);
  return label;
}

async function savePluginSettings() {
  const byKind = {};
  document.querySelectorAll("#sfPlugins [data-plugin]").forEach(i => {
    (byKind[i.dataset.plugin] = byKind[i.dataset.plugin] || {})[i.dataset.key] = i.type === "checkbox" ? String(i.checked) : i.value;
  });
  for (const [kind, values] of Object.entries(byKind)) {
    await api.savePluginSettings(kind, values);
  }
}

// Office suite card: saved on change (it is the Connections integration plus the organisation's sync mode).
async function suiteCall(path, options) {
  const res = await fetch("/api/v1/org" + path, options).then(r => r.json().catch(() => null));
  if (!res || res.code !== "ok") throw new Error((res && res.message) || L("org.failed"));
  return res.data;
}

async function loadOrgSuite() {
  try {
    const [suite, org] = await Promise.all([suiteCall("/suite"), suiteCall("")]);
    renderOrgSuite(suite, org);
  } catch (e) { /* not an administrator: the card stays as it is */ }
}

// Company owner card: who it is, and — for the owner — transferring it (only they see the controls).
async function loadOwnerCard() {
  const name = document.getElementById("sfOwnerName");
  const box = document.getElementById("sfOwnerTransfer");
  const select = document.getElementById("sfOwnerSelect");
  try {
    const [owner, members] = await Promise.all([suiteCall("/owner"), suiteCall("/members")]);
    const o = owner || {};
    name.textContent = o.userId ? L("settings.ownerIs", { name: o.name || "—" }) : L("settings.ownerNone");
    box.hidden = !o.mine;
    const list = (members || []).filter(m => m.userId !== o.userId && m.enabled && !m.leftAt);
    select.replaceChildren(...list.map(m => new Option(m.displayName || m.username, m.userId)));
  } catch (e) {
    name.textContent = L("settings.ownerNone");
    box.hidden = true;
  }
}

async function transferOwner() {
  const select = document.getElementById("sfOwnerSelect");
  const id = select.value;
  if (!id) return;
  const name = select.options[select.selectedIndex].textContent;
  if (!window.confirm(L("settings.ownerConfirm1", { name }))) return;
  if (!window.confirm(L("settings.ownerConfirm2", { name }))) return;
  try {
    await suiteCall("/owner", {
      method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ userId: id }),
    });
    showToast(L("settings.ownerDone"), false);
    await loadOwnerCard();
  } catch (e) {
    showToast(e.message, true);
  }
}
document.getElementById("sfOwnerTransferBtn").addEventListener("click", transferOwner);

// Company status card: state and limits, read-only (the platform system owns them).
async function loadCompanyStatus() {
  const list = document.getElementById("sfStatusList");
  try {
    const res = await fetch("/api/v1/settings/company-status").then(r => r.json());
    const s = res && res.data;
    if (!s) return;
    const pair = (used, max) => used + " / " + (max > 0 ? max : L("settings.statusUnlimited"));
    const rows = [
      [L("settings.statusState"), s.enabled ? L("settings.statusActive") : L("settings.statusDisabled")],
      [L("settings.statusUsers"), pair(s.users, s.maxUsers)],
      [L("settings.statusTasks"), pair(s.runningTasks, s.maxRunningTasks)],
      [L("settings.statusTokens"), pair(s.tokensThisMonth, s.monthlyTokens)],
    ];
    list.replaceChildren(...rows.flatMap(([k, v]) => {
      const dt = document.createElement("dt");
      dt.textContent = k;
      const dd = document.createElement("dd");
      dd.textContent = v;
      return [dt, dd];
    }));
  } catch (e) { /* not an administrator: the card stays empty */ }
}

function renderOrgSuite(suite, org) {
  document.getElementById("sfSuite").value = suite.provider || "";
  document.getElementById("sfSuiteAutoField").hidden = !suite.provider;
  document.getElementById("sfSuiteAuto").checked = !!suite.autoSync;
  const status = document.getElementById("sfSuiteStatus");
  status.textContent = !suite.provider ? "" : !org || !org.lastSyncAt ? L("org.neverSynced")
    : org.lastSyncStatus === "failed" ? L("suite.failed", { time: new Date(org.lastSyncAt).toLocaleString(), error: org.lastSyncError || "" })
    : L("org.lastSync", { time: new Date(org.lastSyncAt).toLocaleString(), added: org.lastSyncAdded || 0, updated: org.lastSyncUpdated || 0 });
}

async function saveOrgSuite() {
  const body = { provider: document.getElementById("sfSuite").value, autoSync: document.getElementById("sfSuiteAuto").checked };
  try {
    const suite = await suiteCall("/suite", { method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body) });
    renderOrgSuite(suite, await suiteCall(""));
    showToast(L("org.saved"), false);
  } catch (e) {
    showToast(e.message, true);
    loadOrgSuite();
  }
}
document.getElementById("sfSuite").addEventListener("change", saveOrgSuite);
document.getElementById("sfSuiteAuto").addEventListener("change", saveOrgSuite);

// ---------- company memory (admin) ----------
// What every agent of the company is told at the start of each new conversation. Administrators curate it here;
// every member's agents read it (and it shows up in their memory_search).
const cmemEl = {
  meta: document.getElementById("cmemMeta"),
  view: document.getElementById("cmemFacts"),
  form: document.getElementById("cmemForm"),
  category: document.getElementById("cmemCategory"),
  text: document.getElementById("cmemText"),
  add: document.getElementById("cmemAdd"),
  cancel: document.getElementById("cmemCancel"),
};
let cmemState = null;
let cmemEditing = null;
let cmemInsights = [];

async function cmemLoad() {
  let state;
  try { state = await api.companyMemory(); } catch (e) { showToast(e.message, true); return; }
  cmemState = state;
  try { cmemInsights = (await api.companyInsights()) || []; } catch (e) { cmemInsights = []; }
  cmemRender();
  cmemRenderInsights();
}

/** Facts several agents or projects learned on their own, each adoptable into company memory in one click. */
function cmemRenderInsights() {
  const box = document.getElementById("cmemInsights");
  const list = document.getElementById("cmemInsightList");
  if (!box || !list) return;
  box.hidden = !cmemInsights.length;
  list.innerHTML = "";
  cmemInsights.forEach(i => {
    const li = document.createElement("li");
    li.className = "mem-fact";
    const text = document.createElement("p");
    text.className = "mem-fact__text";
    text.textContent = i.text;
    const meta = document.createElement("span");
    meta.className = "mem-fact__meta";
    const names = (i.sources || []).map(s => s.name || s.id);
    meta.textContent = [i.category, L("cmem.insightsSeen", { list: names.join("、") })]
            .filter(Boolean).join(" · ");
    const actions = document.createElement("span");
    actions.className = "mem-fact__actions";
    const adopt = document.createElement("button");
    adopt.type = "button";
    adopt.className = "btn btn--sm";
    adopt.textContent = L("cmem.promote");
    adopt.addEventListener("click", () => cmemPromote(i));
    actions.appendChild(adopt);
    li.append(text, meta, actions);
    list.appendChild(li);
  });
}

async function cmemPromote(insight) {
  let state;
  try { state = await api.promoteCompanyInsight(insight.text); } catch (e) { showToast(e.message, true); return; }
  cmemState = state;
  try { cmemInsights = (await api.companyInsights()) || []; } catch (e) { cmemInsights = []; }
  showToast(L("cmem.promoted"), false);
  cmemRender();
  cmemRenderInsights();
}

function cmemRender() {
  const s = cmemState || { facts: [] };
  const facts = s.facts || [];
  cmemEl.meta.textContent = [s.updatedAt ? L("cmem.updated", { time: formatDateTime(s.updatedAt) }) : "",
    facts.length ? L("cmem.count", { n: facts.length }) : ""].filter(Boolean).join(" · ");
  cmemEl.add.hidden = !cmemEl.form.hidden;
  cmemEl.view.innerHTML = "";
  if (!facts.length) {
    const p = document.createElement("p");
    p.className = "kb-empty";
    p.textContent = L("cmem.empty");
    cmemEl.view.appendChild(p);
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
    list.forEach(f => {
      const li = document.createElement("li");
      li.className = "mem-fact";
      const text = document.createElement("p");
      text.className = "mem-fact__text";
      text.textContent = f.text;
      const meta = document.createElement("span");
      meta.className = "mem-fact__meta";
      meta.textContent = [f.useCount ? L("mem.used", { n: f.useCount }) : "",
        f.updatedAt ? formatDateTime(f.updatedAt) : ""].filter(Boolean).join(" · ");
      const actions = document.createElement("span");
      actions.className = "mem-fact__actions";
      const edit = document.createElement("button");
      edit.type = "button";
      edit.className = "btn link-btn btn--sm";
      edit.textContent = L("common.edit");
      edit.addEventListener("click", () => cmemForm(f));
      const del = document.createElement("button");
      del.type = "button";
      del.className = "btn link-btn link-btn--danger btn--sm";
      del.textContent = L("common.delete");
      del.addEventListener("click", () => cmemDelete(f));
      actions.append(edit, del);
      li.append(text, meta, actions);
      ul.appendChild(li);
    });
    box.appendChild(ul);
    cmemEl.view.appendChild(box);
  });
}

function cmemForm(fact) {
  cmemEditing = fact || null;
  cmemEl.category.value = fact ? fact.category : "";
  cmemEl.text.value = fact ? fact.text : "";
  cmemEl.form.hidden = false;
  cmemEl.add.hidden = true;
  cmemEl.text.focus();
}

async function cmemSave() {
  const body = { category: cmemEl.category.value.trim(), text: cmemEl.text.value.trim() };
  let state;
  try {
    state = cmemEditing
      ? await api.updateCompanyMemoryFact(cmemEditing.id, body)
      : await api.addCompanyMemoryFact(body);
  } catch (e) { showToast(e.message, true); return; }
  cmemState = state;
  cmemEditing = null;
  cmemEl.form.hidden = true;
  showToast(L("cmem.saved"), false);
  cmemRender();
}

async function cmemDelete(fact) {
  if (!window.confirm(L("cmem.deleteConfirm", { text: fact.text }))) return;
  let state;
  try { state = await api.deleteCompanyMemoryFact(fact.id); } catch (e) { showToast(e.message, true); return; }
  cmemState = state;
  showToast(L("cmem.deleted"), false);
  cmemRender();
}

cmemEl.add.addEventListener("click", () => cmemForm(null));
cmemEl.cancel.addEventListener("click", () => { cmemEditing = null; cmemEl.form.hidden = true; cmemRender(); });
cmemEl.form.addEventListener("submit", e => { e.preventDefault(); cmemSave(); });
