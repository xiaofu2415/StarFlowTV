package com.github.tvbox.osc.official;

/** Fixed TV routes. Never pass a remote PID, query string or script to the page. */
public final class Yangshipin {
    private static final String HOME = "https://www.yangshipin.cn/tv/home?pid=";
    public static final String UHD = HOME + "600002264";
    public static final String OLYMPIC_UHD = HOME + "600099502";

    private static final Yangshipin[] ROUTES = {
            new Yangshipin("CCTV1", HOME + "600001859", "https://tv.cctv.com/live/cctv1/m/"),
            new Yangshipin("CCTV2", HOME + "600001800", "https://tv.cctv.com/live/cctv2/m/"),
            new Yangshipin("CCTV3", HOME + "600001801", "https://tv.cctv.com/live/cctv3/m/"),
            new Yangshipin("CCTV4", HOME + "600001814", "https://tv.cctv.com/live/cctv4/m/"),
            new Yangshipin("CCTV5", HOME + "600001818", "https://tv.cctv.com/live/cctv5/m/"),
            new Yangshipin("CCTV6", HOME + "600001802", "https://tv.cctv.com/live/cctv6/m/"),
            new Yangshipin("CCTV7", HOME + "600004092", "https://tv.cctv.com/live/cctv7/m/"),
            new Yangshipin("CCTV8", HOME + "600001803", "https://tv.cctv.com/live/cctv8/m/"),
            new Yangshipin("CCTV9", HOME + "600004078", "https://tv.cctv.com/live/cctvjilu/m/"),
            new Yangshipin("CCTV10", HOME + "600001805", "https://tv.cctv.com/live/cctv10/m/"),
            new Yangshipin("CCTV11", HOME + "600001806", "https://tv.cctv.com/live/cctv11/m/"),
            new Yangshipin("CCTV12", HOME + "600001807", "https://tv.cctv.com/live/cctv12/m/"),
            new Yangshipin("CCTV13", HOME + "600001811", "https://tv.cctv.com/live/cctv13/m/"),
            new Yangshipin("CCTV14", HOME + "600001809", "https://tv.cctv.com/live/cctvchild/"),
            new Yangshipin("CCTV15", HOME + "600001815", "https://tv.cctv.com/live/cctv15/m/"),
            new Yangshipin("CCTV16-HD", HOME + "600098637", "https://tv.cctv.com/live/cctv16/m/"),
            new Yangshipin("CCTV17", HOME + "600001810", "https://tv.cctv.com/live/cctv17/m/"),
            new Yangshipin("CCTV5+", HOME + "600001817", "https://tv.cctv.com/live/cctv5plus/m/"),
            new Yangshipin("CCTV4K", UHD, null),
            new Yangshipin("CCTV16(4K)", OLYMPIC_UHD, null)
    };

    public final String label;
    public final String url;
    public final String fallback;

    private Yangshipin(String label, String url, String fallback) {
        this.label = label;
        this.url = url;
        this.fallback = fallback;
    }

    public static Yangshipin find(String page) {
        for (Yangshipin r : ROUTES) {
            if (r.url.equals(page) || (r.fallback != null && r.fallback.equals(page))) return r;
        }
        return null;
    }

    public static boolean isPlayer(String url) {
        Yangshipin route = find(url);
        return route != null && route.url.equals(url);
    }

    public static boolean allowedResource(String value) {
        if (value == null) return false;
        try {
            java.net.URI uri = new java.net.URI(value);
            String host = uri.getHost();
            return "https".equals(uri.getScheme()) && host != null
                    && uri.getUserInfo() == null && uri.getPort() == -1
                    && (host.endsWith(".yangshipin.cn") || host.endsWith(".ysp.cctv.cn"));
        } catch (Exception invalid) {
            return false;
        }
    }

    public String arguments() {
        return "'" + url + "','" + label + "'";
    }
}
