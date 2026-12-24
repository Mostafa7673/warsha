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
async function run(tag,apk){
 log('=====',tag);sh(`pm uninstall ${PK}`);sh('pm clear com.whatsapp; pm grant com.whatsapp android.permission.POST_NOTIFICATIONS');adb('install',apk);sh(`pm grant ${PK} android.permission.READ_CONTACTS`);sh('logcat -c');top0=null;await launch();
 const sdk=+sh('getprop ro.build.version.sdk');
 await ev(`db.clients['النسر']='01000000001';saveDB();openScreen('waScreen','جروب')`);await sleep(500);shot(tag+'-0-group');
 await ev(`openScreen('settingsScreen','جروب')`);await sleep(500);
 if(sdk>=33){sh(`appops set ${PK} ACCESS_RESTRICTED_SETTINGS deny`)}
 await tap(btn('#waAutoBox','تشغيل'));log('dlg',await dialog('تمام'));for(let i=0;i<10&&!focus().includes('settings');i++)await sleep(1000);if(!focus().includes('settings')){log('NOTE settings did not open',focus(),sh('logcat -d | grep -E "FATAL|ANR|Settings" | tail -8'));sh('am start -a android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS');await sleep(4000)}shot(tag+'-1-access');log('settings',focus());
 const row=dump().find(x=>/الورشة/.test(x.text));if(row){tapN(row);await sleep(2500);shot(tag+'-2-tap');log('after tap',focus(),dump().map(x=>x.text).filter(Boolean).slice(0,14))}
 sh('input keyevent 4');await sleep(800);await backToApp();sh('input keyevent 0');await ev('renderWaAutoBox()');await sleep(800);await ev(`document.getElementById('waAutoBox').scrollIntoView()`);await sleep(400);shot(tag+'-3-noaccess');
 sh(`appops set ${PK} ACCESS_RESTRICTED_SETTINGS allow`);sh(`cmd notification allow_listener ${L}`);await sleep(2500);log('status',await st());
 post('اهلا',{});await sleep(2000);const s1=await st();log('groups',s1.groups);ok(s1.groups.includes(G),tag+' group seen');
 shot(tag+'-3b-allowed');await ev(`waAutoSetGroup(${JSON.stringify(G)})`);
 post('النسر جاب 5 ماتور مياه');await sleep(2500);ok(await has('النسر جاب 5'),tag+' message while app open');
 post('النسر دفع 500',{g:G+' (3 messages)'});await sleep(2000);ok(await has('النسر دفع 500'),tag+' title with count');
 post('تسليم 2 ماتور للنسر 700',{old:1});await sleep(2000);ok(await has('تسليم 2 ماتور للنسر 700 => النسر'),tag+' old notification shape, client right');
 post('جه ماتور من النسر');await sleep(2000);ok(await has('جه ماتور من النسر'),tag+' message without number');
 post('النسر جاب 9 ماتور',{g:'العيلة'});await sleep(1500);ok(!(await has('النسر جاب 9')),tag+' other group ignored');
 sh('input keyevent 3');await sleep(1500);post('النسر جاب 3 طلمبة');await sleep(1500);await backToApp();await sleep(1500);ok(await has('النسر جاب 3'),tag+' message while app in background');
 ws.close();sh('input keyevent 3');await sleep(800);sh(`am kill ${PK}`);await sleep(1500);post('النسر جاب 4 طلمبة');await sleep(2500);await launch();ok(await has('النسر جاب 4'),tag+' message while app closed');
 ws.close();log(adb('install','-r',apk).trim());await sleep(4000);post('النسر جاب 6 طلمبة');await sleep(2500);top0=null;await launch();await sleep(2000);ok(await has('النسر جاب 6'),tag+' message after app update, before opening');
 post('النسر جاب 7 طلمبة');await sleep(2500);ok(await has('النسر جاب 7'),tag+' message after app update');
 ws.close();sh(`am force-stop ${PK}`);await sleep(1500);post('النسر جاب 8 طلمبة');await sleep(1500);await launch();await sleep(3500);ok(await has('النسر جاب 8'),tag+' message while force-stopped');
 post('النسر جاب 11 طلمبة');await sleep(2500);ok(await has('النسر جاب 11'),tag+' message after force stop');log('status',await st());
 {const n=(await inbox()).length;sh(`cmd notification disallow_listener ${L}`);await sleep(1500);sh(`cmd notification allow_listener ${L}`);await sleep(3000);await backToApp();await sleep(1500);const b=await inbox();ok(b.length===n&&new Set(b).size===n,tag+' no duplicates after reconnect',[n,b.length])}
 await ev(`openScreen('settingsScreen','جروب');renderWaAutoBox();document.getElementById('waAutoBox').scrollIntoView()`);await sleep(2500);shot(tag+'-5-ok');
 await ev(`openScreen('waScreen','جروب')`);await sleep(400);await ev(`document.getElementById('waInput').value='النسر جاب 12 ماتور';document.getElementById('waInput').select()`);await cdp('Runtime.evaluate',{expression:`document.execCommand('copy');document.getElementById('waInput').value=''`,userGesture:true});
 await tap(btn('#waScreen','لصق الرسالة'));await sleep(1000);ok(await ev(`document.getElementById('waClient').value==='النسر'&&document.querySelector('.wa-item-qty').value==='12'`),tag+' paste button');
 sh(`am start -a android.intent.action.SEND -t text/plain -n ${PK}/.MainActivity --es android.intent.extra.TEXT 'النسر جاب 13 ماتور'`);await sleep(2500);ok(await ev(`document.querySelector('.wa-item-qty').value==='13'`),tag+' share to app');
 await ev(`openScreen('waScreen','جروب')`);await sleep(600);shot(tag+'-4-screen');log('inbox',await inbox());
 sh('input keyevent 4');await sleep(1200);log('back 1',focus());const h=focus().includes(PK)&&await ev('!currentScreen');ok(h,tag+' phone back returns to home');
 if(h){sh('input keyevent 4');await sleep(1500);ok(!focus().includes(PK),tag+' back from home exits')}
 ok(!errors.length,tag+' no JS errors',errors);errors=[];try{ws.close()}catch{}
}
(async()=>{log('android',sh('getprop ro.build.version.release').trim());adb('install','fake.apk');sh('pm grant com.whatsapp android.permission.POST_NOTIFICATIONS');
 for(const [t,a] of [['v10','old.apk'],['fix','fix.apk']])try{await run(t,a)}catch(e){fails++;log('ERROR',t,e.stack);log(sh('logcat -d | grep -E "AndroidRuntime" | tail -20'));shot(t+'-error');try{ws.close()}catch{}}
})().catch(e=>{fails++;log('ERROR',e.stack)}).finally(()=>{log('FAILS',String(fails));fs.writeFileSync(`${OUT}/result.txt`,res.join('\n'));process.exit(0)});
