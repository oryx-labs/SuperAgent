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
  credFields: document.getElementById("lcCredFields"),
  credHint: document.getElementById("lcCredHint"),
  codeTtl: document.getElementById("lcCodeTtl"),
  resendInterval: document.getElementById("lcResendInterval"),
  dailyLimit: document.getElementById("lcDailyLimit"),
  error: document.getElementById("lcError"),
  saveBtn: document.getElementById("lcSaveBtn"),
  status: document.getElementById("lcStatus"),
};

// Schema from the last loaded GET response (smsFields keyed by provider id).
let _providerFields = {};
let _credentialsSet = false;
let _loadedProvider = "";

function renderCredFields(fields) {
  if (!lcel.credFields) return;
  lcel.credFields.replaceChildren();
  if (!fields || fields.length === 0) return;
  fields.forEach(f => {
    const label = document.createElement("label");
    label.className = "field";
    const span = document.createElement("span");
    span.textContent = f.label;
    const input = document.createElement("input");
    input.type = f.secret ? "password" : "text";
    input.id = "lcCred_" + f.id;
    input.name = f.id;
    input.maxLength = 256;
    input.placeholder = f.placeholder || L("lc.accessKeyPh");
    if (f.secret) input.autocomplete = "new-password";
    label.appendChild(span);
    label.appendChild(input);
    lcel.credFields.appendChild(label);
    if (f.required) {
      const err = document.createElement("span");
      err.id = "lcCredErr_" + f.id;
      err.className = "field-error";
      err.style.cssText = "color:var(--danger,#c0392b);font-size:11px;display:block;margin-top:2px;min-height:14px";
      lcel.credFields.appendChild(err);
    }
  });
  applyI18n(lcel.credFields);
}

function populateProviderDropdown(options, currentProvider) {
  if (!lcel.smsProvider || !options) return;
  lcel.smsProvider.replaceChildren();
  options.forEach(opt => {
    const el = document.createElement("option");
    el.value = opt.id;
    el.textContent = opt.label;
    lcel.smsProvider.appendChild(el);
  });
  lcel.smsProvider.value = currentProvider || (options.length ? options[0].id : "");
}

function renderLoginConfig(data) {
  if (!data || !lcel.form) return;
  lcel.passwordEnabled.checked = data.passwordEnabled !== false;
  lcel.phoneEnabled.checked = data.phoneEnabled === true;
  lcel.forceSso.checked = data.ssoForced === true;
  lcel.forceMfa.checked = data.mfaForced === true;
  lcel.signName.value = data.signName || "";
  lcel.templateCode.value = data.loginTemplateCode || "";
  lcel.credHint.textContent = L(data.smsCredentialsSet ? "lc.credSet" : "lc.credNotSet");
  _credentialsSet = data.smsCredentialsSet === true;
  _loadedProvider = data.smsProvider || "aliyun";
  lcel.codeTtl.value = data.codeTtlMinutes ?? 5;
  lcel.resendInterval.value = data.resendIntervalSeconds ?? 60;
  lcel.dailyLimit.value = data.dailyLimit ?? 10;

  // Build provider dropdown from server schema (smsProviderOptions) if present.
  if (data.smsProviderOptions && data.smsProviderOptions.length) {
    populateProviderDropdown(data.smsProviderOptions, data.smsProvider || "aliyun");
  } else if (!lcel.smsProvider.options.length) {
    // Fallback: single aliyun option when server returns no schema.
    const opt = document.createElement("option");
    opt.value = "aliyun";
    opt.textContent = L("lc.providerAliyun");
    lcel.smsProvider.appendChild(opt);
  }

  // Index fields by provider for switching.
  _providerFields = {};
  if (data.smsProviderOptions) {
    data.smsProviderOptions.forEach(opt => {
      _providerFields[opt.id] = opt.fields || [];
    });
  } else {
    // Legacy: aliyun only
    _providerFields["aliyun"] = [
      { id: "accessKeyId", label: L("lc.accessKeyId"), placeholder: L("lc.accessKeyPh"), secret: false, required: true },
      { id: "accessKeySecret", label: L("lc.accessKeySecret"), placeholder: L("lc.accessKeyPh"), secret: true, required: true },
    ];
  }

  renderCredFields(_providerFields[lcel.smsProvider.value] || []);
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

// Re-render credential fields when the provider changes.
if (lcel.smsProvider) {
  lcel.smsProvider.addEventListener("change", () => {
    renderCredFields(_providerFields[lcel.smsProvider.value] || []);
  });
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
    // Validate required credential fields (when no credentials stored yet, or provider has changed).
    const providerSwitched = lcel.smsProvider.value !== _loadedProvider;
    if (!_credentialsSet || providerSwitched) {
      const selectedFields = _providerFields[lcel.smsProvider.value] || [];
      let missingRequired = false;
      selectedFields.forEach(f => {
        const errEl = document.getElementById("lcCredErr_" + f.id);
        if (!f.required) return;
        const input = document.getElementById("lcCred_" + f.id);
        if (input && input.value.trim() === "") {
          if (errEl) errEl.textContent = L("lc.errRequiredCred");
          missingRequired = true;
        } else {
          if (errEl) errEl.textContent = "";
        }
      });
      if (missingRequired) return;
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
      // Collect credential fields (non-blank only).
      const smsCredentials = {};
      if (lcel.credFields) {
        lcel.credFields.querySelectorAll("input").forEach(input => {
          if (input.value.trim()) smsCredentials[input.name] = input.value.trim();
        });
      }
      if (Object.keys(smsCredentials).length) body.smsCredentials = smsCredentials;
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
