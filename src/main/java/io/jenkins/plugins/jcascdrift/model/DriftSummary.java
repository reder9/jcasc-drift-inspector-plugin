package io.jenkins.plugins.jcascdrift.model;

/**
 * Aggregated counts for a drift report.
 */
public final class DriftSummary {

    private final int totalManaged;
    private final int modified;
    private final int removed;
    private final int addedInLive;
    private final int unmanagedExtra;
    private final int highSeverity;
    private final int mediumSeverity;
    private final int lowSeverity;
    private final boolean inSync;

    public DriftSummary(
            int totalManaged,
            int modified,
            int removed,
            int addedInLive,
            int unmanagedExtra,
            int highSeverity,
            int mediumSeverity,
            int lowSeverity) {
        this.totalManaged = totalManaged;
        this.modified = modified;
        this.removed = removed;
        this.addedInLive = addedInLive;
        this.unmanagedExtra = unmanagedExtra;
        this.highSeverity = highSeverity;
        this.mediumSeverity = mediumSeverity;
        this.lowSeverity = lowSeverity;
        this.inSync = totalManaged == 0;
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

    public int getUnmanagedExtra() {
        return unmanagedExtra;
    }

    public int getHighSeverity() {
        return highSeverity;
    }

    public int getMediumSeverity() {
        return mediumSeverity;
    }

    public int getLowSeverity() {
        return lowSeverity;
    }

    public boolean isInSync() {
        return inSync;
    }
}
