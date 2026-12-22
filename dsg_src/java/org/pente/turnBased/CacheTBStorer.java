package org.pente.turnBased;

import org.apache.log4j.Category;
import org.pente.game.*;
import org.pente.gameServer.core.*;
import org.pente.gameServer.server.RedisConnectionManager;
import org.pente.gameServer.tourney.*;
import org.pente.kingOfTheHill.CacheKOTHStorer;
import org.pente.message.DSGMessage;
import org.pente.message.DSGMessageStoreException;
import org.pente.message.DSGMessageStorer;
import org.pente.notifications.NotificationServer;

import java.sql.SQLException;
import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public class CacheTBStorer implements TBGameStorer, TourneyListener {

    private final Category log4j = Category.getInstance(CacheTBStorer.class.getName());

    private final DateFormat dateFormat = new SimpleDateFormat("MM/dd/yyyy HH:mm:ss");

    private final TBGameStorer baseStorer;
    private final DSGPlayerStorer dsgPlayerStorer;
    private final GameStorer gameStorer;
    private final DSGMessageStorer dsgMessageStorer;
    private TourneyStorer tourneyStorer;
    private final CacheKOTHStorer kothStorer;
    private NotificationServer notificationServer;
    private volatile org.pente.gameServer.kids.KidChatPolicy kidChatPolicy;
    private volatile TBGameEndListener gameEndListener;

    RedisConnectionManager pente_cache = RedisConnectionManager.getInstance();

    /** cache of waiting games */
    /**
     * might be some duplication with games above, but thats probably ok
     */
    private static final Comparator<TBSet> WAITING_CMP = (s1, s2) -> {
        TBGame g1 = s1.getGame1();
        TBGame g2 = s2.getGame1();
        if (g1.getGid() == g2.getGid()) return 0;

        if (g1.getGame() != g2.getGame()) {
            return g2.getGame() - g1.getGame();
        }
        // if 2 games have same creation date, don't say they are equal
        // because then they won't be stored in set
        int comp = g2.getCreationDate().compareTo(g1.getCreationDate());
        if (comp == 0) {
            return (int) (g1.getGid() - g2.getGid());
        } else {
            return comp;
        }
    };
    private final Object cacheTbLock = new Object();

    // Per-pid bootstrap coordination for the PID_TO_TB_SET_IDS index. A pid sits
    // in pidsLoading while loadSets() is reading that player's rows from the DB
    // (deliberately outside cacheTbLock). A concurrent createSet/acceptInvite for
    // a loading pid records the new sid into pendingPlayerIndexAdds instead of the
    // not-yet-published index; the bootstrap unions those in before it writes, so
    // a set that commits mid-load is never dropped. Both are in-memory and guarded
    // by cacheTbLock — a crash clears them and the index re-bootstraps cleanly
    // (nothing partial is ever persisted to Redis).
    private final HashSet<Long> pidsLoading = new HashSet<Long>();
    private final HashMap<Long, HashSet<Long>> pendingPlayerIndexAdds =
            new HashMap<Long, HashSet<Long>>();
    // Bumped (under cacheTbLock) whenever a removal/invalidation touches a pid
    // that is mid-bootstrap, so loadSets can detect that its lock-free DB snapshot
    // was invalidated during the read and decline to publish a stale index.
    private long indexLoadGeneration = 0L;

    private Timer loadExpireSoonTimer;
    private Timer checkTimeoutTimer;
    private Timer stalePlayerTimer;
    // Cooperative stop flag for the three background TimerTasks. Timer.cancel()
    // does not stop a task that is already executing, so a task caught mid
    // DB-query during a hot reload would linger (and log through the dying
    // webapp classloader). Set false first in stopTasks() so in-flight tasks
    // bail fast and skip shutdown-time logging.
    private volatile boolean tasksRunning = false;
    // Number of background TimerTasks currently executing. stopTasks() waits
    // (bounded) for this to drain so a task blocked in an in-flight JDBC read
    // finishes and its cancelled Timer thread goes idle before Tomcat's
    // clearReferencesThreads check runs.
    private final AtomicInteger activeTaskCount = new AtomicInteger(0);
    private Thread endGameThread;
    private EndGameRunnable endGameRunnable = new EndGameRunnable();

    private CacheStats cacheStats = new CacheStats();


    /**
     * these accessor functions provide more direct access to underlying data
     */
    public CacheStats getCacheStats() {
        return cacheStats;
    }

    public TBGame getGame(long gid) {
        try {
            return loadGame(gid);
        } catch (TBStoreException e) {
            log4j.error("getGame failed for " + gid, e);
            return null;
        }
    }

    public List<TBGame> getGames() {
        List<TBSet> sets = pente_cache.hgetAllValues(RedisConnectionManager.SID_TO_TB_SET);
        List<TBGame> games = new ArrayList<TBGame>();
        for (TBSet s : sets) {
            for (TBGame g : s.getGames()) {
                if (g != null) games.add(g);
            }
        }
        return games;
    }

    public List<TBSet> getSets() {
        return pente_cache.hgetAllValues(RedisConnectionManager.SID_TO_TB_SET);
    }

    public List<Long> getCachedPids() {
        List<String> fields = pente_cache.hgetAllFields(RedisConnectionManager.PID_TO_TB_SET_IDS);
        List<Long> pids = new ArrayList<Long>(fields.size());
        for (String f : fields) {
            pids.add(Long.valueOf(f));
        }
        return pids;
    }

    public List<TBSet> getSetsByPid(long pid) {
        try {
            return loadSets(pid);
        } catch (TBStoreException e) {
            log4j.error("getSetsByPid " + pid, e);
            return new ArrayList<TBSet>();
        }
    }

    public List<String> getThreadStates() {
        List<String> l = new ArrayList<String>(3);
        l.add("TB-LoadExpireSoon " + loadExpireSoonTimer);
        l.add("TB-TimeoutCheck " + checkTimeoutTimer);

        String endGame = "alive=false";
        if (endGameThread != null) {
            endGame = "alive=" + endGameThread.isAlive();
        }
        if (endGameRunnable != null) {
            endGame += " " + endGameRunnable.toString();
        }
        l.add(endGame);

        return l;
    }

    public List<TBSet> getWaitingSets() {
        try {
            return loadWaitingSets();
        } catch (TBStoreException e) {
            log4j.error("getWaitingSets", e);
            return new ArrayList<TBSet>();
        }
    }
    /** end accessors */

    /**
     * methods for admin screens to clear caches in event of problems
     */

    public void uncacheGamesForPlayer(long pid) {
        synchronized (cacheTbLock) {
            pente_cache.hremove(RedisConnectionManager.PID_TO_TB_SET_IDS, pid);
            // The in-memory bootstrap state is part of this player's cache; drop
            // it, and bump the generation so an in-flight bootstrap for this pid
            // declines to publish its now-stale snapshot.
            if (pidsLoading.contains(pid)) indexLoadGeneration++;
            pidsLoading.remove(pid);
            pendingPlayerIndexAdds.remove(pid);
        }
    }

    public void uncacheAll() {
        log4j.debug("CacheTBStorer.uncacheAll()");
        synchronized (cacheTbLock) {
            // invalidate(TB_WAITING_SET_IDS) drops the in-hash loaded marker
            // with the data, so the next loadWaitingSets re-bootstraps.
            pente_cache.invalidate(RedisConnectionManager.SID_TO_TB_SET);
            pente_cache.invalidate(RedisConnectionManager.GID_TO_SID);
            pente_cache.invalidate(RedisConnectionManager.PID_TO_TB_SET_IDS);
            pente_cache.invalidate(RedisConnectionManager.TB_WAITING_SET_IDS);
            pente_cache.invalidate(RedisConnectionManager.EID_TO_TB_EID);
            pente_cache.invalidate(RedisConnectionManager.PID_TO_TB_VACATION);
            // In-memory bootstrap state is part of the cache; clear it too, and
            // bump the generation so any in-flight bootstrap declines to publish
            // its now-stale snapshot into the wiped index.
            if (!pidsLoading.isEmpty()) indexLoadGeneration++;
            pidsLoading.clear();
            pendingPlayerIndexAdds.clear();
            restartTasks();
        }
    }

    public void undoLastMove(long gid, int numMoves) {
        synchronized (cacheTbLock) {
            TBGame tbGame = getGame(gid);
            if (tbGame.isUndoRequested()) {
                tbGame.setUndoRequested(false);
                ((MySQLTBGameStorer) baseStorer).undoLastMove(gid);
            }
            for (int i = 0; i < numMoves; i++) {
                ((MySQLTBGameStorer) baseStorer).undoLastMove(gid);
                tbGame.undoMove();
            }
            tbGame.setLastMoveDate(new Date());
            long newTimeout = Utilities.calculateNewTimeout(
                    tbGame, dsgPlayerStorer);

            tbGame.setTimeoutDate(new Date(newTimeout));

            persistSet(tbGame.getTbSet());

            try {
                baseStorer.updateGameAfterMove(tbGame);
            } catch (TBStoreException e) {
                e.printStackTrace();
            }
        }
    }

    public void declineUndo(long gid) {
        synchronized (cacheTbLock) {
            TBGame tbGame = getGame(gid);
            if (tbGame.isUndoRequested()) {
                tbGame.setUndoRequested(false);
                ((MySQLTBGameStorer) baseStorer).undoLastMove(gid);
                persistSet(tbGame.getTbSet());
            }
//			long newTimeout = Utilities.calculateNewTimeout(
//					tbGame, dsgPlayerStorer);
//
//			tbGame.setTimeoutDate(new Date(newTimeout));
//
//			try {
//				baseStorer.updateGameAfterMove(tbGame);
//			} catch (TBStoreException e) {
//				e.printStackTrace();
//			}
        }
    }

    public void requestUndo(long gid) {
        synchronized (cacheTbLock) {
            TBGame tbGame = getGame(gid);
            try {
                ((MySQLTBGameStorer) baseStorer).storeNewMove(gid, tbGame.getNumMoves(), -1);
                tbGame.setUndoRequested(true);
                // Mutual exclusion with draw offers: this -1 overwrites any pending
                // -2 offer row at the same (gid, getNumMoves()) slot via ON DUPLICATE
                // KEY, so clear the flag too (no explicit delete needed).
                tbGame.setDrawOffered(false);
                persistSet(tbGame.getTbSet());
//				long newTimeout = Utilities.calculateNewTimeout(
//						tbGame, dsgPlayerStorer);
//
//				tbGame.setTimeoutDate(new Date(newTimeout));

                baseStorer.updateGameAfterMove(tbGame);
            } catch (TBStoreException e) {
                e.printStackTrace();
            }
        }
    }

    public void offerDraw(long gid) {
        synchronized (cacheTbLock) {
            TBGame tbGame = getGame(gid);
            try {
                // Draw-offer sentinel: -2 written to the next-free slot
                // (getNumMoves()), exactly as requestUndo writes its -1. A later real
                // move or a -1 undo request overwrites this row via ON DUPLICATE KEY;
                // acceptDraw deletes it (it is the MAX(move_num) row while pending).
                ((MySQLTBGameStorer) baseStorer).storeNewMove(gid, tbGame.getNumMoves(), -2);
                tbGame.setDrawOffered(true);
                persistSet(tbGame.getTbSet());
                baseStorer.updateGameAfterMove(tbGame);
            } catch (TBStoreException e) {
                e.printStackTrace();
            }
        }
    }

    public void acceptDraw(long gid) {
        synchronized (cacheTbLock) {
            TBGame tbGame = getGame(gid);
            if (tbGame.isDrawOffered() && tbGame.getState() == TBGame.STATE_ACTIVE) {
                tbGame.setDrawOffered(false);
                // The -2 offer row is the MAX(move_num) row while an offer is pending,
                // so the MySQL MAX-delete removes exactly it (never a real move).
                ((MySQLTBGameStorer) baseStorer).undoLastMove(gid);
                tbGame.end();               // STATE_COMPLETED + completionDate
                tbGame.setWinner(0);        // winner 0 in a 'C' state derives isDraw() (Task 8)
                persistSet(tbGame.getTbSet());
                endGameRunnable.endGame(tbGame, EndGameRunnable.Data.REASON_DRAW);
            }
        }
    }

    public void continueGoGame(long gid) {
        TBGame tbGame = getGame(gid);
        undoLastMove(gid, tbGame.getNumMoves() - tbGame.containsDoublePass() + 1);

        long toPid = tbGame.getCurrentPlayer(), fromPid = tbGame.getOpponent(toPid);
        DSGMessage message = noticeMessage(fromPid, toPid, "Dead stones",
                "Your dead stones suggestion was declined. \n\nGame continues. \n\n");
        try {
            dsgMessageStorer.createMessage(message, false);
        } catch (DSGMessageStoreException e) {
            e.printStackTrace();
        }
        notificationServer.sendMessageNotification("pente.org", message.getToPid(), message.getMid(), message.getSubject());
    }

    /** A server-generated game notice, exempt from the kid chat rule. */
    public static DSGMessage noticeMessage(long fromPid, long toPid, String subject, String body) {
        DSGMessage message = new DSGMessage();
        message.setFromPid(fromPid);
        message.setToPid(toPid);
        message.setSubject(subject);
        message.setBody(body);
        message.setCreationDate(new java.util.Date());
        message.setSystemNotice(true);
        return message;
    }

    public void hideGame(long gid, byte hiddenBy) {
        synchronized (cacheTbLock) {
            TBGame tbGame = getGame(gid);
            baseStorer.hideGame(gid, hiddenBy);
            tbGame.setHiddenBy(hiddenBy);
            persistSet(tbGame.getTbSet());
        }
    }


    public CacheTBStorer(TBGameStorer baseStorer,
                         DSGPlayerStorer dsgPlayerStorer, GameStorer gameStorer,
                         DSGMessageStorer dsgMessageStorer, CacheKOTHStorer kothStorer) {
        this.baseStorer = baseStorer;
        this.dsgPlayerStorer = dsgPlayerStorer;
        this.gameStorer = gameStorer;
        this.dsgMessageStorer = dsgMessageStorer;
        this.kothStorer = kothStorer;

        startTasks();
    }

    private void restartTasks() {
        stopTasks();
        startTasks();
    }

    private void startTasks() {

        tasksRunning = true;
        loadExpireSoonTimer = new Timer();
        loadExpireSoonTimer.scheduleAtFixedRate(
                new LoadExpireSoonRunnable(), 5000, 58 * 60 * 1000);
        checkTimeoutTimer = new Timer();
        checkTimeoutTimer.scheduleAtFixedRate(
                new TimeoutCheckRunnable(), 5000, 60000);
        stalePlayerTimer = new Timer();
        stalePlayerTimer.scheduleAtFixedRate(new RemoveStalePlayersInvitations(), 6000, 1000L * 60 * 60);

        endGameRunnable.reset();
        endGameThread = new Thread(endGameRunnable);
        endGameThread.start();
    }

    private void stopTasks() {
        // Signal in-flight tasks to bail before cancelling; cancel() alone does
        // not stop a task that is already executing.
        tasksRunning = false;
        if (loadExpireSoonTimer != null) {
            loadExpireSoonTimer.cancel();
            loadExpireSoonTimer.purge();
            loadExpireSoonTimer = null;
        }
        if (checkTimeoutTimer != null) {
            checkTimeoutTimer.cancel();
            checkTimeoutTimer.purge();
            checkTimeoutTimer = null;
        }
        if (stalePlayerTimer != null) {
            stalePlayerTimer.cancel();
            stalePlayerTimer.purge();
            stalePlayerTimer = null;
        }
        // cancel() does not interrupt a task already blocked in a JDBC socket
        // read (Connector/J 5.1 uses classic java.io streams, so Thread.interrupt()
        // cannot unblock it either), so wait (bounded) for any in-flight task to
        // finish. Once it returns, the already-cancelled Timer thread goes idle and
        // dies before Tomcat's clearReferencesThreads check runs on hot reload.
        // Exits immediately in the common case (no task running); we never block
        // shutdown indefinitely. A rare expiry scan still blocked in a read past
        // the bound may briefly linger as a Timer thread — accepted tradeoff.
        long drainDeadline = System.currentTimeMillis() + 5000;
        while (activeTaskCount.get() > 0 && System.currentTimeMillis() < drainDeadline) {
            try {
                Thread.sleep(50);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        if (endGameThread != null && endGameRunnable != null) {
            endGameRunnable.kill();
            endGameThread.interrupt();
        }
    }


    public void destroy() {
        log4j.debug("CacheTBStorer.destroy()");

        stopTasks();
    }


    private class RemoveStalePlayersInvitations extends TimerTask {

        private static final int DELAY = 60;

        public String getName() {
            return "TB-RemoveStalePlayersInvitations";
        }

        public void run() {

            if (!tasksRunning) {
                return;
            }
            activeTaskCount.incrementAndGet();
            try {
            log4j.debug(getName() + " run");
            long now = System.currentTimeMillis();
            long oneWeekAgo = now -
                    1000L * 60 * 60 * 24 * 5;
            Date oneWeekAgoDate = new Date(oneWeekAgo);
            List<TBSet> sets = getWaitingSets();
            log4j.debug(getName() + " loaded " + sets.size() + " sets");
            synchronized (cacheTbLock) {
                for (TBSet s : sets) {
                    if (s.isWaitingSet()) {
                        if (s.getInviteePid() == 0) {
                            try {
                                DSGPlayerData playerData = dsgPlayerStorer.loadPlayer(s.getInviterPid());
                                if (playerData.getLastLoginDate().before(oneWeekAgoDate)) {
                                    try {
                                        cancelSet(s);
                                    } catch (TBStoreException tse) {
                                        log4j.error("Error canceling set RemoveStalePlayersInvitations", tse);
                                    }
                                }
                            } catch (DSGPlayerStoreException e) {
                                e.printStackTrace();
                            }
                        }
                    }
                }
            }
            } finally {
                activeTaskCount.decrementAndGet();
            }
        }
    }


    // algorithm - load games that expire soon thread
    // goal, ensure all games that will expire, are in cache prior to check to
    // thread looking at them
    //
    // do forever
    //  synch (lock)
    //    check if server stilling running, if not, die
    //  end synch
    //  games = baseStorer.loadGamesExpiringBefore(1 hr from now)
    //  synch (lock)
    //    for each game loaded  from db
    //      if db.game.lastMoveDate <= cache.game.lastMoveDate
    //        do nothing, local copy just updated
    //      else
    //        update local cache
    //  end synch
    //
    //  sleep (less than 1 hr, but how much??)
    //
    private class LoadExpireSoonRunnable extends TimerTask {

        private static final int DELAY = 60;

        public String getName() {
            return "TB-LoadExpireSoon";
        }

        public void run() {

            if (!tasksRunning) {
                return;
            }
            activeTaskCount.incrementAndGet();
            try {
            log4j.debug(getName() + " run");
            try {
                long now = System.currentTimeMillis();
                long hourFromNow = now +
                        1000 * 60 * DELAY;
                Date d = new Date(hourFromNow);
                log4j.debug(getName() + " load games expiring before " +
                        dateFormat.format(d));
                List<TBSet> sets = baseStorer.loadGamesExpiringBefore(d);
                log4j.debug(getName() + " loaded " + sets.size() + " sets");
                for (TBSet s : sets) {
                    boolean cached = pente_cache.hexists(RedisConnectionManager.SID_TO_TB_SET, s.getSetId());
                    log4j.debug(getName() + " examine set " + s.getSetId());
                    if (!cached) {
                        cacheSet(s);
                        log4j.debug(getName() + " cache set");
                    }
                }

            } catch (TBStoreException tse) {
                // Suppress the error log during shutdown: logging here would run
                // through the stopped webapp classloader (IllegalStateException)
                // and keep this Timer thread alive past the reload.
                if (tasksRunning) {
                    log4j.error("Error loading games to expire soon", tse);
                }
                // try again soon, don't wait full hour?
            }
            } finally {
                activeTaskCount.decrementAndGet();
            }
        }
    }

    // algorithm - check timeout thread
    // do forever
    //   synch (lock)
    //     check if server still running, if not, die
    //     for (int i = 0; i < games.size(); i++
    //       get currenttime in millis
    //       if game[i].timeouttime < currenttime
    //         change state of game to complete, end game in cache
    //         queue game to endgame thread for storing to db
    //       else break;
    //   end synch
    //
    //   sleep one minute
    //

    private class TimeoutCheckRunnable extends TimerTask {

        public String getName() {
            return "TB-TimeoutCheck";
        }

        public void run() {
            if (!tasksRunning) {
                return;
            }
            activeTaskCount.incrementAndGet();
            try {
            log4j.debug(getName() + " run");

            List<TBGame> gs = getGames();

            // this should probably be synced, and also
            // only look at games in sorted order until you find one that
            // is inactive or has NOT timed out
            long now = System.currentTimeMillis();

            Collections.sort(gs, (o1, o2) -> (int) (o1.getGid() - o2.getGid()));

            for (TBGame t : gs) {

                // stop issuing further DB queries once a reload has begun
                if (!tasksRunning) {
                    break;
                }
                if (t.getState() == TBGame.STATE_ACTIVE &&
                        t.getTimeoutDate() != null &&
                        t.getTimeoutDate().getTime() < now) {
                    try {
                        TBSet tSet = baseStorer.loadSetByGid(t.getGid());
                        if (tSet.isTwoGameSet()) {
                            TBGame otherGame = tSet.getOtherGame(t.getGid());
                            if (otherGame != null) {
                                if (otherGame.getState() == TBGame.STATE_ACTIVE
                                        && otherGame.getTimeoutDate() != null
                                        && otherGame.getTimeoutDate().getTime() < now
                                        && t.getGid() < otherGame.getGid()) {
                                    boolean found = false;
                                    for (TBGame g : gs) {
                                        if (g.getGid() == otherGame.getGid()) {
                                            found = true;
                                            break;
                                        }
                                    }
                                    if (found) {
                                        continue;
                                    }
                                }
                            }
                        }
                    } catch (TBStoreException dpse) {
                        log4j.error("TimeoutCheckRunnable: Error getting other game for " + t.getGid(), dpse);
                    }
                    log4j.debug("game t/o, " + t.getGid());
                    long cp = t.getCurrentPlayer();
                    boolean useVacation = true;
                    try {
                        if (getEventId(t.getGame()) != t.getEventId()) {
                            Tourney tourney = tourneyStorer.getTourney(t.getEventId());
                            if (tourney != null) {
                                int maxExtraDays = tourney.getIncrementalTime();
                                if (maxExtraDays == 0) {
                                    useVacation = false;
                                }
                            }

                        }
                    } catch (Throwable throwable) {
                        throwable.printStackTrace();
                    }
                    try {
                        log4j.debug("game t/o, " + t.getGid() + " check floating vacationDays for " + cp);


                        if (useVacation) {
                            Date newTimeOutDate = newTimeout(cp);
                            if (newTimeOutDate != null) {
                                DSGPlayerData playerData = dsgPlayerStorer.loadPlayer(cp);
                                int weekend[] = new int[]{7, 1}; //sat/sun default
                                try {
                                    // get wk1, wk2 for player whose turn it now is
                                    List<DSGPlayerPreference> l = dsgPlayerStorer.loadPlayerPreferences(cp);
                                    for (Iterator<DSGPlayerPreference> it = l.iterator(); it.hasNext(); ) {
                                        DSGPlayerPreference p = it.next();
                                        if (p.getName().equals("weekend")) {
                                            weekend = (int[]) p.getValue();
                                        }
                                    }
                                } catch (DSGPlayerStoreException dpse) {
                                    log4j.error("TimeoutCheckRunnable: Error getting weekend for player " +
                                            cp + ", game=" + t.getGid(), dpse);
                                }
                                Calendar newTimeout = Calendar.getInstance();
                                newTimeout.setTime(newTimeOutDate);
                                TimeZone tz = TimeZone.getTimeZone(playerData.getTimezone());
                                if (tz != null) {
                                    newTimeout.setTimeZone(tz);
                                }
                                if ((newTimeout.get(Calendar.DAY_OF_WEEK) == weekend[0]) || (newTimeout.get(Calendar.DAY_OF_WEEK) == weekend[1])) {
                                    newTimeout.add(Calendar.DATE, 1);
                                    newTimeout.set(Calendar.HOUR_OF_DAY, 0);
                                    newTimeout.set(Calendar.MINUTE, 0);
                                    newTimeout.set(Calendar.SECOND, 0);
                                }
                                if ((newTimeout.get(Calendar.DAY_OF_WEEK) == weekend[0]) || (newTimeout.get(Calendar.DAY_OF_WEEK) == weekend[1])) {
                                    newTimeout.add(Calendar.DATE, 1);
                                    newTimeout.set(Calendar.HOUR_OF_DAY, 0);
                                    newTimeout.set(Calendar.MINUTE, 0);
                                    newTimeout.set(Calendar.SECOND, 0);
                                }

                                t.setTimeoutDate(newTimeout.getTime());
                                updateGameAfterMove(t);
                                continue;
                            }
                        }
                    } catch (DSGPlayerStoreException e) {
                        log4j.debug("TimeoutCheckRunnable, DSGPlayerStoreException " + e);
                    } catch (TBStoreException e) {
                        log4j.debug("TimeoutCheckRunnable, TBStoreException " + e);
                    } catch (Throwable e) {
                        log4j.debug("TimeoutCheckRunnable, Throwable " + e);
                    }

                    //keep around for viewing through profile
                    //uncacheGameForPlayer(t);

                    try {
                        long nowCheck = System.currentTimeMillis();
                        TBGame fresh;
                        boolean doEnd = false;
                        synchronized (cacheTbLock) {
                            fresh = loadGame(t.getGid());
                            // Defense-in-depth: never time out a game before the player
                            // has actually had their raw allotment. lastMoveDate +
                            // daysPerMove (calendar days) is a strict LOWER BOUND on the
                            // real deadline (weekends/vacation only push it later), so if
                            // now hasn't reached it the timeoutDate must be stale/wrong.
                            boolean pastFloor = fresh != null
                                    && fresh.getLastMoveDate() != null
                                    && nowCheck >= fresh.getLastMoveDate().getTime()
                                        + (long) fresh.getDaysPerMove() * 86400000L;
                            if (fresh != null
                                    && fresh.getState() == TBGame.STATE_ACTIVE
                                    && fresh.getTimeoutDate() != null
                                    && fresh.getTimeoutDate().getTime() < nowCheck
                                    && pastFloor) {
                                fresh.timeout();
                                boolean timeoutDraw = false;
                                if (fresh.getGame() == GridStateFactory.TB_RENJU) {
                                    // Renju: a timeout is a draw when the beneficiary
                                    // (opponent of the player who ran out of time) has no
                                    // remaining winning chances (Task 4). reconstruct reads
                                    // only placed stones; passes place none.
                                    RenjuState rs = RenjuState.reconstruct(
                                            fresh, fresh.getRenjuSwaps(), fresh.getRenjuOffers());
                                    timeoutDraw = !RenjuTimeoutDrawEvaluator.opponentCanWin(
                                            rs, 3 - rs.getCurrentPlayer());
                                }
                                if (timeoutDraw) {
                                    fresh.setWinner(0);   // 'T' state + winner 0 derives isDraw() (Task 8)
                                    fresh.setDraw(true);
                                } else {
                                    int seat = fresh.getPlayerSeat(fresh.getCurrentPlayer());
                                    fresh.setWinner(3 - seat);
                                }
                                persistSet(fresh.getTbSet());
                                doEnd = true;
                            } else if (fresh != null
                                    && fresh.getState() == TBGame.STATE_ACTIVE
                                    && fresh.getTimeoutDate() != null
                                    && fresh.getTimeoutDate().getTime() < nowCheck
                                    && !pastFloor) {
                                log4j.warn("TimeoutCheckRunnable: SKIP premature timeout for "
                                        + fresh.getGid() + " timeoutDate=" + fresh.getTimeoutDate()
                                        + " lastMoveDate=" + fresh.getLastMoveDate()
                                        + " daysPerMove=" + fresh.getDaysPerMove());
                            }
                        }
                        if (doEnd) {
                            endGameRunnable.endGame(fresh, EndGameRunnable.Data.REASON_TO);
                        }
                    } catch (TBStoreException e) {
                        log4j.error("TimeoutCheckRunnable: Error ending timed-out game " + t.getGid(), e);
                    }
                }
            }
            } finally {
                activeTaskCount.decrementAndGet();
            }
        }
    }


    private synchronized Date newTimeout(long pid) {
        TBVacation vacation = getTBVacation(pid);
        if (vacation != null) {
            Date lastPinched = vacation.getLastPinched();
            Date oneHourAgo = new Date(System.currentTimeMillis() - 3600L * 1000);
            if (lastPinched != null && oneHourAgo.before(lastPinched)) {
                return new Date(lastPinched.getTime() + 3600L * 1000);
            } else {
                int hoursLeft = vacation.getHoursLeft();
                if (hoursLeft > 0) {
                    if (hoursLeft - 1 == 24) {
                        DSGMessage message = new DSGMessage();
                        message.setFromPid(23000000016237L);
                        message.setToPid(pid);
                        message.setSubject("24 hours of vacation left");
                        message.setBody("The gameServer informs you that you only have 24 hours of vacation time left for this year." +
                                " Once these are depleted, timeouts for turn-based games become hard deadlines.\n \n " +
                                "You can purchase additional vacation days at https://www.pente.org/gameServer/subscriptions \n\n");
                        message.setCreationDate(new java.util.Date());
                        try {
                            dsgMessageStorer.createMessage(message, false);
                        } catch (DSGMessageStoreException e) {
                            e.printStackTrace();
                        }
                        notificationServer.sendMessageNotification("rainwolf", message.getToPid(), message.getMid(), message.getSubject());
                    }
                    lastPinched = new Date();
                    vacation.setLastPinched(lastPinched);
                    vacation.setHoursLeft(hoursLeft - 1);
                    storeTBVacation(pid, vacation);
                    return new Date(System.currentTimeMillis() + 3600L * 1000);
                }
            }
        }
        return null;
    }

    public void storeTBVacation(long pid, TBVacation vacation) {
        ((MySQLTBGameStorer) baseStorer).storeTBVacation(pid, vacation);
        pente_cache.hput(RedisConnectionManager.PID_TO_TB_VACATION, pid, vacation);
    }

    public synchronized TBVacation getTBVacation(long pid) {
        TBVacation vacation = pente_cache.hget(RedisConnectionManager.PID_TO_TB_VACATION, pid);
        if (vacation == null) {
            vacation = baseStorer.getTBVacation(pid);
            pente_cache.hput(RedisConnectionManager.PID_TO_TB_VACATION, pid, vacation);
        } else if (vacation.getLastPinched() != null) {
            Calendar now = Calendar.getInstance();
            int currentYear = now.get(Calendar.YEAR);
            Calendar storedLastPinch = Calendar.getInstance();
            storedLastPinch.setTime(vacation.getLastPinched());
            int lastPinchYear = storedLastPinch.get(Calendar.YEAR);
            if (currentYear != lastPinchYear) {
                vacation.setHoursLeft(MySQLTBGameStorer.FLOATINGVACATIONDAYS * 24);
                vacation.setLastPinched(now.getTime());
                storeTBVacation(pid, vacation);
            }
        }
        return vacation;
    }

    public synchronized void addExtraTBVacationDays(long pid, int extraDays) {
        TBVacation vacation = getTBVacation(pid);
        if (vacation != null) {
            normaliseForExtraDays(vacation, System.currentTimeMillis());
            int hoursLeft = vacation.getHoursLeft();
            vacation.setHoursLeft(hoursLeft + 24 * extraDays);
            storeTBVacation(pid, vacation);
        }
    }

    /**
     * Adds days, or takes them back when negative (never below zero). Unlike addExtraTBVacationDays it reads the
     * database, not the cache, and throws when the change was not stored.
     */
    public synchronized void changeTBVacationDays(long pid, int days) throws TBStoreException {
        MySQLTBGameStorer db = (MySQLTBGameStorer) baseStorer;
        try {
            TBVacation vacation = db.readTBVacation(pid);
            normaliseForExtraDays(vacation, System.currentTimeMillis());
            vacation.setHoursLeft(Math.max(0, vacation.getHoursLeft() + 24 * days));
            try {
                db.writeTBVacation(pid, vacation);
            } catch (SQLException e) {
                // the row may have been written before the connection broke: a retry would then change it twice
                TBVacation stored = db.readTBVacation(pid);
                if (stored.getHoursLeft() != vacation.getHoursLeft() || stored.getLastPinched() == null) {
                    throw e;
                }
            }
            pente_cache.hput(RedisConnectionManager.PID_TO_TB_VACATION, pid, vacation);
        } catch (SQLException e) {
            throw new TBStoreException("changing vacation days of " + pid + " failed", e);
        }
    }

    /**
     * Before extra days are added: a record with no lastPinched (no tb_emergency_time row, which
     * storeTBVacation cannot write) or from another year (which the next cache-hit getTBVacation resets,
     * wiping the extra days) starts from this year's allowance with lastPinched at 1 January 00:00 of this
     * year, so it is kept this year and the next pinch is not blocked. A record from this year is untouched.
     */
    public static void normaliseForExtraDays(TBVacation vacation, long nowMs) {
        Calendar now = Calendar.getInstance();
        now.setTimeInMillis(nowMs);
        int currentYear = now.get(Calendar.YEAR);
        if (vacation.getLastPinched() != null) {
            Calendar lastPinch = Calendar.getInstance();
            lastPinch.setTime(vacation.getLastPinched());
            if (lastPinch.get(Calendar.YEAR) == currentYear) {
                return;
            }
        }
        Calendar januaryFirst = Calendar.getInstance();
        januaryFirst.clear();
        januaryFirst.set(currentYear, Calendar.JANUARY, 1, 0, 0, 0);
        vacation.setHoursLeft(MySQLTBGameStorer.FLOATINGVACATIONDAYS * 24);
        vacation.setLastPinched(januaryFirst.getTime());
    }

    // algorithm - end game thread (just offloads updating ended games to db)
    // do forever
    //   synch (lock)
    //     check if server still running, if not, die
    //   end synch
    //   end game in base storer
    private class EndGameRunnable implements Runnable {

        class Data {
            public static final int REASON_WIN = 1;
            public static final int REASON_TO = 2;
            public static final int REASON_RESIGN = 3;
            public static final int REASON_DRAW = 4;
            TBGame game;
            int reason;

            public Data(TBGame game, int reason) {
                this.game = game;
                this.reason = reason;
            }
        }

        public String getName() {
            return "TB-EndGame";
        }

        private volatile boolean alive = true;
        private SynchronizedQueue queue = new SynchronizedQueue();

        public void endGame(TBGame game, int reason) {
            log4j.debug("EndGameRunnable.endGame(" + game.getGid() + ", " +
                    reason + ")");
            queue.add(new Data(game, reason));
        }

        public String toString() {
            return getName() + " queue.size()=" + queue;
        }


        public void kill() {
            alive = false;
        }

        public void reset() {
            alive = true;
        }

        public void run() {

            while (alive) {
                log4j.debug(getName() + " run");
                Data data = null;

                try {
                    data = (Data) queue.remove();
                    log4j.debug("end game " + data.game.getGid());

                    cacheStats.incrementGamesCompleted();

                    // store tb game
                    baseStorer.endGame(data.game);

                    TBSet set = data.game.getTbSet();
                    if (set.isCompleted()) {
                        set.setState(TBSet.STATE_COMPLETED);
                        set.setCompletionDate(new Date());
                        // Persist the set's terminal COMPLETED state to Redis;
                        // otherwise the cached set lingers as stale ACTIVE.
                        synchronized (cacheTbLock) {
                            persistSet(set);
                        }
                        baseStorer.endSet(set);
                    }

                    // store game in DSG game db, and update DSG ratings
                    storeGameDSG(data, set);

                    notifyGameEnded(data.game);

                } catch (InterruptedException e) {
                    // no action, if killed thread will see in next loop
                    log4j.error(getName() + " Interrupted, " + (
                            (data == null) ? "ok" : " processing " + data.game.getGid()));
                } catch (TBStoreException tse) {
                    // just log error, not sure what else can do
                    if (data != null) {
                        log4j.error("Error ending game " + data.game.getGid(), tse);
                    }
                    log4j.error("Error ending game", tse);
                } catch (Throwable t) {
                    log4j.error("Unknown error ending game", t);
                }
            }
        }

        public void storeGameDSG(Data data, TBSet set) {

            TBGame game = data.game;
            try {

                if (game.getPlayer1Pid() == 23000000020606L || game.getPlayer2Pid() == 23000000020606L) {
                    long pid = 0;
                    if (game.getPlayer1Pid() == 23000000020606L) {
                        pid = game.getPlayer2Pid();
                    } else {
                        pid = game.getPlayer1Pid();
                    }

                    String subject = "", body = "";
                    if (game.getWinner() == 1) {
                        if (pid == game.getPlayer2Pid()) {
                            subject = "You lost";
                        } else {
                            subject = "You won";
                        }
                    } else {
                        if (pid == game.getPlayer2Pid()) {
                            subject = "You won";
                        } else {
                            subject = "You lost";
                        }
                    }
                    body = subject + " your game of " + GridStateFactory.getGameName(game.getGame()) + " against computer." +
                            "\n\nYou can temporarily review your game at http://www.pente.org/gameServer/tb/game?command=load&gid=" +
                            game.getGid() + " \n ";

                    DSGMessage message = new DSGMessage();
                    message.setFromPid(23000000020606L);
                    message.setToPid(pid);
                    message.setSubject(subject);
                    message.setBody(body);
                    message.setCreationDate(new java.util.Date());
                    dsgMessageStorer.createMessage(message, false);

                    return;
                }

                GameData gameData = new DefaultGameData();
                gameData.setGameID(game.getGid());
                gameData.setDate(game.getCompletionDate());
                gameData.setGame(GridStateFactory.getGameName(game.getGame()));
                gameData.setSite("Pente.org");
                gameData.setEvent("Turn-based Game");
                if (game.getEventId() != getEventId(game.getGame())) {
                    if (game.getEventId() != kothStorer.getEventId(game.getGame())) {
                        for (Tourney t : tourneyStorer.getCurrentTournies()) {
                            if (t.getEventID() == game.getEventId()) {
                                Tourney tourney = tourneyStorer.getTourney(t.getEventID());
                                gameData.setEvent(tourney.getName());
                                TourneyMatch tourneyMatch = tourneyStorer.getUnplayedMatch(game.getPlayer1Pid(), game.getPlayer2Pid(), game.getEventId());
                                if (tourneyMatch == null) {
                                    tourneyMatch = tourneyStorer.getUnplayedMatch(game.getPlayer2Pid(), game.getPlayer1Pid(), game.getEventId());
                                }
                                if (tourneyMatch != null) {
                                    gameData.setRound(tourneyMatch.getRound() + "");
                                    gameData.setSection(tourneyMatch.getSection() + "");
                                }
                                break;
                            }
                        }
                    }
                }
                gameData.setInitialTime(game.getDaysPerMove());
                gameData.setRated(game.isRated());
                gameData.setTimed(true);
                gameData.setPrivateGame(set.isPrivateGame());

                if (game.getState() == TBGame.STATE_COMPLETED_TO) {
                    gameData.setStatus(GameData.STATUS_TIMEOUT);
                }

                DSGPlayerData player1 = null;
                DSGPlayerData player2 = null;

                player1 = dsgPlayerStorer.loadPlayer(
                        game.getPlayer1Pid());

                DSGPlayerGameData p1Data =
                        player1.getPlayerGameData(game.getGame());

                PlayerData p1 = new DefaultPlayerData();
                p1.setType(PlayerData.HUMAN);
                p1.setRating((int) p1Data.getRating());
                p1.setUserIDName(player1.getName());
                p1.setUserID(player1.getPlayerID());
                gameData.setPlayer1Data(p1);

                player2 = dsgPlayerStorer.loadPlayer(
                        game.getPlayer2Pid());

                DSGPlayerGameData p2Data =
                        player2.getPlayerGameData(game.getGame());
                PlayerData p2 = new DefaultPlayerData();
                p2.setType(PlayerData.HUMAN);
                p2.setRating((int) p2Data.getRating());
                p2.setUserIDName(player2.getName());
                p2.setUserID(player2.getPlayerID());
                gameData.setPlayer2Data(p2);


                gameData.setWinner(game.getWinner());

                if (game.getGame() == GridStateFactory.TB_DPENTE ||
                        game.getGame() == GridStateFactory.TB_DKERYO ||
                        game.getGame() == GridStateFactory.TB_SWAP2PENTE ||
                        game.getGame() == GridStateFactory.TB_SWAP2KERYO) {
                    gameData.setSwapped(game.didDPenteSwap());
                }
                if (game.getGame() == GridStateFactory.TB_SWAP2PENTE ||
                        game.getGame() == GridStateFactory.TB_SWAP2KERYO) {
                    gameData.setSwap2Pass(game.didSwap2Pass());
                }
                if (game.getGame() == GridStateFactory.TB_RENJU) {
                    gameData.setRenjuSwaps(game.getRenjuSwaps());
                    gameData.setRenjuOffers(game.getRenjuOffers());
                }

                for (int i = 0; i < game.getNumMoves(); i++) {
                    gameData.addMove(game.getMove(i));
                }

                (new Thread(() -> {
                    try {
                        gameStorer.storeGame(gameData);
                    } catch (Exception e) {
                        log4j.error("CacheTBStorer, problem storing in DB.", e);
                    }
                })).start();


                // update player ratings
                DSGPlayerData winnerData = null;
                DSGPlayerData loserData = null;
                if (game.isDraw()) {
                    if (set.isCompleted() && set.getWinnerPid() == player1.getPlayerID()) {
                        winnerData = player1;
                        loserData = player2;
                    }
                    //either set is not complete
                    //or     set is a draw
                    //or     set is a win for p2
                    else {
                        winnerData = player2;
                        loserData = player1;
                    }
                } else {
                    if (game.getWinner() == 1) {
                        winnerData = player1;
                        loserData = player2;
                    } else {
                        winnerData = player2;
                        loserData = player1;
                    }
                }

                // track before/after ratings for message
                double ratings[] = new double[4];
                ratings[0] = winnerData.getPlayerGameData(game.getGame()).getRating();
                ratings[2] = loserData.getPlayerGameData(game.getGame()).getRating();

                if (set.isCompleted() && game.isRated()) {
                    double k = (game.getGame() == GridStateFactory.TB_GO ||
                            game.getGame() == GridStateFactory.TB_GO13 ||
                            game.getGame() == GridStateFactory.TB_GO9 ||
                            game.getGame() == GridStateFactory.TB_RENJU) ? 32 : 64;
                    GameOverUtilities.updateGameData(dsgPlayerStorer, winnerData,
                            winnerData.getPlayerGameData(game.getGame(), false),
                            loserData,
                            loserData.getPlayerGameData(game.getGame(), false),
                            set.isDraw(), k);
                }
                ratings[1] = winnerData.getPlayerGameData(game.getGame()).getRating();
                ratings[3] = loserData.getPlayerGameData(game.getGame()).getRating();

                // send out text message
                String winText = "Congratulations!, You won your " +
                        GridStateFactory.getGameName(game.getGame()) +
                        " game against " + loserData.getName();

                String lossText = "You lost your " +
                        GridStateFactory.getGameName(game.getGame()) +
                        " game against " + winnerData.getName();

                String drawText = "Your " +
                        GridStateFactory.getGameName(game.getGame()) +
                        " game - " + player1.getName() + " vs. " + player2.getName() +
                        " has ended in a draw";
                String drawGameWinSetText = drawText;
                String drawGameLoseSetText = drawText;

                if (set.isTwoGameSet()) {
                    if (set.isCompleted()) {
                        if (set.isDraw()) {
                            winText += " and the set is a draw";
                            lossText += " and the set is a draw";
                            drawGameWinSetText += " and the set is a draw";
                            drawGameLoseSetText += " and the set is a draw";
                        } else {
                            winText += " and you won the set";
                            drawGameWinSetText += " and you won the set";
                            lossText += " and you lost the set";
                            drawGameLoseSetText += " and you lost the set";
                        }
                    }
                }


                winText += ".\n" + "You can view your game at http://www.pente.org/gameServer/viewLiveGame?mobile&g=" + game.getGid();
                if (set.isTwoGameSet()) {
                    if (set.isCompleted()) {
                        winText += "\n or invite " + loserData.getName() +
                                " for another game of " + GridStateFactory.getGameName(game.getGame()) + " with the following link: http://www.pente.org/gameServer/tb/new.jsp?game=" +
                                game.getGame() + "&invitee=" + loserData.getName();
                    }
                }
                lossText += ".\n" + "You can view your game at http://www.pente.org/gameServer/viewLiveGame?mobile&g=" + game.getGid();
                if (set.isTwoGameSet()) {
                    if (set.isCompleted()) {
                        lossText += "\n or invite " + winnerData.getName() +
                                " for another game of " + GridStateFactory.getGameName(game.getGame()) + " with the following link: http://www.pente.org/gameServer/tb/new.jsp?game=" +
                                game.getGame() + "&invitee=" + winnerData.getName();
                    }
                }
                drawGameWinSetText += ".\n" + "You can view your game at http://www.pente.org/gameServer/viewLiveGame?g=" + game.getGid();
                if (set.isTwoGameSet()) {
                    if (set.isCompleted()) {
                        drawGameWinSetText += "\n or invite " + loserData.getName() +
                                " for another game of " + GridStateFactory.getGameName(game.getGame()) + " with the following link: http://www.pente.org/gameServer/tb/new.jsp?game=" +
                                game.getGame() + "&invitee=" + loserData.getName();
                    }
                }
                drawGameLoseSetText += ".\n" + "You can view your game at http://www.pente.org/gameServer/viewLiveGame?g=" + game.getGid();
                if (set.isTwoGameSet()) {
                    if (set.isCompleted()) {
                        drawGameLoseSetText += "\n or invite " + winnerData.getName() +
                                " for another game of " + GridStateFactory.getGameName(game.getGame()) + " with the following link: http://www.pente.org/gameServer/tb/new.jsp?game=" +
                                game.getGame() + "&invitee=" + winnerData.getName();
                    }
                }


                if (data.reason == Data.REASON_RESIGN) {
                    winText += "\n\n" + loserData.getName() + " has resigned.";
                    lossText += "\n\nYou resigned to " +
                            winnerData.getName() + ".";

                    //get last message from player who resigned if any and put
                    // at beginning
                    TBMessage m = game.getMessage(game.getNumMoves());
                    if (m != null && m.getPid() == loserData.getPlayerID()) {
                        winText = m.getMessage() + "\n\n" + winText;
                    }
                } else if (data.reason == Data.REASON_TO) {
                    winText += "\n\n" + loserData.getName() + " ran out of time.";
                    lossText += "\n\nYou ran out of time.";
                } else if (data.reason == Data.REASON_WIN) {

                    //get last message from winner if any and put at beginning
                    TBMessage m = game.getMessage(game.getNumMoves());
                    if (m != null) {
                        lossText = m.getMessage() + "\n\n" + lossText;
                        drawGameLoseSetText = m.getMessage() + "\n\n" + drawGameLoseSetText;
                    }
                } else if (data.reason == Data.REASON_DRAW) {
                    // Mutually-agreed / double-pass / board-full draw: no win/loss/
                    // timeout/resign suffix. The draw subject and body are already
                    // selected via game.isDraw() below (winSubj/loseSubj and the
                    // drawGameWinSetText/drawGameLoseSetText bodies).
                }

                if (game.isRated()) {
                    if (set.isCompleted()) {
                        // append ratings change (even if a draw)
                        String ratingsChange =
                                winnerData.getName() + "'s rating change: " +
                                        Math.round(ratings[0]) + " - " +
                                        Math.round(ratings[1]) + "\n" +
                                        loserData.getName() + "'s rating change: " +
                                        Math.round(ratings[2]) + " - " +
                                        Math.round(ratings[3]);
                        winText += "\n\n" + ratingsChange;
                        lossText += "\n\n" + ratingsChange;
                        drawGameWinSetText += "\n\n" + ratingsChange;
                        drawGameLoseSetText += "\n\n" + ratingsChange;
                    } else {
                        String setMsg = "This set is not complete yet, once the " +
                                "other game is completed your rating will be updated.";

                        winText += "\n\n" + setMsg;
                        lossText += "\n\n" + setMsg;
                        drawGameWinSetText += "\n\n" + setMsg;
                        drawGameLoseSetText += "\n\n" + setMsg;
                    }
                } else {
                    winText += " \n \n ";
                    lossText += "\n \n ";
                }

                String winSubj = game.isDraw() ? "It's a Draw" : "Congratulations, you won!";
                String loseSubj = game.isDraw() ? "It's a Draw" : "You lost";
                String aWinText = game.isDraw() ? drawGameWinSetText : winText;
                String aLossText = game.isDraw() ? drawGameLoseSetText : lossText;

                DSGMessage winMessage = noticeMessage(loserData.getPlayerID(),
                        winnerData.getPlayerID(), winSubj, aWinText);
                try {
                    dsgMessageStorer.createMessage(winMessage, false);
                } catch (DSGMessageStoreException e) {
                    log4j.error("CacheTBStorer, problem storing win message for game " +
                            game.getGid(), e);
                }

                DSGMessage loseMessage = noticeMessage(winnerData.getPlayerID(),
                        loserData.getPlayerID(), loseSubj, aLossText);
                try {
                    dsgMessageStorer.createMessage(loseMessage, false);
                } catch (DSGMessageStoreException e) {
                    log4j.error("CacheTBStorer, problem storing lose message for game " +
                            game.getGid(), e);
                }

                if (game.getEventId() == kothStorer.getEventId(game.getGame())) {
                    if (set.isCompleted() && game.isRated() && !set.isDraw()) {
                        kothStorer.movePlayersUpDown(game.getGame(), winnerData.getPlayerID(), loserData.getPlayerID());
                    }
                    kothStorer.updatePlayerLastGameDate(game.getGame(), winnerData.getPlayerID());
                    kothStorer.updatePlayerLastGameDate(game.getGame(), loserData.getPlayerID());
                } else if (game.getEventId() != getEventId(game.getGame())) {
                    TourneyMatch tourneyMatch = tourneyStorer.getUnplayedMatch(
                            game.getOriginalPlayer1Pid(), game.getOriginalPlayer2Pid(), game.getEventId());
                    if (tourneyMatch != null) {
                        tourneyMatch.setGid(game.getGid());
                        tourneyMatch.setResult(tourneyResult(game));
                        tourneyStorer.updateMatch(tourneyMatch);
                        // return;
                    }
                }


            } catch (Throwable t) {
                log4j.error("CacheTBStorer, problem storing at DSG.", t);
            }
        }
    }

    /**
     * Maps a finished TB game to a TourneyMatch result code. A draw must become
     * RESULT_TIE — raw getWinner() is 0 for draws, which collides with
     * RESULT_UNFINISHED and would leave the match permanently "unplayed".
     * Winners are flipped when the game's seats were swapped, because tourney
     * matches are stored in original-seat orientation.
     */
    public static int tourneyResult(TBGame game) {
        if (game.isDraw()) {
            return TourneyMatch.RESULT_TIE;
        }
        int winner = game.getWinner();
        if (game.seatsSwapped() && winner != 0) {
            winner = 3 - winner;
        }
        return winner;
    }

    /** THE write primitive: persist a set as the single source of truth and
     *  refresh its gid->sid index entries. Call inside synchronized(cacheTbLock). */
    private void persistSet(TBSet set) {
        if (set == null) return;
        pente_cache.hput(RedisConnectionManager.SID_TO_TB_SET, set.getSetId(), set);
        for (TBGame g : set.getGames()) {
            if (g != null) {
                pente_cache.hput(RedisConnectionManager.GID_TO_SID, g.getGid(), set.getSetId());
            }
        }
    }

    /**
     * Add a set to a player's index, but never seed a partial index for a player
     * who has not been (and is not currently being) loaded.
     *
     * In loadSets(), a null PID_TO_TB_SET_IDS entry is the "this player has never
     * been loaded this epoch" signal that triggers a full DB read. A side path
     * that touches a co-party of this set (the opponent of a createSet, the
     * accepter of an invite) must not turn that null into a one-element index, or
     * loadSets() would treat the cache as complete and return only this set — the
     * "all my games vanished except one or two" bug.
     *
     * Three cases, all under cacheTbLock:
     *  - index already present -> add the sid (keep the loaded list current);
     *  - a first-load is in flight for this pid (pidsLoading) -> buffer the sid in
     *    pendingPlayerIndexAdds so the bootstrap unions it in (the set may have
     *    committed after the bootstrap's DB snapshot was taken);
     *  - otherwise (truly unloaded) -> skip; the set is write-through to the DB
     *    and is picked up when the player is first loaded.
     */
    private void addSetToPlayerIndexIfLoaded(TBSet set, long pid) {
        if (pid == 0) return;
        synchronized (cacheTbLock) {
            HashSet<Long> sids = pente_cache.hget(RedisConnectionManager.PID_TO_TB_SET_IDS, pid);
            if (sids != null) {
                sids.add(set.getSetId());
                pente_cache.hput(RedisConnectionManager.PID_TO_TB_SET_IDS, pid, sids);
            } else if (pidsLoading.contains(pid)) {
                HashSet<Long> pend = pendingPlayerIndexAdds.get(pid);
                if (pend == null) {
                    pend = new HashSet<Long>();
                    pendingPlayerIndexAdds.put(pid, pend);
                }
                pend.add(set.getSetId());
            }
            // else: truly unloaded -> skip.
        }
    }

    /**
     * Remove a set from Redis and from both players' indexes and the waiting set.
     * Call under {@code synchronized (cacheTbLock)} so the plain hremoves and the
     * (self-locking) index removes apply as one atomic eviction.
     */
    private void evictSet(TBSet set) {
        pente_cache.hremove(RedisConnectionManager.SID_TO_TB_SET, set.getSetId());
        for (TBGame g : set.getGames()) {
            if (g != null) pente_cache.hremove(RedisConnectionManager.GID_TO_SID, g.getGid());
        }
        removeSetFromPlayerIndex(set.getSetId(), set.getPlayer1Pid());
        removeSetFromPlayerIndex(set.getSetId(), set.getPlayer2Pid());
        pente_cache.hremove(RedisConnectionManager.TB_WAITING_SET_IDS, set.getSetId());
    }

    private void removeSetFromPlayerIndex(long sid, long pid) {
        if (pid == 0) return;
        synchronized (cacheTbLock) {
            HashSet<Long> sids = pente_cache.hget(RedisConnectionManager.PID_TO_TB_SET_IDS, pid);
            if (sids != null) {
                sids.remove(sid);
                pente_cache.hput(RedisConnectionManager.PID_TO_TB_SET_IDS, pid, sids);
            }
            // Also drop it from any in-flight bootstrap buffer, and bump the
            // generation so a bootstrap that snapshotted this set before the
            // removal declines to publish it (no resurrection of a cancelled set).
            HashSet<Long> pend = pendingPlayerIndexAdds.get(pid);
            if (pend != null) pend.remove(sid);
            if (pidsLoading.contains(pid)) indexLoadGeneration++;
        }
    }

    private void cacheSet(TBSet set) {
        log4j.debug("CacheTBGameStorer.cacheSet(" + set.getSetId() + ")");
        cacheStats.incrementSetsCached();
        synchronized (cacheTbLock) {
            for (TBGame g : set.getGames()) {
                if (g != null) g.setTbSet(set);
            }
            persistSet(set);
        }
    }

    public int getEventId(int game) throws TBStoreException {
        log4j.debug("CacheTBStorer.getEventId(" + game + ")");

        Integer e = pente_cache.hget(RedisConnectionManager.EID_TO_TB_EID, game);
        if (e == null) {
            int eid = baseStorer.getEventId(game);
            pente_cache.hput(RedisConnectionManager.EID_TO_TB_EID, game, Integer.valueOf(eid));
            return eid;
        }
        return e.intValue();
    }

    public void createSet(TBSet set) throws TBStoreException {

        log4j.debug("CacheTBGameStorer.createSet()");

        set.setCreationDate(new Date());


        for (int i = 0; i < 2; i++) {
            TBGame game = set.getGames()[i];
            if (game == null) {
                continue;
            }
            if (game.getState() == TBGame.STATE_ACTIVE) {
                game.setLastMoveDate(new Date());
                game.setTimeoutDate(new Date());
            }
            createGame(game);
        }

        baseStorer.createSet(set);

        cacheSet(set);

        // update waiting games
        if (set.isWaitingSet()) {
            pente_cache.hput(RedisConnectionManager.TB_WAITING_SET_IDS, set.getSetId(), set.getSetId());
        }

        // Keep each player's index current if they are loaded (or buffer it if a
        // first-load is in flight); never seed an unloaded player.
        // addSetToPlayerIndexIfLoaded serializes the read-modify-write on
        // cacheTbLock internally.
        addSetToPlayerIndexIfLoaded(set, set.getPlayer1Pid());
        addSetToPlayerIndexIfLoaded(set, set.getPlayer2Pid());

        // tourney games are started automatically
        if (set.getState() == TBSet.STATE_ACTIVE) {
            for (int i = 0; i < 2; i++) {
                TBGame game = set.getGames()[i];
                if (game == null) {
                    continue;
                }
                if (game.getGame() == GridStateFactory.TB_DPENTE ||
                        game.getGame() == GridStateFactory.TB_DKERYO ||
                        game.getGame() == GridStateFactory.TB_GO ||
                        game.getGame() == GridStateFactory.TB_GO9 ||
                        game.getGame() == GridStateFactory.TB_GO13 ||
                        game.getGame() == GridStateFactory.TB_SWAP2PENTE ||
                        game.getGame() == GridStateFactory.TB_SWAP2KERYO) {

                    long newTimeout = Utilities.calculateNewTimeout(
                            game, dsgPlayerStorer);
                    synchronized (cacheTbLock) {
                        game.setTimeoutDate(new Date(newTimeout));
                        persistSet(game.getTbSet());
                    }
                    baseStorer.updateGameAfterMove(game);
                    continue;
                }
                storeNewMove(game.getGid(), 0, GridStateFactory.getCenterMove(game.getGame()));

            }
        }
    }

    public TBSet loadSetByGid(long gid) throws TBStoreException {
        throw new UnsupportedOperationException("not supported");
    }

    public TBSet loadSet(long sid) throws TBStoreException {
        log4j.debug("CacheTBGameStorer.loadSet(" + sid + ")");
        cacheStats.incrementSetLoads();
        TBSet s = pente_cache.hget(RedisConnectionManager.SID_TO_TB_SET, sid);
        if (s == null) {
            s = baseStorer.loadSet(sid);
            if (s != null) cacheSet(s);
        } else {
            cacheStats.incrementSetLoadsCached();
        }
        return s;
    }

    public void createGame(TBGame game) throws TBStoreException {

        log4j.debug("CacheTBGameStorer.createGame()");

        cacheStats.incrementGamesCreated();

        if (game.getEventId() == 0) {
            game.setEventId(getEventId(game.getGame()));
        }
        game.setCreationDate(new Date());
        baseStorer.createGame(game);
    }

    public TBGame loadGame(long gid) throws TBStoreException {
        log4j.debug("CacheTBGameStorer.loadGame(" + gid + ")");
        cacheStats.incrementGameLoads();
        Long sid = pente_cache.hget(RedisConnectionManager.GID_TO_SID, gid);
        TBSet s = (sid == null) ? null
                : (TBSet) pente_cache.hget(RedisConnectionManager.SID_TO_TB_SET, sid);
        if (s == null) {
            s = baseStorer.loadSetByGid(gid);
            if (s != null) cacheSet(s);
        } else {
            cacheStats.incrementGameLoadsCached();
        }
        return s == null ? null : s.getGame(gid);
    }

    public List<TBSet> loadGamesExpiringBefore(Date date)
            throws TBStoreException {
        throw new UnsupportedOperationException("not supported");
    }

    public List<TBSet> loadWaitingSets() throws TBStoreException {

        log4j.debug("CacheTBGameStorer.loadWaitingSets()");
        // Redis down: an empty cached waiting-set index is indistinguishable
        // from a down cache, so serve straight from the DB (the source of
        // truth) rather than bootstrap-then-read-back an empty list.
        if (!pente_cache.isAvailable()) {
            List<TBSet> sets = baseStorer.loadWaitingSets();
            Collections.sort(sets, WAITING_CMP);
            return sets;
        }
        // Loaded marker lives in Redis, not the JVM: if Redis loses its data
        // (crash without save, FLUSHALL, failover, eviction) the marker goes
        // with it and the next call re-bootstraps from the DB.
        if (!pente_cache.isLoaded(RedisConnectionManager.TB_WAITING_SET_IDS)) {
            List<TBSet> gs = baseStorer.loadWaitingSets();
            for (TBSet s : gs) {
                cacheSet(s);
                pente_cache.hput(RedisConnectionManager.TB_WAITING_SET_IDS, s.getSetId(), s.getSetId());
                log4j.debug("cached " + s.getSetId());
            }
            pente_cache.markLoaded(RedisConnectionManager.TB_WAITING_SET_IDS);
        }
        List<String> sidFields = pente_cache.hgetAllFields(RedisConnectionManager.TB_WAITING_SET_IDS);
        List<TBSet> sets = new ArrayList<TBSet>();
        for (String f : sidFields) {
            TBSet s = pente_cache.hget(RedisConnectionManager.SID_TO_TB_SET, Long.valueOf(f));
            if (s != null) sets.add(s);
        }
        Collections.sort(sets, WAITING_CMP);
        return sets;
    }

    public int getNumGamesMyTurn(long pid) throws TBStoreException {

        log4j.debug("CacheTBGameStorer.getNumGamesMyTurn(" + pid + ")");

        List<TBSet> sets = loadSets(pid);
        int count = 0;
        for (TBSet s : sets) {
            if (s.getState() == TBGame.STATE_NOT_STARTED &&
                    s.getInviterPid() != pid) {
                count++;
            } else if (s.getState() == TBGame.STATE_ACTIVE) {
                if (s.getGame1().getState() == TBGame.STATE_ACTIVE &&
                        (s.getGame1().getCurrentPlayer() == pid ||
                                (s.getCancelPid() != 0 && s.getCancelPid() != pid))) count++;
                if (s.getGame2() != null &&
                        s.getGame2().getState() == TBGame.STATE_ACTIVE &&
                        (s.getGame2().getCurrentPlayer() == pid ||
                                (s.getCancelPid() != 0 && s.getCancelPid() != pid))) count++;
            }
        }
        return count;
    }

    public List<TBSet> loadSets(long pid) throws TBStoreException {
        log4j.debug("CacheTBGameStorer.loadSets(" + pid + ")");
        // Redis down: building the result via buildSetsFromIndex would hget every
        // sid and get null -> an empty list. Serve straight from the DB (the
        // source of truth), mirroring loadWaitingSets.
        if (!pente_cache.isAvailable()) {
            return baseStorer.loadSets(pid);
        }
        HashSet<Long> sids = pente_cache.hget(RedisConnectionManager.PID_TO_TB_SET_IDS, pid);
        if (sids != null) {
            cacheStats.incrementSetLoadsCached(sids.size());
            return buildSetsFromIndex(sids);
        }

        // First load this epoch. Claim the bootstrap (so concurrent side-adds for
        // this pid buffer into pendingPlayerIndexAdds rather than being dropped),
        // capture the index generation, then read the DB WITHOUT holding cacheTbLock.
        boolean claimed;
        long genAtClaim;
        synchronized (cacheTbLock) {
            sids = pente_cache.hget(RedisConnectionManager.PID_TO_TB_SET_IDS, pid);
            claimed = (sids == null) && pidsLoading.add(pid);
            genAtClaim = indexLoadGeneration;
        }
        if (sids != null) {
            // Another thread published the index while we were checking.
            cacheStats.incrementSetLoadsCached(sids.size());
            return buildSetsFromIndex(sids);
        }
        try {
            List<TBSet> sets = baseStorer.loadSets(pid); // DB read, no lock held
            cacheStats.incrementSetLoads(sets.size());
            HashSet<Long> cur;
            synchronized (cacheTbLock) {
                // If a removal/invalidation for this pid landed during the
                // lock-free DB read above, indexLoadGeneration changed and our
                // snapshot may be stale: do NOT publish it. Leave the index null
                // so the next call re-bootstraps from the DB; return the snapshot
                // best-effort for this call (the buffer is dropped in the finally).
                if (indexLoadGeneration != genAtClaim) {
                    return new ArrayList<TBSet>(sets);
                }
                // Re-read + union under the lock: merge the DB snapshot with any
                // set a side path recorded while we were reading the DB, never
                // overwrite. (cur stays empty for a player with no games -> the
                // existing "loaded but empty" sentinel.)
                cur = pente_cache.hget(RedisConnectionManager.PID_TO_TB_SET_IDS, pid);
                if (cur == null) cur = new HashSet<Long>();
                for (TBSet s : sets) {
                    cacheSet(s);
                    cur.add(s.getSetId());
                }
                HashSet<Long> pend = pendingPlayerIndexAdds.get(pid);
                if (pend != null) cur.addAll(pend);
                pente_cache.hput(RedisConnectionManager.PID_TO_TB_SET_IDS, pid, cur);
            }
            // Return the published union, not the raw DB snapshot, so the caller
            // sees a set that committed mid-load too.
            return buildSetsFromIndex(cur);
        } finally {
            if (claimed) {
                synchronized (cacheTbLock) {
                    pidsLoading.remove(pid);
                    // Always discard the buffer: it was merged into the index on
                    // success above, and on a failed/invalidated load it is dropped
                    // so it can never leak into a later epoch's bootstrap.
                    pendingPlayerIndexAdds.remove(pid);
                }
            }
        }
    }

    private List<TBSet> buildSetsFromIndex(HashSet<Long> sids) {
        List<TBSet> sets = new ArrayList<TBSet>(sids.size());
        for (Long sid : sids) {
            TBSet s = pente_cache.hget(RedisConnectionManager.SID_TO_TB_SET, sid);
            if (s != null) sets.add(s);
        }
        return sets;
    }

    public void storeNewMove(long gid, int moveNum, int move)
            throws TBStoreException {
        log4j.debug("CacheTbStorer.storeNewMove(" + gid + ", " + moveNum + ", " +
                move + ")");

        cacheStats.incrementMovesMade();

        TBGame game = loadGame(gid);
        if (game == null) {
            throw new TBStoreException("Invalid game, not found: " + gid);
        }
        if (game.getState() != TBGame.STATE_ACTIVE) {
            throw new TBStoreException("Game is not active: " + gid);
        }
        if (game.getGame() == GridStateFactory.TB_TOMBSTONE && game.getNumMoves() > 0) {
            throw new InvalidMoveException("Tombstone turns must use storeTombstoneTurn");
        }


        // check that it is a valid move
        //TODO performance might show keeping state around a good idea
        boolean valid;
        if (game.getGame() == GridStateFactory.TB_RENJU) {
            RenjuState rs = RenjuState.reconstruct(
                    game, game.getRenjuSwaps(), game.getRenjuOffers());
            if (rs.isAwaitingFifthSelection()) {
                // the 5th move is chosen from the 10 offered moves, not placed freely
                valid = false;
                int[] offs = game.getRenjuOffers();
                if (offs != null) {
                    for (int o : offs) {
                        if (o == move) { valid = true; break; }
                    }
                }
            } else {
                valid = rs.isValidMove(move, rs.getCurrentPlayer());
            }
        } else {
            GridState state = GridStateFactory.createGridState(
                    game.getGame(), game);
            if (game.getGame() == GridStateFactory.TB_PENTE ||
                    game.getGame() == GridStateFactory.TB_KERYO ||
                    game.getGame() == GridStateFactory.TB_BOAT_PENTE ||
                    game.getGame() == GridStateFactory.TB_POOF_PENTE ||
                    game.getGame() == GridStateFactory.TB_OPENTE) {
                ((PenteState) state).setTournamentRule(game.isRated());
            }
            valid = state.isValidMove(move, state.getCurrentPlayer());
        }
        if (!valid) {
            throw new InvalidMoveException("Invalid move [" + move + "] for " +
                    GridStateFactory.getGameName(game.getGame()) + " game: " +
                    game.getGid());
        }

        // engine used below for move application + game-over detection.
        // Renju must use reconstruct(...) so pass moves (225) are replayed and a
        // double-pass draw is detectable (Task 1); plain createGridState does not
        // apply renju swaps/offers or track passes. Non-renju behavior is unchanged.
        GridState state;
        if (game.getGame() == GridStateFactory.TB_RENJU) {
            state = RenjuState.reconstruct(
                    game, game.getRenjuSwaps(), game.getRenjuOffers());
        } else {
            state = GridStateFactory.createGridState(
                    game.getGame(), game);
            if (game.getGame() == GridStateFactory.TB_PENTE ||
                    game.getGame() == GridStateFactory.TB_KERYO ||
                    game.getGame() == GridStateFactory.TB_BOAT_PENTE ||
                    game.getGame() == GridStateFactory.TB_POOF_PENTE ||
                    game.getGame() == GridStateFactory.TB_OPENTE) {
                ((PenteState) state).setTournamentRule(game.isRated());
            }
        }

        // Derive the move index from the freshly-loaded game, NOT from the
        // caller-supplied moveNum. Callers (e.g. MoveServlet) read getNumMoves()
        // off a TBGame they loaded once; under the Redis aggregate root that copy
        // no longer advances across successive storeNewMove calls, so a stale
        // moveNum would collide on the tb_move (gid, move_num) primary key and
        // overwrite prior moves of a multi-stone turn (connect6, swap2, go).
        int actualMoveNum = game.getNumMoves();

        // `game` is a private copy deserialized from Redis by loadGame() above, so
        // it is not shared with other threads until persistSet() publishes it below;
        // mutating it here without cacheTbLock is safe. addMove sets lastMoveDate to
        // now and flips currentPlayer to the responder, so compute the next deadline
        // AFTER it (fresh move time + responder's tz/weekend). Keep this OUTSIDE the
        // lock: calculateNewTimeout does loadPlayer/loadPlayerPreferences DB round-trips,
        // and holding the global cacheTbLock across that I/O would serialize every TB
        // write behind per-move DB latency. Computing before addMove used the PREVIOUS
        // move's date -> premature timeouts.
        game.addMove(move);
        long newTimeout = Utilities.calculateNewTimeout(game, dsgPlayerStorer);

        boolean gameOver;
        synchronized (cacheTbLock) {
            game.setTimeoutDate(new Date(newTimeout));
            game.setUndoRequested(false);   // folded in from MoveServlet:633
            // Opponent's real move implicitly declines any pending draw offer; the
            // move written at this same slot overwrites the -2 row (ON DUPLICATE KEY).
            game.setDrawOffered(false);
            state.addMove(move);
            gameOver = state.isGameOver();
            if (gameOver) {
                game.end();
                game.setWinner(state.getWinner());
            }
            persistSet(game.getTbSet());     // single source of truth write
        }

        if (gameOver) {
            log4j.debug("CacheTbStorer.gameover, send to endGameRunnable");
            // winner 0 (renju double-pass, or any board-full draw) -> REASON_DRAW.
            // game.setWinner(0) above already made game.isDraw() true (Task 8).
            int reason = (game.getWinner() == 0)
                    ? EndGameRunnable.Data.REASON_DRAW
                    : EndGameRunnable.Data.REASON_WIN;
            endGameRunnable.endGame(game, reason);
        }

        // do this in background thread for performance?
        if (game.getPlayer1Pid() == 23000000020606L || game.getPlayer2Pid() == 23000000020606L) {
            ((MySQLTBGameStorer) baseStorer).storeNewAIMove(gid, actualMoveNum, move);
        } else {
            baseStorer.storeNewMove(gid, actualMoveNum, move);
        }

        baseStorer.updateGameAfterMove(game);
    }

    /**
     * Stores a whole Tombstone turn (own stone/pass, optionally plus a dead
     * stone) in one persistSet. All validation runs before any mutation, so a
     * rejected turn writes nothing. message may be null.
     */
    public void storeTombstoneTurn(long gid, int[] turn, TBMessage message)
            throws TBStoreException {
        log4j.debug("CacheTbStorer.storeTombstoneTurn(" + gid + ")");

        cacheStats.incrementMovesMade();

        TBGame game = loadGame(gid);
        if (game == null) {
            throw new TBStoreException("Invalid game, not found: " + gid);
        }
        if (game.getState() != TBGame.STATE_ACTIVE) {
            throw new TBStoreException("Game is not active: " + gid);
        }

        String err = TombstoneCodes.validateTurnShape(turn);
        if (err != null) {
            throw new InvalidMoveException(err);
        }

        TombstoneState s = (TombstoneState) GridStateFactory.createGridState(
                GridStateFactory.TB_TOMBSTONE, game);
        List<Integer> kept = new ArrayList<Integer>();

        if (!s.isValidMove(turn[0], s.getCurrentPlayer())) {
            throw new InvalidMoveException("Invalid move [" + turn[0] +
                    "] for Tombstone Pente game: " + gid);
        }
        s.addMove(turn[0]);
        kept.add(turn[0]);

        if (turn.length == 2) {
            if (s.isGameOver()) {
                log4j.debug("storeTombstoneTurn(" + gid + ") dead stone discarded after win");
            } else {
                if (!s.isValidMove(turn[1], s.getCurrentPlayer())) {
                    throw new InvalidMoveException("Invalid move [" + turn[1] +
                            "] for Tombstone Pente game: " + gid);
                }
                s.addMove(turn[1]);
                kept.add(turn[1]);
            }
        }
        if (!s.isGameOver() && s.isAwaitingDeadStone()) {
            s.skipDeadStone();
        }

        boolean attach = message != null;
        if (attach) {
            org.pente.gameServer.kids.KidChatPolicy policy = kidChatPolicy;
            if (policy != null && !policy.allowed(message.getPid(),
                    game.getOpponent(message.getPid()))) {
                log4j.debug("storeTombstoneTurn(" + gid + ") message dropped, kid chat rule");
                attach = false;
            }
        }

        // `game` is a private copy (see storeNewMove); safe to mutate before the lock.
        int firstMoveNum = game.getNumMoves();
        for (int code : kept) {
            game.addMove(code);
        }
        long newTimeout = Utilities.calculateNewTimeout(game, dsgPlayerStorer);

        boolean gameOver;
        synchronized (cacheTbLock) {
            game.setTimeoutDate(new Date(newTimeout));
            game.setUndoRequested(false);
            game.setDrawOffered(false);
            gameOver = s.isGameOver();
            if (gameOver) {
                game.end();
                game.setWinner(s.getWinner());
            }
            if (attach) {
                message.setMoveNum(game.getNumMoves());
                message.setSeqNbr(TBMessageThread.nextSeqNbr(
                        game.getMessages(), game.getNumMoves()));
                game.addMessage(message);
            }
            persistSet(game.getTbSet());
        }

        if (attach) {
            baseStorer.storeNewMessage(gid, message);
        }

        if (gameOver) {
            int reason = (game.getWinner() == 0)
                    ? EndGameRunnable.Data.REASON_DRAW
                    : EndGameRunnable.Data.REASON_WIN;
            endGameRunnable.endGame(game, reason);
        }

        for (int k = 0; k < kept.size(); k++) {
            baseStorer.storeNewMove(gid, firstMoveNum + k, kept.get(k));
        }
        baseStorer.updateGameAfterMove(game);
    }

    public void fixGame(long gid) throws Throwable {
        TBGame game = loadGame(gid);
        int reason = 0;
        if (game.getState() == TBGame.STATE_COMPLETED_TO) {
            reason = EndGameRunnable.Data.REASON_TO;
        } else {
            GridState gs = GridStateFactory.createGridState(game.getGame(), game);
            if (gs.isGameOver()) {
                reason = EndGameRunnable.Data.REASON_WIN;
            } else {
                reason = EndGameRunnable.Data.REASON_RESIGN;
            }
        }
        endGameRunnable.endGame(game, reason);
    }

    public void storeNewMessage(long gid, TBMessage message)
            throws TBStoreException {
        log4j.debug("CacheTbStorer.storeNewMessage(" + gid + ")");

        TBGame game = loadGame(gid);
        if (game == null) {
            throw new TBStoreException("Invalid game, not found: " + gid);
        }

        org.pente.gameServer.kids.KidChatPolicy policy = kidChatPolicy;
        if (policy != null && !policy.allowed(message.getPid(),
                game.getOpponent(message.getPid()))) {
            log4j.debug("storeNewMessage(" + gid + ") dropped, kid chat rule");
            return;
        }

        synchronized (cacheTbLock) {
            game.addMessage(message);
            persistSet(game.getTbSet());
        }

        baseStorer.storeNewMessage(gid, message);
    }

    public void updateGameAfterMove(TBGame game) throws TBStoreException {
        synchronized (cacheTbLock) {
            persistSet(game.getTbSet());
        }
        baseStorer.updateGameAfterMove(game);
    }

    public void setGameEventId(long gameId, long eventId) throws TBStoreException {
        TBGame game = loadGame(gameId);
        if (game != null) {
            synchronized (cacheTbLock) {
                game.setEventId((int) eventId);
                persistSet(game.getTbSet());
            }
        }
        baseStorer.setGameEventId(gameId, eventId);
    }


    public void acceptInvite(TBSet s, long pid) throws TBStoreException {

        log4j.debug("CacheTBStorer.acceptInvite(" + s.getSetId() + ", " +
                pid + ")");

        // Operate on the caller's object (the pre-migration contract) so callers
        // that read `s` after the accept -- e.g. ReplyInvitationServlet's move
        // notification loop -- see the filled-in seats. Validate against the
        // canonical Redis copy so a concurrent accept (state no longer
        // NOT_STARTED) still fails rather than double-accepting.
        TBSet set = s;

        loadWaitingSets(); // in case set is a waiting set

        // Capture before set.acceptInvite() fills the open seat. The accepter's
        // index is updated AFTER the DB commit at the tail of this method, so the
        // index never points at a set the DB lacks (mirrors createSet's
        // DB-before-index order).
        boolean wasWaiting = false;

        synchronized (cacheTbLock) {
            TBSet canonical = loadSet(s.getSetId());
            if (canonical == null ||
                    canonical.getState() != TBSet.STATE_NOT_STARTED) {
                throw new TBStoreException("Set can not be accepted, state " +
                        "has changed. " + s.getSetId() + ", pid=" + pid);
            }

            wasWaiting = set.isWaitingSet();
            if (wasWaiting) {
                pente_cache.hremove(RedisConnectionManager.TB_WAITING_SET_IDS, set.getSetId());
            }

            set.acceptInvite(pid);
            for (int i = 0; i < 2; i++) {
                TBGame game = set.getGames()[i];
                if (game == null) {
                    continue;
                }
                game.acceptInvite(pid, set.getInviterPid());
                if (game.getGame() != GridStateFactory.TB_DPENTE
                        && game.getGame() != GridStateFactory.TB_DKERYO
                        && game.getGame() != GridStateFactory.TB_GO
                        && game.getGame() != GridStateFactory.TB_GO9
                        && game.getGame() != GridStateFactory.TB_GO13
                        && game.getGame() != GridStateFactory.TB_SWAP2PENTE
                        && game.getGame() != GridStateFactory.TB_SWAP2KERYO) {
                    game.addMove(GridStateFactory.getCenterMove(game.getGame()));
                }
            }
        }


//		TBGame game = set.getGame1();
        TBGame game;

        synchronized (cacheTbLock) {

            for (int i = 0; i < 2; i++) {
                game = set.getGames()[i];
                if (game == null) {
                    continue;
                }
                long newTimeout = Utilities.calculateNewTimeout(
                        game, dsgPlayerStorer);
                game.setTimeoutDate(new Date(newTimeout));
            }
            persistSet(set);
        }

        // do this in background thread for performance?
        baseStorer.acceptInvite(set, pid);

        for (int i = 0; i < 2; i++) {
            game = set.getGames()[i];
            if (game == null) {
                continue;
            }
            if (game.getGame() != GridStateFactory.TB_DPENTE
                    && game.getGame() != GridStateFactory.TB_DKERYO
                    && game.getGame() != GridStateFactory.TB_GO
                    && game.getGame() != GridStateFactory.TB_GO9
                    && game.getGame() != GridStateFactory.TB_GO13
                    && game.getGame() != GridStateFactory.TB_SWAP2PENTE
                    && game.getGame() != GridStateFactory.TB_SWAP2KERYO) {
                baseStorer.storeNewMove(game.getGid(), 0, GridStateFactory.getCenterMove(game.getGame()));
            }
        }

        // The accept is now durably committed to the DB above. Update the
        // accepter's cached set-id INDEX only if they are already loaded; for an
        // unloaded player we skip (their full list, including this set, is read
        // from the DB on first load). Running this after the DB commit means a
        // crash leaves the index missing a set the DB has (reload heals it),
        // never an index pointing at a set the DB lacks. (The set body and
        // waiting-marker writes above still precede the DB commit -- that
        // ordering is pre-existing and unchanged here.)
        if (wasWaiting) {
            addSetToPlayerIndexIfLoaded(set, pid);
        }
    }

    public void cancelSet(TBSet s) throws TBStoreException {

        log4j.debug("CacheTBGameStorer.cancelSet(" + s.getSetId() + ")");

        TBSet set = loadSet(s.getSetId());
        loadWaitingSets();
        List<TBGame> cancelledGames = new ArrayList<TBGame>();
        synchronized (cacheTbLock) {
            if (set.isWaitingSet()) {
                pente_cache.hremove(RedisConnectionManager.TB_WAITING_SET_IDS, set.getSetId());
            }

            if (set.getState() == TBSet.STATE_ACTIVE) {
                if (set.getGame1().getState() == TBGame.STATE_ACTIVE) {
                    set.getGame1().setState(TBGame.STATE_CANCEL);
                    set.getGame1().setCompletionDate(new Date());
                    cancelledGames.add(set.getGame1());
                }
                if (set.getGame2() != null &&
                        set.getGame2().getState() == TBGame.STATE_ACTIVE) {
                    set.getGame2().setState(TBGame.STATE_CANCEL);
                    set.getGame2().setCompletionDate(new Date());
                    cancelledGames.add(set.getGame2());
                }
                set.setCancelMsg("");
                set.setCancelPid(0);
            } else if (set.getState() == TBSet.STATE_NOT_STARTED) {
                set.getGame1().setCompletionDate(new Date());
                if (set.getGame2() != null) {
                    set.getGame2().setCompletionDate(new Date());
                }
            }
            set.setState(TBSet.STATE_CANCEL);
            set.setCompletionDate(new Date());
        }

        baseStorer.cancelSet(set);

        synchronized (cacheTbLock) {
            evictSet(set);
        }

        for (TBGame cancelled : cancelledGames) {
            notifyGameEnded(cancelled);
        }
    }

    public void declineCancel(TBSet setArg) throws TBStoreException {
        TBSet set = loadSet(setArg.getSetId());
        synchronized (cacheTbLock) {
            //should do some error checking here but too lazy
            set.setCancelMsg("");
            set.setCancelPid(0);
            persistSet(set);
        }
        baseStorer.declineCancel(set);
    }

    public void requestCancel(TBSet setArg, long requestorPid, String message) throws TBStoreException {
        TBSet set = loadSet(setArg.getSetId());
        org.pente.gameServer.kids.KidChatPolicy policy = kidChatPolicy;
        if (policy != null && message != null) {
            long opponent = requestorPid == set.getPlayer1Pid()
                    ? set.getPlayer2Pid() : set.getPlayer1Pid();
            if (!policy.allowed(requestorPid, opponent)) {
                log4j.debug("requestCancel(" + set.getSetId()
                        + ") message dropped, kid chat rule");
                message = null;
            }
        }
        synchronized (cacheTbLock) {
            //should do some error checking here but too lazy
            set.setCancelMsg(message);
            set.setCancelPid(requestorPid);
            persistSet(set);
        }
        baseStorer.requestCancel(set, requestorPid, message);
    }

    public void resignGame(TBGame g) throws TBStoreException {

        log4j.debug("CacheTBGameStorer.resignGame(" + g.getGid() + ")");

        TBGame game = loadGame(g.getGid());
        synchronized (cacheTbLock) {
            game.end();
            game.setWinner(3 - g.getPlayerSeat(g.getCurrentPlayer()));
            persistSet(game.getTbSet());
            endGameRunnable.endGame(game, EndGameRunnable.Data.REASON_RESIGN);
        }
    }

    public void resignGame(TBGame g, long resigningPlayer) throws TBStoreException {
        log4j.debug("CacheTBGameStorer.resignGame(" + g.getGid() + " by " + resigningPlayer + ")");
        TBGame game = loadGame(g.getGid());
        int winner;
        if (game.getPlayer1Pid() == resigningPlayer) {
            winner = 2;
        } else if (game.getPlayer2Pid() == resigningPlayer) {
            winner = 1;
        } else {
            throw new TBStoreException("Player " + resigningPlayer + " is not in game " + g.getGid());
        }
        synchronized (cacheTbLock) {
            game.end();
            game.setWinner(winner);
            persistSet(game.getTbSet());
            endGameRunnable.endGame(game, EndGameRunnable.Data.REASON_RESIGN);
        }
    }


    public void endSet(TBSet set) throws TBStoreException {
        throw new UnsupportedOperationException("not supported");
    }

    public void endGame(TBGame game) throws TBStoreException {
        throw new UnsupportedOperationException("not supported");
    }

    public void updateDPenteState(TBGame g, int state)
            throws TBStoreException {

        log4j.debug("CacheTBGameStorer.updateDPenteState(" + g.getGid() + ", " +
                state + ")");
        TBGame game = loadGame(g.getGid());

        synchronized (cacheTbLock) {
            game.setDPenteState(state);
            persistSet(game.getTbSet());
        }
        baseStorer.updateDPenteState(game, state);
    }

    public void dPenteSwap(TBGame g, boolean swap) throws TBStoreException {

        log4j.debug("CacheTBGameStorer.dPenteSwap(" + g.getGid() + ", " + swap + ")");
        TBGame game = loadGame(g.getGid());

        synchronized (cacheTbLock) {
            game.dPenteSwap(swap);
        }
        long newTimeout = Utilities.calculateNewTimeout(
                game, dsgPlayerStorer);
        synchronized (cacheTbLock) {
            game.setTimeoutDate(new Date(newTimeout));
            persistSet(game.getTbSet());
        }
        baseStorer.dPenteSwap(game, swap);
    }

    public void swap2Pass(TBGame g) throws TBStoreException {
        log4j.debug("CacheTBGameStorer.swap2Pass(" + g.getGid() + ", " + g.didSwap2Pass() + ")");
        TBGame game = loadGame(g.getGid());

        synchronized (cacheTbLock) {
            game.setSwap2Pass(true);
            persistSet(game.getTbSet());
        }
        baseStorer.swap2Pass(game);
    }

    public void renjuSwap(TBGame g, boolean swap) throws TBStoreException {
        log4j.debug("CacheTBStorer.renjuSwap(" + g.getGid() + ", " + swap + ")");
        TBGame game = loadGame(g.getGid());

        synchronized (cacheTbLock) {
            game.renjuSwap(swap);
        }
        long newTimeout = Utilities.calculateNewTimeout(game, dsgPlayerStorer);
        synchronized (cacheTbLock) {
            game.setTimeoutDate(new Date(newTimeout));
            persistSet(game.getTbSet());
        }
        baseStorer.renjuSwap(game, swap);
    }

    public void renjuBranch(TBGame g, boolean tenOffer) throws TBStoreException {
        log4j.debug("CacheTBStorer.renjuBranch(" + g.getGid() + ", " + tenOffer + ")");
        TBGame game = loadGame(g.getGid());

        synchronized (cacheTbLock) {
            game.renjuBranch(tenOffer);
            persistSet(game.getTbSet());
        }
        baseStorer.renjuBranch(game, tenOffer);
    }

    public void renjuOffers(TBGame g) throws TBStoreException {
        log4j.debug("CacheTBStorer.renjuOffers(" + g.getGid() + ")");
        TBGame game = loadGame(g.getGid());

        synchronized (cacheTbLock) {
            game.setRenjuOffers(g.getRenjuOffers());
            game.setLastMoveDate(new Date());
        }
        long newTimeout = Utilities.calculateNewTimeout(game, dsgPlayerStorer);
        synchronized (cacheTbLock) {
            game.setTimeoutDate(new Date(newTimeout));
            persistSet(game.getTbSet());
        }
        baseStorer.renjuOffers(game);
    }


    public void updateDaysOff(long pid, int weekend[]) throws TBStoreException {
        log4j.debug("updateWeekend(" + pid + ", " + weekend[0] + "," +
                weekend[1] + ")");

        // load player games
        // for each active game where its that players turn
        //  recalc t/o based on lastmove and new weekend
        //  store new t/o
        List<TBSet> sets = loadSets(pid);
        for (TBSet s : sets) {
            if (s.getState() == TBSet.STATE_ACTIVE) {
                for (int i = 0; i < 2; i++) {
                    TBGame g = s.getGames()[i];

                    if (g != null &&
                            g.getState() == TBGame.STATE_ACTIVE &&
                            g.getCurrentPlayer() == pid) {

                        TimeZone tz = null;
                        try {
                            tz = TimeZone.getTimeZone(dsgPlayerStorer.loadPlayer(g.getCurrentPlayer()).getTimezone());
                        } catch (DSGPlayerStoreException e) {
                            log4j.error("CacheTBStorer updateDaysOff " + e);
                            e.printStackTrace();
                        }
                        Calendar startTimeCal = Calendar.getInstance();
                        startTimeCal.setTimeInMillis(g.getLastMoveDate().getTime());
                        if (tz != null) {
                            startTimeCal.setTimeZone(tz);
                        }

                        boolean update = false;
                        synchronized (cacheTbLock) {
                            long newTimeout = Utilities.calculateNewTimeout(
                                    startTimeCal,
                                    g.getDaysPerMove(),
                                    weekend[0], weekend[1]);
                            log4j.debug("update t/o to " + newTimeout + " for " + g.getGid());

                            if (g.getTimeoutDate().getTime() != newTimeout) {
                                g.setTimeoutDate(new Date(newTimeout));
                                persistSet(g.getTbSet());
                                update = true;
                            }
                        }
                        if (update) {
                            baseStorer.updateGameAfterMove(g);
                        }
                    }
                }
            }
        }
    }

    public void setTourneyStorer(TourneyStorer storer) {
        this.tourneyStorer = storer;
    }

    /**
     * for tb tournaments, listen for when new rounds or
     * matches are created and create sets here
     */
    public void tourneyEventOccurred(TourneyEvent event) {
        
        /* causing problems
        try {
            if (event.getType() == TourneyEvent.NEW_ROUND) {
                
                Tourney t = tourneyStorer.getTourney(event.getEid());
                if (GridStateFactory.isTurnbasedGame(t.getGame())) {
                    TourneyRound r = t.getLastRound();
                    // could use a listener for tbgames
                    for (TourneySection s : r.getSections()) {
                        for (TBSet set : s.getSets()) {
                            createSet(set);
                        }
                    }
                }
            }
        } catch (Throwable t) {
            log4j.error("Problem creating tb sets for tournament", t);
        }
        */
    }

    public void createTournamentSet(int game, long player1PID, long player2PID, int daysPerMove, int eventID) {
        try {
            Tourney tourney = tourneyStorer.getTourney(eventID);

            TBGame tbg1 = new TBGame();
            tbg1.setGame(game);
            tbg1.setDaysPerMove(daysPerMove);
            tbg1.setRated(true);
            tbg1.setPlayer1Pid(player1PID);
            tbg1.setPlayer2Pid(player2PID);
            tbg1.setEventId(eventID);
            tbg1.setState(TBGame.STATE_ACTIVE);
            tbg1.setLastMoveDate(new Date());
            tbg1.setStartDate(new Date());
            TBGame tbg2 = null;
            if (!GridStateFactory.isSingleGameSet(game)) {
                tbg2 = new TBGame();
                tbg2.setGame(game);
                tbg2.setDaysPerMove(daysPerMove);
                tbg2.setRated(true);
                tbg2.setPlayer2Pid(player1PID);
                tbg2.setPlayer1Pid(player2PID);
                tbg2.setEventId(eventID);
                tbg2.setState(TBGame.STATE_ACTIVE);
                tbg2.setLastMoveDate(new Date());
                tbg2.setStartDate(new Date());
            }
            TBSet tbs = new TBSet(tbg1, tbg2);
            tbs.setPlayer1Pid(player1PID);
            tbs.setPlayer2Pid(player2PID);
            tbs.setPrivateGame(false);
            tbs.setState(TBSet.STATE_ACTIVE);
            tbs.setInvitationRestriction(TBSet.ANY_RATING);
            createSet(tbs);

            DSGPlayerData toPlayer = dsgPlayerStorer.loadPlayer(player2PID);

            DSGMessage message = new DSGMessage();
            message.setFromPid(23000000016237L);
            message.setToPid(player1PID);
            message.setSubject("New Tournament " + GridStateFactory.getGameName(game) + " Set started against " + toPlayer.getName());
            message.setBody("The gameServer has started a new " + GridStateFactory.getGameName(game) + " set for you against " + toPlayer.getName() +
                    " in round " + tourney.getNumRounds() + " of the " + tourney.getName() + "." +
                    "\nYou have " + daysPerMove + " days per move. \n \nTournament details can be found at https://www.pente.org/gameServer/tournaments/statusRound.jsp?eid="
                    + eventID + "&round=" + tourney.getNumRounds() + "  \n \n ");
            message.setCreationDate(new java.util.Date());
            dsgMessageStorer.createMessage(message, false);
            notificationServer.sendMessageNotification("rainwolf", message.getToPid(), message.getMid(), message.getSubject());

            toPlayer = dsgPlayerStorer.loadPlayer(player1PID);

            message = new DSGMessage();
            message.setFromPid(23000000016237L);
            message.setToPid(player2PID);
            message.setSubject("New Tournament " + GridStateFactory.getGameName(game) + " Set started against " + toPlayer.getName());
            message.setBody("The gameServer has started a new " + GridStateFactory.getGameName(game) + " set for you against " + toPlayer.getName() +
                    " in round " + tourney.getNumRounds() + " of the " + tourney.getName() + "." +
                    "\nYou have " + daysPerMove + " days per move. \n \nTournament details can be found at https://www.pente.org/gameServer/tournaments/statusRound.jsp?eid="
                    + eventID + "&round=" + tourney.getNumRounds() + "  \n \n ");
            message.setCreationDate(new java.util.Date());
            dsgMessageStorer.createMessage(message, false);
            notificationServer.sendMessageNotification("rainwolf", message.getToPid(), message.getMid(), message.getSubject());
        } catch (Throwable t) {
            log4j.error("Problem creating tb sets for tournament", t);
        }
    }

    public void createAISet(int game, long player1PID, long player2PID, int daysPerMove, boolean set, int difficulty) {
        try {
            TBGame tbg1 = new TBGame();
            tbg1.setGame(game);
            tbg1.setDaysPerMove(daysPerMove);
            tbg1.setRated(set);
            tbg1.setRound(difficulty);
            tbg1.setPlayer1Pid(player1PID);
            tbg1.setPlayer2Pid(player2PID);
            tbg1.setEventId(getEventId(game));
            tbg1.setState(TBGame.STATE_ACTIVE);
            tbg1.setLastMoveDate(new Date());
            tbg1.setStartDate(new Date());
            TBGame tbg2 = null;
            if (set) {
                tbg2 = new TBGame();
                tbg2.setGame(game);
                tbg2.setDaysPerMove(daysPerMove);
                tbg2.setRated(set);
                tbg2.setRound(difficulty);
                tbg2.setPlayer2Pid(player1PID);
                tbg2.setPlayer1Pid(player2PID);
                tbg2.setEventId(getEventId(game));
                tbg2.setState(TBGame.STATE_ACTIVE);
                tbg2.setLastMoveDate(new Date());
                tbg2.setStartDate(new Date());
            }
            TBSet tbs = new TBSet(tbg1, tbg2);
            tbs.setPlayer1Pid(player1PID);
            tbs.setPlayer2Pid(player2PID);
            tbs.setPrivateGame(false);
            tbs.setState(TBSet.STATE_ACTIVE);
            tbs.setInvitationRestriction(TBSet.ANY_RATING);
            createSet(tbs);


        } catch (Throwable t) {
            log4j.error("Problem creating tb sets for tournament", t);
        }
    }

    public void restoreGame(long gid) throws TBStoreException {
        log4j.debug("CacheTBGameStorer.restoreGame " + gid);

        synchronized (cacheTbLock) {
            TBGame game = loadGame(gid);
            baseStorer.restoreGame(gid);
            uncacheGamesForPlayer(game.getPlayer1Pid());
            uncacheGamesForPlayer(game.getPlayer2Pid());
        }
    }

    public void setNotificationServer(NotificationServer notificationServer) {
        this.notificationServer = notificationServer;
    }

    /** Kid chat rule for move messages and cancel text; null means no rule. */
    public void setKidChatPolicy(org.pente.gameServer.kids.KidChatPolicy policy) {
        this.kidChatPolicy = policy;
    }

    /** Called once per ended or agreed-cancelled game; null means none. */
    public void setGameEndListener(TBGameEndListener listener) {
        this.gameEndListener = listener;
    }

    private void notifyGameEnded(TBGame game) {
        TBGameEndListener listener = gameEndListener;
        if (listener == null) {
            return;
        }
        try {
            listener.gameEnded(game);
        } catch (Throwable t) {
            log4j.error("Game end listener failed for " + game.getGid(), t);
        }
    }
}
