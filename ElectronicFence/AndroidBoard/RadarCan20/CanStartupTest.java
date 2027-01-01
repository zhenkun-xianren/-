package com.sr71.radar;

public class CanStartupTest {
    static int checks;
    static void check(boolean expected, String link, String state) {
        if (CanStartup.needsSetup(link, state, 500000) != expected)
            throw new AssertionError(link + " " + state);
        checks++;
    }
    public static void main(String[] args) {
        check(false, "state UP\ncan state ERROR-ACTIVE\n bitrate 500000 sample-point 0.87", "up");
        check(true, "state DOWN\ncan state STOPPED\n bitrate 500000", "down");
        check(true, "state UP\n bitrate 250000", "up");
        check(false, "", "up");
        check(false, "Operation not permitted", "");
        check(true, "", "down");
        check(false, "state UP\n bitrate 500000", "down");
        check(true, "can state STOPPED", "unknown");
        check(false, "state UNKNOWN\n bitrate 500000", null);
        System.out.println("PASS: " + checks + " CAN start conditions");
    }
}
