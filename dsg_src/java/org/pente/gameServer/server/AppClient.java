package org.pente.gameServer.server;

public final class AppClient {

    private AppClient() {
    }

    /** True when the user agent is one of the pente.org Android or iOS app web views. */
    public static boolean isApp(String userAgent) {
        return userAgent != null
                && (userAgent.contains("penteLive-Android") || userAgent.contains("penteLive-iOS"));
    }

    /**
     * True for a web browser. The mobile parameter alone cannot tell: Android's follow request
     * sends none.
     */
    public static boolean isBrowser(String mobileParam, String userAgent) {
        return mobileParam == null && userAgent != null && userAgent.contains("Mozilla/") && !isApp(userAgent);
    }
}
