import fs from 'node:fs';
import vm from 'node:vm';
import { TextDecoder, TextEncoder } from 'node:util';
import { ReadableStream } from 'node:stream/web';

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
  toBlob(cb){ cb({ fingerprint: this.pixel.join('.') }); }
}
class FakeWebGL { getParameter(value){ return `original-${value}`; } }
class FakeAudio {}
Object.defineProperty(FakeAudio.prototype, 'baseLatency', { configurable: true, enumerable: true, get(){ return 0.01; } });
class FakeXhr {
  constructor(){ this.listeners = new Map(); this.responseType=''; this.responseText='{"betAmount":2,"winAmount":1,"roundId":"xhr-round"}'; this.responseURL='https://fixture.test/fg5/req'; }
  open(_method, url){ this.responseURL=String(url); }
  addEventListener(type, callback){ const list=this.listeners.get(type)||[]; list.push(callback); this.listeners.set(type,list); }
  send(){ for (const callback of this.listeners.get('loadend') || []) callback(); }
}

const responseText = JSON.stringify({ wrapper: { betAmount: 4, winAmount: 2, roundId: 'fetch-round' } });
const response = {
  url: 'https://fixture.test/fg5/req',
  marker: 'original-response',
  clone(){
    const bytes = new TextEncoder().encode(responseText);
    return { body: new ReadableStream({ start(controller){ controller.enqueue(bytes); controller.close(); } }) };
  }
};

const navigatorPrototype = {};
for (const [name, value] of [['hardwareConcurrency', 8], ['platform', 'fixture'], ['deviceMemory', 8]]) {
  Object.defineProperty(navigatorPrototype, name, { configurable: true, enumerable: true, get(){ return value; } });
}
const navigator = Object.create(navigatorPrototype);
const context = {
  TextDecoder, TextEncoder, ReadableStream, URLSearchParams, Uint8ClampedArray, Promise, Date, Math, JSON, Number, String, Object,
  Array, Set, RegExp, Error, TypeError, parseInt, parseFloat, isNaN,
  location: { href: 'https://fixture.test/game?ssoKey=fixture' },
  navigator,
  screen: { width: 1080, height: 1920 },
  document: { createElement(name){ if(name === 'canvas') return new FakeCanvas(); return {}; } },
  addEventListener,
  postMessage,
  HTMLCanvasElement: FakeCanvas,
  WebGLRenderingContext: FakeWebGL,
  WebGL2RenderingContext: FakeWebGL,
  AudioContext: FakeAudio,
  Intl,
  XMLHttpRequest: FakeXhr,
  fetch: async () => response,
  setTimeout, clearTimeout,
  console: { log(){}, warn(){}, error(){}, info(){} }
};
context.window = context;
context.globalThis = context;
context.top = context;
vm.createContext(context);
vmWindow = vm.runInContext('window', context);
const source = fs.readFileSync('app/src/main/assets/extensions/gaurishankar-shield/probe.js', 'utf8');
vm.runInContext(source, context, { filename: 'probe.js' });

if (!events.some(event => event.type === 'probe_ready')) throw new Error('probe_ready missing');
if (context.navigator.hardwareConcurrency !== 4) throw new Error('Shiva hardwareConcurrency override missing');
if (new context.WebGLRenderingContext().getParameter(37445) !== 'Google SwiftShader') throw new Error('Shiva WebGL renderer missing');

const canvas = new context.HTMLCanvasElement();
const originalPixel = canvas.pixel.join('.');
vm.runInContext("window.postMessage({ source: 'gaurishankar-fourcore-probe', type: 'persona_update', persona: { canvasNoiseSeed: 12345 } }, '*')", context);
const sameJourneyA = canvas.toDataURL();
const sameJourneyB = canvas.toDataURL();
if (sameJourneyA !== sameJourneyB) throw new Error('Canvas noise changed within one journey');
if (canvas.pixel.join('.') !== originalPixel) throw new Error('Visible canvas was modified');
vm.runInContext("window.postMessage({ source: 'gaurishankar-fourcore-probe', type: 'persona_update', persona: { canvasNoiseSeed: 98765 } }, '*')", context);
const nextJourney = canvas.toDataURL();
if (nextJourney === sameJourneyA) throw new Error('Canvas noise did not change across journeys');

const returned = await context.fetch('https://fixture.test/fg5/req', { method: 'POST', body: '{"roundId":"request-round"}' });
if (returned !== response || returned.marker !== 'original-response') throw new Error('fetch response was replaced');
await new Promise(resolve => setTimeout(resolve, 10));
const xhr = new context.XMLHttpRequest();
xhr.open('POST', 'https://fixture.test/fg5/req');
xhr.send('{"roundId":"xhr-request"}');

for (const required of ['http_request', 'http_response', 'spin_observation', 'fingerprint_read']) {
  if (!events.some(event => event.type === required)) throw new Error(`${required} missing`);
}
if (events.some(event => event.action === 'cancel' || event.cancel === true)) throw new Error('forbidden cancellation event');
const bodyEvent = events.find(event => event.type === 'http_response' && event.body);
if (!bodyEvent || bodyEvent.body.length > 4096) throw new Error('response prefix is not bounded');
console.log(`FOURCORE_PROBE PASS events=${events.length} canvasStable=true canvasRotates=true`);
