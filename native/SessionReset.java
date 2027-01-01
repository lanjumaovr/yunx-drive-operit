// SPDX-License-Identifier: AGPL-3.0-only
// v1.3.8: detach the plugin's accounts before erasing only its isolated WebView profiles.
package app.operit.yunx.login;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Pattern;

final class SessionReset {
    private static final Pattern PROFILE = Pattern.compile("yunx_drive_[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}");

    // Includes orphaned and migrated profiles, without matching the WebView default or other plugins.
    static boolean owns(String name) { return name != null && PROFILE.matcher(name).matches(); }

    interface Backend {
        Iterable<String> profiles();
        boolean detach(Set<String> retired);
        boolean delete(String name);
        void eraseLoaded(String name, Consumer<Boolean> done);
        void forget(String name);
    }

    static final class Report {
        final boolean detached;
        int deleted, retired, unfinished;

        // Counters are populated only after the dedicated registry has been detached.
        Report(boolean detached) { this.detached = detached; }
    }

    // The backend and all callbacks run on the main thread; deletion is never attempted on commit failure.
    static void run(Backend backend, Consumer<Report> done) {
        Set<String> retired = new LinkedHashSet<>();
        for (String name : backend.profiles()) if (owns(name)) retired.add(name);
        Report report = new Report(backend.detach(retired));
        if (!report.detached || retired.isEmpty()) { done.accept(report); return; }
        int[] pending = {retired.size()};
        for (String name : retired) {
            if (backend.delete(name)) {
                report.deleted++;
                backend.forget(name);
                if (--pending[0] == 0) done.accept(report);
            } else {
                report.retired++;
                backend.eraseLoaded(name, ok -> {
                    if (!ok) report.unfinished++;
                    if (--pending[0] == 0) done.accept(report);
                });
            }
        }
    }
}