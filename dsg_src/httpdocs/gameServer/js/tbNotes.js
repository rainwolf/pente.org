// Private TB game notes: pure helpers plus DOM glue. No module system.
// Note text is only ever written through .value and .textContent (plain text, never HTML).
// Saving is automatic: on blur when the text changed, and just before a move is submitted.

var TB_NOTE_MAX = 2000;
var tbNotesGid = null;
var tbNotesUpdated = null;   // server version token of the stored note
var tbNotesBase = '';        // text as last loaded from / saved to the server
var tbNotesEditable = false; // true only once loaded with canEdit
var tbNotesBypass = false;   // a pre-submit save failed: next submit goes through unsaved
var tbNotesPending = null;   // promise of the last queued save, if any
var tbNotesSubmitting = false; // a save-before-submit is pending: extra Submit clicks are ignored
var TB_NOTE_TIMEOUT_MS = 5000;
var TB_NOTE_FAIL_MSG = "Couldn't save the note. Submit again to send your move without saving it.";

function tbNoteParse(status, text) {
  var j;
  try {
    j = JSON.parse(text);
  } catch (e) {
    return { kind: 'error', error: null };
  }
  if (j === null || typeof j !== 'object') {
    return { kind: 'error', error: null };
  }
  var err = typeof j.error === 'string' ? j.error : null;
  var full = typeof j.note === 'string' && typeof j.canEdit === 'boolean' &&
    (j.updated === null || typeof j.updated === 'number');
  if (status === 200 && full) {
    return { kind: 'note', note: j.note, canEdit: j.canEdit, updated: j.updated };
  }
  if (status === 409 && err === 'conflict' && full) {
    return { kind: 'conflict', note: j.note, canEdit: j.canEdit, updated: j.updated };
  }
  return { kind: 'error', error: err };
}

function tbNoteMode(reply) {
  if (reply.canEdit) return 'edit';
  return reply.note !== '' ? 'readonly' : 'locked';
}

function tbNoteSaveBody(gid, text, updated) {
  return 'gid=' + gid + '&note=' + encodeURIComponent(text) + '&updated=' + (updated === null ? '' : updated);
}

// Has the user changed an editable note since it was loaded or last saved?
function tbNoteDirty(editable, current, base) {
  return editable === true && current !== base;
}

// What a submit click should do: 'proceed' (send the move now) or 'save' (save the note first).
function tbNoteSubmitAction(editable, current, base, bypass) {
  if (bypass) return 'proceed';
  return tbNoteDirty(editable, current, base) ? 'save' : 'proceed';
}

function tbNotesEl(id) {
  return document.getElementById(id);
}

function tbNotesSetStatus(msg) {
  tbNotesEl('tbNotesStatus').textContent = msg;
}

// The subscriber-only line: text plus an optional link label (null hides the whole line).
function tbNotesSetSub(msg, linkLabel) {
  var line = tbNotesEl('tbNotesSub');
  tbNotesEl('tbNotesSubText').textContent = msg || '';
  var link = tbNotesEl('tbNotesLink');
  link.textContent = linkLabel || '';
  link.style.display = linkLabel ? '' : 'none';
  line.style.display = msg ? '' : 'none';
}

function tbNotesApplyMode(mode) {
  var text = tbNotesEl('tbNotesText');
  tbNotesEditable = mode === 'edit';
  text.readOnly = !tbNotesEditable;
  if (mode === 'edit') {
    tbNotesSetSub('', null);
  } else if (mode === 'readonly') {
    tbNotesSetSub('Your subscription has ended. Renew to edit your notes.', 'Renew');
  } else {
    tbNotesSetSub('Notes are a subscriber-only feature.', 'Subscribe');
  }
}

function tbNotesHideBox() {
  tbNotesEditable = false;
  tbNotesEl('tbNotesBox').style.display = 'none';
}

function tbNotesInit(gid) {
  tbNotesGid = gid;
  tbNotesUpdated = null;
  tbNotesBase = '';
  tbNotesEditable = false;
  tbNotesBypass = false;
  tbNotesPending = null;
  tbNotesSubmitting = false;
  var text = tbNotesEl('tbNotesText');
  if (text.addEventListener) {
    text.addEventListener('blur', tbNotesOnBlur);
    text.addEventListener('input', tbNotesOnInput);
  }
  tbNotesLoad();
}

function tbNotesLoad() {
  return fetch('/gameServer/tb/note?gid=' + tbNotesGid, { credentials: 'same-origin', cache: 'no-store' })
    .then(function (resp) {
      return resp.text().then(function (body) { return tbNoteParse(resp.status, body); });
    })
    .then(function (reply) {
      if (reply.kind !== 'note') {
        tbNotesHideBox();
        return;
      }
      var text = tbNotesEl('tbNotesText');
      tbNotesUpdated = reply.updated;
      tbNotesBase = reply.note;
      text.value = reply.note;
      text.maxLength = TB_NOTE_MAX;
      tbNotesApplyMode(tbNoteMode(reply));
      tbNotesEl('tbNotesBox').style.display = '';
    })
    .catch(function () { tbNotesHideBox(); });
}

// Read-only entry point for finished-game pages: shows the viewer's own note only for a 200 with a
// non-empty note. Every other outcome leaves the box hidden. No save, blur or input wiring.
function tbNotesViewInit(gid) {
  return fetch('/gameServer/tb/note?gid=' + gid, { credentials: 'same-origin', cache: 'no-store' })
    .then(function (resp) {
      return resp.text().then(function (body) { return tbNoteParse(resp.status, body); });
    })
    .then(function (reply) {
      if (reply.kind !== 'note' || reply.note === '') return;
      tbNotesEl('tbNotesViewText').textContent = reply.note;
      tbNotesEl('tbNotesViewBox').style.display = '';
    })
    .catch(function () {});
}

function tbNotesOnInput() {
  tbNotesBypass = false; // new edits deserve a fresh save attempt
}

function tbNotesOnBlur() {
  if (tbNoteDirty(tbNotesEditable, tbNotesEl('tbNotesText').value, tbNotesBase)) {
    tbNotesSave();
  }
}

// Saves the textarea content. Saves are chained: each runs after the previous one finished, so it
// sees the previous save's new `updated`. Resolves to 'saved', 'conflict', 'locked' or 'failed'; never rejects.
function tbNotesSave() {
  var prev = tbNotesPending || Promise.resolve();
  var p = prev.then(tbNotesDoSave);
  tbNotesPending = p;
  p.then(function () { if (tbNotesPending === p) tbNotesPending = null; });
  return p;
}

function tbNotesDoSave() {
  var text = tbNotesEl('tbNotesText').value;
  if (text.length > TB_NOTE_MAX) {
    tbNotesSetStatus('Notes can be at most ' + TB_NOTE_MAX + ' characters.');
    return Promise.resolve('failed');
  }
  if (text === tbNotesBase) return Promise.resolve('saved'); // an earlier save already stored this text
  tbNotesSetStatus('Saving...');
  var ctl = typeof AbortController === 'function' ? new AbortController() : null;
  var timer = null;
  var timeout = new Promise(function (resolve, reject) {
    timer = setTimeout(function () {
      if (ctl) ctl.abort();
      reject(new Error('timeout'));
    }, TB_NOTE_TIMEOUT_MS);
  });
  var req = fetch('/gameServer/tb/note', {
    method: 'POST',
    credentials: 'same-origin',
    cache: 'no-store',
    keepalive: true, // a blur save started just before navigation survives the unload
    signal: ctl ? ctl.signal : undefined,
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: tbNoteSaveBody(tbNotesGid, text, tbNotesUpdated)
  }).then(function (resp) {
    return resp.text().then(function (body) { return tbNoteParse(resp.status, body); });
  });
  return Promise.race([req, timeout]).then(function (reply) {
    clearTimeout(timer);
    var server = tbNotesEl('tbNotesServer');
    if (reply.kind === 'note') {
      tbNotesUpdated = reply.updated;
      tbNotesBase = text;
      server.style.display = 'none';
      tbNotesSetStatus('Saved');
      return 'saved';
    }
    if (reply.kind === 'conflict') {
      tbNotesUpdated = reply.updated; // user's text stays; the next save retries with it
      server.textContent = reply.note;
      server.style.display = '';
      tbNotesSetStatus('This note was changed on another device');
      return 'conflict';
    }
    if (reply.error === 'subscribers_only') {
      // no stored note: plain subscriber-only line; stored note: lapsed-subscription line
      tbNotesApplyMode(tbNotesBase === '' ? 'locked' : 'readonly');
      tbNotesSetStatus('');
      return 'locked';
    }
    tbNotesSetStatus(TB_NOTE_FAIL_MSG);
    return 'failed';
  }, function () {
    clearTimeout(timer);
    tbNotesSetStatus(TB_NOTE_FAIL_MSG);
    return 'failed';
  });
}

// Called at the top of submit(). Returns false when the move may be sent right now. Returns true
// when it has taken over: it saves the note first and calls proceed() (the submit again) only if
// the save worked. While it is pending, further clicks are ignored (latch), so one intent sends
// one move. After a plain failure (network, 5xx, timeout) the NEXT click bypasses saving so a
// broken notes endpoint can never block moves. After a conflict the next click retries the save.
function tbNotesBeforeSubmit(proceed) {
  if (tbNotesSubmitting) return true;
  var decide = function () {
    var cur = tbNotesEl('tbNotesText').value;
    if (tbNoteSubmitAction(tbNotesEditable, cur, tbNotesBase, tbNotesBypass) === 'proceed') {
      tbNotesSubmitting = false;
      proceed();
      return;
    }
    tbNotesSave().then(function (result) {
      if (result === 'failed') tbNotesBypass = true;
      tbNotesSubmitting = false;
      if (result === 'saved' || result === 'locked') proceed();
    });
  };
  if (tbNotesPending) { // a blur save is in flight: let it finish before deciding
    tbNotesSubmitting = true;
    tbNotesPending.then(decide);
    return true;
  }
  if (tbNoteSubmitAction(tbNotesEditable, tbNotesEl('tbNotesText').value, tbNotesBase, tbNotesBypass) === 'proceed') {
    return false;
  }
  tbNotesSubmitting = true;
  decide();
  return true;
}
