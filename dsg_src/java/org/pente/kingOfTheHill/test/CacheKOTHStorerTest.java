package org.pente.kingOfTheHill.test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import jakarta.servlet.ServletContext;

import junit.framework.TestCase;

import org.pente.game.GridStateFactory;
import org.pente.gameServer.core.CacheDSGPlayerStorer;
import org.pente.gameServer.core.DSGPlayerData;
import org.pente.gameServer.core.SimpleDSGPlayerData;
import org.pente.gameServer.server.RedisConnectionManager;
import org.pente.kingOfTheHill.CacheKOTHStorer;
import org.pente.kingOfTheHill.Hill;
import org.pente.kingOfTheHill.MySQLKOTHStorer;
import org.pente.turnBased.CacheTBStorer;
import org.pente.turnBased.TBGame;
import org.pente.turnBased.TBSet;
import org.pente.turnBased.test.InMemoryDSGPlayerStorer;
import org.pente.turnBased.test.InMemoryTBGameStorer;
import org.pente.turnBased.test.SerializingRedisConnectionManager;

/** The King of the Hill limits are the same for every player, subscriber or not. */
public class CacheKOTHStorerTest extends TestCase {

    private static final long FREE_PLAYER = 1001L;
    private static final int PENTE = GridStateFactory.TB_PENTE;
    private static final int GOMOKU = GridStateFactory.TB_GOMOKU;

    private final List<TBSet> sets = new ArrayList<>();
    private CacheTBStorer tbStorer;
    private CacheDSGPlayerStorer players;
    private CacheKOTHStorer storer;

    public CacheKOTHStorerTest(String name) {
        super(name);
    }

    protected void setUp() throws Exception {
        super.setUp();
        RedisConnectionManager.setInstance(new SerializingRedisConnectionManager());
        tbStorer = new CacheTBStorer(new InMemoryTBGameStorer(), new InMemoryDSGPlayerStorer(), null, null, null) {
            public List<TBSet> loadSets(long pid) {
                return sets;
            }
        };
        ServletContext ctx = (ServletContext) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{ServletContext.class}, (proxy, method, args) -> null);
        players = new CacheDSGPlayerStorer(new InMemoryDSGPlayerStorer(), ctx, null) {
            public DSGPlayerData loadPlayer(long pid) {
                SimpleDSGPlayerData data = new SimpleDSGPlayerData();
                data.setPlayerID(pid);
                data.setName("free");
                return data;
            }

            public void refreshPlayer(String name) {
            }
        };
        storer = new CacheKOTHStorer(new NoDatabase(), players);
        storer.setTbStorer(tbStorer);
    }

    protected void tearDown() throws Exception {
        if (storer != null) {
            storer.destroy();
        }
        if (players != null) {
            players.destroy();
        }
        if (tbStorer != null) {
            tbStorer.destroy();
        }
        RedisConnectionManager.resetInstance();
        super.tearDown();
    }

    public void testFreePlayerStaysOnOtherHillsWhenJoiningOne() {
        storer.addPlayer(PENTE, FREE_PLAYER);
        storer.addPlayer(GOMOKU, FREE_PLAYER);

        assertTrue(storer.loadHill(PENTE).hasPlayer(FREE_PLAYER));
        assertTrue(storer.loadHill(GOMOKU).hasPlayer(FREE_PLAYER));
    }

    public void testFreePlayerCanBeChallengedUntilFiveSetsOnThatHill() {
        for (int i = 0; i < 4; i++) {
            sets.add(kothSet(PENTE, i % 2 == 0 ? TBSet.STATE_ACTIVE : TBSet.STATE_NOT_STARTED));
        }
        sets.add(kothSet(PENTE, TBSet.STATE_COMPLETED));
        assertTrue(storer.canPlayerBeChallenged(PENTE, FREE_PLAYER));

        sets.add(kothSet(PENTE, TBSet.STATE_ACTIVE));
        assertTrue(!storer.canPlayerBeChallenged(PENTE, FREE_PLAYER));
        assertTrue("other hills are counted apart", storer.canPlayerBeChallenged(GOMOKU, FREE_PLAYER));
    }

    private static int hillId(int game) {
        return 9000 + game;
    }

    private static TBSet kothSet(int game, char state) {
        TBGame g = new TBGame();
        g.setGame(game);
        g.setEventId(hillId(game));
        TBSet set = new TBSet(g, null);
        set.setState(state);
        return set;
    }

    private static class NoDatabase extends MySQLKOTHStorer {
        NoDatabase() {
            super(null);
        }

        public int getEventId(int game) {
            return hillId(game);
        }

        public Map<Integer, Hill> loadHills() {
            return new HashMap<>();
        }

        public Hill loadHill(int hillId) {
            return null;
        }

        public void storeHill(Hill hill) {
        }

        public void adjustCrown(int game, long pid) {
        }

        public long getCrownPid(int game) {
            return 0;
        }

        public void removePlayerFromHill(int hillId, long pid) {
        }
    }
}
