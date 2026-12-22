package org.pente.filter.test;

import jakarta.servlet.FilterChain;
import jakarta.servlet.FilterConfig;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.ServletContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import junit.framework.TestCase;
import org.pente.gameServer.client.web.LoginFilter;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;

/** The login and admin rules apply to the path Tomcat serves, however the address is written. No player is logged in. */
public class LoginFilterPathTest extends TestCase {

    private static final String ADMIN_PAGE = "/gameServer/admin/fixPID.jsp";

    private final Map<String, Object> attributes = new HashMap<>();
    private int error;
    private boolean served;
    private String forwardedTo;

    public LoginFilterPathTest(String name) {
        super(name);
    }

    public void testAdminPageIsHidden() throws Exception {
        request(ADMIN_PAGE, ADMIN_PAGE, null);
        assertHidden();
    }

    public void testEncodedAdminPageIsHidden() throws Exception {
        request("/gameServer/%61dmin/fixPID.jsp", ADMIN_PAGE, null);
        assertHidden();
    }

    public void testExemptPrefixDoesNotOpenAdminPage() throws Exception {
        for (String prefix : new String[]{"/res/..", "/gameServer/images/../..", "/gameServer/js/%2e%2e/..", "/gameServer/lib/..;x/.."}) {
            request(prefix + ADMIN_PAGE, ADMIN_PAGE, null);
            assertHidden();
        }
    }

    public void testAdminInPathInfoIsHidden() throws Exception {
        request("/servlet/JiveServlet/%61dmin", "/servlet/JiveServlet", "/admin");
        assertHidden();
    }

    public void testEncodedRestrictedPageIsHidden() throws Exception {
        request("/servlet/%43hangeProfileServlet", "/servlet/ChangeProfileServlet", null);
        assertHidden();
    }

    public void testLoginPageNeedsLogin() throws Exception {
        for (String uri : new String[]{"/gameServer/profile", "/gameServer/%70rofile", "/gameServer/profile;x=1", "/res/../gameServer/profile"}) {
            request(uri, "/gameServer/profile", null);
            assertTrue(uri, !served);
            assertEquals(uri, "/gameServer/login.jsp", forwardedTo);
            assertEquals("the form posts back to the address as sent", uri, attributes.get("loginAction"));
        }
    }

    public void testLoginFormPostsToThisSite() throws Exception {
        for (String slashes : new String[]{"//", "///"}) {
            request(slashes + "example.com/gameServer/profile", "/example.com/gameServer/profile", null);
            assertEquals("/gameServer/login.jsp", forwardedTo);
            assertEquals("/example.com/gameServer/profile", attributes.get("loginAction"));
        }
    }

    public void testExemptAndOpenPagesAreServed() throws Exception {
        for (String path : new String[]{"/gameServer/images/a.png", "/res/css/main.css", "/favicon.ico", "/gameServer/stats", "/index.jsp"}) {
            request(path, path, null);
            assertTrue(path, served);
            assertEquals(path, 0, error);
        }
    }

    private void assertHidden() {
        assertEquals(404, error);
        assertTrue(!served);
        assertNull(forwardedTo);
    }

    private void request(String uri, String servletPath, String pathInfo) throws Exception {
        attributes.clear();
        error = 0;
        served = false;
        forwardedTo = null;

        ServletContext context = proxy(ServletContext.class, (p, method, args) ->
                method.getName().equals("getRequestDispatcher")
                        ? proxy(RequestDispatcher.class, (p2, m2, a2) -> {
                            forwardedTo = (String) args[0];
                            return null;
                        })
                        : null);
        FilterConfig config = proxy(FilterConfig.class, (p, method, args) -> {
            switch (method.getName()) {
                case "getServletContext": return context;
                case "getInitParameter": return "/gameServer/login.jsp";
                default: return null;
            }
        });
        HttpServletRequest request = proxy(HttpServletRequest.class, (p, method, args) -> {
            switch (method.getName()) {
                case "getRequestURI": return uri;
                case "getServletPath": return servletPath;
                case "getPathInfo": return pathInfo;
                case "getContextPath": return "";
                case "setAttribute": return attributes.put((String) args[0], args[1]);
                default: return null;
            }
        });
        HttpServletResponse response = proxy(HttpServletResponse.class, (p, method, args) -> {
            if (method.getName().equals("sendError")) {
                error = (Integer) args[0];
            }
            return null;
        });

        LoginFilter filter = new LoginFilter();
        filter.init(config);
        filter.doFilter(request, response, (FilterChain) (req, res) -> served = true);
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }
}
