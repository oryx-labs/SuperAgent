// SuperAgent UI — Admin: where Files keeps content (local disk, S3-compatible, …).
// Classic script sharing one global scope with the others; index.html loads them in order.
"use strict";

// ---------- file storage (admin) ----------
// Each installed store (a plugin) says which settings it needs; the form is built from that. Saving checks the
// settings with a real write/read/delete first. Files remember their channel (a store at one location), so moving
// only affects new files; the list under the form shows every channel and how many files are still in it.
Object.assign(api, {
  fsGet: () => fetch("/api/v1/admin/file-storage").then(kbJson),
  fsSave: (type, values) => fetch("/api/v1/admin/file-storage", {
    method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ type, values }),
  }).then(kbJson),
  fsTest: (type, values) => kbPost("/api/v1/admin/file-storage/test", { type, values }),
  fsMigrate: from => kbPost("/api/v1/admin/file-storage/migrate", { from }),
  fsDeleteChannel: id => fetch("/api/v1/admin/file-storage/channels/" + encodeURIComponent(id), { method: "DELETE" }).then(kbJson),
  fsSaveTrash: days => fetch("/api/v1/admin/file-storage/trash", {
    method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ days }),
  }).then(kbJson),
});

const fsEl = {
  types: document.getElementById("fsTypes"),
  form: document.getElementById("fsForm"),
  fields: document.getElementById("fsFields"),
  none: document.getElementById("fsNone"),
  result: document.getElementById("fsResult"),
  test: document.getElementById("fsTest"),
  save: document.getElementById("fsSave"),
  channels: document.getElementById("fsChannels"),
  channelList: document.getElementById("fsChannelList"),
  migration: document.getElementById("fsMigration"),
  trashDays: document.getElementById("fsTrashDays"),
  trashSave: document.getElementById("fsTrashSave"),
  trashResult: document.getElementById("fsTrashResult"),
};
let fsState = null;     // FileStorageDto
let fsChosen = null;    // the type being looked at / set up
let fsPollTimer = null; // keeps refreshing while a channel migration runs

async function loadFileStorage() {
  try { fsState = await api.fsGet(); } catch (e) { showToast(e.message, true); return; }
  fsChosen = fsState.activeType;
  renderFileStorage();
  const m = fsState.migration;
  if (m && m.status === "running" && !fsPollTimer) {
    fsPollTimer = setTimeout(() => { fsPollTimer = null; loadFileStorage(); }, 2000);
  }
}

const fsLabel = p => L("fs.type." + p.type) !== "fs.type." + p.type ? L("fs.type." + p.type) : p.label;

function renderFileStorage() {
  fsEl.types.replaceChildren(...fsState.providers.map(p => {
    const card = document.createElement("button");
    card.type = "button";
    card.className = "fs-type" + (p.type === fsChosen ? " is-chosen" : "");
    card.setAttribute("role", "radio");
    card.setAttribute("aria-checked", String(p.type === fsChosen));
    const name = document.createElement("b");
    name.textContent = fsLabel(p);
    const note = document.createElement("span");
    note.textContent = L(p.type === fsState.activeType ? "fs.inUse" : "fs.notInUse");
    if (p.type === fsState.activeType) note.className = "fs-type__badge";
    card.append(name, note);
    card.addEventListener("click", () => { fsChosen = p.type; fsEl.result.hidden = true; renderFileStorage(); });
    return card;
  }));
  const p = fsState.providers.find(x => x.type === fsChosen);
  fsEl.fields.replaceChildren(...p.fields.map(fsField));
  fsEl.none.hidden = p.fields.length > 0;
  fsEl.test.hidden = p.fields.length === 0;
  fsEl.save.disabled = p.type === fsState.activeType && p.fields.length === 0;
  fsEl.trashDays.value = String(fsState.trashRetentionDays ?? 30);
  renderFsChannels();
}

function renderFsChannels() {
  // The local disk alone isn't worth a list: there's nothing to tell apart until a second channel exists.
  fsEl.channels.hidden = fsState.channels.length < 2;
  fsEl.channelList.replaceChildren(...fsState.channels.map(c => {
    const li = document.createElement("li");
    li.className = "fs-channel" + (c.active ? " is-active" : "");
    const main = document.createElement("div");
    main.className = "fs-channel__main";
    const name = document.createElement("b");
    const provider = fsState.providers.find(p => p.type === c.type);
    name.textContent = provider ? fsLabel(provider) : c.type;
    const where = document.createElement("span");
    where.className = "fs-channel__where";
    where.textContent = Object.values(c.location).join(" · ") || L("fs.thisServer");
    main.append(name, where);
    const side = document.createElement("div");
    side.className = "fs-channel__side";
    const count = document.createElement("span");
    const parts = [L("fs.fileCount", { n: c.files })];
    if (c.trashFiles) parts.push(L("fs.trashCount", { n: c.trashFiles }));
    if (c.bytes + c.trashBytes) parts.push(kbFormatSize(c.bytes + c.trashBytes));
    count.textContent = parts.join(" · ");
    side.appendChild(count);
    if (c.active) {
      const badge = document.createElement("span");
      badge.className = "fs-type__badge";
      badge.textContent = L("fs.inUse");
      side.appendChild(badge);
    } else if (c.type !== "internal" && c.files + c.trashFiles > 0) {
      side.appendChild(linkBtn(L("fs.migrate"), () => {
        kbOpenModal({
          title: L("fs.migrate"), submit: L("fs.migrate"), message: L("fs.migrateConfirm", { n: c.files + c.trashFiles }),
          action: async () => { fsState = await api.fsMigrate(c.id); renderFileStorage(); fsEl.migration.hidden = false; },
        });
      }));
    } else if (c.removable) {
      side.appendChild(linkBtn(L("fs.channelRemove"), () => {
        kbOpenModal({
          title: L("fs.channelRemove"), submit: L("fs.channelRemove"), danger: true,
          message: L("fs.channelRemoveConfirm"),
          action: async () => {
            fsState = await api.fsDeleteChannel(c.id);
            renderFileStorage();
            showToast(L("fs.channelRemoved"));
          },
        });
      }, "link-btn--danger"));
    }
    li.append(main, side);
    return li;
  }));
  const m = fsState.migration;
  fsEl.migration.hidden = !m;
  if (m) {
    fsEl.migration.className = "fs-result " + (m.status === "failed" ? "is-error" : m.status === "done" ? "is-ok" : "");
    fsEl.migration.textContent = renderFsMigration(m);
  }
}

function renderFsMigration(m) {
  const where = (id) => {
    const c = fsState.channels.find(x => x.id === id);
    if (!c) return id;
    const p = fsState.providers.find(x => x.type === c.type);
    return (p ? fsLabel(p) : c.type) + " · " + id;
  };
  const pair = where(m.from) + " → " + where(m.to);
  if (m.status === "running") return L("fs.migrating", { moved: m.moved, total: m.total }) + " · " + pair;
  if (m.status === "done") return L("fs.migrated", { moved: m.moved, total: m.total }) + " · " + pair;
  return L("fs.migratedFailed", { moved: m.moved, total: m.total, failed: m.failed, error: m.lastError || "" }) + " · " + pair;
}

function fsField(f) {
  const label = document.createElement("label");
  label.className = "field";
  const caption = document.createElement("span");
  caption.textContent = (L("fs.field." + f.key) !== "fs.field." + f.key ? L("fs.field." + f.key) : f.label)
    + (f.required ? "" : " " + L("fs.optional"));
  const input = document.createElement("input");
  input.name = f.key;
  input.autocomplete = "off";
  if (f.secret) {
    input.type = "password";
    input.autocomplete = "new-password";
    input.placeholder = f.set ? L("fs.secretKept") : "";
  } else {
    input.type = "text";
    input.value = f.value || "";
    input.placeholder = f.placeholder || "";
  }
  label.append(caption, input);
  return label;
}

function fsValues() {
  const values = {};
  fsEl.fields.querySelectorAll("input").forEach(i => { values[i.name] = i.value.trim(); });
  return values;
}

function fsShow(ok, message) {
  fsEl.result.hidden = false;
  fsEl.result.className = "fs-result " + (ok ? "is-ok" : "is-error");
  fsEl.result.textContent = message;
}

fsEl.test.addEventListener("click", async () => {
  fsEl.test.disabled = true;
  try { await api.fsTest(fsChosen, fsValues()); fsShow(true, L("fs.testOk")); }
  catch (e) { fsShow(false, e.message); }
  finally { fsEl.test.disabled = false; }
});

fsEl.form.addEventListener("submit", async e => {
  e.preventDefault();
  fsEl.save.disabled = true;
  try {
    fsState = await api.fsSave(fsChosen, fsValues());
    renderFileStorage();
    fsShow(true, L("fs.saved"));
  } catch (err) { fsShow(false, err.message); fsEl.save.disabled = false; }
});

fsEl.trashSave.addEventListener("click", async () => {
  fsEl.trashSave.disabled = true;
  fsEl.trashResult.hidden = true;
  try {
    const days = parseInt(fsEl.trashDays.value, 10);
    fsState = await api.fsSaveTrash(Number.isFinite(days) ? days : 30);
    fsEl.trashResult.hidden = false;
    fsEl.trashResult.className = "fs-result is-ok";
    fsEl.trashResult.textContent = L("fs.trashSaved");
    renderFileStorage();
  } catch (e) {
    fsEl.trashResult.hidden = false;
    fsEl.trashResult.className = "fs-result is-error";
    fsEl.trashResult.textContent = e.message;
  } finally { fsEl.trashSave.disabled = false; }
});
