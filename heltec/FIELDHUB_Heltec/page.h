#pragma once
static const char PAGE[] PROGMEM = R"HTML(<!doctype html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>FIELDHUB</title>
<style>body{font:15px system-ui;background:#10151d;color:#e8eef7;margin:0 auto;max-width:640px;padding:14px}
section{background:#1b2634;border-radius:12px;padding:12px;margin:10px 0}
input,textarea{width:100%;box-sizing:border-box;background:#10151d;color:#e8eef7;border:1px solid #3a4a60;border-radius:8px;padding:8px;margin:3px 0;font:14px monospace}
button{padding:10px 16px;border:0;border-radius:8px;margin:3px;background:#3b82f6;color:#fff;font-weight:600}
.stop{background:#dc2626;width:100%}pre{white-space:pre-wrap;max-height:180px;overflow:auto;font-size:12px}</style></head><body>
<h2>FIELDHUB</h2>
<button class="stop" onclick="post('/api/stop')">STOP SCAN</button>
<section><div id="st">Loading...</div></section>
<section><b>CYD console</b> <button onclick="logText.textContent=''">Clear</button><pre id="logText" style="max-height:320px;background:#0b0f15;padding:8px"></pre>
<div id="quick"></div><input id="cmd" placeholder="command, then Enter" autocapitalize="off" autocorrect="off"></section>
<section><b>Reticulum (Wi-Fi + LoRa)</b> <div id="net">Loading...</div><div id="peers"></div>
<input id="to" placeholder="peer hash (tap a peer)"><input id="msg" maxlength="200" placeholder="message">
<button onclick="post('/api/send',{to:$('to').value.trim(),text:$('msg').value})">Send</button><button onclick="post('/api/announce')">Announce</button><div id="msgs"></div>
<details><summary>Radio settings (antenna must be attached)</summary>
<label><input type="checkbox" id="on" style="width:auto"> Radio on</label>
<input id="freq" placeholder="MHz"><input id="bw" placeholder="bandwidth kHz"><input id="sf" placeholder="spreading factor"><input id="cr" placeholder="coding rate 5-8"><input id="power" placeholder="SX1262 dBm">
<button onclick="saveRadio()">Save and restart</button></details></section>
<section><b>UART lanes</b><div id="lanes"></div></section>
<section><b>Captures on Heltec</b> <small id="cap"></small><div id="files"></div></section>
<section><b>Operations</b><div id="ops"></div></section>
<section><details><summary>Join your home Wi-Fi (optional)</summary><input id="ssid" placeholder="network name (blank = off)"><input id="pass" type="password" placeholder="password">
<button onclick="post('/api/wifi',{ssid:$('ssid').value,pass:$('pass').value})">Save and restart</button></details></section>
<p>Macros: one command per line. <code>wait 5000</code> pauses 5 s.</p><div id="m"></div>
<script>
const $=id=>document.getElementById(id);
async function post(u,d){const r=await fetch(u,{method:'POST',headers:{'X-Heltec':'1'},body:new URLSearchParams(d||{})});
 const t=await r.text();if(!r.ok)alert(t);tick().catch(()=>{});return r.ok}
async function load(){const a=await(await fetch('/api/macros')).json();a.forEach((x,i)=>{
 const s=document.createElement('section'),n=document.createElement('input'),c=document.createElement('textarea');
 n.placeholder='Macro '+(i+1)+' name';n.maxLength=16;n.value=x.name;c.rows=4;c.maxLength=500;c.value=x.cmds;
 c.placeholder='scanall\nwait 15000\nstopscan';
 const save=()=>post('/api/macro',{i,name:n.value,cmds:c.value});
 const b=(t,f)=>{const e=document.createElement('button');e.textContent=t;e.onclick=f;return e};
 s.append(n,c,b('Save',save),b('Save and run',async()=>{if(await save())post('/api/run',{i})}));$('m').append(s)})}
const el=(t,x)=>{const e=document.createElement(t);e.textContent=x;return e};
async function tick(){const j=await(await fetch('/api/status')).json();
 $('st').textContent=`CYD: ${!j.cyd?'not responding':j.scan||'connected'} | GPS: ${!j.cyd?'--':j.fix?j.lat+', '+j.lon+' ('+j.sats+' sats)':'searching'} | Dropped: ${j.lost} | SD errors: ${j.sderr} | ${j.action}`;
 $('lanes').replaceChildren(...j.lanes.map((l,i)=>el('div',`Lane ${i+1}: ${l.up?'up':'down'}, ${l.rate} B/s, ${l.bytes} bytes, ${l.bad} bad frames`)));
 $('cap').textContent=`${Math.round(j.held/1024)} of ${Math.round(j.budget/1024)} kB, ${Math.round(j.backlog/1024)} kB waiting on CYD`;
 $('files').replaceChildren(...j.files.map(f=>{const d=el('div',`${f.name} (${f.size} bytes) `),a=el('a','Download'),b=el('button','Delete');
  a.href='/capture?id='+f.id;a.style.color='#93c5fd';b.onclick=()=>{if(confirm('Delete from Heltec? It stays on the CYD SD card.'))post('/api/delete',{id:f.id})};d.append(a,b);return d}));
 $('ops').replaceChildren(...j.ops.sort((a,b)=>b.id-a.id).map(o=>el('div',`#${o.id} ${o.name} at +${o.at}s: ${o.status}`)));
 if(j.sta)$('lanes').append(el('div',`Home Wi-Fi address: ${j.sta}`));
 $('lanes').append(el('div',`Heltec up ${j.uptime}s, free RAM ${Math.round(j.heap/1024)} kB, free PSRAM ${Math.round(j.psram/1024)} kB`))}
let seen=0,filled=false;
async function logTick(){const j=await(await fetch('/api/log?from='+seen)).json(),p=$('logText');seen=j.n;
 if(j.t){const stick=p.scrollTop+p.clientHeight>=p.scrollHeight-30;p.textContent=(p.textContent+j.t).slice(-20000);if(stick)p.scrollTop=p.scrollHeight}}
async function netTick(){const j=await(await fetch('/api/net')).json();
 $('net').textContent=`${j.state} | LoRa ${j.lora}${j.hash?' | my hash '+j.hash:''} | LoRa rx ${j.rx} tx ${j.tx} (${j.txerr} failed)${j.rx?' | RSSI '+j.rssi+' SNR '+j.snr:''}${j.error?' | '+j.error:''}`;
 $('peers').replaceChildren(...j.peers.map(p=>{const b=el('button',`${p.name} (${p.age}s ago)`);b.onclick=()=>$('to').value=p.hash;return b}));
 $('msgs').replaceChildren(...j.msgs.sort((a,b)=>b.id-a.id).map(m=>el('div',`${m.dir=='in'?'<-':'->'} ${m.text}  [${m.status}]`)));
 if(!filled){filled=true;const c=j.cfg;$('on').checked=c.on;for(const k of ['freq','bw','sf','cr','power'])$(k).value=c[k]}}
function saveRadio(){const d={on:$('on').checked?1:0};for(const k of ['freq','bw','sf','cr','power'])d[k]=$(k).value;post('/api/radio',d)}
for(const c of ['info','help','scanall','sniffbeacon','sniffprobe','sniffdeauth','stopscan','list -a','gpsdata','ls /']){const b=el('button',c);b.onclick=()=>post('/api/cmd',{cmd:c});$('quick').append(b)}
$('cmd').onkeydown=async e=>{if(e.key=='Enter'&&await post('/api/cmd',{cmd:$('cmd').value}))$('cmd').value=''};
function every(f,ms){const run=async()=>{try{await f()}catch(e){}setTimeout(run,ms)};run()}
load();every(tick,2000);every(logTick,1000);every(netTick,2500);
</script></body></html>)HTML";
