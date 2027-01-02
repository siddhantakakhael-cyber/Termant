// Deterministic Gemini Live protocol and call lifecycle checks. No network, mic or key.
const assert = require('assert');
const fs = require('fs');
const vm = require('vm');
const html = fs.readFileSync(require('path').join(__dirname, '..', 'index.html'), 'utf8');
const script = html.match(/<script>([\s\S]*?)<\/script>/)[1];
const els = {};
function el(id) {
  return els[id] || (els[id] = { textContent: '', style: {}, classList: {add(){},remove(){}},
    setAttribute(k,v){this[k]=v;}, hidden: false });
}
let micResolve, micRequests = 0, stopped = 0, processor, lastBuffer, stoppedOutput = 0;
const track = {enabled:true,stop(){stopped++;}};
const stream = {getTracks(){return [track];}};
class AudioContext {
  constructor(){this.sampleRate=48000; this.currentTime=0; this.state='running'; this.destination={};}
  createBuffer(c,n,rate){let a=new Float32Array(n); lastBuffer=a; return {getChannelData(){return a;}, duration:n/rate};}
  createBufferSource(){return {connect(){},start(){},stop(){stoppedOutput++;}};}
  createMediaStreamSource(){return {connect(){}};}
  createScriptProcessor(){return processor={connect(){}};}
  createGain(){return {gain:{value:0,setValueAtTime(){},linearRampToValueAtTime(){}},connect(){}};}
  createOscillator(){return {frequency:{},connect(){},start(){},stop(){}};}
  close(){} resume(){}
}
const sockets = [];
class WebSocket {
  constructor(url){this.url=url;this.readyState=1;this.sent=[];sockets.push(this);}
  send(m){this.sent.push(JSON.parse(m));}
  close(){this.readyState=3;}
  message(m){this.onmessage({data:JSON.stringify(m)});}
}
let toolResolve, configResolve, scheduleOk = true;
let nextTimer = 0; const timers = new Map(), intervals = new Map();
const calls=[];
function response(json){return {ok:true,json:()=>Promise.resolve(json)};}
function fetch(url,opts){
  calls.push([url,opts]);
  if (url === '/config') return configResolve ? new Promise(r=>{configResolve=r;}) : Promise.resolve(response({key:'test-key',model:'gemini-live-1',voice:'Puck',tool_token:'test'}));
  if (url === '/tool') return new Promise(r=>toolResolve=r);
  if (url.startsWith('/schedule?')) return Promise.resolve(response({ok:scheduleOk}));
  return Promise.resolve(response({call:null,ok:1}));
}
const ctx = {console, URL, Uint8Array, Int16Array, Float32Array, Math, Date, JSON, Promise,
  location:{href:'http://127.0.0.1:8765/?idle=1',replace(){}}, history:{length:0},
  sessionStorage:{getItem(){return null;},setItem(){}},
  document:{getElementById:el,querySelectorAll(){return [];},addEventListener(){}},
  navigator:{mediaDevices:{getUserMedia(){micRequests++;return new Promise(r=>micResolve=r);}}},
  fetch,WebSocket,AudioContext,
  setTimeout(fn,ms){const id=++nextTimer; timers.set(id,{fn,ms}); return id;},
  clearTimeout(id){timers.delete(id);},
  setInterval(fn,ms){const id=++nextTimer; intervals.set(id,{fn,ms}); return id;},
  clearInterval(id){intervals.delete(id);},
  requestAnimationFrame(){},btoa:s=>Buffer.from(s,'binary').toString('base64'),atob:s=>Buffer.from(s,'base64').toString('binary'),
  addEventListener(){},termant:{busy(){},close(){},screenOff(){}} };
ctx.window=ctx;
vm.createContext(ctx); vm.runInContext(script,ctx);
assert.equal(ctx.termantCallBooted, true, 'packaged call page completed boot');
const flush = async()=>{for(let i=0;i<8;i++) await Promise.resolve();};
(async()=>{
  await ctx.beginCall();
  let ws=sockets[0]; assert(ws.url.includes('/ws/google.ai.')); ws.onopen();
  assert.deepStrictEqual(Object.keys(ws.sent[0]),['setup']);
  assert.equal(ws.sent[0].setup.generationConfig.speechConfig.voiceConfig.prebuiltVoiceConfig.voiceName,'Puck');
  assert.deepStrictEqual(Object.keys(ws.sent[0].setup.inputAudioTranscription),[]);
  assert.equal(micRequests,0,'do not record before setupComplete');
  ws.message({setupComplete:{}}); assert.equal(micRequests,1);
  assert.equal(ws.sent[1].realtimeInput.text,'Say hello briefly to start the call.');
  el('mute').onclick(); // permission has not returned yet
  micResolve(stream); await flush();
  assert.equal(track.enabled, false, 'late microphone grant must inherit mute');
  assert.equal(el('mute')['aria-pressed'], 'true');
  el('mute').onclick(); assert.equal(track.enabled, true, 'unmute restores track');
  // Returning to chat must not stop the socket, microphone or call.
  let minimized = 0; ctx.EMBED = true; ctx.termant.minimize = () => minimized++;
  const beforeBack = ws.sent.length;
  ctx.backToChat();
  assert.equal(minimized, 1); assert.equal(ws.readyState, 1); assert(ctx.S.inCall);
  assert.equal(ws.sent.length, beforeBack); assert.equal(stopped, 0);
  processor.onaudioprocess({inputBuffer:{getChannelData(){return new Float32Array(2048).fill(0.25);}}});
  let audio=ws.sent.at(-1); assert.equal(audio.realtimeInput.audio.mimeType,'audio/pcm;rate=16000');
  assert(Buffer.from(audio.realtimeInput.audio.data,'base64').length>0);
  el('mute').onclick(); assert.equal(ws.sent.at(-1).realtimeInput.audioStreamEnd,true);
  assert.equal(track.enabled, false, 'muting disables the audio track');
  const count=ws.sent.length; processor.onaudioprocess({inputBuffer:{getChannelData(){throw Error('muted mic read');}}});
  assert.equal(ws.sent.length,count); el('mute').onclick(); assert.equal(track.enabled, true);
  const send = ws.send; ws.send = () => { throw Error('closing socket'); };
  el('mute').onclick(); assert.equal(track.enabled, false); assert.equal(el('mute')['aria-pressed'], 'true');
  ws.send = send; el('mute').onclick(); assert.equal(track.enabled, true);
  let captions = []; ctx.termant.caption = (who, text) => captions.push([who, text]);
  ws.message({serverContent:{inputTranscription:{text:'hello'},outputTranscription:{text:'hi'}}});
  assert.deepStrictEqual(captions, [['her', 'hi'], ['me', 'hello']], 'live captions reach the Android bridge');
  assert.equal(el('callTranscript').textContent,'You: hello');
  assert.equal(el('callReply').textContent,'Termant: hi'); assert.equal(ctx.herBuf,'hi');
  ws.message({serverContent:{modelTurn:{parts:[{inlineData:{data:Buffer.from([0,128,255,127]).toString('base64'),mimeType:'audio/pcm;rate=24000'}}]}}});
  assert.equal(lastBuffer[0],-1); assert(lastBuffer[1]>0.99);
  ws.message({serverContent:{interrupted:true}}); assert.equal(stoppedOutput,1);
  ws.message({toolCall:{functionCalls:[{id:'no-chat',name:'send_to_chat',args:{request:'build a site'}}]}});
  assert.match(ws.sent.at(-1).toolResponse.functionResponses[0].response.result,/^fail:/);
  let chatState={id:'chat-1',index:2,busy:false,text:'same answer'};
  ctx.termant.chatResult=()=>JSON.stringify(chatState);
  ctx.termant.chatSend=()=>{chatState.busy=true; return true;};
  ws.message({toolCall:{functionCalls:[{id:'chat',name:'send_to_chat',args:{request:'build a site'}}]}});
  assert.match(ws.sent.at(-1).toolResponse.functionResponses[0].response.result,/^ok/);
  ws.message({toolCall:{functionCalls:[{id:'schedule',name:'schedule_call',args:{minutes:2}}]}});
  await flush(); assert.equal(ws.sent.at(-1).toolResponse.functionResponses[0].id,'schedule');
  assert.match(ws.sent.at(-1).toolResponse.functionResponses[0].response.result,/^ok/);
  scheduleOk=false;
  ws.message({toolCall:{functionCalls:[{id:'bad-schedule',name:'schedule_call',args:{minutes:2}}]}});
  await flush(); assert.match(ws.sent.at(-1).toolResponse.functionResponses[0].response.result,/^fail/);
  ws.message({toolCall:{functionCalls:[{id:'abc',name:'do_tool',args:{name:'wifi',args:'status'}}]}});
  toolResolve(response({ok:true,out:'done'})); await flush();
  assert.equal(ws.sent.at(-1).toolResponse.functionResponses[0].id,'abc');
  assert.equal(ws.sent.at(-1).toolResponse.functionResponses[0].response.result,'ok: done');
  ws.message({toolCall:{functionCalls:[{id:'cancel',name:'do_tool',args:{name:'wifi'}}]}});
  ws.message({toolCallCancellation:{ids:['cancel']}}); let before=ws.sent.length;
  toolResolve(response({ok:true,out:'late'})); await flush(); assert.equal(ws.sent.length,before);
  // Session resumption retains the handle and does not restart with a greeting.
  el('mute').onclick(); assert.equal(track.enabled, false);
  ws.message({sessionResumptionUpdate:{newHandle:'resume-1',resumable:true}});
  ws.message({goAway:{timeLeft:'20s'}});
  assert.equal(ws.readyState,3); assert.equal(stopped,1); assert(!ctx.setupReady);
  chatState={id:'chat-1',index:4,busy:false,text:'same answer'};
  const watcher=[...intervals.values()].find(t=>t.ms===3000); assert(watcher);
  watcher.fn(); assert(ctx.chatWatch, 'result waits while disconnected');
  const resume=[...timers.entries()].find(([,t])=>t.ms===600);
  assert(resume); timers.delete(resume[0]); resume[1].fn();
  ws=sockets.at(-1); ws.onopen();
  assert.equal(ws.sent[0].setup.model,'models/gemini-live-1');
  assert.equal(ws.sent[0].setup.sessionResumption.handle,'resume-1');
  ws.message({setupComplete:{}}); assert.match(ws.sent[1].realtimeInput.text,/resume/);
  micResolve(stream); await flush();
  assert.equal(track.enabled, false, 'reconnected call must remain muted');
  el('mute').onclick(); assert.equal(track.enabled, true);
  watcher.fn();
  assert.match(ws.sent.at(-1).realtimeInput.text,/same answer/);
  assert.equal(ctx.chatWatch,null, 'new reply delivered once even if text repeats');
  ctx.endCall(); assert.equal(stopped,2); assert.equal(ws.readyState,3); assert(!ctx.S.inCall);
  // A late microphone grant must not resurrect the call.
  ctx.cfg=null; await ctx.beginCall(); ws=sockets.at(-1);
  assert.equal(el('callTranscript').textContent, ''); assert.equal(el('callReply').textContent, '');
  ws.onopen(); assert.deepStrictEqual(Object.keys(ws.sent[0].setup.sessionResumption), [], 'new call must not reuse old handle');
  ws.message({setupComplete:{}});
  ctx.endCall(); micResolve(stream); await flush(); assert.equal(stopped,3);
  // Ending while configuration is pending must not create a WebSocket later.
  ctx.cfg=null; configResolve=()=>{}; const starting=ctx.beginCall(); const n=sockets.length;
  ctx.endCall(); configResolve(response({key:'key',model:'gemini-live-1'})); await starting;
  assert.equal(sockets.length,n);
  // A silent socket cannot leave the call on Connecting forever.
  configResolve=null; ctx.cfg=null; await ctx.beginCall(); ws=sockets.at(-1);
  const timeout=[...timers.entries()].find(([,t])=>t.ms===25000);
  assert(timeout, 'setup timeout armed'); timers.delete(timeout[0]); timeout[1].fn();
  assert.equal(ws.readyState,3); assert.match(el('status').textContent,/timeout/);
  const disconnect=[...timers.entries()].find(([,t])=>t.ms===3000);
  assert(disconnect, 'timeout closes call'); timers.delete(disconnect[0]); disconnect[1].fn();
  assert(!ctx.S.inCall);
  // Each built-in chat supplies a distinct voice and its name; no provider is contacted.
  for (const [id, voice] of [['','Puck'],['ultron','Fenrir'],['jarvis','Charon'],['miss_minute','Kore'],['friday','Aoede']]) {
    assert.equal(ctx.callProfiles[id].voice, voice);
  }
  ctx.callProfile=ctx.callProfiles.friday; ctx.cfg=null;
  await ctx.beginCall(); ws=sockets.at(-1); ws.onopen();
  assert.equal(ws.sent[0].setup.generationConfig.speechConfig.voiceConfig.prebuiltVoiceConfig.voiceName,'Aoede');
  assert.match(ws.sent[0].setup.systemInstruction.parts[0].text, /Current call persona: Friday/);
  ctx.onTranscript('her', 'Hello'); assert.equal(el('callReply').textContent, 'Friday: Hello');
  ws.message({setupComplete:{}}); micResolve(stream); await flush();
  el('mute').onclick(); assert.equal(track.enabled, false);
  ctx.toolBusy = {pending:{callId:'x'}};
  assert.equal(ctx.switchCallPersona('jarvis'), false, 'do not switch with a tool in flight');
  ctx.toolBusy = {};
  ctx.termant.personaAllowed = () => false;
  assert.equal(ctx.switchCallPersona('jarvis'), false, 'do not switch with an Android approval pending');
  ctx.termant.personaAllowed = () => true;
  let chosenPersona = null; ctx.termant.personaChanged = id => chosenPersona = id;
  ctx.resumeHandle = 'old-persona-session';
  const beginsBefore = calls.filter(([url])=>url === '/begin').length;
  assert.equal(ctx.switchCallPersona('jarvis'), true);
  assert.equal(chosenPersona, 'jarvis', 'Android dock is updated after selection');
  assert.equal(ws.readyState, 3); assert.equal(ctx.setupReady, false);
  const personaTimer=[...timers.entries()].find(([,t])=>t.ms===600);
  assert(personaTimer); timers.delete(personaTimer[0]); personaTimer[1].fn();
  ws=sockets.at(-1); ws.onopen();
  assert.equal(ws.sent[0].setup.generationConfig.speechConfig.voiceConfig.prebuiltVoiceConfig.voiceName,'Charon');
  assert.deepStrictEqual(Object.keys(ws.sent[0].setup.sessionResumption), []);
  assert.match(ws.sent[0].setup.systemInstruction.parts[0].text, /Current call persona: Jarvis/);
  assert(!ws.sent[0].setup.systemInstruction.parts[0].text.includes('Current call persona: Friday'));
  ws.message({setupComplete:{}}); assert.match(ws.sent[1].realtimeInput.text, /context has reset/);
  micResolve(stream); await flush(); assert.equal(track.enabled, false, 'mute survives persona reconnect');
  assert.equal(calls.filter(([url])=>url === '/begin').length, beginsBefore, 'switch must not create another call');
  ctx.endCall();
  // A stuck local config request must not leave the user on Connecting.
  ctx.cfg=null; configResolve=()=>{};
  const pending=ctx.beginCall(), countBeforeTimeout=sockets.length;
  const configTimer=[...timers.entries()].find(([,t])=>t.ms===12000);
  assert(configTimer, 'config timeout is armed'); timers.delete(configTimer[0]); configTimer[1].fn();
  await pending;
  assert(!ctx.S.inCall); assert.match(el('call1sub').textContent,/config/i);
  configResolve(response({key:'late-key',model:'late'})); await flush();
  assert.equal(sockets.length,countBeforeTimeout,'late config never starts an abandoned call');
  // The Android settings key comes only through the app bridge, not /config.
  configResolve=null; const originalFetch=ctx.fetch;
  ctx.fetch=(url,opts)=>url==='/config' ? Promise.resolve(response({key:'',model:'gemini-test'})) : originalFetch(url,opts);
  ctx.termant.googleCallKey=()=> 'settings-key'; ctx.EMBED=true;
  await ctx.beginCall(); ws=sockets.at(-1); assert(ws.url.includes('settings-key'));
  ctx.endCall(); ctx.fetch=originalFetch;
  // Custom profiles are native-provided data, not HTML, and drive the call setup.
  const customId = 'custom_' + 'a'.repeat(32), options = [];
  const customCtx = Object.assign({}, ctx, {
    location:{href:'http://127.0.0.1:8765/?idle=1&embed=1&persona='+customId,replace(){}},
    termant:{busy(){}, customCallPersonas(){return JSON.stringify([
      {id:customId,name:'<Agent>',style:'Speak briefly'}, {id:'ultron',name:'override'}]);}},
    document:{getElementById(id){return id==='callPersona' ? {appendChild(x){options.push(x);}} : el(id);},
      createElement(){return {};},querySelectorAll(){return [];},addEventListener(){}}
  });
  customCtx.window=customCtx;
  vm.createContext(customCtx); vm.runInContext(script,customCtx);
  assert.equal(options.length,1); assert.equal(options[0].textContent,'<Agent>');
  assert.equal(customCtx.callProfile.name,'<Agent>');
  assert.match(customCtx.configuredPersona({instruction:'safety'},customCtx.callProfile).instruction,/Speak briefly/);
  assert.equal(customCtx.callProfiles.ultron.name,'Ultron', 'built-in cannot be overwritten');
  console.log('Gemini Live protocol and lifecycle checks passed');
})().catch(e=>{console.error(e);process.exit(1);});
