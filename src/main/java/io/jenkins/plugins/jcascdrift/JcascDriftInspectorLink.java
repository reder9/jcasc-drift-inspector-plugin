package io.jenkins.plugins.jcascdrift;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Extension;
import hudson.model.ManagementLink;
import hudson.security.Permission;
import io.jenkins.plugins.jcascdrift.configuration.JcascDriftGlobalConfiguration;
import io.jenkins.plugins.jcascdrift.model.DriftReport;
import io.jenkins.plugins.jcascdrift.model.DriftSnapshot;
import io.jenkins.plugins.jcascdrift.service.JcascDriftService;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import jenkins.model.Jenkins;
import org.kohsuke.stapler.QueryParameter;
import org.kohsuke.stapler.StaplerRequest2;
import org.kohsuke.stapler.StaplerResponse2;
import org.kohsuke.stapler.interceptor.RequirePOST;
import org.kohsuke.stapler.verb.GET;

/**
 * Manage Jenkins entry point and JSON/YAML API controller for Configuration as Code Drift.
 */
@Extension
public class JcascDriftInspectorLink extends ManagementLink {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

    @Override
    public String getIconFileName() {
        return "symbol-git-compare-outline plugin-ionicons-api";
    }

    @Override
    public String getDisplayName() {
        return "Configuration as Code Drift";
    }

    @Override
    public String getDescription() {
        return "Compare declarative Configuration as Code YAML against the live running Jenkins controller and generate reconciliation patches.";
    }

    @Override
    public String getUrlName() {
        return "configuration-as-code-drift";
    }

    @NonNull
    @Override
    public Category getCategory() {
        return Category.CONFIGURATION;
    }

    @NonNull
    @Override
    public Permission getRequiredPermission() {
        return Jenkins.ADMINISTER;
    }

    /**
     * Returns the current cached drift report (running an initial scan if none is cached yet).
     * Read-only endpoint protected by {@link Jenkins#ADMINISTER}.
     */
    @GET
    @SuppressWarnings("lgtm[jenkins/csrf]")
    public void doReport(StaplerRequest2 req, StaplerResponse2 rsp) throws IOException {
        Jenkins.get().checkPermission(Jenkins.ADMINISTER);
        DriftReport report = JcascDriftService.get().getOrRunScan();
        writeJsonPayload(rsp, report);
    }

    /**
     * Triggers a fresh drift scan against live Jenkins and returns the new report JSON.
     */
    @RequirePOST
    public void doScan(StaplerRequest2 req, StaplerResponse2 rsp) throws IOException {
        Jenkins.get().checkPermission(Jenkins.ADMINISTER);
        DriftReport report = JcascDriftService.get().runScan();
        writeJsonPayload(rsp, report);
    }

    /**
     * Adds a YAML path pattern to the ignore list, re-runs the scan, and returns the updated report JSON.
     */
    @RequirePOST
    public void doIgnore(StaplerRequest2 req, StaplerResponse2 rsp, @QueryParameter String path) throws IOException {
        Jenkins.get().checkPermission(Jenkins.ADMINISTER);
        if (path == null || path.isBlank()) {
            rsp.sendError(HttpServletResponse.SC_BAD_REQUEST, "Missing required 'path' parameter.");
            return;
        }
        JcascDriftGlobalConfiguration.get().addIgnorePattern(path.trim());
        DriftReport report = JcascDriftService.get().runScan();
        writeJsonPayload(rsp, report);
    }

    /**
     * Removes a YAML path pattern from the ignore list, re-runs the scan, and returns the updated report JSON.
     */
    @RequirePOST
    public void doUnignore(StaplerRequest2 req, StaplerResponse2 rsp, @QueryParameter String path) throws IOException {
        Jenkins.get().checkPermission(Jenkins.ADMINISTER);
        if (path == null || path.isBlank()) {
            rsp.sendError(HttpServletResponse.SC_BAD_REQUEST, "Missing required 'path' parameter.");
            return;
        }
        JcascDriftGlobalConfiguration.get().removeIgnorePattern(path.trim());
        DriftReport report = JcascDriftService.get().runScan();
        writeJsonPayload(rsp, report);
    }

    /**
     * Returns the minimal YAML reconciliation patch for the latest drift report.
     * Read-only endpoint protected by {@link Jenkins#ADMINISTER}.
     */
    @GET
    @SuppressWarnings("lgtm[jenkins/csrf]")
    public void doPatch(StaplerRequest2 req, StaplerResponse2 rsp, @QueryParameter(required = false) boolean download)
            throws IOException {
        Jenkins.get().checkPermission(Jenkins.ADMINISTER);
        DriftReport report = JcascDriftService.get().getOrRunScan();
        rsp.setContentType("text/yaml; charset=UTF-8");
        rsp.setCharacterEncoding(StandardCharsets.UTF_8.name());
        if (download) {
            rsp.setHeader("Content-Disposition", "attachment; filename=\"configuration-as-code-drift-patch.yaml\"");
        }
        rsp.getWriter().write(report.getReconciliationPatchYaml());
    }

    private void writeJsonPayload(StaplerResponse2 rsp, DriftReport report) throws IOException {
        List<DriftSnapshot> history = JcascDriftService.get().getHistory();
        List<String> ignorePatterns = JcascDriftGlobalConfiguration.get().getIgnorePatternList();

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("report", report);
        payload.put("history", history);
        payload.put("ignorePatterns", ignorePatterns);

        rsp.setContentType("application/json; charset=UTF-8");
        rsp.setCharacterEncoding(StandardCharsets.UTF_8.name());
        rsp.setHeader("Cache-Control", "no-store");
        OBJECT_MAPPER.writeValue(rsp.getWriter(), payload);
    }
}
