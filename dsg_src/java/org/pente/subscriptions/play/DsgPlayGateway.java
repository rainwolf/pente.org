package org.pente.subscriptions.play;

import java.util.Date;

import org.pente.gameServer.core.CacheDSGPlayerStorer;
import org.pente.gameServer.core.DSGPlayerData;
import org.pente.gameServer.core.DSGPlayerStoreException;
import org.pente.gameServer.core.NameEffect;
import org.pente.gameServer.tourney.TourneyStorer;
import org.pente.gameServer.tourney.VacationPurchaseRule;
import org.pente.message.DSGMessage;
import org.pente.message.DSGMessageStorer;
import org.pente.notifications.NotificationServer;
import org.pente.turnBased.CacheTBStorer;
import org.pente.turnBased.TBVacation;

/** PlayerGateway over the live storers, following IOSReceiptServlet's grant side effects. */
public class DsgPlayGateway implements PlayerGateway {

    /** sender of the thank-you message, as in IOSReceiptServlet */
    private static final long ADMIN_PID = 23000000016237L;
    /** default name colour for new subscribers, as in IOSReceiptServlet */
    private static final int DEFAULT_SUBSCRIBER_COLOR = -16751616;

    private final CacheDSGPlayerStorer playerStorer;
    private final CacheTBStorer tbStorer;
    private final TourneyStorer tourneyStorer;
    private final DSGMessageStorer messageStorer;
    private final NotificationServer notificationServer;
    /** "Google Play" or "App Store": the first words of the admin push after a grant */
    private final String storeName;

    public DsgPlayGateway(CacheDSGPlayerStorer playerStorer, CacheTBStorer tbStorer, TourneyStorer tourneyStorer,
                          DSGMessageStorer messageStorer, NotificationServer notificationServer) {
        this(playerStorer, tbStorer, tourneyStorer, messageStorer, notificationServer, "Google Play");
    }

    public DsgPlayGateway(CacheDSGPlayerStorer playerStorer, CacheTBStorer tbStorer, TourneyStorer tourneyStorer,
                          DSGMessageStorer messageStorer, NotificationServer notificationServer, String storeName) {
        this.playerStorer = playerStorer;
        this.tbStorer = tbStorer;
        this.tourneyStorer = tourneyStorer;
        this.messageStorer = messageStorer;
        this.notificationServer = notificationServer;
        this.storeName = storeName;
    }

    /** the tier either store sells under this id, or null */
    private static SubscriptionTier tierOf(String productId) {
        SubscriptionTier tier = SubscriptionTier.ofPlay(productId);
        return tier != null ? tier : SubscriptionTier.ofApple(productId);
    }

    /** the tier's title for either store's product id, else the id itself */
    public static String productName(String productId) {
        SubscriptionTier tier = tierOf(productId);
        return tier == null ? productId : tier.title;
    }

    /** the admin push sent after every grant, e.g. "Google Play Patron (new) for rainwolf" */
    public static String grantAlert(String storeName, String productId, PlayClassification classification, String name) {
        return storeName + " " + productName(productId) + " (" + classification.name().toLowerCase() + ") for " + name;
    }

    /** the admin push after a move to a higher tier, e.g. "Google Play Patron (moved up) for rainwolf" */
    public static String movedUpAlert(String storeName, String productId, String name) {
        return storeName + " " + productName(productId) + " (moved up) for " + name;
    }

    public static String movedUpSubject(SubscriptionTier tier) {
        return "You are now a " + tier.title;
    }

    public static String movedUpBody(SubscriptionTier tier) {
        return "Hi there,\n\n Thank you for moving up to " + tier.title + ". You keep everything you had"
                + (bringsNameEffects(tier) ? ", and your name can now be animated:"
                        + " pick an effect under Supporter Settings in your profile." : ".")
                + "\n\nHave oodles of fun here at pente.org."
                + "\n\nPS: if you have any questions, feel free to reply to this message.";
    }

    /** true for the lowest tier with animated names: whoever moves up from there already had them */
    private static boolean bringsNameEffects(SubscriptionTier tier) {
        for (SubscriptionTier lower : SubscriptionTier.values()) {
            if (lower.rank < tier.rank && NameEffect.isAllowed(lower.level)) {
                return false;
            }
        }
        return NameEffect.isAllowed(tier.level);
    }

    /** whole vacation days in a TBVacation, 0 when there is none */
    public static int daysLeft(TBVacation vacation) {
        return vacation == null ? 0 : Math.max(0, vacation.getHoursLeft()) / 24;
    }

    private DSGPlayerData load(long pid) throws PlayStoreException {
        try {
            DSGPlayerData data = playerStorer.loadPlayer(pid);
            if (data == null) {
                throw new PlayStoreException("unknown pid " + pid);
            }
            return data;
        } catch (DSGPlayerStoreException e) {
            throw new PlayStoreException("loadPlayer " + pid + " failed", e);
        }
    }

    public Long subscriptionExpirationMs(long pid) throws PlayStoreException {
        Date expiration = load(pid).getSubscriptionExpiration();
        return expiration == null ? null : Long.valueOf(expiration.getTime());
    }

    public boolean vacationAllowed(long pid) throws PlayStoreException {
        String name = load(pid).getName();
        try {
            return VacationPurchaseRule.vacationAllowed(name, tourneyStorer);
        } catch (Throwable t) {
            throw new PlayStoreException("vacation rule for " + name + " failed", t);
        }
    }

    public void addVacationDays(long pid, int days) {
        tbStorer.addExtraTBVacationDays(pid, days);
    }

    public int vacationDaysLeft(long pid) {
        return daysLeft(tbStorer.getTBVacation(pid));
    }

    public void granted(long pid, String productId, PlayClassification classification) throws PlayStoreException {
        DSGPlayerData data = load(pid);
        int vacationDays = PlayProducts.vacationDays(productId);
        String subject = null;
        String body = null;
        if (classification == PlayClassification.NEW) {
            if (vacationDays > 0) {
                subject = "Vacation days purchase successful";
                body = "Hi there,\n\n Thank you for your purchase, " + vacationDays
                        + " extra turn-based vacation days were added to your account. They do not roll over to next year."
                        + "\n\nPS: if you have any questions, feel free to reply to this message.";
            } else {
                subject = "Subscription purchase successful";
                body = "Hi there,\n\n Thank you for subscribing to pente.org. Your contribution will help us endure"
                        + " and flourish for years to come.\n\nHave oodles of fun here at pente.org."
                        + "\n\nPS: if you have any questions, feel free to reply to this message.";
            }
        }
        applyGrantEffects(data, vacationDays == 0, subject, body);
        notificationServer.sendAdminNotification(grantAlert(storeName, productId, classification, data.getName()));
    }

    public void movedUp(long pid, String productId) throws PlayStoreException {
        DSGPlayerData data = load(pid);
        SubscriptionTier tier = tierOf(productId);
        applyGrantEffects(data, true, movedUpSubject(tier), movedUpBody(tier));
        notificationServer.sendAdminNotification(movedUpAlert(storeName, productId, data.getName()));
    }

    /** default name colour for a subscriber, the message when there is a subject, refreshPlayer */
    private void applyGrantEffects(DSGPlayerData data, boolean subscriber, String subject, String body)
            throws PlayStoreException {
        try {
            if (subscriber && data.getNameColorRGB() == 0) {
                data.setNameColorRGB(DEFAULT_SUBSCRIBER_COLOR);
                playerStorer.updatePlayer(data);
            }
            DSGMessage message = null;
            if (subject != null) {
                message = new DSGMessage();
                message.setCreationDate(new Date());
                message.setFromPid(ADMIN_PID);
                message.setToPid(data.getPlayerID());
                message.setSubject(subject);
                message.setBody(body);
                messageStorer.createMessage(message);
            }
            playerStorer.refreshPlayer(data.getName());
            if (message != null) {
                notificationServer.sendMessageNotification("rainwolf", message.getToPid(), message.getMid(), message.getSubject());
            }
        } catch (Exception e) {
            throw new PlayStoreException("grant side effects for " + data.getName() + " failed", e);
        }
    }

    public void entitlementChanged(long pid) throws PlayStoreException {
        String name = load(pid).getName();
        try {
            playerStorer.refreshPlayer(name);
        } catch (DSGPlayerStoreException e) {
            throw new PlayStoreException("refreshPlayer " + name + " failed", e);
        }
    }

    public void adminAlert(String message) {
        notificationServer.sendAdminNotification(message);
    }
}
