// SuperAgent UI — Admin: the cluster's nodes (docs/prd/superagent-cluster.html).
// Classic script sharing one global scope with the others; index.html loads them in order.
"use strict";

Object.assign(api, {
  clGet: () => fetch("/api/v1/admin/cluster").then(kbJson),
});

const clEl = {
  status: document.getElementById("clStatus"),
  nodeRows: document.getElementById("clNodeRows"),
  nodesEmpty: document.getElementById("clNodesEmpty"),
};
let clState = null;
let clTimer = null;
const CL_REFRESH_MS = 5000; // heartbeat every 5 s: the online state follows it

async function loadCluster() {
  if (!clEl.nodeRows) return;
  clearTimeout(clTimer);
  clTimer = null;
  try {
    clState = await api.clGet();
  } catch (e) {
    clEl.status.textContent = e.message || "";
    clEl.nodeRows.replaceChildren();
    clEl.nodesEmpty.hidden = true;
  }
  if (clState) renderCluster();
  if (currentView === "cluster") clTimer = setTimeout(loadCluster, CL_REFRESH_MS);
}

function renderCluster() {
  const at = iso => (iso ? new Date(iso).toLocaleString() : "—");
  const cur = (clState.nodes || []).find(n => n.current);
  clEl.status.textContent = L(clState.draining ? "cl.draining" : "cl.active")
    + (cur ? " " + L(cur.online ? "cl.thisNodeOnline" : "cl.thisNodeOffline") : "");
  clEl.status.className = "field-hint text" + (clState.draining ? " is-error" : "");

  clEl.nodeRows.replaceChildren(...clState.nodes.map(n => {
    const tr = document.createElement("tr");
    const name = document.createElement("td");
    name.textContent = n.nodeId;
    const roles = document.createElement("td");
    roles.textContent = n.roles;
    const addr = document.createElement("td");
    addr.textContent = n.address || "—";
    const ver = document.createElement("td");
    ver.textContent = n.version || "—";
    const seen = document.createElement("td");
    if (n.lastSeenAt) {
      seen.textContent = relativeTime(n.lastSeenAt);
      seen.title = at(n.lastSeenAt);
    } else {
      seen.textContent = "—";
    }
    const state = document.createElement("td");
    const dot = document.createElement("span");
    dot.className = "wk-dot" + (n.online ? " is-on" : "");
    state.append(dot, document.createTextNode(L(n.online ? "cl.online" : "cl.offline")));
    const tags = [];
    if (n.current) tags.push(L("cl.thisNode"));
    if (n.draining) tags.push(L("cl.drainingTag"));
    if (tags.length) state.appendChild(document.createTextNode(" · " + tags.join(" · ")));
    tr.append(name, roles, addr, ver, seen, state);
    return tr;
  }));
  clEl.nodesEmpty.hidden = clState.nodes.length > 0;
}
