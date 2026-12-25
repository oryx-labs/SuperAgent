// SuperAgent UI — "Confirm for me": the user's rules (global in personal settings, per project in project settings),
// and taking a confirmation back from the to-do item while its task hasn't started. What was confirmed is in the
// SuperAgent run log. Classic script sharing one global scope; loaded after todo.js.
"use strict";

Object.assign(api, {
  proxyRule: projectId => fetch("/api/v1/proxy-confirm/rule" + (projectId ? "?projectId=" + encodeURIComponent(projectId) : "")).then(kbJson),
  proxyRuleSave: (projectId, body) => fetch("/api/v1/proxy-confirm/rule" + (projectId ? "?projectId=" + encodeURIComponent(projectId) : ""), {
    method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body),
  }).then(kbJson),
  proxyRuleInherit: projectId => fetch("/api/v1/proxy-confirm/rule?projectId=" + encodeURIComponent(projectId), { method: "DELETE" }).then(kbJson),
  proxyRevoke: id => kbPost("/api/v1/proxy-confirm/records/" + id + "/revoke", {}),
  advancementRuns: limit => fetch("/api/v1/advancement/runs?limit=" + (limit || 30)).then(kbJson),
  advancementStop: () => kbPost("/api/v1/advancement/stop", {}),
});

/** Fills {@code box} with the rule for {@code projectId} (empty: the user's own global rule). */
async function renderProxyConfirmPanel(box, projectId) {
  box.replaceChildren();
  let rule;
  try { rule = await api.proxyRule(projectId); } catch (e) { box.textContent = e.message; return; }
  const save = async () => {
    // The switch carries the ticks as shown (tier 1 starts ticked); the ticks are kept while it is off.
    const types = [...box.querySelectorAll("input[data-type]:checked")].map(i => i.dataset.type);
    try {
      await api.proxyRuleSave(projectId, { enabled: master.checked, types });
      await renderProxyConfirmPanel(box, projectId);
    } catch (e) { showToast(e.message, true); }
  };
  const master = document.createElement("input");
  master.type = "checkbox";
  master.checked = rule.enabled;
  master.addEventListener("change", save);
  const head = document.createElement("label");
  head.className = "pc-row pc-row--master";
  const title = document.createElement("span");
  title.textContent = L(projectId ? "pc.projectOn" : "pc.on");
  head.append(master, title);

  const tierGroup = tier => {
    const group = document.createElement("div");
    group.className = "proxy-tier proxy-tier--" + tier;
    const h = document.createElement("h4");
    h.textContent = L("pc.tier" + tier);
    group.append(h);
    rule.types.filter(t => t.tier === tier).forEach(t => {
      const row = document.createElement("label");
      row.className = "pc-row" + (tier === 3 ? " is-locked" : "");
      const cb = document.createElement("input");
      cb.type = "checkbox";
      cb.dataset.type = t.type;
      cb.checked = t.enabled;
      cb.disabled = tier === 3;
      cb.addEventListener("change", save);
      const text = document.createElement("span");
      text.textContent = L("pc.type." + t.type) + (tier === 2 ? " · " + L(t.revocable ? "pc.revocable" : "pc.irrevocable") : "");
      row.append(cb, text);
      group.append(row);
    });
    if (tier === 3) {
      const why = document.createElement("p");
      why.className = "settings-form__hint";
      why.textContent = L("pc.tier3Why");
      group.append(why);
    }
    return group;
  };

  const projectNotes = () => {
    const notes = [];
    if (!projectId) return notes;
    const note = document.createElement("p");
    note.className = "settings-form__hint";
    note.textContent = rule.inherited ? L("pc.inherited") : L("pc.own");
    notes.push(note);
    if (!rule.inherited) {
      const back = document.createElement("button");
      back.type = "button";
      back.className = "link-btn";
      back.textContent = L("pc.inherit");
      back.addEventListener("click", async () => {
        try { await api.proxyRuleInherit(projectId); await renderProxyConfirmPanel(box, projectId); } catch (e) { showToast(e.message, true); }
      });
      notes.push(back);
    }
    return notes;
  };

  // The personal settings page: two panels side by side — what SuperAgent may confirm for the user (tiers 1 and 2),
  // and what always needs the user plus the automation controls.
  if (box.classList.contains("proxy-confirm--page")) {
    const sub = document.createElement("p");
    sub.className = "field-hint pc-page__sub";
    sub.textContent = L("pc.sub");
    const left = document.createElement("section");
    left.className = "settings-card";
    const leftTitle = document.createElement("h3");
    leftTitle.className = "settings-card__title";
    leftTitle.textContent = L("pc.rulesTitle");
    left.append(leftTitle, head, ...projectNotes(), tierGroup(1), tierGroup(2));
    const right = document.createElement("section");
    right.className = "settings-card";
    const rightTitle = document.createElement("h3");
    rightTitle.className = "settings-card__title";
    rightTitle.textContent = L("pc.alwaysTitle");
    const controls = document.createElement("h4");
    controls.className = "pc-controls-title";
    controls.textContent = L("pc.controlsTitle");
    right.append(rightTitle, tierGroup(3), controls, advancementTools(box));
    const grid = document.createElement("div");
    grid.className = "pc-grid";
    grid.append(left, right);
    box.append(sub, grid);
    return;
  }

  box.append(head, ...projectNotes());
  [1, 2, 3].forEach(tier => box.append(tierGroup(tier)));
  if (!projectId) {
    box.append(advancementTools(box));
  }
}

/** Stop-all and the records behind "confirm for me": the two things this panel should be able to do. */
function advancementTools(box) {
  const wrap = document.createElement("div");
  wrap.className = "pc-advance";

  const stop = document.createElement("button");
  stop.type = "button";
  stop.className = "btn btn--danger";
  stop.textContent = L("pc.stopAll");
  stop.addEventListener("click", async () => {
    try {
      await api.advancementStop();
      showToast(L("pc.stopAllDone"));
      await renderProxyConfirmPanel(box, null); // the switch above now shows it off
    } catch (e) { showToast(e.message, true); }
  });
  const hint = document.createElement("p");
  hint.className = "settings-form__hint";
  hint.textContent = L("pc.stopAllHint");
  wrap.append(stop, hint);

  const details = document.createElement("details");
  details.className = "pc-runs";
  const summary = document.createElement("summary");
  summary.textContent = L("pc.runs");
  const list = document.createElement("div");
  list.className = "pc-runs__list";
  details.append(summary, list);
  details.addEventListener("toggle", async () => {
    if (!details.open) return;
    list.textContent = "…";
    let rows;
    try { rows = await api.advancementRuns(30); } catch (e) { list.textContent = e.message; return; }
    list.replaceChildren(...(rows.length ? rows.map(runRow) : [emptyRuns()]));
  });
  wrap.append(details);
  return wrap;
}

function emptyRuns() {
  const p = document.createElement("p");
  p.className = "settings-form__hint";
  p.textContent = L("pc.runsEmpty");
  return p;
}

function runRow(r) {
  const row = document.createElement("div");
  row.className = "pc-run";
  const time = document.createElement("span");
  time.className = "pc-run__time";
  time.textContent = r.at ? new Date(r.at).toLocaleString() : "";
  const what = document.createElement("span");
  what.className = "pc-run__what";
  what.textContent = L("pc.run.type." + r.type) + " · " + L("pc.run.action." + r.action)
      + (r.waitKind ? "（" + L("pc.run.kind." + r.waitKind) + "）" : "");
  const reason = document.createElement("p");
  reason.className = "pc-run__reason";
  reason.textContent = r.reason || "";
  row.append(time, what, reason);
  return row;
}

