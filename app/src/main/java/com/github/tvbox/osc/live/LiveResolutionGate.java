package com.github.tvbox.osc.live;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** A short adaptive startup is allowed. Quarantine is scoped to this channel visit. */
public final class LiveResolutionGate {
    private final Set<String> rejected = new HashSet<>();
    private long belowSince = -1;

    public void newChannel() {
        rejected.clear();
        newSource();
    }

    public void newSource() {
        belowSince = -1;
    }

    public boolean expired(int height, long now) {
        if (height >= 1080) {
            belowSince = -1;
            return false;
        }
        if (belowSince < 0) belowSince = now;
        return now - belowSince >= 8000L;
    }

    public int next(List<String> urls, int index, boolean rejectCurrent) {
        if (urls == null || index < 0 || index >= urls.size()) return -1;
        if (rejectCurrent) rejected.add(urls.get(index));
        for (int offset = 0; offset < urls.size(); offset++) {
            int candidate = (index + offset) % urls.size();
            if (!rejected.contains(urls.get(candidate))) return candidate;
        }
        return -1;
    }
}
