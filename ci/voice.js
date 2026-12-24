const {execFileSync}=require('child_process'),fs=require('fs');
const PK='com.mostafa.warsha',OUT='out';fs.mkdirSync(OUT,{recursive:true});
const res=[];const log=(...a)=>{const s=a.map(x=>typeof x==='string'?x:JSON.stringify(x)).join(' ');console.log(s);res.push(s)};
const adb=(...a)=>execFileSync('adb',a,{maxBuffer:1e8,timeout:120000}).toString();const sh=c=>{try{return adb('shell',c)}catch(e){return 'ERR '+(e.stdout||'')+e.message}};
const sleep=t=>new Promise(r=>setTimeout(r,t));
const shot=n=>fs.writeFileSync(`${OUT}/${n}.png`,execFileSync('adb',['exec-out','screencap','-p'],{maxBuffer:1e8}));
let fails=0;const ok=(c,n,x='')=>{if(!c)fails++;log(c?'PASS':'FAIL',n,x)};
let ws,id=0,pend={},errors=[];
async function connect(){for(let i=0;i<60;i++){try{const pid=sh(`pidof ${PK}`).trim();if(pid){adb('forward','tcp:9333',`localabstract:webview_devtools_remote_${pid}`);
 const l=await(await fetch('http://localhost:9333/json')).json();const t=l.find(x=>x.url.includes('index.html'));if(t){ws=new WebSocket(t.webSocketDebuggerUrl);await new Promise((r,j)=>{ws.onopen=r;ws.onerror=j});
 ws.onmessage=m=>{const d=JSON.parse(m.data);if(d.id){pend[d.id]?.(d);delete pend[d.id]}else if(d.method==='Runtime.exceptionThrown')errors.push(d.params.exceptionDetails.exception?.description||d.params.exceptionDetails.text)};
 await cdp('Runtime.enable');return}}}catch(e){}await sleep(1000)}throw Error('no webview')}
const cdp=(method,params={})=>new Promise((r,j)=>{const i=++id;pend[i]=r;setTimeout(()=>j(Error('timeout '+method+' '+(params.expression||'').slice(0,80))),25000);ws.send(JSON.stringify({id:i,method,params}))});
const ev=async e=>{const d=await cdp('Runtime.evaluate',{expression:e,returnByValue:true,awaitPromise:true});if(d.result.exceptionDetails)throw Error(d.result.exceptionDetails.exception?.description||'eval');return d.result.result.value};
const launch=async()=>{sh(`am force-stop ${PK}`);await sleep(1000);sh(`am start -W -n ${PK}/.MainActivity`);await connect();await sleep(2500)};
function dump(){for(let i=0;i<6;i++){sh('rm -f /sdcard/u.xml; uiautomator dump /sdcard/u.xml');const x=sh('cat /sdcard/u.xml');if(x.includes('<hierarchy'))return [...x.matchAll(/<node [^>]*>/g)].map(m=>{const g=k=>(m[0].match(new RegExp(' '+k+'="([^"]*)"'))||[])[1]||'';const b=g('bounds').match(/\d+/g)||[0,0,0,0];return{text:g('text'),cls:g('class'),pkg:g('package'),rid:g('resource-id'),desc:g('content-desc'),b:b.map(Number)}})}return[]}
const tapN=n=>sh(`input tap ${(n.b[0]+n.b[2])>>1} ${(n.b[1]+n.b[3])>>1}`);
let top0=null;
async function tap(expr){ // لمسة حقيقية على الشاشة
 if(top0==null){const w=dump().find(n=>n.cls==='android.webkit.WebView');top0=w?w.b[1]:0}
 const r=await ev(`(()=>{const e=${expr};e.scrollIntoView({block:'center'});const r=e.getBoundingClientRect();return [(r.left+r.width/2)*devicePixelRatio,(r.top+r.height/2)*devicePixelRatio]})()`);await sleep(250);sh(`input tap ${Math.round(r[0])} ${Math.round(r[1]+top0)}`);await sleep(500)}
const btn=(scr,t)=>`[...document.querySelectorAll('${scr} button')].find(b=>b.innerText.includes('${t}'))`;
async function dialog(b){for(let i=0;i<8;i++){const d=dump();const n=d.find(x=>x.cls==='android.widget.Button'&&x.text===b);if(n){const m=d.find(x=>x.rid==='android:id/message')?.text||'';tapN(n);await sleep(900);return m}await sleep(500)}return null}
const set=(sel,v)=>ev(`(()=>{const e=document.querySelector(${JSON.stringify(sel)});e.value=${JSON.stringify(String(v))};e.dispatchEvent(new Event('input',{bubbles:true}));e.dispatchEvent(new Event('change',{bubbles:true}))})()`);
const DB=()=>ev(`JSON.parse(localStorage.getItem('workshopDB_v5'))`);
const focus=()=>sh('dumpsys window | grep mCurrentFocus').trim();
const backToApp=async()=>{sh(`am start -n ${PK}/.MainActivity`);await sleep(1500)};

const G='فريق الورشة';let nid=10;
const post=(t,o={})=>{const q=x=>`'${x}'`;return sh(`am broadcast -f 32 -n com.whatsapp/.R1 --es g ${q(o.g||G)} --es s ${q(o.s||'~ أبوبكر')} --es t ${q(t)} --ei id ${++nid} ${o.old?'--ez old true':''}`)};
const st=()=>ev('JSON.parse(AndroidApp.waAutoStatus())');
const inbox=()=>ev(`(db.waInbox||[]).map(x=>x.text+' => '+x.rec.client+' / '+x.rec.type)`);
const has=async t=>(await inbox()).some(x=>x.startsWith(t));
const L=PK+'/'+PK+'.WaListener';

const D='/sdcard/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Voice Notes/202652';let wn=0;
const drop=f=>{const n=`PTT-20261224-WA000${++wn}.opus`;adb('push',`voice/${f}.ogg`,'/data/local/tmp/x.ogg');sh(`cp /data/local/tmp/x.ogg '${D}/${n}'; touch '${D}/${n}'`)};
const vs=()=>ev('JSON.parse(AndroidApp.voiceStatus())');
const until=async(f,n)=>{const t=Date.now();while(Date.now()-t<n*1000){try{if(await f())return Math.round((Date.now()-t)/1000)+'s'}catch(e){}await sleep(1000)}return false};
const press=async re=>{for(let i=0;i<8;i++){const n=dump().find(x=>re.test(x.text));if(n){tapN(n);await sleep(1800);return n.text}await sleep(1000)}return null};
const recs=()=>ev(`(db.waInbox||[]).map(x=>[x.voice?'V':'T',x.text,x.rec?x.rec.type+'/'+x.rec.client+'/'+x.rec.amount+'/'+x.rec.items.map(i=>i.qty+' '+i.item).join('+'):'',x.error||''].join('|'))`);
(async()=>{
 log('android',sh('getprop ro.build.version.release').trim(),sh('cat /proc/meminfo | head -1').trim());
 adb('install','fake.apk');sh('pm grant com.whatsapp android.permission.POST_NOTIFICATIONS');sh(`mkdir -p '${D}'`);adb('push','voice/w4.ogg','/data/local/tmp/w4.ogg');sh('chmod 644 /data/local/tmp/w4.ogg');drop('w1');log(sh(`ls -la '${D}'`));
 adb('install','fix.apk');sh(`pm grant ${PK} android.permission.READ_CONTACTS`);sh('logcat -c');await launch();
 await until(()=>ev('typeof db!=="undefined"'),30);
 await ev(`db.clients={'النسر':'01000000001','أحمد عوض':'01000000002'};waAutoCfg().enabled=true;waAutoCfg().group=${JSON.stringify(G)};saveDB();waAutoSync()`);sh(`cmd notification allow_listener ${L}`);await sleep(2000);
 await ev(`openScreen('waScreen','جروب')`);await sleep(800);log('voice',await vs());shot('1-start');
 await tap(btn('#voiceBox','نزّل ملف'));log('dlg',await dialog('تمام')||await dialog('آه')||dump().filter(x=>/Button/.test(x.cls)).map(x=>x.text));await sleep(3000);shot('2-download');
 const dl=await until(async()=>(await vs()).model,240);ok(dl,'voice file downloaded',dl);
 await tap(btn('#voiceBox','فولدر'));log('dlg',await dialog('تمام'));await sleep(3000);shot('3-picker');log('picker',dump().map(x=>x.text).filter(Boolean).slice(0,12));
 log('use',await press(/use this folder|استخدام/i));shot('4-allow');log('allow',await press(/^(allow|سماح)$/i));await sleep(1500);
 ok((await vs()).folder,'folder allowed');ok(await ev(`JSON.parse(AndroidApp.voiceList()).length===1`),'voice listed');await sleep(500);await ev(`document.getElementById('voiceBox').scrollIntoView()`);await sleep(700);shot('5-list');
 await tap(btn('#voiceBox','اقراه'));const t1=await until(()=>ev(`waInput.value.length>3&&document.getElementById('waPreview').style.display!=='none'`),90);ok(t1,'one-tap voice read',t1);log('text',await ev('waInput.value'),await ev(`waClient.value+' / '+document.querySelector('.wa-item-qty').value+' '+document.querySelector('.wa-item-name').value`));ok(await ev(`waClient.value==='النسر'&&document.querySelector('.wa-item-qty').value==='5'`),'one-tap analysed right');await sleep(700);shot('6-read');
 sh('input keyevent 3');await sleep(1000);drop('w2');post('🎤 Voice message (0:04)');await sleep(12000);await backToApp();const t2=await until(async()=>(await recs()).some(x=>x.includes('أحمد عوض/3000')),60);ok(t2,'auto voice in background',t2);
 ws.close();sh('input keyevent 3');await sleep(800);sh(`am kill ${PK}`);await sleep(1500);drop('w3');post('🎤 رسالة صوتية (0:03)');await sleep(12000);await launch();const t3=await until(async()=>(await recs()).some(x=>x.includes('النسر/1500')),60);ok(t3,'auto voice while app closed',t3);
 ok(await ev('db.payments.length===0'),'voice not recorded without approval');log('inbox',await recs());
 sh(`am start -a android.intent.action.SEND -t audio/ogg -n ${PK}/.MainActivity --eu android.intent.extra.STREAM content://com.whatsapp.fake/a.ogg`);const t4=await until(async()=>(await recs()).some(x=>x.includes('2 ماتور+1 غطاس')),60);ok(t4,'share voice from chat app',t4);
 await ev(`openScreen('waScreen','جروب')`);await sleep(1500);shot('7-inbox');
 await tap(btn('#waInboxBox','اسمع'));await sleep(500);log('play',(await vs()).playing);
 post('النسر جاب 5 ماتور مياه');await sleep(2500);ok((await recs()).some(x=>x.startsWith('T|النسر جاب 5')),'text messages still read');log('inbox',await recs());
 log(sh(`dumpsys meminfo ${PK} | grep -E "TOTAL PSS|TOTAL:|TOTAL "`));ok(!errors.length,'no JS errors',errors);const cr=sh('logcat -d | grep -E "FATAL EXCEPTION|Fatal signal|lowmemorykiller.*warsha" | tail -5');ok(!/FATAL|signal/.test(cr.replace(/grep -E.*/,'')),'no crash',cr.slice(0,400));
})().catch(e=>{fails++;log('ERROR',e.stack);log(sh(`logcat -d | grep -E "AndroidRuntime|warsha|onnx" | tail -25`));try{shot('error')}catch{}}).finally(()=>{log('FAILS',String(fails));fs.writeFileSync(`${OUT}/result.txt`,res.join('\n'));process.exit(0)});
