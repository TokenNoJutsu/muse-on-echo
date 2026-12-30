/** Use an isolated browser storage profile, then simulate loss of the local server. */
const { chromium }=require("playwright-core");
const assert=require("node:assert/strict");
const path=require("node:path");
const { spawn }=require("node:child_process");
const { once }=require("node:events");

async function check() {
  const host=spawn("python3",["-B","desk.py","--port","0"],{
    cwd:path.resolve(__dirname,".."),stdio:["ignore","pipe","inherit"]});
  let browser, address, banner="";
  try {
    for await (const chunk of host.stdout.iterator({destroyOnReturn:false})) {
      banner+=chunk;
      const match=banner.match(/Mac: (http:\/\/127\.0\.0\.1:\d+)\s/);
      if (match) {address=match[1];break;}
    }
    assert.ok(address);
    browser=await chromium.launch({executablePath:process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE_PATH||undefined,
      args:["--disable-background-networking","--use-fake-device-for-media-stream","--mute-audio"]});
    const context=await browser.newContext({viewport:{width:960,height:480},hasTouch:true});
    const page=await context.newPage();
    const sent=[],errors=[];
    page.setDefaultTimeout(7000);
    page.on("request",req=>{if (req.method()==="POST") sent.push(new URL(req.url()).pathname);});
    page.on("pageerror",err=>errors.push(err.message));
    await page.goto(address);
    await page.waitForSelector("#source:enabled");
    const info=await page.evaluate(async()=>{
      const manifest=await (await fetch("/desk.webmanifest")).json();
      const sizes=await Promise.all(manifest.icons.map(async entry=>{
        const i=new Image();i.src=entry.src;await i.decode();return i.width+"x"+i.height;
      }));
      return {display:manifest.display,sizes,cache:await caches.keys()};
    });
    assert.deepEqual(info,{display:"fullscreen",sizes:["192x192","512x512","512x512"],cache:[]});
    await page.tap("#source");
    await page.getByRole("button",{name:"Display options"}).tap();
    await page.getByRole("button",{name:/Save offline screen/}).tap();
    await page.getByRole("button",{name:/Remove offline screen/}).waitFor();
    await page.waitForFunction(()=>!!navigator.serviceWorker.controller);
    const paths=await page.evaluate(async()=>{
      const store=await caches.open((await caches.keys())[0]);
      return (await store.keys()).map(r=>new URL(r.url).pathname).sort();
    });
    assert.deepEqual(paths,["/","/desk.css","/desk.js","/desk.webmanifest","/horizon.svg","/icon-192.png","/icon-512.png","/mark.svg"].sort());
    console.log("Fullscreen manifest and PNG sizes verified. Offline storage contains only public UI assets.");
    await context.setOffline(true);
    await page.reload({waitUntil:"domcontentloaded"});
    await page.waitForSelector("text=Reconnect");
    await page.fill("#prompt","Keep this draft on the screen.");
    assert.equal(await page.locator("#provider").innerText(),"Offline");
    assert.ok(await page.locator("#time").innerText());
    await context.setOffline(false);
    await page.tap("#talk");
    await page.waitForSelector("#source:enabled");
    assert.equal(await page.inputValue("#prompt"),"Keep this draft on the screen.");
    assert.equal(await page.locator("#mode").innerText(),"Mac handoff");
    assert.deepEqual(sent.filter(x=>x!=="/api/config"),[]);
    await page.tap("#source");
    await page.getByRole("button",{name:"Display options"}).tap();
    await page.getByRole("button",{name:/Remove offline screen/}).tap();
    await page.getByRole("button",{name:/Save offline screen/}).waitFor();
    assert.deepEqual(await page.evaluate(()=>caches.keys()),[]);
    assert.deepEqual(errors,[]);
    console.log("Offline reload showed the clock. Reconnect preserved a draft without submission. Cache removal passed.");
  } finally {
    if (browser) await browser.close();
    if (host.exitCode===null && host.signalCode===null) {
      const finished=once(host,"exit");host.kill("SIGINT");await finished;
    }
  }
}
check().catch(error=>{console.error(error);process.exitCode=1;});
