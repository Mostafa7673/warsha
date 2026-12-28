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
(async()=>{
 log('android',sh('getprop ro.build.version.release').trim(),'webview',(sh('dumpsys webviewupdate | grep "Current WebView"')).trim());
 adb('install','old.apk');sh(`pm grant ${PK} android.permission.READ_CONTACTS`);sh('logcat -c');
 await launch();
 // بيانات على النسخة القديمة
 await ev(`openScreen('inScreen','x')`);await set('#inClient','النسر');await set('#inPhone','01000000001');await set('.in-item-name','ماتور مياه');await set('.in-item-qty',5);await tap(btn('#inScreen','حفظ الاستلام'));log('dlg',await dialog('تمام'));
 await ev(`openScreen('outScreen','x')`);await set('#outClientSelect','النسر');await set('.out-desc','لف');await set('.out-price',700);await set('#outPaid',300);await tap(btn('#outScreen','اعتماد'));log('dlg',await dialog('لأ'));
 await ev(`db.expenses.unshift(stamp({category:'مصروفات ورشة',item:'كهرباء',amount:50}));db.wages.unshift(stamp({worker:db.workers[0],type:'سلفة',amount:100}));saveDB();goHome()`);
 const a=await DB();ok(a.deliveries.length===1&&a.debts[0].amount===400,'old version data created');await sleep(1500);shot('1-old');ws.close();
 // التحديث فوقها
 const ins=adb('install','-r','new.apk');ok(ins.includes('Success'),'update installs over old');top0=null;await launch();
 const n=await DB();const same=Object.keys(a).every(k=>JSON.stringify(a[k])===JSON.stringify(n[k]));ok(same,'old data identical after update',{deliveries:n.deliveries.length,debts:n.debts.length,clients:Object.keys(n.clients).length,stock:n.stock.length});
 ok(await ev(`typeof printQuote==='function'&&db.quotes.length===0&&document.getElementById('headerTitle').innerText.includes('مركز أغا')`),'new version running');shot('2-new-home');
 // مخزن
 await ev(`openParts('stock')`);for(const [nm,u,q,c,s] of [['سلك لف 0.70','كيلو',10,400,480],['بلي 6205','قطعة',20,60,90],['مروحة 2 حصان','قطعة',5,80,120]]){await tap(`document.getElementById('partFormBtn')`);await set('#pfName',nm);await set('#pfUnit',u);await set('#pfQty',q);await set('#pfCost',c);await set('#pfSell',s);await tap(btn('#partForm','حفظ الصنف'))}
 ok((await DB()).parts.length===3,'parts added');await sleep(500);shot('3-parts');
 // فاتورة صيانة بقطع، واختيار القطعة باللمس والكتابة من الكيبورد
 await ev(`openScreen('outScreen','x')`);await set('#outClientSelect','النسر');await set('.out-desc','لف ماتور');await tap(`document.getElementById('outLabor')`);sh('input text 500');await sleep(500);await ev('document.activeElement.blur()');await sleep(500);
 ok(await ev(`document.getElementById('outNetTotal').innerText==='500'`),'keyboard typing in labor field');
 for(let i=0;i<3;i++)await tap(btn('#outScreen','إضافة قطعة غيار'));
 for(const [i,nm,q] of [[0,'سلك',0.5],[1,'بلي',2],[2,'مروحة',1]]){const R=`document.querySelectorAll('#outPartRows .part-row')[${i}]`;await tap(`${R}.querySelector('.part-name')`);await sleep(600);if(i===0)shot('4-picker');await ev(`(()=>{const e=${R}.querySelector('.part-name');e.value='${nm}';e.dispatchEvent(new Event('input'))})()`);await tap(`${R}.querySelector('.ac-item')`);await ev(`(()=>{const e=${R}.querySelector('.part-qty');e.value='${q}';e.dispatchEvent(new Event('input'))})()`)}
 await ev('document.activeElement.blur()');await sleep(500);ok(await ev(`document.getElementById('outNetTotal').innerText==='1,040'`),'invoice total 1,040',await ev(`document.getElementById('outNetTotal').innerText`));
 await set('#outPaid',600);await ev(`document.getElementById('outLabor').scrollIntoView()`);shot('5-invoice-form');await tap(btn('#outScreen','اعتماد'));const m=await dialog('أيوه');log('dlg',m);await sleep(2500);
 const f=focus();log('after whatsapp tap:',f);const act=sh('dumpsys activity activities | grep -m3 -i "wa.me"').slice(0,200);ok(!f.includes(PK)||!!act,'whatsapp link opens outside app',act);shot('6-whatsapp');await backToApp();
 let d=await DB();const q=x=>d.parts.find(p=>p.name.startsWith(x)).qty;ok(q('سلك')===9.5&&q('بلي')===18&&q('مروحة')===4,'stock deducted',[q('سلك'),q('بلي'),q('مروحة')]);
 // زيارة
 await ev(`openScreen('visitScreen','🚗 الزيارات')`);await set('#visitClient','الحاج محمد');await set('#visitPhone','01000000009');await set('#visitPlace','مزرعة النخيل');await tap(`document.querySelector('.visit-desc')`);sh('input text kashf');await sleep(500);ok(await ev(`document.querySelector('.visit-desc').value==='kashf'`),'typing work freely');await set('.visit-desc','إصلاح لوحة تحكم ولحام الأطراف');await set('.visit-qty',2);await set('.visit-price',500);await tap(btn('#visitScreen','إضافة قطعة غيار'));await set('#visitPartRows .part-name','متر كابل');await set('#visitPartRows .part-qty',4);await set('#visitPartRows .part-price',125);await ev('document.activeElement.blur()');await sleep(300);ok(await ev(`document.getElementById('visitTotal').innerText==='1,500'`),'visit work + parts total');shot('v1-form');await set('#visitPaid',1000);await tap(btn('#visitScreen','حفظ الزيارة'));log('dlg',await dialog('لأ'));
 d=await DB();ok(d.deliveries[0].kind==='visit'&&d.debts[0].amount===500,'visit saved, 500 remaining');await tap(btn('#visitList','تعديل'));await set('.visit-price',600);await tap(btn('#visitScreen','حفظ الزيارة'));log('dlg',await dialog('لأ'));d=await DB();ok(d.deliveries[0].total===1700&&d.debts.filter(x=>x.ref===d.deliveries[0].id)[0].amount===700&&d.deliveries.filter(x=>x.kind==='visit').length===1,'visit edited',d.deliveries[0].total);await ev(`document.getElementById('visitList').scrollIntoView()`);await sleep(400);shot('7-visit');
 // عرض سعر
 await ev(`goHome()`);await tap(`[...document.querySelectorAll('.icon-card')].find(b=>b.innerText.includes('عروض الأسعار'))`);await set('#quoteClient','النسر');await set('.q-desc','لوحة تحكم 10 حصان');await set('.q-qty',2);await set('.q-price',4250);await tap(btn('#quoteScreen','إضافة صنف'));{const R=`document.querySelectorAll('#quoteRows .line-row')[1]`;await tap(`${R}.querySelector('.q-desc')`);await ev(`(()=>{const e=${R}.querySelector('.q-desc');e.value='بلي';e.dispatchEvent(new Event('input'))})()`);await tap(`${R}.querySelector('.ac-item')`)}
 await ev('document.activeElement.blur()');await set('#quoteDiscount',90);await set('#quoteNotes','التسليم خلال 3 أيام من العربون');shot('q1-form');await tap(btn('#quoteScreen','حفظ عرض'));log('dlg',await dialog('لأ'));d=await DB();ok(d.quotes.length===1&&d.quotes[0].total===8500&&d.debts[0].amount===700&&q('بلي')===18,'quote saved, no money or stock touched',d.quotes[0]);
 await tap(btn('#quoteList','وافق'));await sleep(500);shot('q2-invoice');ok(await ev(`currentScreen==='outScreen'&&document.getElementById('outNetTotal').innerText==='8,500'`),'quote opens as invoice');ok(await ev(`document.getElementById('outMotors').value==='0'`),'quote takes no motors');await tap(btn('#outScreen','اعتماد'));log('dlg',await dialog('لأ'));d=await DB();ok(d.deliveries[0].total===8500&&d.quotes[0].ref===d.deliveries[0].id&&q('بلي')===17&&d.stock[0].qty===3,'invoice made from quote, motors kept',[q('بلي'),d.stock]);
 // طباعة
 await ev(`openClient(enc('الحاج محمد'))`);await sleep(500);shot('q3-list');await tap(btn('#clientDetail','طباعة الكشف'));await sleep(9000);const pf=focus();ok(pf.includes('printspooler'),'print screen opens',pf);shot('8-print');
 let D=dump();let ds=D.find(x=>x.text==='Select a printer');if(ds){tapN(ds);await sleep(2000);const o=dump().find(x=>/Save as PDF/i.test(x.text));if(o){tapN(o);await sleep(5000)}D=dump()}let sp=D.find(x=>/Save as PDF/i.test(x.text));log('printer:',sp?sp.text:D.filter(x=>x.text).map(x=>x.text).slice(0,12));
 const pb=D.find(x=>/print_button$/.test(x.rid)||/save to pdf|print/i.test(x.desc)&&/Image|Button/.test(x.cls));if(pb){tapN(pb);await sleep(5000);D=dump();const sv=D.find(x=>/^save$/i.test(x.text));shot('9-save');if(sv){tapN(sv);await sleep(5000)}}
 const pdf=sh('find /sdcard/ -name "*.pdf"').trim().split('\n').filter(x=>x.endsWith('.pdf'));log('pdf',pdf);if(pdf.length){sh(`find /sdcard/ -name "*.pdf" -exec cp {} /sdcard/p1.bin \\;`);adb('pull','/sdcard/p1.bin',`${OUT}/print.pdf`)}ok(pdf.length>0,'invoice saved as PDF');
 // من غير نت، وقفل وفتح
 sh('svc wifi disable; svc data disable');await sleep(1500);const before=JSON.stringify((await (async()=>{await backToApp();return DB()})()).deliveries);ws.close();await launch();ok(JSON.stringify((await DB()).deliveries)===before,'offline restart keeps everything');shot('10-offline');
 ok(await ev(`document.documentElement.scrollWidth<=innerWidth`),'fits screen width');
 await ev(`openParts('stock')`);sh('input keyevent 4');await sleep(1500);log('back button from inner screen ->',focus());
 ok(!errors.length,'no JS errors',errors);const cr=sh(`logcat -d | grep -A6 "FATAL EXCEPTION"`).trim();ok(!cr.includes('Process: '+PK),'no crash',cr.slice(0,500));
})().catch(e=>{fails++;log('ERROR',e.stack);log(sh('logcat -d | grep -E "FATAL|AndroidRuntime|am_crash" | tail -20'));try{shot('error')}catch{}}).finally(()=>{log('FAILS',String(fails));fs.writeFileSync(`${OUT}/result.txt`,res.join('\n'));process.exit(0)});
