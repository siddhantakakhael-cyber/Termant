/*
 * Compact DOM inspection for the in-chat browser. This is a best-effort
 * single-user policy, not a hostile-page isolation boundary.
 * This file deliberately never reads an input's value or a link's destination.
 */
(function (root) {
  'use strict';
  var secret = /password|passcode|passphrase|one[ -]?time|\botp\b|\bpin\b|verification[ -]?code|security[ -]?code|auth(?:entication)?[ -]?token|access[ -]?token|api[ -]?key|पासवर्ड|पासकोड|ओटीपी|सत्यापन\s*कोड/i;
  var captcha = /captcha|recaptcha|hcaptcha|turnstile|human verification|verify you are human|रोबोट नहीं/i;
  var login = /log[ -]?in|sign[ -]?in|लॉग[ -]?इन|साइन[ -]?इन/i;
  var finalAction = /(?:\b(?:submit|post|publish|pay|buy|send|delete|confirm|checkout|purchase|approve|place order|bhejo|bhej|khareed|kharid|bhugtan|hataye|hatao|mitao|jama|pushti)\b|भेजें|भेजो|भेजना|जमा|प्रकाशित|पोस्ट|भुगतान|खरीदें|खरीदो|हटाएं|हटाएँ|मिटाएं|हटाओ|पुष्टि|सहमति)/i;
  var token = /(?:bearer\s+\S+|\b(?:sk|pk|ghp|github_pat)_[a-z0-9_-]{8,}|\b[a-z0-9_-]{20,}\b|\b[a-z0-9_-]{8,}\.[a-z0-9_-]{8,}\.[a-z0-9_-]{8,}\b)/i;
  var secretAutocomplete = /(?:^|\s)(?:current-password|new-password|one-time-code|cc-[a-z-]+)(?:\s|$)/i;
  function containsSecret(s) { return secret.test(String(s || '')) || token.test(String(s || '')); }
  function clean(s) {
    s = String(s || '').replace(/[\u0000-\u001f\u007f|]/g, ' ').replace(/\s+/g, ' ').trim();
    // Keep Unicode code points intact, and never emit a suspicious label.
    return containsSecret(s) ? '' : Array.from(s).slice(0, 80).join('');
  }
  // The query and fragment are dropped entirely: unknown parameter names can
  // carry secrets too. Paths are dropped because tokens can also occur there.
  // Even hostnames may embed tokens, so redact suspicious host labels.
  function redactUrl(value) {
    try {
      var u = new URL(String(value || ''));
      if (u.protocol !== 'https:' || u.username || u.password) return '';
      var host = u.hostname.toLowerCase();
      if (!host || containsSecret(host) || host.split('.').some(function (part) { return part.length >= 20; })) return '';
      return u.origin + '/';
    } catch (_) { return ''; }
  }
  function attr(el, name) { return el.getAttribute(name) || ''; }
  function visible(el, style) {
    if (el.hidden || attr(el, 'aria-hidden').toLowerCase() === 'true') return false;
    var css = style(el), rects = el.getClientRects();
    return !!(rects && rects.length && css && css.display !== 'none' && css.visibility !== 'hidden'
      && css.visibility !== 'collapse' && Number(css.opacity) !== 0);
  }
  function hint(el) {
    return [attr(el, 'type'), attr(el, 'name'), attr(el, 'id'), attr(el, 'placeholder'),
      attr(el, 'aria-label'), attr(el, 'autocomplete'), attr(el, 'title')].join(' ');
  }
  function label(el) {
    var tag = String(el.tagName || '').toLowerCase(), s = attr(el, 'aria-label');
    if (!s && el.labels && el.labels.length) s = el.labels[0].textContent || '';
    if (!s) s = attr(el, 'placeholder') || attr(el, 'title');
    if (!s && (tag === 'a' || tag === 'button')) s = el.textContent || '';
    return clean(s);
  }
  function sensitiveButton(s) { return finalAction.test(String(s || '').toLowerCase()); }
  function snapshot(doc, style, targets) {
    // Any failure or unsupported embedded document is a handoff, not an empty safe page.
    try {
      var all = doc.querySelectorAll('*');
      if (all.length > 5000) return {status:'NEEDS_USER', elements:[]};
      for (var i = 0; i < all.length; i++) {
        var node = all[i], tag = String(node.tagName || '').toLowerCase();
        if (node.shadowRoot || tag === 'iframe' || tag === 'frame') return {status:'NEEDS_USER', elements:[]};
        // Credential fields may be revealed after the next interaction.
        if (tag === 'input' && (attr(node, 'type').toLowerCase() === 'password'
            || secretAutocomplete.test(attr(node, 'autocomplete')))) return {status:'NEEDS_USER', elements:[]};
        if (!visible(node, style)) continue;
        var h = hint(node), type = attr(node, 'type').toLowerCase();
        var meta = h + ' ' + attr(node, 'class') + ' ' + attr(node, 'role');
        if ((tag === 'input' && type === 'password') || secret.test(h) || captcha.test(meta))
          return {status:'NEEDS_USER', elements:[]};
        if ((tag === 'a' || tag === 'button') && login.test(node.textContent || attr(node, 'aria-label')))
          return {status:'NEEDS_USER', elements:[]};
      }
      var controls = doc.querySelectorAll('a,button,input,textarea,select'), out = [];
      for (var j = 0; j < controls.length; j++) {
        var el = controls[j], name = String(el.tagName || '').toLowerCase();
        var kind = attr(el, 'type').toLowerCase() || (name === 'input' ? 'text' : '');
        if (!visible(el, style) || el.disabled || kind === 'hidden' || kind === 'password') continue;
        // An attacker can put arbitrary text in the type attribute. Never emit it.
        if (name === 'input' && !/^(?:text|email|search|tel|url|number|checkbox|radio|submit|button|reset|image|date|time|range|color|file)$/.test(kind)) kind = 'text';
        // A visible <label> can carry the only OTP/password hint.
        var associatedLabel = el.labels && el.labels.length ? el.labels[0].textContent || '' : '';
        if (containsSecret(hint(el)) || secret.test(associatedLabel)) return {status:'NEEDS_USER', elements:[]};
        var safeLabel = label(el);
        if (!safeLabel && (name === 'a' || name === 'button')) continue;
        if (targets) targets.push(el);
        out.push({id:out.length + 1, tag:name, type:name === 'input' ? kind : '', label:safeLabel,
          sensitive:sensitiveButton(safeLabel) || kind === 'submit' || kind === 'image'});
        if (out.length >= 100) break;
      }
      return {status:'READY', elements:out};
    } catch (_) { return {status:'NEEDS_USER', elements:[]}; }
  }
  function perform(doc, style, expected, kind, id, text) {
    try {
      var targets = [], current = snapshot(doc, style, targets);
      if (current.status !== 'READY' || JSON.stringify(current) !== expected) return 'STALE';
      if (!Number.isInteger(id) || id < 1 || id > targets.length) return 'STALE';
      var target = targets[id - 1], entry = current.elements[id - 1];
      if (kind === 'click') { target.click(); return 'OK'; }
      if (kind === 'type') {
        if (!(entry.tag === 'textarea' || (entry.tag === 'input' && /^(?:text|email|search|tel|url|number)$/.test(entry.type)))) return 'REFUSED';
        if (typeof text !== 'string' || text.length > 500 || containsSecret(text)) return 'REFUSED';
        target.focus(); target.value = text;
        target.dispatchEvent(new Event('input', {bubbles:true}));
        target.dispatchEvent(new Event('change', {bubbles:true}));
        return 'OK';
      }
      return 'REFUSED';
    } catch (_) { return 'REFUSED'; }
  }
  var policy = {snapshot:snapshot, perform:perform, sensitiveButton:sensitiveButton, redactUrl:redactUrl, clean:clean,
    // An unknown click may submit via JS even if its label looks harmless.
    approvalRequired:function () { return true; }};
  if (typeof module !== 'undefined' && module.exports) module.exports = policy;
  else root.TermantExperimentalDomPolicy = policy;
})(typeof globalThis !== 'undefined' ? globalThis : this);
