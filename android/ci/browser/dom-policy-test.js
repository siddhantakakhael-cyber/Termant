'use strict';
// Host-side policy unit tests using small fake nodes; real WebView tests are still required.
const assert = require('node:assert/strict');
const policy = require('../../assets/browser/dom-policy.js');
function el(tag, attrs = {}, text = '', shown = true) {
  return {tagName:tag.toUpperCase(), textContent:text, hidden:false, disabled:false, labels:[],
    getAttribute:k => { if (k.toLowerCase() === 'value') throw Error('value attribute must never be read'); return attrs[k] || ''; },
    getClientRects:() => shown ? [{}] : [],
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
  el('input', {autocomplete:'section-ship cc-number'}, '', false), el('input', {autocomplete:'current-password'}, '', false),
  el('input', {autocomplete:'new-password'}), el('input', {placeholder:'OTP'}), el('div', {class:'g-recaptcha'}), el('button', {}, 'Sign in'),
  el('iframe'), Object.assign(el('div'), {shadowRoot:{}})]) {
  r = policy.snapshot(doc([nodes[0], secretNode]), style);
  assert.equal(r.status, 'NEEDS_USER'); assert.deepEqual(r.elements, []);
  assert(!JSON.stringify(r).includes('password'));
}
const otpWithLabel = el('input', {type:'text'});
otpWithLabel.labels = [{textContent:'One-time code'}];
assert.equal(policy.snapshot(doc([otpWithLabel]), style).status, 'NEEDS_USER');
for (const label of ['Submit', 'Publish', 'Post', 'Pay', 'Buy', 'Send', 'Delete', 'Confirm', 'भेजें', 'भुगतान', 'खरीदें', 'पुष्टि', 'bhejo'])
  assert(policy.sensitiveButton(label), `sensitive action not detected: ${label}`);
let redacted = policy.snapshot(doc([el('button', {}, 'Bearer abcdefghijklmnopqrstuvwxyz')]), style);
assert(!JSON.stringify(redacted).includes('abcdefghijklmnopqrstuvwxyz'));
assert.equal(policy.redactUrl('https://example.com/path?token=secret&x=private#code=123'), 'https://example.com/');
assert.equal(policy.redactUrl('https://example.com/path/secret?unknown=secret'), 'https://example.com/');
assert.equal(policy.redactUrl('https://user:password@example.com/'), '');
assert.equal(policy.redactUrl('http://example.com/'), '');
assert.equal(policy.redactUrl('https://abcdefghijklmnopqrstuvwxyz.example/'), '');
assert.equal(policy.redactUrl('not a URL'), '');
const strangeType = policy.snapshot(doc([el('input', {type:'ordinaryshortsecret'})]), style);
assert(!JSON.stringify(strangeType).includes('ordinaryshortsecret'));
const jwt = policy.snapshot(doc([el('button', {}, 'Sign eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.xxxxxxxxxxxxxxxxxxx')]), style);
assert(!JSON.stringify(jwt).includes('eyJhbGci'));
let clicks = 0;
const next = el('button', {}, 'Next'); next.click = () => { clicks++; };
let actionable = policy.snapshot(doc([next]), style);
assert.equal(policy.perform(doc([next]), style, JSON.stringify(actionable), 'click', 1, ''), 'OK');
assert.equal(clicks, 1);
next.textContent = 'Changed';
assert.equal(policy.perform(doc([next]), style, JSON.stringify(actionable), 'click', 1, ''), 'STALE');
assert.equal(clicks, 1);
assert(policy.approvalRequired('Next')); // arbitrary page script can submit on a harmless-looking click
assert(!policy.sensitiveButton('Next'));
assert.equal(policy.snapshot({querySelectorAll(){ throw Error('failure'); }}, style).status, 'NEEDS_USER');
console.log('browser DOM policy tests: PASS (fake DOM; WebView also requires integration tests)');
