package org.pente.jive;

import com.jivesoftware.webwork.config.Configuration;
import com.jivesoftware.webwork.dispatcher.ServletDispatcher;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.util.Set;

/**
 * Jive's action dispatcher, limited to the forum actions listed here and to the views configured
 * for them in custom-actions.xml and actions.xml.
 */
public class SafeServletDispatcher extends ServletDispatcher {

    /**
     * The aliases in WEB-INF/classes/custom-actions.xml and in actions.xml (jiveforums.jar), without
     * the setup tool. Names are case-sensitive. A new alias must be added here to be reachable.
     */
    private static final Set<String> ALLOWED_ACTIONS = Set.of(
            // custom-actions.xml
            "doRedirect", "index", "forum", "thread", "message", "post", "attach", "editattach",
            "spell", "edit", "search", "settings", "watches", "editwatches", "lock", "unlock",
            "move", "delete", "branch",
            // only in actions.xml
            "login", "logout", "success", "account", "profile", "editprofile", "roster", "online",
            "emailPasswordToken", "resetPassword", "help");

    private static final String INCLUDE_SERVLET_PATH = "jakarta.servlet.include.servlet_path";

    @Override
    public void service(HttpServletRequest request, HttpServletResponse response) throws ServletException {
        // same path the parent takes the action from
        String path = (String) request.getAttribute(INCLUDE_SERVLET_PATH);
        if (path == null) {
            path = request.getServletPath();
        }

        if (!isAllowed(path)) {
            refuse(response, HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        // Jive's AttachAction reads the whole body into memory before it checks permissions
        if (isMultipart(request) && !isLoggedIn(request)) {
            refuse(response, HttpServletResponse.SC_FORBIDDEN);
            return;
        }

        super.service(new ConfiguredViewRequest(request), response);
    }

    private static void refuse(HttpServletResponse response, int status) throws ServletException {
        if (!response.isCommitted()) {
            try {
                response.sendError(status);
            } catch (IOException e) {
                // the parent's service() does not declare IOException
                throw new ServletException(e);
            }
        }
    }

    private static boolean isMultipart(HttpServletRequest request) {
        String type = request.getContentType();
        return type != null && type.trim().regionMatches(true, 0, "multipart/", 0, "multipart/".length());
    }

    /** LoginFilter sets "name" for a valid login, and to "guest" for crawler user agents. */
    private static boolean isLoggedIn(HttpServletRequest request) {
        String name = (String) request.getAttribute("name");
        return name != null && !name.trim().isEmpty() && !"guest".equalsIgnoreCase(name.trim());
    }

    public static boolean isAllowed(String path) {
        String action = actionName(path);
        return action != null && ALLOWED_ACTIONS.contains(action);
    }

    /**
     * The action the parent would run for this path, without its !command, or null if there is none.
     * Mirrors the parent's getActionName(), except that a path containing '?' is refused.
     */
    static String actionName(String path) {
        if (path == null || path.indexOf('?') != -1) {
            return null;
        }
        int start = path.lastIndexOf('/') + 1;
        int end = path.indexOf("." + Configuration.getString("webwork.action.extension"));
        if (end < start) {
            return null;
        }
        String name = path.substring(start, end);
        int command = name.lastIndexOf('!');
        return command == -1 ? name : name.substring(0, command);
    }

    /**
     * The parent's only getParameter() call looks for a view named after the action's result. It gets
     * null here, so the configured view is used. All other callers see the real parameters.
     */
    private static class ConfiguredViewRequest extends HttpServletRequestWrapper {

        private static final StackWalker CALLER =
                StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);

        ConfiguredViewRequest(HttpServletRequest request) {
            super(request);
        }

        @Override
        public String getParameter(String name) {
            if (CALLER.getCallerClass() == ServletDispatcher.class) {
                return null;
            }
            return super.getParameter(name);
        }
    }
}
