import fs from 'node:fs';
import vm from 'node:vm';
import { webcrypto } from 'node:crypto';
import { Blob } from 'node:buffer';
import { TextEncoder, TextDecoder } from 'node:util';

function extractEchoScript() {
  const kotlin = fs.readFileSync('app/src/main/java/com/gaurishankar/pantheon/EchoEngine.kt', 'utf8');
  const match = kotlin.match(/private val ECHO_SCRIPT = """([\s\S]*?)"""\.trimIndent\(\)/);
  if (!match) throw new Error('embedded Echo script not found');
  const lines = match[1].replace(/^\n/, '').split('\n');
  const indents = lines.filter(line => line.trim()).map(line => line.match(/^\s*/)[0].length);
  const indent = Math.min(...indents);
  return lines.map(line => line.slice(indent)).join('\n');
}

const events = [];
class FakeWebSocket {
  static CONNECTING=0; static OPEN=1; static CLOSING=2; static CLOSED=3;
  constructor(url){ this.url=String(url); this.listeners=new Map(); this.sent=[]; }
  addEventListener(type, callback){ const list=this.listeners.get(type)||[]; list.push(callback); this.listeners.set(type,list); }
  send(data){ this.sent.push(data); }
  emitMessage(data){ for(const callback of this.listeners.get('message')||[]) callback({data}); }
}
class FakeMutationObserver { constructor(callback){ this.callback=callback; } observe(){} disconnect(){} }
const documentElement={nodeType:1,textContent:''};
const context={
  window:null,globalThis:null,location:{href:'https://echo.fixture/game'},
  navigator:{userAgent:'fixture',platform:'fixture',hardwareConcurrency:8},
  screen:{width:1080,height:1920,colorDepth:24},Intl,Date,Math,JSON,String,Object,Array,Set,RegExp,Promise,
  ArrayBuffer,Uint8Array,DataView,TextEncoder,TextDecoder,Blob,crypto:webcrypto,
  WebSocket:FakeWebSocket,MutationObserver:FakeMutationObserver,Node:{TEXT_NODE:3},
  document:{documentElement,body:documentElement},
  HydraBridge:{postMessage(raw){events.push(JSON.parse(raw));}},
  setTimeout,clearTimeout,console:{log(){},warn(){},error(){},info(){}}
};
context.window=context; context.globalThis=context;
vm.createContext(context);
vm.runInContext(extractEchoScript(),context,{filename:'echo-script.js'});

const socket=new context.WebSocket('wss://echo.fixture/api/v2/spin');
socket.send(JSON.stringify({roundId:'echo-client',betAmount:1,winAmount:0}));
socket.emitMessage(JSON.stringify({roundId:'echo-server',betAmount:1,winAmount:2}));
socket.emitMessage(JSON.stringify({roundId:'echo-secret',authorization:'Bearer do-not-retain',betAmount:1,winAmount:0}));
socket.emitMessage(Uint8Array.from([1,2,3,4]).buffer);
socket.emitMessage(JSON.stringify({roundId:'echo-long',padding:'x'.repeat(70000)}));
for(let index=0;index<70;index++) socket.emitMessage('heartbeat-'+index);
await new Promise(resolve=>setTimeout(resolve,1150));

const frames=events.filter(event=>event.type==='websocket_frame');
const normal=frames.find(event=>event.body?.includes('echo-server'));
const secret=frames.find(event=>event.body?.includes('echo-secret'));
const binary=frames.find(event=>event.payloadKind==='WEBSOCKET_BINARY');
const longFrame=frames.find(event=>event.body?.includes('echo-long'));
const loss=events.filter(event=>event.type==='capture_loss');
if(!normal||normal.body.length>256||normal.websocketHashComplete!==true||!/^[0-9a-f]{64}$/.test(normal.websocketPayloadHash)) throw new Error('normal Echo frame metadata invalid');
if(!secret||secret.sensitiveRedacted!==true||secret.websocketPayloadHash!==''||secret.body.includes('do-not-retain')) throw new Error('Echo sensitive frame not redacted');
if(!binary||binary.body!==undefined||binary.websocketPayloadLength!==4) throw new Error('Echo binary body retained or metadata missing');
if(!longFrame||longFrame.body.length>256||longFrame.websocketHashComplete!==false||longFrame.websocketHashedBytes!==0||longFrame.websocketPayloadHash!=='') throw new Error('Echo oversized frame hash was not withheld');
if(frames.length>64) throw new Error(`Echo rate limiter exceeded: ${frames.length}`);
if(loss.length!==1) throw new Error(`expected one bounded capture-loss notice, got ${loss.length}`);
if(new Set(events.map(event=>event.sourceEventId)).size!==events.length) throw new Error('Echo source event IDs are not unique');
console.log(`ECHO_WEBSOCKET PASS frames=${frames.length} loss=${loss.length} sensitive=${secret.sensitiveRedacted} longHashBytes=${longFrame.websocketHashedBytes}`);
