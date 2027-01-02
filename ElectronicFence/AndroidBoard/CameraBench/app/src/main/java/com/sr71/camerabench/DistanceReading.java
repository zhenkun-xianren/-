package com.sr71.camerabench;

import com.sr71.link.DistanceWire.Sample;

// A read-only projection of a completed frame. Never changes Presence or its tracking.
final class DistanceReading {
    static Sample measure(Profile p, Presence.Frame frame, boolean live, long captured) {
        String feed = live ? "LIVE" : "REPLAY";
        if (p == null || p.focal <= 0) return Sample.empty(feed, "CAL", captured);
        double nearest = Double.POSITIVE_INFINITY;
        boolean uncertain = false;
        for (int i = 0; i < frame.boxes.size(); i++) {
            String reason = frame.reasons[i];
            if ("duplicate".equals(reason)) continue;
            Box b = frame.boxes.get(i);
            // Partial silhouettes may support the 5 m presence cue, but not a distance.
            if (reason != null || b.score < .60 || b.y <= 1 || b.x <= 1 ||
                    b.r >= 767 || b.b >= 424 || b.b <= p.b + 1) {
                uncertain = true;
                continue;
            }
            double d = p.depth(b.b) * p.scale(b.center());
            if (!Double.isFinite(d) || d <= 0) { uncertain = true; continue; }
            nearest = Math.min(nearest, d);
        }
        if (!Double.isFinite(nearest))
            return Sample.empty(feed, uncertain ? "UNCERTAIN" : "NONE", captured);
        // Near-field validation is deferred. Never substitute a more distant target.
        if (nearest < 3) return Sample.empty(feed, "UNCERTAIN", captured);
        if (nearest > 6) return new Sample(feed, "FAR", 0, uncertain, captured);
        return new Sample(feed, "VALUE", (int)Math.round(nearest * 10), uncertain, captured);
    }
}
