/** Browser integration tests. Uses local Chromium and synthetic audio only. */
const assert = require("node:assert/strict");
const { once } = require("node:events");
const fs = require("node:fs");
const path = require("node:path");
const { spawn, execFileSync } = require("node:child_process");
const { chromium } = require("playwright-core");
const root = path.resolve(__dirname,"..");
const build = path.join(root,".build");
fs.mkdirSync(build,{recursive:true});
const wav = path.join(build,"test-speech.wav");
const file = name => path.join(build,name + ".png");
const host = spawn("python3",["-B","desk.py","--port","0"],{cwd:root,stdio:["ignore","pipe","inherit"]});
async function address() {
  let result="";
  for await (const chunk of host.stdout.iterator({destroyOnReturn:false})) {
    result += chunk.toString();
    const m=result.match(/Mac: (http:\/\/127\.0\.0\.1:\d+)\s/);
    if (m) return m[1];
  }
  throw Error("Local host did not start.");
}
async function main() {
  let browser;
  const errors=[];
  const requests=[];
  try {
    const base = await address();
    // No capture hardware or system playback is used, even when testing the audio flow.
    execFileSync("/usr/bin/say",["-v","Samantha","--file-format=WAVE","--data-format=LEI16@16000","-o",wav,
      "What color is a ripe lemon?"],{stdio:"pipe"});
    browser=await chromium.launch({headless:true,
      executablePath: process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE_PATH || undefined,
      args:["--use-fake-device-for-media-stream","--mute-audio",
            "--no-first-run","--disable-background-networking"]});
    const page=await browser.newPage({viewport:{width:960,height:480},hasTouch:true});
    page.setDefaultTimeout(6500);
    page.on("pageerror",e=>{errors.push(e.message);console.error(e.message);});
    page.on("console",m=>{ if (m.type()==="error") errors.push(m.text()); });
    await page.addInitScript(({encoded})=>{
      // Never touch the host clipboard or actual Muse app during this test.
      window.testClipboard = "";
      Object.defineProperty(navigator,"clipboard",{value:{writeText: async s=>{window.testClipboard=s}}});
      const create = URL.createObjectURL.bind(URL);
      URL.createObjectURL = blob => { window.replyBlob=blob; return create(blob); };
      const play = HTMLMediaElement.prototype.play;
      HTMLMediaElement.prototype.play = function() {
        this.addEventListener("ended",()=>{window.finishedPlayback=this.duration;},{once:true});
        return play.call(this);
      };
      // Supply a real MediaStream from synthesized WAV data. Never ask the OS for a mic.
      Object.defineProperty(navigator,"mediaDevices",{configurable:true,value:{
        getUserMedia: async options=>{
          if (!options.audio || options.video !== false) throw Error("Unexpected media request");
          const ctx=new AudioContext();
          const bus=ctx.createMediaStreamDestination();
          const source=ctx.createBufferSource();
          source.buffer=await ctx.decodeAudioData(Uint8Array.from(atob(encoded),x=>x.charCodeAt(0)).buffer);
          source.connect(bus);
          source.start(ctx.currentTime+0.15);
          source.onended=()=>ctx.close();
          window.testStream=bus.stream;
          return bus.stream;
        }
      }});
    },{encoded:fs.readFileSync(wav).toString("base64")});
    await page.route("**/*",async route=>{
      const url=new URL(route.request().url());
      if (url.protocol==="blob:") return route.continue();
      if (url.origin!==base) {errors.push("External connection: "+url.origin);return route.abort();}
      requests.push(url.pathname);
      if (url.pathname==="/api/open-muse") return route.fulfill({status:200,json:{}});
      return route.continue();
    });
    await page.goto(base);
    await page.waitForSelector("#source:enabled");
    assert.equal(await page.locator("#provider").innerText(),"Muse");
    assert.equal(await page.locator("#mode").innerText(),"Mac handoff");
    const seen=[];
    for (const [width,height] of [[960,480],[960,380],[800,400],[640,320],[480,240],[390,844],[1280,720]]) {
      await page.setViewportSize({width,height});
      const metrics=await page.evaluate(()=>{
        const box=id=>document.querySelector(id).getBoundingClientRect();
        const mic=box(".orb"), prompt=box("#compose");
        return {circle:Math.abs(mic.width-mic.height)<1,
          clockClear:box("#ampm").right<mic.left || box("#date").bottom<mic.top,
          headerClear:mic.top>=box("header").bottom-2,
          right:box("#submit").right<=innerWidth,
          bottom:prompt.bottom<=innerHeight && mic.bottom<=prompt.top,
          noOverflow:document.documentElement.scrollWidth<=innerWidth};
      });
      for (const [rule,ok] of Object.entries(metrics)) assert.ok(ok,width+"x"+height+" "+rule);
      if ([960,640,390].includes(width)) await page.screenshot({path:file("desk-"+width+"-"+height)});
      seen.push(width+" × "+height);
    }
    console.log("Home dimensions passed:",seen.join(", "));
    await page.setViewportSize({width:960,height:480});
    const text="Make this a short to-do list: apples, rice and tea.";
    await page.fill("#prompt",text);
    await page.tap("#submit");
    await page.waitForSelector("text=Muse on your Mac");
    assert.equal(requests.includes("/api/ask"),false);
    await page.screenshot({path:file("review")});
    await page.getByRole("button",{name:"Copy & open Muse"}).tap();
    await page.waitForSelector("textarea");
    assert.equal(await page.evaluate(()=>window.testClipboard),text);
    assert.equal(requests.filter(p=>p==="/api/open-muse").length,1);
    await page.fill("textarea","Fixture reply <img src=bad>.");
    await page.getByRole("button",{name:"Show reply"}).tap();
    assert.equal(await page.locator(".answer").innerText(),"Fixture reply <img src=bad>.");
    assert.equal(await page.locator(".answer img").count(),0);
    assert.equal(requests.includes("/api/ask"),false);
    console.log("Muse review and manual response passed, using clipboard and app fixtures.");
    await page.tap("#source");
    await page.locator("button.option").last().tap();
    await page.getByRole("button",{name:"Switch",exact:true}).tap();
    await page.waitForSelector("#home:visible");
    assert.equal(await page.locator("#provider").innerText(),"On-device");
    assert.equal(await page.locator(".answer").count(),0);
    await page.tap("#talk");
    await page.waitForSelector(".listen");
    await page.waitForTimeout(2200);
    await page.getByRole("button",{name:"Done"}).tap();
    await page.waitForFunction(()=> document.querySelector("#prompt").value.length>0,null,{timeout:55000});
    assert.equal(await page.evaluate(()=>window.testStream.active),false);
    const spoken=await page.inputValue("#prompt");
    assert.match(spoken,/lemon/i);
    assert.equal(requests.includes("/api/ask"),false);
    console.log("Synthetic speech transcribed on the Mac:",spoken);
    await page.tap("#submit");
    await page.waitForSelector(".answer",{timeout:65000});
    const answer=await page.locator(".answer").innerText();
    console.log("On-device answer:",answer);
    assert.match(answer,/yellow/i);
    await page.screenshot({path:file("answer")});
    const playback=page.waitForResponse(r=>r.url()===base+"/api/speak");
    await page.tap(".replay");
    const audio=await playback;
    assert.equal(audio.status(),200);
    await page.waitForFunction(()=>window.replyBlob && window.finishedPlayback>0);
    const info=await page.evaluate(async()=>({
      header:await window.replyBlob.slice(0,4).text(),size:window.replyBlob.size,duration:window.finishedPlayback
    }));
    assert.equal(info.header,"RIFF");
    assert.equal(info.size,Number(audio.headers()["content-length"]));
    await page.waitForFunction(()=>document.querySelector(".replay").textContent==="Play reply");
    console.log("Browser completed WAV playback with muted output:",info);
    await page.tap("#newBtn");
    await page.locator("#actions .primary").tap();
    await page.waitForSelector("#home:visible");
    await page.tap("#talk");
    await page.waitForSelector(".listen");
    await page.tap("#dismiss");
    assert.equal(await page.evaluate(()=>window.testStream.active),false);
    assert.equal(requests.filter(p=>p==="/api/listen").length,1);
    console.log("Discarded voice input released the device and uploaded no audio.");
    await page.tap("#source");
    await page.getByRole("button",{name:"Check this screen"}).tap();
    await page.getByRole("button",{name:"Test mic"}).tap();
    await page.waitForSelector("progress:visible");
    await page.waitForSelector("text=Sound detected. Microphone released.");
    assert.equal(await page.evaluate(()=>window.testStream.active),false);
    assert.equal(requests.filter(p=>p==="/api/listen").length,1);
    console.log("Screen check detected synthetic sound locally without transmitting it.");
    await page.tap("#dismiss");
    await page.addInitScript(()=>Object.defineProperty(navigator,"mediaDevices",{value:undefined}));
    await page.reload();
    await page.waitForSelector("#source:enabled");
    assert.equal(await page.locator("#talkLabel").innerText(),"Tap to type");
    await page.tap("#talk");
    assert.ok(await page.locator("#prompt").evaluate(el=>el===document.activeElement));
    console.log("Typing fallback passed without a browser microphone.");
    assert.deepEqual(errors,[]);
  } finally {
    if (browser) await browser.close();
    if (host.exitCode===null && host.signalCode===null) {
      const finished=once(host,"exit");
      host.kill("SIGINT");
      await finished;
    }
    fs.rmSync(wav,{force:true});
  }
}
main().catch(err=>{console.error(err);process.exitCode=1;});
