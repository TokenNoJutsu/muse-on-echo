/** Behavior of two paired pages, with direct requests stubbed. HTTPS is tested separately. */
const {chromium}=require("playwright-core");
const assert=require("node:assert/strict");
const {spawn}=require("node:child_process");
const {once}=require("node:events");
const path=require("node:path");
const root=path.resolve(__dirname,"..");
const host=spawn("python3",["-B","desk.py","--port","0"],{cwd:root,stdio:["ignore","pipe","inherit"]});
async function main() {
  let base="",log="",browser;
  try {
    for await(const chunk of host.stdout.iterator({destroyOnReturn:false})) {
      log+=chunk;
      const hit=log.match(/Mac: (http:\/\/127\.0\.0\.1:\d+)\s/);
      if(hit){base=hit[1];break;}
    }
    assert.ok(base);
    browser=await chromium.launch({headless:true,executablePath:process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE_PATH||undefined,
      args:["--mute-audio","--disable-background-networking","--use-fake-device-for-media-stream"]});
    let pending,paired=false,sent=0;
    const errors=[];
    async function view(kind) {
      const page=await browser.newPage({viewport:{width:960,height:380},hasTouch:true});
      page.setDefaultTimeout(9000);
      page.on("pageerror",e=>errors.push(e.message));
      const remote=kind!=="desktop";
      await page.route("**/*", async route=>{
        const req=route.request();
        const url=new URL(req.url());
        if(url.origin!==base){errors.push("Unexpected connection");return route.abort();}
        if(!url.pathname.startsWith("/api/")) return route.continue();
        const api=url.pathname.slice(5);
        const data=req.postDataJSON();
        const send=(json,status=200)=>route.fulfill({status,json});
        if(api==="config"){
          if (remote&&!paired) return send({error:"Pair this screen."},401);
          return send({muse:kind==="gadget"?"direct":"handoff",macApp:!remote,
              remote,sharing:true,apple:true,voice:false,playback:false,chat:"testChat"});
        }
        if(api==="pair" && data.code==="12345678") {paired=true;return send({paired:true});}
        if(api==="handoff/submit"&&remote) {pending={id:"abc",prompt:data.prompt};return send({id:pending.id});}
        if(api==="handoff/pending"&&!remote) return send((pending&&!pending.answer)?pending:{});
        if(api==="handoff/deliver"&&!remote && data.id===pending?.id) {pending.answer=data.answer;return send({});}
        if(api==="handoff/collect"&&remote) {
          if (pending?.answer) { const answer=pending.answer;pending=null;return send({state:"answered",answer}); }
          return send({state:"waiting"});
        }
        if(api==="ask"&&kind==="gadget"&&data.provider==="muse"&&data.confirmed===true&&data.chat==="testChat") {
          sent++;return send({answer:"A simulated side chat",partial:true});
        }
        errors.push("Unexpected request: "+api);
        return send({error:"Unexpected request"},400);
      });
      await page.goto(base);
      return page;
    }
    const mac=await view("desktop"), screen=await view("remote");
    await screen.getByRole("button",{name:"Keypad",exact:true}).tap();
    for (const key of [..."12345678","Done"])
      await screen.locator("#rows").getByRole("button",{name:key,exact:true}).tap();
    assert.equal(await screen.inputValue("input[inputmode=numeric]"),"12345678");
    await screen.tap("#actions .primary");
    await screen.waitForSelector("#source:enabled");
    assert.equal(paired,true);
    await screen.fill("#prompt","Test one question.");
    await screen.tap("#submit");
    assert.equal(pending,undefined);
    await screen.tap("#actions .primary");
    await mac.waitForSelector("#inboxBtn:visible");
    await mac.tap("#inboxBtn");
    assert.equal(await mac.locator(".review").innerText(),"Test one question.");
    await mac.getByRole("button",{name:"Paste reply"}).tap();
    await mac.fill("textarea","A locally returned answer.");
    await mac.getByRole("button",{name:"Return to screen"}).tap();
    await screen.waitForSelector(".answer");
    assert.equal(await screen.locator(".answer").innerText(),"A locally returned answer.");
    assert.equal(sent,0);
    console.log("Pairing form, two-screen handoff, review, return and rendering passed.");
    const direct=await view("gadget");
    await direct.fill("#prompt","Test, do not send to a real account");
    await direct.tap("#submit");
    assert.equal(sent,0);
    await direct.tap("#dismiss");
    assert.equal(sent,0);
    await direct.tap("#submit");
    await direct.getByRole("button",{name:"Send to Muse"}).tap();
    await direct.waitForSelector(".answer");
    assert.equal(sent,1);
    assert.match(await direct.locator(".caption").innerText(),/Partial/);
    console.log("Direct Muse fixture required explicit confirmation, submitted once and labeled a partial reply.");
    assert.deepEqual(errors,[]);
  } finally {
    if(browser) await browser.close();
    if(host.exitCode===null && host.signalCode===null){
      const stopped=once(host,"exit");host.kill("SIGINT");await stopped;
    }
  }
}
main().catch(err=>{console.error(err);process.exitCode=1;});
