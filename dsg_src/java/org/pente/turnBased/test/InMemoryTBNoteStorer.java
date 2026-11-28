package org.pente.turnBased.test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.pente.turnBased.TBNote;
import org.pente.turnBased.TBNoteStorer;
import org.pente.turnBased.TBStoreException;

/**
 * In-memory TBNoteStorer for tests, same compare-and-set semantics as
 * MySQLTBNoteStorer. Methods are non-final so tests can subclass it to
 * inject a concurrent write.
 */
public class InMemoryTBNoteStorer implements TBNoteStorer {

    private final Map<String, TBNote> notes = new HashMap<>();

    private static String key(long gid, long pid) {
        return gid + ":" + pid;
    }

    @Override
    public synchronized TBNote load(long gid, long pid) throws TBStoreException {
        return notes.get(key(gid, pid));
    }

    @Override
    public synchronized boolean insert(TBNote note) throws TBStoreException {
        String k = key(note.getGid(), note.getPid());
        if (notes.containsKey(k)) {
            return false;
        }
        notes.put(k, note);
        return true;
    }

    @Override
    public synchronized boolean update(TBNote note, long expectedUpdated) throws TBStoreException {
        String k = key(note.getGid(), note.getPid());
        TBNote current = notes.get(k);
        if (current == null || current.getUpdated() != expectedUpdated) {
            return false;
        }
        notes.put(k, note);
        return true;
    }

    @Override
    public synchronized boolean delete(long gid, long pid, long expectedUpdated) throws TBStoreException {
        String k = key(gid, pid);
        TBNote current = notes.get(k);
        if (current == null || current.getUpdated() != expectedUpdated) {
            return false;
        }
        notes.remove(k);
        return true;
    }

    @Override
    public synchronized void deleteAllForPlayer(long pid) throws TBStoreException {
        List<String> doomed = new ArrayList<>();
        for (Map.Entry<String, TBNote> e : notes.entrySet()) {
            if (e.getValue().getPid() == pid) {
                doomed.add(e.getKey());
            }
        }
        for (String k : doomed) {
            notes.remove(k);
        }
    }

    public synchronized int size() {
        return notes.size();
    }
}
