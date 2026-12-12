// SuperAgent UI — System Settings → Office suites: the company's app on each office software (Feishu / Lark,
// DingTalk, WeCom), one panel each, with its mark, its settings and its setup guide. Extracted from Integrations,
// where an office suite's credentials shared the table with every other outside system. Administrators only.
// Classic script sharing one global scope with the others; index.html loads it after integrations.js.
"use strict";

const suiteEl = { panels: document.getElementById("suitePanels") };

// Credentials, messages, bindings and compliance are four views of one page; only one shows at a time.
const officeTabBar = document.getElementById("officeTabs");

function showOfficeTab(tab) {
  officeTabBar.querySelectorAll("[data-office-tab]").forEach(button => {
    const on = button.dataset.officeTab === tab;
    button.classList.toggle("is-active", on);
    button.setAttribute("aria-selected", String(on));
  });
  document.querySelectorAll("[data-office-panel]").forEach(panel => {
    panel.hidden = panel.dataset.officePanel !== tab;
  });
}

officeTabBar.addEventListener("click", event => {
  const button = event.target.closest("[data-office-tab]");
  if (button) showOfficeTab(button.dataset.officeTab);
});

/** Simple brand-coloured marks; a new suite's real logo drops in here as another entry. */
const SUITE_MARKS = {
  feishu: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M3 11.5 21 4l-7 16-3.2-6.3z"/><path d="m10.8 13.7 10.2-9.7"/></svg>',
  dingtalk: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M4 4h16v12H9l-5 4z"/><path d="m8.5 9.5 2.2 2.2 4.3-4.3"/></svg>',
  wecom: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M3 5h11v7H7l-4 3z"/><path d="M9 13v2h7l4 3v-9h-4"/></svg>',
};

function suiteLogo(key) {
  const mark = document.createElement("span");
  mark.className = "suite-logo suite-logo--" + key;
  mark.setAttribute("aria-hidden", "true");
  if (SUITE_MARKS[key]) mark.innerHTML = SUITE_MARKS[key]; // our own constant markup
  else mark.textContent = (key || "?").charAt(0).toUpperCase();
  return mark;
}

function suiteState(status) {
  const st = document.createElement("span");
  const ok = status === "ready" || status === "connected";
  st.className = "status" + (ok ? " is-connected" : "") + (status === "error" ? " is-error" : "");
  const dot = document.createElement("span");
  dot.className = "status__dot";
  st.append(dot, document.createTextNode(L("int.state." + status)));
  return st;
}

function suitePanel(i, health) {
  const card = document.createElement("article");
  card.className = "suite-panel";
  card.dataset.key = i.key;

  const head = document.createElement("div");
  head.className = "suite-panel__head";
  const text = document.createElement("div");
  text.className = "suite-panel__text";
  const name = document.createElement("b");
  name.textContent = i.name;
  const desc = document.createElement("small");
  const description = L("int.desc." + i.key);
  if (description !== "int.desc." + i.key) desc.textContent = description;
  text.append(name, desc);
  head.append(suiteLogo(i.key), text, suiteState(integrationState(i)));

  const fields = document.createElement("dl");
  fields.className = "suite-panel__fields";
  i.fields.forEach(f => {
    const dt = document.createElement("dt");
    dt.textContent = f.label;
    const dd = document.createElement("dd");
    const option = (f.options || []).find(o => o.value === f.value);
    dd.textContent = !f.set ? L("int.notSet") : f.secret ? L("int.secretSet") : option ? option.label : f.value;
    if (!f.set) dd.className = "suite-panel__missing";
    fields.append(dt, dd);
  });
  if (i.modes && i.modes.length) {
    const dt = document.createElement("dt");
    dt.textContent = L("int.mode");
    const dd = document.createElement("dd");
    dd.textContent = L("int.mode." + (i.mode || "auto"));
    fields.append(dt, dd);
  }
  if (health) {
    const dt = document.createElement("dt");
    dt.textContent = L("suite.healthLabel");
    const dd = document.createElement("dd");
    const last = health.lastReceivedAt ? new Date(health.lastReceivedAt).toLocaleString() : L("suite.healthNever");
    dd.textContent = L("suite.health", { inbound: health.inbound, outbound: health.outbound, last });
    fields.append(dt, dd);
  }

  const actions = document.createElement("div");
  actions.className = "suite-panel__actions";
  const configure = document.createElement("button");
  configure.type = "button";
  configure.className = "btn btn--primary btn--sm";
  configure.textContent = L("suite.configure");
  configure.addEventListener("click", () => openIntegration(i));
  actions.appendChild(configure);
  if (hasIntegrationGuide(i)) {
    const guide = document.createElement("button");
    guide.type = "button";
    guide.className = "btn btn--sm";
    guide.textContent = L("int.guide");
    guide.addEventListener("click", () => openIntegrationGuide(i));
    actions.appendChild(guide);
  }

  card.append(head, fields, actions);
  return card;
}

async function loadOfficeSuites() {
  let list = [];
  try { list = (await api.listIntegrations()) || []; } catch (e) { showToast(e.message, true); }
  let health = [];
  try { health = (await api.channelHealth()) || []; } catch (e) { /* the page works without counters */ }
  const byChannel = new Map(health.map(h => [h.channel, h]));
  const suites = list.filter(i => i.kind === "suite");
  suiteEl.panels.replaceChildren(...suites.map(i => suitePanel(i, byChannel.get(i.key))));
  if (!suites.length) {
    const empty = document.createElement("p");
    empty.className = "admin__empty";
    empty.textContent = L("suite.empty");
    suiteEl.panels.appendChild(empty);
  }
  await loadChannelAdmin();
}

// ---------- proactive approvals, chat bindings and direct sends ----------
const chanEl = {
  approvals: document.getElementById("channelApprovalRows"),
  approvalsEmpty: document.getElementById("channelApprovalsEmpty"),
  bindings: document.getElementById("channelBindingRows"),
  bindingsEmpty: document.getElementById("channelBindingsEmpty"),
  bindingForm: document.getElementById("channelBindingForm"),
  bindingChannel: document.getElementById("cbChannel"),
  bindingChat: document.getElementById("cbChat"),
  bindingProject: document.getElementById("cbProject"),
  bindingWebhook: document.getElementById("cbWebhook"),
  sendForm: document.getElementById("channelSendForm"),
  sendOwner: document.getElementById("csOwner"),
  sendChannel: document.getElementById("csChannel"),
  sendText: document.getElementById("csText"),
  sendFiles: document.getElementById("csFiles"),
  sendFormat: document.getElementById("csFormat"),
  retentionForm: document.getElementById("channelRetentionForm"),
  retentionDays: document.getElementById("crDays"),
  exportForm: document.getElementById("channelExportForm"),
  exportFrom: document.getElementById("ceFrom"),
  exportTo: document.getElementById("ceTo"),
  exportOwner: document.getElementById("ceOwner"),
  exportHint: document.getElementById("channelExportHint"),
};

Object.assign(api, {
  channelApprovals: () => fetch("/api/v1/admin/channels/approvals").then(kbJson),
  approveChannelMessage: id => fetch("/api/v1/admin/channels/approvals/" + encodeURIComponent(id) + "/approve",
    { method: "PUT" }).then(kbJson),
  rejectChannelMessage: (id, reason) => fetch("/api/v1/admin/channels/approvals/" + encodeURIComponent(id) + "/reject",
    { method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ reason }) }).then(kbJson),
  sendChannelMessage: body => fetch("/api/v1/admin/channels/send",
    { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body) }).then(kbJson),
  channelBindings: () => fetch("/api/v1/admin/channel-chat-bindings").then(kbJson),
  saveChannelBinding: body => fetch("/api/v1/admin/channel-chat-bindings",
    { method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body) }).then(kbJson),
  removeChannelBinding: (channel, chatId) => fetch("/api/v1/admin/channel-chat-bindings?channel="
    + encodeURIComponent(channel) + "&chatId=" + encodeURIComponent(chatId), { method: "DELETE" }).then(kbJson),
  channelRetention: () => fetch("/api/v1/admin/channels/retention").then(kbJson),
  saveChannelRetention: days => fetch("/api/v1/admin/channels/retention",
    { method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ days }) }).then(kbJson),
  channelExport: query => fetch("/api/v1/admin/channels/export?" + query).then(kbJson),
});

const CHANNEL_KEYS = ["feishu", "dingtalk", "wecom", "wechat_mp", "qq_bot", "slack", "wechat_personal", "qq_personal"];

function channelName(key) {
  const label = L("chan.name." + key);
  return label === "chan.name." + key ? key : label;
}

function fillChannelSelect(select) {
  if (!select) return;
  const current = select.value;
  select.replaceChildren(...CHANNEL_KEYS.map(key => {
    const option = document.createElement("option");
    option.value = key;
    option.textContent = channelName(key);
    return option;
  }));
  if (current) select.value = current;
}

function channelRow(head, body, actions) {
  const row = document.createElement("div");
  row.className = "channel-row";
  const text = document.createElement("div");
  text.className = "channel-row__text";
  const title = document.createElement("b");
  title.textContent = head;
  text.appendChild(title);
  if (body) {
    const line = document.createElement("span");
    line.textContent = body;
    text.appendChild(line);
  }
  const box = document.createElement("div");
  box.className = "channel-row__actions";
  box.append(...actions);
  row.append(text, box);
  return row;
}

function smallButton(label, onClick, primary) {
  const button = document.createElement("button");
  button.type = "button";
  button.className = "btn btn--sm" + (primary ? " btn--primary" : "");
  button.textContent = label;
  button.addEventListener("click", onClick);
  return button;
}

async function loadChannelApprovals() {
  let list = [];
  try { list = (await api.channelApprovals()) || []; } catch (e) { showToast(e.message, true); }
  chanEl.approvals.replaceChildren(...list.map(messageRow));
  chanEl.approvalsEmpty.hidden = list.length > 0;
}

function messageRow(m) {
  const attachments = m.attachments ? String(m.attachments).split(",").filter(Boolean).length : 0;
  const detail = (m.body || "") + (attachments ? " · " + L("chan.attachmentCount", { n: attachments }) : "");
  return channelRow(channelName(m.channel) + " · " + m.owner + " · " + new Date(m.createdAt).toLocaleString(),
    detail, [
      smallButton(L("chan.approve"), async () => {
        try { await api.approveChannelMessage(m.id); await loadChannelApprovals(); } catch (e) { showToast(e.message, true); }
      }, true),
      smallButton(L("chan.reject"), async () => {
        try {
          await api.rejectChannelMessage(m.id, L("chan.rejectedByAdmin"));
          await loadChannelApprovals();
        } catch (e) { showToast(e.message, true); }
      }, false),
    ]);
}

async function loadChannelBindings() {
  let list = [];
  try { list = (await api.channelBindings()) || []; } catch (e) { showToast(e.message, true); }
  chanEl.bindings.replaceChildren(...list.map(bindingRow));
  chanEl.bindingsEmpty.hidden = list.length > 0;
}

function bindingRow(b) {
  const webhook = b.robotWebhook ? " · " + L("chan.robotWebhook") : "";
  return channelRow(channelName(b.channel) + " · " + b.externalChatId + " → " + b.projectId + webhook, "",
    [smallButton(L("chan.unbind"), async () => {
      try {
        await api.removeChannelBinding(b.channel, b.externalChatId);
        await loadChannelBindings();
        showToast(L("chan.removed"));
      } catch (e) { showToast(e.message, true); }
    }, false)]);
}

async function loadChannelAdmin() {
  fillChannelSelect(chanEl.bindingChannel);
  fillChannelSelect(chanEl.sendChannel);
  await Promise.all([loadChannelApprovals(), loadChannelBindings(), loadChannelCompliance()]);
}

async function loadChannelCompliance() {
  try {
    const days = await api.channelRetention();
    if (typeof days === "number") chanEl.retentionDays.value = days;
  } catch (e) { /* the rest of the page works without it */ }
}

chanEl.bindingForm.addEventListener("submit", async event => {
  event.preventDefault();
  const chatId = chanEl.bindingChat.value.trim();
  const projectId = chanEl.bindingProject.value.trim();
  if (!chatId || !projectId) {
    showToast(L("chan.needFields"), true);
    return;
  }
  try {
    await api.saveChannelBinding({
      channel: chanEl.bindingChannel.value, chatId, projectId,
      robotWebhook: chanEl.bindingWebhook.value.trim() || null,
    });
    chanEl.bindingChat.value = "";
    chanEl.bindingProject.value = "";
    chanEl.bindingWebhook.value = "";
    await loadChannelBindings();
    showToast(L("chan.bound"));
  } catch (e) { showToast(e.message, true); }
});

chanEl.sendForm.addEventListener("submit", async event => {
  event.preventDefault();
  const owner = chanEl.sendOwner.value.trim();
  const text = chanEl.sendText.value;
  const attachments = chanEl.sendFiles.value.split(",").map(s => s.trim()).filter(Boolean);
  if (!owner || (!text.trim() && !attachments.length)) {
    showToast(L("chan.needFields"), true);
    return;
  }
  try {
    await api.sendChannelMessage({
      owner, channel: chanEl.sendChannel.value, text, attachments,
      format: chanEl.sendFormat.value,
    });
    chanEl.sendText.value = "";
    chanEl.sendFiles.value = "";
    showToast(L("chan.queued"));
  } catch (e) { showToast(e.message, true); }
});

chanEl.retentionForm.addEventListener("submit", async event => {
  event.preventDefault();
  const days = Number(chanEl.retentionDays.value);
  if (!Number.isFinite(days) || days < 1) {
    showToast(L("chan.needFields"), true);
    return;
  }
  try {
    await api.saveChannelRetention(days);
    showToast(L("chan.retentionSaved"));
  } catch (e) { showToast(e.message, true); }
});

chanEl.exportForm.addEventListener("submit", async event => {
  event.preventDefault();
  const from = chanEl.exportFrom.value;
  const to = chanEl.exportTo.value;
  if (!from || !to) {
    showToast(L("chan.needFields"), true);
    return;
  }
  const params = new URLSearchParams({
    from: new Date(from).toISOString(),
    to: new Date(to).toISOString(),
    limit: "5000",
  });
  if (chanEl.exportOwner.value.trim()) params.set("owner", chanEl.exportOwner.value.trim());
  try {
    const rows = (await api.channelExport(params.toString())) || [];
    const blob = new Blob([JSON.stringify(rows, null, 2)], { type: "application/json" });
    const url = URL.createObjectURL(blob);
    const link = document.createElement("a");
    link.href = url;
    link.download = "channel-messages-" + new Date().toISOString().slice(0, 10) + ".json";
    document.body.appendChild(link);
    link.click();
    link.remove();
    URL.revokeObjectURL(url);
    chanEl.exportHint.hidden = false;
    chanEl.exportHint.textContent = L("chan.exported", { n: rows.length });
  } catch (e) { showToast(e.message, true); }
});
