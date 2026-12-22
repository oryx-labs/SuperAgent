// SuperAgent UI — Company MCP: a write / high-risk tool call waiting for the initiator's confirmation
// (docs/superagent-company-mcp.html §5.10). The agent's turn is waiting until this person confirms or cancels.
// Classic script sharing one global scope with the others; index.html loads it after company-mcp.js.
"use strict";

Object.assign(api, {
  cmcpConfirmations: params => fetch("/api/v1/company-mcp/confirmations?" + new URLSearchParams(params)).then(kbJson),
  cmcpConfirmationAction: (id, action) =>
    kbPost("/api/v1/company-mcp/confirmations/" + encodeURIComponent(id) + "/" + action, {}),
});

const cmcpConfirm = {
  chatDock: document.getElementById("cmcpConfirmDock"),
  taskDock: document.getElementById("taskCmcpConfirmDock"),
  sig: "",
  key: "",
  busy: false,
};

function cmcpConfirmCard(c, onDone) {
  const card = document.createElement("div");
  card.className = "cmcp-confirm__card is-" + c.risk;
  card.dataset.cid = c.id;
  const text = document.createElement("div");
  text.className = "cmcp-confirm__text";
  const title = document.createElement("b");
  title.textContent = L("cmcp.confirmTitle", {
    system: c.systemName || c.systemId, tool: c.operationName || c.tool, risk: L("cmcp.risk." + c.risk),
  });
  const detail = document.createElement("span");
  detail.textContent = [c.method, c.path].filter(Boolean).join(" ") + (c.paramsDigest ? " · " + c.paramsDigest : "");
  const hint = document.createElement("span");
  hint.textContent = L("cmcp.confirmHint");
  text.append(title, detail, hint);
  const actions = document.createElement("div");
  actions.className = "cmcp-confirm__actions";
  const act = (label, action, cls) => {
    const b = document.createElement("button");
    b.type = "button";
    b.className = "btn " + cls;
    b.textContent = label;
    b.addEventListener("click", async () => {
      actions.querySelectorAll("button").forEach(x => { x.disabled = true; });
      try {
        await api.cmcpConfirmationAction(c.id, action);
        showToast(action === "confirm" ? L("cmcp.confirmed") : L("cmcp.cancelled"), false);
        onDone();
      } catch (e) {
        showToast(e.message, true);
        actions.querySelectorAll("button").forEach(x => { x.disabled = false; });
      }
    });
    return b;
  };
  actions.append(act(L("cmcp.confirmCancel"), "cancel", "btn--ghost"), act(L("cmcp.confirmGo"), "confirm", "btn--primary"));
  card.append(text, actions);
  return card;
}

function drawCmcpConfirmations(dock, list, key, onDone) {
  const sig = key + "|" + list.map(c => c.id).join(",");
  if (sig === cmcpConfirm.sig) return; // never redrawn under the user's hand for nothing
  cmcpConfirm.sig = sig;
  dock.hidden = list.length === 0;
  dock.replaceChildren(...list.map(c => cmcpConfirmCard(c, onDone)));
}

async function refreshCmcpConfirmations() {
  if (cmcpConfirm.busy || document.hidden) return;
  const taskOpen = !tel.detailView.hidden && task.id;
  const chatPane = document.querySelector('[data-pane="chat"]');
  const chatOpen = chatPane && !chatPane.hidden && activeAgentId;
  if (!taskOpen && !chatOpen) {
    if (cmcpConfirm.sig !== "") {
      cmcpConfirm.sig = "";
      cmcpConfirm.chatDock.hidden = true;
      cmcpConfirm.chatDock.replaceChildren();
      cmcpConfirm.taskDock.hidden = true;
      cmcpConfirm.taskDock.replaceChildren();
    }
    return;
  }
  const params = taskOpen ? { taskId: task.id } : { agentId: activeAgentId };
  const dock = taskOpen ? cmcpConfirm.taskDock : cmcpConfirm.chatDock;
  const other = taskOpen ? cmcpConfirm.chatDock : cmcpConfirm.taskDock;
  if (!other.hidden) { other.hidden = true; other.replaceChildren(); }
  const key = taskOpen ? "task:" + task.id : "agent:" + activeAgentId;
  cmcpConfirm.busy = true;
  let list = [];
  try { list = (await api.cmcpConfirmations(params)) || []; } catch (e) { return; }
  cmcpConfirm.busy = false;
  drawCmcpConfirmations(dock, list, key, () => { cmcpConfirm.sig = ""; refreshCmcpConfirmations(); });
}

refreshCmcpConfirmations();
setInterval(refreshCmcpConfirmations, 1500);
