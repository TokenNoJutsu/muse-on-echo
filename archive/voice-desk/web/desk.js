"use strict";

// Everything except an explicitly confirmed Muse request stays on the configured host.
const $ = id => document.getElementById(id);
const ui = {};
document.querySelectorAll("[id]").forEach(el => { ui[el.id] = el; });
const fromDisk = location.protocol === "file:";
// The Echo app marks itself. It has its own Muse app, so the Mac clipboard handoff makes no sense there.
const echo = / VoiceDeskEcho\/1( Muse)?$/.exec(navigator.userAgent);
let micOff = false;   // the Echo's hardware microphone switch, reported by the app
const museApp = () => !!echo && !!config && config.muse !== "direct" && config.apple;
(() => { // WebViews before Chromium 84 ignore gap in flex rows.
  const box = document.createElement("div");
  box.style.cssText = "display:flex;flex-direction:column;row-gap:1px;position:absolute";
  box.append(document.createElement("div"),document.createElement("div"));
  document.body.appendChild(box);
  if (box.scrollHeight !== 1) document.documentElement.classList.add("noGap");
  box.remove();
})();
if (!fromDisk) {
  const manifest = document.createElement("link");
  manifest.rel = "manifest";
  manifest.href = "/desk.webmanifest";
  document.head.appendChild(manifest);
}
let config, provider = "muse", turns = [], busy = false, autoRead = false;
let toastTimer, previousFocus, onDismiss, recording, audio, speechId = 0, playbackButton;
let inboxItem, inboxBusy = false, wakeLock, pendingInstall, displaySaved = false;
window.addEventListener("beforeinstallprompt",event => {
  event.preventDefault();
  pendingInstall = event;
});

function node(tag, text, cls) {
  const el = document.createElement(tag);
  if (text !== undefined) el.textContent = text;
  if (cls) el.className = cls;
  return el;
}
function icon(button, name) {
  button.querySelector("use").setAttribute("href", "#" + name);
}
function clear(el) { while (el.firstChild) el.removeChild(el.firstChild); }
function updateClock() {
  const now = new Date();
  ui.time.textContent = (now.getHours() % 12 || 12) + ":" + String(now.getMinutes()).padStart(2, "0");
  ui.ampm.textContent = now.getHours() >= 12 ? "PM" : "AM";
  ui.date.textContent = now.toLocaleDateString("en-US", {weekday:"long", month:"long", day:"numeric"});
}
updateClock();
setInterval(updateClock, 5000);

async function api(route, data = {}, type = "json") {
  if (fromDisk) throw new Error("Connect to Voice Desk to use an assistant.");
  const pcm = data instanceof ArrayBuffer;
  const ctrl = typeof AbortController !== "undefined" ? new AbortController() : null;
  const timer = setTimeout(() => { if (ctrl) ctrl.abort(); },
    route === "ask" ? 115000 : route === "config" ? 6500 : 65000);
  try {
    const res = await fetch("/api/" + route, {
      method:"POST", credentials:"same-origin", cache:"no-store",
      signal: ctrl ? ctrl.signal : undefined,
      headers:{"X-Voice-Desk":"1", "Content-Type": pcm ? "application/octet-stream" : "application/json"},
      body: pcm ? data : JSON.stringify(data)
    });
    if (!res.ok) {
      const fields = await res.json().catch(() => ({}));
      const error = new Error(fields.error || "Unable to reach Voice Desk.");
      error.code = res.status;
      throw error;
    }
    return type === "audio" ? await res.blob() : await res.json();
  } catch (error) {
    if (error.code && error.name !== "AbortError") throw error;
    throw new Error(route === "ask" && data.provider === "muse"
      ? "No confirmation. Check your Muse side chat before resending."
      : "Can’t reach Voice Desk. Check that the Mac is awake.");
  } finally {
    clearTimeout(timer);
  }
}
function note(message) {
  clearTimeout(toastTimer);
  ui.toast.textContent = message;
  ui.toast.hidden = false;
  toastTimer = setTimeout(() => { ui.toast.hidden = true; }, 4500);
}
function problem(error) {
  const message = error.message || String(error);
  if (ui.shade.hidden) return note(message);
  ui.sheetError.textContent = message;
  ui.sheetError.hidden = false;
}
function closeSheet() {
  const handler = onDismiss;
  onDismiss = null;
  ui.shade.hidden = true;
  clear(ui.sheetBody);
  clear(ui.actions);
  if (handler) handler();
  if (previousFocus && previousFocus.isConnected && previousFocus.tagName === "BUTTON") {
    previousFocus.focus({preventScroll:true});
  }
}
function sheet(title, dismissable = true, closing = null) {
  if (ui.shade.hidden) previousFocus = document.activeElement;
  ui.toast.hidden = true;
  ui.shade.hidden = false;
  ui.sheetTitle.textContent = title;
  ui.dismiss.hidden = !dismissable;
  ui.sheetError.hidden = true;
  clear(ui.sheetBody);
  clear(ui.actions);
  onDismiss = closing;
  ui.sheet.scrollTop = 0;
  if (dismissable) ui.dismiss.focus({preventScroll:true});
}
function line(text, cls) { ui.sheetBody.appendChild(node("p", text, cls)); }
function action(text, fn, primary=false) {
  const b = node("button", text, primary ? "primary" : "");
  b.type = "button";
  b.onclick = async () => {
    if (b.disabled) return;
    b.disabled = true;
    ui.sheetError.hidden = true;
    try { await fn(); } catch (err) { problem(err); }
    finally { b.disabled = b.dataset.busy === "true"; }
  };
  ui.actions.appendChild(b);
  return b;
}
ui.dismiss.onclick = closeSheet;
ui.shade.onclick = e => { if (e.target === ui.shade && !ui.dismiss.hidden) closeSheet(); };
document.addEventListener("keydown", e => {
  if (!ui.keyDeck.hidden) {
    if (e.key==="Escape") { e.preventDefault(); closeKeyboard(false); }
    if (e.key==="Enter" && e.target===ui.keyValue) { e.preventDefault(); closeKeyboard(true); }
    if (e.key==="Tab") {
      const keys=ui.keys.querySelectorAll("input,button");
      if (!e.shiftKey && e.target===keys[keys.length-1]) { e.preventDefault(); ui.keyValue.focus(); }
      if (e.shiftKey && e.target===ui.keyValue) { e.preventDefault(); keys[keys.length-1].focus(); }
    }
    return;
  }
  if (ui.shade.hidden) return;
  if (e.key === "Escape" && !ui.dismiss.hidden) { e.preventDefault(); closeSheet(); }
  if (e.key !== "Tab") return;
  const targets = Array.from(ui.sheet.querySelectorAll("button,input,textarea")).filter(el => !el.disabled && !el.hidden);
  if (!targets.length) { e.preventDefault(); return; }
  const first = targets[0], last = targets[targets.length-1];
  if (!ui.sheet.contains(document.activeElement) || (e.shiftKey && document.activeElement === first)) {
    e.preventDefault(); (e.shiftKey ? last : first).focus();
  } else if (!e.shiftKey && document.activeElement === last) {
    e.preventDefault(); first.focus();
  }
});

function label() { return provider === "muse" ? "Muse" : "On-device"; }
function hasMicAPI() {
  return !!(window.isSecureContext && navigator.mediaDevices && navigator.mediaDevices.getUserMedia &&
            (window.AudioContext || window.webkitAudioContext));
}
function refresh() {
  if (!config) return;
  ui.provider.textContent = label();
  icon(ui.submit,"send");
  ui.mode.textContent = provider === "apple" ? "Apple · Mac" :
    config.muse === "direct" ? "Side chat" : "Mac handoff";
  ui.prompt.placeholder = provider === "muse" ? "Type a question for Muse" : "Ask the on-device model";
  ui.submit.setAttribute("aria-label", provider === "muse" ? "Review question" : "Ask on-device model");
  ui.app.classList.toggle("inChat", turns.length > 0 || busy);
  ui.home.hidden = turns.length > 0 || busy;
  ui.chat.hidden = !ui.home.hidden;
  ui.smallTalk.hidden = !ui.home.hidden || !config.voice || !hasMicAPI();
  const voice = config.voice && hasMicAPI();
  ui.talkLabel.textContent = !voice ? "Tap to type" : micOff ? "Microphone is off" : "Tap to talk";
  ui.talk.classList.toggle("micOff", voice && micOff);
  ui.talk.setAttribute("aria-label", ui.talkLabel.textContent);
  icon(ui.talk, voice ? "mic" : "wave");
  [ui.talk,ui.smallTalk,ui.source,ui.newBtn,ui.prompt,ui.keysBtn].forEach(b => { b.disabled = busy; });
  ui.submit.disabled = busy || !ui.prompt.value.trim();
  ui.soundBtn.disabled = !config.playback;
  ui.soundBtn.setAttribute("aria-pressed", String(autoRead));
  ui.soundBtn.title = autoRead ? "Mute automatic replies" : "Read answers aloud";
  ui.soundBtn.setAttribute("aria-label", ui.soundBtn.title);
  icon(ui.soundBtn, autoRead ? "sound" : "mute");
  ui.soundBtn.hidden = !config.playback;
  ui.inboxBtn.hidden = !inboxItem || busy;
}
function setBusy(status) {
  busy = !!status;
  ui.activity.textContent = status || "";
  ui.activity.hidden = !busy;
  refresh();
}
function stopSpeech() {
  speechId++;
  if (audio) {
    audio.pause();
    URL.revokeObjectURL(audio.src);
    audio = null;
  }
  if (playbackButton) playbackButton.textContent = playbackButton.dataset.idle || "Play reply";
  playbackButton = null;
}
async function play(text, button) {
  const already = playbackButton === button;
  stopSpeech();
  if (already) return;
  const id = speechId;
  playbackButton = button;
  button.textContent = "Preparing…";
  try {
    const blob = await api("speak",{text},"audio");
    if (id !== speechId) return;
    audio = new Audio(URL.createObjectURL(blob));
    audio.onended = () => { if (id === speechId) stopSpeech(); };
    button.textContent = "Stop audio";
    await audio.play();
  } catch (err) {
    if (id !== speechId) return;
    stopSpeech();
    note(err.name === "NotAllowedError" ? "Tap Play reply to allow audio." : err.message);
  }
}
ui.soundBtn.onclick = () => {
  autoRead = !autoRead;
  if (!autoRead) stopSpeech();
  refresh();
  note(autoRead ? "New replies will be read aloud." : "Automatic speech is off.");
};
function renderTurn(question, answer, partial=false, returned=false) {
  const turn = node("article", undefined, "turn");
  turn.appendChild(node("p",question,"question"));
  turn.appendChild(node("p",answer,"answer"));
  if (returned) turn.appendChild(node("p","Reply pasted from Muse","caption"));
  if (partial) turn.appendChild(node("p","Partial answer. See the Muse side chat for the full reply.","caption"));
  if (config.playback) {
    const button = node("button","Play reply","replay");
    button.onclick = () => play(answer,button);
    turn.appendChild(button);
    if (autoRead) play(answer,button);
  }
  turns.push({question,answer});
  if (turns.length > 12) { turns.shift(); ui.history.firstChild.remove(); }
  ui.history.appendChild(turn);
  ui.prompt.value = "";
  setBusy("");
  ui.history.scrollTop = turn.offsetTop - ui.history.offsetTop;
}
function choose() {
  stopSpeech();
  sheet("Choose an assistant");
  const add = (id,title,detail,enabled) => {
    const b = node("button", title, "option");
    b.appendChild(node("span", detail));
    b.disabled = !enabled;
    b.setAttribute("aria-pressed",String(provider === id));
    b.onclick = () => {
      if (id === provider) return closeSheet();
      if (turns.length || ui.prompt.value) return confirmReset(id);
      reset(id).catch(problem);
    };
    ui.sheetBody.appendChild(b);
  };
  if (museApp()) {
    const b = node("button","Hey Muse","option");
    b.appendChild(node("span",echo[1] ? "Open the Muse app on this Echo." : "The Muse app isn’t installed on this Echo yet."));
    b.disabled = !echo[1];
    b.onclick = () => { closeSheet(); location.href = "desk://muse"; };
    ui.sheetBody.appendChild(b);
  } else add("muse","Muse",config.muse === "direct"
      ? "Review each question before sending it to a personal Muse side chat."
      : config.remote ? "Send a draft to the Mac for review. Someone there pastes the reply back."
      : "Copy a draft into Muse, then paste its reply here. You control when it’s sent.",true);
  add("apple","On-device",config.apple ? "Reply privately with Apple’s model on the Mac." : "The host’s local model is unavailable.",config.apple);
  if (!hasMicAPI() || !config.voice) line("This screen supports typed questions only.");
  action("Display options",displayOptions);
  action("Check this screen",screenCheck);
}
async function toggleOffline() {
  if (displaySaved) {
    const registration = await navigator.serviceWorker.getRegistration("/");
    if (registration && registration.active && new URL(registration.active.scriptURL).pathname === "/worker.js") {
      await registration.unregister();
    }
    for (const key of await caches.keys()) {
      if (key.startsWith("voice-desk-shell-")) await caches.delete(key);
    }
    displaySaved = false;
  } else {
    await navigator.serviceWorker.register("/worker.js",{scope:"/",updateViaCache:"none"});
    let timer;
    try {
      await Promise.race([navigator.serviceWorker.ready,new Promise((_,reject)=>{
        timer = setTimeout(()=>reject(new Error("Couldn’t save the screen. Check browser storage.")),12000);
      })]);
    } finally { clearTimeout(timer); }
    displaySaved = true;
  }
  if (!ui.shade.hidden && ui.sheetTitle.textContent === "Display options") displayOptions();
}
function displayOptions() {
  sheet("Display options");
  const option = (title, hint, click) => {
    const button=node("button",title,"option");
    button.appendChild(node("span",hint));
    button.onclick=async()=>{
      button.disabled=true;
      try { await click(); }
      catch (err) { problem(err); }
      finally { button.disabled=false; }
    };
    ui.sheetBody.appendChild(button);
  };
  if (document.fullscreenEnabled) {
    option(document.fullscreenElement ? "Exit full screen" : "Full screen","Use the whole display.",async()=>{
      if (document.fullscreenElement) await document.exitFullscreen();
      else await document.documentElement.requestFullscreen();
      closeSheet();
    });
  }
  if (navigator.wakeLock) {
    option(wakeLock && !wakeLock.released ? "Allow sleep" : "Keep awake",
           "Only while visible. The system may still put this screen to sleep.",async()=>{
      if (wakeLock && !wakeLock.released) await wakeLock.release();
      else wakeLock = await navigator.wakeLock.request("screen");
      displayOptions();
    });
  }
  if (!fromDisk && "serviceWorker" in navigator && "caches" in window) {
    option(displaySaved ? "Remove offline screen" : "Save offline screen",
      "Save the clock and controls on this device. Drafts stay in memory. Replies still need the host.",toggleOffline);
  }
  if (pendingInstall) {
    action("Install app",async()=>{
      const request=pendingInstall;
      pendingInstall=null;
      await request.prompt();
      await request.userChoice;
      closeSheet();
    },true);
  }
  if (!ui.sheetBody.childElementCount) line("This browser has no extra display options.");
}
function screenCheck() {
  let test = null, tone = null;
  const cancelTest = () => {
    if (tone && tone.state !== "closed") tone.close().catch(()=>{});
    tone=null;
    if (test) {
      clearTimeout(test.timeout);
      clearInterval(test.measure);
      if (test.stream) test.stream.getTracks().forEach(t=>t.stop());
      if (test.ctx && test.ctx.state !== "closed") test.ctx.close().catch(()=>{});
      test = null;
    }
    stopSpeech();
  };
  sheet("Screen check",true,cancelTest);
  line(innerWidth + " × " + innerHeight + " viewport · " +
    (fromDisk ? "Local file" : config.remote ? "Paired over HTTPS" : "Mac preview"));
  const summary = node("p",hasMicAPI() ? "Test the microphone for four seconds. Audio stays on this screen."
      : "No browser microphone access. Use typed questions.");
  ui.sheetBody.appendChild(summary);
  const status = node("p");
  status.setAttribute("role","status");
  ui.sheetBody.appendChild(status);
  const meter = node("progress");
  meter.max = 100;
  meter.value = 0;
  meter.hidden = true;
  meter.setAttribute("aria-label","Microphone level");
  ui.sheetBody.appendChild(meter);
  const sample = action(fromDisk ? "Play test tone" : "Play sample", async () => {
    if (test) return;
    if (fromDisk) {
      cancelTest();
      const ctx=new (window.AudioContext || window.webkitAudioContext)();
      tone=ctx;
      await ctx.resume();
      if (tone!==ctx) return;
      const osc=ctx.createOscillator(),gain=ctx.createGain(),t=ctx.currentTime;
      osc.frequency.value=520;
      gain.gain.setValueAtTime(0,t);
      gain.gain.linearRampToValueAtTime(0.07,t+0.03);
      gain.gain.linearRampToValueAtTime(0,t+0.45);
      osc.connect(gain); gain.connect(ctx.destination);
      osc.onended=()=>{if (tone===ctx) { tone=null; ctx.close().catch(()=>{}); status.textContent="Test tone finished."; }};
      osc.start(t); osc.stop(t+0.46);
      return;
    }
    return play("Voice Desk is ready. If you hear this, reply audio is working.",sample);
  });
  sample.dataset.idle = "Play sample";
  sample.hidden = fromDisk ? !(window.AudioContext || window.webkitAudioContext) : !config.playback;
  const mic = action("Test mic",async () => {
    cancelTest();
    const current = {};
    test = current;
    mic.dataset.busy = "true";
    sample.disabled = true;
    const complete = message => {
      if (test !== current) return;
      cancelTest();
      meter.hidden = true;
      status.textContent = message;
      delete mic.dataset.busy;
      mic.disabled = sample.disabled = false;
    };
    status.textContent = "Waiting for microphone permission…";
    current.timeout = setTimeout(()=>complete("No microphone response. Typing still works."),15000);
    try {
      current.ctx = new (window.AudioContext || window.webkitAudioContext)();
      const resumed=current.ctx.resume().then(()=>true,()=>false);
      const stream=await navigator.mediaDevices.getUserMedia({audio:true,video:false});
      if (test !== current) { stream.getTracks().forEach(t=>t.stop());return; }
      current.stream=stream;
      if (!await resumed) throw new Error("Audio unavailable");
      if (test !== current) return;
      const analyser=current.ctx.createAnalyser();
      current.input=current.ctx.createMediaStreamSource(stream);
      current.input.connect(analyser);
      const buffer=new Uint8Array(analyser.fftSize);
      meter.hidden=false;
      status.textContent="Listening for sound…";
      let peak=0;
      clearTimeout(current.timeout);
      current.measure=setInterval(()=>{
        analyser.getByteTimeDomainData(buffer);
        let level=0;
        for (const byte of buffer) level=Math.max(level,Math.abs(byte-128));
        peak=Math.max(peak,level);
        meter.value=Math.min(level*3,100);
      },80);
      current.timeout=setTimeout(()=>complete(peak>3 ? "Sound detected. Microphone released." :
        "No sound detected. Microphone released."),4000);
    } catch { complete("Microphone unavailable. Try typing instead."); }
  },true);
  mic.hidden=!hasMicAPI();
  // Keep the test controls independent of the chat recorder and close on backgrounding.
  const duringTest = () => { if (document.hidden && test) closeSheet(); };
  document.addEventListener("visibilitychange",duringTest);
  window.addEventListener("pagehide",closeSheet);
  onDismiss = () => {
    document.removeEventListener("visibilitychange",duringTest);
    window.removeEventListener("pagehide",closeSheet);
    cancelTest();
  };
}
async function reset(next) {
  stopSpeech();
  const data = await api("new");
  closeSheet();
  config.chat = data.chat;
  provider = next;
  turns = [];
  clear(ui.history);
  ui.prompt.value = "";
  setBusy("");
}
function confirmReset(next) {
  sheet(next === provider ? "Start a new chat?" : "Switch assistant?");
  line("This clears the questions and replies on this screen. Any messages already in Muse stay there.");
  action("Cancel", closeSheet);
  action(next === provider ? "New chat" : "Switch", () => reset(next), true);
}
ui.newBtn.onclick = () => {
  if (!turns.length && !ui.prompt.value) return note("You’re already in a new chat.");
  confirmReset(provider);
};
ui.source.onclick = choose;
ui.prompt.oninput = refresh;

async function ask(prompt, confirmed=false) {
  stopSpeech();
  closeSheet();
  setBusy(provider === "muse" ? "Waiting for your Muse side chat…" : "Thinking on the Mac…");
  try {
    const payload = {prompt, provider, confirmed, chat:config.chat};
    if (provider === "apple") payload.history = turns.slice(-3);
    const reply = await api("ask", payload);
    renderTurn(prompt,reply.answer,reply.partial);
  } catch (err) { setBusy(""); problem(err); }
}

async function copyDraft(text) {
  try {
    await navigator.clipboard.writeText(text);
    return true;
  } catch {
    const area = node("textarea");
    area.value = text;
    area.readOnly = true;
    ui.sheetBody.appendChild(area);
    area.focus();
    area.select();
    let ok = false;
    try { ok = document.execCommand("copy"); } catch {}
    if (ok) area.remove();
    return ok;
  }
}
function getReply(prompt, item=null) {
  const onMac = !!item;
  sheet("Bring back the reply");
  line("Paste the answer from Muse below. Only paste text you want on " + (onMac ? "the paired screen." : "this screen."));
  const reply = node("textarea");
  reply.rows = 3;
  reply.maxLength = 6000;
  reply.placeholder = "Paste the Muse reply";
  reply.setAttribute("aria-label",reply.placeholder);
  ui.sheetBody.appendChild(reply);
  action("Back", () => reviewDraft(prompt,item));
  action(onMac ? "Return to screen" : "Show reply", async () => {
    const answer = reply.value.trim();
    if (!answer) { reply.focus(); throw new Error("Paste some text first."); }
    if (onMac) {
      await api("handoff/deliver",{id:item.id,answer});
      inboxItem = null;
      refresh();
      closeSheet();
      note("Reply ready on the paired screen.");
    } else {
      closeSheet();
      renderTurn(prompt,answer,false,true);
    }
  },true);
  reply.focus();
}
function reviewDraft(prompt, item=null) {
  stopSpeech();
  const direct = config.muse === "direct";
  const paired = config.remote && !direct;
  sheet(item ? "From the paired screen" : direct ? "Send to Muse?" : paired ? "Send to the Mac?" : "Muse on your Mac");
  line(prompt,"review");
  if (direct) {
    line("This sends the text to your personal Muse side chat. Muse can take actions with your connected accounts.");
    action("Edit", closeSheet);
    action("Send to Muse",() => ask(prompt,true),true);
  } else if (paired) {
    line("Someone at the Mac must open Muse, send the draft and return the reply.");
    action("Edit",closeSheet);
    action("Send draft",() => sendToDesk(prompt),true);
  } else {
    line("Copy the question, paste it into Muse and send it there. Copy the answer, then bring it back here.");
    if (item) {
      action("Decline",async () => {
        await api("handoff/decline",{id:item.id});
        inboxItem = null;
        refresh();
        closeSheet();
      });
    }
    action("Paste reply", () => getReply(prompt,item));
    action(config.macApp ? "Copy & open Muse" : "Copy question",async () => {
      const ok = await copyDraft(prompt);
      if (!ok) throw new Error("Use Copy on the selected text, then open Muse.");
      if (config.macApp) await api("open-muse");
      getReply(prompt,item);
    },true);
  }
}
async function sendToDesk(prompt) {
  const {id} = await api("handoff/submit",{prompt});
  let waiting = true, timer;
  sheet("Waiting for the Mac",false);
  line("Review the draft on the Mac using the envelope button. This handoff expires in 10 minutes.");
  const stop = () => { waiting = false; clearTimeout(timer); closeSheet(); };
  action("Cancel handoff",async () => {
    stop();
    await api("handoff/cancel",{id});
  });
  async function collect() {
    if (!waiting) return;
    try {
      const data = await api("handoff/collect",{id});
      if (!waiting) return;
      if (data.state === "answered") {
        stop();
        renderTurn(prompt,data.answer,false,true);
      } else if (data.state === "declined") {
        stop(); note("The Mac declined the draft.");
      } else {
        timer = setTimeout(collect,2000);
      }
    } catch (err) {
      if (waiting) { stop(); problem(err); }
    }
  }
  timer = setTimeout(collect,1500);
}
async function checkInbox() {
  if (inboxBusy) return;
  inboxBusy = true;
  try {
    const item = await api("handoff/pending");
    const alert = item.id && (!inboxItem || inboxItem.id !== item.id);
    inboxItem = item.id ? item : null;
    refresh();
    if (alert && ui.shade.hidden) note("New draft. Tap the envelope to review.");
  } catch { inboxItem = null; refresh(); }
  finally { inboxBusy = false; }
}
ui.inboxBtn.onclick = () => { if (inboxItem) reviewDraft(inboxItem.prompt,inboxItem); };
ui.compose.onsubmit = event => {
  event.preventDefault();
  if (!config && ui.shade.hidden && !ui.submit.disabled) { boot(); return; }
  const prompt = ui.prompt.value.trim();
  if (!prompt || busy || !config || !ui.shade.hidden) return;
  ui.prompt.blur();
  if (provider === "muse") reviewDraft(prompt);
  else ask(prompt);
};

function toPCM(parts, rate) {
  const data = new Float32Array(parts.reduce((n,a) => n+a.length,0));
  let offset = 0;
  for (const a of parts) { data.set(a,offset); offset += a.length; }
  const scale = rate / 16000;
  const length = Math.min(20*16000, Math.floor(data.length / scale));
  const out = new DataView(new ArrayBuffer(2*length));
  for (let i = 0; i < length; i++) {
    let start = Math.floor(i*scale), end = Math.max(start+1,Math.floor((i+1)*scale)), sum = 0;
    for (let j = start; j < end; j++) sum += data[j];
    out.setInt16(i*2,Math.min(1,Math.max(-1,sum/(end-start)))*32767,true);
  }
  return out.buffer;
}
function release(rec) {
  if (!rec || rec.closed) return;
  rec.closed = true;
  clearTimeout(rec.startup);
  clearTimeout(rec.timeout);
  clearInterval(rec.ticker);
  if (rec.stream) rec.stream.getTracks().forEach(track => track.stop());
  if (rec.node) { rec.node.onaudioprocess = null; rec.node.disconnect(); }
  if (rec.input) rec.input.disconnect();
  if (rec.context && rec.context.state !== "closed") rec.context.close().catch(() => {});
  if (recording === rec) recording = null;
}
async function finishRecording(rec) {
  if (recording !== rec) return;
  const raw = toPCM(rec.frames,rec.context.sampleRate);
  release(rec);
  closeSheet();
  setBusy("Transcribing on the Mac…");
  try {
    const result = await api("listen",raw);
    ui.prompt.value = result.text;
    note("Check the text, then tap the arrow.");
  } catch (err) { problem(err); }
  finally { setBusy(""); }
}
async function listen() {
  if (!config) return boot();
  if (busy || recording) return;
  if (!config.voice || !hasMicAPI()) { ui.prompt.focus(); return; }
  if (micOff) { note("Press the microphone button on top of the Echo to turn it on."); return; }
  stopSpeech();
  const rec = {frames:[]};
  recording = rec;
  sheet("Voice input",true,() => release(rec));
  line("Allow microphone access to dictate a question. You can type instead.");
  rec.startup = setTimeout(() => {
    if (recording === rec) {
      closeSheet();
      note("The microphone didn’t start. Type instead, or tap to retry.");
      ui.prompt.focus();
    }
  }, 15000);
  try {
    rec.context = new (window.AudioContext || window.webkitAudioContext)();
    const resume = rec.context.resume().then(() => true, () => false);
    const stream = await navigator.mediaDevices.getUserMedia({audio:true, video:false});
    if (rec !== recording) { stream.getTracks().forEach(track => track.stop()); return; }
    rec.stream = stream;
    if (!await resume) throw new Error("Could not start audio.");
    if (rec !== recording) return;
    clearTimeout(rec.startup);
    rec.input = rec.context.createMediaStreamSource(stream);
    // Short, mono PCM capture also works in browsers without a shared MediaRecorder codec.
    rec.node = rec.context.createScriptProcessor(2048,1,1);
    rec.node.onaudioprocess = e => {
      if (recording === rec && rec.frames.length*2048 < rec.context.sampleRate*20)
        rec.frames.push(e.inputBuffer.getChannelData(0).slice());
    };
    rec.input.connect(rec.node);
    rec.node.connect(rec.context.destination); // Output buffer is silent. Never route mic audio to speakers.
    clear(ui.sheetBody);
    const countdown = node("p","Listening · 20s","listen");
    ui.sheetBody.appendChild(countdown);
    line("Tap Done to transcribe on the Mac. You’ll review the words before sending.");
    const started = Date.now();
    rec.ticker = setInterval(() => {
      countdown.textContent = "Listening · " + Math.max(0,20-Math.floor((Date.now()-started)/1000)) + "s";
    },250);
    rec.timeout = setTimeout(() => finishRecording(rec),20000);
    action("Discard", closeSheet);
    action("Done", () => finishRecording(rec), true);
  } catch {
    if (recording !== rec) return;
    release(rec);
    closeSheet();
    note("Microphone unavailable. Type your question instead.");
    ui.prompt.focus();
  }
}
ui.talk.onclick = ui.smallTalk.onclick = listen;
if (echo) window.deskMic = off => {
  micOff = off === true;
  if (micOff && recording) { closeSheet(); note("The microphone was switched off."); }
  refresh();
};
function silence() {
  stopSpeech();
  if (recording) closeSheet();
}
window.addEventListener("pagehide",silence);
document.addEventListener("visibilitychange",() => { if (document.hidden) silence(); });

function pair() {
  sheet("Pair this screen",false);
  line("Enter the eight-digit code shown in the Mac terminal. It works once and expires after five minutes.");
  const input = node("input");
  input.inputMode = "numeric";
  input.autocomplete = "off";
  input.maxLength = 8;
  input.setAttribute("aria-label","Pairing code");
  ui.sheetBody.appendChild(input);
  action("Keypad",()=>openKeyboard(input,true));
  const pairBtn = action("Pair",async () => {
    if (!/^[0-9]{8}$/.test(input.value)) throw new Error("Enter eight digits.");
    await api("pair",{code:input.value});
    closeSheet();
    await boot();
  },true);
  input.onkeydown = e => { if (e.key === "Enter") pairBtn.click(); };
  input.focus();
}
function offlineClock() {
  ui.mode.textContent="Draft only";
  ui.provider.textContent="Offline";
  ui.source.disabled = true;
  ui.soundBtn.hidden = ui.newBtn.hidden = true;
  ui.talkLabel.textContent = "Reconnect";
  ui.talk.setAttribute("aria-label","Reconnect to the Mac");
  ui.submit.setAttribute("aria-label","Reconnect without sending");
  icon(ui.talk,"refresh");
  icon(ui.submit,"refresh");
  ui.prompt.placeholder="Draft a question while offline";
  ui.prompt.disabled=ui.talk.disabled=ui.submit.disabled=ui.keysBtn.disabled=false;
  note("Mac unavailable. Reloading or closing this page clears your draft.");
}
async function boot() {
  ui.talk.disabled=ui.submit.disabled=true;
  ui.mode.textContent="Connecting…";
  try {
    config = await api("config");
    if (museApp()) provider = "apple";
    ui.newBtn.hidden=false;
    ui.toast.hidden=true;
    refresh();
    if ("serviceWorker" in navigator) {
      navigator.serviceWorker.getRegistration("/").then(reg=>{
        displaySaved=!!(reg && reg.active && new URL(reg.active.scriptURL).pathname==="/worker.js");
      }).catch(()=>{});
    }
    if (!config.remote && config.sharing && config.muse === "handoff") {
      checkInbox();
      setInterval(checkInbox,3000);
    }
  } catch (err) {
    if (err.code === 401) return pair();
    offlineClock();
  }
}
// Linux can open the bundled page directly, even on a freshly imaged, offline display.
function standalone() {
  config = {voice:false,playback:false,remote:false};
  ui.provider.textContent="Voice Desk";
  ui.mode.textContent="Offline";
  ui.soundBtn.hidden=true;
  ui.source.setAttribute("aria-label","Voice Desk options");
  ui.source.onclick=()=>{
    sheet("Voice Desk");
    line("This local screen needs no server. Notes disappear when you close or reload the page.");
    const address=node("input");
    address.setAttribute("type","url");
    address.placeholder="https://desk.example.com:8765";
    address.autocomplete="off";
    address.spellcheck=false;
    address.maxLength=270;
    address.setAttribute("aria-label","Trusted Voice Desk HTTPS address");
    ui.sheetBody.appendChild(address);
    line("For AI, enter the trusted HTTPS address shown by the Mac. This will leave the local screen.");
    action("Display options",displayOptions);
    action("Keyboard",()=>openKeyboard(address,false,"https://"));
    action("Connect",()=>{
      let url;
      try { url=new URL(address.value.trim()); } catch {}
      if (!url || url.protocol !== "https:" || url.username || url.password ||
          url.search || url.hash || url.pathname !== "/") {
        throw new Error("Use the HTTPS host address only. Leave out passwords, paths and codes.");
      }
      location.assign(url.origin+"/");
    },true);
  };
  ui.prompt.placeholder="Show a note on this screen";
  ui.prompt.setAttribute("aria-label","Screen note");
  ui.prompt.maxLength=200;
  ui.submit.setAttribute("aria-label","Display note");
  ui.prompt.oninput=()=>{ ui.submit.disabled=!ui.prompt.value.trim(); };
  ui.talkLabel.textContent="Screen check";
  ui.talk.setAttribute("aria-label","Screen check");
  icon(ui.talk,"wave");
  ui.talk.onclick=screenCheck;
  ui.source.disabled=ui.prompt.disabled=ui.talk.disabled=ui.keysBtn.disabled=false;
  ui.newBtn.title="Clear note";
  ui.newBtn.setAttribute("aria-label","Clear note");
  icon(ui.newBtn,"close");
  ui.newBtn.hidden=true;
  ui.newBtn.disabled=false;
  ui.newBtn.onclick=()=>{
    ui.memo.textContent="";
    ui.newBtn.hidden=ui.memo.hidden=true;
    ui.app.classList.remove("hasMemo");
  };
  ui.compose.onsubmit=e=>{
    e.preventDefault();
    const words=ui.prompt.value.trim();
    if (!words) return;
    ui.memo.textContent=words;
    ui.memo.hidden=ui.newBtn.hidden=false;
    ui.app.classList.add("hasMemo");
    ui.prompt.value="";
    ui.submit.disabled=true;
    ui.prompt.blur();
  };
}
if (fromDisk) standalone();
else boot();

// A desktop Linux image may have touch but no system keyboard. This edits a
// scratch copy and only fills the target field after an explicit Done.
let keyboardTarget, digitsOnly=false, shifted=false, symbols=false;
function closeKeyboard(apply) {
  if (!keyboardTarget) return;
  const input=keyboardTarget;
  if (apply) {
    input.value=digitsOnly ? ui.keyValue.value.replace(/\D/g,"").slice(0,8) : ui.keyValue.value;
    input.dispatchEvent(new Event("input",{bubbles:true}));
  }
  ui.keyValue.value="";
  ui.keyDeck.hidden=true;
  clear(ui.rows);
  keyboardTarget=null;
  ui.keyValue.blur();
}
function openKeyboard(target,numeric=false,initial="") {
  keyboardTarget=target;
  digitsOnly=numeric;
  shifted=symbols=false;
  ui.keyDeck.hidden=false;
  ui.keys.classList.toggle("numeric",numeric);
  ui.keyValue.maxLength=target.maxLength>0 ? target.maxLength : 800;
  ui.keyValue.value=target.value || initial;
  ui.keyValue.placeholder=target.getAttribute("aria-label") || target.placeholder;
  renderKeyboard();
  ui.keyValue.focus();
  ui.keyValue.setSelectionRange(ui.keyValue.value.length,ui.keyValue.value.length);
}
function typeKey(text) {
  const editor=ui.keyValue;
  let a=editor.selectionStart,b=editor.selectionEnd;
  if (text==="Del") {
    text="";
    if (a===b && a>0) a-=Array.from(editor.value.slice(0,a)).pop().length;
  }
  if (editor.value.length+text.length-(b-a)>editor.maxLength) return;
  editor.setRangeText(text,a,b,"end");
  editor.focus({preventScroll:true});
  editor.scrollLeft=editor.scrollWidth;
  if (shifted && text) {shifted=false;renderKeyboard();}
}
function renderKeyboard() {
  clear(ui.rows);
  const letters=[..."qwertyuiop"];
  const layout=digitsOnly ? [["1","2","3"],["4","5","6"],["7","8","9"],["Del","0","Done"]]
    : symbols ? [[..."1234567890"],[..."-/:;()@&\""],[..."'$!#%+=_","Del"],["ABC",",","Space",".","?","Done"]]
    : [letters,[..."asdfghjkl"],["Shift",..."zxcvbnm","Del"],["123",",","Space",".","?","Done"]];
  for (const values of layout) {
    const row=node("div",undefined,"keyRow");
    for (const key of values) {
      const value=key.length===1 && shifted ? key.toUpperCase() : key;
      const kind=key==="Done"?"finish":key==="Space"?"spacekey":key.length>1?"utility":"";
      const button=node("button",value,kind);
      button.onmousedown=e=>e.preventDefault();
      button.onclick=()=>{
        if (key==="Done") return closeKeyboard(true);
        if (key==="Shift") {shifted=!shifted;return renderKeyboard();}
        if (key==="123" || key==="ABC") {symbols=key==="123";shifted=false;return renderKeyboard();}
        typeKey(key==="Space"?" ":value);
      };
      row.appendChild(button);
    }
    ui.rows.appendChild(row);
  }
}
ui.keysBtn.onclick=()=>openKeyboard(ui.prompt);
ui.keysClose.onclick=()=>closeKeyboard(false);

