// SuperAgent UI — Admin: the platform's Workers (the machines agents run on) and where the company's new workspaces go.
// Classic script sharing one global scope with the others; index.html loads them in order.
"use strict";

// Three tabs: the company's own rules for its people's computers (admins of any company), the platform's Workers, and
// the registration tokens new ones register with (the platform operator's admins). A registration token is shown once,
// inside the command that starts a Worker; the server keeps only its hash. Everything a Worker reported about itself
// is shown as text (textContent), never as markup.
Object.assign(api, {
  wkList: () => fetch("/api/v1/workers"),
  wkAccess: () => fetch("/api/v1/workers/access"),
  wkDisable: id => kbPost("/api/v1/workers/" + encodeURIComponent(id) + "/disable", {}),
  wkEnable: id => kbPost("/api/v1/workers/" + encodeURIComponent(id) + "/enable", {}),
  wkDeleteWorker: id => fetch("/api/v1/workers/" + encodeURIComponent(id), { method: "DELETE" }).then(kbJson),
  wkTokens: () => fetch("/api/v1/workers/registration-tokens"),
  wkNewToken: body => kbPost("/api/v1/workers/registration-tokens", body),
  wkUpdateToken: (id, body) => fetch("/api/v1/workers/registration-tokens/" + encodeURIComponent(id), {
    method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body),
  }).then(kbJson),
  wkDeleteToken: id => fetch("/api/v1/workers/registration-tokens/" + encodeURIComponent(id),
    { method: "DELETE" }).then(kbJson),
  wkBasic: () => fetch("/api/v1/settings/personal-workers").then(kbJson),
  wkIsolation: () => fetch("/api/v1/workers/isolation").then(kbJson),
  wkSaveIsolation: body => fetch("/api/v1/workers/isolation", {
    method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body),
  }).then(kbJson),
  wkSandbox: () => fetch("/api/v1/workers/sandbox").then(kbJson),
  wkSaveSandbox: body => fetch("/api/v1/workers/sandbox", {
    method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body),
  }).then(kbJson),
  wkSetWorkerIsolation: (id, desiredIsolation) => fetch("/api/v1/workers/" + encodeURIComponent(id) + "/isolation", {
    method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ desiredIsolation }),
  }).then(kbJson),
  wkSaveBasic: body => fetch("/api/v1/settings/personal-workers", {
    method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body),
  }).then(kbJson),
});

const wkEl = {
  tokenOnly: document.getElementById("wkTokenOnly"),
  manage: document.getElementById("wkManage"),
  tokensManage: document.getElementById("wkTokensManage"),
  add: document.getElementById("wkAdd"),
  created: document.getElementById("wkCreated"),
  cmd: document.getElementById("wkCmd"),
  copy: document.getElementById("wkCopy"),
  done: document.getElementById("wkCreatedDone"),
  rows: document.getElementById("wkRows"),
  tokenRows: document.getElementById("wkTokenRows"),
  tokensEmpty: document.getElementById("wkTokensEmpty"),
  empty: document.getElementById("wkEmpty"),
};

// Which machines take work: this server's own Worker, and employees' own computers (saved on their own endpoint).
const wkIsolation = {
  def: document.getElementById("wkIsolationDefault"),
  defRow: document.getElementById("wkIsolationDefaultRow"),
  min: document.getElementById("wkIsolationMin"),
  save: document.getElementById("wkIsolationSave"),
};

const wkSandbox = {
  idleStop: document.getElementById("wkSandboxIdleStop"),
  autoDestroy: document.getElementById("wkSandboxAutoDestroy"),
  destroyDays: document.getElementById("wkSandboxDestroyDays"),
  cost: document.getElementById("wkSandboxCost"),
  cpus: document.getElementById("wkSandboxCpus"),
  memory: document.getElementById("wkSandboxMemory"),
  disk: document.getElementById("wkSandboxDisk"),
  maxRuns: document.getElementById("wkSandboxMaxRuns"),
  save: document.getElementById("wkSandboxSave"),
};

async function loadWkSandbox() {
  try {
    const s = (await api.wkSandbox()) || {};
    wkSandbox.idleStop.value = s.idleStopMinutes ?? "";
    wkSandbox.autoDestroy.checked = !!s.autoDestroy;
    wkSandbox.destroyDays.value = s.destroyAfterDays ?? "";
    wkSandbox.cost.value = s.costPerHour ?? 0;
    wkSandbox.cpus.value = s.cpus ?? "";
    wkSandbox.memory.value = s.memoryMb ?? "";
    wkSandbox.disk.value = s.diskGb ?? "";
    wkSandbox.maxRuns.value = s.maxRuns ?? "";
  } catch (e) { /* keep the defaults */ }
}

if (wkSandbox.save) {
  wkSandbox.save.addEventListener("click", async () => {
    try {
      const body = {
        idleStopMinutes: Number(wkSandbox.idleStop.value),
        autoDestroy: wkSandbox.autoDestroy.checked,
        destroyAfterDays: Number(wkSandbox.destroyDays.value),
        cpus: Number(wkSandbox.cpus.value),
        memoryMb: Number(wkSandbox.memory.value),
        diskGb: Number(wkSandbox.disk.value),
        maxRuns: Number(wkSandbox.maxRuns.value),
        costPerHour: Number(wkSandbox.cost.value),
      };
      await api.wkSaveSandbox(body);
      await loadWkSandbox();
      showToast(L("settings.saved"));
    } catch (e) {
      showToast(e.message, true);
    }
  });
}

const wkBasic = {
  local: document.getElementById("wkLocalWorker"),
  personal: document.getElementById("wkPersonalWorkers"),
  wait: document.getElementById("wkPersonalWait"),
  defaultRun: document.getElementById("wkPersonalDefault"),
  companyPays: document.getElementById("wkPersonalCompanyPays"),
  save: document.getElementById("wkBasicSave"),
};

async function loadWkIsolation(manages) {
  try {
    const s = (await api.wkIsolation()) || {};
    wkIsolation.defRow.hidden = !manages;
    wkIsolation.def.value = s.defaultLevel || "";
    wkIsolation.min.value = s.companyMin || "";
  } catch (e) { /* keep the defaults */ }
}

if (wkIsolation.save) {
  wkIsolation.save.addEventListener("click", async () => {
    try {
      const body = { companyMin: wkIsolation.min.value };
      if (!wkIsolation.defRow.hidden) body.defaultLevel = wkIsolation.def.value;
      const s = (await api.wkSaveIsolation(body)) || {};
      wkIsolation.def.value = s.defaultLevel || "";
      wkIsolation.min.value = s.companyMin || "";
      showToast(L("settings.saved"));
    } catch (e) {
      showToast(e.message, true);
    }
  });
}

async function loadWkBasic() {
  const p = await api.getPersonalWorkers();
  const s = (p && p.data) || {};
  wkBasic.local.checked = s.localAllowed !== false;
  wkBasic.personal.checked = !!s.allowed;
  wkBasic.wait.value = s.offlineWaitMinutes ?? "";
  wkBasic.defaultRun.value = s.defaultRunOn === "my_computer" ? "my_computer" : "cloud";
  wkBasic.companyPays.checked = s.companyPays !== false;
}

wkBasic.save.addEventListener("click", async () => {
  try {
    const res = await api.putPersonalWorkers({
      localAllowed: wkBasic.local.checked,
      allowed: wkBasic.personal.checked,
      offlineWaitMinutes: wkBasic.wait.value === "" ? null : Number(wkBasic.wait.value),
      defaultRunOn: wkBasic.defaultRun.value,
      companyPays: wkBasic.companyPays.checked,
    });
    if (!res || !res.data) throw new Error((res && res.message) || "no data");
    await loadWkBasic();
    showToast(L("settings.saved"));
  } catch (e) {
    showToast(e.message, true);
  }
});

// ---------- loading: Worker settings (any company admin), and (the operator's) Workers and tokens ----------

async function loadWorkerSettings() {
  try { await loadWkBasic(); } catch (e) { showToast(e.message, true); }
  try {
    const access = await kbJson(await api.wkAccess());
    await loadWkIsolation(!!(access && access.manageable));
  } catch (e) {
    showToast(e.message, true);
  }
}

function wkSetAccess(manages) {
  const nav = document.getElementById("navWorkerTokens");
  if (nav) nav.hidden = !manages;
}

async function loadWorkers() {
  // The machine list is read for company admins, managed by the platform operator only (it registers and changes
  // Workers).
  try {
    const access = await kbJson(await api.wkAccess());
    const manages = !!(access && access.manageable);
    wkSetAccess(manages);
    wkEl.manage.hidden = false;
    renderWorkers(await kbJson(await api.wkList()), manages);
  } catch (e) {
    showToast(e.message, true);
  }
}

async function loadWorkerTokens() {
  try {
    const access = await kbJson(await api.wkAccess());
    const manages = !!(access && access.manageable);
    wkSetAccess(manages);
    wkEl.add.hidden = !manages;
    wkEl.tokensManage.hidden = !manages;
    wkEl.tokenOnly.hidden = manages;
    if (manages) renderTokens(await kbJson(await api.wkTokens()));
  } catch (e) {
    showToast(e.message, true);
  }
}

// ---------- the Workers ----------

function renderWorkers(workers, manageable) {
  wkEl.empty.hidden = workers.length > 0;
  wkEl.rows.replaceChildren(...workers.map(w => wkRow(w, manageable)));
}

function wkRow(w, manageable) {
  const tr = document.createElement("tr");
  const name = document.createElement("td");
  const b = document.createElement("b");
  b.textContent = w.name;
  name.appendChild(b);
  const about = document.createElement("div");
  about.className = "wk-labels";
  about.textContent = [L("wk.kind." + w.kind), w.id ? L("wk.workerId", { id: w.id }) : "",
    w.owner ? L("wk.owner", { owner: w.owner }) : "", w.version ? "v" + w.version : ""].filter(Boolean).join(" · ");
  name.appendChild(about);
  const status = document.createElement("td");
  const dot = document.createElement("span");
  dot.className = "wk-dot" + (w.online ? " is-on" : "");
  status.append(dot, document.createTextNode(L(w.online ? "wk.online" : "wk.offline")));
  if (!w.online && w.id === "embedded") status.appendChild(wkTip("wk.embeddedOfflineTip"));
  if (w.state === "DRAINING") {
    const s = document.createElement("div");
    s.className = "wk-labels";
    s.textContent = L("wk.status.DRAINING");
    status.appendChild(s);
  }
  const refused = wkInfo(w).refused;
  if (!w.online && refused) {
    const why = document.createElement("div");
    why.className = "wk-labels wk-refused";
    why.textContent = String(refused);
    status.appendChild(why);
  }
  if (w.online) {
    const load = document.createElement("div");
    load.className = "wk-labels";
    load.textContent = w.capacity > 0 ? L("wk.loadOf", { running: w.running, capacity: w.capacity })
      : L("wk.load", { running: w.running });
    status.appendChild(load);
    const machine = wkLoad(w.load);
    if (machine) {
      const m = document.createElement("div");
      m.className = "wk-labels";
      m.textContent = machine;
      status.appendChild(m);
    }
  }
  const machine = document.createElement("td");
  machine.textContent = wkMachine(w);
  const iso = document.createElement("div");
  iso.className = "wk-labels";
  const supported = Array.isArray(w.supported) ? w.supported : [];
  iso.textContent = L("wk.isolationCanRun", { levels: supported.length ? supported.join(", ") : "—" });
  machine.appendChild(iso);
  if (manageable) {
    const sel = document.createElement("select");
    sel.className = "wk-iso-select";
    const follow = new Option(L("wk.isolationFollowDefault"), "");
    sel.append(follow);
    ["none", "bwrap", "docker", "gvisor", "microvm"].forEach(lv => sel.append(new Option(lv, lv)));
    sel.value = w.desiredIsolation || "";
    sel.addEventListener("change", () => wkChange(() => api.wkSetWorkerIsolation(w.id, sel.value || null)));
    machine.appendChild(sel);
  } else if (w.desiredIsolation) {
    const d = document.createElement("div");
    d.className = "wk-labels";
    d.textContent = L("wk.isolationDesired") + ": " + w.desiredIsolation;
    machine.appendChild(d);
  }
  const seen = document.createElement("td");
  seen.textContent = w.lastSeenAt ? relativeTime(w.lastSeenAt) : L("wk.never");
  const actions = document.createElement("td");
  actions.className = "ctable__actions-col";
  const acts = document.createElement("div");
  acts.className = "cell-actions";
  if (manageable) {
    if (w.state === "DRAINING") {
      acts.appendChild(wkButton("wk.enable", () => wkChange(() => api.wkEnable(w.id))));
    } else {
      acts.appendChild(wkButton("wk.disable", () => wkDisable(w)));
    }
    acts.appendChild(wkButton("wk.delete", () => wkDeleteWorker(w), true));
  }
  acts.appendChild(linkBtn(L("wk.cliBtn"), () => openWorkerCli(w), "link-btn--muted"));
  actions.appendChild(acts);
  tr.append(name, status, machine, seen, actions);
  return tr;
}

/** What it reported: its system, its CLIs and their versions, other programs, how its runs are kept apart. */
function wkMachine(w) {
  const r = wkInfo(w);
  const parts = [];
  if (r.os) parts.push(String(r.os));
  if (Array.isArray(r.clis) && r.clis.length) {
    const versions = r.cliVersions && typeof r.cliVersions === "object" ? r.cliVersions : {};
    parts.push(r.clis.map(c => versions[c] ? c + " " + versions[c] : c).join(", "));
  }
  if (Array.isArray(r.programs) && r.programs.length) parts.push(r.programs.join(", "));
  if (w.isolation) parts.push(w.isolation === "none" ? L("wk.isolation.none") : String(w.isolation));
  return parts.join(" · ") || "—";
}

/** Its machine's load in its last heartbeat: CPU, memory in use, disk left where its workspaces are. */
function wkLoad(load) {
  if (!load) return "";
  const gb = n => (n / 1073741824).toFixed(n >= 10 * 1073741824 ? 0 : 1);
  const parts = [];
  if (typeof load.cpu === "number") parts.push(L("wk.cpu", { pct: Math.round(load.cpu * 100) }));
  if (load.memoryTotal) parts.push(L("wk.memory", { used: gb(load.memoryTotal - (load.memoryFree || 0)), total: gb(load.memoryTotal) }));
  if (load.diskTotal) parts.push(L("wk.disk", { free: gb(load.diskFree || 0) }));
  return parts.join(" · ");
}

/** What the Worker reported about itself (its info JSON); {} when there's none or it doesn't parse. */
function wkInfo(w) {
  try { return (w.info && JSON.parse(w.info)) || {}; } catch (e) { return {}; }
}

/** Runs a token/Worker change; a refusal (say, tasks still running) is shown, not swallowed. */
async function wkChange(fn, reload) {
  try {
    await fn();
    await (reload || loadWorkers)();
  } catch (e) {
    showToast(e.message, true);
  }
}

// ---------- a Worker's CLIs ----------

const wkCli = {
  drawer: document.getElementById("wkCliDrawer"),
  title: document.getElementById("wkCliTitle"),
  rows: document.getElementById("wkCliRows"),
  empty: document.getElementById("wkCliEmpty"),
};
let wkCliLatest = null; // cli → latest published version, asked once per page load

/** What the Worker reported installed: each CLI, its version, beside the latest published one. */
async function openWorkerCli(w) {
  const info = wkInfo(w);
  const clis = (Array.isArray(info.clis) ? info.clis : []).filter(c => c !== "git");
  const versions = info.cliVersions && typeof info.cliVersions === "object" ? info.cliVersions : {};
  wkCli.title.textContent = L("wk.cliTitle", { name: w.name });
  wkCli.empty.hidden = clis.length > 0;
  wkCli.drawer.hidden = false;
  renderWorkerCli(clis, versions, wkCliLatest || {});
  if (!wkCliLatest) {
    try {
      wkCliLatest = (await kbJson(await fetch("/api/v1/workers/cli-latest"))) || {};
    } catch (e) {
      wkCliLatest = {};
    }
    if (!wkCli.drawer.hidden) renderWorkerCli(clis, versions, wkCliLatest);
  }
}

function renderWorkerCli(clis, versions, latest) {
  wkCli.rows.replaceChildren(...clis.map(c => {
    const tr = document.createElement("tr");
    const name = document.createElement("td");
    const code = document.createElement("code");
    code.textContent = c;
    name.appendChild(code);
    const cur = document.createElement("td");
    cur.textContent = versions[c] || "—";
    const last = document.createElement("td");
    const newest = latest[c];
    last.textContent = newest || "—";
    if (newest && versions[c] && wkNewer(newest, versions[c])) {
      last.classList.add("wk-cli-outdated");
      last.textContent = newest;
      const tag = document.createElement("span");
      tag.className = "wk-cli-new";
      tag.textContent = L("wk.cliUpdate");
      last.appendChild(tag);
    }
    tr.append(name, cur, last);
    return tr;
  }));
}

/** Whether published {@code latest} is a newer dotted-number version than the installed {@code current}. */
function wkNewer(latest, current) {
  const a = String(latest).split(".").map(Number);
  const b = String(current).split(".").map(Number);
  for (let i = 0; i < Math.max(a.length, b.length); i++) {
    const x = a[i] || 0, y = b[i] || 0;
    if (x !== y) return x > y;
  }
  return false;
}

function closeWorkerCli() { wkCli.drawer.hidden = true; }
wkCli.drawer?.querySelectorAll("[data-close]").forEach(x => x.addEventListener("click", closeWorkerCli));
document.addEventListener("keydown", e => { if (e.key === "Escape" && !wkCli.drawer.hidden) closeWorkerCli(); });

function wkButton(key, onClick, danger) {
  const btn = document.createElement("button");
  btn.type = "button";
  btn.className = "btn btn--sm" + (danger ? " btn--danger" : "");
  btn.textContent = L(key);
  btn.addEventListener("click", onClick);
  return btn;
}

function wkTip(key) {
  const tip = document.createElement("span");
  tip.className = "tip";
  tip.tabIndex = 0;
  tip.setAttribute("role", "button");
  tip.setAttribute("aria-label", "?");
  const bubble = document.createElement("span");
  bubble.className = "tip__bubble";
  bubble.setAttribute("role", "tooltip");
  bubble.textContent = L(key);
  tip.append("?", bubble);
  return tip;
}

/** No new tasks; what it runs goes on (a run there is never taken from it). */
function wkDisable(w) {
  kbOpenModal({
    title: L("wk.disableTitle", { name: w.name }), submit: L("wk.disable"), message: L("wk.disableMsg"),
    action: async () => { await api.wkDisable(w.id); loadWorkers(); },
  });
}

/** Off the list; the server refuses while it still runs anything (say so, with what to do). */
function wkDeleteWorker(w) {
  kbOpenModal({
    title: L("wk.deleteWorkerTitle", { name: w.name }), submit: L("wk.delete"), danger: true,
    message: L("wk.deleteWorkerMsg"),
    action: async () => { await api.wkDeleteWorker(w.id); loadWorkers(); },
  });
}

// ---------- the registration tokens ----------

function renderTokens(tokens) {
  wkEl.tokensEmpty.hidden = tokens.length > 0;
  wkEl.tokenRows.replaceChildren(...tokens.map(wkTokenRow));
}

function wkTokenRow(t) {
  const tr = document.createElement("tr");
  if (t.disabled) tr.classList.add("is-disabled");
  const name = document.createElement("td");
  const b = document.createElement("b");
  b.textContent = t.name;
  name.appendChild(b);
  const creator = document.createElement("td");
  creator.textContent = t.createdBy || "—";
  const status = document.createElement("td");
  const dot = document.createElement("span");
  dot.className = "wk-dot" + (t.disabled ? "" : " is-on");
  status.append(dot, document.createTextNode(L(t.disabled ? "wk.tokenOff" : "wk.tokenOn")));
  const created = document.createElement("td");
  created.textContent = t.createdAt ? new Date(t.createdAt).toLocaleString() : "—";
  const used = document.createElement("td");
  used.textContent = t.lastUsedAt ? relativeTime(t.lastUsedAt) : L("wk.neverUsed");
  const actions = document.createElement("td");
  actions.className = "ctable__actions-col";
  const tacts = document.createElement("div");
  tacts.className = "cell-actions";
  tacts.appendChild(wkButton("wk.rename", () => wkRenameToken(t)));
  tacts.appendChild(wkButton(t.disabled ? "wk.enable" : "wk.disable",
    () => wkChange(() => api.wkUpdateToken(t.id, { disabled: !t.disabled }), loadWorkerTokens)));
  tacts.appendChild(wkButton("wk.delete", () => wkDeleteToken(t), true));
  actions.appendChild(tacts);
  tr.append(name, status, creator, created, used, actions);
  return tr;
}

/** Only the name changes (the token can't: make another one instead). */
function wkRenameToken(t) {
  kbOpenModal({
    title: L("wk.renameTitle"), submit: L("common.save"), name: t.name, nameLabel: L("wk.tokenName"),
    action: async () => {
      const value = kel.nameInput.value.trim();
      if (!value) throw new Error(L("wk.tokenName"));
      await api.wkUpdateToken(t.id, { name: value, disabled: t.disabled });
      loadWorkerTokens();
    },
  });
}

function wkDeleteToken(t) {
  kbOpenModal({
    title: L("wk.deleteTokenTitle", { name: t.name }), submit: L("wk.delete"), danger: true,
    message: L("wk.deleteTokenMsg"),
    action: async () => { await api.wkDeleteToken(t.id); loadWorkerTokens(); },
  });
}

wkEl.add.addEventListener("click", () => {
  kbOpenModal({
    title: L("wk.addTitle"), submit: L("wk.create"), message: L("wk.addMsg"), name: "", nameLabel: L("wk.tokenName"),
    action: async () => {
      const made = await api.wkNewToken({ name: kel.nameInput.value.trim() });
      wkShowCommand(made.token);
    },
  });
});

/** The one time a token is seen: in the lines that go into a Worker's config/worker.env. */
function wkShowCommand(token) {
  wkEl.cmd.textContent = "# " + L("wk.cmdEnv") + "\n"
    + "SUPERAGENT_CONTROL_URL=" + location.origin + "\n"
    + "SUPERAGENT_WORKER_TOKEN=" + token + "\n"
    + "# " + L("wk.cmdStart");
  wkEl.created.hidden = false;
  loadWorkerTokens();
}

wkEl.copy.addEventListener("click", async () => {
  try {
    await navigator.clipboard.writeText(wkEl.cmd.textContent);
    showToast(L("wk.copied"));
  } catch (e) {
    showToast(L("wk.copyFailed"), true);
  }
});

wkEl.done.addEventListener("click", () => {
  wkEl.cmd.textContent = ""; // gone from the page as well
  wkEl.created.hidden = true;
});

// ---------- My computer: the employee's own computers as personal Workers (v0.4 §7) ----------

Object.assign(api, {
  mcList: () => fetch("/api/v1/my-computers"),
  mcTokens: () => fetch("/api/v1/my-computers/tokens"),
  mcNewToken: body => kbPost("/api/v1/my-computers/tokens", body),
  mcDeleteToken: id => fetch("/api/v1/my-computers/tokens/" + encodeURIComponent(id),
    { method: "DELETE" }).then(kbJson),
  mcRemove: id => fetch("/api/v1/my-computers/" + encodeURIComponent(id), { method: "DELETE" }),
});

const mcEl = {
  off: document.getElementById("mcOff"),
  cmd: document.getElementById("mcCmd"),
  download: document.getElementById("mcDownload"),
  noProgram: document.getElementById("mcNoProgram"),
  dirs: document.getElementById("mcDirs"),
  os: document.getElementById("mcOs"),
  auto: document.getElementById("mcAuto"),
  autoRow: document.getElementById("mcAutoRow"),
  copy: document.getElementById("mcCopy"),
  table: document.getElementById("mcTable"),
  rows: document.getElementById("mcRows"),
  empty: document.getElementById("mcEmpty"),
  tokenAdd: document.getElementById("mcTokenAdd"),
  tokenNew: document.getElementById("mcTokenNew"),
  tokenValue: document.getElementById("mcTokenValue"),
  tokenCopy: document.getElementById("mcTokenCopy"),
  tokenDone: document.getElementById("mcTokenDone"),
  tokenTable: document.getElementById("mcTokenTable"),
  tokenRows: document.getElementById("mcTokenRows"),
  tokensEmpty: document.getElementById("mcTokensEmpty"),
  guideTokenNew: document.getElementById("mcGuideTokenNew"),
  tokenState: document.getElementById("mcTokenState"),
};

let mcOptions = {};
let mcWanted = [];
let mcDownloadable = false;
let mcControlUrl = location.origin;
let mcCode = null; // the token made in this page view: the Setup guide command includes it
let mcCodeId = null;
let mcShownTokenId = null; // the token in Settings' "copy it now" panel

async function loadMyComputers() {
  try {
    const d = await kbJson(await api.mcList());
    mcEl.off.hidden = d.allowed;
    const local = document.getElementById("mcLocal");
    if (local) {
      local.hidden = false;
      local.textContent = d.localAllowed === false
        ? L("mc.localOff") : (d.localOnline ? L("mc.localOn") : L("mc.localWaiting"));
    }
    const mine = d.computers || [];
    mcEl.table.hidden = mine.length === 0;
    mcEl.empty.hidden = mine.length > 0 || !d.allowed;
    mcOptions = d.options || {};
    mcWanted = d.clis || [];
    mcDownloadable = !!d.downloadable;
    mcControlUrl = d.controlUrl || location.origin;
    mcEl.rows.replaceChildren(...mine.map(mcCard));
    showMcWait(d);
    mcEl.tokenAdd.hidden = !d.allowed;
    mcEl.guideTokenNew.hidden = !d.allowed;
    mcEl.download.hidden = !d.allowed || !mcDownloadable;
    mcEl.noProgram.hidden = !d.allowed || mcDownloadable;
    mcShowCommand();
    loadMcTokens();
  } catch (e) {
    showToast(e.message, true);
  }
}

/** What the computer lacks of what runs need (the company's CLIs, git), each with how to install it. */
function mcMissing(w) {
  let r = {};
  try { r = JSON.parse(w.info || "{}") || {}; } catch (e) { r = {}; }
  if (!Array.isArray(r.clis)) return null; // not reported yet
  const lacks = mcWanted.filter(c => !r.clis.includes(c.cli));
  const box = document.createElement("div");
  box.className = "mc-missing";
  if (!lacks.length) {
    box.textContent = L("mc.allClis");
    return box;
  }
  const head = document.createElement("div");
  head.textContent = L("mc.lacks", { list: lacks.map(c => c.name).join("、") });
  box.appendChild(head);
  lacks.forEach(c => {
    const line = document.createElement("code");
    line.textContent = c.install || L("mc.installGit");
    box.appendChild(line);
  });
  return box;
}

/** The one line that starts the Worker on the employee's computer, for its system. */
function mcCommand() {
  const dirs = mcEl.dirs.value.trim();
  const token = mcCode || L("mc.tokenPlaceholder");
  if (mcEl.os.value === "windows") {
    return "cd $HOME\\Downloads; "
      + "$env:SUPERAGENT_WORKER_TOKEN=\"" + token + "\"; "
      + (dirs ? "$env:SUPERAGENT_ALLOWED_DIRS=\"" + dirs.replace(/"/g, "") + "\"; " : "")
      + "$env:SUPERAGENT_CONTROL_URL=\"" + mcControlUrl + "\"; "
      + "java -jar superagent-worker.jar --data-dir \"$HOME\\.superagent-worker\""
      // Kept in the data directory and started by Windows at sign-in with javaw: no window, back after a reboot.
      + (mcEl.auto.checked ? " --autostart on" : "");
  }
  const q = s => "'" + s.replace(/'/g, "'\\''") + "'";
  return "cd ~/Downloads && "
    + "SUPERAGENT_WORKER_TOKEN=" + token + " "
    + (dirs ? "SUPERAGENT_ALLOWED_DIRS=" + q(dirs) + " " : "")
    + "SUPERAGENT_CONTROL_URL=" + q(mcControlUrl) + " "
    + "java -jar superagent-worker.jar --data-dir ~/.superagent-worker";
}

function mcShowCommand() {
  mcEl.autoRow.hidden = mcEl.os.value !== "windows";
  mcEl.cmd.textContent = mcCommand();
  if (mcEl.tokenState) mcEl.tokenState.textContent = L(mcCode ? "mc.tokenStateReady" : "mc.tokenStateNone");
}
mcEl.auto.addEventListener("change", mcShowCommand);
mcEl.dirs.addEventListener("input", mcShowCommand);
mcEl.os.addEventListener("change", mcShowCommand);
mcEl.os.value = /win/i.test(navigator.platform || navigator.userAgent) ? "windows" : "unix";
mcShowCommand();

mcEl.copy.addEventListener("click", async () => {
  try {
    await navigator.clipboard.writeText(mcEl.cmd.textContent);
    showToast(L("wk.copied"));
  } catch (e) {
    showToast(L("wk.copyFailed"), true);
  }
});

/** The employee's long-lived Worker tokens: never the tokens themselves, only what was made when. */
async function loadMcTokens() {
  try {
    const list = (await kbJson(await api.mcTokens())) || [];
    mcEl.tokenTable.hidden = list.length === 0;
    mcEl.tokensEmpty.hidden = list.length > 0;
    mcEl.tokenRows.replaceChildren(...list.map(mcTokenRow));
  } catch (e) { /* keep what is shown */ }
}

function mcTokenRow(t) {
  const tr = document.createElement("tr");
  const name = mcNode("td");
  name.appendChild(mcNode("b", "", t.name));
  const created = mcNode("td", "", t.createdAt ? formatDateTime(t.createdAt) : "—");
  const used = mcNode("td", "", t.lastUsedAt ? relativeTime(t.lastUsedAt) : L("wk.neverUsed"));
  const actions = mcNode("td", "ctable__actions-col");
  const acts = mcNode("div", "cell-actions");
  const del = mcNode("button", "link-btn link-btn--danger", L("wk.delete"));
  del.type = "button";
  del.addEventListener("click", () => mcDeleteToken(t));
  acts.appendChild(del);
  actions.appendChild(acts);
  tr.append(name, created, used, actions);
  return tr;
}

function mcNewToken() {
  kbOpenModal({
    title: L("mc.tokenAddTitle"), submit: L("wk.create"), message: L("mc.tokenAddMsg"),
    name: "", nameLabel: L("mc.tokenName"),
    action: async () => {
      const made = await api.mcNewToken({ name: kel.nameInput.value.trim() });
      mcTokenMade(made);
    },
  });
}

/** The one time a token is seen: in the Settings panel, and already in the Setup guide's command. */
function mcTokenMade(made) {
  mcCode = made.token;
  mcCodeId = made.id;
  mcShownTokenId = made.id;
  mcEl.tokenValue.textContent = made.token;
  mcEl.tokenNew.hidden = false;
  mcShowCommand();
  loadMcTokens();
}

function mcDeleteToken(t) {
  kbOpenModal({
    title: L("mc.deleteTokenTitle", { name: t.name }), submit: L("wk.delete"), danger: true,
    message: L("mc.deleteTokenMsg"),
    action: async () => {
      await api.mcDeleteToken(t.id);
      if (mcShownTokenId === t.id) {
        mcShownTokenId = null;
        mcEl.tokenValue.textContent = "";
        mcEl.tokenNew.hidden = true;
      }
      if (mcCodeId === t.id) {
        mcCode = null;
        mcCodeId = null;
        mcShowCommand();
      }
      loadMcTokens();
    },
  });
}

mcEl.tokenAdd.addEventListener("click", mcNewToken);
mcEl.guideTokenNew.addEventListener("click", mcNewToken);
mcEl.tokenCopy.addEventListener("click", async () => {
  try {
    await navigator.clipboard.writeText(mcEl.tokenValue.textContent);
    showToast(L("wk.copied"));
  } catch (e) {
    showToast(L("wk.copyFailed"), true);
  }
});
mcEl.tokenDone.addEventListener("click", () => {
  mcShownTokenId = null;
  mcEl.tokenValue.textContent = "";
  mcEl.tokenNew.hidden = true;
});

/** One of my computers as a card: who and how it is up top, what it has and my settings for it below. */
function mcCard(w) {
  const info = wkInfo(w);
  const card = mcNode("article", "mc-card");
  const head = mcNode("header", "mc-card__head");
  const dot = mcNode("span", "wk-dot" + (w.online ? " is-on" : ""));
  const title = mcNode("div", "mc-card__title");
  title.append(mcNode("b", "", w.name), mcNode("span", "mc-card__meta", [L("wk.kind." + w.kind), w.version ? "v" + w.version : "",
    info.os ? String(info.os) : "", w.isolation ? (w.isolation === "none" ? L("wk.isolation.none") : String(w.isolation)) : ""]
    .filter(Boolean).join(" · ")));
  const status = mcNode("div", "mc-card__status");
  const now = [L(w.online ? "wk.online" : "wk.offline")];
  if (w.online) now.push(w.capacity > 0 ? L("wk.loadOf", { running: w.running, capacity: w.capacity }) : L("wk.load", { running: w.running }));
  now.push(w.lastSeenAt ? relativeTime(w.lastSeenAt) : L("wk.never"));
  status.appendChild(mcNode("div", "", now.join(" · ")));
  const more = [];
  if (w.state === "DRAINING" || w.state === "REVOKED") more.push(L("wk.status." + w.state));
  if (w.online && wkLoad(w.load)) more.push(wkLoad(w.load));
  if (w.online && w.load && w.load.idle != null) more.push(L(w.load.idle ? "mc.idleNow" : "mc.inUseNow"));
  if (more.length) status.appendChild(mcNode("div", "mc-card__sub", more.join(" · ")));
  if (!w.online && info.refused) status.appendChild(mcNode("div", "mc-card__sub wk-refused", String(info.refused)));
  head.append(dot, title, status, wkButton("mc.remove", () => kbOpenModal({
    title: L("mc.removeTitle", { name: w.name }), submit: L("mc.remove"), danger: true, message: L("mc.removeMsg"),
    action: async () => {
      const res = await api.mcRemove(w.id);
      if (!res.ok) throw new Error((await res.json().catch(() => ({}))).message || res.statusText);
      loadMyComputers();
    },
  }), true));
  const body = mcNode("div", "mc-card__body");
  body.append(mcTools(w, info), mcChoices(w, mcOptions[w.id] || { idleOnly: false, maxRuns: null }));
  card.append(head, body);
  return card;
}

function mcNode(tag, cls, text) {
  const n = document.createElement(tag);
  if (cls) n.className = cls;
  if (text != null) n.textContent = text;
  return n;
}

/** Its CLIs (with versions) and other programs as chips, then what it still lacks and how to install it. */
function mcTools(w, info) {
  const sec = mcNode("section", "mc-sec");
  sec.appendChild(mcNode("h4", "mc-sec__title", L("mc.secTools")));
  const chips = mcNode("div", "mc-chips");
  const versions = info.cliVersions && typeof info.cliVersions === "object" ? info.cliVersions : {};
  (Array.isArray(info.clis) ? info.clis : []).forEach(c => {
    const chip = mcNode("span", "mc-chip", c);
    if (versions[c]) chip.appendChild(mcNode("small", "", versions[c]));
    chips.appendChild(chip);
  });
  (Array.isArray(info.programs) ? info.programs : []).forEach(p => chips.appendChild(mcNode("span", "mc-chip mc-chip--plain", p)));
  if (!chips.childElementCount) chips.appendChild(mcNode("span", "mc-card__sub", "—"));
  sec.appendChild(chips);
  const missing = mcMissing(w);
  if (missing) sec.appendChild(missing);
  return sec;
}

// ---------- Where I run an agent: the cloud or my own computer (v0.4 §7) ----------

const runOnEl = { btn: document.getElementById("runOnBtn"), label: document.getElementById("runOnLabel") };
let runOnAgent = null;
let runOnNow = "cloud";

function showRunOn(d) {
  runOnNow = d.runOn;
  runOnEl.btn.hidden = !d.allowed;
  runOnEl.label.textContent = L(d.runOn === "my_computer" ? "runon.mine" : "runon.cloud");
}

async function loadRunOn(agentId) {
  runOnAgent = agentId;
  runOnEl.btn.hidden = true;
  try {
    const d = await kbJson(await fetch("/api/v1/agents/" + encodeURIComponent(agentId) + "/run-location"));
    if (runOnAgent === agentId) showRunOn(d);
  } catch (e) { /* stays hidden: the cloud */ }
}

runOnEl.btn.addEventListener("click", async () => {
  if (!runOnAgent) return;
  const next = runOnNow === "my_computer" ? "cloud" : "my_computer";
  try {
    const d = await kbJson(await fetch("/api/v1/agents/" + encodeURIComponent(runOnAgent) + "/run-location", {
      method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ runOn: next }),
    }));
    showRunOn(d);
    showToast(L(d.runOn === "my_computer" ? "runon.toMine" : "runon.toCloud"));
  } catch (e) {
    showToast(e.message, true);
  }
});

/** The person's computer is offline for this agent: offer to run it in the cloud and send the message again. */
function offerCloud(message) {
  kbOpenModal({
    title: L("runon.offlineTitle"), submit: L("runon.toCloudAndSend"), message: message,
    action: async () => {
      const d = await kbJson(await fetch("/api/v1/agents/" + encodeURIComponent(runOnAgent) + "/run-location", {
        method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ runOn: "cloud" }),
      }));
      showRunOn(d);
      setTimeout(() => document.getElementById("composer").requestSubmit(), 0); // the text was given back to the box
    },
  });
}

// How long my tasks wait for my computer before running in the cloud: mine, or the company's.
const mcWait = { input: document.getElementById("mcWait"), save: document.getElementById("mcWaitSave"),
  row: document.getElementById("mcWaitRow") };

function showMcWait(d) {
  mcWait.row.hidden = !d.allowed;
  mcWait.input.value = d.offlineWaitMinutes == null ? "" : d.offlineWaitMinutes;
  mcWait.input.placeholder = L("mc.waitCompany", { minutes: d.companyOfflineWaitMinutes });
}

mcWait.save.addEventListener("click", async () => {
  const v = mcWait.input.value.trim();
  try {
    const d = await kbJson(await fetch("/api/v1/my-computers/offline-wait", {
      method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ minutes: v === "" ? null : Number(v) }),
    }));
    showMcWait(d);
    showToast(L("settings.saved"));
  } catch (e) {
    showToast(e.message, true);
  }
});

/** My settings for it, saved on change: only while idle, at most how many at once, the review model; its folders. */
function mcChoices(w, o) {
  const info = wkInfo(w);
  const sec = mcNode("section", "mc-sec");
  sec.appendChild(mcNode("h4", "mc-sec__title", L("mc.secSettings")));
  const form = mcNode("div", "mc-form");
  const row = (label, control, hint) => {
    const l = mcNode("div", "mc-form__label", label.replace(/[:：]\s*$/, ""));
    const c = mcNode("div", "mc-form__control");
    c.appendChild(control);
    if (hint) c.appendChild(mcNode("div", "mc-card__sub", hint));
    form.append(l, c);
    return [l, c];
  };
  const idleOn = document.createElement("input");
  idleOn.type = "checkbox";
  idleOn.checked = !!o.idleOnly;
  idleOn.disabled = info.idleKnown === false && !o.idleOnly;
  const idle = mcNode("label", "check-field");
  idle.append(idleOn, mcNode("span", "", L("mc.idleOnlyShort")));
  row(L("mc.idleLabel"), idle, info.idleKnown === false ? L("mc.idleUnknown").replace(/^[\s（(]+|[）)]\s*$/g, "") : null);
  const maxIn = document.createElement("input");
  maxIn.type = "number";
  maxIn.min = "1";
  maxIn.max = "64";
  maxIn.className = "mc-input mc-input--num";
  maxIn.value = o.maxRuns == null ? "" : o.maxRuns;
  maxIn.placeholder = L("mc.maxAuto");
  row(L("mc.maxRuns"), maxIn);
  // A review there switches to another model its account lists: automatically, or the one chosen here.
  const models = Array.isArray(o.models) ? o.models : [];
  const reviewIn = document.createElement("select");
  reviewIn.className = "mc-input";
  reviewIn.appendChild(new Option(L("mc.reviewAuto"), ""));
  models.forEach(m => reviewIn.appendChild(new Option(m, m)));
  reviewIn.value = o.reviewModel && models.includes(o.reviewModel) ? o.reviewModel : "";
  if (models.length) row(L("mc.reviewModel"), reviewIn);
  const allowed = Array.isArray(info.allowedDirs) ? info.allowedDirs : [];
  const dirs = mcNode("div", "mc-dirs");
  (allowed.length ? allowed : ["—"]).forEach(d => {
    // Long paths break after a separator, never inside a folder's name.
    const code = mcNode("code");
    d.split(/(?<=[\\/])/).forEach((part, i) => {
      if (i) code.appendChild(document.createElement("wbr"));
      code.appendChild(document.createTextNode(part));
    });
    code.title = d;
    dirs.appendChild(code);
  });
  if (info.allowedDirsFile) {
    // Added on the computer itself, in this file: the platform can't widen where runs go there.
    const how = mcNode("div", "mc-card__sub", L("mc.allowedDirsFileHint"));
    const file = mcNode("div", "mc-dirs");
    const path = mcNode("code", "", info.allowedDirsFile);
    path.title = info.allowedDirsFile;
    const copy = mcNode("button", "btn btn--ghost btn--sm", L("mc.allowedDirsCopy"));
    copy.type = "button";
    copy.addEventListener("click", async () => {
      try { await navigator.clipboard.writeText(info.allowedDirsFile); showToast(L("wk.copied")); }
      catch (e) { showToast(e.message, true); }
    });
    file.append(path, copy);
    dirs.append(how, file);
    row(L("mc.dirsLabel"), dirs);
  } else {
    row(L("mc.dirsLabel"), dirs, L("mc.allowedDirsHint"));
  }
  const save = async () => {
    try {
      await kbJson(await fetch("/api/v1/my-computers/" + encodeURIComponent(w.id) + "/options", {
        method: "PUT", headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ idleOnly: idleOn.checked, maxRuns: maxIn.value === "" ? null : Number(maxIn.value),
          reviewModel: reviewIn.value }),
      }));
      showToast(L("settings.saved"));
      loadMyComputers();
    } catch (e) {
      showToast(e.message, true);
    }
  };
  idleOn.addEventListener("change", save);
  maxIn.addEventListener("change", save);
  reviewIn.addEventListener("change", save);
  sec.appendChild(form);
  return sec;
}
