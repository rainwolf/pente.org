const fs = require('fs');
const vm = require('vm');
const path = require('path');
const assert = require('assert');

const src = fs.readFileSync(path.join(__dirname, 'tbNotes.js'), 'utf8');
let n = 0;
function eq(a, b, msg) { assert.deepStrictEqual(a, b, msg); n++; }

function makeEl() {
  const el = { value: '', textContent: '', readOnly: false, href: '', style: { display: '' } };
  Object.defineProperty(el, 'innerHTML', {
    set() { throw new Error('innerHTML used'); },
    get() { return ''; }
  });
  return el;
}

function makeEnv(responses) {
  const els = {};
  ['tbNotesPanel', 'tbNotesStatus', 'tbNotesText', 'tbNotesServer', 'tbNotesSave', 'tbNotesLink']
    .forEach(id => { els[id] = makeEl(); });
  const calls = [];
  const queue = responses.slice();
  const ctx = {
    document: { getElementById: id => els[id] },
    fetch: (url, opts) => {
      calls.push({ url, opts });
      const r = queue.shift();
      return Promise.resolve({ status: r[0], text: () => Promise.resolve(r[1]) });
    },
    encodeURIComponent, String, JSON, Number, isNaN
  };
  vm.createContext(ctx);
  vm.runInContext(src, ctx);
  return { ctx, els, calls };
}
const tick = async () => { await new Promise(r => setImmediate(r)); await new Promise(r => setImmediate(r)); };

(async () => {
  const p = makeEnv([]).ctx;
  let r = p.tbNoteParse(200, '{"note":"x","canEdit":true,"updated":5}');
  eq(r.kind, 'note'); eq(r.updated, 5);
  r = p.tbNoteParse(200, '{"note":"","canEdit":false,"updated":null}');
  eq(r.kind, 'note'); eq(r.updated, null);
  r = p.tbNoteParse(200, '<html>login</html>');
  eq(r.kind, 'error'); eq(r.error, null);
  eq(p.tbNoteParse(200, '{"note":"x"}').kind, 'error');
  eq(p.tbNoteParse(409, '{"error":"conflict","note":"s","canEdit":true,"updated":9}').kind, 'conflict');
  r = p.tbNoteParse(403, '{"error":"subscribers_only"}');
  eq(r.kind, 'error'); eq(r.error, 'subscribers_only');
  eq(p.tbNoteMode({ canEdit: true, note: '' }), 'edit');
  eq(p.tbNoteMode({ canEdit: false, note: 'x' }), 'readonly');
  eq(p.tbNoteMode({ canEdit: false, note: '' }), 'locked');
  eq(p.tbNoteSaveBody(7, 'a b&c\u{1F600}', null), 'gid=7&note=a%20b%26c%F0%9F%98%80&updated=');
  eq(p.tbNoteSaveBody(7, 'a', 12).endsWith('&updated=12'), true);

  // glue-load-edit
  let e = makeEnv([[200, '{"note":"<b>hi</b>","canEdit":true,"updated":5}']]);
  e.ctx.tbNotesInit(7);
  e.ctx.tbNotesToggle();
  await tick();
  eq(e.els.tbNotesText.value, '<b>hi</b>');
  eq(e.els.tbNotesText.readOnly, false);
  eq(e.calls[0].url, '/gameServer/tb/note?gid=7');
  eq(e.calls[0].opts.credentials, 'same-origin');

  // glue-html
  e = makeEnv([[200, '<html>']]);
  e.ctx.tbNotesInit(7);
  e.ctx.tbNotesToggle();
  await tick();
  eq(e.els.tbNotesStatus.textContent, "Couldn't load notes. Please try again.");

  // glue-conflict
  e = makeEnv([
    [200, '{"note":"old","canEdit":true,"updated":5}'],
    [409, '{"error":"conflict","note":"theirs","canEdit":true,"updated":9}'],
    [200, '{"note":"mine","canEdit":true,"updated":10}']
  ]);
  e.ctx.tbNotesInit(7);
  e.ctx.tbNotesToggle();
  await tick();
  e.els.tbNotesText.value = 'mine';
  e.ctx.tbNotesSave();
  await tick();
  eq(e.els.tbNotesText.value, 'mine');
  eq(e.els.tbNotesServer.textContent, 'theirs');
  eq(e.els.tbNotesStatus.textContent, 'This note was changed on another device');
  eq(e.calls[1].opts.method, 'POST');
  e.ctx.tbNotesSave();
  await tick();
  eq(e.calls[2].opts.body.endsWith('&updated=9'), true);
  eq(e.els.tbNotesStatus.textContent, 'Saved');
  eq(e.els.tbNotesServer.style.display, 'none');

  // glue-too-long
  e = makeEnv([[200, '{"note":"","canEdit":true,"updated":null}']]);
  e.ctx.tbNotesInit(7);
  e.ctx.tbNotesToggle();
  await tick();
  e.els.tbNotesText.value = 'x'.repeat(2001);
  e.ctx.tbNotesSave();
  await tick();
  eq(e.calls.length, 1);
  eq(e.els.tbNotesStatus.textContent, 'Notes can be at most 2000 characters.');

  // readonly and locked modes
  e = makeEnv([[200, '{"note":"kept","canEdit":false,"updated":3}']]);
  e.ctx.tbNotesInit(7);
  e.ctx.tbNotesToggle();
  await tick();
  eq(e.els.tbNotesText.readOnly, true);
  eq(e.els.tbNotesSave.style.display, 'none');
  eq(e.els.tbNotesLink.textContent, 'Renew to edit');
  e = makeEnv([[200, '{"note":"","canEdit":false,"updated":null}']]);
  e.ctx.tbNotesInit(7);
  e.ctx.tbNotesToggle();
  await tick();
  eq(e.els.tbNotesText.style.display, 'none');
  eq(e.els.tbNotesStatus.textContent, 'Private notes are for subscribers.');
  eq(e.els.tbNotesLink.textContent, 'Subscribe');

  // 403 on save keeps text
  e = makeEnv([[200, '{"note":"a","canEdit":true,"updated":1}'], [403, '{"error":"subscribers_only"}']]);
  e.ctx.tbNotesInit(7);
  e.ctx.tbNotesToggle();
  await tick();
  e.els.tbNotesText.value = 'typed';
  e.ctx.tbNotesSave();
  await tick();
  eq(e.els.tbNotesText.value, 'typed');
  eq(e.els.tbNotesText.readOnly, true);

  console.log('OK: tbNotes ' + n + ' assertions');
})().catch(err => { console.error(err); process.exit(1); });
