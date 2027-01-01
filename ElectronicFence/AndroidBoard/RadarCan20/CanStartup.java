package com.sr71.radar;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.InputStreamReader;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** One worker per activity. The lifecycle check and native open run on the UI thread. */
final class CanStartup implements Runnable {
    private final MainActivity owner;
    private final boolean attach;
    private CanStartup(MainActivity owner, boolean attach) {
        this.owner = owner;
        this.attach = attach;
    }

    static void start(MainActivity owner) {
        new Thread(new CanStartup(owner, false), "SR71-CAN-init").start();
    }

    static boolean needsSetup(String link, String state, int expected) {
        Matcher bitrate = Pattern.compile("\\bbitrate\\s+(\\d+)\\b").matcher(link);
        if (bitrate.find() && !bitrate.group(1).equals(String.valueOf(expected))) return true;
        if (link.contains("state DOWN") || link.contains("can state STOPPED")) return true;
        if (link.contains("state UP")) return false;
        return "down".equals(state);
    }

    private static boolean needsSetup() {
        String iface = AppConfig.INSTANCE.getCanIface();
        String state = "";
        StringBuilder details = new StringBuilder();
        try (BufferedReader in = new BufferedReader(new FileReader("/sys/class/net/"+iface+"/operstate"))) {
            state = in.readLine();
        } catch (java.io.IOException ignored) { /* The link status query can still work. */ }
        try {
            Process p = new ProcessBuilder("/system/bin/ip", "-details", "link", "show", iface)
                .redirectErrorStream(true).start();
            try (BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                for (String line; (line = in.readLine()) != null; ) details.append(line).append('\n');
            } finally { p.destroy(); }
        } catch (java.io.IOException ignored) { /* Don't reset a functioning bus on a probe error. */ }
        return needsSetup(details.toString(), state, AppConfig.INSTANCE.getCanBitrate());
    }

    public void run() {
        if (owner.isFinishing() || owner.isDestroyed()) return;
        if (attach) {
            MainActivity.sr71AttachCan(owner);
        } else {
            if (needsSetup() && !owner.isFinishing() && !owner.isDestroyed())
                MainActivity.sr71ConfigureCan(owner);
            owner.runOnUiThread(new CanStartup(owner, true));
        }
    }
}
