// Private TB game notes: pure helpers plus DOM glue. No module system.
// Note text is only ever written through .value and .textContent.

var TB_NOTE_MAX = 2000;
var tbNotesGid = null;
var tbNotesUpdated = null;
var tbNotesOpen = false;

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

function tbNotesEl(id) {
  return document.getElementById(id);
}

function tbNotesSetStatus(msg) {
  tbNotesEl('tbNotesStatus').textContent = msg;
}

function tbNotesShowLink(label) {
  var link = tbNotesEl('tbNotesLink');
  if (label) {
    link.textContent = label;
    link.style.display = '';
  } else {
    link.textContent = '';
    link.style.display = 'none';
  }
}

function tbNotesApplyMode(mode) {
  var text = tbNotesEl('tbNotesText');
  var save = tbNotesEl('tbNotesSave');
  if (mode === 'edit') {
    text.style.display = '';
    text.readOnly = false;
    save.style.display = '';
    tbNotesShowLink(null);
  } else if (mode === 'readonly') {
    text.style.display = '';
    text.readOnly = true;
    save.style.display = 'none';
    tbNotesSetStatus('Your subscription has ended. You can read this note but not edit it.');
    tbNotesShowLink('Renew to edit');
  } else {
    text.style.display = 'none';
    save.style.display = 'none';
    tbNotesSetStatus('Private notes are for subscribers.');
    tbNotesShowLink('Subscribe');
  }
}

function tbNotesLoadError() {
  tbNotesEl('tbNotesText').style.display = 'none';
  tbNotesEl('tbNotesSave').style.display = 'none';
  tbNotesShowLink(null);
  tbNotesEl('tbNotesServer').style.display = 'none';
  tbNotesSetStatus("Couldn't load notes. Please try again.");
}

function tbNotesInit(gid) {
  tbNotesGid = gid;
  tbNotesUpdated = null;
  tbNotesOpen = false;
}

function tbNotesToggle() {
  var panel = tbNotesEl('tbNotesPanel');
  if (tbNotesOpen) {
    tbNotesOpen = false;
    panel.style.display = 'none';
    return;
  }
  tbNotesOpen = true;
  panel.style.display = '';
  tbNotesSetStatus('');
  tbNotesEl('tbNotesServer').style.display = 'none';
  fetch('/gameServer/tb/note?gid=' + tbNotesGid, { credentials: 'same-origin', cache: 'no-store' })
    .then(function (resp) {
      return resp.text().then(function (body) { return tbNoteParse(resp.status, body); });
    })
    .then(function (reply) {
      if (reply.kind !== 'note') {
        tbNotesLoadError();
        return;
      }
      tbNotesUpdated = reply.updated;
      tbNotesEl('tbNotesText').value = reply.note;
      tbNotesEl('tbNotesText').maxLength = TB_NOTE_MAX;
      tbNotesApplyMode(tbNoteMode(reply));
    })
    .catch(function () { tbNotesLoadError(); });
}

function tbNotesSave() {
  var textEl = tbNotesEl('tbNotesText');
  var text = textEl.value;
  if (text.length > TB_NOTE_MAX) {
    tbNotesSetStatus('Notes can be at most ' + TB_NOTE_MAX + ' characters.');
    return;
  }
  fetch('/gameServer/tb/note', {
    method: 'POST',
    credentials: 'same-origin',
    cache: 'no-store',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: tbNoteSaveBody(tbNotesGid, text, tbNotesUpdated)
  })
    .then(function (resp) {
      return resp.text().then(function (body) { return tbNoteParse(resp.status, body); });
    })
    .then(function (reply) {
      var server = tbNotesEl('tbNotesServer');
      if (reply.kind === 'note') {
        tbNotesUpdated = reply.updated;
        server.style.display = 'none';
        tbNotesSetStatus('Saved');
      } else if (reply.kind === 'conflict') {
        tbNotesUpdated = reply.updated;
        server.textContent = reply.note;
        server.style.display = '';
        if (!reply.canEdit) {
          tbNotesApplyMode('readonly');
        }
        tbNotesSetStatus('This note was changed on another device');
      } else if (reply.error === 'subscribers_only') {
        textEl.readOnly = true;
        tbNotesEl('tbNotesSave').style.display = 'none';
        tbNotesSetStatus('Your subscription has ended. You can read this note but not edit it.');
        tbNotesShowLink('Renew to edit');
      } else {
        tbNotesSetStatus("Couldn't save the note. Please try again.");
      }
    })
    .catch(function () { tbNotesSetStatus("Couldn't save the note. Please try again."); });
}
