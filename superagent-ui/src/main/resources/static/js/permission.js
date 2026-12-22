// SuperAgent UI — System Settings → Permissions: the company's permission source, built-in rules and the simulator
// (docs/superagent-permission.html). Admins only. Classic script sharing one global scope with the others.
"use strict";

Object.assign(api, {
  permProvider: () => fetch("/api/v1/admin/permission/provider").then(kbJson),
  permSaveProvider: body => fetch("/api/v1/admin/permission/provider", {
    method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body),
  }).then(kbJson),
  permTypes: () => fetch("/api/v1/admin/permission/resource-types").then(kbJson),
  permRules: () => fetch("/api/v1/admin/permission/rules").then(kbJson),
  permCreateRule: body => kbPost("/api/v1/admin/permission/rules", body),
  permUpdateRule: (id, body) => fetch("/api/v1/admin/permission/rules/" + encodeURIComponent(id), {
    method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body),
  }).then(kbJson),
  permDeleteRule: id => fetch("/api/v1/admin/permission/rules/" + encodeURIComponent(id), { method: "DELETE" })
    .then(kbJson),
  permCheck: body => kbPost("/api/v1/admin/permission/check", body),
  permTestProvider: () => kbPost("/api/v1/admin/permission/provider/test", {}),
  permExportRules: () => fetch("/api/v1/admin/permission/policy/export").then(kbJson),
  permImportRules: body => kbPost("/api/v1/admin/permission/policy/import", body),
  permGroupSources: () => fetch("/api/v1/admin/permission/group-sources").then(kbJson),
  permSaveGroupSource: (id, body) => fetch("/api/v1/admin/permission/group-sources/" + encodeURIComponent(id), {
    method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body),
  }).then(kbJson),
  permDeleteGroupSource: id => fetch("/api/v1/admin/permission/group-sources/" + encodeURIComponent(id),
    { method: "DELETE" }).then(kbJson),
  permSyncGroupSource: id => kbPost("/api/v1/admin/permission/group-sources/" + encodeURIComponent(id) + "/sync", {}),
  permGroups: () => fetch("/api/v1/admin/permission/groups").then(kbJson),
});

const permEl = {
  status: document.getElementById("permStatus"),
  typeFilter: document.getElementById("permTypeFilter"),
  addRule: document.getElementById("permAddRule"),
  exportRules: document.getElementById("permExportRules"),
  importRules: document.getElementById("permImportRules"),
  importInput: document.getElementById("permImportInput"),
  rows: document.getElementById("permRuleRows"),
  empty: document.getElementById("permRulesEmpty"),
  checkUser: document.getElementById("permCheckUser"),
  checkType: document.getElementById("permCheckType"),
  checkAction: document.getElementById("permCheckAction"),
  checkResource: document.getElementById("permCheckResource"),
  checkAttrs: document.getElementById("permCheckAttrs"),
  checkBtn: document.getElementById("permCheckBtn"),
  checkResult: document.getElementById("permCheckResult"),
  ids: document.getElementById("permIds"),
  sourceSave: document.getElementById("permSourceSave"),
  sourceTest: document.getElementById("permSourceTest"),
  testResult: document.getElementById("permTestResult"),
  externalFields: document.getElementById("permExternalFields"),
  preset: document.getElementById("permPreset"),
  endpoint: document.getElementById("permEndpoint"),
  authType: document.getElementById("permAuthType"),
  secret: document.getElementById("permSecret"),
  secretHint: document.getElementById("permSecretHint"),
  oauthFields: document.getElementById("permOAuthFields"),
  oauthHint: document.getElementById("permOAuthHint"),
  tokenUrl: document.getElementById("permTokenUrl"),
  clientId: document.getElementById("permClientId"),
  scope: document.getElementById("permScope"),
  timeout: document.getElementById("permTimeout"),
  cacheTtl: document.getElementById("permCacheTtl"),
  allowPrivate: document.getElementById("permAllowPrivate"),
  localDeny: document.getElementById("permLocalDeny"),
  externalStatus: document.getElementById("permExternalStatus"),
  modal: document.getElementById("permRuleModal"),
  form: document.getElementById("permRuleForm"),
  title: document.getElementById("permRuleTitle"),
  effect: document.getElementById("permRuleEffect"),
  subjectType: document.getElementById("permRuleSubjectType"),
  subjectField: document.getElementById("permRuleSubjectField"),
  subjectSelect: document.getElementById("permRuleSubjectSelect"),
  subjectText: document.getElementById("permRuleSubjectText"),
  type: document.getElementById("permRuleType"),
  action: document.getElementById("permRuleAction"),
  resource: document.getElementById("permRuleResource"),
  condition: document.getElementById("permRuleCondition"),
  error: document.getElementById("permRuleError"),
  gsRows: document.getElementById("permGroupSourceRows"),
  gsEmpty: document.getElementById("permGroupSourcesEmpty"),
  groupsRows: document.getElementById("permGroupRows"),
  groupsEmpty: document.getElementById("permGroupsEmpty"),
  addGroupSource: document.getElementById("permAddGroupSource"),
  gsModal: document.getElementById("permGroupSourceModal"),
  gsForm: document.getElementById("permGroupSourceForm"),
  gsTitle: document.getElementById("permGroupSourceTitle"),
  gsId: document.getElementById("permGsId"),
  gsKind: document.getElementById("permGsKind"),
  gsEndpoint: document.getElementById("permGsEndpoint"),
  gsSecret: document.getElementById("permGsSecret"),
  gsSecretHint: document.getElementById("permGsSecretHint"),
  gsMinutes: document.getElementById("permGsMinutes"),
  gsConfig: document.getElementById("permGsConfig"),
  gsEnabled: document.getElementById("permGsEnabled"),
  gsError: document.getElementById("permGroupSourceError"),
};

let permState = { types: [], rules: [], provider: null, people: [], depts: [], groupSources: [], groups: [] };
let permEditing = null; // null: new rule; else the rule being edited
let permGsEditing = null; // null: new directory source; else the one being edited

if (typeof bindPageTabs === "function") bindPageTabs("permTabs", "data-perm-tab", "data-perm-panel", "permission");

async function loadPermissionPage() {
  if (!permEl.rows) return;
  permEl.status.textContent = "";
  try {
    const [types, rules, provider, gsources, grps] = await Promise.all([api.permTypes(), api.permRules(),
      api.permProvider(), api.permGroupSources(), api.permGroups()]);
    permState.types = types || [];
    permState.rules = rules || [];
    permState.provider = provider;
    permState.groupSources = gsources || [];
    permState.groups = grps || [];
  } catch (e) {
    permEl.status.textContent = e.message || "";
    return;
  }
  await permLoadDirectory();
  permRenderStatus();
  permFillTypes();
  permRenderRules();
  permRenderSource();
  permRenderGroupSources();
  permRenderGroups();
}

async function permLoadDirectory() {
  try {
    const [users, depts] = await Promise.all([
      fetch("/api/v1/directory/users").then(kbJson),
      fetch("/api/v1/directory/departments").then(kbJson),
    ]);
    permState.people = users || [];
    const flat = [];
    const walk = (nodes, depth) => (nodes || []).forEach(n => {
      flat.push({ id: n.id, name: "\u00a0".repeat(depth * 2) + n.name });
      walk(n.children, depth + 1);
    });
    walk(depts || [], 0);
    permState.depts = flat;
  } catch (e) { /* pickers fall back to typing an id */ }
}

function permExternal() {
  return permState.provider && permState.provider.mode === "EXTERNAL";
}

function permRenderStatus() {
  permEl.status.textContent = L(permExternal() ? "perm.statusExternal" : "perm.statusBuiltin");
  [permEl.addRule, permEl.exportRules, permEl.importRules].forEach(b => { if (b) b.hidden = permExternal(); });
}

permEl.exportRules?.addEventListener("click", async () => {
  try {
    const pack = await api.permExportRules();
    const blob = new Blob([JSON.stringify(pack, null, 2)], { type: "application/json" });
    const a = document.createElement("a");
    a.href = URL.createObjectURL(blob);
    a.download = "permission-rules.json";
    document.body.appendChild(a);
    a.click();
    a.remove();
    setTimeout(() => URL.revokeObjectURL(a.href), 0);
  } catch (e) {
    showToast(e.message, true);
  }
});

permEl.importRules?.addEventListener("click", () => permEl.importInput?.click());

function permRenderGroupSources() {
  permEl.gsRows.replaceChildren(...permState.groupSources.map(s => {
    const tr = document.createElement("tr");
    const cell = text => { const td = document.createElement("td"); td.textContent = text; return td; };
    const last = document.createElement("td");
    if (s.lastSyncAt) {
      const st = s.lastStatus === "ok" ? L("perm.gsStatusOk") : L("perm.gsStatusError");
      last.textContent = new Date(s.lastSyncAt).toLocaleString() + " · " + st
        + (s.lastError ? " · " + s.lastError : "");
    } else {
      last.textContent = "—";
    }
    const actions = document.createElement("td");
    actions.className = "ctable__actions-col";
    const wrap = document.createElement("div");
    wrap.className = "cell-actions";
    wrap.append(linkBtn(L("perm.gsSyncNow"), () => permSyncGroupSource(s), "link-btn--muted"),
      linkBtn(L("common.edit"), () => permOpenGroupSource(s), "link-btn--muted"),
      linkBtn(L("common.delete"), () => permDeleteGroupSource(s), "link-btn--danger"));
    actions.appendChild(wrap);
    tr.append(cell(s.id), cell(s.kind), cell(s.endpoint), last, cell(String(s.syncMinutes)), actions);
    return tr;
  }));
  permEl.gsEmpty.hidden = permState.groupSources.length > 0;
}

function permRenderGroups() {
  permEl.groupsRows.replaceChildren(...permState.groups.map(g => {
    const tr = document.createElement("tr");
    const cell = text => { const td = document.createElement("td"); td.textContent = text; return td; };
    tr.append(cell(g.name), cell(g.source), cell(String(g.members)),
      cell(g.syncedAt ? new Date(g.syncedAt).toLocaleString() : "—"));
    return tr;
  }));
  permEl.groupsEmpty.hidden = permState.groups.length > 0;
}

async function permReloadGroups() {
  const [sources, groups] = await Promise.all([api.permGroupSources(), api.permGroups()]);
  permState.groupSources = sources || [];
  permState.groups = groups || [];
  permRenderGroupSources();
  permRenderGroups();
}

function permOpenGroupSource(src) {
  permGsEditing = src || null;
  permEl.gsTitle.textContent = L(src ? "perm.gsEditTitle" : "perm.addGroupSource");
  permEl.gsError.hidden = true;
  permEl.gsId.value = src ? src.id : "";
  permEl.gsId.disabled = !!src;
  permEl.gsKind.value = src ? src.kind : "SCIM";
  permEl.gsEndpoint.value = src ? src.endpoint : "";
  permEl.gsSecret.value = "";
  permEl.gsSecretHint.textContent = src ? L(src.secretSet ? "perm.gsSecretSet" : "perm.gsSecretNotSet") : "";
  permEl.gsMinutes.value = src ? src.syncMinutes : 60;
  permEl.gsConfig.value = src && src.configJson ? src.configJson : "";
  permEl.gsEnabled.checked = src ? !!src.enabled : true;
  permEl.gsEnabled.dispatchEvent(new Event("change"));
  permEl.gsModal.hidden = false;
}

function permCloseGroupSource() {
  permEl.gsModal.hidden = true;
  permGsEditing = null;
}

permEl.addGroupSource?.addEventListener("click", () => permOpenGroupSource(null));
permEl.gsModal?.querySelectorAll("[data-close]").forEach(x => x.addEventListener("click", permCloseGroupSource));

permEl.gsForm?.addEventListener("submit", async e => {
  e.preventDefault();
  const id = permGsEditing ? permGsEditing.id : permEl.gsId.value.trim();
  const body = {
    kind: permEl.gsKind.value,
    enabled: permEl.gsEnabled.checked,
    endpoint: permEl.gsEndpoint.value.trim(),
    configJson: permEl.gsConfig.value.trim() || null,
    secret: permEl.gsSecret.value,
    syncMinutes: Number(permEl.gsMinutes.value),
  };
  try {
    await api.permSaveGroupSource(id, body);
    permCloseGroupSource();
    await permReloadGroups();
    showToast(L("settings.saved"));
  } catch (err) {
    permEl.gsError.textContent = err.message;
    permEl.gsError.hidden = false;
  }
});

async function permSyncGroupSource(s) {
  try {
    const r = await api.permSyncGroupSource(s.id);
    await permReloadGroups();
    showToast(L("perm.gsSynced", { groups: r.groups, members: r.members }));
  } catch (e) {
    await permReloadGroups().catch(() => {});
    showToast(e.message, true);
  }
}

async function permDeleteGroupSource(s) {
  if (!(await uiConfirm({
    title: L("perm.gsDeleteTitle"), label: L("perm.gs.id"), name: s.id,
    note: L("perm.gsDeleteNote"), confirmText: L("common.delete"),
  }))) return;
  try {
    await api.permDeleteGroupSource(s.id);
    await permReloadGroups();
  } catch (e) {
    showToast(e.message, true);
  }
}

permEl.importInput?.addEventListener("change", async () => {
  const file = permEl.importInput.files && permEl.importInput.files[0];
  permEl.importInput.value = "";
  if (!file) return;
  try {
    let pack;
    try {
      pack = JSON.parse(await file.text());
    } catch (e) {
      showToast(L("perm.importBadFile", { error: e.message }), true);
      return;
    }
    if (!(await uiConfirm({
      tone: "warn", title: L("perm.importTitle"), note: L("perm.importNote"), confirmText: L("perm.importRules"),
    }))) return;
    const r = await api.permImportRules(pack);
    permState.rules = (await api.permRules()) || [];
    permRenderRules();
    showToast(L("perm.importDone", { imported: r.imported, skipped: r.skipped }));
  } catch (e) {
    showToast(e.message, true);
  }
});

function permFillTypes() {
  const fill = (select, withAll) => {
    const keep = select.value;
    select.replaceChildren();
    if (withAll) select.appendChild(new Option(L("perm.allTypes"), ""));
    permState.types.forEach(t => select.appendChild(new Option(permTypeLabel(t.type), t.type)));
    if ([...select.options].some(o => o.value === keep)) select.value = keep;
  };
  fill(permEl.typeFilter, true);
  fill(permEl.type, false);
  fill(permEl.checkType, false);
  permFillActions(permEl.type, permEl.action, true);
  permFillActions(permEl.checkType, permEl.checkAction, false);
  permEl.checkUser.replaceChildren(...permState.people.map(p => new Option(p.displayName || p.username, p.id)));
}

function permTypeLabel(type) {
  const key = "perm.type." + type;
  const label = L(key);
  return label === key ? type : label;
}

function permFillActions(typeSelect, actionSelect, withAny) {
  const t = permState.types.find(x => x.type === typeSelect.value);
  actionSelect.replaceChildren();
  if (withAny) actionSelect.appendChild(new Option(L("perm.anyAction"), "*"));
  ((t && t.actions) || []).forEach(a => actionSelect.appendChild(new Option(permActionLabel(a), a)));
  // The type's known resources (admin areas, say) are offered as suggestions; anything else can still be typed.
  const list = document.getElementById(typeSelect === permEl.type ? "permRuleResources" : "permCheckResources");
  if (list) list.replaceChildren(...((t && t.resources) || []).map(r => new Option(permResourceLabel(t.type, r), r)));
}

function permActionLabel(action) {
  const key = "perm.action." + action;
  const label = L(key);
  return label === key ? action : label;
}

function permResourceLabel(type, id) {
  const key = "perm.res." + type + "." + id;
  const label = L(key);
  return label === key ? id : label;
}

permEl.type?.addEventListener("change", () => permFillActions(permEl.type, permEl.action, true));
permEl.checkType?.addEventListener("change", () => permFillActions(permEl.checkType, permEl.checkAction, false));
permEl.typeFilter?.addEventListener("change", permRenderRules);

function permSubjectLabel(r) {
  const kind = L("perm.subj." + r.subjectType);
  if (r.subjectType === "ALL") return kind;
  return kind + "：" + (r.subjectName || r.subjectId);
}

function permRenderRules() {
  const filter = permEl.typeFilter.value;
  const shown = permState.rules.filter(r => !filter || r.resourceType === filter);
  permEl.rows.replaceChildren(...shown.map(r => {
    const tr = document.createElement("tr");
    const cell = text => { const td = document.createElement("td"); td.textContent = text; return td; };
    const effect = document.createElement("td");
    const badge = document.createElement("span");
    badge.className = "status-badge " + (r.effect === "deny" ? "is-model-unready" : "is-model-ok");
    badge.textContent = L(r.effect === "deny" ? "perm.deny" : "perm.allow");
    effect.appendChild(badge);
    const actions = document.createElement("td");
    actions.className = "ctable__actions-col";
    const wrap = document.createElement("div");
    wrap.className = "cell-actions";
    if (!permExternal()) {
      wrap.append(linkBtn(L("common.edit"), () => permOpenRule(r), "link-btn--muted"),
        linkBtn(L("common.delete"), () => permDeleteRule(r), "link-btn--danger"));
    }
    actions.appendChild(wrap);
    const resourceText = (r.resourceId === "*" ? "*" : permResourceLabel(r.resourceType, r.resourceId))
      + (r.condition ? " · " + r.condition : "");
    tr.append(effect, cell(permSubjectLabel(r)), cell(permTypeLabel(r.resourceType)),
      cell(resourceText),
      cell(r.action === "*" ? L("perm.anyAction") : permActionLabel(r.action)),
      cell(r.updatedAt ? new Date(r.updatedAt).toLocaleString() : "—"), actions);
    return tr;
  }));
  permEl.empty.hidden = shown.length > 0;
}

function permFillSubjectPicker() {
  const type = permEl.subjectType.value;
  const options = type === "USER" ? permState.people.map(p => ({ id: p.id, name: p.displayName || p.username }))
    : type === "DEPARTMENT" ? permState.depts
    : type === "ROLE" ? [{ id: "ADMIN", name: L("perm.roleAdmin") }, { id: "USER", name: L("perm.roleUser") },
      { id: "OWNER", name: L("perm.roleOwner") }]
    : null;
  permEl.subjectField.hidden = type === "ALL";
  permEl.subjectSelect.hidden = !options;
  permEl.subjectText.hidden = !!options;
  if (options) permEl.subjectSelect.replaceChildren(...options.map(o => new Option(o.name, o.id)));
}

permEl.subjectType?.addEventListener("change", permFillSubjectPicker);

function permOpenRule(rule) {
  permEditing = rule || null;
  permEl.title.textContent = L(rule ? "perm.editRule" : "perm.addRule");
  permEl.error.hidden = true;
  permEl.effect.value = rule ? rule.effect : "allow";
  permEl.subjectType.value = rule ? rule.subjectType : "ALL";
  permFillSubjectPicker();
  if (rule && rule.subjectType !== "ALL") {
    if (!permEl.subjectSelect.hidden) {
      if (![...permEl.subjectSelect.options].some(o => o.value === rule.subjectId)) {
        permEl.subjectSelect.appendChild(new Option(rule.subjectName || rule.subjectId, rule.subjectId));
      }
      permEl.subjectSelect.value = rule.subjectId;
    } else {
      permEl.subjectText.value = rule.subjectId;
    }
  } else {
    permEl.subjectText.value = "";
  }
  permEl.type.value = rule ? rule.resourceType : (permEl.typeFilter.value || (permState.types[0] || {}).type || "");
  permFillActions(permEl.type, permEl.action, true);
  permEl.action.value = rule ? rule.action : "*";
  permEl.resource.value = rule ? rule.resourceId : "*";
  permEl.condition.value = rule && rule.condition ? rule.condition : "";
  permEl.modal.hidden = false;
}

function permCloseRule() {
  permEl.modal.hidden = true;
  permEditing = null;
}

permEl.addRule?.addEventListener("click", () => permOpenRule(null));
permEl.modal?.querySelectorAll("[data-close]").forEach(x => x.addEventListener("click", permCloseRule));

permEl.form?.addEventListener("submit", async e => {
  e.preventDefault();
  const type = permEl.subjectType.value;
  const body = {
    effect: permEl.effect.value,
    subjectType: type,
    subjectId: type === "ALL" ? "" : (permEl.subjectSelect.hidden ? permEl.subjectText.value.trim() : permEl.subjectSelect.value),
    resourceType: permEl.type.value,
    action: permEl.action.value,
    resourceId: permEl.resource.value.trim() || "*",
    condition: permEl.condition.value.trim() || null,
  };
  try {
    if (permEditing) await api.permUpdateRule(permEditing.id, body);
    else await api.permCreateRule(body);
    permCloseRule();
    permState.rules = (await api.permRules()) || [];
    permRenderRules();
    showToast(L("settings.saved"));
  } catch (err) {
    permEl.error.textContent = err.message;
    permEl.error.hidden = false;
  }
});

async function permDeleteRule(rule) {
  if (!(await uiConfirm({
    title: L("perm.deleteTitle"), label: L("perm.ruleLabel"), name: permSubjectLabel(rule) + " · " + rule.resourceId,
    note: L("perm.deleteNote"), confirmText: L("common.delete"),
  }))) return;
  try {
    await api.permDeleteRule(rule.id);
    permState.rules = (await api.permRules()) || [];
    permRenderRules();
  } catch (e) {
    showToast(e.message, true);
  }
}

function permParseAttrs(text) {
  const out = {};
  (text || "").split(",").map(s => s.trim()).filter(Boolean).forEach(pair => {
    const i = pair.indexOf("=");
    if (i > 0) out[pair.slice(0, i).trim()] = pair.slice(i + 1).trim();
  });
  return out;
}

permEl.checkBtn?.addEventListener("click", async () => {
  permEl.checkResult.hidden = true;
  try {
    const r = await api.permCheck({
      userId: permEl.checkUser.value,
      resourceType: permEl.checkType.value,
      action: permEl.checkAction.value,
      resourceId: permEl.checkResource.value.trim(),
      attributes: permParseAttrs(permEl.checkAttrs.value),
    });
    const box = permEl.checkResult;
    box.replaceChildren();
    const head = document.createElement("div");
    head.className = "perm-result__head " + (r.allowed ? "is-allow" : "is-deny");
    head.textContent = L(r.allowed ? "perm.resultAllow" : "perm.resultDeny") + " · " + (r.reason || "");
    const facts = document.createElement("dl");
    facts.className = "perm-result__facts";
    const add = (k, v) => {
      const dt = document.createElement("dt"); dt.textContent = k;
      const dd = document.createElement("dd"); dd.textContent = v || "—";
      facts.append(dt, dd);
    };
    add(L("perm.resultSource"), L("perm.source." + r.source));
    add(L("perm.resultRoles"), (r.subject.roles || []).join(", "));
    add(L("perm.resultDepts"), (r.subject.departments || []).map(id => {
      const d = permState.depts.find(x => x.id === id);
      return d ? d.name.trim() : id;
    }).join(", "));
    add(L("perm.resultGroups"), (r.subject.groups || []).join(", "));
    add(L("perm.resultIds"), (r.subject.externalIdKeys || []).join(", "));
    box.append(head, facts);
    box.hidden = false;
  } catch (e) {
    showToast(e.message, true);
  }
});

function permChosenMode() {
  return (document.querySelector('input[name="permMode"]:checked') || {}).value || "BUILTIN";
}

function permSyncAuth() {
  const oauth = permEl.authType.value === "OAUTH2";
  permEl.oauthFields.hidden = !oauth;
  permEl.oauthHint.hidden = !oauth;
}

permEl.authType?.addEventListener("change", permSyncAuth);

function permSyncMode() {
  const external = permChosenMode() === "EXTERNAL";
  permEl.externalFields.hidden = !external;
  permEl.sourceTest.hidden = !(permState.provider && permState.provider.mode === "EXTERNAL");
}

document.querySelectorAll('input[name="permMode"]').forEach(i => i.addEventListener("change", permSyncMode));

function permRenderSource() {
  const p = permState.provider || {};
  document.querySelectorAll('input[name="permMode"]').forEach(i => { i.checked = i.value === (p.mode || "BUILTIN"); });
  permEl.preset.value = p.preset || "STANDARD";
  permEl.endpoint.value = p.endpoint || "";
  permEl.authType.value = p.authType || "NONE";
  permEl.tokenUrl.value = p.tokenUrl || "";
  permEl.clientId.value = p.clientId || "";
  permEl.scope.value = p.scope || "";
  permSyncAuth();
  permEl.secret.value = "";
  permEl.secretHint.textContent = L(p.secretSet ? "perm.secretSet" : "perm.secretNotSet");
  permEl.timeout.value = p.timeoutMs || 2000;
  permEl.cacheTtl.value = p.cacheTtlMs ?? 30000;
  permEl.allowPrivate.checked = !!p.allowPrivate;
  permEl.allowPrivate.dispatchEvent(new Event("change"));
  permEl.localDeny.checked = !!p.localDeny;
  permEl.localDeny.dispatchEvent(new Event("change"));
  const st = p.status || {};
  permEl.externalStatus.textContent = st.open ? L("perm.statusOpen", { error: st.lastError || "" })
    : st.lastError ? L("perm.statusLastError", { error: st.lastError,
      at: st.lastErrorAt ? new Date(st.lastErrorAt).toLocaleString() : "" }) : "";
  permEl.testResult.hidden = true;
  permSyncMode();
  const chosen = new Set(p.mappedIds || []);
  permEl.ids.replaceChildren(...(p.mappableIds || []).map(id => {
    const label = document.createElement("label");
    label.className = "check-field";
    const box = document.createElement("input");
    box.type = "checkbox";
    box.value = id;
    box.checked = chosen.has(id);
    const span = document.createElement("span");
    span.textContent = L("perm.id." + id);
    label.append(box, span);
    return label;
  }));
}

permEl.sourceSave?.addEventListener("click", async () => {
  const mode = permChosenMode();
  const mappedIds = [...permEl.ids.querySelectorAll("input:checked")].map(i => i.value);
  const body = { mode, mappedIds };
  if (mode === "EXTERNAL") {
    if (!(await uiConfirm({
      tone: "warn", title: L("perm.switchTitle"), note: L("perm.switchNote"), confirmText: L("common.save"),
    }))) return;
    Object.assign(body, {
      preset: permEl.preset.value,
      endpoint: permEl.endpoint.value.trim(),
      authType: permEl.authType.value,
      secret: permEl.secret.value,
      timeoutMs: Number(permEl.timeout.value),
      cacheTtlMs: Number(permEl.cacheTtl.value),
      allowPrivate: permEl.allowPrivate.checked,
      localDeny: permEl.localDeny.checked,
      tokenUrl: permEl.tokenUrl.value.trim() || null,
      clientId: permEl.clientId.value.trim() || null,
      scope: permEl.scope.value.trim() || null,
    });
  }
  try {
    permState.provider = await api.permSaveProvider(body);
    permState.rules = (await api.permRules()) || [];
    permRenderRules();
    permRenderStatus();
    permRenderSource();
    showToast(L("settings.saved"));
  } catch (e) {
    showToast(e.message, true);
  }
});

permEl.sourceTest?.addEventListener("click", async () => {
  permEl.testResult.hidden = true;
  try {
    const r = await api.permTestProvider();
    permEl.testResult.textContent = L(r.allowed ? "perm.testAllow" : "perm.testDeny", { reason: r.reason || "" });
    permEl.testResult.hidden = false;
    permState.provider = await api.permProvider();
    const st = (permState.provider && permState.provider.status) || {};
    permEl.externalStatus.textContent = st.lastError ? L("perm.statusLastError", { error: st.lastError,
      at: st.lastErrorAt ? new Date(st.lastErrorAt).toLocaleString() : "" }) : "";
  } catch (e) {
    showToast(e.message, true);
  }
});
