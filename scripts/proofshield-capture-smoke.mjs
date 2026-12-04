import fs from 'node:fs';
import vm from 'node:vm';
import { TextDecoder, TextEncoder } from 'node:util';
import { ReadableStream } from 'node:stream/web';
import { webcrypto } from 'node:crypto';
import { Blob } from 'node:buffer';

const events = [];
const listeners = new Map();
let vmWindow = null;
function addEventListener(type, callback) {
  const list = listeners.get(type) || [];
  list.push(callback);
  listeners.set(type, list);
}
function postMessage(payload) {
  events.push(payload);
  for (const callback of listeners.get('message') || []) callback({ source: vmWindow || context.window, data: payload });
}

class FakeCanvasContext {
  constructor(canvas){ this.canvas = canvas; }
  drawImage(source){ this.canvas.pixel = source.pixel.slice(); }
  getImageData(){ return { data: Uint8ClampedArray.from(this.canvas.pixel) }; }
  putImageData(image){ this.canvas.pixel = Array.from(image.data); }
}
class FakeCanvas {
  constructor(){ this.width=16; this.height=16; this.pixel=[10,20,30,255]; }
  getContext(){ return new FakeCanvasContext(this); }
  toDataURL(){ return `data:${this.pixel.join('.')}`; }
  toBlob(cb){ cb(new Blob([Uint8Array.from(this.pixel)])); }
}
class FakeWebGL { getParameter(value){ return `original-${value}`; } }
class FakeAudio {}
Object.defineProperty(FakeAudio.prototype, 'baseLatency', { configurable: true, enumerable: true, get(){ return 0.01; } });
class FakeXhr {
  constructor(){ this.listeners = new Map(); this.responseType=''; this.responseText=''; this.responseURL=''; }
  open(_method, url){ this.responseURL=String(url); }
  addEventListener(type, callback){ const list=this.listeners.get(type)||[]; list.push(callback); this.listeners.set(type,list); }
  send(){ for (const callback of this.listeners.get('loadend') || []) callback(); }
}
class FakeWebSocket {
  static CONNECTING=0; static OPEN=1; static CLOSING=2; static CLOSED=3;
  constructor(url){ this.url=String(url); this.listeners=new Map(); this.sent=[]; }
  addEventListener(type, callback){ const list=this.listeners.get(type)||[]; list.push(callback); this.listeners.set(type,list); }
  send(data){ this.sent.push(data); }
  emitMessage(data){ for (const callback of this.listeners.get('message') || []) callback({ data }); }
}

const longBody = JSON.stringify({
  roundId: 'fetch-round-long',
  rulesVersion: 'rules-2026.07',
  betAmount: 4,
  winAmount: 2,
  padding: 'x'.repeat(20000)
});
const response = {
  url: 'https://fixture.test/api/spin',
  clone(){
    const bytes = new TextEncoder().encode(longBody);
    return { body: new ReadableStream({ start(controller){ controller.enqueue(bytes); controller.close(); } }) };
  }
};

const navigatorPrototype = {};
for (const [name, value] of [['hardwareConcurrency', 8], ['platform', 'fixture'], ['deviceMemory', 8]]) {
  Object.defineProperty(navigatorPrototype, name, { configurable: true, enumerable: true, get(){ return value; } });
}
const navigator = Object.create(navigatorPrototype);
const context = {
  TextDecoder, TextEncoder, ReadableStream, URLSearchParams, Uint8ClampedArray, Uint8Array,
  ArrayBuffer, DataView, Blob, Promise, Date, Math, JSON, Number, String, Object, Array, Set,
  RegExp, Error, TypeError, parseInt, parseFloat, isNaN, crypto: webcrypto,
  location: { href: 'https://fixture.test/game?ssoKey=fixture' }, navigator,
  screen: { width: 1080, height: 1920 },
  document: { createElement(name){ if(name === 'canvas') return new FakeCanvas(); return {}; } },
  addEventListener, postMessage, HTMLCanvasElement: FakeCanvas,
  WebGLRenderingContext: FakeWebGL, WebGL2RenderingContext: FakeWebGL,
  AudioContext: FakeAudio, Intl, XMLHttpRequest: FakeXhr, WebSocket: FakeWebSocket,
  fetch: async () => response,
  setTimeout, clearTimeout,
  console: { log(){}, warn(){}, error(){}, info(){} }
};
context.window=context; context.globalThis=context; context.top=context;
vm.createContext(context);
vmWindow=vm.runInContext('window', context);
const source=fs.readFileSync('app/src/main/assets/extensions/gaurishankar-shield/probe.js','utf8');
vm.runInContext(source, context, { filename:'probe.js' });

await context.fetch('https://fixture.test/api/spin', { method:'POST', body:JSON.stringify({roundId:'request-round',rulesVersion:'rules-request'}) });
const ws = new context.WebSocket('wss://fixture.test/api/spin');
ws.send(JSON.stringify({roundId:'ws-client-round',rulesVersion:'ws-rules',betAmount:2,winAmount:0}));
ws.emitMessage(JSON.stringify({roundId:'ws-server-round',rulesVersion:'ws-rules',betAmount:2,winAmount:4}));
ws.emitMessage(Uint8Array.from([1,2,3,4,5]).buffer);
ws.emitMessage(JSON.stringify({roundId:'ws-secret',access_token:'do-not-retain',betAmount:3,winAmount:1}));
ws.emitMessage(JSON.stringify({roundId:'ws-long',betAmount:1,winAmount:0,padding:'z'.repeat(70000)}));
await new Promise(resolve => setTimeout(resolve, 80));

const responseEvent=events.find(e=>e.type==='http_response' && e.url.includes('/api/spin'));
if(!responseEvent) throw new Error('recognized JSON response missing');
if(responseEvent.body.length !== 16384) throw new Error(`recognized body bound mismatch ${responseEvent.body.length}`);
if(responseEvent.captureLimited !== true) throw new Error('recognized long body not marked limited');
if(responseEvent.roundId !== 'fetch-round-long') throw new Error('response roundId missing');
if(responseEvent.rulesVersion !== 'rules-2026.07') throw new Error('response rulesVersion missing');

const frames=events.filter(e=>e.type==='websocket_frame');
if(frames.length !== 5) throw new Error(`expected 5 websocket frames, got ${frames.length}`);
const client=frames.find(e=>e.websocketDirection==='CLIENT_TO_SERVER');
const serverText=frames.find(e=>e.websocketDirection==='SERVER_TO_CLIENT' && e.payloadKind==='WEBSOCKET_TEXT' && e.roundId==='ws-server-round');
const serverBinary=frames.find(e=>e.websocketDirection==='SERVER_TO_CLIENT' && e.payloadKind==='WEBSOCKET_BINARY');
const secret=frames.find(e=>e.roundId==='ws-secret');
const longFrame=frames.find(e=>e.roundId==='ws-long');
if(!client || client.roundId!=='ws-client-round' || client.rulesVersion!=='ws-rules') throw new Error('client websocket metadata missing');
if(!serverText || serverText.roundId!=='ws-server-round') throw new Error('server websocket metadata missing');
if(!serverBinary || serverBinary.websocketPayloadLength!==5 || serverBinary.websocketOpcode!==2 || serverBinary.body!==undefined) throw new Error('binary websocket metadata missing');
if(!secret || secret.sensitiveRedacted!==true || secret.websocketPayloadHash!=='' || secret.body.includes('do-not-retain')) throw new Error('sensitive websocket frame was not redacted');
if(!longFrame || longFrame.body.length>256 || longFrame.websocketHashComplete!==false || longFrame.websocketHashedBytes!==0 || longFrame.websocketPayloadHash!=='' || longFrame.captureLimited!==true) throw new Error('long websocket frame hash was not withheld');
for(const frame of frames.filter(e=>!e.sensitiveRedacted && e!==longFrame)){ if(!/^[0-9a-f]{64}$/.test(frame.websocketPayloadHash)) throw new Error('bounded websocket SHA-256 missing'); }
if(events.some(e=>!e.sourceEventId)) throw new Error('event without stable sourceEventId');

console.log(`PROOFSHIELD_CAPTURE PASS events=${events.length} ws=${frames.length} body=${responseEvent.body.length} rules=${responseEvent.rulesVersion}`);
