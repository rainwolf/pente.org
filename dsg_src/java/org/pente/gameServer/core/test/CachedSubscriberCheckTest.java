package org.pente.gameServer.core.test;

import java.lang.reflect.Constructor;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.TimerTask;

import jakarta.servlet.ServletContext;

import junit.framework.TestCase;

import org.pente.gameServer.core.CacheDSGPlayerStorer;
import org.pente.gameServer.core.DSGPlayerData;
import org.pente.gameServer.core.DSGPlayerStorer;
import org.pente.gameServer.core.SimpleDSGPlayerData;
import org.pente.gameServer.server.RedisConnectionManager;
import org.pente.turnBased.test.SerializingRedisConnectionManager;

/** Which players the hourly subscription check looks at. No database: a fake base storer records the loads. */
public class CachedSubscriberCheckTest extends TestCase {

    private static final long PID = 23000000000001L;
    private static final long HOUR = 3600L * 1000;

    private final List<Object> databaseLoads = Collections.synchronizedList(new ArrayList<Object>());
    private Date levelChange;
    private CacheDSGPlayerStorer storer;

    public CachedSubscriberCheckTest(String name) {
        super(name);
    }

    @Override
    protected void setUp() throws Exception {
        RedisConnectionManager.setInstance(new SerializingRedisConnectionManager());
        levelChange = new Date(System.currentTimeMillis() - HOUR);
        storer = newStorer();
    }

    @Override
    protected void tearDown() {
        storer.destroy();
        RedisConnectionManager.resetInstance();
    }

    public void testPlayerLoadedOnlyByPidAfterARestartIsChecked() throws Exception {
        storer.loadPlayer(PID);
        storer.destroy();
        storer = newStorer();       // Redis keeps its players
        databaseLoads.clear();

        storer.loadPlayer(PID);
        assertEquals(Collections.emptyList(), databaseLoads);
        check();
        assertEquals(Arrays.<Object>asList("buyer"), databaseLoads);
    }

    public void testEvictedPlayerIsNotLoaded() throws Exception {
        storer.loadPlayer(PID);
        RedisConnectionManager.getInstance().invalidate(RedisConnectionManager.PID_TO_PLAYER);
        databaseLoads.clear();

        check();
        assertEquals(Collections.emptyList(), databaseLoads);
    }

    public void testPlayerWhoseLevelStillHoldsIsNotLoaded() throws Exception {
        levelChange = new Date(System.currentTimeMillis() + HOUR);
        storer.loadPlayer(PID);
        databaseLoads.clear();

        check();
        assertEquals(Collections.emptyList(), databaseLoads);
    }

    private CacheDSGPlayerStorer newStorer() throws Exception {
        DSGPlayerStorer base = (DSGPlayerStorer) Proxy.newProxyInstance(DSGPlayerStorer.class.getClassLoader(),
                new Class<?>[]{DSGPlayerStorer.class}, (proxy, method, args) -> {
                    if (!method.getName().equals("loadPlayer")) {
                        throw new UnsupportedOperationException(method.getName());
                    }
                    databaseLoads.add(args[0]);
                    DSGPlayerData data = new SimpleDSGPlayerData();
                    data.setPlayerID(PID);
                    data.setName("buyer");
                    data.setNextLevelChange(levelChange);
                    return data;
                });
        ServletContext ctx = (ServletContext) Proxy.newProxyInstance(ServletContext.class.getClassLoader(),
                new Class<?>[]{ServletContext.class}, (proxy, method, args) -> null);
        return new CacheDSGPlayerStorer(base, ctx, null);
    }

    /** one run of the hourly timer task */
    private void check() throws Exception {
        Constructor<?> task = Class.forName(CacheDSGPlayerStorer.class.getName() + "$CheckSubscriptionsRunnable")
                .getDeclaredConstructor(CacheDSGPlayerStorer.class);
        task.setAccessible(true);
        ((TimerTask) task.newInstance(storer)).run();
    }
}
