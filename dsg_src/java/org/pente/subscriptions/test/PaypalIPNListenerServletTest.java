package org.pente.subscriptions.test;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.sql.Timestamp;
import java.util.*;
import java.util.concurrent.CountDownLatch;

import jakarta.servlet.ServletConfig;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import junit.framework.TestCase;

import com.paypal.ipn.IPNMessage;

import org.apache.log4j.AppenderSkeleton;
import org.apache.log4j.Category;
import org.apache.log4j.spi.LoggingEvent;

import org.pente.database.DBHandler;
import org.pente.gameServer.core.CacheDSGPlayerStorer;
import org.pente.gameServer.core.DSGPlayerData;
import org.pente.gameServer.core.DSGPlayerStoreException;
import org.pente.gameServer.core.MySQLDSGPlayerStorer;
import org.pente.gameServer.core.SimpleDSGPlayerData;
import org.pente.gameServer.server.RedisConnectionManager;
import org.pente.gameServer.server.Resources;
import org.pente.message.DSGMessage;
import org.pente.message.DSGMessageStoreException;
import org.pente.message.DSGMessageStorer;
import org.pente.notifications.NotificationServer;
import org.pente.subscriptions.PaypalIPNListenerServlet;
import org.pente.turnBased.CacheTBStorer;
import org.pente.turnBased.MySQLTBGameStorer;
import org.pente.turnBased.TBGameStorer;
import org.pente.turnBased.test.SerializingRedisConnectionManager;

/**
 * An IPN that PayPal did not verify must have no effect, and the request must
 * not be able to choose the PayPal mode or receiver. Payments and refunds are
 * applied once, also when a step fails and PayPal resends. No network: validate()
 * is overridden. No database: FakeDb answers the few statements used, under the
 * real CacheTBStorer and MySQLTBGameStorer.
 *
 * Run: ant test-one -Dtest=org.pente.subscriptions.test.PaypalIPNListenerServletTest
 */
public class PaypalIPNListenerServletTest extends TestCase {

    private static final long BUYER = 23000000000001L;
    private static final long GIFTER = 23000000000002L;
    private static final int ALLOWANCE = MySQLTBGameStorer.FLOATINGVACATIONDAYS * 24;
    private static final int YEAR_LEVEL = MySQLDSGPlayerStorer.ONEYEAR | MySQLDSGPlayerStorer.UNLIMITEDTBGAMES;
    private static final String SELLER = "seller@example.com";

    private final List<String> resourceUses = Collections.synchronizedList(new ArrayList<>());
    private final List<Integer> statuses = Collections.synchronizedList(new ArrayList<>());
    private final List<String> alerts = Collections.synchronizedList(new ArrayList<>());
    private final List<DSGMessage> messages = Collections.synchronizedList(new ArrayList<>());
    private final StringBuffer logged = new StringBuffer();
    private final FakeDb db = new FakeDb();
    private FakePlayers players;
    private CacheTBStorer tbStorer;
    private int failMessages;
    private PaypalIPNListenerServlet servlet;
    private boolean verified;
    private final AppenderSkeleton appender = new AppenderSkeleton() {
        @Override
        protected void append(LoggingEvent event) {
            logged.append(event.getRenderedMessage()).append('\n');
            if (event.getThrowableInformation() != null) {
                logged.append(String.join("\n", event.getThrowableInformation().getThrowableStrRep())).append('\n');
            }
        }

        @Override
        public boolean requiresLayout() {
            return false;
        }

        @Override
        public void close() {
        }
    };
    private Map<String, String> usedConfiguration;
    private final Map<String, String[]> parameters = new HashMap<>();

    public PaypalIPNListenerServletTest(String name) {
        super(name);
        parameters.put("txn_id", new String[]{"TEST-TXN"});
        parameters.put("txn_type", new String[]{"web_accept"});
    }

    @Override
    protected void setUp() throws Exception {
        RedisConnectionManager.setInstance(new SerializingRedisConnectionManager());
        Category.getRoot().addAppender(appender);
        players = new FakePlayers();
        tbStorer = new CacheTBStorer(new MySQLTBGameStorer(db), null, null, null, null);
        servlet = newServlet();
    }

    @Override
    protected void tearDown() throws Exception {
        tbStorer.destroy();
        players.destroy();
        Category.getRoot().removeAppender(appender);
        RedisConnectionManager.resetInstance();
    }

    public void testUnverifiedIsRefusedAndTouchesNothing() throws Exception {
        post(false, "buyer@example.com");

        assertEquals(Collections.singletonList(503), statuses);
        assertEquals(Collections.emptyList(), resourceUses);
    }

    public void testSandboxReceiverDoesNotSwitchMode() throws Exception {
        post(false, "rainwolf-facilitator@submanifold.be");

        assertEquals("live", usedConfiguration.get("mode"));
        assertEquals(Collections.singletonList(503), statuses);
        assertEquals(Collections.emptyList(), resourceUses);
    }

    public void testUnusualFieldNameIsRefusedBeforeThePostback() throws Exception {
        parameters.put("txn_id=TEST-TXN&item_number", new String[]{"VACATIONDAYS"});
        post(true, "buyer@example.com");

        assertNull(usedConfiguration);
        assertEquals(Collections.singletonList(503), statuses);
        assertEquals(Collections.emptyList(), resourceUses);
    }

    public void testVerifiedWithoutTransactionIdTouchesNothing() throws Exception {
        parameters.put("item_number", new String[]{"VACATIONDAYS"});
        parameters.remove("txn_id");
        post(true, "buyer@example.com");

        assertEquals(Collections.emptyList(), statuses);
        assertEquals(Collections.emptyList(), resourceUses);
    }

    public void testVerifiedGetsPastTheCheck() throws Exception {
        // no item_number: the servlet stops right after the check, before the database
        post(true, "buyer@example.com");

        assertEquals(Collections.emptyList(), statuses);
        assertTrue(resourceUses.contains("getNotificationServer"));
        assertTrue(!resourceUses.contains("getDbHandler"));
    }

    // ---------------------------------------------------------------- P2: payment_status

    public void testOnlyCompletedIsCredited() throws Exception {
        String[] others = {"Pending", "Failed", "Denied", "Expired", "Voided", "Processed", "Created", "completed", "", null};
        for (String item : new String[]{"VACATIONDAYS", "1YRUNLIMITEDGAMES"}) {
            for (String status : others) {
                Map<String, String[]> ipn = purchase("T1", item);
                put(ipn, "payment_status", status);
                assertOk(ipn);
                // a pending refund is no refund either
                if (status != null) {
                    put(ipn, "reason_code", "refund");
                    put(ipn, "parent_txn_id", "T0");
                    assertOk(ipn);
                }
            }
        }
        assertEquals(0, db.writes);
        assertEquals(0, alerts.size() + messages.size());

        // the same txn_id completes later
        assertOk(purchase("T1", "VACATIONDAYS"));
        assertOk(purchase("T2", "1YRUNLIMITEDGAMES"));
        assertEquals(ALLOWANCE + 240, hours());
        assertEquals(YEAR_LEVEL, db.row("T2").level);
        assertEquals(2, messages.size());
    }

    public void testPermanentProblemsAreNotResent() throws Exception {
        String[][] changes = {{"receiver_email", "other@example.com"}, {"mc_currency", "USD"}, {"custom", null}, {"custom", "bob"},
                {"custom", "null;nobody"}, {"custom", "nobody;buyer"}, {"custom", "null;null"}, {"option_selection1", "5 extra days"}, {"item_number", null}};
        for (String[] change : changes) {
            Map<String, String[]> ipn = purchase("T1", "VACATIONDAYS");
            put(ipn, change[0], change[1]);
            assertOk(ipn);
        }
        assertOk(purchase("T1", "SOMETHINGELSE"));
        assertEquals(0, db.writes);
        assertEquals(0, alerts.size() + messages.size());
    }

    // ---------------------------------------------------------------- P4: once per txn_id

    public void testDuplicateVacationIsCreditedOnce() throws Exception {
        assertOk(purchase("T1", "VACATIONDAYS"));
        assertOk(purchase("T1", "VACATIONDAYS"));
        assertEquals(ALLOWANCE + 240, hours());
        assertEquals(1, messages.size());
        assertEquals(1, alerts.size());
        assertEquals(5.5, db.row("T1").amount, 0.001);
        assertTrue(db.row("T1").verified);
    }

    public void testDuplicateSubscriptionIsCreditedOnce() throws Exception {
        assertOk(purchase("T1", "1YRUNLIMITEDGAMES"));
        assertOk(purchase("T1", "1YRUNLIMITEDGAMES"));
        assertEquals(1, db.rows.size());
        assertEquals(1, messages.size());
        assertEquals(1, alerts.size());
        assertEquals(YEAR_LEVEL, players.loadPlayer(BUYER).getSubscriberLevel());
    }

    public void testSecondSubscriptionStacks() throws Exception {
        assertOk(purchase("T1", "1YRUNLIMITEDGAMES"));
        Date firstEnd = players.loadPlayer(BUYER).getSubscriptionExpiration();
        assertOk(purchase("T2", "1YRUNLIMITEDGAMES"));
        assertEquals(firstEnd.getTime(), db.row("T2").date.getTime());
    }

    public void testPatronYearStacks() throws Exception {
        assertOk(purchase("T1", "1YRUNLIMITEDGAMES"));
        db.row("T1").level = YEAR_LEVEL | MySQLDSGPlayerStorer.NAMEEFFECTS;
        players.refreshPlayer("buyer");
        Date firstEnd = players.loadPlayer(BUYER).getSubscriptionExpiration();
        assertOk(purchase("T2", "1YRUNLIMITEDGAMES"));
        assertEquals(firstEnd.getTime(), db.row("T2").date.getTime());
        assertEquals(YEAR_LEVEL, db.row("T2").level);
    }

    public void testGiftGoesToTheGiftee() throws Exception {
        Map<String, String[]> ipn = purchase("T1", "VACATIONDAYS");
        put(ipn, "custom", "gifter;buyer");
        assertOk(ipn);
        assertEquals(BUYER, db.row("T1").pid);
        assertEquals(ALLOWANCE + 240, hours());
        assertEquals(2, messages.size());
        assertEquals(BUYER, messages.get(0).getToPid());
        assertEquals(GIFTER, messages.get(1).getToPid());
    }

    public void testSimultaneousDeliveries() throws Exception {
        sendTogether(12, i -> purchase("T1", "VACATIONDAYS"));
        assertEquals(ALLOWANCE + 240, hours());
        assertEquals(1, messages.size());

        sendTogether(12, i -> refund("R1", "T1", "VACATIONDAYS", "Refunded"));
        assertEquals(ALLOWANCE, hours());

        // different purchases by one player: none is lost
        sendTogether(12, i -> purchase("D" + i, "VACATIONDAYS"));
        assertEquals(ALLOWANCE + 12 * 240, hours());

        sendTogether(12, i -> purchase("S1", "1YRUNLIMITEDGAMES"));
        assertEquals(YEAR_LEVEL, db.row("S1").level);
        assertEquals(14, messages.size());
    }

    // ---------------------------------------------------------------- P3: refunds and reversals

    public void testVacationRefundAndReversalTakeTheDaysBack() throws Exception {
        for (String status : new String[]{"Refunded", "Reversed", "Completed", null}) {
            setUpAgain();
            assertOk(purchase("T1", "VACATIONDAYS"));
            messages.clear();
            Map<String, String[]> ipn = refund("R1", "T1", "VACATIONDAYS", status);
            if (status == null || status.equals("Completed")) {
                put(ipn, "reason_code", "refund");
            }
            assertOk(ipn);
            assertOk(ipn);
            assertEquals(ALLOWANCE, hours());
            assertEquals(-5.5, db.row("R1").amount, 0.001);
            assertEquals(0, messages.size());
            assertEquals(2, alerts.size());
        }
    }

    public void testSubscriptionRefundAndReversalEndTheSubscription() throws Exception {
        for (String status : new String[]{"Refunded", "Reversed"}) {
            setUpAgain();
            assertOk(purchase("T1", "1YRUNLIMITEDGAMES"));
            messages.clear();
            Map<String, String[]> ipn = refund("R1", "T1", "1YRUNLIMITEDGAMES", status);
            assertOk(ipn);
            assertEquals(0, db.row("T1").level);
            assertEquals(0, db.row("R1").level);
            assertEquals(0, players.loadPlayer(BUYER).getSubscriberLevel());
            assertEquals(0, messages.size());
            assertEquals(2, alerts.size());

            // restored by hand after a canceled reversal: a late duplicate must not end it again
            db.row("T1").level = YEAR_LEVEL;
            assertOk(ipn);
            assertEquals(YEAR_LEVEL, db.row("T1").level);
            assertEquals(2, alerts.size());
        }
    }

    public void testMissingFee() throws Exception {
        for (String item : new String[]{"VACATIONDAYS", "1YRUNLIMITEDGAMES"}) {
            setUpAgain();
            assertOk(purchase("T1", item));
            Map<String, String[]> ipn = refund("R1", "T1", item, "Reversed");
            ipn.remove("mc_fee");
            assertOk(ipn);
            assertEquals(-6.0, db.row("R1").amount, 0.001);
            assertEquals(ALLOWANCE, hours());
            assertEquals(0, db.row("T1").level);
        }
    }

    public void testRefundNeverGoesBelowZero() throws Exception {
        assertOk(purchase("T1", "VACATIONDAYS"));
        setHours(30);
        assertOk(refund("R1", "T1", "VACATIONDAYS", "Refunded"));
        assertEquals(0, hours());
    }

    public void testPartialRefundsTakeTheDaysBackOnce() throws Exception {
        assertOk(purchase("T1", "VACATIONDAYS"));
        assertOk(purchase("T2", "VACATIONDAYS"));
        assertOk(refund("R1", "T1", "VACATIONDAYS", "Refunded"));
        assertOk(refund("R2", "T1", "VACATIONDAYS", "Refunded"));
        assertOk(refund("R3", "T1", "VACATIONDAYS", "Reversed"));
        assertEquals(ALLOWANCE + 240, hours());
        assertNotNull(db.row("R3"));
    }

    public void testDaysOfAnEarlierYearAreNotTakenFromThisYear() throws Exception {
        assertOk(purchase("T1", "VACATIONDAYS"));
        Calendar lastYear = Calendar.getInstance();
        lastYear.add(Calendar.YEAR, -1);
        db.row("T1").date = new Timestamp(lastYear.getTimeInMillis());
        setHours(100);
        assertOk(refund("R1", "T1", "VACATIONDAYS", "Refunded"));
        assertEquals(100, hours());
        assertNotNull(db.row("R1"));
    }

    public void testUnknownOrForeignParentTakesNothing() throws Exception {
        for (String item : new String[]{"VACATIONDAYS", "1YRUNLIMITEDGAMES"}) {
            setUpAgain();
            assertOk(purchase("T1", item));
            alerts.clear();
            int writes = db.writes;
            assertOk(refund("R1", "NOSUCH", item, "Refunded"));
            assertOk(refund("R1", null, item, "Reversed"));
            Map<String, String[]> foreign = refund("R1", "T1", item, "Refunded");
            put(foreign, "custom", "null;gifter");
            assertOk(foreign);
            assertEquals(writes, db.writes);
            assertEquals(3, alerts.size());
        }
    }

    public void testCanceledReversalOnlyTellsTheAdmin() throws Exception {
        assertOk(purchase("T1", "VACATIONDAYS"));
        assertOk(refund("R1", "T1", "VACATIONDAYS", "Reversed"));
        int writes = db.writes;
        alerts.clear();
        Map<String, String[]> ipn = refund("R2", "T1", "VACATIONDAYS", "Canceled_Reversal");
        put(ipn, "reason_code", "refund");
        assertOk(ipn);
        assertEquals(writes, db.writes);
        assertEquals(1, alerts.size());
        assertTrue(alerts.get(0), alerts.get(0).contains("T1"));

        put(ipn, "receiver_email", "other@example.com");
        assertOk(ipn);
        assertEquals("not our payment", 1, alerts.size());
    }

    // ---------------------------------------------------------------- P5: failures and resends

    /** every statement of every flow fails once, before or after it ran; the resend must end in the normal result */
    public void testEveryStatementFailingIsHealedByTheResend() throws Exception {
        for (String item : new String[]{"VACATIONDAYS", "1YRUNLIMITEDGAMES"}) {
            for (boolean refund : new boolean[]{false, true}) {
                int failed = 0;
                for (int i = 2; i < 60; i++) {
                    int n = i / 2;
                    setUpAgain();
                    db.failAfter = i % 2 == 1;
                    if (refund) {
                        assertOk(purchase("T1", item));
                    }
                    Map<String, String[]> ipn = refund ? refund("R1", "T1", item, "Refunded") : purchase("T1", item);
                    db.failAt = db.statements + n;
                    int status = send(ipn);
                    if (db.failAt > db.statements) {
                        assertEquals(200, status);
                        break; // past the last statement
                    }
                    failed++;
                    String where = item + (refund ? " refund" : " purchase") + ", statement " + n + (db.failAfter ? " after: " : ": ") + db.failedSql;
                    // the balance shown in the thank-you message is read by the swallowing getTBVacation
                    if (status != 200) {
                        assertEquals(where, 500, status);
                        assertEquals(where, 200, send(ipn));
                    }
                    assertEquals(where, 200, send(ipn));
                    assertFinal(where, item, refund);
                }
                assertTrue(item + " " + refund + " " + failed, failed >= (refund || item.equals("VACATIONDAYS") ? 8 : 4));
            }
        }
    }

    private void assertFinal(String where, String item, boolean refund) throws Exception {
        boolean vacation = item.equals("VACATIONDAYS");
        assertEquals(where, vacation && !refund ? ALLOWANCE + 240 : ALLOWANCE, hours());
        assertEquals(where, vacation || refund ? 0 : YEAR_LEVEL, db.row("T1").level);
        assertEquals(where, vacation || refund ? 0 : YEAR_LEVEL, players.loadPlayer(BUYER).getSubscriberLevel());
        assertTrue(where, db.row("T1").verified);
        assertEquals(where, refund ? (vacation ? 3 : 2) : 1, db.rows.size());
        assertEquals(where, 1, messages.size());
    }

    public void testGrantAndUndoBothFail() throws Exception {
        db.failSql.add("insert into tb_emergency_time");
        db.failSql.add("DELETE FROM dsg_subscribers");
        assertEquals(500, send(purchase("T1", "VACATIONDAYS")));
        assertTrue(!db.row("T1").verified);
        // a refund cannot overtake it
        assertEquals(500, send(refund("R1", "T1", "VACATIONDAYS", "Refunded")));

        assertOk(purchase("T1", "VACATIONDAYS"));
        assertOk(purchase("T1", "VACATIONDAYS"));
        assertEquals(ALLOWANCE + 240, hours());
        assertTrue(db.row("T1").verified);
        assertOk(refund("R1", "T1", "VACATIONDAYS", "Refunded"));
        assertEquals(ALLOWANCE, hours());
    }

    public void testRowLeftByACrashIsNeverGrantedAgainButReported() throws Exception {
        db.failSql.add("insert into tb_emergency_time");
        db.failSql.add("DELETE FROM dsg_subscribers");
        assertEquals(500, send(purchase("T1", "VACATIONDAYS")));
        servlet = newServlet(); // restart
        assertOk(purchase("T1", "VACATIONDAYS"));
        assertEquals(ALLOWANCE, hours());
        assertEquals(1, alerts.size());
        assertTrue(alerts.get(0), alerts.get(0).contains("by hand"));
    }

    public void testRefundOfAnInterruptedPurchaseGoesToTheAdmin() throws Exception {
        db.failSql.add("insert into tb_emergency_time");
        db.failSql.add("DELETE");
        assertEquals(500, send(purchase("T1", "VACATIONDAYS")));
        servlet = newServlet(); // restart: nobody knows whether the days were added
        alerts.clear();

        assertOk(refund("R1", "T1", "VACATIONDAYS", "Refunded"));
        assertEquals(ALLOWANCE, hours());
        assertEquals("only the purchase", 1, db.rows.size());
        assertEquals(1, alerts.size());
        assertTrue(alerts.get(0), alerts.get(0).contains("purchase was interrupted") && alerts.get(0).contains("parent_txn_id = T1"));
    }

    public void testRefundWhenOnlyTheVerifiedUpdateFailed() throws Exception {
        db.failSql.add("UPDATE dsg_subscribers SET verified=1");
        assertEquals(500, send(purchase("T1", "VACATIONDAYS")));
        assertTrue(!db.row("T1").verified);
        assertEquals(ALLOWANCE + 240, hours());

        // the days are known to be added, so they are taken back
        assertOk(refund("R1", "T1", "VACATIONDAYS", "Refunded"));
        assertEquals(ALLOWANCE, hours());
    }

    public void testPlayerAndMessageStoreFailures() throws Exception {
        players.failRefresh = 1;
        assertEquals(500, send(purchase("T1", "1YRUNLIMITEDGAMES")));
        assertEquals(0, players.loadPlayer(BUYER).getSubscriberLevel());
        assertOk(purchase("T1", "1YRUNLIMITEDGAMES"));
        assertEquals(YEAR_LEVEL, players.loadPlayer(BUYER).getSubscriberLevel());
        assertEquals(1, db.rows.size());
        assertEquals(1, messages.size());

        failMessages = 1;
        assertEquals(500, send(purchase("T2", "VACATIONDAYS")));
        assertOk(purchase("T2", "VACATIONDAYS"));
        assertOk(purchase("T2", "VACATIONDAYS"));
        assertEquals(ALLOWANCE + 240, hours());
        assertEquals(2, messages.size());

        players.failLoad = 1;
        assertEquals(500, send(purchase("T3", "VACATIONDAYS")));
        assertOk(purchase("T3", "VACATIONDAYS"));
        assertEquals(ALLOWANCE + 480, hours());

        players.failRefresh = 1;
        assertEquals(500, send(refund("R1", "T1", "1YRUNLIMITEDGAMES", "Reversed")));
        assertOk(refund("R1", "T1", "1YRUNLIMITEDGAMES", "Reversed"));
        assertEquals(0, players.loadPlayer(BUYER).getSubscriberLevel());
    }

    // ---------------------------------------------------------------- P6: logging

    public void testNoPayerDataIsLogged() throws Exception {
        db.failSql.add("insert into tb_emergency_time");
        assertEquals(500, send(purchase("T1", "VACATIONDAYS")));
        assertOk(purchase("T1", "VACATIONDAYS"));
        assertOk(purchase("T2", "1YRUNLIMITEDGAMES"));
        assertOk(refund("R1", "T1", "VACATIONDAYS", "Refunded"));
        assertOk(refund("R2", "NOSUCH", "VACATIONDAYS", "Reversed"));
        assertOk(refund("R3", "T1", "VACATIONDAYS", "Canceled_Reversal"));
        Map<String, String[]> other = purchase("T4\nforged line", "VACATIONDAYS");
        put(other, "receiver_email", "other@example.com");
        assertOk(other);
        verified = false;
        assertEquals(503, send(purchase("T5", "VACATIONDAYS")));

        String all = logged + "\n" + alerts;
        for (String secret : new String[]{"Payerfirst", "Payerlast", "payer@example.com", "Payerstreet", "PAYERID1", "other@example.com"}) {
            assertTrue(secret, !all.contains(secret));
        }
        for (String needed : new String[]{"txn_id = R1", "parent_txn_id = T1", "txn_type = web_accept", "payment_status = Refunded",
                "item_number = VACATIONDAYS", "option_selection = 10 extra days", "custom = null;buyer", "mc_gross = 6.00",
                "mc_fee = 0.50", "mc_currency = EUR", "verified = false"}) {
            assertTrue(needed, logged.indexOf(needed) >= 0);
        }
        assertTrue(logged.indexOf("\nforged") < 0);
    }

    // ---------------------------------------------------------------- requests

    private static void put(Map<String, String[]> ipn, String name, String value) {
        if (value == null) {
            ipn.remove(name);
        } else {
            ipn.put(name, new String[]{value});
        }
    }

    private static Map<String, String[]> purchase(String txnId, String item) {
        Map<String, String[]> ipn = new HashMap<>();
        put(ipn, "txn_id", txnId);
        put(ipn, "txn_type", "web_accept");
        put(ipn, "payment_status", "Completed");
        put(ipn, "receiver_email", SELLER);
        put(ipn, "item_number", item);
        put(ipn, "option_selection1", item.equals("VACATIONDAYS") ? "10 extra days" : null);
        put(ipn, "custom", "null;buyer");
        put(ipn, "mc_gross", "6.00");
        put(ipn, "mc_fee", "0.50");
        put(ipn, "mc_currency", "EUR");
        put(ipn, "first_name", "Payerfirst");
        put(ipn, "last_name", "Payerlast");
        put(ipn, "payer_email", "payer@example.com");
        put(ipn, "payer_id", "PAYERID1");
        put(ipn, "address_street", "Payerstreet 1");
        return ipn;
    }

    private static Map<String, String[]> refund(String txnId, String parentId, String item, String status) {
        Map<String, String[]> ipn = purchase(txnId, item);
        ipn.remove("txn_type");
        put(ipn, "parent_txn_id", parentId);
        put(ipn, "payment_status", status);
        put(ipn, "mc_gross", "-6.00");
        put(ipn, "mc_fee", "-0.50");
        return ipn;
    }

    private void assertOk(Map<String, String[]> ipn) throws Exception {
        assertEquals(200, send(ipn));
    }

    private void setHours(int hours) {
        db.hours.put(BUYER, hours);
        RedisConnectionManager.getInstance().invalidate(RedisConnectionManager.PID_TO_TB_VACATION);
    }

    private int hours() {
        Integer hours = db.hours.get(BUYER);
        assertEquals("cache and database agree", hours == null ? ALLOWANCE : hours, tbStorer.getTBVacation(BUYER).getHoursLeft());
        return hours == null ? ALLOWANCE : hours;
    }

    /** a clean database, player cache and servlet inside one test */
    private void setUpAgain() throws Exception {
        db.clear();
        players.cached.clear();
        RedisConnectionManager.getInstance().invalidate(RedisConnectionManager.PID_TO_TB_VACATION);
        servlet = newServlet();
        messages.clear();
        alerts.clear();
    }

    private interface Requests {
        Map<String, String[]> get(int i);
    }

    private void sendTogether(int count, Requests requests) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        List<Object> results = Collections.synchronizedList(new ArrayList<>());
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            Map<String, String[]> ipn = requests.get(i);
            Thread thread = new Thread(() -> {
                try {
                    start.await();
                    results.add(send(ipn));
                } catch (Throwable t) {
                    results.add(t);
                }
            });
            thread.start();
            threads.add(thread);
        }
        start.countDown();
        for (Thread thread : threads) {
            thread.join(20000);
        }
        assertEquals(Collections.nCopies(count, (Object) 200), results);
    }

    private void post(boolean verified, String receiverEmail) throws Exception {
        this.verified = verified;
        parameters.put("receiver_email", new String[]{receiverEmail});
        int status = service(parameters);
        if (status != 200) {
            statuses.add(status);
        }
    }

    private int send(Map<String, String[]> ipn) throws Exception {
        return service(ipn);
    }

    /** the response status, 200 when the servlet sets none */
    private int service(Map<String, String[]> ipn) throws Exception {
        HttpServletRequest request = fake(HttpServletRequest.class, (method, args) -> {
            if (method.equals("setCharacterEncoding")) return null;
            if (method.equals("getMethod")) return "POST";
            if (method.equals("getParameterMap")) return ipn;
            if (method.equals("getParameter")) {
                String[] values = ipn.get((String) args[0]);
                return values == null ? null : values[0];
            }
            throw new UnsupportedOperationException(method);
        });
        int[] status = {200};
        HttpServletResponse response = fake(HttpServletResponse.class, (method, args) -> {
            if (method.equals("setStatus")) {
                status[0] = (Integer) args[0];
                return null;
            }
            throw new UnsupportedOperationException(method);
        });

        // HttpServlet.service dispatches the POST to doPost
        servlet.service((ServletRequest) request, (ServletResponse) response);
        return status[0];
    }

    private PaypalIPNListenerServlet newServlet() throws Exception {
        verified = true;
        PaypalIPNListenerServlet servlet = new PaypalIPNListenerServlet() {
            @Override
            protected boolean validate(IPNMessage ipn, Map<String, String> configurationMap) {
                usedConfiguration = configurationMap;
                return verified;
            }
        };

        final NotificationServer notificationServer = fake(NotificationServer.class, (method, args) -> {
            if (method.equals("sendAdminNotification")) {
                alerts.add((String) args[0]);
                return null;
            }
            throw new UnsupportedOperationException(method);
        });
        final DSGMessageStorer messageStorer = fake(DSGMessageStorer.class, (method, args) -> {
            if (failMessages > 0) {
                failMessages--;
                throw new DSGMessageStoreException("test");
            }
            if (method.equals("createMessage")) {
                messages.add((DSGMessage) args[0]);
                return null;
            }
            throw new UnsupportedOperationException(method);
        });

        final Resources resources = new Resources() {
            @Override
            public NotificationServer getNotificationServer() {
                resourceUses.add("getNotificationServer");
                return notificationServer;
            }

            @Override
            public CacheDSGPlayerStorer getDsgPlayerStorer() {
                resourceUses.add("getDsgPlayerStorer");
                return players;
            }

            @Override
            public TBGameStorer getTbGameStorer() {
                resourceUses.add("getTbGameStorer");
                return tbStorer;
            }

            @Override
            public DBHandler getDbHandler() {
                resourceUses.add("getDbHandler");
                return db;
            }

            @Override
            public DSGMessageStorer getDsgMessageStorer() {
                resourceUses.add("getDsgMessageStorer");
                return messageStorer;
            }
        };

        final Map<String, String> initParameters = new HashMap<>();
        initParameters.put("paypalMode", "live");
        initParameters.put("paypalEmail", SELLER);
        final ServletContext context = fake(ServletContext.class, (method, args) -> {
            if (method.equals("getInitParameter")) return initParameters.get((String) args[0]);
            if (method.equals("getAttribute")) return resources;
            throw new UnsupportedOperationException(method);
        });
        servlet.init(fake(ServletConfig.class, (method, args) -> {
            if (method.equals("getServletContext")) return context;
            if (method.equals("getServletName")) return "paypalIPN";
            throw new UnsupportedOperationException(method);
        }));
        return servlet;
    }

    // ---------------------------------------------------------------- fakes

    /** "buyer" and "gifter"; the subscription is only read from the rows by refreshPlayer, as in the real cache */
    private class FakePlayers extends CacheDSGPlayerStorer {
        final Map<Long, DSGPlayerData> cached = new HashMap<>();
        int failRefresh;
        int failLoad;

        FakePlayers() throws Exception {
            super(null, fake(ServletContext.class, (method, args) -> null), null);
        }

        @Override
        public synchronized DSGPlayerData loadPlayer(String name) throws DSGPlayerStoreException {
            if (failLoad > 0) {
                failLoad--;
                throw new DSGPlayerStoreException("test");
            }
            return name.equals("buyer") ? loadPlayer(BUYER) : name.equals("gifter") ? loadPlayer(GIFTER) : null;
        }

        @Override
        public synchronized DSGPlayerData loadPlayer(long pid) {
            return cached.computeIfAbsent(pid, this::read);
        }

        private DSGPlayerData read(long pid) {
            SimpleDSGPlayerData data = new SimpleDSGPlayerData();
            data.setPlayerID(pid);
            data.setName(pid == BUYER ? "buyer" : "gifter");
            data.setNameColorRGB(1);
            synchronized (db) {
                for (Row row : db.rows.values()) {
                    if (row.pid == pid && row.level != 0) {
                        data.setSubscriberLevel(row.level);
                        Calendar end = Calendar.getInstance();
                        end.setTime(row.date);
                        end.add(Calendar.YEAR, 1);
                        data.setSubscriptionExpiration(end.getTime());
                    }
                }
            }
            return data;
        }

        @Override
        public synchronized void refreshPlayer(String name) throws DSGPlayerStoreException {
            if (failRefresh > 0) {
                failRefresh--;
                throw new DSGPlayerStoreException("test");
            }
            long pid = name.equals("buyer") ? BUYER : GIFTER;
            cached.put(pid, read(pid));
        }
    }

    private static class Row {
        long pid;
        int level;
        Timestamp date;
        double amount;
        boolean verified;
    }

    /** dsg_subscribers and tb_emergency_time in memory, only the statements the servlet and the vacation storer use */
    private static class FakeDb implements DBHandler {
        final Map<String, Row> rows = new HashMap<>();
        final Map<Long, Integer> hours = new HashMap<>();
        final Map<Long, Timestamp> pinches = new HashMap<>();
        /** each fails once, on the first statement starting with it */
        final List<String> failSql = new ArrayList<>();
        int statements;
        int writes;
        /** the number of the statement that fails, without effect or (failAfter) after it took effect */
        int failAt;
        boolean failAfter;
        String failedSql;

        synchronized void clear() {
            rows.clear();
            hours.clear();
            pinches.clear();
            failSql.clear();
            statements = writes = failAt = 0;
        }

        synchronized Row row(String transactionId) {
            return rows.get(transactionId);
        }

        @Override
        public Connection getConnection() {
            return fake(Connection.class, (method, args) -> {
                if (!method.equals("prepareStatement")) throw new UnsupportedOperationException(method);
                String sql = (String) args[0];
                Map<Integer, Object> values = new HashMap<>();
                return fake(PreparedStatement.class, (name, a) -> {
                    if (name.equals("close")) return null;
                    if (name.startsWith("set")) {
                        values.put((Integer) a[0], a[1]);
                        return null;
                    }
                    Object result = run(sql, values);
                    return name.equals("executeQuery") ? resultSet((Object[]) result) : result;
                });
            });
        }

        private static ResultSet resultSet(Object[] row) {
            boolean[] read = {row == null};
            return fake(ResultSet.class, (method, args) -> {
                if (method.equals("close")) return null;
                if (method.equals("next")) {
                    boolean next = !read[0];
                    read[0] = true;
                    return next;
                }
                if (method.startsWith("get")) return row[(Integer) args[0] - 1];
                throw new UnsupportedOperationException(method);
            });
        }

        private synchronized Object run(String sql, Map<Integer, Object> v) throws SQLException {
            statements++;
            boolean fail = statements == failAt;
            if (fail && failAfter) {
                failedSql = sql;
                answer(sql, v);
                throw new SQLException("test failure after execution");
            }
            for (Iterator<String> it = failSql.iterator(); !fail && it.hasNext(); ) {
                if (sql.startsWith(it.next())) {
                    it.remove();
                    fail = true;
                }
            }
            if (fail) {
                failedSql = sql;
                throw new SQLException("test failure");
            }
            return answer(sql, v);
        }

        private Object answer(String sql, Map<Integer, Object> v) throws SQLException {
            if (sql.startsWith("SELECT pid, level, paymentdate, verified FROM dsg_subscribers")) {
                Row row = rows.get(v.get(1));
                return row == null ? null : new Object[]{row.pid, row.level, row.date, row.verified ? 1 : 0};
            }
            if (sql.startsWith("SELECT SUM(amount)")) {
                double sum = 0;
                for (Row row : rows.values()) sum += row.amount;
                return new Object[]{sum};
            }
            if (sql.startsWith("select hoursLeft, lastPinch")) {
                return hours.containsKey(v.get(1)) ? new Object[]{hours.get(v.get(1)), pinches.get(v.get(1))} : null;
            }
            writes++;
            if (sql.startsWith("insert into tb_emergency_time")) {
                hours.put((Long) v.get(1), (Integer) v.get(2));
                pinches.put((Long) v.get(1), (Timestamp) v.get(3));
                return 1;
            }
            if (sql.startsWith("INSERT INTO dsg_subscribers")) {
                if (rows.containsKey(v.get(4))) {
                    throw new SQLIntegrityConstraintViolationException("Duplicate entry");
                }
                Row row = new Row();
                row.pid = (Long) v.get(1);
                row.level = (Integer) v.get(2);
                row.date = (Timestamp) v.get(3);
                row.amount = (Double) v.get(5);
                row.verified = v.get(6).equals(1);
                rows.put((String) v.get(4), row);
                return 1;
            }
            if (sql.startsWith("DELETE FROM dsg_subscribers WHERE transactionid")) {
                return rows.remove(v.get(1)) == null ? 0 : 1;
            }
            Row row = rows.get(v.get(1));
            if (sql.equals("UPDATE dsg_subscribers SET level=0 WHERE transactionid = ?")) {
                if (row != null) row.level = 0;
                return row == null ? 0 : 1;
            }
            if (sql.startsWith("UPDATE dsg_subscribers SET verified=1 WHERE transactionid = ?")) {
                if (row == null || (sql.endsWith("AND verified=0") && row.verified)) return 0;
                row.verified = true;
                return 1;
            }
            throw new SQLException("unexpected statement: " + sql);
        }

        @Override
        public void freeConnection(Connection con) {
        }

        @Override
        public void destroy() {
        }
    }

    private interface Call {
        Object invoke(String method, Object[] args) throws Throwable;
    }

    private static <T> T fake(Class<T> type, Call call) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> call.invoke(method.getName(), args)));
    }
}
