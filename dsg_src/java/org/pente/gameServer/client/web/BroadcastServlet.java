package org.pente.gameServer.client.web;

/**
 * Created by waliedothman on 01/02/2017.
 */

import org.apache.log4j.Category;
import org.pente.gameServer.core.*;
import org.pente.gameServer.kids.KidAccountRules;
import org.pente.gameServer.kids.KidChatPolicy;
import org.pente.gameServer.server.AppClient;
import org.pente.gameServer.server.Resources;
import org.pente.message.DSGMessage;
import org.pente.message.DSGMessageStoreException;
import org.pente.message.DSGMessageStorer;
import org.pente.message.KidMessageRefusedException;
import org.pente.notifications.NotificationServer;

import jakarta.servlet.ServletConfig;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;

public class BroadcastServlet extends HttpServlet {
    private static final long serialVersionUID = -89277998691214889L;

    private static final String errorRedirectPage = "/gameServer/error.jsp";


    private static final Category log4j =
            Category.getInstance(FollowerServlet.class.getName());

    private transient DSGFollowerStorer followerStorer;
    private transient DSGPlayerStorer dsgPlayerStorer;
    private transient NotificationServer notificationServer;
    private transient DSGMessageStorer dsgMessageStorer;
    private transient KidChatPolicy kidChatPolicy;

    private transient ServletContext ctx;

    public void init(ServletConfig config) throws ServletException {

        super.init(config);

        try {
            ctx = getServletContext();
            Resources resources = (Resources)
                    ctx.getAttribute(Resources.class.getName());
            followerStorer = resources.getFollowerStorer();
            dsgPlayerStorer = resources.getDsgPlayerStorer();
            notificationServer = resources.getNotificationServer();
            dsgMessageStorer = resources.getDsgMessageStorer();
            kidChatPolicy = resources.getKidChatPolicy();
        } catch (Throwable t) {
            log4j.error("Problem in init()", t);
        }
    }

    public void doGet(HttpServletRequest request,
                      HttpServletResponse response)
            throws ServletException, IOException {
        doPost(request, response);
    }

    public void doPost(final HttpServletRequest request,
                       final HttpServletResponse response)
            throws ServletException, IOException {

        String error = null;
        String player = (String) request.getAttribute("name");
        String game = request.getParameter("game");
        String sendTo = request.getParameter("sendTo");
        DSGPlayerData playerData = null, followPlayerData = null, unFollowPlayerData = null;
        if (player == null) {
            handleError(request, response, "not logged in");
            return;
        }
        try {
            playerData = dsgPlayerStorer.loadPlayer(player);
        } catch (DSGPlayerStoreException e) {
            e.printStackTrace();
            log4j.error("FollowerServlet error loading player: " + player);
            handleError(request, response, "database error, try again later");
            return;
        }

        if (playerData.getParentPid() != null) {
            handleError(request, response, KidAccountRules.KID_BROADCAST_ERROR);
            return;
        }

        if (!notificationServer.canBroadcast(playerData.getPlayerID())) {
            handleError(request, response, "You can't broadcast more than once per hour.");
            return;
        }

        if (!playerData.hasPlayerDonated()) {
            handleError(request, response, AppClient.isBrowser(request.getParameter("mobile"), request.getHeader("User-Agent"))
                    ? "Broadcasting to followers or friends is only available to supporters"
                    : "Broadcasting to followers or friends is only available to subscribers");
            return;
        }

        List<Long> recipients;
        if (sendTo == null) {
            handleError(request, response, "no recipients specified");
            return;
        }
        try {
            if (sendTo.equals("followers")) {
                recipients = followerStorer.getFollowers(playerData.getPlayerID());
            } else {
                recipients = followerStorer.getFriends(playerData.getPlayerID());
            }
        } catch (DSGFollowerStoreException e) {
            log4j.error("BroadcastServlet: error getting recipients " + e);
            handleError(request, response, "error getting recipients");
            return;
        }

        for (long pid : recipients) {
            if (kidChatPolicy != null && !kidChatPolicy.allowed(playerData.getPlayerID(), pid)) {
                continue;
            }
            DSGMessage message = new DSGMessage();
            message.setCreationDate(new java.util.Date());
            message.setFromPid(playerData.getPlayerID());
            message.setToPid(pid);
            message.setSubject("live game room alert");
            message.setBody("I'm looking for players to play live " + game + " games.\n\n" +
                    "Reply to this message if interested.\n\n" +
                    "You are receiving this message because you are following " + player +
                    "\n\nThis is an automated server message.");
            try {
                dsgMessageStorer.createMessage(message);
            } catch (KidMessageRefusedException e) {
                log4j.info("BroadcastServlet: kid rule refused broadcast to " + pid + ": " + e.getMessage());
                continue;
            } catch (DSGMessageStoreException e) {
                log4j.error("BroadcastServlet: error sending messages " + e);
                handleError(request, response, "error sending messages");
                return;
            }
            notificationServer.sendBroadcastNotification(player, game, pid);
        }
        if (!"iostest".equals(player)) {
            notificationServer.storeBroadcastDate(playerData.getPlayerID());
        }

        if (request.getParameter("mobile") == null) {
            response.sendRedirect("/gameServer/index.jsp");
        } else {
            response.sendRedirect("/gameServer/tb/empty.jsp");
        }
    }


    private void handleError(HttpServletRequest request,
                             HttpServletResponse response, String errorMessage) throws ServletException,
            IOException {
        request.setAttribute("error", errorMessage);
        getServletContext().getRequestDispatcher(errorRedirectPage).forward(
                request, response);
    }

}
