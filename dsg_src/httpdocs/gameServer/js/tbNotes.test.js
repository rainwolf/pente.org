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
      if (typeof r === 'function') return r(opts);
      return Promise.resolve({ status: r[0], text: () => Promise.resolve(r[1]) });
    },
    encodeURIComponent, String, JSON, Number, isNaN, Promise, setTimeout, clearTimeout, AbortController, Error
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
  eq(e.els.tbNotesStatus.textContent, "Couldn't save the note. Submit again to send your move without saving it.");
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

  // 409: keeps user text, shows server text, adopts updated, no move; next submit retries the save, then moves once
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
  eq(e.ctx.tbNotesBeforeSubmit(() => moved++), true); // no bypass after a conflict: retries the save
  await tick();
  eq(e.calls.length, 3);
  eq(e.calls[2].opts.body, 'gid=7&note=mine&updated=9');
  eq(e.els.tbNotesServer.style.display, 'none');
  eq(moved, 1);

  // latch: extra clicks while the save is pending are ignored; exactly one move
  moved = 0;
  let release;
  e = await loaded([() => new Promise(res => { release = () => res({ status: 200, text: () => Promise.resolve('{"note":"z","canEdit":true,"updated":6}') }); })]);
  e.els.tbNotesText.value = 'z';
  eq(e.ctx.tbNotesBeforeSubmit(() => moved++), true);
  eq(e.ctx.tbNotesBeforeSubmit(() => moved++), true);
  eq(e.ctx.tbNotesBeforeSubmit(() => moved++), true);
  await tick();
  release();
  await tick();
  eq(e.calls.length, 2);
  eq(moved, 1);

  // double-click during a failing save: no move, no bypass; only a NEW click afterwards goes through
  moved = 0;
  e = await loaded([() => new Promise(res => { release = () => res({ status: 500, text: () => Promise.resolve('boom') }); })]);
  e.els.tbNotesText.value = 'q';
  e.ctx.tbNotesBeforeSubmit(() => moved++);
  e.ctx.tbNotesBeforeSubmit(() => moved++);
  await tick();
  release();
  await tick();
  eq(moved, 0);
  eq(e.calls.length, 2);
  eq(e.ctx.tbNotesBeforeSubmit(() => moved++), false);

  // timeout: hung save counts as failed, aborts the request, releases the latch
  moved = 0;
  let aborted = false;
  e = await loaded([opts => { opts.signal.addEventListener('abort', () => { aborted = true; }); return new Promise(() => {}); }]);
  e.ctx.TB_NOTE_TIMEOUT_MS = 20;
  e.els.tbNotesText.value = 'slow';
  eq(e.ctx.tbNotesBeforeSubmit(() => moved++), true);
  await new Promise(r => setTimeout(r, 60));
  await tick();
  eq(moved, 0);
  eq(aborted, true);
  eq(e.calls[1].opts.keepalive, true);
  eq(e.els.tbNotesStatus.textContent, "Couldn't save the note. Submit again to send your move without saving it.");
  eq(e.ctx.tbNotesBeforeSubmit(() => moved++), false);

  // chained saves: the second runs after the first and sends the first's new updated
  let relA;
  e = await loaded([
    () => new Promise(res => { relA = () => res({ status: 200, text: () => Promise.resolve('{"note":"a","canEdit":true,"updated":6}') }); }),
    [200, '{"note":"ab","canEdit":true,"updated":7}']
  ]);
  e.els.tbNotesText.value = 'a';
  e.els.tbNotesText.listeners.blur();
  await tick();
  e.els.tbNotesText.value = 'ab';
  e.els.tbNotesText.listeners.blur();
  await tick();
  eq(e.calls.length, 2); // B has not started
  relA();
  await tick();
  eq(e.calls.length, 3);
  eq(e.calls[2].opts.body, 'gid=7&note=ab&updated=6');
  // second save with the same text as the first is skipped
  e = await loaded([
    () => new Promise(res => { relA = () => res({ status: 200, text: () => Promise.resolve('{"note":"a","canEdit":true,"updated":6}') }); })
  ]);
  e.els.tbNotesText.value = 'a';
  e.els.tbNotesText.listeners.blur();
  e.els.tbNotesText.listeners.blur();
  await tick();
  relA();
  await tick();
  eq(e.calls.length, 2);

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

  // 403 on save with NO stored note: plain subscriber-only line, not Renew
  moved = 0;
  e = makeEnv([[200, '{"note":"","canEdit":true,"updated":null}'], [403, '{"error":"subscribers_only"}']]);
  e.ctx.tbNotesInit(7); await tick();
  e.els.tbNotesText.value = 'typed';
  e.ctx.tbNotesBeforeSubmit(() => moved++);
  await tick();
  eq(e.els.tbNotesSubText.textContent, 'Notes are a subscriber-only feature.');
  eq(e.els.tbNotesLink.textContent, 'Subscribe');
  eq(moved, 1);

  // too long: no POST
  e = await loaded();
  e.els.tbNotesText.value = 'x'.repeat(2001);
  e.els.tbNotesText.listeners.blur();
  await tick();
  eq(e.calls.length, 1);
  eq(e.els.tbNotesStatus.textContent, 'Notes can be at most 2000 characters.');

  // read-only view init
  async function view(resp) {
    const e = makeEnv([resp]);
    ['tbNotesViewBox', 'tbNotesViewText'].forEach(id => { e.els[id] = makeEl(); });
    e.els.tbNotesViewBox.style.display = 'none';
    await e.ctx.tbNotesViewInit(9);
    return e;
  }
  e = await view([200, '{"note":"<b>hi</b>","canEdit":false,"updated":3}']);
  eq(e.els.tbNotesViewBox.style.display, '');
  eq(e.els.tbNotesViewText.textContent, '<b>hi</b>');
  eq(e.calls.length, 1);
  eq(e.calls[0].url, '/gameServer/tb/note?gid=9');
  eq(e.calls[0].opts.method, undefined);
  eq(e.els.tbNotesViewText.listeners, {});
  eq(e.els.tbNotesViewBox.listeners, {});
  for (const bad of [[200, '{"note":"","canEdit":true,"updated":null}'], [403, '{"error":"not_player"}'],
    [404, '{"error":"no_game"}'], [200, '<html>login</html>'],
    () => Promise.reject(new Error('net'))]) {
    e = await view(bad);
    eq(e.els.tbNotesViewBox.style.display, 'none');
    eq(e.els.tbNotesViewText.textContent, '');
    eq(e.calls.length, 1);
  }

  console.log('OK: tbNotes ' + n + ' assertions');
})().catch(err => { console.error(err); process.exit(1); });
