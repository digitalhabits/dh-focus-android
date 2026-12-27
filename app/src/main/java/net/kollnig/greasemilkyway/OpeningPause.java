package net.kollnig.greasemilkyway;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

final class OpeningPause {
    private static final long RETURN_MS = 10 * 60_000L;
    private final SharedPreferences prefs;
    private String visit;
    private long deadline;

    OpeningPause(Context context) {
        prefs = context.getSharedPreferences("opening_pause", Context.MODE_PRIVATE);
    }

    Set<String> selected() {
        return prefs.getStringSet("apps", Collections.emptySet());
    }

    void select(String pkg, boolean enabled) {
        Set<String> apps = new HashSet<>(selected());
        if (enabled) apps.add(pkg);
        else apps.remove(pkg);
        prefs.edit().putStringSet("apps", apps).remove("until:" + pkg).apply();
    }

    String visit() { return visit; }

    void adopt(String pkg) {
        visit = selected().contains(pkg) ? pkg : null;
        deadline = 0;
    }

    boolean enter(String pkg, long now) {
        if (pkg.equals(visit)) return false;
        adopt(pkg);
        return visit != null && now >= prefs.getLong("until:" + pkg, 0);
    }

    void leave() {
        visit = null;
        deadline = 0;
    }

    void shown() {
        prefs.edit().putInt("shown", prompts() + 1).apply();
    }

    void decline() {
        deadline = 0;
        prefs.edit().putInt("declined", declined() + 1).apply();
    }

    void start(long now) {
        if (visit != null && deadline == 0) deadline = now + 5000;
    }

    long remaining(long now) { return deadline - now; }

    boolean complete(long now) {
        if (deadline == 0 || now < deadline) return false;
        deadline = 0;
        prefs.edit().putLong("until:" + visit, now + RETURN_MS)
                .putInt("completed", completed() + 1).apply();
        return true;
    }

    int prompts() { return prefs.getInt("shown", 0); }
    int declined() { return prefs.getInt("declined", 0); }
    int completed() { return prefs.getInt("completed", 0); }
}
