// The fast path: a plain question goes straight to the model, streaming,
// without the agent's server or tools. Anything that needs hands (a file,
// a command, a build, a picture) is not fast-eligible, and any stumble on
// the fast path falls back to the agent, which is the sure way.
const HOST = 'generativelanguage.googleapis.com';
const MODEL = 'gemini-2.5-flash';

/**
 * The smells of work: a message with any of these wants the agent's hands,
 * not a quick word. English and Hinglish; a false "work" smell is safe (the
 * agent answers too, just slower) — a missed one is not (a quick word
 * cannot do work), so the list errs wide.
 */
const WORK = new RegExp(
  '\\b(run|pc|exec(?:ute)?|bash|powershell|cmd|terminal|console|notepad|calc(?:ulator)?|excel|word|powerpoint|ppt|pdf|file|files|folder|screenshot|screen|picture|photo|image|drawing?|web(?: site|page| search)?|browser|tab|window|download|install|save|create|make|build|write|edit(?:ing)?|delete|remove|rename|move|copy|paste|open|close|launch|start|stop|kill|alarm|timer|rule|note|notes|diary|skill|skills|team|helper|helpers|search|find|show|list|read|check|status|weather|news|price|updated?|translate?)\\b' +
  '|\\.(txt|md|json|csv|png|jpe?g|gif|docx?|xlsx?|pptx?|pdf|html|js|py|ps1)\\b' +
  '|\\b(banane?|banao|banado|banai|banaiye|likhne?|likho|likha|padhne?|padho|padha|kholne?|kholo|khol|dikhane?|dikhao|hatao|chalne?|chalo|bhejne?|bhejo|sunao)\\b',
  'i');

/** May this message take the fast path? mode: 'auto' (default), 'on', 'off'. */
function eligible(text, files, mode) {
  if (mode === 'off') return false;
  const t = String(text || '').trim();
  if (!t || t.length > 200) return false;
  if (files && files.length) return false;
  // a direct command line is never a question, in any mode
  if (/^(run|pc)\b/i.test(t)) return false;
  if (mode !== 'on' && WORK.test(t)) return false;
  return true;
}

/**
 * Ask the model straight and stream its words.
 * options: { key, lang, userName, history: [{user, text}], onText(whole) }
 * Resolves true when the model answered; throws on the way out otherwise —
 * the caller falls back to the agent.
 */
async function answer(options) {
  const contents = (options.history || [])
    .filter((m) => String(m.text || '').trim())
    .slice(-12)
    .map((m) => ({ role: m.user ? 'user' : 'model', parts: [{ text: String(m.text) }] }));
  if (!contents.length || contents[contents.length - 1].role !== 'user') return false;
  const body = {
    contents,
    systemInstruction: {
      parts: [{
        text:
          'You are Termant, a helpful assistant on the user\'s computer. ' +
          'Answer in ' + (options.lang === 'hi' ? 'Hinglish — Hindi in Latin script with a few English words' : 'English') +
          ', in short plain words, no lists unless asked. ' +
          'You cannot run commands, open or change files here; when the user needs work done, say in one line that the full Termant can do it and to ask it as a task. ' +
          (options.userName ? 'The user\'s name is ' + options.userName + '. ' : ''),
      }],
    },
    generationConfig: { temperature: 0.4, maxOutputTokens: 1024 },
  };
  const target = options.host && options.port
    ? 'http://' + options.host + ':' + options.port + (options.quota ? '/quota-test' : '/stream')
    : 'https://' + HOST + '/v1beta/models/' + MODEL + ':streamGenerateContent?key=' + options.key;
  const res = await fetch(
    target,
    { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(body), signal: AbortSignal.timeout(60000) },
  );
  if (!res.ok) {
    let err = '';
    try { err = (await res.text()).slice(0, 200); } catch (e) { /* shape differs */ }
    throw new Error(res.status === 429 ? 'quota (429)' : res.status + ' ' + err);
  }
  let text = '';
  let leftover = '';
  for await (const chunk of res.body) {
    leftover += Buffer.from(chunk).toString('utf8'); // a chunk is bytes, not a string
    let nl;
    while ((nl = leftover.indexOf('\n')) >= 0) {
      const s = leftover.slice(0, nl).trim();
      leftover = leftover.slice(nl + 1);
      if (!s.startsWith('{')) continue;
      let o;
      try { o = JSON.parse(s); } catch (e) { continue; }
      const cand = (o.candidates || [])[0];
      const parts = cand && cand.content && cand.content.parts;
      if (!parts) continue;
      for (const p of parts) if (p.text) text += p.text;
    }
    if (text && options.onText) options.onText(text);
  }
  return text.trim().length > 0;
}

module.exports = { eligible, answer };
