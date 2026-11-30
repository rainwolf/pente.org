const fs = require('fs');
const vm = require('vm');
const path = require('path');
const assert = require('assert');

const src = fs.readFileSync(path.join(__dirname, 'tbNotes.js'), 'utf8');
let n = 0;
function eq(a, b, msg) { assert.deepStrictEqual(a, b, msg); n++; }

function makeEl() {
  const el = { listeners: {}, addEventListener(t, f) { this.listeners[t] = f; }, value: '', textContent: '', readOnly: false, href: '', style: { display: '' } };
  Object.defineProperty(el, 'innerHTML', {
    set() { throw new Error('innerHTML used'); },
    get() { return ''; }
  });
  return el;
}

function makeEnv(responses) {
  const els = {};
  ['tbNotesBox', 'tbNotesStatus', 'tbNotesText', 'tbNotesServer', 'tbNotesSub', 'tbNotesSubText', 'tbNotesLink']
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
    encodeURIComponent, String, JSON, Number, isNaN, Promise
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

  // pure decisions
  eq(p.tbNoteDirty(true, 'b', 'a'), true);
  eq(p.tbNoteDirty(true, 'a', 'a'), false);
  eq(p.tbNoteDirty(false, 'b', 'a'), false);
  eq(p.tbNoteSubmitAction(true, 'b', 'a', false), 'save');
  eq(p.tbNoteSubmitAction(true, 'a', 'a', false), 'proceed');
  eq(p.tbNoteSubmitAction(true, 'b', 'a', true), 'proceed');
  eq(p.tbNoteSubmitAction(false, 'b', 'a', false), 'proceed');

  const EDIT = [200, '{"note":"old","canEdit":true,"updated":5}'];
  async function loaded(resps) {
    const e = makeEnv([EDIT].concat(resps || []));
    e.ctx.tbNotesInit(7);
    await tick();
    return e;
  }

  // load: edit mode, text via .value, box shown, listeners wired, GET url
  let e = makeEnv([[200, '{"note":"<b>hi</b>","canEdit":true,"updated":5}']]);
  e.ctx.tbNotesInit(7);
  await tick();
  eq(e.els.tbNotesText.value, '<b>hi</b>');
  eq(e.els.tbNotesText.readOnly, false);
  eq(e.els.tbNotesBox.style.display, '');
  eq(e.els.tbNotesSub.style.display, 'none');
  eq(typeof e.els.tbNotesText.listeners.blur, 'function');
  eq(e.calls[0].url, '/gameServer/tb/note?gid=7');
  eq(e.calls[0].opts.credentials, 'same-origin');

  // GET failures hide the box: non-JSON, 404, network error
  e = makeEnv([[200, '<html>login</html>']]);
  e.ctx.tbNotesInit(7); await tick();
  eq(e.els.tbNotesBox.style.display, 'none');
  e = makeEnv([[404, 'Not found']]);
  e.ctx.tbNotesInit(7); await tick();
  eq(e.els.tbNotesBox.style.display, 'none');
  e = makeEnv([]);
  e.ctx.fetch = () => Promise.reject(new Error('net'));
  e.ctx.tbNotesInit(7); await tick();
  eq(e.els.tbNotesBox.style.display, 'none');

  // modes: readonly (lapsed) and locked (never subscribed)
  e = makeEnv([[200, '{"note":"kept","canEdit":false,"updated":3}']]);
  e.ctx.tbNotesInit(7); await tick();
  eq(e.els.tbNotesText.readOnly, true);
  eq(e.els.tbNotesText.value, 'kept');
  eq(e.els.tbNotesLink.textContent, 'Renew');
  eq(e.els.tbNotesSubText.textContent, 'Your subscription has ended. Renew to edit your notes.');
  eq(e.els.tbNotesSub.style.display, '');
  e = makeEnv([[200, '{"note":"","canEdit":false,"updated":null}']]);
  e.ctx.tbNotesInit(7); await tick();
  eq(e.els.tbNotesText.readOnly, true);
  eq(e.els.tbNotesBox.style.display, '');
  eq(e.els.tbNotesSubText.textContent, 'Notes are a subscriber-only feature.');
  eq(e.els.tbNotesLink.textContent, 'Subscribe');

  // non-subscriber: submit never saves nor blocks, blur never saves
  let moved = 0;
  e.els.tbNotesText.value = 'typed anyway';
  eq(e.ctx.tbNotesBeforeSubmit(() => moved++), false);
  e.els.tbNotesText.listeners.blur();
  eq(e.calls.length, 1);

  // blur save: only when dirty
  e = await loaded([[200, '{"note":"new","canEdit":true,"updated":6}']]);
  e.els.tbNotesText.listeners.blur();
  eq(e.calls.length, 1);
  e.els.tbNotesText.value = 'new';
  e.els.tbNotesText.listeners.blur();
  await tick();
  eq(e.calls.length, 2);
  eq(e.calls[1].opts.method, 'POST');
  eq(e.calls[1].opts.body, 'gid=7&note=new&updated=5');
  eq(e.els.tbNotesStatus.textContent, 'Saved');
  e.els.tbNotesText.listeners.blur(); // now clean again
  eq(e.calls.length, 2);

  // submit, unchanged: no POST, move goes straight away
  e = await loaded();
  eq(e.ctx.tbNotesBeforeSubmit(() => moved++), false);
  eq(e.calls.length, 1);

  // submit, changed: POST first, then move continues
  moved = 0;
  e = await loaded([[200, '{"note":"edited","canEdit":true,"updated":6}']]);
  e.els.tbNotesText.value = 'edited';
  eq(e.ctx.tbNotesBeforeSubmit(() => moved++), true);
  eq(moved, 0);
  await tick();
  eq(e.calls.length, 2);
  eq(moved, 1);

  // submit, save fails: no move, text kept, error shown; 2nd click bypasses with no POST
  moved = 0;
  e = await loaded([[500, 'boom'], [500, 'boom']]);
  e.els.tbNotesText.value = 'precious';
  eq(e.ctx.tbNotesBeforeSubmit(() => moved++), true);
  await tick();
  eq(moved, 0);
  eq(e.els.tbNotesText.value, 'precious');
  eq(e.els.tbNotesStatus.textContent, "Couldn't save the note. Your text is kept here.");
  eq(e.ctx.tbNotesBeforeSubmit(() => moved++), false);
  eq(e.calls.length, 2);
  // editing again re-arms saving
  e.els.tbNotesText.listeners.input();
  eq(e.ctx.tbNotesBeforeSubmit(() => moved++), true);
  await tick();
  eq(moved, 0);

  // submit with network error also blocks once
  moved = 0;
  e = await loaded();
  e.ctx.fetch = () => Promise.reject(new Error('net'));
  e.els.tbNotesText.value = 'x';
  eq(e.ctx.tbNotesBeforeSubmit(() => moved++), true);
  await tick();
  eq(moved, 0);
  eq(e.ctx.tbNotesBeforeSubmit(() => moved++), false);

  // 409: keeps user text, shows server text, adopts updated, no move; next save sends new updated
  moved = 0;
  e = await loaded([
    [409, '{"error":"conflict","note":"theirs","canEdit":true,"updated":9}'],
    [200, '{"note":"mine","canEdit":true,"updated":10}']
  ]);
  e.els.tbNotesText.value = 'mine';
  e.ctx.tbNotesBeforeSubmit(() => moved++);
  await tick();
  eq(moved, 0);
  eq(e.els.tbNotesText.value, 'mine');
  eq(e.els.tbNotesServer.textContent, 'theirs');
  eq(e.els.tbNotesServer.style.display, '');
  eq(e.els.tbNotesStatus.textContent, 'This note was changed on another device');
  eq(e.ctx.tbNotesBeforeSubmit(() => moved++), false); // second click bypasses
  e.els.tbNotesText.listeners.input();
  e.ctx.tbNotesBeforeSubmit(() => moved++);
  await tick();
  eq(e.calls[2].opts.body.endsWith('&updated=9'), true);
  eq(e.els.tbNotesServer.style.display, 'none');
  eq(moved, 1);

  // blur save in flight: submit waits for it, then moves without a second POST
  moved = 0;
  e = await loaded([[200, '{"note":"b","canEdit":true,"updated":6}']]);
  e.els.tbNotesText.value = 'b';
  e.els.tbNotesText.listeners.blur();
  eq(e.ctx.tbNotesBeforeSubmit(() => moved++), true);
  await tick();
  eq(e.calls.length, 2);
  eq(moved, 1);

  // 403 on save: switches to readonly, keeps text, move continues
  moved = 0;
  e = await loaded([[403, '{"error":"subscribers_only"}']]);
  e.els.tbNotesText.value = 'typed';
  e.ctx.tbNotesBeforeSubmit(() => moved++);
  await tick();
  eq(e.els.tbNotesText.value, 'typed');
  eq(e.els.tbNotesText.readOnly, true);
  eq(e.els.tbNotesLink.textContent, 'Renew');
  eq(moved, 1);

  // too long: no POST
  e = await loaded();
  e.els.tbNotesText.value = 'x'.repeat(2001);
  e.els.tbNotesText.listeners.blur();
  await tick();
  eq(e.calls.length, 1);
  eq(e.els.tbNotesStatus.textContent, 'Notes can be at most 2000 characters.');

  console.log('OK: tbNotes ' + n + ' assertions');
})().catch(err => { console.error(err); process.exit(1); });
