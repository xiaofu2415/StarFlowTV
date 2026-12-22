package com.github.tvbox.osc.official;

import org.junit.Test;
import java.util.HashSet;
import static org.junit.Assert.*;

public class YangshipinTest {
    @Test public void mappedChannelsHaveDistinctRoutesAndPreserveRegionalFeeds() {
        HashSet<String> routes = new HashSet<>();
        for (OfficialLiveChannel channel : OfficialLiveCatalog.builtIn()) {
            String page = channel.getPageUrl();
            Yangshipin entry = Yangshipin.find(page);
            if (channel.getId().equals("cctv-4-europe") || channel.getId().equals("cctv-4-america")) {
                assertNull(entry);
                continue;
            }
            assertNotNull(entry);
            assertSame(entry, Yangshipin.find(entry.url));
            assertTrue(OfficialLiveUrlPolicy.isAllowedPageUrl(entry.url));
            if (Yangshipin.isPlayer(page)) assertNull(entry.fallback);
            else assertEquals(page, entry.fallback);
            routes.add(entry.url);
        }
        assertEquals(20, routes.size());
        assertEquals("CCTV16-HD", Yangshipin.find("https://tv.cctv.com/live/cctv16/m/").label);
        assertEquals("CCTV4K", Yangshipin.find(Yangshipin.UHD).label);
        assertEquals("CCTV16(4K)", Yangshipin.find(Yangshipin.OLYMPIC_UHD).label);
        assertFalse(Yangshipin.UHD.equals(Yangshipin.OLYMPIC_UHD));
        assertTrue(OfficialLiveCatalog.isTrustedGroup(OfficialLiveCatalog.toGroup(0, 0)));
    }

    @Test public void exactPagesAndScopedHttpsOnly() {
        for (String bad : new String[]{Yangshipin.UHD + "&x=1", Yangshipin.UHD + "#other",
                Yangshipin.UHD.replace("https:", "http:"), Yangshipin.UHD.replace("600002264", "000000000"),
                Yangshipin.UHD.replace(".cn/", ".cn.evil.example/")}) {
            assertFalse(OfficialLiveUrlPolicy.isAllowedNavigationUrl(bad));
        }
        assertFalse(Yangshipin.allowedResource("https://user@www.yangshipin.cn/"));
        assertFalse(Yangshipin.allowedResource("https://www.yangshipin.cn.evil.example/"));
        assertFalse(Yangshipin.allowedResource("http://www.yangshipin.cn/"));
        assertFalse(Yangshipin.allowedResource("https://www.yangshipin.cn:8888/"));
        assertTrue(Yangshipin.allowedResource("https://player-api.yangshipin.cn/"));
        assertTrue(Yangshipin.allowedResource("https://live-dtocnc-cdn.ysp.cctv.cn/"));
    }
}
