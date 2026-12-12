package io.jenkins.plugins.jcascdrift.model;

import edu.umd.cs.findbugs.annotations.NonNull;
import java.util.Objects;

/**
 * Compact historical summary of a prior drift scan.
 */
public final class DriftSnapshot {

    private final String timestampIso;
    private final boolean inSync;
    private final int totalManaged;
    private final int modified;
    private final int removed;
    private final int addedInLive;
    private final int highSeverity;
    private final long durationMs;

    public DriftSnapshot(
            @NonNull String timestampIso,
            boolean inSync,
            int totalManaged,
            int modified,
            int removed,
            int addedInLive,
            int highSeverity,
            long durationMs) {
        this.timestampIso = Objects.requireNonNull(timestampIso, "timestampIso");
        this.inSync = inSync;
        this.totalManaged = totalManaged;
        this.modified = modified;
        this.removed = removed;
        this.addedInLive = addedInLive;
        this.highSeverity = highSeverity;
        this.durationMs = durationMs;
    }

    public static DriftSnapshot fromReport(@NonNull DriftReport report) {
        DriftSummary s = report.getSummary();
        return new DriftSnapshot(
                report.getTimestampIso(),
                s.isInSync(),
                s.getTotalManaged(),
                s.getModified(),
                s.getRemoved(),
                s.getAddedInLive(),
                s.getHighSeverity(),
                report.getDurationMs());
    }

    @NonNull
    public String getTimestampIso() {
        return timestampIso;
    }

    public boolean isInSync() {
        return inSync;
    }

    public int getTotalManaged() {
        return totalManaged;
    }

    public int getModified() {
        return modified;
    }

    public int getRemoved() {
        return removed;
    }

    public int getAddedInLive() {
        return addedInLive;
    }

    public int getHighSeverity() {
        return highSeverity;
    }

    public long getDurationMs() {
        return durationMs;
    }
}
