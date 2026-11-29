package org.pente.turnBased;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import org.pente.database.DBHandler;

/**
 * MySQL storage for TB private notes. Always uses the main DB handler,
 * never the replica: a stale read would turn into a false conflict.
 */
public class MySQLTBNoteStorer implements TBNoteStorer {

    private static final int DUPLICATE_KEY = 1062;

    private final DBHandler dbHandler;

    public MySQLTBNoteStorer(DBHandler dbHandler) {
        this.dbHandler = dbHandler;
    }

    @Override
    public TBNote load(long gid, long pid) throws TBStoreException {
        Connection con = null;
        PreparedStatement stmt = null;
        ResultSet result = null;
        try {
            try {
                con = dbHandler.getConnection();
                stmt = con.prepareStatement(
                        "select note, updated from tb_note where gid = ? and pid = ?");
                stmt.setLong(1, gid);
                stmt.setLong(2, pid);
                result = stmt.executeQuery();
                if (!result.next()) {
                    return null;
                }
                return new TBNote(gid, pid, result.getString(1), result.getLong(2));
            } finally {
                if (result != null) {
                    result.close();
                }
                if (stmt != null) {
                    stmt.close();
                }
                if (con != null) {
                    dbHandler.freeConnection(con);
                }
            }
        } catch (SQLException e) {
            throw new TBStoreException("Problem loading tb note", e);
        }
    }

    @Override
    public boolean insert(TBNote note) throws TBStoreException {
        Connection con = null;
        PreparedStatement stmt = null;
        try {
            try {
                con = dbHandler.getConnection();
                stmt = con.prepareStatement(
                        "insert into tb_note (gid, pid, note, updated) values (?, ?, ?, ?)");
                stmt.setLong(1, note.getGid());
                stmt.setLong(2, note.getPid());
                stmt.setString(3, note.getNote());
                stmt.setLong(4, note.getUpdated());
                stmt.executeUpdate();
                return true;
            } catch (SQLException e) {
                if (e.getErrorCode() == DUPLICATE_KEY) {
                    return false;
                }
                throw e;
            } finally {
                if (stmt != null) {
                    stmt.close();
                }
                if (con != null) {
                    dbHandler.freeConnection(con);
                }
            }
        } catch (SQLException e) {
            throw new TBStoreException("Problem inserting tb note", e);
        }
    }

    @Override
    public boolean update(TBNote note, long expectedUpdated) throws TBStoreException {
        // MariaDB reports changed rows; safe because the new updated always
        // differs from the old one.
        return executeCount("updating tb note",
                "update tb_note set note = ?, updated = ? where gid = ? and pid = ? and updated = ?",
                note.getNote(), note.getUpdated(), note.getGid(), note.getPid(), expectedUpdated) == 1;
    }

    @Override
    public boolean delete(long gid, long pid, long expectedUpdated) throws TBStoreException {
        return executeCount("deleting tb note",
                "delete from tb_note where gid = ? and pid = ? and updated = ?",
                gid, pid, expectedUpdated) == 1;
    }

    @Override
    public void deleteAllForPlayer(long pid) throws TBStoreException {
        executeCount("deleting tb notes for player",
                "delete from tb_note where pid = ?", pid);
    }

    private int executeCount(String what, String sql, Object... args) throws TBStoreException {
        Connection con = null;
        PreparedStatement stmt = null;
        try {
            try {
                con = dbHandler.getConnection();
                stmt = con.prepareStatement(sql);
                for (int i = 0; i < args.length; i++) {
                    Object a = args[i];
                    if (a instanceof Long) {
                        stmt.setLong(i + 1, (Long) a);
                    } else if (a instanceof String) {
                        stmt.setString(i + 1, (String) a);
                    } else {
                        throw new IllegalArgumentException("unsupported arg " + a);
                    }
                }
                return stmt.executeUpdate();
            } finally {
                if (stmt != null) {
                    stmt.close();
                }
                if (con != null) {
                    dbHandler.freeConnection(con);
                }
            }
        } catch (SQLException e) {
            throw new TBStoreException("Problem " + what, e);
        }
    }
}
