// SuperAgent UI — System settings: notifications and alerts (admin).
// Channels, routes, records, detectors and silences of the unified notify module.
// Classic script sharing one global scope; loaded after settings.js and before automations.js.
"use strict";

const NF = "/api/v1/notifications";
const nfState = { channels: [] };

const nfCall = (url, method = "GET", body) => fetch(NF + url, {
  method, headers: body ? { "Content-Type": "application/json" } : undefined,
  body: body ? JSON.stringify(body) : undefined,
}).then(kbJson);

function nfEl(tag, cls, text) {
  const e = document.createElement(tag);
  if (cls) e.className = cls;
  if (text != null) e.textContent = text;
  return e;
}

function nfTd(...nodes) {
  const td = document.createElement("td");
  nodes.forEach(n => td.append(typeof n === "string" ? document.createTextNode(n) : n));
  return td;
}

function nfButton(label, cls, onClick) {
  const b = nfEl("button", cls, label);
  b.type = "button";
  b.addEventListener("click", onClick);
  return b;
}

// ---------- channels ----------
function nfRenderChannels(list) {
  nfState.channels = list || [];
  const body = document.getElementById("nfChannels");
  body.replaceChildren();
  nfState.channels.forEach(c => {
    const name = nfEl("span", null, c.name);
    if (c.type === "inapp") name.append(nfEl("span", "nf-tag", L("nf.builtin")));
    const status = c.consecutiveFailures > 0
      ? nfEl("span", "nf-state nf-state--bad", L("nf.failing", { n: c.consecutiveFailures }))
      : nfEl("span", "nf-state", L("nf.healthy"));
    if (c.lastError) status.title = c.lastError;
    const actions = document.createElement("td");
    actions.className = "nf-actions";
    actions.append(nfButton(L("nf.test"), "link-btn", async () => {
      try {
        const r = await nfCall("/channels/" + encodeURIComponent(c.id) + "/test", "POST");
        showToast(r && r.ok ? L("nf.testOk") : L("nf.testFailed", { error: (r && r.error) || "" }),
          !(r && r.ok));
      } catch (e) {
        showToast(e.message, true);
      }
    }));
    if (c.type !== "inapp") {
      actions.append(nfButton(L("common.delete"), "link-btn link-btn--muted", async () => {
        if (!window.confirm(L("nf.deleteConfirm", { name: c.name }))) return;
        try {
          await nfCall("/channels/" + encodeURIComponent(c.id), "DELETE");
          await nfLoad();
        } catch (e) {
          showToast(e.message, true);
        }
      }));
    }
    const tr = document.createElement("tr");
    tr.append(nfTd(name), nfTd(L("nf.type." + c.type)), nfTd(c.minSeverity), nfTd(status), actions);
    body.append(tr);
  });
  nfRenderRouteChannels();
}

function nfRenderRouteChannels() {
  const box = document.getElementById("nfRouteChannels");
  box.replaceChildren();
  nfState.channels.forEach(c => {
    const label = document.createElement("label");
    label.className = "nf-check";
    const input = document.createElement("input");
    input.type = "checkbox";
    input.value = c.id;
    label.append(input, nfEl("span", null, c.name + " · " + L("nf.type." + c.type)));
    box.append(label);
  });
  if (nfState.channels.length === 0) box.append(nfEl("span", "field-hint", L("nf.noChannels")));
}

function nfTypeChanged() {
  const type = document.getElementById("nfChannelType").value;
  const email = type === "email";
  const mcp = type === "mcp_tool";
  document.getElementById("nfTargetField").hidden = email || mcp;
  document.getElementById("nfPlatformField").hidden = type !== "im_bot";
  document.getElementById("nfSecretField").hidden = email || mcp || type === "sms" || type === "alertmanager";
  document.getElementById("nfTemplateField").hidden = type !== "sms";
  document.getElementById("nfHeadersField").hidden = type !== "webhook" && type !== "alertmanager";
  document.getElementById("nfEmailFields").hidden = !email;
  document.getElementById("nfMcpFields").hidden = !mcp;
}

async function nfAddChannel() {
  const type = document.getElementById("nfChannelType").value;
  const name = document.getElementById("nfChannelName").value.trim();
  const target = type === "email" ? document.getElementById("nfEmailTo").value.trim()
    : type === "mcp_tool" ? "" : document.getElementById("nfChannelTarget").value.trim();
  const minSeverity = document.getElementById("nfChannelSeverity").value;
  const secret = document.getElementById("nfChannelSecret").value.trim();
  const config = {};
  const rate = Number(document.getElementById("nfChannelRate").value || 0);
  if (rate > 0) config.rateLimitPerMinute = String(rate);
  if (type === "im_bot") {
    config.platform = document.getElementById("nfChannelPlatform").value;
    if (secret) config.secret = secret;
  } else if (type === "webhook") {
    if (secret) config.secret = secret;
    const headers = document.getElementById("nfChannelHeaders").value.trim();
    if (headers) config.headers = headers;
  } else if (type === "alertmanager") {
    const headers = document.getElementById("nfChannelHeaders").value.trim();
    if (headers) config.headers = headers;
  } else if (type === "sms") {
    const template = document.getElementById("nfChannelTemplate").value.trim();
    if (!template) {
      showToast(L("nf.templateRequired"), true);
      return;
    }
    config.template = template;
  } else if (type === "mcp_tool") {
    const connector = document.getElementById("nfMcpConnector").value;
    const tool = document.getElementById("nfMcpTool").value.trim();
    if (!connector || !tool) {
      showToast(L("nf.mcpRequired"), true);
      return;
    }
    config.connector = connector;
    config.tool = tool;
    const args = document.getElementById("nfMcpArgs").value.trim();
    if (args) config.arguments = args;
  } else if (type === "email") {
    const host = document.getElementById("nfEmailHost").value.trim();
    const from = document.getElementById("nfEmailFrom").value.trim();
    if (!host || !from) {
      showToast(L("nf.emailRequired"), true);
      return;
    }
    config.host = host;
    config.from = from;
    const port = document.getElementById("nfEmailPort").value.trim();
    if (port) config.port = port;
    const user = document.getElementById("nfEmailUser").value.trim();
    if (user) config.username = user;
    const password = document.getElementById("nfEmailPassword").value;
    if (password) config.password = password;
    config.starttls = document.getElementById("nfEmailStarttls").checked ? "true" : "false";
    config.ssl = document.getElementById("nfEmailSsl").checked ? "true" : "false";
  }
  if (!target && type !== "sms" && type !== "email" && type !== "mcp_tool") {
    showToast(L("nf.targetRequired"), true);
    return;
  }
  try {
    await nfCall("/channels", "POST", {
      type, name: name || L("nf.type." + type), target, enabled: true, minSeverity, config,
    });
    document.getElementById("nfChannelName").value = "";
    document.getElementById("nfChannelTarget").value = "";
    document.getElementById("nfChannelSecret").value = "";
    document.getElementById("nfChannelHeaders").value = "";
    document.getElementById("nfChannelTemplate").value = "";
    document.getElementById("nfChannelHint").textContent = L("nf.saved");
    await nfLoad();
  } catch (e) {
    showToast(e.message, true);
  }
}

// ---------- routes ----------
function nfRenderRoutes(list) {
  const body = document.getElementById("nfRoutes");
  body.replaceChildren();
  const names = {};
  nfState.channels.forEach(c => { names[c.id] = c.name; });
  (list || []).forEach(r => {
    const bits = [];
    if (r.kind) bits.push(r.kind);
    if (r.source) bits.push(r.source);
    if (r.minSeverity && r.minSeverity !== "info") bits.push("≥ " + r.minSeverity);
    Object.entries(r.labels || {}).forEach(([k, v]) => bits.push(k + "=" + v));
    if (r.repeatMinutes > 0) bits.push(L("nf.repeatEvery", { n: r.repeatMinutes }));
    if (r.groupMinutes > 0) bits.push(L("nf.groupEvery", { n: r.groupMinutes }));
    if ((r.recipients || []).length) bits.push(L("nf.toWhom", { who: r.recipients.join("、") }));
    const channels = (r.channelIds || []).map(id => names[id] || id).join("、") || L("nf.allChannels");
    const actions = document.createElement("td");
    actions.className = "nf-actions";
    actions.append(nfButton(L("common.delete"), "link-btn link-btn--muted", async () => {
      if (!window.confirm(L("nf.deleteConfirm", { name: r.name }))) return;
      try {
        await nfCall("/routes/" + encodeURIComponent(r.id), "DELETE");
        await nfLoad();
      } catch (e) {
        showToast(e.message, true);
      }
    }));
    const tr = document.createElement("tr");
    tr.append(nfTd(r.name), nfTd(bits.length ? bits.join(" · ") : L("nf.any")), nfTd(channels), actions);
    body.append(tr);
  });
  if (!body.children.length) {
    const tr = document.createElement("tr");
    const td = nfTd(L("nf.noRoutes"));
    td.colSpan = 4;
    tr.append(td);
    body.append(tr);
  }
}

function nfParseLabels(text) {
  const labels = {};
  (text || "").split(",").forEach(pair => {
    const i = pair.indexOf("=");
    if (i > 0) labels[pair.slice(0, i).trim()] = pair.slice(i + 1).trim();
  });
  return labels;
}

async function nfAddRoute() {
  const channelIds = Array.from(document.querySelectorAll("#nfRouteChannels input:checked"))
    .map(i => i.value);
  try {
    await nfCall("/routes", "POST", {
      name: document.getElementById("nfRouteName").value.trim() || L("nf.routesTitle"),
      kind: document.getElementById("nfRouteKind").value || null,
      source: document.getElementById("nfRouteSource").value.trim() || null,
      minSeverity: document.getElementById("nfRouteSeverity").value,
      labels: nfParseLabels(document.getElementById("nfRouteLabels").value),
      enabled: true,
      channelIds,
      repeatMinutes: Number(document.getElementById("nfRouteRepeat").value || 0),
      groupMinutes: Number(document.getElementById("nfRouteGroup").value || 0),
      recipients: document.getElementById("nfRouteRecipients").value.split(",").map(s => s.trim()).filter(Boolean),
    });
    document.getElementById("nfRouteRecipients").value = "";
    await nfLoad();
  } catch (e) {
    showToast(e.message, true);
  }
}

// ---------- records ----------
async function nfLoadRecords() {
  const kind = document.getElementById("nfFilterKind").value;
  const status = document.getElementById("nfFilterStatus").value;
  const query = new URLSearchParams();
  if (kind) query.set("kind", kind);
  if (status) query.set("status", status);
  try {
    nfRenderRecords(await nfCall(query.toString() ? "?" + query : ""));
  } catch (e) {
    showToast(e.message, true);
  }
}

function nfRenderRecords(list) {
  const box = document.getElementById("nfRecords");
  box.replaceChildren();
  if (!list || !list.length) {
    box.append(nfEl("p", "field-hint", L("nf.noRecords")));
    return;
  }
  list.forEach(n => {
    const card = nfEl("div", "nf-record");
    const head = nfEl("div", "nf-record__head");
    head.append(nfEl("span", "nf-pill nf-pill--" + n.severity, L("nf.sev." + n.severity)),
      nfEl("strong", null, n.title));
    if (n.count > 1) head.append(nfEl("span", "nf-count", "×" + n.count));
    head.append(nfEl("span", "nf-state" + (n.status === "resolved" ? " nf-state--ok" : ""), L("nf.status." + n.status)));
    if (n.acked) {
      head.append(nfEl("span", "nf-state nf-state--ok",
        L("nf.acked", { time: n.ackAt ? new Date(n.ackAt).toLocaleString() : "" })));
    } else {
      head.append(nfButton(L("nf.ack"), "link-btn", async () => {
        try {
          await nfCall("/" + encodeURIComponent(n.id) + "/ack", "POST");
          await nfLoadRecords();
        } catch (e) {
          showToast(e.message, true);
        }
      }));
    }
    const time = n.kind === "alert" && n.lastAt ? n.lastAt : n.firstAt;
    head.append(nfEl("span", "nf-time", time ? new Date(time).toLocaleString() : ""));
    card.append(head);
    if (n.body) card.append(nfEl("p", "nf-record__body", n.body));
    const meta = nfEl("div", "nf-record__meta");
    meta.append(nfEl("span", null, n.source + (n.recipient ? " → " + n.recipient : "")));
    if (n.fingerprint) meta.append(nfEl("code", null, n.fingerprint));
    card.append(meta);
    const deliveries = nfEl("div", "nf-deliveries");
    (n.deliveries || []).forEach(d => {
      const line = nfEl("div", "nf-delivery");
      const text = d.channelName + " · " + L("nf.delivery." + d.state) + (d.error ? "：" + d.error : "");
      line.append(nfEl("span", null, text));
      if (d.ackAt) {
        line.append(nfEl("span", "nf-acked", L("nf.delivery.acked")));
      } else {
        line.append(nfButton(L("nf.ack"), "link-btn", async () => {
          try {
            await nfCall("/deliveries/" + encodeURIComponent(d.id) + "/ack", "POST");
            await nfLoadRecords();
          } catch (e) {
            showToast(e.message, true);
          }
        }));
      }
      if (d.state === "pending" || d.state === "failed" || d.state === "held") {
        line.append(nfButton(L("nf.retry"), "link-btn", async () => {
          try {
            await nfCall("/deliveries/" + encodeURIComponent(d.id) + "/retry", "POST");
            await nfLoadRecords();
          } catch (e) {
            showToast(e.message, true);
          }
        }));
      }
      deliveries.append(line);
    });
    if (deliveries.children.length) card.append(deliveries);
    box.append(card);
  });
}

// ---------- detectors ----------
function nfRenderDetectors(list) {
  const box = document.getElementById("nfDetectors");
  box.replaceChildren();
  (list || []).forEach(d => {
    const row = nfEl("div", "nf-detector");
    const label = document.createElement("label");
    label.className = "nf-check";
    const on = document.createElement("input");
    on.type = "checkbox";
    on.checked = d.enabled;
    label.append(on, nfEl("strong", null, L("nf.detector." + d.key)));
    const threshold = document.createElement("input");
    threshold.value = d.thresholdJson || "{}";
    threshold.className = "nf-threshold";
    const interval = document.createElement("input");
    interval.type = "number";
    interval.min = "5";
    interval.value = d.intervalSeconds;
    interval.className = "nf-interval";
    const value = nfEl("span", "nf-detector__value", d.lastValue || "");
    const save = nfButton(L("common.save"), "btn btn--sm", async () => {
      try {
        await nfCall("/detectors/" + encodeURIComponent(d.key), "PUT", {
          enabled: on.checked, thresholdJson: threshold.value, intervalSeconds: Number(interval.value || 60),
        });
        await nfLoad();
      } catch (e) {
        showToast(e.message, true);
      }
    });
    row.append(label, threshold, interval, save, value);
    box.append(row);
  });
}

// ---------- silences ----------
function nfRenderSilences(list) {
  const box = document.getElementById("nfSilences");
  box.replaceChildren();
  if (!list || !list.length) {
    box.append(nfEl("p", "field-hint", L("nf.noSilences")));
    return;
  }
  list.forEach(s => {
    const row = nfEl("div", "nf-silence");
    const end = s.endsAt ? new Date(s.endsAt).toLocaleString() : "";
    row.append(nfEl("span", null, (s.source || L("nf.any")) + " · " + L("nf.until", { time: end })
      + (s.reason ? " · " + s.reason : "")));
    row.append(nfButton(L("common.delete"), "link-btn link-btn--muted", async () => {
      try {
        await nfCall("/silences/" + encodeURIComponent(s.id), "DELETE");
        await nfLoad();
      } catch (e) {
        showToast(e.message, true);
      }
    }));
    box.append(row);
  });
}

async function nfAddSilence() {
  const source = document.getElementById("nfSilenceSource").value.trim();
  try {
    await nfCall("/silences", "POST", {
      source: source || null, labels: {},
      minutes: Number(document.getElementById("nfSilenceMinutes").value || 60),
      reason: document.getElementById("nfSilenceReason").value.trim(),
    });
    document.getElementById("nfSilenceReason").value = "";
    await nfLoad();
  } catch (e) {
    showToast(e.message, true);
  }
}

// ---------- inbound alerts ----------
function nfRenderInbound(list) {
  const box = document.getElementById("nfInboundTokens");
  box.replaceChildren();
  if (!list || !list.length) {
    box.append(nfEl("p", "field-hint", L("nf.noInbound")));
    return;
  }
  list.forEach(t => {
    const row = nfEl("div", "nf-silence");
    const used = t.lastUsedAt ? L("nf.lastUsed", { time: new Date(t.lastUsedAt).toLocaleString() }) : "";
    row.append(nfEl("span", null, t.name + (t.disabled ? " · " + L("nf.disabled") : "")
      + (used ? " · " + used : "")));
    row.append(nfButton(t.disabled ? L("nf.enable") : L("nf.disable"), "link-btn link-btn--muted", async () => {
      try {
        await nfCall("/inbound/" + encodeURIComponent(t.id), "PUT", { name: t.name, disabled: !t.disabled });
        await nfLoad();
      } catch (e) {
        showToast(e.message, true);
      }
    }));
    row.append(nfButton(L("common.delete"), "link-btn link-btn--muted", async () => {
      if (!window.confirm(L("nf.inboundDeleteConfirm", { name: t.name }))) return;
      try {
        await nfCall("/inbound/" + encodeURIComponent(t.id), "DELETE");
        await nfLoad();
      } catch (e) {
        showToast(e.message, true);
      }
    }));
    box.append(row);
  });
}

async function nfAddInbound() {
  try {
    const created = await nfCall("/inbound", "POST", {
      name: document.getElementById("nfInboundName").value.trim(),
    });
    document.getElementById("nfInboundName").value = "";
    const url = location.origin + "/api/v1/alerts/inbound/" + created.secret;
    const box = document.getElementById("nfInboundSecret");
    box.hidden = false;
    box.textContent = L("nf.inboundSecret", { url });
    await nfLoad();
  } catch (e) {
    showToast(e.message, true);
  }
}

// ---------- load ----------
async function nfLoadConnectors() {
  try {
    const list = await api.listConnectors();
    const select = document.getElementById("nfMcpConnector");
    const mcp = (list || []).filter(c => c.kind === "mcp" && c.enabled);
    select.replaceChildren(...mcp.map(c => new Option(c.name, c.id)));
    if (!mcp.length) select.append(new Option(L("nf.noMcpConnectors"), ""));
  } catch (e) { /* the field stays empty */ }
}

async function nfLoad() {
  await nfLoadConnectors();
  try {
    const [channels, routes, detectors, silences, inbound] = await Promise.all([
      nfCall("/channels"), nfCall("/routes"), nfCall("/detectors"), nfCall("/silences"), nfCall("/inbound"),
    ]);
    nfRenderChannels(channels);
    nfRenderRoutes(routes);
    nfRenderDetectors(detectors);
    nfRenderSilences(silences);
    nfRenderInbound(inbound);
  } catch (e) {
    showToast(e.message, true);
  }
  await nfLoadRecords();
}

document.getElementById("nfChannelType").addEventListener("change", nfTypeChanged);
document.getElementById("nfChannelAdd").addEventListener("click", nfAddChannel);
document.getElementById("nfRouteAdd").addEventListener("click", nfAddRoute);
document.getElementById("nfRefresh").addEventListener("click", nfLoadRecords);
document.getElementById("nfFilterKind").addEventListener("change", nfLoadRecords);
document.getElementById("nfFilterStatus").addEventListener("change", nfLoadRecords);
document.getElementById("nfSilenceAdd").addEventListener("click", nfAddSilence);
document.getElementById("nfInboundAdd").addEventListener("click", nfAddInbound);
nfTypeChanged();

// A refresh can land straight on this tab (the hash remembers it); views.js may run before this file.
const nfPanel = document.querySelector('[data-settings-panel="notify"]');
if (nfPanel && !nfPanel.hidden) nfLoad();
