package io.jenkins.plugins.jcascdrift.model;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import java.util.Objects;

/**
 * Immutable representation of a single drifted configuration path.
 */
public final class DriftEntry {

    private final String path;
    private final String section;
    private final DriftType type;
    private final DriftSeverity severity;
    private final String declaredValue;
    private final String liveValue;
    private final boolean redacted;
    private final String note;

    public DriftEntry(
            @NonNull String path,
            @NonNull String section,
            @NonNull DriftType type,
            @NonNull DriftSeverity severity,
            @CheckForNull String declaredValue,
            @CheckForNull String liveValue,
            boolean redacted,
            @CheckForNull String note) {
        this.path = Objects.requireNonNull(path, "path");
        this.section = Objects.requireNonNull(section, "section");
        this.type = Objects.requireNonNull(type, "type");
        this.severity = Objects.requireNonNull(severity, "severity");
        this.declaredValue = declaredValue;
        this.liveValue = liveValue;
        this.redacted = redacted;
        this.note = note;
    }

    @NonNull
    public String getPath() {
        return path;
    }

    @NonNull
    public String getSection() {
        return section;
    }

    @NonNull
    public DriftType getType() {
        return type;
    }

    @NonNull
    public DriftSeverity getSeverity() {
        return severity;
    }

    @CheckForNull
    public String getDeclaredValue() {
        return declaredValue;
    }

    @CheckForNull
    public String getLiveValue() {
        return liveValue;
    }

    public boolean isRedacted() {
        return redacted;
    }

    @CheckForNull
    public String getNote() {
        return note;
    }
}
