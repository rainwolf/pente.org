package org.pente.filter.test;

import jakarta.servlet.ReadListener;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.ServletConfig;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import junit.framework.TestCase;
import org.pente.gameServer.client.web.ChangeProfileServlet;
import org.pente.gameServer.core.DSGPlayerData;
import org.pente.gameServer.core.DSGPlayerStorer;
import org.pente.gameServer.core.SimpleDSGPlayerData;
import org.pente.gameServer.kids.test.MapPlayerStorer;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** The profile upload limit: 4 MB for the picture, and room for the other fields of the form. */
public class ChangeProfileUploadLimitTest extends TestCase {

    private static final int MB = 1024 * 1024;
    private static final String TOO_LARGE = "Picture upload error, make sure image is smaller than 4mb.";
    /** reached only when the whole form was read; the picture type is refused before Jive is needed */
    private static final String READ = "Invalid picture content-type: text/plain.  Must be a gif, jpg or png image.";

    private final Map<String, Object> attributes = new HashMap<>();
    private long bytesRead;
    private String forwardedTo;

    public ChangeProfileUploadLimitTest(String name) {
        super(name);
    }

    public void testPictureOfFourMbWithFieldsIsRead() throws Exception {
        assertEquals(READ, post("/donor", 4 * MB, 1000, true));
        assertEquals("/gameServer/myprofileDonor.jsp", forwardedTo);
    }

    public void testFormWithoutPictureIsRead() throws Exception {
        assertEquals("Passwords don't match.", post("/myInfo", 0, 0, true));
        assertEquals("/gameServer/myprofile.jsp", forwardedTo);
    }

    public void testLargerPictureShowsMessage() throws Exception {
        assertEquals(TOO_LARGE, post("/donor", 4 * MB + 1, 0, true));
        assertEquals("/gameServer/myprofileDonor.jsp", forwardedTo);
    }

    /** Tomcat drops the connection, and with it the message, if much of the body is left unread. */
    public void testBodyOverTotalLimitIsDiscardedAndShowsMessage() throws Exception {
        assertEquals(TOO_LARGE, post("/donor", 12 * MB, 0, true));
        assertTrue("read " + bytesRead, bytesRead > 12 * MB);
        assertEquals("/gameServer/myprofileDonor.jsp", forwardedTo);
    }

    public void testHugeBodyIsNotRead() throws Exception {
        assertEquals(TOO_LARGE, post("/donor", 30 * MB, 0, true));
        assertEquals(0, bytesRead);
    }

    public void testFieldsCountTowardsTotalLimit() throws Exception {
        assertEquals(TOO_LARGE, post("/donor", 3 * MB, 3 * MB, true));
    }

    public void testLimitHoldsWithoutContentLength() throws Exception {
        assertEquals(TOO_LARGE, post("/donor", 30 * MB, 0, false));
        assertTrue("read " + bytesRead, bytesRead < 6 * MB);
        attributes.clear();
        bytesRead = 0;
        assertEquals(TOO_LARGE, post("/donor", 3 * MB, 3 * MB, false));
        assertTrue("read " + bytesRead, bytesRead < 6 * MB);
    }

    private String post(String command, int pictureSize, int noteSize, boolean sendLength) throws Exception {
        MapPlayerStorer players = new MapPlayerStorer();
        SimpleDSGPlayerData player = new SimpleDSGPlayerData() {
            @Override
            public boolean hasPlayerDonated() {
                return true;
            }
        };
        player.setPlayerID(7);
        player.setName("player1");
        player.setStatus(DSGPlayerData.ACTIVE);
        players.put(player);

        ServletContext context = fake(ServletContext.class, (p, m, a) -> {
            switch (m.getName()) {
                case "getAttribute": return a[0].equals(DSGPlayerStorer.class.getName()) ? players : null;
                case "getRequestDispatcher": return fake(RequestDispatcher.class, (p2, m2, a2) -> {
                    forwardedTo = (String) a[0];
                    return null;
                });
                default: return null;
            }
        });
        ChangeProfileServlet servlet = new ChangeProfileServlet();
        servlet.init(fake(ServletConfig.class, (p, m, a) ->
                m.getName().equals("getServletContext") ? context : null));

        byte[] body = body(pictureSize, noteSize);
        ServletInputStream in = stream(body);
        attributes.put("name", "player1");
        HttpServletRequest request = fake(HttpServletRequest.class, (p, m, a) -> {
            switch (m.getName()) {
                case "getMethod": return "POST";
                case "getPathInfo": return command;
                case "getContentType": return "multipart/form-data; boundary=b";
                case "getCharacterEncoding": return "UTF-8";
                case "getContentLength": return sendLength ? body.length : -1;
                case "getContentLengthLong": return sendLength ? (long) body.length : -1L;
                case "getHeader": return "content-length".equalsIgnoreCase((String) a[0]) && sendLength
                        ? String.valueOf(body.length) : null;
                case "getInputStream": return in;
                case "getAttribute": return attributes.get(a[0]);
                case "setAttribute": return attributes.put((String) a[0], a[1]);
                default: throw new UnsupportedOperationException(m.toString());
            }
        });
        servlet.doPost(request, fake(HttpServletResponse.class, (p, m, a) -> {
            throw new UnsupportedOperationException(m.toString());
        }));
        assertNull(attributes.get("changeProfileSuccess"));
        return (String) attributes.get("changeProfileError");
    }

    private static byte[] body(int pictureSize, int noteSize) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        field(out, "note", "n".repeat(noteSize));
        field(out, "changePassword", "secret1");
        field(out, "changePasswordConfirm", "secret2");
        out.write(("--b\r\nContent-Disposition: form-data; name=\"avatar\"; filename=\""
                + (pictureSize == 0 ? "" : "a.txt") + "\"\r\nContent-Type: text/plain\r\n\r\n")
                .getBytes(StandardCharsets.UTF_8));
        out.write(new byte[pictureSize]);
        out.write("\r\n--b--\r\n".getBytes(StandardCharsets.UTF_8));
        return out.toByteArray();
    }

    private static void field(ByteArrayOutputStream out, String name, String value) throws IOException {
        out.write(("--b\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n" + value + "\r\n")
                .getBytes(StandardCharsets.UTF_8));
    }

    private ServletInputStream stream(byte[] body) {
        ByteArrayInputStream in = new ByteArrayInputStream(body);
        return new ServletInputStream() {
            @Override
            public int read() {
                int b = in.read();
                if (b != -1) {
                    bytesRead++;
                }
                return b;
            }

            @Override
            public int read(byte[] b, int off, int len) {
                int n = in.read(b, off, len);
                if (n > 0) {
                    bytesRead += n;
                }
                return n;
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

    private static <T> T fake(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }
}
