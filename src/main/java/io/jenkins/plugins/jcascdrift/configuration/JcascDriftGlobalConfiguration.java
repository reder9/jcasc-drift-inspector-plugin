package io.jenkins.plugins.jcascdrift.configuration;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Extension;
import hudson.util.FormValidation;
import java.util.Arrays;
import java.util.List;
import jenkins.model.GlobalConfiguration;
import jenkins.model.Jenkins;
import org.jenkinsci.Symbol;
import org.kohsuke.stapler.DataBoundSetter;
import org.kohsuke.stapler.QueryParameter;
import org.kohsuke.stapler.verb.POST;

/**
 * Global configuration for Configuration as Code Drift (also configurable via JCasC under
 * {@code unclassified.configurationAsCodeDrift}).
 */
@Extension
@Symbol("configurationAsCodeDrift")
public final class JcascDriftGlobalConfiguration extends GlobalConfiguration {

    private String ignorePatterns = "";
    private int checkIntervalMinutes = 60;
    private boolean enableAdministrativeMonitor = true;
    private boolean normalizeLineEndings = true;
    private boolean strictExtraProperties = false;
    private int maxHistoryEntries = 25;

    public JcascDriftGlobalConfiguration() {
        load();
    }

    @NonNull
    public static JcascDriftGlobalConfiguration get() {
        JcascDriftGlobalConfiguration cfg = GlobalConfiguration.all().get(JcascDriftGlobalConfiguration.class);
        return cfg != null ? cfg : new JcascDriftGlobalConfiguration();
    }

    @NonNull
    public String getIgnorePatterns() {
        return ignorePatterns != null ? ignorePatterns : "";
    }

    @DataBoundSetter
    public void setIgnorePatterns(String ignorePatterns) {
        this.ignorePatterns = ignorePatterns != null ? ignorePatterns : "";
        save();
    }

    /**
     * Parses newline-separated ignore patterns into a clean list.
     */
    @NonNull
    public List<String> getIgnorePatternList() {
        if (ignorePatterns == null || ignorePatterns.isBlank()) {
            return List.of();
        }
        return Arrays.stream(ignorePatterns.split("\\R"))
                .map(String::trim)
                .filter(line -> !line.isEmpty() && !line.startsWith("#"))
                .toList();
    }

    /**
     * Appends a path pattern to the ignore list if not already present.
     */
    public synchronized boolean addIgnorePattern(@NonNull String pattern) {
        String trimmed = pattern.trim();
        if (trimmed.isEmpty()) {
            return false;
        }
        List<String> existing = getIgnorePatternList();
        if (existing.contains(trimmed)) {
            return false;
        }
        String current = getIgnorePatterns();
        if (current.isBlank()) {
            this.ignorePatterns = trimmed;
        } else {
            this.ignorePatterns = current.stripTrailing() + "\n" + trimmed;
        }
        save();
        return true;
    }

    /**
     * Removes a path pattern from the ignore list if present.
     */
    public synchronized boolean removeIgnorePattern(@NonNull String pattern) {
        String trimmed = pattern.trim();
        if (trimmed.isEmpty()) {
            return false;
        }
        List<String> existing = getIgnorePatternList();
        if (!existing.contains(trimmed)) {
            return false;
        }
        List<String> updated = existing.stream().filter(p -> !p.equals(trimmed)).toList();
        this.ignorePatterns = String.join("\n", updated);
        save();
        return true;
    }

    public int getCheckIntervalMinutes() {
        return checkIntervalMinutes;
    }

    @DataBoundSetter
    public void setCheckIntervalMinutes(int checkIntervalMinutes) {
        this.checkIntervalMinutes = Math.max(0, checkIntervalMinutes);
        save();
    }

    public boolean isEnableAdministrativeMonitor() {
        return enableAdministrativeMonitor;
    }

    @DataBoundSetter
    public void setEnableAdministrativeMonitor(boolean enableAdministrativeMonitor) {
        this.enableAdministrativeMonitor = enableAdministrativeMonitor;
        save();
    }

    public boolean isNormalizeLineEndings() {
        return normalizeLineEndings;
    }

    @DataBoundSetter
    public void setNormalizeLineEndings(boolean normalizeLineEndings) {
        this.normalizeLineEndings = normalizeLineEndings;
        save();
    }

    public boolean isStrictExtraProperties() {
        return strictExtraProperties;
    }

    @DataBoundSetter
    public void setStrictExtraProperties(boolean strictExtraProperties) {
        this.strictExtraProperties = strictExtraProperties;
        save();
    }

    public int getMaxHistoryEntries() {
        return maxHistoryEntries;
    }

    @DataBoundSetter
    public void setMaxHistoryEntries(int maxHistoryEntries) {
        this.maxHistoryEntries = Math.max(5, Math.min(200, maxHistoryEntries));
        save();
    }

    @POST
    public FormValidation doCheckCheckIntervalMinutes(@QueryParameter String value) {
        Jenkins.get().checkPermission(Jenkins.ADMINISTER);
        try {
            int minutes = Integer.parseInt(value.trim());
            if (minutes < 0) {
                return FormValidation.error("Interval must be 0 (disabled) or a positive integer.");
            }
            if (minutes > 0 && minutes < 5) {
                return FormValidation.warning(
                        "Intervals under 5 minutes may add unnecessary load on large controllers.");
            }
            return FormValidation.ok();
        } catch (NumberFormatException e) {
            return FormValidation.error("Must be a valid integer.");
        }
    }

    @POST
    public FormValidation doCheckMaxHistoryEntries(@QueryParameter String value) {
        Jenkins.get().checkPermission(Jenkins.ADMINISTER);
        try {
            int max = Integer.parseInt(value.trim());
            if (max < 5 || max > 200) {
                return FormValidation.error("History size must be between 5 and 200.");
            }
            return FormValidation.ok();
        } catch (NumberFormatException e) {
            return FormValidation.error("Must be a valid integer.");
        }
    }
}
