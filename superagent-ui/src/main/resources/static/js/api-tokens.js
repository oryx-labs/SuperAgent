// Open API tokens: long-lived credentials outside systems send to call /api/v1 as the user each is bound to.
// The secret is shown once at creation; only its hash is kept. Classic script sharing one global scope.
"use strict";

Object.assign(api, {
  apiTokens: () => fetch("/api/v1/admin/api-tokens").then(kbJson),
  createApiToken: body => kbPost("/api/v1/admin/api-tokens", body),
  revokeApiToken: id => fetch("/api/v1/admin/api-tokens/" + encodeURIComponent(id) + "/revoke", { method: "POST" }).then(kbJson),
});

const apt = {
  rows: document.getElementById("aptRows"),
  empty: document.getElementById("aptEmpty"),
  add: document.getElementById("aptAdd"),
  modal: document.getElementById("aptModal"),
  form: document.getElementById("aptForm"),
  name: document.getElementById("aptName"),
  user: document.getElementById("aptUser"),
  expires: document.getElementById("aptExpires"),
  error: document.getElementById("aptError"),
  secretModal: document.getElementById("aptSecretModal"),
  secretValue: document.getElementById("aptSecretValue"),
  secretCopy: document.getElementById("aptSecretCopy"),
};
let aptList = [];
let aptUsers = [];

async function loadApiTokens() {
  try {
    aptList = (await api.apiTokens()) || [];
  } catch (e) {
    aptList = [];
    showToast(e.message, true);
  }
  try {
    const res = await api.listUsers();
    aptUsers = (res && res.data) || [];
  } catch (e) {
    aptUsers = [];
  }
  renderApiTokens();
}

function renderApiTokens() {
  apt.rows.replaceChildren(...aptList.map(aptRow));
  apt.empty.hidden = aptList.length > 0;
}

function aptUserLabel(userId, userName) {
  if (userName) return userName;
  const u = aptUsers.find(x => x.id === userId);
  return u ? userLabel(u) : (userId || "—");
}

function aptRow(t) {
  const tr = document.createElement("tr");
  tr.className = "cred-row";
  tr.classList.toggle("is-off", t.status !== "active");
  const cell = (text, cls) => {
    const td = document.createElement("td");
    if (cls) td.className = cls;
    td.textContent = text;
    td.title = text;
    return td;
  };

  const status = document.createElement("td");
  const badge = document.createElement("span");
  const st = t.status || "active";
  badge.className = "status-badge is-cred-" + (st === "active" ? "ok" : st === "expired" ? "error" : "off");
  badge.textContent = L("apt.status." + st);
  status.appendChild(badge);

  const actions = document.createElement("td");
  actions.className = "ctable__actions-col";
  const wrap = document.createElement("div");
  wrap.className = "cell-actions";
  if (st !== "revoked") {
    wrap.append(linkBtn(L("apt.revoke"), async () => {
      if (!(await uiConfirm({
        tone: "danger",
        title: L("apt.revokeTitle", { name: t.name }),
        note: L("apt.revokeNote"),
        confirmText: L("apt.revoke"),
      }))) return;
      try {
        await api.revokeApiToken(t.id);
        showToast(L("apt.revoked"), false);
      } catch (e) {
        showToast(e.message, true);
      }
      loadApiTokens();
    }, "link-btn--muted"));
  }
  actions.appendChild(wrap);

  tr.append(
    cell(t.name, "c-name"),
    cell((t.prefix || "") + "…", "cred-key"),
    cell(aptUserLabel(t.userId, t.userName)),
    status,
    cell(formatDateTime(t.createdAt)),
    cell(formatDateTime(t.lastUsedAt)),
    cell(t.expiresAt ? formatDateTime(t.expiresAt) : L("apt.never")),
    actions);
  return tr;
}

function openApiTokenForm() {
  apt.form.reset();
  apt.error.hidden = true;
  apt.user.replaceChildren();
  const placeholder = document.createElement("option");
  placeholder.value = "";
  placeholder.textContent = L("apt.selectUser");
  apt.user.appendChild(placeholder);
  for (const u of aptUsers) {
    if (u.enabled === false) continue;
    const opt = document.createElement("option");
    opt.value = u.id;
    opt.textContent = userLabel(u) + " (" + u.username + ")";
    apt.user.appendChild(opt);
  }
  apt.modal.hidden = false;
  apt.name.focus();
}

function closeApiTokenForm() {
  apt.modal.hidden = true;
  apt.error.hidden = true;
}

function showApiTokenSecret(plaintext) {
  apt.secretValue.value = plaintext;
  apt.secretModal.hidden = false;
}

function closeApiTokenSecret() {
  apt.secretModal.hidden = true;
  apt.secretValue.value = "";
}

async function copyApiTokenSecret() {
  const text = apt.secretValue.value;
  if (!text) return;
  try {
    await navigator.clipboard.writeText(text);
    showToast(L("apt.copied"), false);
    return;
  } catch (e) { /* fall back below */ }
  apt.secretValue.select();
  try {
    if (document.execCommand("copy")) {
      showToast(L("apt.copied"), false);
      return;
    }
  } catch (e) { /* fall through */ }
  showToast(L("apt.copyFailed"), true);
}

apt.add?.addEventListener("click", openApiTokenForm);
apt.modal?.querySelectorAll("[data-close]").forEach(x => x.addEventListener("click", closeApiTokenForm));
apt.secretModal?.querySelectorAll("[data-close]").forEach(x => x.addEventListener("click", closeApiTokenSecret));
apt.secretCopy?.addEventListener("click", copyApiTokenSecret);
apt.form?.addEventListener("submit", async e => {
  e.preventDefault();
  apt.error.hidden = true;
  const name = apt.name.value.trim();
  const userId = apt.user.value;
  const local = apt.expires.value;
  if (!name) {
    apt.error.textContent = L("apt.errName");
    apt.error.hidden = false;
    return;
  }
  if (!userId) {
    apt.error.textContent = L("apt.errUser");
    apt.error.hidden = false;
    return;
  }
  const when = local ? new Date(local) : null;
  const expiresAt = when && !isNaN(when.getTime()) ? when.toISOString() : null;
  try {
    const created = await api.createApiToken({ name, userId, expiresAt });
    closeApiTokenForm();
    loadApiTokens();
    if (created && created.plaintext) showApiTokenSecret(created.plaintext);
  } catch (err) {
    apt.error.textContent = err.message;
    apt.error.hidden = false;
  }
});
