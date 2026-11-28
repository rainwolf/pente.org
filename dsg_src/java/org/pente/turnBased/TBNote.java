package org.pente.turnBased;

/**
 * One private note for a (turn-based game, seated player) pair.
 * updated is epoch milliseconds of the last save.
 */
public final class TBNote implements java.io.Serializable {

    private static final long serialVersionUID = 1L;

    private final long gid;
    private final long pid;
    private final String note;
    private final long updated;

    public TBNote(long gid, long pid, String note, long updated) {
        this.gid = gid;
        this.pid = pid;
        this.note = note;
        this.updated = updated;
    }

    public long getGid() {
        return gid;
    }

    public long getPid() {
        return pid;
    }

    public String getNote() {
        return note;
    }

    public long getUpdated() {
        return updated;
    }
}
