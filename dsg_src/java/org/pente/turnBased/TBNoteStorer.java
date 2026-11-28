package org.pente.turnBased;

/**
 * Storage for TB private notes, one per (gid, pid). Writes are
 * compare-and-set on the updated column so a stale save never
 * overwrites a newer one.
 */
public interface TBNoteStorer {

    /** Returns the note for (gid, pid), or null when there is no row. */
    TBNote load(long gid, long pid) throws TBStoreException;

    /**
     * Inserts a new note. Returns false when a row for (gid, pid) already
     * exists, in which case nothing is written.
     */
    boolean insert(TBNote note) throws TBStoreException;

    /**
     * Writes the note text and updated only if the stored row has
     * updated == expectedUpdated. Returns false otherwise, including when
     * there is no row.
     */
    boolean update(TBNote note, long expectedUpdated) throws TBStoreException;

    /**
     * Deletes the row for (gid, pid) only if its updated == expectedUpdated.
     * Returns false when nothing matched.
     */
    boolean delete(long gid, long pid, long expectedUpdated) throws TBStoreException;

    /** Deletes every note owned by pid. */
    void deleteAllForPlayer(long pid) throws TBStoreException;
}
