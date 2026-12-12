"use strict";

// The organisation page (admin): the department tree, who sits where, and direct managers. In manual mode
// everything is editable here; once the directory syncs automatically the page is read-only and the server
// refuses writes too (so the two can't drift).

const ogEl = {
  badge: document.getElementById("orgModeBadge"),
  synced: document.getElementById("orgSynced"),
  syncBtn: document.getElementById("orgSyncBtn"),
  suiteBtn: document.getElementById("orgSuiteBtn"),
  suiteModal: document.getElementById("orgSuiteModal"),
  suiteProvider: document.getElementById("orgSuiteProvider"),
  suiteAutoField: document.getElementById("orgSuiteAutoField"),
  suiteAuto: document.getElementById("orgSuiteAuto"),
  suiteStatus: document.getElementById("orgSuiteStatus"),
  suiteRunsField: document.getElementById("orgSuiteRunsField"),
  suiteRuns: document.getElementById("orgSuiteRuns"),
  suiteSave: document.getElementById("orgSuiteSave"),
  suiteCancel: document.getElementById("orgSuiteCancel"),
  backBtn: document.getElementById("orgManualBtn"),
  newDept: document.getElementById("orgNewDept"),
  membersPane: document.getElementById("orgMembersPane"),
  pendingPane: document.getElementById("orgPendingPane"),
  pendingCount: document.getElementById("orgPendingCount"),
  pendingRows: document.getElementById("orgPendingRows"),
  pendingEmpty: document.getElementById("orgPendingEmpty"),
  pendingSearch: document.getElementById("orgPendingSearch"),
  pendingAll: document.getElementById("orgPendingAll"),
  activateSelected: document.getElementById("orgActivateSelected"),
  activateAll: document.getElementById("orgActivateAll"),
  conflictPane: document.getElementById("orgConflictPane"),
  conflictCount: document.getElementById("orgConflictCount"),
  conflictRows: document.getElementById("orgConflictRows"),
  conflictEmpty: document.getElementById("orgConflictEmpty"),
  sub: document.getElementById("orgSub"),
  treeHint: document.getElementById("orgTreeHint"),
  search: document.getElementById("orgDeptSearch"),
  tree: document.getElementById("orgTree"),
  listTitle: document.getElementById("orgListTitle"),
  listCount: document.getElementById("orgListCount"),
  deptActions: document.getElementById("orgDeptActions"),
  renameDept: document.getElementById("orgRenameDept"),
  deleteDept: document.getElementById("orgDeleteDept"),
  rows: document.getElementById("orgRows"),
  empty: document.getElementById("orgEmpty"),
  veil: document.getElementById("orgVeil"),
  drawer: document.getElementById("orgDrawer"),
  drawerWho: document.getElementById("orgDrawerWho"),
  drawerDepts: document.getElementById("orgDrawerDepts"),
  drawerTitle: document.getElementById("orgDrawerTitle"),
  drawerManager: document.getElementById("orgDrawerManager"),
  drawerRole: document.getElementById("orgDrawerRole"),
  drawerSave: document.getElementById("orgDrawerSave"),
  drawerCancel: document.getElementById("orgDrawerCancel"),
  modal: document.getElementById("orgDeptModal"),
  modalTitle: document.getElementById("orgDeptModalTitle"),
  deptName: document.getElementById("orgDeptName"),
  deptParent: document.getElementById("orgDeptParent"),
  deptManager: document.getElementById("orgDeptManager"),
  deptSave: document.getElementById("orgDeptSave"),
  deptCancel: document.getElementById("orgDeptCancel"),
};

let ogData = { syncMode: "manual", departments: [], members: [], lastSyncAt: null };
let ogPending = [];
let ogPendingSel = new Set();
let ogPendingQuery = "";
let ogConflicts = [];
let ogTab = "members";             // "members" | "pending" | "conflicts"
let ogSel = "all";                 // "all" | "unassigned" | department id
let ogCollapsed = new Set();
let ogQuery = "";
let ogEditing = null;              // member being edited (user id)
let ogDrawerDepts = [];            // department ids ticked in the drawer
let ogDrawerPrimary = null;
let ogDeptMode = "new";            // "new" | "rename"
let ogDeptId = null;

const ogManual = () => ogData.syncMode !== "auto";
const ogLabel = u => (u.displayName || u.username || "");
const ogDeptName = id => {
  let name = null;
  ogWalk(ogData.departments, (d) => { if (d.id === id) name = d.name; });
  return name;
};

async function ogFetch(path, options) {
  const res = await fetch("/api/v1/org" + path, options).then(r => r.json().catch(() => null));
  if (!res || res.code !== "ok") {
    showToast((res && res.message) || L("org.failed"), true);
    throw new Error("org request failed");
  }
  return res.data;
}

async function orgShow() {
  await ogReload();
}

async function ogReload() {
  try {
    const [data, pending, conflicts] = await Promise.all([ogFetch(""), ogFetch("/pending"), ogFetch("/conflicts")]);
    ogData = data;
    ogPending = pending || [];
    ogConflicts = conflicts || [];
    const ids = new Set(ogPending.map(p => p.id));
    ogPendingSel.forEach(id => { if (!ids.has(id)) ogPendingSel.delete(id); });
  } catch (e) {
    return;
  }
  ogRender();
}

// ---- rendering ----

function ogWalk(nodes, fn, depth = 0) {
  (nodes || []).forEach(n => { fn(n, depth); ogWalk(n.children, fn, depth + 1); });
}

function ogSubtreeIds(id) {
  const ids = new Set();
  ogWalk(ogData.departments, d => {
    if (d.id === id) {
      const collect = node => { ids.add(node.id); (node.children || []).forEach(collect); };
      collect(d);
    }
  });
  return ids;
}

function ogRender() {
  const manual = ogManual();
  ogEl.badge.textContent = L(manual ? "org.manual" : "org.autoSync");
  ogEl.badge.classList.toggle("is-auto", !manual);
  ogEl.sub.textContent = L(manual ? "org.subManual" : "org.subAuto");
  ogEl.treeHint.textContent = L(manual ? "org.editable" : "org.readOnly");
  ogEl.newDept.hidden = !manual;
  ogEl.syncBtn.hidden = manual;
  ogEl.backBtn.hidden = manual;
  ogEl.synced.textContent = ogSyncText();
  if (ogSel !== "all" && ogSel !== "unassigned" && !ogDeptName(ogSel)) ogSel = "all";
  ogRenderTabs();
  ogRenderTree();
  ogRenderMembers();
  ogRenderPending();
}

function ogRenderTabs() {
  document.querySelectorAll("[data-org-tab]").forEach(b =>
    b.classList.toggle("is-active", b.dataset.orgTab === ogTab));
  ogEl.membersPane.hidden = ogTab !== "members";
  ogEl.pendingPane.hidden = ogTab !== "pending";
  ogEl.conflictPane.hidden = ogTab !== "conflicts";
  ogEl.pendingCount.textContent = ogPending.length ? String(ogPending.length) : "";
  ogEl.pendingCount.hidden = !ogPending.length;
  ogEl.conflictCount.textContent = ogConflicts.length ? String(ogConflicts.length) : "";
  ogEl.conflictCount.hidden = !ogConflicts.length;
  if (ogTab === "conflicts" && !ogConflicts.length) {
    ogEl.conflictEmpty.textContent = L("org.conflictEmpty");
    ogEl.conflictEmpty.hidden = false;
    ogEl.conflictRows.replaceChildren();
    return;
  }
  ogEl.conflictEmpty.hidden = true;
  ogEl.conflictRows.replaceChildren(...ogConflicts.map(ogConflictRow));
}

const OG_CONFLICT_TYPES = {
  same_name: "org.conflictSameName",
  phone_mismatch: "org.conflictPhone",
  manager_missing: "org.conflictManager",
  department_missing: "org.conflictDepartment",
};

function ogConflictRow(c) {
  const tr = document.createElement("tr");
  const who = document.createElement("td");
  who.textContent = c.name || "—";
  tr.appendChild(who);
  const issue = document.createElement("td");
  issue.textContent = L(OG_CONFLICT_TYPES[c.type] || "org.conflictOther") + (c.detail ? " · " + c.detail : "");
  tr.appendChild(issue);
  const action = document.createElement("td");
  action.className = "org-conflict-actions";
  const bind = document.createElement("select");
  bind.className = "org-select";
  bind.setAttribute("aria-label", L("org.conflictBindTo"));
  const placeholder = document.createElement("option");
  placeholder.value = "";
  placeholder.textContent = L("org.conflictBindTo");
  bind.appendChild(placeholder);
  ogData.members.filter(m => m.enabled).forEach(m => {
    const option = document.createElement("option");
    option.value = m.userId;
    option.textContent = ogLabel(m);
    bind.appendChild(option);
  });
  const bindBtn = document.createElement("button");
  bindBtn.type = "button";
  bindBtn.className = "btn btn--sm";
  bindBtn.textContent = L("org.conflictBind");
  bindBtn.addEventListener("click", () => ogResolve(c.id, "bind", bind.value));
  const dismiss = document.createElement("button");
  dismiss.type = "button";
  dismiss.className = "btn btn--sm";
  dismiss.textContent = L("org.conflictDismiss");
  dismiss.addEventListener("click", () => ogResolve(c.id, "dismiss", null));
  action.append(bind, bindBtn, dismiss);
  tr.appendChild(action);
  return tr;
}

async function ogResolve(id, action, userId) {
  if (action === "bind" && !userId) {
    showToast(L("org.conflictPickAccount"), true);
    return;
  }
  try {
    await ogFetch("/conflicts/" + encodeURIComponent(id) + "/resolve", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ action, userId: userId || null }),
    });
  } catch (e) {
    return;
  }
  showToast(L(action === "bind" ? "org.conflictBound" : "org.conflictDismissed"));
  await ogReload();
}

function ogPendingShown() {
  const q = (ogPendingQuery || "").trim().toLowerCase();
  return ogPending.filter(p => !q
    || [p.name, p.phone, p.title, p.manager, (p.departments || []).join(" ")]
        .some(v => (v || "").toLowerCase().includes(q)));
}

function ogRenderPending() {
  const shown = ogPendingShown();
  ogEl.activateAll.hidden = !ogPending.length;
  ogEl.activateSelected.hidden = ogPendingSel.size === 0;
  ogEl.activateSelected.textContent = L("org.activateSelected", { count: ogPendingSel.size });
  ogEl.pendingEmpty.textContent = L(ogPending.length ? "org.noPendingMatch" : "org.pendingEmpty");
  ogEl.pendingEmpty.hidden = shown.length > 0;
  ogEl.pendingAll.checked = shown.length > 0 && shown.every(p => ogPendingSel.has(p.id));
  ogEl.pendingRows.replaceChildren(...shown.map(p => {
    const tr = document.createElement("tr");
    const check = document.createElement("td");
    check.className = "org-table__check";
    const box = document.createElement("input");
    box.type = "checkbox";
    box.checked = ogPendingSel.has(p.id);
    box.setAttribute("aria-label", p.name || "");
    box.addEventListener("change", () => {
      if (box.checked) ogPendingSel.add(p.id); else ogPendingSel.delete(p.id);
      ogRenderPending();
    });
    check.appendChild(box);
    tr.appendChild(check);
    const cells = [p.name, p.phone || "—", (p.departments || []).join(" · ") || "—", p.title || "—", p.manager || "—"];
    cells.forEach(text => {
      const td = document.createElement("td");
      td.textContent = text;
      if (!text || text === "—") td.className = "org-muted";
      tr.appendChild(td);
    });
    const action = document.createElement("td");
    const button = document.createElement("button");
    button.type = "button";
    button.className = "btn btn--sm";
    button.textContent = L("org.activate");
    button.addEventListener("click", () => ogActivate([p.id]));
    action.appendChild(button);
    tr.appendChild(action);
    return tr;
  }));
}

/** The last sync, or that there hasn't been one. */
function ogSyncText() {
  if (ogData.lastSyncAt && ogData.lastSyncStatus === "failed") {
    const text = L("suite.failed", {
      time: new Date(ogData.lastSyncAt).toLocaleString(), error: ogData.lastSyncError || "" });
    if (ogData.syncRetryAt) {
      return text + " · " + L("org.syncRetryAt", { time: new Date(ogData.syncRetryAt).toLocaleTimeString() });
    }
    return (ogData.syncFailures || 0) >= 3 ? text + " · " + L("org.syncRetryPaused") : text;
  }
  if (ogData.lastSyncAt) {
    return L("org.lastSync", {
      time: new Date(ogData.lastSyncAt).toLocaleString(),
      added: ogData.lastSyncAdded == null ? 0 : ogData.lastSyncAdded,
      updated: ogData.lastSyncUpdated == null ? 0 : ogData.lastSyncUpdated,
    });
  }
  return L("org.neverSynced");
}

function ogTreeRow(label, key, depth, count, opts = {}) {
  const row = document.createElement("div");
  row.className = "org-tree__row" + (key === ogSel ? " is-selected" : "");
  row.style.paddingLeft = (10 + depth * 16) + "px";
  row.dataset.key = key;
  const caret = document.createElement("span");
  caret.className = "org-tree__caret";
  const hasKids = !!opts.children;
  if (hasKids) {
    const folded = ogCollapsed.has(key);
    caret.textContent = folded ? "▸" : "▾";
    caret.classList.add("is-clickable");
    caret.addEventListener("click", e => {
      e.stopPropagation();
      if (folded) ogCollapsed.delete(key); else ogCollapsed.add(key);
      ogRenderTree();
    });
  }
  const dot = document.createElement("span");
  dot.className = "org-tree__dot";
  const name = document.createElement("span");
  name.className = "org-tree__name";
  name.textContent = label;
  const n = document.createElement("span");
  n.className = "org-tree__count";
  n.textContent = count;
  row.append(caret, dot, name, n);
  row.addEventListener("click", () => { ogSel = key; ogRender(); });
  if (opts.drop && ogManual()) {
    row.addEventListener("dragover", e => { e.preventDefault(); row.classList.add("is-drop"); });
    row.addEventListener("dragleave", () => row.classList.remove("is-drop"));
    row.addEventListener("drop", async e => {
      e.preventDefault();
      row.classList.remove("is-drop");
      const userId = e.dataTransfer.getData("text/plain");
      if (userId) await ogDrop(userId, key);
    });
  }
  return row;
}

function ogRenderTree() {
  const q = ogQuery.trim().toLowerCase();
  const rows = [];
  const loose = ogData.members.filter(m => !(m.departments || []).length).length;
  rows.push(ogTreeRow(L("org.allMembers"), "all", 0, ogData.members.length));
  const walk = (nodes, depth) => {
    (nodes || []).forEach(d => {
      const matches = !q || d.name.toLowerCase().includes(q);
      const kidMatches = (d.children || []).some(c => c.name.toLowerCase().includes(q));
      if (!matches && !kidMatches && q) return;
      const kids = d.children && d.children.length ? d.children : null;
      rows.push(ogTreeRow(d.name, d.id, depth, d.memberCount, { children: kids, drop: true }));
      if (kids && !ogCollapsed.has(d.id)) walk(kids, depth + 1);
    });
  };
  walk(ogData.departments, 1);
  rows.push(ogTreeRow(L("org.unassigned"), "unassigned", 0, loose));
  ogEl.tree.replaceChildren(...rows);
  if (!ogData.departments.length) {
    const hint = document.createElement("p");
    hint.className = "org-tree__hint";
    hint.textContent = L("org.noDepartments");
    ogEl.tree.append(hint);
  }
}

function ogShownMembers() {
  if (ogSel === "unassigned") return ogData.members.filter(m => !(m.departments || []).length);
  if (ogSel !== "all") {
    const ids = ogSubtreeIds(ogSel);
    return ogData.members.filter(m => (m.departments || []).some(d => ids.has(d.departmentId)));
  }
  return ogData.members;
}

function ogRenderMembers() {
  const shown = ogShownMembers();
  const title = ogSel === "all" ? L("org.allMembers") : ogSel === "unassigned" ? L("org.unassigned") : ogDeptName(ogSel);
  ogEl.listTitle.textContent = title;
  ogEl.listCount.textContent = L("org.people", { n: shown.length });
  const isDept = ogSel !== "all" && ogSel !== "unassigned";
  const manual = ogManual();
  ogEl.deptActions.hidden = !(isDept && manual);
  ogEl.rows.replaceChildren(...shown.map(m => ogMemberRow(m, manual)));
  ogEl.empty.hidden = shown.length > 0;
  ogEl.empty.textContent = L(isDept ? "org.emptyDept" : "org.noMatch");
}

function ogMemberRow(m, manual) {
  const tr = document.createElement("tr");
  tr.classList.toggle("is-editable", manual);
  if (manual) {
    tr.draggable = true;
    tr.addEventListener("dragstart", e => e.dataTransfer.setData("text/plain", m.userId));
    tr.addEventListener("click", () => ogOpenDrawer(m));
  }

  const who = document.createElement("td");
  who.innerHTML = '<div class="org-who"><span class="org-ava"></span><span class="org-who__text"><b></b><small></small></span></div>';
  const ava = who.querySelector(".org-ava");
  if (typeof paintAvatar === "function") paintAvatar(ava, m.userId, ogLabel(m));
  else ava.textContent = ogLabel(m).slice(0, 1);
  who.querySelector("b").textContent = ogLabel(m);
  who.querySelector("small").textContent = m.username || "";
  tr.append(who);

  const depts = document.createElement("td");
  const list = m.departments || [];
  if (!list.length) {
    const none = document.createElement("span");
    none.className = "org-muted";
    none.textContent = L("org.unassigned");
    depts.append(none);
  } else {
    const main = document.createElement("span");
    main.className = "org-dept";
    main.textContent = list[0].name;
    depts.append(main);
    if (list.length > 1) {
      const chip = document.createElement("span");
      chip.className = "org-chip";
      chip.textContent = "+" + (list.length - 1);
      chip.title = list.slice(1).map(d => d.name).join("、");
      depts.append(chip);
    }
  }
  tr.append(depts);

  const title = document.createElement("td");
  title.textContent = m.title || "—";
  if (!m.title) title.className = "org-muted";
  tr.append(title);

  const boss = document.createElement("td");
  const manager = m.managerUserId && ogData.members.find(x => x.userId === m.managerUserId);
  boss.textContent = manager ? ogLabel(manager) : "—";
  if (!manager) boss.className = "org-muted";
  tr.append(boss);

  const role = document.createElement("td");
  const tag = document.createElement("span");
  tag.className = "org-tag";
  tag.textContent = L((m.roles || []).includes("ADMIN") ? "org.roleAdmin" : "org.roleMember");
  role.append(tag);
  tr.append(role);

  const status = document.createElement("td");
  status.textContent = m.enabled ? L("org.active") : L("org.left");
  if (!m.enabled) status.className = "org-muted";
  tr.append(status);
  return tr;
}

// ---- drag onto a department ----

async function ogDrop(userId, departmentId) {
  if (!ogManual()) return;
  try {
    await ogFetch("/members/" + encodeURIComponent(userId) + "/departments/" + encodeURIComponent(departmentId),
      { method: "POST" });
  } catch (e) {
    return;
  }
  showToast(L("org.memberAdded"), false);
  await ogReload();
}

// ---- drawer: one person's placement ----

function ogOpenDrawer(m) {
  if (!ogManual()) return;
  ogEditing = m.userId;
  ogDrawerDepts = (m.departments || []).map(d => d.departmentId);
  const primary = (m.departments || []).find(d => d.primary);
  ogDrawerPrimary = primary ? primary.departmentId : (ogDrawerDepts[0] || null);
  ogEl.drawerWho.textContent = ogLabel(m) + (m.username ? " · " + m.username : "");
  ogEl.drawerTitle.value = m.title || "";
  ogRenderDrawerDepts();

  ogEl.drawerManager.replaceChildren(ogOption("", L("org.none")));
  ogData.members.filter(x => x.userId !== m.userId).forEach(x => {
    ogEl.drawerManager.append(ogOption(x.userId, ogLabel(x)));
  });
  ogEl.drawerManager.value = (m.managerUserId && ogData.members.some(x => x.userId === m.managerUserId))
    ? m.managerUserId : "";
  ogEl.drawerRole.value = (m.roles || []).includes("ADMIN") ? "ADMIN" : "USER";
  ogEl.veil.hidden = false;
  ogEl.drawer.hidden = false;
}

function ogOption(value, label) {
  const o = document.createElement("option");
  o.value = value;
  o.textContent = label;
  return o;
}

function ogRenderDrawerDepts() {
  const items = [];
  ogWalk(ogData.departments, (d, depth) => {
    const on = ogDrawerDepts.includes(d.id);
    const item = document.createElement("div");
    item.className = "org-multi__item" + (on ? " is-on" : "");
    item.style.paddingLeft = (8 + depth * 14) + "px";
    const box = document.createElement("input");
    box.type = "checkbox";
    box.checked = on;
    box.addEventListener("change", () => {
      if (box.checked) {
        ogDrawerDepts.push(d.id);
        if (!ogDrawerPrimary) ogDrawerPrimary = d.id;
      } else {
        ogDrawerDepts = ogDrawerDepts.filter(x => x !== d.id);
        if (ogDrawerPrimary === d.id) ogDrawerPrimary = ogDrawerDepts[0] || null;
      }
      ogRenderDrawerDepts();
    });
    const star = document.createElement("button");
    star.type = "button";
    star.className = "org-star" + (ogDrawerPrimary === d.id ? " is-on" : "");
    star.textContent = ogDrawerPrimary === d.id ? "★" : "☆";
    star.title = L("org.setPrimary");
    star.disabled = !on;
    star.addEventListener("click", () => { ogDrawerPrimary = d.id; ogRenderDrawerDepts(); });
    const name = document.createElement("span");
    name.textContent = d.name;
    item.append(box, star, name);
    if (ogDrawerPrimary === d.id) {
      const tag = document.createElement("span");
      tag.className = "org-multi__tag";
      tag.textContent = L("org.primary");
      item.append(tag);
    }
    items.push(item);
  });
  if (!items.length) {
    const p = document.createElement("p");
    p.className = "org-field__hint";
    p.textContent = L("org.noDepartments");
    items.push(p);
  }
  ogEl.drawerDepts.replaceChildren(...items);
}

function ogCloseDrawer() {
  ogEditing = null;
  ogEl.drawer.hidden = true;
  ogEl.veil.hidden = true;
}

async function ogSaveDrawer() {
  if (!ogEditing || !ogManual()) return;
  const body = {
    departmentIds: [...ogDrawerDepts],
    primaryDepartmentId: ogDrawerPrimary,
    title: ogEl.drawerTitle.value,
    managerUserId: ogEl.drawerManager.value,
    roles: [ogEl.drawerRole.value],
  };
  try {
    await ogFetch("/members/" + encodeURIComponent(ogEditing), {
      method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body),
    });
  } catch (e) {
    return;
  }
  showToast(L("org.saved"), false);
  ogCloseDrawer();
  await ogReload();
}

// ---- department create / rename / delete ----

function ogOpenDeptModal(mode) {
  if (!ogManual()) return;
  ogDeptMode = mode;
  ogDeptId = mode === "rename" ? ogSel : null;
  const existing = mode === "rename" ? { name: ogDeptName(ogSel) } : null;
  ogEl.modalTitle.textContent = L(mode === "rename" ? "org.renameTitle" : "org.newTitle");
  ogEl.deptName.value = existing ? existing.name : "";
  ogEl.deptParent.replaceChildren(ogOption("", L("org.noParent")));
  const excluded = mode === "rename" ? ogSubtreeIds(ogSel) : new Set();
  ogWalk(ogData.departments, (d, depth) => {
    if (!excluded.has(d.id)) ogEl.deptParent.append(ogOption(d.id, "— ".repeat(depth) + d.name));
  });
  if (mode === "rename") {
    const dept = (() => { let found = null; ogWalk(ogData.departments, d => { if (d.id === ogSel) found = d; }); return found; })();
    ogEl.deptParent.value = dept && dept.parentId ? dept.parentId : "";
  } else {
    ogEl.deptParent.value = ogSel !== "all" && ogSel !== "unassigned" ? ogSel : "";
  }
  ogEl.deptManager.replaceChildren(ogOption("", L("org.none")));
  ogData.members.forEach(m => ogEl.deptManager.append(ogOption(m.userId, ogLabel(m))));
  ogEl.deptManager.value = "";
  ogEl.modal.hidden = false;
  ogEl.deptName.focus();
}

async function ogSaveDept() {
  const body = {
    name: ogEl.deptName.value,
    parentId: ogEl.deptParent.value,
    managerUserId: ogEl.deptManager.value,
  };
  try {
    if (ogDeptMode === "rename") {
      await ogFetch("/departments/" + encodeURIComponent(ogDeptId), {
        method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body),
      });
    } else {
      await ogFetch("/departments", {
        method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body),
      });
    }
  } catch (e) {
    return;
  }
  ogEl.modal.hidden = true;
  showToast(L("org.saved"), false);
  await ogReload();
}

async function ogDeleteDept() {
  if (!ogManual() || ogSel === "all" || ogSel === "unassigned") return;
  if (!window.confirm(L("org.deleteDeptConfirm", { name: ogDeptName(ogSel) }))) return;
  try {
    await ogFetch("/departments/" + encodeURIComponent(ogSel), { method: "DELETE" });
  } catch (e) {
    return;
  }
  ogSel = "all";
  showToast(L("org.saved"), false);
  await ogReload();
}

// ---- office suite sync settings ----

function ogOpenSuiteModal() {
  ogEl.suiteProvider.value = ogData.provider || "";
  ogEl.suiteAuto.checked = !!ogData.autoSyncEnabled;
  ogEl.suiteAutoField.hidden = !ogData.provider;
  ogEl.suiteStatus.textContent = ogData.provider ? ogSyncText() : "";
  ogEl.suiteModal.hidden = false;
  ogLoadSuiteRuns();
}

/** The last syncs, newest first: what each brought, or why it failed. */
async function ogLoadSuiteRuns() {
  let runs = [];
  try {
    runs = await ogFetch("/sync/runs?limit=10");
  } catch (e) {
    return;
  }
  ogEl.suiteRunsField.hidden = !runs.length;
  ogEl.suiteRuns.replaceChildren(...runs.map(r => {
    const row = document.createElement("div");
    row.className = "org-run";
    const when = document.createElement("span");
    when.className = "org-run__when";
    when.textContent = new Date(r.startedAt).toLocaleString();
    const what = document.createElement("span");
    what.className = "org-run__what";
    what.textContent = r.status === "ok"
      ? L("suite.runLine", { added: r.added, updated: r.updated, disabled: r.disabled })
      : (r.error || L("suite.runFailed"));
    const status = document.createElement("span");
    status.className = "org-run__status" + (r.status === "ok" ? "" : " is-failed");
    status.textContent = L(r.status === "ok" ? "suite.runOk" : "suite.runFailedShort");
    row.append(when, what, status);
    return row;
  }));
}

async function ogSaveSuite() {
  const body = { provider: ogEl.suiteProvider.value, autoSync: ogEl.suiteAuto.checked };
  const wasAuto = !!ogData.provider && ogData.autoSyncEnabled;
  const willAuto = !!body.provider && !!body.autoSync;
  if (wasAuto !== willAuto
      && !window.confirm(L(willAuto ? "org.confirmToAuto" : "org.confirmToManual"))) {
    return;
  }
  try {
    await ogFetch("/suite", { method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body) });
  } catch (e) {
    return;
  }
  ogEl.suiteModal.hidden = true;
  showToast(L("org.saved"), false);
  await ogReload();
}

// ---- pending members: what the directory added, waiting for an account ----

async function ogActivate(ids) {
  try {
    const count = await ogFetch("/pending/activate", {
      method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ ids }),
    });
    showToast(L("org.activated", { count: count == null ? 0 : count }), false);
  } catch (e) {
    return;
  }
  await ogReload();
}

// ---- wiring ----

document.querySelectorAll("[data-org-tab]").forEach(b =>
  b.addEventListener("click", () => { ogTab = b.dataset.orgTab; ogRenderTabs(); }));
ogEl.activateAll.addEventListener("click", () => ogActivate([]));
ogEl.activateSelected.addEventListener("click", () => ogActivate([...ogPendingSel]));
ogEl.pendingSearch.addEventListener("input", () => {
  ogPendingQuery = ogEl.pendingSearch.value;
  ogRenderPending();
});
ogEl.pendingAll.addEventListener("change", () => {
  const shown = ogPendingShown();
  if (ogEl.pendingAll.checked) shown.forEach(p => ogPendingSel.add(p.id));
  else shown.forEach(p => ogPendingSel.delete(p.id));
  ogRenderPending();
});
ogEl.search.addEventListener("input", () => { ogQuery = ogEl.search.value; ogRenderTree(); });
ogEl.newDept.addEventListener("click", () => ogOpenDeptModal("new"));
ogEl.renameDept.addEventListener("click", () => ogOpenDeptModal("rename"));
ogEl.deleteDept.addEventListener("click", ogDeleteDept);
ogEl.suiteBtn.addEventListener("click", ogOpenSuiteModal);
ogEl.suiteProvider.addEventListener("change", () => {
  ogEl.suiteAutoField.hidden = !ogEl.suiteProvider.value;
});
ogEl.suiteSave.addEventListener("click", ogSaveSuite);
ogEl.suiteCancel.addEventListener("click", () => { ogEl.suiteModal.hidden = true; });
ogEl.syncBtn.addEventListener("click", async () => {
  ogEl.syncBtn.disabled = true;
  try {
    const run = await ogFetch("/sync", { method: "POST" });
    showToast(run.status === "ok" ? L("org.syncDone") : L("org.syncFailed", { error: run.error || "" }), run.status !== "ok");
    await ogReload();
  } catch (e) { /* ogFetch already toasted */ } finally { ogEl.syncBtn.disabled = false; }
});
ogEl.backBtn.addEventListener("click", async () => {
  await ogFetch("/suite", { method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ provider: "" }) });
  await ogReload();
});
ogEl.drawerSave.addEventListener("click", ogSaveDrawer);
ogEl.drawerCancel.addEventListener("click", ogCloseDrawer);
ogEl.veil.addEventListener("click", ogCloseDrawer);
ogEl.deptSave.addEventListener("click", ogSaveDept);
ogEl.deptCancel.addEventListener("click", () => { ogEl.modal.hidden = true; });
document.addEventListener("keydown", e => {
  if (e.key !== "Escape") return;
  if (!ogEl.drawer.hidden) ogCloseDrawer();
  if (!ogEl.modal.hidden) ogEl.modal.hidden = true;
  if (!ogEl.suiteModal.hidden) ogEl.suiteModal.hidden = true;
});
