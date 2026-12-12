package io.jenkins.plugins.jcascdrift.model;

/**
 * Classification of a configuration difference between declarative JCasC YAML and live Jenkins state.
 */
public enum DriftType {
    /** Key exists in both JCasC source and live configuration, but values differ. */
    MODIFIED,
    /** Key is declared in JCasC source but absent from the live Jenkins configuration. */
    REMOVED,
    /** Key exists in live configuration inside a JCasC-managed section, but is not declared in JCasC. */
    ADDED_IN_LIVE,
    /** Top-level or plugin section exported by live Jenkins that is not managed by JCasC source files. */
    UNMANAGED_EXTRA
}
