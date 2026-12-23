package org.pente.message;

import java.io.*;
import java.util.*;

import jakarta.servlet.*;
import jakarta.servlet.http.*;

import org.pente.gameServer.core.*;
import org.pente.gameServer.server.*;

import org.apache.log4j.*;

import org.pente.notifications.NotificationServer;

public class DSGMessageServlet extends HttpServlet {

    private static final long serialVersionUID = 4941111273665616899L;

    private static final Category log4j = Category.getInstance(
            DSGMessageServlet.class.getName());

    private static final String messagesPage = "/gameServer/myMessages.jsp";
    private static final String messagePage = "/gameServer/viewMessage.jsp";
    private static final String newMessagePage = "/gameServer/newMessage.jsp";
    private static final String mobileRedirectPage = "/gameServer/mobile/empty.jsp";

    private transient Resources resources;

    public void init(ServletConfig config) throws ServletException {

        super.init(config);

        ServletContext ctx = config.getServletContext();
        resources = (Resources) ctx.getAttribute(Resources.class.getName());
    }

    // expected params:
    // player - required (user logged in so will be there)
    // command - load, new, delete, view, reply - required
    // load
    //   start index - optional
    // create
    //   subject, body
    // delete
    //   mid's to delete
    // view
    //   mid to view
    // reply
    //   mid to reply to
    public void doGet(HttpServletRequest request,
                      HttpServletResponse response)
            throws ServletException, IOException {
        request.setCharacterEncoding("UTF-8");
        doPost(request, response);
    }

    public void doPost(HttpServletRequest request,
                       HttpServletResponse response)
            throws ServletException, IOException {

        request.setCharacterEncoding("UTF-8");

        String error = null;

        String errorRedirectPage = "/gameServer/myMessages.jsp";

        DSGPlayerStorer dsgPlayerStorer = resources.getDsgPlayerStorer();
        DSGMessageStorer dsgMessageStorer = resources.getDsgMessageStorer();

        String player = (String) request.getAttribute("name");
        DSGPlayerData playerData = null;

        String command = request.getParameter("command");

        if (command == null) {
            command = "load";
        }
        log4j.debug("DSGMessageServlet, command: " + command);

        // player must be logged in, so name will be populated
        try {
            playerData = dsgPlayerStorer.loadPlayer(player);
        } catch (DSGPlayerStoreException e) {
            log4j.error("DSGMessageServlet, problem loading player " + player, e);
            handleError(request, response,
                    "Database error, please try again later.", errorRedirectPage);
            return;
        }

        if (command.equals("load")) {

            // return to message screen
            try {
                String next = request.getParameter("next");
                long next_int = 0;
                try {
                    next_int = Long.parseLong(next);
                } catch (NumberFormatException e) {
                    log4j.error("DSGMessageServlet, invalid next: " + next);
                }
                List<DSGMessage> messages;
                if (next_int == 0) {
                    messages = dsgMessageStorer.getMessages(
                            playerData.getPlayerID());
                } else {
                    messages = dsgMessageStorer.getNextMessages(
                            playerData.getPlayerID(), next_int);
                }
                Collections.sort(messages, (m1, m2) -> m2.getCreationDate().compareTo(m1.getCreationDate()));
                request.setAttribute("messages", messages);
                if (next_int > 0) {
                    request.setAttribute("next", next);
                } else {
                    request.removeAttribute("next");
                }
                getServletContext().getRequestDispatcher(messagesPage).forward(
                        request, response);

            } catch (DSGMessageStoreException dmse) {
                log4j.error("DSGMessageServlet, problem loading messages " + player, dmse);

                handleError(request, response,
                        "Database error, please try again later.", errorRedirectPage);
                return;
            }
        } else if (command.equals("delete")) {

            String midStrs[] = request.getParameterValues("mid");
            if (midStrs != null) {
                int mids[] = new int[midStrs.length];
                for (int i = 0; i < mids.length; i++) {
                    mids[i] = -1;
                    if (midStrs[i] != null) {
                        try {
                            mids[i] = Integer.parseInt(midStrs[i]);
                        } catch (NumberFormatException nfe) {
                        }
                    }
                    if (mids[i] == -1) {
                        handleError(request, response, "Invalid message id.",
                                errorRedirectPage);
                        return;
                    }
                }
                for (int mid : mids) {
                    try {
                        // only messages sent to this player, the mid comes from the request
                        if (mid != 0 && MessageJsonServlet.canView(dsgMessageStorer.getMessage(mid), playerData.getPlayerID())) {
                            dsgMessageStorer.deleteMessage(mid);
                        }
                    } catch (DSGMessageStoreException dmse) {
                        log4j.error("MessageServlet delete error.", dmse);
                    }
                }
            }

            String isMobile = request.getParameter("mobile");
            if (isMobile == null) {
                response.sendRedirect("/gameServer/mymessages?command=load");
            } else {
                response.sendRedirect(mobileRedirectPage);
            }
        } else if (command.equals("view")) {

            errorRedirectPage = "/gameServer/viewMessage.jsp";
            try {
                String midStr = request.getParameter("mid");
                int mid = -1;
                if (midStr != null) {
                    try {
                        mid = Integer.parseInt(midStr);
                    } catch (NumberFormatException nfe) {
                    }
                }
                if (mid == -1) {
                    handleError(request, response, "Invalid message id.",
                            errorRedirectPage);
                    return;
                }

                DSGMessage m = dsgMessageStorer.getMessage(mid);
                if (m == null) {
                    handleError(request, response, "Message not found: " + mid,
                            errorRedirectPage);
                    return;
                }

                // if someone is trying to view someone elses message
                if (m.getToPid() != playerData.getPlayerID()) {
                    handleError(request, response, "Message not found: " + mid,
                            errorRedirectPage);
                    return;
                }
                request.setAttribute("message", m);

                // show the message this one replied to, only if the viewer
                // wrote it to this message's sender
                if (m.getReplyToMid() > 0) {
                    try {
                        DSGMessage parent = dsgMessageStorer.getMessage(
                                m.getReplyToMid(), true);
                        if (parent != null &&
                                parent.getFromPid() == playerData.getPlayerID() &&
                                parent.getToPid() == m.getFromPid()) {
                            request.setAttribute("replyToMessage", parent);
                        }
                    } catch (DSGMessageStoreException dmse) {
                        log4j.error("MessageServlet view, error loading reply-to message.", dmse);
                    }
                }

                if (!m.isRead()) {
                    dsgMessageStorer.readMessage(m);
                }

                getServletContext().getRequestDispatcher(messagePage).forward(
                        request, response);

            } catch (DSGMessageStoreException dmse) {
                log4j.error("MessageServlet view error.", dmse);
                handleError(request, response, "Database error, please try again later.", errorRedirectPage);
            }

        } else if (command.equals("reply")) {
            try {
                String midStr = request.getParameter("mid");
                int mid = -1;
                if (midStr != null) {
                    try {
                        mid = Integer.parseInt(midStr);
                    } catch (NumberFormatException nfe) {
                    }
                }
                if (mid == -1) {
                    handleError(request, response, "Invalid message id.",
                            errorRedirectPage);
                    return;
                }

                DSGMessage m = dsgMessageStorer.getMessage(mid);
                if (m == null) {
                    handleError(request, response, "Message not found: " + mid,
                            errorRedirectPage);
                    return;
                }
                // if someone is trying to reply to someone elses message
                if (m.getToPid() != playerData.getPlayerID()) {
                    handleError(request, response, "Message not found: " + mid,
                            errorRedirectPage);
                    return;
                }

                DSGPlayerData toPlayerData = dsgPlayerStorer.loadPlayer(m.getFromPid());
                if (!toPlayerData.isActive()) {
                    handleError(request, response, "Player not found.", errorRedirectPage);
                    return;
                }

                request.setAttribute("message", m);
                request.setAttribute("to", toPlayerData.getName());

                getServletContext().getRequestDispatcher(newMessagePage).forward(
                        request, response);

            } catch (DSGPlayerStoreException dpse) {
                log4j.error("MessageServlet, lookup player error.", dpse);
                handleError(request, response, "Player not found.", errorRedirectPage);
            } catch (DSGMessageStoreException dmse) {
                log4j.error("MessageServlet view error.", dmse);
                handleError(request, response, "Database error, please try again later.", errorRedirectPage);
            }
        } else if (command.equals("create")) {

            errorRedirectPage = "/gameServer/newMessage.jsp";
            String to = null;
            try {
                DSGMessage m = new DSGMessage();
                String body = request.getParameter("body");
                to = request.getParameter("to");
                String subject = request.getParameter("subject");

                if (body == null || body.equals("")) {
                    handleError(request, response, "You must enter a message.", errorRedirectPage);
                    return;
                } else if (to == null || to.equals("")) {
                    handleError(request, response, "You must enter who you are " +
                            "sending this message to.", errorRedirectPage);
                    return;
                } else if (subject == null || subject.equals("")) {
                    handleError(request, response, "You must enter a subject.", errorRedirectPage);
                    return;
                }

                DSGPlayerData toPlayerData = dsgPlayerStorer.loadPlayer(to);
                if (toPlayerData == null || !toPlayerData.isActive()) {
                    handleError(request, response, "Player " + to + " not found.", errorRedirectPage);
                    return;
                } else {
                    DSGIgnoreData i = resources.getDsgPlayerStorer().getIgnoreData(
                            toPlayerData.getPlayerID(), playerData.getPlayerID());
                    if (i != null && i.getIgnoreChat()) {
                        log4j.debug("Ignore chat");
                        handleError(request, response, "Player is ignoring your messages.", errorRedirectPage);
                        return;
                    }
                    org.pente.gameServer.kids.KidChatPolicy policy = resources.getKidChatPolicy();
                    if (policy != null && !policy.allowed(
                            playerData.getPlayerID(), toPlayerData.getPlayerID())) {
                        handleError(request, response, kidRefusedText(playerData), errorRedirectPage);
                        return;
                    }
                }

                m.setBody(body);
                m.setSubject(subject);
                m.setFromPid(playerData.getPlayerID());
                m.setToPid(toPlayerData.getPlayerID());
                m.setCreationDate(new Date());

                // optional link to the message being replied to, kept only if
                // the replier received it from the person they are writing to
                String replyToStr = request.getParameter("replyTo");
                if (replyToStr != null) {
                    try {
                        int replyTo = Integer.parseInt(replyToStr.trim());
                        if (replyTo > 0) {
                            DSGMessage parent = dsgMessageStorer.getMessage(replyTo, true);
                            if (parent != null &&
                                    parent.getToPid() == playerData.getPlayerID() &&
                                    parent.getFromPid() == toPlayerData.getPlayerID()) {
                                m.setReplyToMid(replyTo);
                            }
                        }
                    } catch (NumberFormatException nfe) {
                    } catch (DSGMessageStoreException dmse) {
                        log4j.error("MessageServlet create, error loading reply-to message.", dmse);
                    }
                }

                dsgMessageStorer.createMessage(m);

                NotificationServer notificationServer = resources.getNotificationServer();
                notificationServer.sendMessageNotification(playerData.getName(), toPlayerData.getPlayerID(), m.getMid(), m.getSubject());

                String isMobile = request.getParameter("mobile");
                if (isMobile == null) {
                    response.sendRedirect("/gameServer/mymessages?command=load");
                } else {
                    response.sendRedirect(mobileRedirectPage);
                }

            } catch (DSGPlayerStoreException dpse) {
                log4j.error("MessageServlet, lookup to player error.", dpse);
                handleError(request, response, "Player " + to + " not found.", errorRedirectPage);
                return;
            } catch (KidMessageRefusedException kmre) {
                log4j.info("MessageServlet create refused by kid rule: " + kmre.getMessage());
                handleError(request, response, kidRefusedText(playerData), errorRedirectPage);
            } catch (DSGMessageStoreException dmse) {
                log4j.error("MessageServlet create error.", dmse);
                handleError(request, response, "Database error, please try again later.", errorRedirectPage);
            }
        }

    }

    /** Kid senders see the kid text; anyone writing to a kid sees the ignore text. */
    private static String kidRefusedText(DSGPlayerData sender) {
        return sender.getParentPid() != null ?
                org.pente.gameServer.kids.KidAccountRules.KID_PM_ERROR :
                "Player is ignoring your messages.";
    }

    private void handleError(HttpServletRequest request,
                             HttpServletResponse response, String errorMessage, String page)
            throws ServletException, IOException {
        request.setAttribute("error", errorMessage);
        getServletContext().getRequestDispatcher(page).forward(
                request, response);
    }
}
