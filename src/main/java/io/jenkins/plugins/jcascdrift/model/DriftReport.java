package io.jenkins.plugins.jcascdrift.model;

import edu.umd.cs.findbugs.annotations.NonNull;
import java.util.List;
import java.util.Objects;

/**
 * Full immutable snapshot of a JCasC configuration drift inspection run.
 */
public final class DriftReport {

    private final String timestampIso;
    private final long durationMs;
    private final List<String> sources;
    private final List<String> warnings;
    private final DriftSummary summary;
    private final List<DriftEntry> entries;
    private final String reconciliationPatchYaml;
    private final int ignoredCount;
    private final boolean cascConfigured;

    public DriftReport(
            @NonNull String timestampIso,
            long durationMs,
            @NonNull List<String> sources,
            @NonNull List<String> warnings,
            @NonNull DriftSummary summary,
            @NonNull List<DriftEntry> entries,
            @NonNull String reconciliationPatchYaml,
            int ignoredCount,
            boolean cascConfigured) {
        this.timestampIso = Objects.requireNonNull(timestampIso, "timestampIso");
        this.durationMs = durationMs;
        this.sources = List.copyOf(sources);
        this.warnings = List.copyOf(warnings);
        this.summary = Objects.requireNonNull(summary, "summary");
        this.entries = List.copyOf(entries);
        this.reconciliationPatchYaml = Objects.requireNonNull(reconciliationPatchYaml, "reconciliationPatchYaml");
        this.ignoredCount = ignoredCount;
        this.cascConfigured = cascConfigured;
    }

    @NonNull
    public String getTimestampIso() {
        return timestampIso;
    }

    public long getDurationMs() {
        return durationMs;
    }

    @NonNull
    public List<String> getSources() {
        return sources;
    }

    @NonNull
    public List<String> getWarnings() {
        return warnings;
    }

    @NonNull
    public DriftSummary getSummary() {
        return summary;
    }

    @NonNull
    public List<DriftEntry> getEntries() {
        return entries;
    }

    @NonNull
    public String getReconciliationPatchYaml() {
        return reconciliationPatchYaml;
    }

    public int getIgnoredCount() {
        return ignoredCount;
    }

    public boolean isCascConfigured() {
        return cascConfigured;
    }
}
