package org.pente.jive.test;

import com.jivesoftware.util.MultipartParamUtils;
import com.jivesoftware.webwork.action.Action;
import com.jivesoftware.webwork.action.ActionContext;
import com.jivesoftware.webwork.config.Configuration;
import com.jivesoftware.webwork.config.DefaultConfiguration;
import com.jivesoftware.webwork.dispatcher.ServletDispatcher;
import jakarta.servlet.ReadListener;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.ServletConfig;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import junit.framework.TestCase;
import org.pente.jive.SafeServletDispatcher;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.InputStream;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Runs the real jivebase.jar dispatcher, action factory and view mapping, with the shipped
 * webwork.properties, custom-actions.xml and actions.xml. Only doRedirect runs its real action; the
 * others need a Jive database, so their aliases point at ProbeAction. Run from the repository root.
 */
public class SafeServletDispatcherTest extends TestCase {

    private static final String FORUMS = "/gameServer/forums/";
    private static final File HTTPDOCS = new File("dsg_src/httpdocs");

    private static final String UPLOAD_TYPE = "multipart/form-data; boundary=b";
    private static final String UPLOAD_BODY = "--b\r\n"
            + "Content-Disposition: form-data; name=\"subject\"\r\n\r\nhello\r\n--b\r\n"
            + "Content-Disposition: form-data; name=\"attachFile0\"; filename=\"a.txt\"\r\n"
            + "Content-Type: text/plain\r\n\r\nfile text\r\n--b--\r\n";

    private static final Map<String, String> CUSTOM_VIEWS = new TreeMap<>();
    private static final Map<String, String> STOCK_VIEWS = new TreeMap<>();
    private static final Set<String> CUSTOM_ALIASES = new TreeSet<>();
    private static final Set<String> STOCK_ALIASES = new TreeSet<>();

    /** Settings that take precedence over the shipped ones. */
    private static final Map<String, String> OVERRIDES = new HashMap<>();

    static {
        try {
            File classes = new File(HTTPDOCS, "WEB-INF/classes");
            URLClassLoader loader = new URLClassLoader(new URL[]{classes.toURI().toURL()},
                    SafeServletDispatcherTest.class.getClassLoader());
            Thread.currentThread().setContextClassLoader(loader);
            load(loader, "custom-actions.xml", CUSTOM_ALIASES, CUSTOM_VIEWS);
            load(loader, "actions.xml", STOCK_ALIASES, STOCK_VIEWS);

            for (String alias : nonSetupAliases()) {
                if (!alias.equals("doRedirect")) {
                    OVERRIDES.put(alias + ".jspa", ProbeAction.class.getName());
                }
            }
            OVERRIDES.put("chainTarget.jspa", ChainTargetAction.class.getName());
            OVERRIDES.put("chainTarget.done", "chainTarget.jsp");

            final Configuration shipped = new DefaultConfiguration();
            Configuration.setConfiguration(new Configuration() {
                @Override
                public Object getImpl(String name) {
                    String value = OVERRIDES.get(name);
                    return value != null ? value : shipped.getImpl(name);
                }
            });
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    public SafeServletDispatcherTest(String name) {
        super(name);
    }

    /** Returns a result chosen by the test and records what the action could read. */
    public static class ProbeAction implements Action {
        static int runs;
        static String result;
        static String readParameter;
        static String readMapValue;
        static String forumID;
        static String subject;
        static String attachment;

        public void setForumID(String value) {
            forumID = value;
        }

        @Override
        public String execute() throws Exception {
            runs++;
            if (ActionContext.getContext().getRequest().getContentType() != null) {
                // as Jive's AttachAction does
                MultipartParamUtils params =
                        new MultipartParamUtils(ActionContext.getContext().getRequest(), 1024 * 1024);
                subject = params.getParameter("subject");
                InputStream data = params.getParameterData("attachFile0");
                attachment = data == null ? null : new String(data.readAllBytes(), StandardCharsets.UTF_8);
            }
            readParameter = ActionContext.getContext().getRequest().getParameter(result);
            String[] values = (String[]) ActionContext.getContext().getParameters().get(result);
            readMapValue = values == null ? null : values[0];
            return result;
        }
    }

    public static class ChainTargetAction implements Action {
        static int runs;
        static String value;

        public void setValue(String v) {
            value = v;
        }

        @Override
        public String execute() {
            runs++;
            return "done";
        }
    }

    @Override
    protected void setUp() {
        ProbeAction.runs = 0;
        ProbeAction.result = "success";
        ProbeAction.readParameter = null;
        ProbeAction.readMapValue = null;
        ProbeAction.forumID = null;
        ProbeAction.subject = null;
        ProbeAction.attachment = null;
        ChainTargetAction.runs = 0;
        ChainTargetAction.value = null;
    }

    // --- view selection ---

    public void testStockDispatcherForwardsToParameter() throws Exception {
        Exchange e = new Exchange("doRedirect.jspa").param("error", "/other.jsp");
        e.run(new ServletDispatcher());
        assertEquals("/other.jsp", e.forwardedTo);
    }

    public void testForwardUsesConfiguredView() throws Exception {
        Exchange e = new Exchange("doRedirect.jspa").param("error", "/other.jsp");
        e.run(new SafeServletDispatcher());
        assertEquals(FORUMS + "error.jsp", e.forwardedTo);
        assertNull(e.status);
    }

    public void testStockDispatcherChainsToParameter() throws Exception {
        Exchange e = new Exchange("doRedirect.jspa").param("error", "chainTarget.jspa?value=x");
        e.run(new ServletDispatcher());
        assertEquals(1, ChainTargetAction.runs);
        assertEquals("x", ChainTargetAction.value);
        assertEquals(FORUMS + "chainTarget.jsp", e.forwardedTo);
    }

    public void testChainIgnoresParameter() throws Exception {
        Exchange e = new Exchange("doRedirect.jspa").param("error", "chainTarget.jspa?value=x");
        e.run(new SafeServletDispatcher());
        assertEquals(0, ChainTargetAction.runs);
        assertEquals(FORUMS + "error.jsp", e.forwardedTo);
    }

    public void testConfiguredChainStillRuns() throws Exception {
        OVERRIDES.put("forum.chain", "chainTarget.jspa?value=configured");
        ProbeAction.result = "chain";
        Exchange e = new Exchange("forum.jspa").param("done", "/other.jsp");
        e.run(new SafeServletDispatcher());
        assertEquals(1, ChainTargetAction.runs);
        assertEquals("configured", ChainTargetAction.value);
        assertEquals(FORUMS + "chainTarget.jsp", e.forwardedTo);
    }

    public void testEveryConfiguredResultNameIgnoresParameter() throws Exception {
        Set<String> results = new TreeSet<>();
        for (String key : allViews().keySet()) {
            results.add(key.substring(key.lastIndexOf('.') + 1));
        }
        assertTrue(results.contains("success-newreply"));
        for (String result : results) {
            OVERRIDES.put("lock." + result, "configured-" + result + ".jsp");
            ProbeAction.result = result;

            Exchange stock = new Exchange("lock.jspa").param(result, "/other.jsp");
            stock.run(new ServletDispatcher());
            assertEquals(result, "/other.jsp", stock.forwardedTo);

            Exchange safe = new Exchange("lock.jspa").param(result, "/other.jsp");
            safe.run(new SafeServletDispatcher());
            assertEquals(result, FORUMS + "configured-" + result + ".jsp", safe.forwardedTo);
        }
    }

    public void testActionAndJspStillSeeParameters() throws Exception {
        Exchange e = new Exchange("index.jspa").param("success", "kept").param("forumID", "7");
        e.run(new SafeServletDispatcher());
        assertEquals("kept", ProbeAction.readParameter);
        assertEquals("kept", ProbeAction.readMapValue);
        assertEquals("7", ProbeAction.forumID);
        assertEquals(FORUMS + "main.jsp", e.forwardedTo);
        assertEquals("kept", e.viewParameter);
        assertEquals("kept", e.viewMapValue);
    }

    // --- allowed actions ---

    public void testOtherActionsAreNotFound() throws Exception {
        Set<String> names = new LinkedHashSet<>();
        for (String alias : List.of("setup.index", "setup.usersystem", "setup.datasource", "setup.email",
                "setup.adminacct", "setup.SetupAction", "setup.UserSystemSetupAction",
                "setup.DatasourceSetupAction", "setup.EmailSetupAction", "setup.AdminSetupAction",
                "com.jivesoftware.forum.action.setup.AdminSetupAction",
                "ForumCategoryAction", "util.RedirectAction", "redirect", "cardpane", "chainTarget",
                "Setup.index", "SETUP.INDEX", "Index", "INDEX", "doredirect", " index", "index ", "")) {
            names.add(alias);
            names.add(alias + "!default");
            names.add(alias + "!execute");
            names.add(alias + "!");
        }
        names.add("index!a!b");
        names.add("!index");
        for (String name : names) {
            Exchange e = new Exchange(name + ".jspa").param("command", "default");
            e.run(new SafeServletDispatcher());
            e.assertNotFound(name);
        }
        for (String path : List.of("/a.jspa/index.jspa", "/index.jspa?a.jspa", "/index", "index", "")) {
            Exchange e = new Exchange("");
            e.servletPath = path;
            e.run(new SafeServletDispatcher());
            e.assertNotFound(path);
        }
        assertEquals(0, ProbeAction.runs);
        assertEquals(0, ChainTargetAction.runs);
    }

    public void testForumActionsRun() throws Exception {
        OVERRIDES.put("ok", "ok.jsp");
        ProbeAction.result = "ok";
        int runs = 0;
        for (String alias : nonSetupAliases()) {
            if (alias.equals("doRedirect")) {
                continue;
            }
            for (String command : List.of("", "!default", "!execute")) {
                Exchange e = new Exchange(alias + command + ".jspa").param("command", "default");
                e.run(new SafeServletDispatcher());
                assertNull(alias, e.status);
                assertEquals(alias, FORUMS + "ok.jsp", e.forwardedTo);
                assertEquals(alias, ++runs, ProbeAction.runs);
            }
        }
    }

    public void testRedirectActionStillRedirects() throws Exception {
        Exchange e = new Exchange("doRedirect.jspa").param("url", "index.jspa");
        e.run(new SafeServletDispatcher());
        assertEquals("index.jspa", e.redirectedTo);
        assertNull(e.forwardedTo);
    }

    public void testIncludeUsesIncludedPath() throws Exception {
        Exchange refused = new Exchange("index.jspa");
        refused.attributes.put("jakarta.servlet.include.servlet_path", FORUMS + "setup.index.jspa");
        refused.run(new SafeServletDispatcher());
        refused.assertNotFound("include");

        Exchange allowed = new Exchange("page.jsp");
        allowed.attributes.put("jakarta.servlet.include.servlet_path", FORUMS + "index.jspa");
        allowed.param("success", "/other.jsp").run(new SafeServletDispatcher());
        assertEquals(FORUMS + "main.jsp", allowed.included);
        assertNull(allowed.forwardedTo);
    }

    public void testCommittedResponseIsLeftAlone() throws Exception {
        Exchange e = new Exchange("setup.index.jspa");
        e.committed = true;
        e.run(new SafeServletDispatcher());
        assertNull(e.status);
        assertNull(e.forwardedTo);
    }

    // --- uploads ---

    public void testStockDispatcherReadsAnonymousUpload() throws Exception {
        Exchange e = upload("attach", null);
        e.run(new ServletDispatcher());
        assertEquals(1, ProbeAction.runs);
        assertTrue(e.bodyOpened);
    }

    public void testUploadWithoutLoginIsRefusedUnread() throws Exception {
        for (String name : new String[]{null, "", " ", "guest", "Guest", " guest "}) {
            for (String type : List.of(UPLOAD_TYPE, "Multipart/Form-Data; boundary=b", "multipart/mixed",
                    " multipart/form-data; boundary=b")) {
                for (String action : List.of("attach", "editattach", "post", "index", "attach!default")) {
                    Exchange e = upload(action, name);
                    e.contentType = type;
                    e.run(new SafeServletDispatcher());
                    String message = action + " " + type + " " + name;
                    assertEquals(message, Integer.valueOf(403), e.status);
                    assertTrue(message, !e.bodyOpened);
                    assertNull(message, e.forwardedTo);
                }
            }
        }
        assertEquals(0, ProbeAction.runs);
    }

    public void testMemberCanAttach() throws Exception {
        for (String action : List.of("attach", "editattach")) {
            ProbeAction.attachment = null;
            Exchange e = upload(action, "player1");
            e.run(new SafeServletDispatcher());
            assertNull(e.status);
            assertEquals("hello", ProbeAction.subject);
            assertEquals("file text", ProbeAction.attachment);
            assertEquals(FORUMS + "ok.jsp", e.forwardedTo);
        }
    }

    public void testOtherRequestsWithoutLoginStillRun() throws Exception {
        for (String type : new String[]{null, "application/x-www-form-urlencoded", "text/plain"}) {
            ProbeAction.runs = 0;
            Exchange e = new Exchange("index.jspa");
            e.contentType = type;
            e.run(new SafeServletDispatcher());
            assertNull(type, e.status);
            assertEquals(type, 1, ProbeAction.runs);
        }
    }

    public void testRefusedUploadLeavesCommittedResponseAlone() throws Exception {
        Exchange e = upload("attach", null);
        e.committed = true;
        e.run(new SafeServletDispatcher());
        assertNull(e.status);
        assertTrue(!e.bodyOpened);
        assertEquals(0, ProbeAction.runs);
    }

    /** An upload to an action that reads the body; name is what LoginFilter set, or null. */
    private static Exchange upload(String action, String name) {
        OVERRIDES.put("ok", "ok.jsp");
        ProbeAction.result = "ok";
        Exchange e = new Exchange(action + ".jspa");
        e.contentType = UPLOAD_TYPE;
        e.attributes.put("name", name);
        return e;
    }

    // --- shipped configuration ---

    public void testAllowlistMatchesShippedAliases() {
        assertTrue(CUSTOM_ALIASES.contains("setup.adminacct") && STOCK_ALIASES.contains("setup.adminacct"));
        Set<String> all = new TreeSet<>(CUSTOM_ALIASES);
        all.addAll(STOCK_ALIASES);
        for (String alias : all) {
            assertEquals(alias, !alias.startsWith("setup."),
                    SafeServletDispatcher.isAllowed(FORUMS + alias + ".jspa"));
        }
    }

    public void testViewsOfAllowedActionsLeadOnlyToAllowedActions() {
        int checked = 0;
        for (Map<String, String> views : List.of(CUSTOM_VIEWS, STOCK_VIEWS)) {
            for (Map.Entry<String, String> view : views.entrySet()) {
                if (view.getKey().startsWith("setup.")) {
                    continue;
                }
                for (String name : actionReferences(view.getValue())) {
                    // named in a view, but neither an alias nor a class: not found before this check too
                    if (!name.equals("postModSuccess")) {
                        assertTrue(view.toString(), SafeServletDispatcher.isAllowed("/" + name + ".jspa"));
                        checked++;
                    }
                }
            }
        }
        assertTrue(checked > 50);
    }

    public void testEveryActionLinkedFromPagesIsAllowed() throws Exception {
        List<Path> pages;
        try (Stream<Path> files = Files.walk(HTTPDOCS.toPath())) {
            pages = files.filter(f -> f.toString().matches(".*\\.jspf?")).collect(Collectors.toList());
        }
        Set<String> names = new TreeSet<>();
        for (Path page : pages) {
            names.addAll(actionReferences(Files.readString(page, StandardCharsets.ISO_8859_1)));
        }
        assertTrue(names.containsAll(List.of("index", "forum", "thread", "post", "search", "watches")));
        // preview.jsp posts to an action that has neither an alias nor a class
        names.remove("preview");
        for (String name : names) {
            assertTrue(name, SafeServletDispatcher.isAllowed(FORUMS + name + ".jspa"));
        }
    }

    public void testWebXmlUsesSafeDispatcher() throws Exception {
        String xml = Files.readString(new File(HTTPDOCS, "WEB-INF/web.xml").toPath());
        assertTrue(Pattern.compile("<servlet-name>action</servlet-name>\\s*<servlet-class>"
                + Pattern.quote(SafeServletDispatcher.class.getName()) + "</servlet-class>").matcher(xml).find());
        assertEquals(-1, xml.indexOf(ServletDispatcher.class.getName()));
    }

    // --- helpers ---

    private static Set<String> actionReferences(String text) {
        Set<String> names = new TreeSet<>();
        Matcher m = Pattern.compile("([A-Za-z0-9_.]+)(![A-Za-z0-9_]+)?\\.jspa").matcher(text);
        while (m.find()) {
            names.add(m.group(1));
        }
        return names;
    }

    private static Set<String> nonSetupAliases() {
        Set<String> aliases = new TreeSet<>(CUSTOM_ALIASES);
        aliases.addAll(STOCK_ALIASES);
        aliases.removeIf(a -> a.startsWith("setup."));
        return aliases;
    }

    private static Map<String, String> allViews() {
        Map<String, String> views = new TreeMap<>(STOCK_VIEWS);
        views.putAll(CUSTOM_VIEWS);
        return views;
    }

    private static void load(ClassLoader loader, String file, Set<String> aliases, Map<String, String> views)
            throws Exception {
        try (InputStream in = loader.getResourceAsStream(file)) {
            NodeList actions = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(in)
                    .getElementsByTagName("action");
            for (int i = 0; i < actions.getLength(); i++) {
                Element action = (Element) actions.item(i);
                aliases.add(action.getAttribute("alias"));
                NodeList children = action.getElementsByTagName("view");
                for (int j = 0; j < children.getLength(); j++) {
                    Element view = (Element) children.item(j);
                    String target = view.getFirstChild() == null ? "" : view.getFirstChild().getNodeValue();
                    views.put(action.getAttribute("alias") + "." + view.getAttribute("name"), target);
                }
            }
        }
    }

    /** One request and response, recording what the dispatcher did with them. */
    private static class Exchange {
        final Map<String, String[]> params = new LinkedHashMap<>();
        final Map<String, Object> attributes = new HashMap<>();
        final HttpSession session = fake(HttpSession.class, (p, m, a) ->
                m.getName().equals("getAttribute") ? null : unexpected(m));
        String servletPath;
        String contentType;
        boolean bodyOpened;
        boolean committed;
        Integer status;
        String forwardedTo, included, redirectedTo, viewParameter, viewMapValue;

        Exchange(String name) {
            servletPath = FORUMS + name;
        }

        Exchange param(String name, String value) {
            params.put(name, new String[]{value});
            return this;
        }

        void assertNotFound(String message) {
            assertEquals(message, Integer.valueOf(404), status);
            assertNull(message, forwardedTo);
            assertNull(message, included);
        }

        void run(ServletDispatcher dispatcher) throws Exception {
            ServletContext context = fake(ServletContext.class, (p, m, a) -> unexpected(m));
            dispatcher.init(fake(ServletConfig.class, (p, m, a) ->
                    m.getName().equals("getServletContext") ? context : unexpected(m)));
            dispatcher.service(fake(HttpServletRequest.class, this::request),
                    fake(HttpServletResponse.class, this::response));
        }

        private Object request(Object proxy, java.lang.reflect.Method m, Object[] a) {
            switch (m.getName()) {
                case "getServletPath": return servletPath;
                case "getRequestURI": return servletPath;
                case "getCharacterEncoding": return "UTF-8";
                case "getLocale": return Locale.ENGLISH;
                case "getContentType": return contentType;
                case "getInputStream": return body();
                case "getSession": return session;
                case "getUserPrincipal": return null;
                case "getAttribute": return attributes.get(a[0]);
                case "setAttribute": return attributes.put((String) a[0], a[1]);
                case "removeAttribute": return attributes.remove(a[0]);
                case "getParameterMap": return params;
                case "getParameterNames": return Collections.enumeration(params.keySet());
                case "getParameterValues": return params.get(a[0]);
                case "getParameter": return params.containsKey(a[0]) ? params.get(a[0])[0] : null;
                case "getRequestDispatcher": return view((String) a[0]);
                default: return unexpected(m);
            }
        }

        private ServletInputStream body() {
            bodyOpened = true;
            ByteArrayInputStream in = new ByteArrayInputStream(UPLOAD_BODY.getBytes(StandardCharsets.UTF_8));
            return new ServletInputStream() {
                @Override
                public int read() {
                    return in.read();
                }

                @Override
                public boolean isFinished() {
                    return in.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                }
            };
        }

        private Object response(Object proxy, java.lang.reflect.Method m, Object[] a) {
            switch (m.getName()) {
                case "isCommitted": return committed;
                case "encodeURL": return a[0];
                case "sendRedirect": redirectedTo = (String) a[0]; return null;
                case "sendError": status = (Integer) a[0]; return null;
                default: return unexpected(m);
            }
        }

        private RequestDispatcher view(String path) {
            return fake(RequestDispatcher.class, (p, m, a) -> {
                if (m.getName().equals("forward")) {
                    forwardedTo = path;
                } else {
                    included = path;
                }
                // what a JSP would read
                ServletRequest request = (ServletRequest) a[0];
                viewParameter = request.getParameter("success");
                String[] values = request.getParameterMap().get("success");
                viewMapValue = values == null ? null : values[0];
                return null;
            });
        }

        private static Object unexpected(java.lang.reflect.Method m) {
            throw new UnsupportedOperationException(m.toString());
        }

        private static <T> T fake(Class<T> type, InvocationHandler handler) {
            return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
        }
    }
}
