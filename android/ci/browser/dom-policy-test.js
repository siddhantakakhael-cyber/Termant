'use strict';
// Host-side policy unit tests using small fake nodes; real WebView tests are still required.
const assert = require('node:assert/strict');
const policy = require('../../assets/browser/dom-policy.js');
function el(tag, attrs = {}, text = '', shown = true) {
  return {tagName:tag.toUpperCase(), textContent:text, hidden:false, disabled:false, labels:[],
    getAttribute:k => attrs[k] || '', getClientRects:() => shown ? [{}] : [],
    get value() { throw Error('input value must never be read'); }};
}
function doc(nodes) { return {querySelectorAll:s => s === '*' ? nodes : nodes.filter(n => /^(A|BUTTON|INPUT|TEXTAREA|SELECT)$/.test(n.tagName))}; }
function style(e) { return {display:'block', visibility:'visible', opacity:'1'}; }
let nodes = [el('input', {type:'text', placeholder:'Name'}), el('input', {type:'email', 'aria-label':'Email'}),
  el('button', {}, 'Next'), el('input', {type:'hidden', name:'csrf_token'}), el('button', {}, 'Invisible', false)];
let r = policy.snapshot(doc(nodes), style);
assert.equal(r.status, 'READY');
assert.deepEqual(r.elements.map(e => [e.id, e.tag, e.type, e.label]), [
  [1,'input','text','Name'], [2,'input','email','Email'], [3,'button','','Next']]);
for (const secretNode of [el('input', {type:'password'}), el('input', {type:'password'}, '', false), el('input', {autocomplete:'one-time-code'}),
  el('input', {placeholder:'OTP'}), el('div', {class:'g-recaptcha'}), el('button', {}, 'Sign in'),
  el('iframe'), Object.assign(el('div'), {shadowRoot:{}})]) {
  r = policy.snapshot(doc([nodes[0], secretNode]), style);
  assert.equal(r.status, 'NEEDS_USER'); assert.deepEqual(r.elements, []);
  assert(!JSON.stringify(r).includes('password'));
}
for (const label of ['Submit', 'Publish', 'Post', 'Pay', 'Buy', 'Send', 'Delete', 'Confirm', 'भेजें', 'भुगतान', 'खरीदें', 'पुष्टि', 'bhejo'])
  assert(policy.sensitiveButton(label), `sensitive action not detected: ${label}`);
let redacted = policy.snapshot(doc([el('button', {}, 'Bearer abcdefghijklmnopqrstuvwxyz')]), style);
assert(!JSON.stringify(redacted).includes('abcdefghijklmnopqrstuvwxyz'));
assert(policy.approvalRequired('Next')); // arbitrary page script can submit on a harmless-looking click
assert(!policy.sensitiveButton('Next'));
assert.equal(policy.snapshot({querySelectorAll(){ throw Error('failure'); }}, style).status, 'NEEDS_USER');
console.log('browser DOM policy tests: PASS (fake DOM, experimental policy not enabled)');
