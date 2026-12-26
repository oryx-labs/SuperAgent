// SuperAgent UI — Admin audit log: settings changes and sign-ins in one list, newest first, a page at a time.
// Admins see the whole company; a member only their own sign-ins (and no person filter). Classic script.
"use strict";

let auditPageNo = 1;
const AUDIT_PAGE_SIZE = 20;

const auEl = {
  action: document.getElementById("auditAction"),
  period: document.getElementById("auditPeriod"),
  actor: document.getElementById("auditActor"),
  actorField: document.getElementById("auditActorField"),
  rows: document.getElementById("auditRows"),
  empty: document.getElementById("auditEmpty"),
  pager: document.getElementById("auditPager"),
  pagerInfo: document.getElementById("auditPagerInfo"),
  prev: document.getElementById("auditPrev"),
  next: document.getElementById("auditNext"),
  searchBtn: document.getElementById("auditSearch"),
  exportBtn: document.getElementById("auditExport"),
};

/** The action as people read it (falls back to the raw key). */
function auActionLabel(a) {
  const k = "au.action." + a;
  const v = L(k);
  return v === k ? a : v;
}

/** The object as people read it: the person's name when there is one, otherwise its type, plus the setting or code. */
function auTarget(e) {
  const box = document.createElement("span");
  box.className = "audit-target";
  const main = document.createElement("span");
  main.textContent = e.targetName || e.targetId || "—";
  box.appendChild(main);
  if (e.targetType && e.targetType !== "user") {
    const sub = document.createElement("small");
    sub.textContent = e.targetType + (e.targetId && e.targetName ? " · " + e.targetId : "");
    box.appendChild(sub);
  }
  return box;
}

async function loadAudit() {
  const params = new URLSearchParams({ page: String(auditPageNo), size: String(AUDIT_PAGE_SIZE) });
  if (auEl.action.value) params.set("action", auEl.action.value);
  if (auEl.period.value) {
    params.set("from", new Date(Date.now() - Number(auEl.period.value) * 86400000).toISOString());
  }
  if (isAdmin && auEl.actor.value.trim()) params.set("actor", auEl.actor.value.trim());
  let data;
  try {
    const res = await fetch("/api/v1/audit?" + params).then(r => r.json());
    data = res && res.data;
  } catch (e) {
    data = null;
  }
  if (!data) return;
  auditPageNo = data.page;
  auEl.empty.hidden = data.items.length > 0;
  auEl.rows.replaceChildren(...data.items.map(e => {
    const tr = document.createElement("tr");
    const cell = (content) => {
      const td = document.createElement("td");
      if (content instanceof window.Node) td.appendChild(content); else td.textContent = content;
      return td;
    };
    const result = document.createElement("span");
    result.className = "audit-result" + (e.result === "failure" ? " is-failure" : "");
    result.textContent = e.result === "failure" ? L("au.resultFailure") : L("au.resultSuccess");
    const action = document.createElement("span");
    action.className = "audit-target";
    const actionName = document.createElement("span");
    actionName.textContent = auActionLabel(e.action);
    action.appendChild(actionName);
    if (e.detail) {
      const detail = document.createElement("small");
      detail.className = "audit-detail";
      detail.textContent = e.detail;
      action.appendChild(detail);
    }
    tr.append(cell(e.at ? new Date(e.at).toLocaleString() : "—"), cell(e.actorName || e.actor || "—"),
      cell(action), cell(auTarget(e)), cell(result), cell(e.ip || "—"));
    return tr;
  }));
  const pages = Math.max(1, Math.ceil(data.total / data.size));
  auEl.pager.hidden = pages <= 1;
  auEl.pagerInfo.textContent = L("au.pager", { total: data.total, page: data.page, pages });
  auEl.prev.disabled = data.page <= 1;
  auEl.next.disabled = data.page >= pages;
}

/** Opens the audit tab narrowed to one action (the login configuration page links here). */
function openAudit(action) {
  auditPageNo = 1;
  if (auEl.action) auEl.action.value = action || "";
  setView("security-analytics");
  if (typeof showSaTab === "function") showSaTab("audit");
}

/** The person filter is for admins only; a member sees their own sign-ins and nothing else. */
function renderAuditChrome() {
  if (!auEl.actorField) return;
  auEl.actorField.hidden = !isAdmin;
  if (!isAdmin) {
    auEl.action.value = "auth.login";
    auEl.action.disabled = true;
  } else {
    auEl.action.disabled = false;
  }
}

if (auEl.action) {
  auEl.action.addEventListener("change", () => { auditPageNo = 1; loadAudit(); });
  auEl.period.addEventListener("change", () => { auditPageNo = 1; loadAudit(); });
  auEl.searchBtn.addEventListener("click", () => { auditPageNo = 1; loadAudit(); });
  auEl.actor.addEventListener("keydown", e => {
    if (e.key === "Enter") { e.preventDefault(); auditPageNo = 1; loadAudit(); }
  });
  auEl.prev.addEventListener("click", () => { auditPageNo--; loadAudit(); });
  auEl.next.addEventListener("click", () => { auditPageNo++; loadAudit(); });
  /* The same filters, as a download; the server narrows a member to their own sign-ins. */
  auEl.exportBtn.addEventListener("click", () => {
    const params = new URLSearchParams({ format: "csv", limit: "1000" });
    if (auEl.action.value) params.set("action", auEl.action.value);
    if (auEl.period.value) {
      params.set("from", new Date(Date.now() - Number(auEl.period.value) * 86400000).toISOString());
    }
    if (isAdmin && auEl.actor.value.trim()) params.set("actor", auEl.actor.value.trim());
    window.location = "/api/v1/audit/export?" + params;
  });
}
