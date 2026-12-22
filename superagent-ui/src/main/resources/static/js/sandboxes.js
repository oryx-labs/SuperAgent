// SuperAgent UI — Admin: the company's persistent sandboxes (one per employee, one per project at strong isolation).
// A sandbox stays pinned to its Worker; admins can stop it, reset it (fresh volumes) or delete it with its data.
"use strict";

Object.assign(api, {
  sbList: () => fetch("/api/v1/sandboxes").then(kbJson),
  sbStop: id => kbPost("/api/v1/sandboxes/" + encodeURIComponent(id) + "/stop", {}),
  sbReset: id => kbPost("/api/v1/sandboxes/" + encodeURIComponent(id) + "/reset", {}),
  sbDelete: id => fetch("/api/v1/sandboxes/" + encodeURIComponent(id), { method: "DELETE" }).then(kbJson),
  sbHandover: (id, body) => kbPost("/api/v1/sandboxes/" + encodeURIComponent(id) + "/handover", body),
});

const sbEl = {
  rows: document.getElementById("sbRows"),
  empty: document.getElementById("sbEmpty"),
  refresh: document.getElementById("sbRefresh"),
  handoverModal: document.getElementById("sbHandoverModal"),
  handoverForm: document.getElementById("sbHandoverForm"),
  handoverKind: document.getElementById("sbHandoverKind"),
  handoverTarget: document.getElementById("sbHandoverTarget"),
  handoverError: document.getElementById("sbHandoverError"),
  handoverCancel: document.getElementById("sbHandoverCancel"),
};

let sbHandoverId = null;

function sbCloseHandover() {
  sbHandoverId = null;
  if (sbEl.handoverModal) sbEl.handoverModal.hidden = true;
}

async function sbLoadHandoverTargets() {
  if (!sbEl.handoverTarget) return;
  const kind = sbEl.handoverKind.value;
  sbEl.handoverTarget.replaceChildren();
  try {
    if (kind === "project") {
      const res = await api.listProjects();
      for (const p of (res && res.data) || []) {
        const o = document.createElement("option");
        o.value = p.id;
        o.textContent = p.name;
        sbEl.handoverTarget.append(o);
      }
    } else {
      const res = await api.listUsers();
      for (const u of (res && res.data) || []) {
        const o = document.createElement("option");
        o.value = u.id;
        o.textContent = u.username;
        sbEl.handoverTarget.append(o);
      }
    }
  } catch (e) {
    showToast(e.message, true);
  }
}

async function sbOpenHandover(id, kind) {
  if (!sbEl.handoverModal) return;
  sbHandoverId = id;
  sbEl.handoverKind.value = kind === "project" ? "project" : "personal";
  sbEl.handoverError.hidden = true;
  await sbLoadHandoverTargets();
  sbEl.handoverModal.hidden = false;
}

if (sbEl.handoverKind) sbEl.handoverKind.addEventListener("change", () => sbLoadHandoverTargets());
if (sbEl.handoverCancel) sbEl.handoverCancel.addEventListener("click", sbCloseHandover);
if (sbEl.handoverModal) {
  sbEl.handoverModal.querySelectorAll("[data-sb-handover-close]").forEach(x => x.addEventListener("click", sbCloseHandover));
}
if (sbEl.handoverForm) {
  sbEl.handoverForm.addEventListener("submit", async e => {
    e.preventDefault();
    if (!sbHandoverId) return;
    const target = sbEl.handoverTarget.value;
    if (!target) {
      sbEl.handoverError.textContent = L("sb.handoverNoTarget");
      sbEl.handoverError.hidden = false;
      return;
    }
    try {
      await api.sbHandover(sbHandoverId, { kind: sbEl.handoverKind.value, ownerId: target });
      sbCloseHandover();
      await loadSandboxes();
      showToast(L("settings.saved"));
    } catch (err) {
      sbEl.handoverError.textContent = err.message;
      sbEl.handoverError.hidden = false;
    }
  });
}

function sbText(value) {
  return value == null || value === "" ? "—" : String(value);
}

function sbWhen(value) {
  if (!value) return "—";
  const d = new Date(value);
  return isNaN(d.getTime()) ? String(value) : d.toLocaleString();
}

function sbHours(seconds) {
  const mins = Math.round((seconds || 0) / 60);
  return mins < 60 ? `${mins}m` : `${(mins / 60).toFixed(1)}h`;
}

async function loadSandboxes() {
  if (!sbEl.rows) return;
  try {
    const res = await api.sbList();
    const list = (res && res.data) || [];
    sbEl.rows.replaceChildren();
    sbEl.empty.hidden = list.length > 0;
    for (const s of list) {
      const tr = document.createElement("tr");
      const cells = [
        s.kind === "project" ? L("sb.kindProject") : L("sb.kindPersonal"),
        sbText(s.ownerId),
        sbText(s.workerId),
        s.status,
        sbWhen(s.lastUsedAt),
        `${sbHours(s.runningSeconds)} · $${Number(s.costUsd || 0).toFixed(2)}`,
      ];
      for (const text of cells) {
        const td = document.createElement("td");
        td.textContent = text;
        tr.append(td);
      }
      const td = document.createElement("td");
      td.className = "ctable__actions";
      if (s.status === "running") {
        td.append(sbAction(L("sb.stop"), () => api.sbStop(s.id)));
      }
      td.append(sbAction(L("sb.reset"), () => api.sbReset(s.id), true));
      td.append(sbAction(L("sb.delete"), () => api.sbDelete(s.id), true));
      const move = document.createElement("button");
      move.type = "button";
      move.className = "link-btn";
      move.textContent = L("sb.handover");
      move.addEventListener("click", () => sbOpenHandover(s.id, s.kind));
      td.append(move);
      tr.append(td);
      sbEl.rows.append(tr);
    }
  } catch (e) {
    showToast(e.message, true);
  }
}

function sbAction(label, action, confirmFirst) {
  const b = document.createElement("button");
  b.type = "button";
  b.className = "link-btn";
  b.textContent = label;
  b.addEventListener("click", async () => {
    if (confirmFirst && !window.confirm(L("sb.confirm"))) return;
    try {
      await action();
      await loadSandboxes();
      showToast(L("settings.saved"));
    } catch (e) {
      showToast(e.message, true);
    }
  });
  return b;
}

if (sbEl.refresh) sbEl.refresh.addEventListener("click", () => loadSandboxes());
