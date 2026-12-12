// SuperAgent UI — System Settings → Login Configuration (admin).
"use strict";

// Three views of one form: sign-in methods, SMS provider and verification limits share the same Save.
const loginTabBar = document.getElementById("loginTabs");

function showLoginTab(tab) {
  loginTabBar.querySelectorAll("[data-login-tab]").forEach(button => {
    const on = button.dataset.loginTab === tab;
    button.classList.toggle("is-active", on);
    button.setAttribute("aria-selected", String(on));
  });
  document.querySelectorAll("[data-login-panel]").forEach(panel => {
    panel.hidden = panel.dataset.loginPanel !== tab;
  });
}

loginTabBar.addEventListener("click", event => {
  const button = event.target.closest("[data-login-tab]");
  if (button) showLoginTab(button.dataset.loginTab);
});

Object.assign(api, {
  getLoginSettings: () => fetch("/api/v1/settings/login").then(r => r.json()),
  updateLoginSettings: body => fetch("/api/v1/settings/login", {
    method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body),
  }).then(async r => {
    const d = await r.json().catch(() => ({}));
    if (!r.ok) throw new Error(d.message || L("common.saveFailed"));
    return d;
  }),
});

const lcel = {
  form: document.getElementById("loginConfigForm"),
  passwordEnabled: document.getElementById("lcPasswordEnabled"),
  phoneEnabled: document.getElementById("lcPhoneEnabled"),
  forceSso: document.getElementById("lcForceSso"),
  forceMfa: document.getElementById("lcForceMfa"),
  smsProvider: document.getElementById("lcSmsProvider"),
  signName: document.getElementById("lcSignName"),
  templateCode: document.getElementById("lcTemplateCode"),
  accessKeyId: document.getElementById("lcAccessKeyId"),
  accessKeySecret: document.getElementById("lcAccessKeySecret"),
  credHint: document.getElementById("lcCredHint"),
  codeTtl: document.getElementById("lcCodeTtl"),
  resendInterval: document.getElementById("lcResendInterval"),
  dailyLimit: document.getElementById("lcDailyLimit"),
  error: document.getElementById("lcError"),
  saveBtn: document.getElementById("lcSaveBtn"),
  status: document.getElementById("lcStatus"),
};

function renderLoginConfig(data) {
  if (!data || !lcel.form) return;
  lcel.passwordEnabled.checked = data.passwordEnabled !== false;
  lcel.phoneEnabled.checked = data.phoneEnabled === true;
  lcel.forceSso.checked = data.ssoForced === true;
  lcel.forceMfa.checked = data.mfaForced === true;
  lcel.smsProvider.value = data.smsProvider || "aliyun";
  lcel.signName.value = data.signName || "";
  lcel.templateCode.value = data.loginTemplateCode || "";
  lcel.accessKeyId.value = "";
  lcel.accessKeySecret.value = "";
  lcel.credHint.textContent = L(data.smsCredentialsSet ? "lc.credSet" : "lc.credNotSet");
  lcel.codeTtl.value = data.codeTtlMinutes ?? 5;
  lcel.resendInterval.value = data.resendIntervalSeconds ?? 60;
  lcel.dailyLimit.value = data.dailyLimit ?? 10;

}

async function loadLoginConfig() {
  if (!lcel.form) return;
  lcel.error.hidden = true;
  lcel.status.textContent = "";
  try {
    const res = await api.getLoginSettings();
    renderLoginConfig(res && res.data);
  } catch (e) {
    lcel.error.textContent = e.message || L("common.loadFailed");
    lcel.error.hidden = false;
  }
}

if (lcel.form) {
  lcel.form.addEventListener("submit", async e => {
    e.preventDefault();
    lcel.error.hidden = true;
    lcel.status.textContent = "";
    if (!lcel.passwordEnabled.checked && !lcel.phoneEnabled.checked && !lcel.forceSso.checked) {
      lcel.error.textContent = L("lc.errBothOff");
      lcel.error.hidden = false;
      return;
    }
    lcel.saveBtn.disabled = true;
    try {
      const body = {
        passwordEnabled: lcel.passwordEnabled.checked,
        phoneEnabled: lcel.phoneEnabled.checked,
        ssoForced: lcel.forceSso.checked,
        mfaForced: lcel.forceMfa.checked,
        smsProvider: lcel.smsProvider.value,
        signName: lcel.signName.value.trim(),
        loginTemplateCode: lcel.templateCode.value.trim(),
        codeTtlMinutes: Number(lcel.codeTtl.value),
        resendIntervalSeconds: Number(lcel.resendInterval.value),
        dailyLimit: Number(lcel.dailyLimit.value),
      };
      if (lcel.accessKeyId.value.trim()) body.accessKeyId = lcel.accessKeyId.value.trim();
      if (lcel.accessKeySecret.value.trim()) body.accessKeySecret = lcel.accessKeySecret.value.trim();
      const res = await api.updateLoginSettings(body);
      renderLoginConfig(res && res.data);
      lcel.status.textContent = L("settings.saved");
    } catch (err) {
      lcel.error.textContent = err.message;
      lcel.error.hidden = false;
    } finally {
      lcel.saveBtn.disabled = false;
    }
  });
}
