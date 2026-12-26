// SuperAgent UI — Admin → 公司 MCP: systems, tools (operations) and the call log (docs/superagent-company-mcp.html).
// Admins only. Classic script sharing one global scope with the others.
"use strict";

Object.assign(api, {
  cmcpSystems: () => fetch("/api/v1/admin/company-mcp/systems").then(kbJson),
  cmcpSaveSystem: (id, body) => fetch("/api/v1/admin/company-mcp/systems" + (id ? "/" + encodeURIComponent(id) : ""), {
    method: id ? "PUT" : "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body),
  }).then(kbJson),
  cmcpDeleteSystem: id => fetch("/api/v1/admin/company-mcp/systems/" + encodeURIComponent(id), { method: "DELETE" })
    .then(kbJson),
  cmcpTestSystem: id => kbPost("/api/v1/admin/company-mcp/systems/" + encodeURIComponent(id) + "/test", {}),
  cmcpGrpcReflect: id => kbPost("/api/v1/admin/company-mcp/systems/" + encodeURIComponent(id) + "/grpc/reflect", {}),
  cmcpOperations: systemId => fetch("/api/v1/admin/company-mcp/operations"
    + (systemId ? "?systemId=" + encodeURIComponent(systemId) : "")).then(kbJson),
  cmcpSaveOperation: (id, systemId, body) => fetch(id
    ? "/api/v1/admin/company-mcp/operations/" + encodeURIComponent(id)
    : "/api/v1/admin/company-mcp/systems/" + encodeURIComponent(systemId) + "/operations", {
    method: id ? "PUT" : "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body),
  }).then(kbJson),
  cmcpDeleteOperation: id => fetch("/api/v1/admin/company-mcp/operations/" + encodeURIComponent(id),
    { method: "DELETE" }).then(kbJson),
  cmcpCalls: params => fetch("/api/v1/admin/company-mcp/calls?" + new URLSearchParams(params)).then(kbJson),
  cmcpOpenApiPreview: (systemId, body) => kbPost("/api/v1/admin/company-mcp/systems/" + encodeURIComponent(systemId)
    + "/openapi/preview", body),
  cmcpCurlPreview: (systemId, content) => kbPost("/api/v1/admin/company-mcp/systems/" + encodeURIComponent(systemId)
    + "/curl/preview", { content }),
  cmcpExportConfig: format => fetch("/api/v1/admin/company-mcp/config/export?format=" + encodeURIComponent(format))
    .then(kbJson),
  cmcpPreviewConfig: content => kbPost("/api/v1/admin/company-mcp/config/preview", { content }),
  cmcpImportConfig: content => kbPost("/api/v1/admin/company-mcp/config/import", { content }),
  cmcpOpenApiImport: (systemId, body) => kbPost("/api/v1/admin/company-mcp/systems/" + encodeURIComponent(systemId)
    + "/openapi/import", body),
  cmcpDebug: (operationId, body) => kbPost("/api/v1/admin/company-mcp/operations/" + encodeURIComponent(operationId)
    + "/debug", body),
  cmcpAiTools: (systemId, body) => kbPost("/api/v1/admin/company-mcp/systems/" + encodeURIComponent(systemId)
    + "/ai/tools", body),
  cmcpAiFix: (operationId, body) => kbPost("/api/v1/admin/company-mcp/operations/" + encodeURIComponent(operationId)
    + "/ai/fix", body),
  cmcpAiArgs: operationId => kbPost("/api/v1/admin/company-mcp/operations/" + encodeURIComponent(operationId)
    + "/ai/sample-args", {}),
});

const cmcpEl = {
  status: document.getElementById("cmcpStatus"),
  systemRows: document.getElementById("cmcpSystemRows"),
  systemsEmpty: document.getElementById("cmcpSystemsEmpty"),
  addSystem: document.getElementById("cmcpAddSystem"),
  toolRows: document.getElementById("cmcpToolRows"),
  toolsEmpty: document.getElementById("cmcpToolsEmpty"),
  addTool: document.getElementById("cmcpAddTool"),
  addCurl: document.getElementById("cmcpAddCurl"),
  curlModal: document.getElementById("cmcpCurlModal"),
  curlSystem: document.getElementById("cmcpCurlSystem"),
  curlContent: document.getElementById("cmcpCurlContent"),
  curlError: document.getElementById("cmcpCurlError"),
  curlParse: document.getElementById("cmcpCurlParse"),
  exportConfig: document.getElementById("cmcpExportConfig"),
  importConfig: document.getElementById("cmcpImportConfig"),
  configModal: document.getElementById("cmcpConfigModal"),
  configTitle: document.getElementById("cmcpConfigTitle"),
  exportPane: document.getElementById("cmcpExportPane"),
  exportFormat: document.getElementById("cmcpExportFormat"),
  exportContent: document.getElementById("cmcpExportContent"),
  importPane: document.getElementById("cmcpImportPane"),
  importContent: document.getElementById("cmcpImportContent"),
  importError: document.getElementById("cmcpImportError"),
  importPreview: document.getElementById("cmcpImportPreview"),
  importRows: document.getElementById("cmcpImportRows"),
  importWarnings: document.getElementById("cmcpImportWarnings"),
  importPreviewBtn: document.getElementById("cmcpImportPreviewBtn"),
  importApplyBtn: document.getElementById("cmcpImportApplyBtn"),
  toolFilter: document.getElementById("cmcpToolSystemFilter"),
  callRows: document.getElementById("cmcpCallRows"),
  callsEmpty: document.getElementById("cmcpCallsEmpty"),
  callTool: document.getElementById("cmcpCallTool"),
  callStatus: document.getElementById("cmcpCallStatus"),
  callRefresh: document.getElementById("cmcpCallRefresh"),
  sysModal: document.getElementById("cmcpSystemModal"),
  sysForm: document.getElementById("cmcpSystemForm"),
  sysTitle: document.getElementById("cmcpSystemTitle"),
  sysName: document.getElementById("cmcpSystemName"),
  sysCategory: document.getElementById("cmcpSystemCategory"),
  sysDesc: document.getElementById("cmcpSystemDesc"),
  sysUrl: document.getElementById("cmcpSystemUrl"),
  sysAuth: document.getElementById("cmcpSystemAuth"),
  sysCredential: document.getElementById("cmcpSystemCredential"),
  sysCredentialField: document.getElementById("cmcpSystemCredentialField"),
  sysCredentialLabel: document.getElementById("cmcpSystemCredentialLabel"),
  sysCredentialHint: document.getElementById("cmcpSystemCredentialHint"),
  sysConfig: document.getElementById("cmcpSystemConfig"),
  sysEnabled: document.getElementById("cmcpSystemEnabled"),
  sysError: document.getElementById("cmcpSystemError"),
  toolModal: document.getElementById("cmcpToolModal"),
  toolForm: document.getElementById("cmcpToolForm"),
  toolTitle: document.getElementById("cmcpToolTitle"),
  toolSystemField: document.getElementById("cmcpToolSystemField"),
  toolSystem: document.getElementById("cmcpToolSystem"),
  toolKey: document.getElementById("cmcpToolKey"),
  toolName: document.getElementById("cmcpToolName"),
  toolDesc: document.getElementById("cmcpToolDesc"),
  toolMethod: document.getElementById("cmcpToolMethod"),
  toolPath: document.getElementById("cmcpToolPath"),
  toolRisk: document.getElementById("cmcpToolRisk"),
  toolSchema: document.getElementById("cmcpToolSchema"),
  toolResponse: document.getElementById("cmcpToolResponse"),
  toolEnabled: document.getElementById("cmcpToolEnabled"),
  toolError: document.getElementById("cmcpToolError"),
  oaModal: document.getElementById("cmcpOpenApiModal"),
  oaTitle: document.getElementById("cmcpOpenApiTitle"),
  oaUrl: document.getElementById("cmcpOpenApiUrl"),
  oaContent: document.getElementById("cmcpOpenApiContent"),
  oaParse: document.getElementById("cmcpOpenApiParse"),
  oaError: document.getElementById("cmcpOpenApiError"),
  oaResult: document.getElementById("cmcpOpenApiResult"),
  oaWarnings: document.getElementById("cmcpOpenApiWarnings"),
  oaRows: document.getElementById("cmcpOpenApiRows"),
  oaImport: document.getElementById("cmcpOpenApiImport"),
  aiInstruction: document.getElementById("cmcpAiInstruction"),
  aiTools: document.getElementById("cmcpAiTools"),
  dbgModal: document.getElementById("cmcpDebugModal"),
  dbgInfo: document.getElementById("cmcpDebugInfo"),
  dbgFields: document.getElementById("cmcpDebugFields"),
  dbgRun: document.getElementById("cmcpDebugRun"),
  dbgResult: document.getElementById("cmcpDebugResult"),
  dbgStatus: document.getElementById("cmcpDebugStatus"),
  dbgBody: document.getElementById("cmcpDebugBody"),
  dbgAiArgs: document.getElementById("cmcpDebugAiArgs"),
  dbgAiFixBox: document.getElementById("cmcpDebugAiFix"),
  dbgAiFixBtn: document.getElementById("cmcpDebugAiFixBtn"),
  dbgAiFixReason: document.getElementById("cmcpDebugFixReason"),
  dbgAiFixDiff: document.getElementById("cmcpDebugFixDiff"),
  dbgApplyFix: document.getElementById("cmcpDebugApplyFix"),
};

let cmcpState = { systems: [], tools: [], calls: [], toolFilter: "" };
let cmcpEditingSystem = null;
let cmcpEditingTool = null;
let cmcpOpenApiSystem = null;
let cmcpOpenApiOps = [];
let cmcpDebugTool = null;
let cmcpLastDebug = null;   // { args, httpStatus, error, body, ok }
let cmcpAiFix = null;       // { reason, method, path, paramsSchema, responseConfig }

// --- systems ---

async function loadCompanyMcpPage() {
  if (!cmcpEl.systemRows) return;
  try {
    cmcpState.systems = (await api.cmcpSystems()) || [];
  } catch (e) {
    showToast(e.message, true);
    cmcpState.systems = [];
  }
  cmcpRenderSystems();
}

function cmcpRenderSystems() {
  cmcpEl.systemRows.replaceChildren(...cmcpState.systems.map(s => {
    const tr = document.createElement("tr");
    const cell = text => { const td = document.createElement("td"); td.textContent = text; return td; };
    const status = document.createElement("td");
    const badge = document.createElement("span");
    badge.className = "status-badge " + (s.enabled ? "is-model-ok" : "is-model-unready");
    badge.textContent = L(s.enabled ? "cmcp.stateEnabled" : "cmcp.stateOff");
    status.appendChild(badge);
    const actions = document.createElement("td");
    actions.className = "ctable__actions-col";
    const wrap = document.createElement("div");
    wrap.className = "cell-actions";
    wrap.append(linkBtn(L("cmcp.testConnection"), () => cmcpTestSystem(s), "link-btn--muted"),
      ...(cmcpSystemProtocol(s) === "grpc"
        ? [linkBtn(L("cmcp.grpcReflect"), () => cmcpReflectGrpc(s), "link-btn--muted")] : []),
      ...(cmcpSystemProtocol(s) === "http"
        ? [linkBtn(L("cmcp.openApi"), () => cmcpOpenOpenApi(s), "link-btn--muted")] : []),
      linkBtn(L("common.edit"), () => cmcpOpenSystem(s), "link-btn--muted"),
      linkBtn(L("nav.cmcpTools"), () => { cmcpState.toolFilter = s.id; setView("company-mcp-tools"); }, "link-btn--muted"),
      linkBtn(L("common.delete"), () => cmcpDeleteSystem(s), "link-btn--danger"));
    actions.appendChild(wrap);
    const personal = s.authMethod === "PERSONAL_TOKEN" || s.authMethod === "SHARED_AND_PERSONAL"
      || s.authMethod === "OAUTH";
    const authLabel = L("cmcp.auth." + s.authMethod) + (personal
      ? " · " + L("cmcp.connectedCount", { n: s.connectedCount || 0 }) : "");
    const lastTest = document.createElement("td");
    if (s.lastTest) {
      const badge = document.createElement("span");
      badge.className = "status-badge " + (s.lastTest.ok ? "is-model-ok" : "is-model-unready");
      badge.textContent = L(s.lastTest.ok ? "cmcp.testOk" : "cmcp.testFailed");
      badge.title = s.lastTest.message || "";
      lastTest.appendChild(badge);
    } else {
      lastTest.textContent = "—";
    }
    tr.append(cell(s.name + (s.description ? " · " + s.description : "")), cell(s.baseUrl), cell(authLabel),
      cell(s.enabledOperationCount + " / " + s.operationCount), lastTest, status, actions);
    return tr;
  }));
  cmcpEl.systemsEmpty.hidden = cmcpState.systems.length > 0;
}

function cmcpOpenSystem(s) {
  cmcpEditingSystem = s || null;
  cmcpEl.sysTitle.textContent = L(s ? "cmcp.editSystem" : "cmcp.addSystem");
  cmcpEl.sysError.hidden = true;
  cmcpEl.sysName.value = s ? s.name : "";
  cmcpEl.sysCategory.value = s && s.category ? s.category : "";
  cmcpEl.sysDesc.value = s && s.description ? s.description : "";
  cmcpEl.sysUrl.value = s ? s.baseUrl : "";
  cmcpEl.sysAuth.value = s ? s.authMethod : "NONE";
  cmcpEl.sysCredential.value = "";
  cmcpEl.sysCredentialHint.textContent = s ? L(s.credentialSet ? "perm.gsSecretSet" : "perm.gsSecretNotSet") : "";
  cmcpSyncAuthFields();
  cmcpEl.sysConfig.value = s && s.configJson ? s.configJson : "";
  cmcpEl.sysEnabled.checked = s ? !!s.enabled : false;
  cmcpEl.sysEnabled.dispatchEvent(new Event("change"));
  cmcpEl.sysModal.hidden = false;
}

function cmcpCloseSystem() {
  cmcpEl.sysModal.hidden = true;
  cmcpEditingSystem = null;
}

/** A system's protocol: explicit configJson.protocol, or grpc / database settings, else http. */
function cmcpSystemProtocol(s) {
  if (!s || !s.configJson) return "http";
  try {
    const cfg = JSON.parse(s.configJson);
    if (cfg.protocol) return String(cfg.protocol).toLowerCase();
    if (cfg.grpc) return "grpc";
    if (cfg.database) return "sql";
  } catch (e) { /* not JSON yet */ }
  return "http";
}

/** Personal auth methods take the employee's own credential (in Connectors); OAuth additionally needs the app's
 *  client secret here (optional, entered as the credential field). */
function cmcpSyncAuthFields() {
  const auth = cmcpEl.sysAuth.value;
  const personalToken = auth === "PERSONAL_TOKEN";
  const oauth = auth === "OAUTH";
  if (cmcpEl.sysCredentialField) cmcpEl.sysCredentialField.hidden = personalToken;
  if (cmcpEl.sysCredentialLabel) cmcpEl.sysCredentialLabel.textContent = L(oauth ? "cmcp.oauthClientSecret" : "cmcp.credential");
  if (personalToken) cmcpEl.sysCredentialHint.textContent = L("cmcp.personalAuthHint");
  else if (auth === "SHARED_AND_PERSONAL") cmcpEl.sysCredentialHint.textContent = L("cmcp.sharedPersonalAuthHint");
  else if (oauth) cmcpEl.sysCredentialHint.textContent = L("cmcp.oauthAuthHint");
  else if (cmcpEditingSystem) {
    cmcpEl.sysCredentialHint.textContent = L(cmcpEditingSystem.credentialSet ? "perm.gsSecretSet" : "perm.gsSecretNotSet");
  } else {
    cmcpEl.sysCredentialHint.textContent = "";
  }
}
cmcpEl.sysAuth?.addEventListener("change", () => cmcpSyncAuthFields());

cmcpEl.exportConfig?.addEventListener("click", async () => {
  cmcpEl.configTitle.textContent = L("cmcp.exportConfig");
  cmcpEl.exportPane.hidden = false;
  cmcpEl.importPane.hidden = true;
  cmcpEl.importPreviewBtn.hidden = true;
  cmcpEl.importApplyBtn.hidden = true;
  cmcpEl.exportFormat.value = "yaml";
  cmcpEl.configModal.hidden = false;
  await cmcpLoadExport();
});
cmcpEl.exportFormat?.addEventListener("change", () => cmcpLoadExport());

async function cmcpLoadExport() {
  try {
    const doc = await api.cmcpExportConfig(cmcpEl.exportFormat.value);
    cmcpEl.exportContent.value = (doc && doc.content) || "";
  } catch (e) {
    cmcpEl.exportContent.value = e.message;
  }
}

cmcpEl.importConfig?.addEventListener("click", () => {
  cmcpEl.configTitle.textContent = L("cmcp.importConfig");
  cmcpEl.exportPane.hidden = true;
  cmcpEl.importPane.hidden = false;
  cmcpEl.importContent.value = "";
  cmcpEl.importError.hidden = true;
  cmcpEl.importPreview.hidden = true;
  cmcpEl.importWarnings.hidden = true;
  cmcpEl.importPreviewBtn.hidden = false;
  cmcpEl.importApplyBtn.hidden = true;
  cmcpEl.importRows.replaceChildren();
  cmcpEl.configModal.hidden = false;
  cmcpEl.importContent.focus();
});
cmcpEl.configModal?.querySelectorAll("[data-close]").forEach(x => x.addEventListener("click", () => {
  cmcpEl.configModal.hidden = true;
}));

const CMCP_CHANGE_LABELS = { create: "cmcp.changeCreate", update: "cmcp.changeUpdate", same: "cmcp.changeSame" };

function cmcpRenderImportPreview(preview) {
  cmcpEl.importRows.replaceChildren(...(preview.systems || []).map(s => {
    const tr = document.createElement("tr");
    const name = document.createElement("td");
    name.textContent = s.name;
    const action = document.createElement("td");
    action.textContent = L(CMCP_CHANGE_LABELS[s.action] || s.action);
    const ops = document.createElement("td");
    ops.textContent = (s.operations || []).map(o => o.key + " (" + L(CMCP_CHANGE_LABELS[o.action] || o.action) + ")")
      .join("，");
    tr.append(name, action, ops);
    return tr;
  }));
  cmcpEl.importPreview.hidden = false;
  cmcpEl.importWarnings.hidden = !(preview.warnings && preview.warnings.length);
  cmcpEl.importWarnings.textContent = (preview.warnings || []).join("；");
}

cmcpEl.importPreviewBtn?.addEventListener("click", async () => {
  cmcpEl.importError.hidden = true;
  cmcpEl.importPreviewBtn.disabled = true;
  try {
    const preview = await api.cmcpPreviewConfig(cmcpEl.importContent.value);
    cmcpRenderImportPreview(preview);
    cmcpEl.importApplyBtn.hidden = false;
  } catch (e) {
    cmcpEl.importError.textContent = e.message;
    cmcpEl.importError.hidden = false;
    cmcpEl.importPreview.hidden = true;
    cmcpEl.importApplyBtn.hidden = true;
  } finally {
    cmcpEl.importPreviewBtn.disabled = false;
  }
});

cmcpEl.importApplyBtn?.addEventListener("click", async () => {
  cmcpEl.importError.hidden = true;
  cmcpEl.importApplyBtn.disabled = true;
  try {
    const r = await api.cmcpImportConfig(cmcpEl.importContent.value);
    cmcpEl.configModal.hidden = true;
    showToast(L("cmcp.importDone", { s: r.systemsCreated + r.systemsUpdated, o: r.operationsCreated + r.operationsUpdated }), false);
    await loadCompanyMcpPage();
  } catch (e) {
    cmcpEl.importError.textContent = e.message;
    cmcpEl.importError.hidden = false;
  } finally {
    cmcpEl.importApplyBtn.disabled = false;
  }
});

cmcpEl.addSystem?.addEventListener("click", () => cmcpOpenSystem(null));
cmcpEl.sysModal?.querySelectorAll("[data-close]").forEach(x => x.addEventListener("click", cmcpCloseSystem));

cmcpEl.sysForm?.addEventListener("submit", async e => {
  e.preventDefault();
  const body = {
    name: cmcpEl.sysName.value.trim(),
    description: cmcpEl.sysDesc.value.trim() || null,
    category: cmcpEl.sysCategory.value.trim() || null,
    baseUrl: cmcpEl.sysUrl.value.trim(),
    authMethod: cmcpEl.sysAuth.value,
    credential: cmcpEl.sysCredential.value,
    configJson: cmcpEl.sysConfig.value.trim() || null,
    enabled: cmcpEl.sysEnabled.checked,
  };
  try {
    await api.cmcpSaveSystem(cmcpEditingSystem ? cmcpEditingSystem.id : null, body);
    cmcpCloseSystem();
    await loadCompanyMcpPage();
    showToast(L("settings.saved"));
  } catch (err) {
    cmcpEl.sysError.textContent = err.message;
    cmcpEl.sysError.hidden = false;
  }
});

async function cmcpReflectGrpc(s) {
  try {
    const r = await api.cmcpGrpcReflect(s.id);
    showToast(L("cmcp.grpcReflected", { n: (r.services || []).length }), false);
    await loadCompanyMcpPage();
  } catch (e) {
    showToast(e.message, true);
  }
}

async function cmcpTestSystem(s) {
  try {
    const r = await api.cmcpTestSystem(s.id);
    showToast(L(r.ok ? "cmcp.testOkToast" : "cmcp.testFailedToast", { msg: r.message || "" }), !r.ok);
    await loadCompanyMcpPage();
  } catch (e) {
    showToast(e.message, true);
  }
}

async function cmcpDeleteSystem(s) {
  if (!(await uiConfirm({
    title: L("cmcp.deleteSystemTitle"), label: L("cmcp.colName"), name: s.name,
    note: L("cmcp.deleteSystemNote"), confirmText: L("common.delete"),
  }))) return;
  try {
    await api.cmcpDeleteSystem(s.id);
    await loadCompanyMcpPage();
  } catch (e) {
    showToast(e.message, true);
  }
}

// --- tools (operations) ---

async function loadCompanyMcpToolsPage() {
  if (!cmcpEl.toolRows) return;
  try {
    cmcpState.systems = (await api.cmcpSystems()) || [];
  } catch (e) {
    cmcpState.systems = [];
  }
  cmcpFillSystemSelects();
  try {
    cmcpState.tools = (await api.cmcpOperations(cmcpState.toolFilter)) || [];
  } catch (e) {
    showToast(e.message, true);
    cmcpState.tools = [];
  }
  cmcpRenderTools();
}

function cmcpFillSystemSelects() {
  const keep = cmcpEl.toolFilter.value;
  cmcpEl.toolFilter.replaceChildren(new Option(L("cmcp.allSystems"), ""));
  cmcpState.systems.forEach(s => cmcpEl.toolFilter.appendChild(new Option(s.name, s.id)));
  cmcpEl.toolFilter.value = cmcpState.systems.some(s => s.id === keep) ? keep : (cmcpState.toolFilter || "");
  if (!cmcpEl.toolFilter.value) cmcpEl.toolFilter.value = "";
}

function cmcpRenderTools() {
  const names = Object.fromEntries(cmcpState.systems.map(s => [s.id, s.name]));
  cmcpEl.toolRows.replaceChildren(...cmcpState.tools.map(o => {
    const tr = document.createElement("tr");
    const cell = text => { const td = document.createElement("td"); td.textContent = text; return td; };
    const status = document.createElement("td");
    const badge = document.createElement("span");
    badge.className = "status-badge " + (o.enabled ? "is-model-ok" : "is-model-unready");
    badge.textContent = L(o.enabled ? "cmcp.stateEnabled" : "cmcp.stateOff");
    status.appendChild(badge);
    const actions = document.createElement("td");
    actions.className = "ctable__actions-col";
    const wrap = document.createElement("div");
    wrap.className = "cell-actions";
    wrap.append(linkBtn(L("cmcp.debug"), () => cmcpOpenDebug(o), "link-btn--muted"),
      linkBtn(L("common.edit"), () => cmcpOpenTool(o), "link-btn--muted"),
      linkBtn(L("common.delete"), () => cmcpDeleteTool(o), "link-btn--danger"));
    actions.appendChild(wrap);
    tr.append(cell(o.key + (o.name && o.name !== o.key ? " · " + o.name : "")), cell(o.systemName || names[o.systemId] || ""),
      cell(o.method), cell(o.path), cell(o.risk), status, actions);
    return tr;
  }));
  cmcpEl.toolsEmpty.hidden = cmcpState.tools.length > 0;
}

cmcpEl.toolFilter?.addEventListener("change", () => {
  cmcpState.toolFilter = cmcpEl.toolFilter.value;
  api.cmcpOperations(cmcpState.toolFilter).then(t => { cmcpState.tools = t || []; cmcpRenderTools(); })
    .catch(e => showToast(e.message, true));
});

function cmcpOpenTool(o) {
  cmcpEditingTool = o || null;
  cmcpEl.toolTitle.textContent = L(o ? "cmcp.editTool" : "cmcp.addTool");
  cmcpEl.toolError.hidden = true;
  cmcpEl.toolSystemField.hidden = !!o;
  cmcpEl.toolSystem.replaceChildren(...cmcpState.systems.map(s => new Option(s.name, s.id)));
  if (!o) {
    cmcpEl.toolSystem.value = cmcpState.toolFilter || (cmcpState.systems[0] || {}).id || "";
  }
  cmcpEl.toolKey.value = o ? o.key : "";
  cmcpEl.toolKey.disabled = !!o;
  cmcpEl.toolName.value = o ? o.name : "";
  cmcpEl.toolDesc.value = o && o.description ? o.description : "";
  const systemId = o ? o.systemId : cmcpEl.toolSystem.value;
  const protocol = cmcpSystemProtocol(cmcpState.systems.find(s => s.id === systemId));
  const methods = protocol === "grpc" ? ["RPC"] : protocol === "sql" ? ["SQL"] : ["GET", "POST", "PUT", "PATCH", "DELETE"];
  [...cmcpEl.toolMethod.options].forEach(opt => {
    opt.hidden = !methods.includes(opt.value);
    opt.disabled = !methods.includes(opt.value);
  });
  cmcpEl.toolMethod.value = o ? o.method : methods[0];
  cmcpEl.toolPath.placeholder = protocol === "grpc" ? "/ticket.TicketService/Get"
    : protocol === "sql" ? "SELECT id, name FROM tickets WHERE id = :id" : "/tickets/{id}";
  cmcpEl.toolPath.value = o ? o.path : "";
  [...cmcpEl.toolRisk.options].forEach(opt => { opt.disabled = protocol === "sql" && opt.value !== "read"; });
  cmcpEl.toolRisk.value = protocol === "sql" ? "read" : (o ? o.risk : "read");
  cmcpEl.toolSchema.value = o && o.paramsSchema ? o.paramsSchema : "";
  cmcpEl.toolResponse.value = o && o.responseConfig ? o.responseConfig : "";
  cmcpEl.toolEnabled.checked = o ? !!o.enabled : false;
  cmcpEl.toolEnabled.dispatchEvent(new Event("change"));
  cmcpEl.toolModal.hidden = false;
}

function cmcpCloseTool() {
  cmcpEl.toolModal.hidden = true;
  cmcpEditingTool = null;
}

cmcpEl.addTool?.addEventListener("click", () => cmcpOpenTool(null));

cmcpEl.addCurl?.addEventListener("click", () => {
  cmcpEl.curlSystem.replaceChildren(...cmcpState.systems.map(s => new Option(s.name, s.id)));
  if (cmcpState.toolFilter) cmcpEl.curlSystem.value = cmcpState.toolFilter;
  cmcpEl.curlContent.value = "";
  cmcpEl.curlError.hidden = true;
  cmcpEl.curlModal.hidden = false;
  cmcpEl.curlContent.focus();
});
cmcpEl.curlModal?.querySelectorAll("[data-close]").forEach(x => x.addEventListener("click", () => {
  cmcpEl.curlModal.hidden = true;
}));
cmcpEl.curlParse?.addEventListener("click", async () => {
  const systemId = cmcpEl.curlSystem.value;
  if (!systemId) return;
  cmcpEl.curlError.hidden = true;
  try {
    const preview = await api.cmcpCurlPreview(systemId, cmcpEl.curlContent.value);
    const op = preview && preview.operations && preview.operations[0];
    if (!op) throw new Error(L("cmcp.curlNoResult"));
    cmcpEl.curlModal.hidden = true;
    // The tool form opens filled from the example; nothing is saved until the administrator saves it.
    cmcpState.toolFilter = systemId;
    cmcpOpenTool(null);
    cmcpEl.toolSystem.value = systemId;
    cmcpEl.toolKey.value = op.key;
    cmcpEl.toolName.value = op.name || "";
    cmcpEl.toolDesc.value = op.description || "";
    cmcpEl.toolMethod.value = op.method;
    cmcpEl.toolPath.value = op.path;
    cmcpEl.toolRisk.value = op.risk;
    cmcpEl.toolSchema.value = op.paramsSchema || "";
    if (preview.warnings && preview.warnings.length) showToast(preview.warnings.join("；"), false);
  } catch (e) {
    cmcpEl.curlError.textContent = e.message;
    cmcpEl.curlError.hidden = false;
  }
});
cmcpEl.toolModal?.querySelectorAll("[data-close]").forEach(x => x.addEventListener("click", cmcpCloseTool));

cmcpEl.toolForm?.addEventListener("submit", async e => {
  e.preventDefault();
  const body = {
    key: cmcpEl.toolKey.value.trim(),
    name: cmcpEl.toolName.value.trim() || null,
    description: cmcpEl.toolDesc.value.trim() || null,
    method: cmcpEl.toolMethod.value,
    path: cmcpEl.toolPath.value.trim(),
    risk: cmcpEl.toolRisk.value,
    paramsSchema: cmcpEl.toolSchema.value.trim() || null,
    responseConfig: cmcpEl.toolResponse.value.trim() || null,
    enabled: cmcpEl.toolEnabled.checked,
  };
  try {
    await api.cmcpSaveOperation(cmcpEditingTool ? cmcpEditingTool.id : null, cmcpEl.toolSystem.value, body);
    cmcpCloseTool();
    await loadCompanyMcpToolsPage();
    showToast(L("settings.saved"));
  } catch (err) {
    cmcpEl.toolError.textContent = err.message;
    cmcpEl.toolError.hidden = false;
  }
});

async function cmcpDeleteTool(o) {
  if (!(await uiConfirm({
    title: L("cmcp.deleteToolTitle"), label: L("cmcp.colTool"), name: o.key,
    note: L("cmcp.deleteToolNote"), confirmText: L("common.delete"),
  }))) return;
  try {
    await api.cmcpDeleteOperation(o.id);
    await loadCompanyMcpToolsPage();
  } catch (e) {
    showToast(e.message, true);
  }
}

// --- OpenAPI import ---

function cmcpOpenOpenApi(system) {
  cmcpOpenApiSystem = system;
  cmcpOpenApiOps = [];
  cmcpEl.oaTitle.textContent = L("cmcp.openapiTitle") + " · " + system.name;
  cmcpEl.oaUrl.value = "";
  cmcpEl.oaContent.value = "";
  cmcpEl.aiInstruction.value = "";
  cmcpEl.oaError.hidden = true;
  cmcpEl.oaResult.hidden = true;
  cmcpEl.oaRows.replaceChildren();
  cmcpEl.oaImport.disabled = true;
  cmcpEl.oaModal.hidden = false;
}

function cmcpCloseOpenApi() {
  cmcpEl.oaModal.hidden = true;
  cmcpOpenApiSystem = null;
  cmcpOpenApiOps = [];
}

cmcpEl.oaModal?.querySelectorAll("[data-close]").forEach(x => x.addEventListener("click", cmcpCloseOpenApi));

cmcpEl.oaParse?.addEventListener("click", async () => {
  if (!cmcpOpenApiSystem) return;
  const url = cmcpEl.oaUrl.value.trim();
  const content = cmcpEl.oaContent.value;
  if (!url && !content.trim()) {
    cmcpEl.oaError.textContent = L("cmcp.openapiNeedInput");
    cmcpEl.oaError.hidden = false;
    return;
  }
  cmcpEl.oaError.hidden = true;
  cmcpEl.oaParse.disabled = true;
  try {
    const preview = await api.cmcpOpenApiPreview(cmcpOpenApiSystem.id, { url: url || null, content: content || null });
    cmcpRenderOpenApiPreview(preview);
  } catch (e) {
    cmcpEl.oaError.textContent = e.message;
    cmcpEl.oaError.hidden = false;
  } finally {
    cmcpEl.oaParse.disabled = false;
  }
});

function cmcpRenderOpenApiPreview(preview) {
  cmcpOpenApiOps = preview.operations || [];
  cmcpEl.oaWarnings.textContent = (preview.warnings && preview.warnings.length) ? preview.warnings.join("；") : "";
  cmcpEl.oaWarnings.hidden = !(preview.warnings && preview.warnings.length);
  cmcpEl.oaRows.replaceChildren(...cmcpOpenApiOps.map((op, i) => {
    const tr = document.createElement("tr");
    const pick = document.createElement("td");
    const box = document.createElement("input");
    box.type = "checkbox";
    box.checked = !op.existing;
    box.disabled = !!op.existing;
    box.dataset.index = String(i);
    box.addEventListener("change", cmcpOpenApiSelection);
    pick.appendChild(box);
    const key = document.createElement("td");
    key.textContent = op.key + (op.existing ? " · " + L("cmcp.openapiExisting") : "");
    const risk = document.createElement("td");
    const sel = document.createElement("select");
    ["read", "write", "destructive"].forEach(r => sel.appendChild(new Option(r, r)));
    sel.value = op.risk;
    sel.disabled = op.existing;
    sel.addEventListener("change", () => { cmcpOpenApiOps[i].risk = sel.value; });
    risk.appendChild(sel);
    const desc = document.createElement("td");
    desc.textContent = (op.name || "") + (op.description ? " — " + op.description : "")
      + (op.reason ? " · " + L("cmcp.aiWhy") + "：" + op.reason : "");
    tr.append(pick, key, cellText(op.method), cellText(op.path), risk, desc);
    return tr;
  }));
  cmcpEl.oaResult.hidden = false;
  cmcpOpenApiSelection();
}

cmcpEl.aiTools?.addEventListener("click", async () => {
  if (!cmcpOpenApiSystem) return;
  const url = cmcpEl.oaUrl.value.trim();
  const content = cmcpEl.oaContent.value;
  const instruction = cmcpEl.aiInstruction.value.trim();
  if (!url && !content.trim() && !instruction) {
    cmcpEl.oaError.textContent = L("cmcp.openapiNeedInput");
    cmcpEl.oaError.hidden = false;
    return;
  }
  cmcpEl.oaError.hidden = true;
  cmcpEl.aiTools.disabled = true;
  cmcpEl.aiTools.textContent = L("cmcp.aiWorking");
  try {
    const current = cmcpOpenApiOps.map(op => ({
      key: op.key, name: op.name, description: op.description, method: op.method, path: op.path,
      paramsSchema: op.paramsSchema, risk: op.risk,
    }));
    const result = await api.cmcpAiTools(cmcpOpenApiSystem.id, {
      url: url || null, content: content || null, instruction: instruction || null,
      current: current.length ? current : null,
    });
    cmcpRenderOpenApiPreview(result);
  } catch (e) {
    cmcpEl.oaError.textContent = e.message;
    cmcpEl.oaError.hidden = false;
  } finally {
    cmcpEl.aiTools.disabled = false;
    cmcpEl.aiTools.textContent = L("cmcp.aiTools");
  }
});

function cellText(text) {
  const td = document.createElement("td");
  td.textContent = text == null ? "" : text;
  return td;
}

function cmcpOpenApiSelection() {
  const boxes = [...cmcpEl.oaRows.querySelectorAll("input[type=checkbox]:not(:disabled)")];
  const n = boxes.filter(b => b.checked).length;
  cmcpEl.oaImport.disabled = n === 0;
  cmcpEl.oaImport.textContent = n ? L("cmcp.openapiImportCount", { n }) : L("cmcp.openapiImport");
}

cmcpEl.oaImport?.addEventListener("click", async () => {
  if (!cmcpOpenApiSystem) return;
  const chosen = [...cmcpEl.oaRows.querySelectorAll("input[type=checkbox]:not(:disabled)")]
    .filter(b => b.checked).map(b => cmcpOpenApiOps[Number(b.dataset.index)]);
  if (chosen.length === 0) return;
  try {
    const r = await api.cmcpOpenApiImport(cmcpOpenApiSystem.id, {
      operations: chosen.map(op => ({
        key: op.key, name: op.name, description: op.description, method: op.method, path: op.path,
        paramsSchema: op.paramsSchema, responseConfig: null, risk: op.risk, enabled: false,
      })),
    });
    cmcpCloseOpenApi();
    showToast(L("cmcp.openapiImported", { imported: r.imported, skipped: r.skipped }));
    await loadCompanyMcpToolsPage();
  } catch (e) {
    cmcpEl.oaError.textContent = e.message;
    cmcpEl.oaError.hidden = false;
  }
});

// --- debug panel ---

function cmcpOpenDebug(op) {
  cmcpDebugTool = op;
  let schema = {};
  try { schema = op.paramsSchema ? JSON.parse(op.paramsSchema) : {}; } catch (e) { schema = {}; }
  const props = schema.properties || {};
  const required = new Set(schema.required || []);
  cmcpEl.dbgInfo.textContent = op.method + " " + op.path + " · " + op.risk;
  cmcpEl.dbgFields.replaceChildren();
  const names = Object.keys(props);
  if (names.length === 0) {
    const p = document.createElement("p");
    p.className = "field-hint";
    p.textContent = L("cmcp.debugNoArgs");
    cmcpEl.dbgFields.appendChild(p);
  }
  names.forEach(name => {
    const def = props[name] || {};
    const label = document.createElement("label");
    label.className = "field";
    const span = document.createElement("span");
    span.textContent = name + (required.has(name) ? " *" : "") + (def.description ? " · " + def.description : "");
    label.appendChild(span);
    let input;
    const type = String(def.type || "string");
    if (Array.isArray(def.enum) && def.enum.length) {
      input = document.createElement("select");
      if (!required.has(name)) input.appendChild(new Option("", ""));
      def.enum.forEach(v => input.appendChild(new Option(String(v), String(v))));
    } else if (type === "boolean") {
      input = document.createElement("select");
      input.appendChild(new Option("", ""));
      input.appendChild(new Option("true", "true"));
      input.appendChild(new Option("false", "false"));
    } else if (type === "object" || type === "array") {
      input = document.createElement("textarea");
      input.rows = 3;
      input.placeholder = type === "array" ? "[]" : "{}";
    } else {
      input = document.createElement("input");
      input.type = type === "integer" || type === "number" ? "number" : "text";
      input.autocomplete = "off";
    }
    input.dataset.argName = name;
    input.dataset.argType = type;
    label.appendChild(input);
    cmcpEl.dbgFields.appendChild(label);
  });
  cmcpEl.dbgResult.hidden = true;
  cmcpEl.dbgBody.textContent = "";
  cmcpEl.dbgAiFixBox.hidden = true;
  cmcpEl.dbgAiFixReason.textContent = "";
  cmcpEl.dbgAiFixDiff.textContent = "";
  cmcpEl.dbgApplyFix.hidden = true;
  cmcpLastDebug = null;
  cmcpAiFix = null;
  cmcpEl.dbgModal.hidden = false;
}

function cmcpSetDebugArgs(args) {
  cmcpEl.dbgFields.querySelectorAll("[data-arg-name]").forEach(el => {
    const name = el.dataset.argName;
    if (!(name in (args || {}))) return;
    const v = args[name];
    el.value = (v !== null && typeof v === "object") ? JSON.stringify(v) : String(v);
  });
}

cmcpEl.dbgAiArgs?.addEventListener("click", async () => {
  if (!cmcpDebugTool) return;
  cmcpEl.dbgAiArgs.disabled = true;
  cmcpEl.dbgAiArgs.textContent = L("cmcp.aiWorking");
  try {
    const r = await api.cmcpAiArgs(cmcpDebugTool.id);
    cmcpSetDebugArgs(r.arguments || {});
  } catch (e) {
    cmcpEl.dbgResult.hidden = false;
    cmcpEl.dbgStatus.textContent = e.message;
    cmcpEl.dbgBody.textContent = "";
  } finally {
    cmcpEl.dbgAiArgs.disabled = false;
    cmcpEl.dbgAiArgs.textContent = L("cmcp.aiSampleArgs");
  }
});

function cmcpCloseDebug() {
  cmcpEl.dbgModal.hidden = true;
  cmcpDebugTool = null;
}

cmcpEl.dbgModal?.querySelectorAll("[data-close]").forEach(x => x.addEventListener("click", cmcpCloseDebug));

cmcpEl.dbgRun?.addEventListener("click", async () => {
  if (!cmcpDebugTool) return;
  const args = {};
  let bad = null;
  cmcpEl.dbgFields.querySelectorAll("[data-arg-name]").forEach(el => {
    const name = el.dataset.argName;
    const type = el.dataset.argType;
    const raw = el.value;
    if (raw === "" || raw == null) return;
    if (type === "object" || type === "array") {
      try { args[name] = JSON.parse(raw); } catch (e) { if (!bad) bad = name; }
    } else if (type === "number" || type === "integer") {
      const n = Number(raw);
      if (Number.isFinite(n)) args[name] = n; else if (!bad) bad = name;
    } else if (type === "boolean") {
      args[name] = raw === "true";
    } else {
      args[name] = raw;
    }
  });
  if (bad) {
    cmcpEl.dbgStatus.textContent = L("cmcp.debugBadJson", { name: bad });
    cmcpEl.dbgResult.hidden = false;
    return;
  }
  if (cmcpDebugTool.risk !== "read" && !(await uiConfirm({
    tone: cmcpDebugTool.risk === "destructive" ? "danger" : "warn",
    title: L("cmcp.debugConfirmTitle"),
    name: (cmcpDebugTool.name || cmcpDebugTool.key) + " · " + cmcpDebugTool.method + " " + cmcpDebugTool.path,
    label: L("cmcp.risk." + cmcpDebugTool.risk),
    note: L("cmcp.debugConfirmNote"),
    confirmText: L("cmcp.debugConfirmGo"),
  }))) return;
  cmcpEl.dbgRun.disabled = true;
  try {
    const r = await api.cmcpDebug(cmcpDebugTool.id, { arguments: args, confirm: true });
    cmcpEl.dbgResult.hidden = false;
    cmcpLastDebug = { args, ok: r.ok, httpStatus: r.httpStatus, error: r.error, body: r.body };
    if (r.ok) {
      cmcpEl.dbgStatus.textContent = L("cmcp.debugOk", { status: r.httpStatus, ms: r.durationMs });
      cmcpEl.dbgBody.textContent = r.body || "";
    } else {
      cmcpEl.dbgStatus.textContent = L("cmcp.debugFailed", { ms: r.durationMs,
        status: r.httpStatus != null ? "HTTP " + r.httpStatus : "" });
      cmcpEl.dbgBody.textContent = r.error || "";
    }
    cmcpEl.dbgAiFixBox.hidden = false;
    cmcpEl.dbgApplyFix.hidden = true;
    cmcpEl.dbgAiFixReason.textContent = "";
    cmcpEl.dbgAiFixDiff.textContent = "";
    cmcpAiFix = null;
  } catch (e) {
    cmcpEl.dbgResult.hidden = false;
    cmcpEl.dbgStatus.textContent = e.message;
    cmcpEl.dbgBody.textContent = "";
  } finally {
    cmcpEl.dbgRun.disabled = false;
  }
});

cmcpEl.dbgAiFixBtn?.addEventListener("click", async () => {
  if (!cmcpDebugTool || !cmcpLastDebug) return;
  cmcpEl.dbgAiFixBtn.disabled = true;
  cmcpEl.dbgAiFixBtn.textContent = L("cmcp.aiWorking");
  try {
    const fix = await api.cmcpAiFix(cmcpDebugTool.id, {
      arguments: cmcpLastDebug.args, httpStatus: cmcpLastDebug.httpStatus,
      error: cmcpLastDebug.error, body: cmcpLastDebug.body,
    });
    cmcpAiFix = fix;
    cmcpEl.dbgAiFixReason.textContent = L("cmcp.aiWhy") + "：" + (fix.reason || "—");
    const changes = [];
    if (fix.method && fix.method !== cmcpDebugTool.method) changes.push("method: " + cmcpDebugTool.method + " → " + fix.method);
    if (fix.path && fix.path !== cmcpDebugTool.path) changes.push("path: " + cmcpDebugTool.path + " → " + fix.path);
    if (fix.paramsSchema && fix.paramsSchema !== cmcpDebugTool.paramsSchema)
      changes.push("paramsSchema: " + (cmcpDebugTool.paramsSchema || "—") + " → " + fix.paramsSchema);
    if ((fix.responseConfig || null) !== (cmcpDebugTool.responseConfig || null))
      changes.push("responseConfig: " + (cmcpDebugTool.responseConfig || "—") + " → " + (fix.responseConfig || "—"));
    cmcpEl.dbgAiFixDiff.textContent = changes.length ? changes.join("\n") : L("cmcp.aiNoChange");
    cmcpEl.dbgApplyFix.hidden = changes.length === 0;
  } catch (e) {
    cmcpEl.dbgAiFixReason.textContent = e.message;
    cmcpEl.dbgAiFixDiff.textContent = "";
    cmcpEl.dbgApplyFix.hidden = true;
  } finally {
    cmcpEl.dbgAiFixBtn.disabled = false;
    cmcpEl.dbgAiFixBtn.textContent = L("cmcp.aiFix");
  }
});

cmcpEl.dbgApplyFix?.addEventListener("click", async () => {
  if (!cmcpDebugTool || !cmcpAiFix) return;
  cmcpEl.dbgApplyFix.disabled = true;
  try {
    const updated = await api.cmcpSaveOperation(cmcpDebugTool.id, null, {
      key: cmcpDebugTool.key, name: cmcpDebugTool.name, description: cmcpDebugTool.description,
      method: cmcpAiFix.method || cmcpDebugTool.method, path: cmcpAiFix.path || cmcpDebugTool.path,
      paramsSchema: cmcpAiFix.paramsSchema || cmcpDebugTool.paramsSchema,
      responseConfig: cmcpAiFix.responseConfig, risk: cmcpDebugTool.risk, enabled: cmcpDebugTool.enabled,
    });
    cmcpDebugTool = updated;
    // Re-render the argument form with the new schema, keeping what was typed where names still match.
    const typed = {};
    cmcpEl.dbgFields.querySelectorAll("[data-arg-name]").forEach(el => {
      if (el.value !== "") typed[el.dataset.argName] = el.value;
    });
    cmcpOpenDebug(updated);
    cmcpSetDebugArgs(typed);
    cmcpEl.dbgRun.click();
  } catch (e) {
    cmcpEl.dbgAiFixReason.textContent = e.message;
  } finally {
    cmcpEl.dbgApplyFix.disabled = false;
  }
});

// --- call log ---

async function loadCompanyMcpCallsPage() {
  if (!cmcpEl.callRows) return;
  await cmcpLoadCalls();
}

async function cmcpLoadCalls() {
  const params = { size: "200" };
  if (cmcpEl.callTool.value.trim()) params.tool = cmcpEl.callTool.value.trim();
  if (cmcpEl.callStatus.value) params.status = cmcpEl.callStatus.value;
  try {
    const res = await api.cmcpCalls(params);
    cmcpState.calls = (res && res.items) || [];
  } catch (e) {
    showToast(e.message, true);
    cmcpState.calls = [];
  }
  cmcpRenderCalls();
}

function cmcpRenderCalls() {
  cmcpEl.callRows.replaceChildren(...cmcpState.calls.map(c => {
    const tr = document.createElement("tr");
    const cell = text => { const td = document.createElement("td"); td.textContent = text == null ? "" : text; return td; };
    const status = document.createElement("td");
    const badge = document.createElement("span");
    badge.className = "status-badge " + (c.status === "ok" ? "is-model-ok" : "is-model-unready");
    badge.textContent = c.status + (c.httpStatus != null ? " · " + c.httpStatus : "");
    status.appendChild(badge);
    tr.append(cell(c.createdAt ? new Date(c.createdAt).toLocaleString() : "—"), cell(c.tool), cell(c.userId || "—"),
      cell(c.runKind || "—"), status, cell(c.confirmedBy || "—"), cell(String(c.durationMs)),
      cell(c.paramsDigest || "—"), cell(c.reason || ""));
    return tr;
  }));
  cmcpEl.callsEmpty.hidden = cmcpState.calls.length > 0;
}

cmcpEl.callRefresh?.addEventListener("click", () => cmcpLoadCalls());
