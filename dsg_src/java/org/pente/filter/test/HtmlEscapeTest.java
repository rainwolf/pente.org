package org.pente.filter.test;

import junit.framework.TestCase;
import org.pente.gameServer.client.web.HtmlEscape;

/** Request values a page prints: ordinary ones stay as they are, others cannot leave the text, attribute or script they are in. */
public class HtmlEscapeTest extends TestCase {

    private static final char LINE_SEPARATOR = (char) 0x2028;
    private static final char PARAGRAPH_SEPARATOR = (char) 0x2029;

    public HtmlEscapeTest(String name) {
        super(name);
    }

    public void testOrdinaryTextIsUnchanged() {
        String accented = "Player zo" + (char) 0xEB + " not found, a@b.org #FFFFFF";
        assertEquals("rainwolf_1", HtmlEscape.html("rainwolf_1"));
        assertEquals(accented, HtmlEscape.html(accented));
        assertEquals("", HtmlEscape.html(""));
    }

    public void testMarkupBecomesText() {
        assertEquals("&quot;&gt;&lt;script&gt;alert(1)&lt;/script&gt;", HtmlEscape.html("\"><script>alert(1)</script>"));
        assertEquals("&#39; onfocus=&#39;x", HtmlEscape.html("' onfocus='x"));
        assertEquals("&amp;lt;", HtmlEscape.html("&lt;"));
    }

    public void testMissingTextPrintsLikeAJspExpression() {
        assertEquals("null", HtmlEscape.html(null));
    }

    public void testOrdinaryScriptStringIsUnchanged() {
        assertEquals("/gameServer/applet.jsp?plugin=1&port=16000&size=800",
                HtmlEscape.script("/gameServer/applet.jsp?plugin=1&port=16000&size=800"));
        assertEquals("#FFFFFF", HtmlEscape.script("#FFFFFF"));
    }

    public void testScriptStringCannotBeClosed() {
        assertEquals("\\'", HtmlEscape.script("'"));
        assertEquals("\\\"", HtmlEscape.script("\""));
        assertEquals("\\\\", HtmlEscape.script("\\"));
        assertEquals("a\\r\\nb", HtmlEscape.script("a\r\nb"));
        assertEquals("\\u2028\\u2029", HtmlEscape.script("" + LINE_SEPARATOR + PARAGRAPH_SEPARATOR));
    }

    public void testScriptElementCannotBeClosed() {
        assertEquals("\\u003C/script>\\u003C!--", HtmlEscape.script("</script><!--"));
    }

    public void testNumbers() {
        assertEquals("51", HtmlEscape.number("51", "null"));
        assertEquals("50000000012345", HtmlEscape.number("50000000012345", "null"));
        assertEquals("-1", HtmlEscape.number("-1", "null"));
    }

    public void testOtherTextGivesTheDefaultNumber() {
        assertEquals("51", HtmlEscape.number("51);alert(1", "51"));
        assertEquals("51", HtmlEscape.number("", "51"));
        assertEquals("null", HtmlEscape.number(null, "null"));
    }
}
