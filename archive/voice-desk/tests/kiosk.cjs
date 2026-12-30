/** The actual USB-free display client from disk. No network and no physical devices. */
const {chromium}=require("playwright-core");
const assert=require("node:assert/strict");
const path=require("node:path");
const {pathToFileURL}=require("node:url");
const fs=require("node:fs");
const dir=path.resolve(process.argv[2]||path.join(__dirname,".."));
const out=path.resolve(__dirname,"../.build");
fs.mkdirSync(out,{recursive:true});

async function test(){
  const browser=await chromium.launch({headless:true,executablePath:process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE_PATH||undefined,
    args:["--use-fake-device-for-media-stream","--mute-audio","--disable-background-networking"]});
  try {
    const page=await browser.newPage({viewport:{width:960,height:480},hasTouch:true});
    const requests=[],errors=[];
    page.setDefaultTimeout(6000);
    await page.route(/^https?:\/\//,route=>{requests.push(route.request().url());return route.abort();});
    page.on("pageerror",error=>errors.push(error.message));
    page.on("console",msg=>{if(msg.type()==="error")errors.push(msg.text());});
    await page.goto(pathToFileURL(path.join(dir,"web/index.html")).href);
    await page.waitForSelector("#source:enabled");
    assert.equal(await page.locator("#mode").innerText(),"Offline");
    const press=key=>page.locator("#rows").getByRole("button",{name:key,exact:true}).tap();
    await page.tap("#keysBtn");
    await page.screenshot({path:path.join(out,"touch.png")});
    for (const key of ["Shift","M","u","s","e","Space","123","6","Del","5","?","Done"]) await press(key);
    assert.equal(await page.inputValue("#prompt"),"Muse 5?");
    assert.equal(await page.locator("#memo").isVisible(),false);
    await page.tap("#keysBtn");
    await press("x");
    await page.tap("#keysClose");
    assert.equal(await page.inputValue("#prompt"),"Muse 5?");
    console.log("Touch typing, shift, symbols, delete, Done and cancel passed. Draft not submitted.");
    await page.fill("#prompt","Dinner at 6 • Bring the bread");
    await page.tap("#submit");
    assert.equal(await page.locator("#memo").innerText(),"Dinner at 6 • Bring the bread");
    await page.screenshot({path:path.join(out,"linux-note.png")});
    await page.tap("#newBtn");
    assert.equal(await page.locator("#memo").isVisible(),false);
    await page.tap("#talk");
    await page.getByRole("button",{name:"Play test tone"}).tap();
    await page.waitForSelector("text=Test tone finished.");
    await page.screenshot({path:path.join(out,"linux-check.png")});
    await page.tap("#dismiss");
    await page.tap("#source");
    await page.getByRole("button",{name:"Keyboard",exact:true}).tap();
    for(const key of ["m","a","c",".","l","a","n","Done"]) await press(key);
    assert.equal(await page.inputValue('input[type="url"]'),"https://mac.lan");
    await page.fill('input[type="url"]',"http://example.invalid");
    await page.getByRole("button",{name:"Connect",exact:true}).tap();
    await page.waitForSelector("#sheetError:visible");
    await page.tap("#dismiss");
    await page.fill("#prompt","Temporarily displayed");
    await page.tap("#submit");
    await page.reload();
    await page.waitForSelector("#source:enabled");
    assert.equal(await page.locator("#memo").isVisible(),false);
    assert.equal(await page.inputValue("#prompt"),"");
    assert.deepEqual(requests,[]);
    assert.deepEqual(errors,[]);
    console.log("Kiosk assets opened from disk. Clock, note, clearing, muted tone, URL checks and zero HTTP requests passed.");
  } finally { await browser.close(); }
}
test().catch(err=>{console.error(err);process.exitCode=1;});
