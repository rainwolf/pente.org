package org.pente.turnBased.web;

import jakarta.servlet.ServletConfig;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

import com.google.gson.GsonBuilder;

import org.apache.log4j.Category;
import org.pente.gameServer.core.DSGPlayerData;
import org.pente.gameServer.core.DSGPlayerStoreException;
import org.pente.gameServer.server.Resources;
import org.pente.turnBased.TBGame;
import org.pente.turnBased.TBGameStorer;
import org.pente.turnBased.TBNote;
import org.pente.turnBased.TBNoteStorer;
import org.pente.turnBased.TBStoreException;

/**
 * Private per-game notes for the two seated players of a turn-based game.
 * GET ?gid= reads the caller's note, POST gid/note/updated writes it.
 * See docs/superpowers/specs/2026-11-28-tb-private-notes-contract.md.
 * All rules live in handleGet/handlePost so they can be tested without HTTP.
 */
public class NoteServlet extends HttpServlet {

    private static final long serialVersionUID = 1L;

    private static final Category log4j = Category.getInstance(
            NoteServlet.class.getName());

    /** Longest note accepted, in Java (UTF-16) chars. */
    public static final int MAX_LENGTH = 2000;

    private transient Resources resources;

    /** A status code plus the JSON body to send. */
    public static final class Reply {
        public final int status;
        public final Map<String, Object> body;

        Reply(int status, Map<String, Object> body) {
            this.status = status;
            this.body = body;
        }
    }

    public void init(ServletConfig config) throws ServletException {
        super.init(config);
        ServletContext ctx = config.getServletContext();
        resources = (Resources) ctx.getAttribute(Resources.class.getName());
    }

    public void doGet(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException {
        String gid = request.getParameter("gid");
        Reply reply;
        try {
            reply = handleGet(gid, loadMe(request), resources.getTbGameStorer(),
                    resources.getTbNoteStorer());
        } catch (TBStoreException | DSGPlayerStoreException e) {
            log4j.error("NoteServlet: " + gid, e);
            reply = error(500, "server_error");
        }
        write(response, reply);
    }

    public void doPost(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException {
        String gid = request.getParameter("gid");
        Reply reply;
        try {
            reply = handlePost(gid, request.getParameter("note"),
                    request.getParameter("updated"), loadMe(request),
                    resources.getTbGameStorer(), resources.getTbNoteStorer(),
                    System.currentTimeMillis());
        } catch (TBStoreException | DSGPlayerStoreException e) {
            log4j.error("NoteServlet: " + gid, e);
            reply = error(500, "server_error");
        }
        write(response, reply);
    }

    private DSGPlayerData loadMe(HttpServletRequest request)
            throws DSGPlayerStoreException {
        String name = (String) request.getAttribute("name");
        if (name == null || name.trim().isEmpty()) {
            return null;
        }
        return resources.getDsgPlayerStorer().loadPlayer(name);
    }

    private static void write(HttpServletResponse response, Reply reply)
            throws IOException {
        response.setStatus(reply.status);
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("Pragma", "no-cache");
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        response.getWriter().print(toJson(reply.body));
    }

    /** Positive long from a request param, else -1. */
    public static long parseGid(String s) {
        if (s == null) {
            return -1;
        }
        s = s.trim();
        if (s.isEmpty()) {
            return -1;
        }
        try {
            long gid = Long.parseLong(s);
            return gid > 0 ? gid : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    public static String toJson(Map<String, Object> body) {
        return new GsonBuilder().serializeNulls().create().toJson(body);
    }

    public static Reply handleGet(String gidParam, DSGPlayerData me,
                                  TBGameStorer games, TBNoteStorer notes) throws TBStoreException {
        long gid = parseGid(gidParam);
        Reply denied = checkAccess(gid, me, games);
        if (denied != null) {
            return denied;
        }
        return new Reply(200, noteJson(notes.load(gid, me.getPlayerID()),
                me.hasPlayerDonated()));
    }

    public static Reply handlePost(String gidParam, String noteParam,
                                   String updatedParam, DSGPlayerData me, TBGameStorer games,
                                   TBNoteStorer notes, long nowMs) throws TBStoreException {
        long gid = parseGid(gidParam);
        Reply denied = checkAccess(gid, me, games);
        if (denied != null) {
            return denied;
        }
        if (!me.hasPlayerDonated()) {
            return error(403, "subscribers_only");
        }
        // A missing field must never delete a note.
        if (noteParam == null) {
            return error(400, "bad_request");
        }
        if (noteParam.length() > MAX_LENGTH) {
            return error(400, "too_long");
        }

        long pid = me.getPlayerID();
        TBNote cur = notes.load(gid, pid);
        if (!matches(updatedParam, cur)) {
            return conflict(cur, true);
        }

        if (noteParam.isEmpty()) {
            if (cur == null) {
                return new Reply(200, noteJson(null, true));
            }
            if (!notes.delete(gid, pid, cur.getUpdated())) {
                return conflict(notes.load(gid, pid), true);
            }
            return new Reply(200, noteJson(null, true));
        }

        TBNote next;
        boolean written;
        if (cur == null) {
            next = new TBNote(gid, pid, noteParam, nowMs);
            written = notes.insert(next);
        } else {
            next = new TBNote(gid, pid, noteParam,
                    Math.max(nowMs, cur.getUpdated() + 1));
            written = notes.update(next, cur.getUpdated());
        }
        if (!written) {
            return conflict(notes.load(gid, pid), true);
        }
        return new Reply(200, noteJson(next, true));
    }

    /** gid valid, game exists, caller seated; null when all pass. */
    private static Reply checkAccess(long gid, DSGPlayerData me,
                                     TBGameStorer games) throws TBStoreException {
        if (gid == -1) {
            return error(400, "bad_request");
        }
        TBGame game = games.loadGame(gid);
        if (game == null) {
            return error(404, "not_found");
        }
        if (me == null || me.isGuest()
                || (me.getPlayerID() != game.getPlayer1Pid()
                && me.getPlayerID() != game.getPlayer2Pid())) {
            return error(403, "not_player");
        }
        return null;
    }

    /**
     * Does the client's "updated" match the stored row? Null/blank means the
     * client loaded no note; a number means that value; anything else never
     * matches.
     */
    private static boolean matches(String updatedParam, TBNote cur) {
        if (updatedParam == null || updatedParam.trim().isEmpty()) {
            return cur == null;
        }
        if (cur == null) {
            return false;
        }
        try {
            return Long.parseLong(updatedParam.trim()) == cur.getUpdated();
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static Map<String, Object> noteJson(TBNote note, boolean canEdit) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("note", note == null ? "" : note.getNote());
        body.put("canEdit", canEdit);
        body.put("updated", note == null ? null : Long.valueOf(note.getUpdated()));
        return body;
    }

    private static Reply conflict(TBNote cur, boolean canEdit) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", "conflict");
        body.putAll(noteJson(cur, canEdit));
        return new Reply(409, body);
    }

    private static Reply error(int status, String error) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", error);
        return new Reply(status, body);
    }
}
