package com.github.tvbox.osc.official;

/** Quality preference used only by the built-in official WebView player. */
public final class OfficialLiveQualityPreference {
    public static final String DEFAULT = "highest";

    private OfficialLiveQualityPreference() {
    }

    public static String normalize(String preference) {
        return "1080p".equals(preference) ? preference : DEFAULT;
    }
}
