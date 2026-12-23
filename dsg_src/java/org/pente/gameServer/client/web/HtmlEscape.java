package org.pente.gameServer.client.web;

/** Makes request data safe to print in a page. Each method is for one place: use the one that fits where the value goes. */
public final class HtmlEscape {

    private HtmlEscape() {
    }

    /** For HTML text and quoted attributes. A missing value prints as "null", like a JSP expression does. */
    public static String html(String s) {
        return String.valueOf(s).replace("&", "&amp;").replace("\"", "&quot;").replace("'", "&#39;")
                .replace("<", "&lt;").replace(">", "&gt;");
    }

    /** For the inside of a quoted string in a script element. */
    public static String script(String s) {
        return String.valueOf(s).replace("\\", "\\\\").replace("\"", "\\\"").replace("'", "\\'")
                .replace("\r", "\\r").replace("\n", "\\n")
                .replace(String.valueOf((char) 0x2028), "\\u2028").replace(String.valueOf((char) 0x2029), "\\u2029")
                .replace("<", "\\u003C");
    }

    /** For a number in a script, an address or an attribute: the whole number in s, or fallback if s is not one. */
    public static String number(String s, String fallback) {
        try {
            return String.valueOf(Long.parseLong(s));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
