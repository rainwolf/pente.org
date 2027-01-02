package org.pente.subscriptions;

import java.sql.*;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.*;
import jakarta.servlet.http.*;

import com.paypal.ipn.IPNMessage;

import org.apache.log4j.*;

import org.pente.gameServer.core.*;
import org.pente.gameServer.server.*;
import org.pente.database.*;
import org.pente.message.*;
import org.pente.notifications.NotificationServer;
import org.pente.subscriptions.play.EntitlementLocks;
import org.pente.turnBased.CacheTBStorer;
import org.pente.turnBased.TBStoreException;
import org.pente.turnBased.TBVacation;


public class PaypalIPNListenerServlet extends HttpServlet {

    private static final Category log4j = Category.getInstance(PaypalIPNListenerServlet.class.getName());
    /**
     *
     */
    private static final long serialVersionUID = 1L;

    /** MySQL/MariaDB ER_DUP_ENTRY */
    private static final int ER_DUP_ENTRY = 1062;
    /** transactionid prefix of the row that claims taking back the vacation days of a refunded purchase */
    private static final String REFUND_CLAIM = "REFUND-";

    /**
     * Rows whose handling failed part way, so a resend can finish exactly what is missing: FALSE when the vacation
     * days were not changed (the row may be left behind), TRUE when they were, or when a subscription row was tried,
     * but not everything after that was done. MyISAM has no transactions, so after a restart a vacation row still at
     * verified=0 cannot be resolved and the admin is told instead. Guarded by the player's EntitlementLocks lock.
     */
    private final transient Map<String, Boolean> unfinished = new ConcurrentHashMap<String, Boolean>();

    // postback to PayPal (network I/O), overridden in tests
    protected boolean validate(IPNMessage ipn, Map<String, String> configurationMap) {
        return ipn.validate();
    }

    // the postback sends field names unencoded, so an unusual name could make the text PayPal
    // verifies differ from the fields read here
    private static boolean hasPlainFieldNames(Map<String, String[]> parameters) {
        for (String name : parameters.keySet()) {
            if (!name.matches("[A-Za-z0-9_]+")) {
                return false;
            }
        }
        return true;
    }

    /*
     * receiver for PayPal ipn call back.
     */
    protected void doPost(HttpServletRequest request,
                          HttpServletResponse response) throws ServletException, IOException {

        // PayPal IPN posts the body in the charset configured on the PayPal
        // account (windows-1252 by default). Tomcat defaults to UTF-8, which
        // mangles non-ASCII bytes (e.g. 0xE9 'é' in first_name) into U+FFFD
        // before they reach IPNMessage, breaking the _notify-validate postback
        // handshake (PayPal returns INVALID, so the payment looks unverified).
        // This MUST run before any getParameter*/getParameterMap call: the first
        // such call parses and caches the body with the current encoding, after
        // which setCharacterEncoding is a no-op. We cannot read the "charset"
        // field to drive this without triggering that parse, so we assume the
        // account default of windows-1252.
        request.setCharacterEncoding("windows-1252");

        ServletContext ctx = getServletContext();
        String paypalMode = ctx.getInitParameter("paypalMode");
        Resources resources = (Resources) ctx.getAttribute(Resources.class.getName());
        // For a full list of configuration parameters refer in wiki page. 
        // (https://github.com/paypal/sdk-core-java/wiki/SDK-Configuration-Parameters)
        Map<String, String> configurationMap = new HashMap<String, String>();

        String receiverEmail = ctx.getInitParameter("paypalEmail");
        configurationMap.put("mode", paypalMode);
        // Pass decoded=true: getParameterMap() returns values Tomcat already
        // percent- and charset-decoded (e.g. "Léo"). The 2-arg constructor
        // assumes decoded=false and re-appends values RAW into the
        // _notify-validate postback, sending a literal 'é' instead of PayPal's
        // original "%E9" -> the handshake bytes mismatch -> PayPal returns
        // INVALID (verified=0). With decoded=true the SDK URLEncoder.encode()s
        // each value (windows-1252) back to "L%E9o", making the postback
        // byte-identical (pure ASCII) to what PayPal sent.
        IPNMessage ipnlistener = new IPNMessage(request.getParameterMap(), configurationMap, true);
        boolean isIpnVerified = hasPlainFieldNames(request.getParameterMap()) && validate(ipnlistener, configurationMap);


        String transactionType = ipnlistener.getTransactionType();
        Map<String, String> map = ipnlistener.getIpnMap();


        // never the whole map: it holds the payer's name, email and address
        log4j.info("PaypalIPNListenerServlet: IPN " + describe(map) + ", verified = " + isIpnVerified);

        if (!isIpnVerified) {
            // non-200 makes PayPal resend, which covers a failed postback connection
            log4j.error("PaypalIPNListenerServlet: IPN not verified, ignoring. txn_id = " + clean(map.get("txn_id")) + ", txn_type = " + clean(transactionType));
            response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
            return;
        }
        if (map.get("txn_id") == null) {
            log4j.info("PaypalIPNListenerServlet: no txn_id, not a payment");
            return;
        }

        try {
            handlePayment(map, receiverEmail, resources);
        } catch (SQLException | TBStoreException | DSGMessageStoreException | DSGPlayerStoreException | RuntimeException e) {
            // PayPal resends anything but a 200; every step can be repeated safely
            log4j.error("PaypalIPNListenerServlet: handling failed, PayPal will resend. txn_id = " + clean(map.get("txn_id")), e);
            response.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
        }
    }

    /** A verified IPN with a txn_id. Returns normally for a 200, throws when PayPal must resend. */
    private void handlePayment(Map<String, String> map, String receiverEmail, Resources resources)
            throws SQLException, TBStoreException, DSGMessageStoreException, DSGPlayerStoreException {

        NotificationServer notificationServer = resources.getNotificationServer();
        CacheDSGPlayerStorer dsgPlayerStorer = resources.getDsgPlayerStorer();
        CacheTBStorer tbStorer = (CacheTBStorer) resources.getTbGameStorer();

        String transactionID = map.get("txn_id");
        String paymentStatus = map.get("payment_status");

        if (!receiverEmail.equals(map.get("receiver_email"))) {
            log4j.info("PaypalIPNListenerServlet: Error: wrong recipient, txn_id = " + clean(transactionID));
            return;
        }
        if ("Canceled_Reversal".equals(paymentStatus)) {
            notificationServer.sendAdminNotification("PayPal canceled a reversal, restore by hand what was taken back: " + describe(map));
            return;
        }
        boolean refund = isRefund(paymentStatus, map.get("reason_code"));
        if (!refund && !"Completed".equals(paymentStatus)) {
            log4j.info("PaypalIPNListenerServlet: payment_status is " + clean(paymentStatus) + ", nothing credited, txn_id = " + clean(transactionID));
            return;
        }

        String itemID = firstOf(map, "item_number");
        if (itemID == null) {
            refuse(refund, "item_number is null, different payment", map, notificationServer);
            return;
        }
        if (!"EUR".equals(map.get("mc_currency"))) {
            refuse(refund, "wrong currency, expected EUR", map, notificationServer);
            return;
        }
        // reversals may come without mc_fee
        double amount = number(map, "mc_gross") - number(map, "mc_fee");

        String[] customParts = map.get("custom") == null ? new String[0] : map.get("custom").split(";");
        if (customParts.length != 2) {
            refuse(refund, "malformed custom parameter: " + customParts.length + " parts instead of 2", map, notificationServer);
            return;
        }
        DSGPlayerData subscriberData = isName(customParts[1]) ? dsgPlayerStorer.loadPlayer(customParts[1]) : null;
        if (subscriberData == null) {
            refuse(refund, "subscriber username not recognized", map, notificationServer);
            return;
        }
        long subscriberPid = subscriberData.getPlayerID();
        long gifterPid = 0;
        if (!refund && isName(customParts[0])) {
            DSGPlayerData gifterData = dsgPlayerStorer.loadPlayer(customParts[0]);
            if (gifterData == null) {
                refuse(refund, "gifter username not recognized", map, notificationServer);
                return;
            }
            gifterPid = gifterData.getPlayerID();
        }

        DBHandler dbHandler = resources.getDbHandler();
        // the lock Google Play and App Store grants use too; connections are only taken inside it, one at a time
        synchronized (EntitlementLocks.lockFor(subscriberPid)) {
            if (itemID.contains("VACATIONDAYS")) {
                String itemSelected = firstOf(map, "option_selection");
                int vacationDays = vacationDays(itemSelected);
                if (vacationDays == 0) {
                    refuse(refund, "vacation days option not recognized", map, notificationServer);
                } else if (refund) {
                    refundVacation(map, dbHandler, subscriberPid, customParts[1], vacationDays, amount, tbStorer, notificationServer);
                } else {
                    creditVacation(transactionID, dbHandler, subscriberPid, gifterPid, customParts, itemSelected, vacationDays, amount,
                            tbStorer, resources.getDsgMessageStorer(), notificationServer);
                }
            } else if (refund) {
                refundSubscription(map, dbHandler, subscriberPid, customParts[1], amount, dsgPlayerStorer, notificationServer);
            } else {
                creditSubscription(map, itemID, dbHandler, subscriberPid, gifterPid, customParts, amount,
                        dsgPlayerStorer, resources.getDsgMessageStorer(), notificationServer);
            }
        }
    }

    private void creditVacation(String transactionID, DBHandler dbHandler, long subscriberPid, long gifterPid, String[] customParts,
                                String itemSelected, int vacationDays, double amount, CacheTBStorer tbStorer,
                                DSGMessageStorer dsgMessageStorer, NotificationServer notificationServer)
            throws SQLException, TBStoreException, DSGMessageStoreException {

        if (!changeVacationOnce(dbHandler, transactionID, subscriberPid, amount, vacationDays, tbStorer, notificationServer)) {
            return;
        }
        log4j.info("PaypalIPNListenerServlet: Vacation purchase successfully registered, txn_id = " + clean(transactionID));

        // before the messages, so that a failure here does not send them twice
        double total = totalSum(dbHandler);
        TBVacation vacation = tbStorer.getTBVacation(subscriberPid);
        int hoursLeft = vacation.getHoursLeft();
        String left = "You now have " + (hoursLeft / 24) + " days and " + (hoursLeft % 24) + " hours of vacation left for " + Calendar.getInstance().get(Calendar.YEAR) + "." + "\n\nPS: if you have any questions, feel free to reply to this message.";
        String subject = "Extra vacation days purchase successful";
        if (gifterPid != 0) {
            sendMessage(dsgMessageStorer, subscriberPid, subject, customParts[0] + " has purchased " + itemSelected + " for you. " + left);
            sendMessage(dsgMessageStorer, gifterPid, subject, "Your purchase of " + itemSelected + " for " + customParts[1] + " was successfully completed.");
        } else {
            sendMessage(dsgMessageStorer, subscriberPid, subject, "You have sucessfully purchased " + itemSelected + ". " + left);
        }
        notificationServer.sendAdminNotification(customParts[1] + " purchased vacation" + ((gifterPid != 0) ? " by " + customParts[0] : "") + " for EUR " + amount + ", the total is now: " + total);
        unfinished.remove(transactionID);
    }

    private void refundVacation(Map<String, String> map, DBHandler dbHandler, long subscriberPid, String subscriberName, int vacationDays,
                                double amount, CacheTBStorer tbStorer, NotificationServer notificationServer)
            throws SQLException, TBStoreException {

        String transactionID = map.get("txn_id");
        String parentID = map.get("parent_txn_id");
        if (parentID != null && Boolean.FALSE.equals(unfinished.get(parentID))) {
            // its days were never added, wait until a resend of the purchase settles it
            throw new SQLException("purchase " + clean(parentID) + " is not finished yet");
        }
        PaymentRow parent = findRow(dbHandler, parentID);
        if (parent == null || parent.pid != subscriberPid || parent.level != 0) {
            refuse(true, "no such vacation purchase by this player", map, notificationServer);
            return;
        }
        if (findRow(dbHandler, transactionID) != null) {
            log4j.info("PaypalIPNListenerServlet: transaction already exists: " + clean(transactionID));
            return;
        }
        // extra days do not roll over, so those of an earlier year are gone already
        boolean thisYear = year(parent.paymentDate) == year(new java.util.Date());
        if (thisYear && !parent.verified && !Boolean.TRUE.equals(unfinished.get(parentID))) {
            // the server stopped during the purchase: its days may never have been added
            refuse(true, "purchase was interrupted, check the vacation days by hand", map, notificationServer);
            return;
        }
        // once per purchase, also when it is refunded in parts, or reversed and then refunded
        String claim = REFUND_CLAIM + parentID;
        boolean taken = thisYear
                && changeVacationOnce(dbHandler, claim, subscriberPid, 0, -vacationDays, tbStorer, notificationServer);
        double total = totalSum(dbHandler) + amount;
        insertRow(dbHandler, subscriberPid, 0, new java.util.Date(), transactionID, amount, true);
        unfinished.remove(claim);
        log4j.info("PaypalIPNListenerServlet: Vacation refund successfully registered, days taken back = " + taken + ", txn_id = " + clean(transactionID));
        notificationServer.sendAdminNotification(subscriberName + " was refunded vacation for EUR " + amount
                + (taken ? ", " + vacationDays + " days taken back" : ", no days taken back") + ", the total is now: " + total);
    }

    /**
     * Adds (or takes back) vacation days at most once per key. The row is inserted first, its primary key is the
     * claim, with verified=0 until the days are changed. Not changed: the row is removed so a resend can retry.
     *
     * @return true when the days were changed, now or by an earlier delivery that failed afterwards; the caller
     * removes key from unfinished when it is done
     */
    private boolean changeVacationOnce(DBHandler dbHandler, String key, long pid, double amount, int days, CacheTBStorer tbStorer,
                                       NotificationServer notificationServer) throws SQLException, TBStoreException {
        PaymentRow row = findRow(dbHandler, key);
        Boolean changed = unfinished.get(key);
        if (row != null && changed == null) {
            log4j.info("PaypalIPNListenerServlet: transaction already exists: " + clean(key));
            if (!row.verified) {
                notificationServer.sendAdminNotification("PayPal vacation transaction " + clean(key) + " for pid " + pid
                        + " was interrupted, check the vacation days by hand, then set verified to 1");
            }
            return false;
        }
        if (!Boolean.TRUE.equals(changed)) {
            unfinished.put(key, Boolean.FALSE);
            if (row == null && !insertRow(dbHandler, pid, 0, new java.util.Date(), key, amount, false)) {
                unfinished.remove(key);
                return false;
            }
            try {
                tbStorer.changeTBVacationDays(pid, days);
            } catch (TBStoreException | RuntimeException e) {
                try {
                    update(dbHandler, "DELETE FROM dsg_subscribers WHERE transactionid = ?", key);
                    unfinished.remove(key);
                } catch (SQLException undo) {
                    log4j.error("PaypalIPNListenerServlet: could not remove the row of " + clean(key) + ", a resend takes it over", undo);
                }
                throw e;
            }
            unfinished.put(key, Boolean.TRUE);
        }
        update(dbHandler, "UPDATE dsg_subscribers SET verified=1 WHERE transactionid = ?", key);
        return true;
    }

    private void creditSubscription(Map<String, String> map, String itemID, DBHandler dbHandler, long subscriberPid, long gifterPid,
                                    String[] customParts, double amount, CacheDSGPlayerStorer dsgPlayerStorer,
                                    DSGMessageStorer dsgMessageStorer, NotificationServer notificationServer)
            throws SQLException, DSGMessageStoreException, DSGPlayerStoreException {

        String transactionID = map.get("txn_id");
        String msg = "Hi there,\n\n Thank you for subscribing to pente.org. Your contribution will help us endure and flourish for years to come.\n\n";
        msg = msg + " You have purchased ";
        int subscriptionLvl = 0;
        if (itemID.contains("1MONTH")) {
            subscriptionLvl = (subscriptionLvl | org.pente.gameServer.core.MySQLDSGPlayerStorer.ONEMONTH);
            msg = msg + "1 month of :\n";
        }
        if (itemID.contains("1YR")) {
            subscriptionLvl = (subscriptionLvl | org.pente.gameServer.core.MySQLDSGPlayerStorer.ONEYEAR);
            msg = msg + "1 year of :\n";
        }
        if (itemID.contains("UNLIMITEDGAMES")) {
            subscriptionLvl = (subscriptionLvl | org.pente.gameServer.core.MySQLDSGPlayerStorer.UNLIMITEDTBGAMES);
            msg = msg + "- unlimited games\n";
        }
        if (itemID.contains("UNLIMITEDMOBILEGAMES")) {
            subscriptionLvl = (subscriptionLvl | org.pente.gameServer.core.MySQLDSGPlayerStorer.UNLIMITEDMOBILETBGAMES);
            msg = msg + "- unlimited mobile games\n";
        }
        if (itemID.contains("NOADS")) {
            subscriptionLvl = (subscriptionLvl | org.pente.gameServer.core.MySQLDSGPlayerStorer.NOADS);
            msg = msg + "- no advertisements\n";
        }
        if (itemID.contains("DATABASE")) {
            subscriptionLvl = (subscriptionLvl | org.pente.gameServer.core.MySQLDSGPlayerStorer.DBACCESS);
            msg = msg + "- database access\n";
        }
        if (subscriptionLvl == 0) {
            refuse(false, "itemID not recognized", map, notificationServer);
            return;
        }

        // loaded again inside the lock: another purchase may just have moved the expiration
        DSGPlayerData dsgPlayerData = dsgPlayerStorer.loadPlayer(subscriberPid);
        java.util.Date paymentDate = new java.util.Date();
        if ((dsgPlayerData.getSubscriberLevel() & ~MySQLDSGPlayerStorer.NAMEEFFECTS) == subscriptionLvl && dsgPlayerData.getSubscriptionExpiration() != null
                && paymentDate.before(dsgPlayerData.getSubscriptionExpiration())) {
            paymentDate = dsgPlayerData.getSubscriptionExpiration();
        }
        // before the insert: a failed insert may have written the row after all
        boolean retry = unfinished.put(transactionID, Boolean.TRUE) != null;
        if (insertRow(dbHandler, subscriberPid, subscriptionLvl, paymentDate, transactionID, amount, true)) {
            log4j.info("PaypalIPNListenerServlet: Purchase successfully registered, txn_id = " + clean(transactionID));
        } else if (!retry) {
            unfinished.remove(transactionID);
            log4j.info("PaypalIPNListenerServlet: transaction already exists: " + clean(transactionID));
            if (update(dbHandler, "UPDATE dsg_subscribers SET verified=1 WHERE transactionid = ? AND verified=0", transactionID) > 0) {
                notificationServer.sendAdminNotification("Payment verified");
            }
        }

        // also for a known transaction: an earlier delivery may have failed here
        if (dsgPlayerData.getNameColorRGB() == 0) {
            dsgPlayerData.setNameColorRGB(-16751616);
            dsgPlayerStorer.updatePlayer(dsgPlayerData);
        }
        dsgPlayerStorer.refreshPlayer(customParts[1]);

        if (!unfinished.containsKey(transactionID)) {
            return;
        }
        // before the messages, so that a failure here does not send them twice
        double total = totalSum(dbHandler);
        String subject = "Subscription purchase successful";
        if (gifterPid != 0) {
            sendMessage(dsgMessageStorer, subscriberPid, subject, msg.replace("You have purchased ", customParts[0] + " has purchased for you ") + "\nnHave oodles of fun here at pente.org.\n\nPS: if you have any questions, feel free to reply to this message.");
            sendMessage(dsgMessageStorer, gifterPid, subject, msg + " for " + customParts[1] + ".");
        } else {
            sendMessage(dsgMessageStorer, subscriberPid, subject, msg + "\nHave oodles of fun here at pente.org.\n\nPS: if you have any questions, feel free to reply to this message.");
        }
        notificationServer.sendAdminNotification(customParts[1] + " subscribed" + ((gifterPid != 0) ? " by " + customParts[0] : "") + " for EUR " + amount + ", the total is now: " + total);
        unfinished.remove(transactionID);
    }

    /** Any refund, also a partial one, ends the whole subscription. */
    private void refundSubscription(Map<String, String> map, DBHandler dbHandler, long subscriberPid, String subscriberName, double amount,
                                    CacheDSGPlayerStorer dsgPlayerStorer, NotificationServer notificationServer)
            throws SQLException, DSGPlayerStoreException {

        String transactionID = map.get("txn_id");
        String parentID = map.get("parent_txn_id");
        PaymentRow parent = findRow(dbHandler, parentID);
        if (parent == null || parent.pid != subscriberPid) {
            refuse(true, "no such purchase by this player", map, notificationServer);
            return;
        }
        // the refund row is written last: once it exists the level was taken, and may be restored by hand since
        if (findRow(dbHandler, transactionID) == null) {
            update(dbHandler, "UPDATE dsg_subscribers SET level=0 WHERE transactionid = ?", parentID);
        }
        boolean retry = unfinished.put(transactionID, Boolean.TRUE) != null;
        if (!insertRow(dbHandler, subscriberPid, 0, new java.util.Date(), transactionID, amount, true) && !retry) {
            unfinished.remove(transactionID);
        }
        dsgPlayerStorer.refreshPlayer(subscriberName);
        if (unfinished.containsKey(transactionID)) {
            log4j.info("PaypalIPNListenerServlet: Refund successfully registered, txn_id = " + clean(transactionID));
            notificationServer.sendAdminNotification(subscriberName + " was refunded for EUR " + amount + ", the total is now: " + totalSum(dbHandler));
            unfinished.remove(transactionID);
        }
    }

    /** reason_code=refund on a pending or failed payment is not a refund (yet) */
    private static boolean isRefund(String paymentStatus, String reasonCode) {
        return "Refunded".equals(paymentStatus) || "Reversed".equals(paymentStatus)
                || ("refund".equals(reasonCode) && (paymentStatus == null || "Completed".equals(paymentStatus)));
    }

    /** A permanent problem, a resend would not help. The admin hears about refunds, money went back and nothing was taken. */
    private static void refuse(boolean refund, String reason, Map<String, String> map, NotificationServer notificationServer) {
        log4j.info("PaypalIPNListenerServlet: Error: " + reason + ", txn_id = " + clean(map.get("txn_id")));
        if (refund) {
            notificationServer.sendAdminNotification("PayPal refund not applied, " + reason + ": " + describe(map));
        }
    }

    private static int vacationDays(String itemSelected) {
        if (itemSelected != null) {
            if (itemSelected.contains("60 extra days")) {
                return 60;
            }
            if (itemSelected.contains("30 extra days")) {
                return 30;
            }
            if (itemSelected.contains("10 extra days")) {
                return 10;
            }
        }
        return 0;
    }

    private static boolean isName(String name) {
        return !"".equals(name) && !"null".equals(name);
    }

    /** map[name], else the first of name1 to name4 */
    private static String firstOf(Map<String, String> map, String name) {
        String value = map.get(name);
        for (int i = 1; value == null && i < 5; i++) {
            value = map.get(name + i);
        }
        return value;
    }

    /** 0 when the field is missing or not a number: the amount is bookkeeping, it never decides a credit */
    private static double number(Map<String, String> map, String name) {
        try {
            return map.get(name) == null ? 0 : Double.parseDouble(map.get(name));
        } catch (NumberFormatException e) {
            log4j.warn("PaypalIPNListenerServlet: " + name + " is not a number, txn_id = " + clean(map.get("txn_id")));
            return 0;
        }
    }

    private static int year(java.util.Date date) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTime(date);
        return calendar.get(Calendar.YEAR);
    }

    /** the fields needed to investigate a payment, and nothing about the payer */
    private static String describe(Map<String, String> map) {
        StringBuilder text = new StringBuilder();
        for (String name : new String[]{"txn_id", "parent_txn_id", "txn_type", "payment_status", "reason_code",
                "item_number", "option_selection", "custom", "mc_gross", "mc_fee", "mc_currency"}) {
            text.append(text.length() == 0 ? "" : ", ").append(name).append(" = ").append(clean(firstOf(map, name)));
        }
        return text.toString();
    }

    /** request text for a log line: no line breaks, limited length */
    private static String clean(String value) {
        if (value == null) {
            return null;
        }
        String line = value.replaceAll("\\p{Cntrl}", " ");
        return line.length() > 200 ? line.substring(0, 200) : line;
    }

    private static void sendMessage(DSGMessageStorer dsgMessageStorer, long toPid, String subject, String body) throws DSGMessageStoreException {
        DSGMessage message = new DSGMessage();
        message.setCreationDate(new java.util.Date());
        message.setFromPid(23000000016237L);
        message.setToPid(toPid);
        message.setSubject(subject);
        message.setBody(body);
        dsgMessageStorer.createMessage(message);
    }

    // ---------------------------------------------------------------- dsg_subscribers

    private static class PaymentRow {
        long pid;
        int level;
        java.util.Date paymentDate;
        boolean verified;
    }

    private interface Work<T> {
        T run(PreparedStatement stmt) throws SQLException;
    }

    private static <T> T execute(DBHandler dbHandler, String sql, Work<T> work) throws SQLException {
        Connection con = dbHandler.getConnection();
        PreparedStatement stmt = null;
        try {
            stmt = con.prepareStatement(sql);
            return work.run(stmt);
        } finally {
            try {
                try {
                    if (stmt != null) {
                        stmt.close();
                    }
                } finally {
                    dbHandler.freeConnection(con);
                }
            } catch (SQLException e) {
                // the statement itself went through
                log4j.info("PaypalIPNListenerServlet SQLException " + e);
            }
        }
    }

    private static PaymentRow findRow(DBHandler dbHandler, String transactionID) throws SQLException {
        if (transactionID == null) {
            return null;
        }
        return execute(dbHandler, "SELECT pid, level, paymentdate, verified FROM dsg_subscribers WHERE transactionid = ?", stmt -> {
            stmt.setString(1, transactionID);
            try (ResultSet rs = stmt.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                PaymentRow row = new PaymentRow();
                row.pid = rs.getLong(1);
                row.level = rs.getInt(2);
                row.paymentDate = rs.getTimestamp(3);
                row.verified = rs.getInt(4) != 0;
                return row;
            }
        });
    }

    /** false when the transactionid already exists */
    private static boolean insertRow(DBHandler dbHandler, long pid, int level, java.util.Date paymentDate, String transactionID,
                                     double amount, boolean verified) throws SQLException {
        return execute(dbHandler, "INSERT INTO dsg_subscribers (pid, level, paymentdate, transactionid, amount, verified) VALUES (?, ?, ?, ?, ?, ?)", stmt -> {
            stmt.setLong(1, pid);
            stmt.setInt(2, level);
            stmt.setTimestamp(3, new Timestamp(paymentDate.getTime()));
            stmt.setString(4, transactionID);
            stmt.setDouble(5, amount);
            stmt.setInt(6, verified ? 1 : 0);
            try {
                stmt.executeUpdate();
                return true;
            } catch (SQLException e) {
                if (e instanceof SQLIntegrityConstraintViolationException || e.getErrorCode() == ER_DUP_ENTRY) {
                    return false;
                }
                throw e;
            }
        });
    }

    private static int update(DBHandler dbHandler, String sql, String transactionID) throws SQLException {
        return execute(dbHandler, sql, stmt -> {
            stmt.setString(1, transactionID);
            return stmt.executeUpdate();
        });
    }

    private static double totalSum(DBHandler dbHandler) throws SQLException {
        return execute(dbHandler, "SELECT SUM(amount) FROM dsg_subscribers", stmt -> {
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? rs.getDouble(1) : 0;
            }
        });
    }

}
