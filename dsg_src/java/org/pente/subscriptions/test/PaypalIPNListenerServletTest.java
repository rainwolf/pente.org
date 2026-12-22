package org.pente.subscriptions.test;

import java.lang.reflect.Proxy;
import java.util.*;

import jakarta.servlet.ServletConfig;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import junit.framework.TestCase;

import com.paypal.ipn.IPNMessage;

import org.pente.database.DBHandler;
import org.pente.gameServer.core.CacheDSGPlayerStorer;
import org.pente.gameServer.server.Resources;
import org.pente.message.DSGMessageStorer;
import org.pente.notifications.NotificationServer;
import org.pente.subscriptions.PaypalIPNListenerServlet;
import org.pente.turnBased.TBGameStorer;

/**
 * An IPN that PayPal did not verify must have no effect, and the request must
 * not be able to choose the PayPal mode or receiver. No network: validate() is
 * overridden.
 *
 * Run: ant test-one -Dtest=org.pente.subscriptions.test.PaypalIPNListenerServletTest
 */
public class PaypalIPNListenerServletTest extends TestCase {

    private final List<String> resourceUses = new ArrayList<>();
    private final List<Integer> statuses = new ArrayList<>();
    private Map<String, String> usedConfiguration;
    private final Map<String, String[]> parameters = new HashMap<>();

    public PaypalIPNListenerServletTest(String name) {
        super(name);
        parameters.put("txn_id", new String[]{"TEST-TXN"});
        parameters.put("txn_type", new String[]{"web_accept"});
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

    private void post(final boolean verified, String receiverEmail) throws Exception {
        PaypalIPNListenerServlet servlet = new PaypalIPNListenerServlet() {
            @Override
            protected boolean validate(IPNMessage ipn, Map<String, String> configurationMap) {
                usedConfiguration = configurationMap;
                return verified;
            }
        };

        final Resources resources = new Resources() {
            @Override
            public NotificationServer getNotificationServer() {
                resourceUses.add("getNotificationServer");
                return null;
            }

            @Override
            public CacheDSGPlayerStorer getDsgPlayerStorer() {
                resourceUses.add("getDsgPlayerStorer");
                return null;
            }

            @Override
            public TBGameStorer getTbGameStorer() {
                resourceUses.add("getTbGameStorer");
                return null;
            }

            @Override
            public DBHandler getDbHandler() {
                resourceUses.add("getDbHandler");
                return null;
            }

            @Override
            public DSGMessageStorer getDsgMessageStorer() {
                resourceUses.add("getDsgMessageStorer");
                return null;
            }
        };

        final Map<String, String> initParameters = new HashMap<>();
        initParameters.put("paypalMode", "live");
        initParameters.put("paypalEmail", "seller@example.com");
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

        parameters.put("receiver_email", new String[]{receiverEmail});
        HttpServletRequest request = fake(HttpServletRequest.class, (method, args) -> {
            if (method.equals("setCharacterEncoding")) return null;
            if (method.equals("getMethod")) return "POST";
            if (method.equals("getParameterMap")) return parameters;
            if (method.equals("getParameter")) {
                String[] values = parameters.get((String) args[0]);
                return values == null ? null : values[0];
            }
            throw new UnsupportedOperationException(method);
        });
        HttpServletResponse response = fake(HttpServletResponse.class, (method, args) -> {
            if (method.equals("setStatus")) {
                statuses.add((Integer) args[0]);
                return null;
            }
            throw new UnsupportedOperationException(method);
        });

        // HttpServlet.service dispatches the POST to doPost
        servlet.service((ServletRequest) request, (ServletResponse) response);
    }

    private interface Call {
        Object invoke(String method, Object[] args);
    }

    private static <T> T fake(Class<T> type, Call call) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> call.invoke(method.getName(), args)));
    }
}
