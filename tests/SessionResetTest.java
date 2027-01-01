// SPDX-License-Identifier: AGPL-3.0-only
package app.operit.yunx.login;

import java.util.*;
import java.util.function.Consumer;

/** Exercises reset without opening a real WebView or deleting real login data. */
public final class SessionResetTest {
    private static final String OLD = "yunx_drive_bca74ca7-c180-4de7-9aad-3398a0c2e4d9";
    private static final String LOADED = "yunx_drive_38ff7e79-0390-44e0-961b-3674fdaf4454";
    private static final String PARTIAL = "yunx_drive_00000000-0000-4000-8000-000000000053";
    private static final String UNRELATED = OLD + "-other";

    private static final class Store implements SessionReset.Backend {
        final Set<String> onDisk = new LinkedHashSet<>(Arrays.asList("Default", UNRELATED, OLD, LOADED, PARTIAL));
        final Set<String> pending = new LinkedHashSet<>();
        final Map<String, Consumer<Boolean>> callbacks = new HashMap<>();
        final List<String> deleted = new ArrayList<>();
        boolean allowCommit = true, hasAccounts = true, restarted;

        public Iterable<String> profiles() { return onDisk; }
        public boolean detach(Set<String> names) {
            if (!allowCommit) return false;
            check(names.equals(new HashSet<>(Arrays.asList(OLD, LOADED, PARTIAL))) || restarted, "wrong reset scope");
            hasAccounts = false;
            pending.addAll(names);
            return true;
        }
        public boolean delete(String name) {
            check(!hasAccounts && SessionReset.owns(name), "delete before detach or outside ownership");
            deleted.add(name);
            return (restarted || name.equals(OLD)) && onDisk.remove(name);
        }
        public void eraseLoaded(String name, Consumer<Boolean> done) {
            check(pending.contains(name) && !hasAccounts, "fallback profile still active");
            callbacks.put(name, done);
        }
        public void forget(String name) { pending.remove(name); }
    }

    public static void main(String[] args) {
        Store s = new Store();
        List<SessionReset.Report> reports = new ArrayList<>();
        s.allowCommit = false;
        SessionReset.run(s, reports::add);
        check(!reports.get(0).detached && s.deleted.isEmpty() && s.hasAccounts, "commit failure changed state");
        reports.clear(); s.allowCommit = true;
        SessionReset.run(s, reports::add);
        check(!s.hasAccounts && reports.isEmpty() && s.pending.equals(Set.of(LOADED, PARTIAL)), "delete/fallback not tracked");
        s.callbacks.get(LOADED).accept(true);
        check(reports.isEmpty(), "completion reported before all erases finish");
        s.callbacks.get(PARTIAL).accept(false);
        SessionReset.Report r = reports.get(0);
        check(r.detached && r.deleted == 1 && r.retired == 2 && r.unfinished == 1, "wrong result counts");
        s.restarted = true;
        SessionReset.run(s, reports::add);
        check(s.pending.isEmpty() && s.onDisk.equals(Set.of("Default", UNRELATED)), "retry changed other profiles or left retired profiles");
        SessionReset.run(s, reports::add);
        check(reports.size() == 3 && reports.get(2).deleted == 0 && reports.get(2).retired == 0, "empty reset is not idempotent");
        System.out.println("PASS: account reset ownership, detach before deletion, loaded-profile fallback, partial report and retry");
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}