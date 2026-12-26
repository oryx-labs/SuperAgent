// SuperAgent UI — Next-reply prediction in the composer: a grey ghost of what you're likely to say next, Tab accepts.
// Read-only: the prediction is never saved, sent, or written into the conversation. Off by default (Personal settings).
// Classic script sharing one global scope with the others; index.html loads it after core.js and agent-form.js.
"use strict";

const chatSuggest = {
  enabled: false,      // the signed-in user's switch (GET /chat/suggest/enabled)
  loaded: false,
  suggestion: "",      // prediction for the current reply ("" when none)
  replyKey: "",        // sessionId + assistant message id the prediction belongs to
  requested: [],       // reply keys already asked about (bounded): one request per reply
  abort: null,
  timer: 0,
  hintTimer: 0,
  composing: false,    // IME composition in progress
  accepted: false,     // the prediction was accepted into the input
};

const CHAT_SUGGEST_TIMEOUT = 3000;
const CHAT_SUGGEST_MAX_KEYS = 40;

function chatSuggestTouch() {
  return (navigator.maxTouchPoints || 0) > 0 || window.matchMedia("(pointer: coarse)").matches;
}

function chatSuggestIdle() {
  if (typeof streaming !== "undefined" && streaming) return false;
  if (typeof liveWatch !== "undefined" && liveWatch && liveWatch.mine) return false;
  return true;
}

function chatSuggestVisible() {
  return !!chatSuggest.suggestion && !!el.ghost && !el.ghost.hidden;
}

function chatSuggestHintVisible() {
  return !!el.suggestHint && !el.suggestHint.hidden;
}

function chatSuggestHint(show) {
  if (!el.suggestHint) return;
  clearTimeout(chatSuggest.hintTimer);
  if (!show) {
    el.suggestHint.hidden = true;
    el.suggestHint.textContent = "";
    return;
  }
  el.suggestHint.textContent = L("chat.suggestHint");
  el.suggestHint.hidden = false;
  chatSuggest.hintTimer = setTimeout(() => { if (el.suggestHint) el.suggestHint.hidden = true; }, 10000);
}

function chatSuggestAbort() {
  if (chatSuggest.abort) {
    chatSuggest.abort.abort();
    chatSuggest.abort = null;
  }
  clearTimeout(chatSuggest.timer);
}

/** Draws the ghost for the current input: whole prediction when empty, remainder when the typed prefix matches. */
function chatSuggestSync() {
  const ghost = el.ghost;
  if (!ghost || !el.input) return;
  const suggestion = chatSuggest.suggestion;
  const typed = el.input.value || "";
  let rest = "";
  let show = false;
  if (suggestion && !chatSuggest.accepted && !chatSuggest.composing && !chatSuggestTouch()
      && !(typeof superMode !== "undefined" && superMode) && chatSuggestIdle()) {
    if (!typed) {
      show = true;
      rest = suggestion;
    } else if (suggestion.length > typed.length
        && suggestion.toLowerCase().startsWith(typed.toLowerCase())) {
      show = true;
      rest = suggestion.slice(typed.length);
    }
  }
  if (!show) {
    const wasShown = !ghost.hidden;
    ghost.hidden = true;
    ghost.textContent = "";
    ghost.style.height = "";
    if (el.composer) el.composer.classList.remove("has-ghost");
    if (wasShown && typeof autoGrow === "function") autoGrow();
    return;
  }
  if (el.composer) el.composer.classList.add("has-ghost");
  ghost.textContent = "";
  if (typed) {
    const pre = document.createElement("span");
    pre.className = "composer__ghost-typed";
    pre.textContent = typed;
    ghost.appendChild(pre);
  }
  const tail = document.createElement("span");
  tail.textContent = rest;
  ghost.appendChild(tail);
  ghost.hidden = false;
  ghost.style.top = el.input.offsetTop + "px"; // below the image tray when attachments are staged
  ghost.style.height = "";
  const h = Math.min(Math.max(ghost.scrollHeight, el.input.offsetHeight), 180);
  ghost.style.height = h + "px";
  if (h > el.input.offsetHeight) el.input.style.height = h + "px";
  ghost.scrollTop = el.input.scrollTop;
}

function chatSuggestClear() {
  chatSuggestAbort();
  chatSuggest.suggestion = "";
  chatSuggest.replyKey = "";
  chatSuggest.accepted = false;
  chatSuggestSync();
  chatSuggestHint(false);
}

function chatSuggestAccept() {
  if (!chatSuggestVisible()) return;
  const s = chatSuggest.suggestion;
  chatSuggest.accepted = true;
  el.input.value = s;
  el.input.setSelectionRange(s.length, s.length);
  if (typeof autoGrow === "function") autoGrow();
  chatSuggestSync();
  chatSuggestHint(true);
  el.input.focus();
}

async function chatSuggestLoad() {
  if (chatSuggest.loaded) return chatSuggest.enabled;
  try {
    const res = await api.chatSuggestEnabled();
    if (res && res.code === "ok" && res.data) {
      chatSuggest.enabled = !!res.data.enabled;
      chatSuggest.loaded = true;
    }
  } catch (e) { /* stay off */ }
  return chatSuggest.enabled;
}

function chatSuggestSetEnabled(on) {
  chatSuggest.enabled = !!on;
  chatSuggest.loaded = true;
  if (!on) chatSuggestClear();
}

/** Called when a reply is shown and the conversation is idle: asks for one prediction for that reply. */
async function chatSuggestOnIdle() {
  if (!el.ghost || !el.input) return;
  if (chatSuggestTouch() || (typeof superMode !== "undefined" && superMode)) { chatSuggestClear(); return; }
  if (!chatSuggestIdle()) { chatSuggestClear(); return; }
  const all = el.messages.querySelectorAll(".msg");
  const last = all[all.length - 1];
  if (!last || !last.classList.contains("msg--agent") || last.classList.contains("msg--background")
      || last.classList.contains("msg--unanswered")) { chatSuggestClear(); return; }
  if (el.input.value !== "") return;
  const sid = (typeof activeSessionId !== "undefined" && activeSessionId) || last.dataset.sid || "";
  if (!sid) return;
  const key = sid + ":" + (last.dataset.mid || "");
  if (chatSuggest.replyKey === key || chatSuggest.requested.includes(key)) return;
  if (!chatSuggest.loaded) {
    await chatSuggestLoad();
    if (!chatSuggest.enabled || !chatSuggestIdle() || el.input.value !== "") return;
    if ((typeof activeSessionId !== "undefined" && activeSessionId) !== sid) return;
    const now = el.messages.querySelectorAll(".msg");
    if (now[now.length - 1] !== last) return;
  }
  if (!chatSuggest.enabled) return;
  chatSuggestClear();
  chatSuggest.replyKey = key;
  chatSuggest.requested.push(key);
  if (chatSuggest.requested.length > CHAT_SUGGEST_MAX_KEYS) chatSuggest.requested.shift();
  const ac = new AbortController();
  chatSuggest.abort = ac;
  chatSuggest.timer = setTimeout(() => ac.abort(), CHAT_SUGGEST_TIMEOUT);
  try {
    const res = await api.chatSuggest({ sessionId: sid, prefix: "" }, ac.signal);
    if (chatSuggest.abort !== ac) return;
    if (!res || res.code !== "ok" || !res.data || typeof res.data.suggestion !== "string") return;
    if (!chatSuggestIdle() || el.input.value !== "" || chatSuggest.replyKey !== key) return;
    const s = res.data.suggestion.trim();
    if (!s) return;
    chatSuggest.suggestion = s;
    chatSuggest.accepted = false;
    chatSuggestSync();
  } catch (e) {
    /* timeout, network error or abort: no ghost, no message */
  } finally {
    clearTimeout(chatSuggest.timer);
    if (chatSuggest.abort === ac) chatSuggest.abort = null;
  }
}

if (el.input && el.ghost) {
  el.input.addEventListener("compositionstart", () => {
    chatSuggest.composing = true;
    chatSuggestSync();
  });
  el.input.addEventListener("compositionend", () => {
    chatSuggest.composing = false;
    chatSuggestSync();
  });
  el.input.addEventListener("input", () => {
    chatSuggestHint(false);
    chatSuggestSync();
  });
  el.input.addEventListener("scroll", () => {
    if (el.ghost && !el.ghost.hidden) el.ghost.scrollTop = el.input.scrollTop;
  });
  el.input.addEventListener("keydown", e => {
    if (chatSuggest.composing || e.isComposing || e.keyCode === 229) return;
    if (e.key === "Tab" && !e.shiftKey && !e.ctrlKey && !e.metaKey && !e.altKey) {
      if (chatSuggestTouch() || (typeof superMode !== "undefined" && superMode)) return;
      if (!chatSuggestVisible()) return;
      e.preventDefault();
      e.stopPropagation();
      chatSuggestAccept();
      return;
    }
    if (e.key === "Escape" && !e.shiftKey && !e.ctrlKey && !e.metaKey && !e.altKey) {
      if (!chatSuggestVisible()) return;
      e.preventDefault();
      chatSuggestClear();
      return;
    }
    if (e.key === "Enter" && !e.shiftKey && !e.ctrlKey && !e.metaKey && !e.altKey) {
      if (!chatSuggestHintVisible()) return;
      e.preventDefault();
      e.stopPropagation();
      chatSuggestHint(false);
      if (chatSuggestIdle()) el.composer.requestSubmit();
      return;
    }
  }, true);
  el.composer.addEventListener("submit", () => chatSuggestClear());
  window.addEventListener("resize", () => chatSuggestSync());
}
