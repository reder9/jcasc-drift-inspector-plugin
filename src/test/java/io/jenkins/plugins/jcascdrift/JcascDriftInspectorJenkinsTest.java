package io.jenkins.plugins.jcascdrift;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.jenkins.plugins.casc.ConfigurationAsCode;
import io.jenkins.plugins.jcascdrift.configuration.JcascDriftGlobalConfiguration;
import io.jenkins.plugins.jcascdrift.model.DriftReport;
import io.jenkins.plugins.jcascdrift.model.DriftType;
import io.jenkins.plugins.jcascdrift.monitoring.DriftAdministrativeMonitor;
import io.jenkins.plugins.jcascdrift.service.JcascDriftService;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import jenkins.model.Jenkins;
import org.htmlunit.HttpMethod;
import org.htmlunit.Page;
import org.htmlunit.WebRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class JcascDriftInspectorJenkinsTest {

    @TempDir
    Path tempDir;

    @AfterEach
    void tearDown() {
        JcascDriftService.get().clearCache();
    }

    @Test
    void detectsLiveDriftAndActivatesAdministrativeMonitor(JenkinsRule r) throws Exception {
        Path cascFile = tempDir.resolve("jenkins.yaml");
        Files.writeString(cascFile, """
                jenkins:
                  numExecutors: 1
                  systemMessage: "Declared via JCasC"
                  scmCheckoutRetryCount: 2
                """, StandardCharsets.UTF_8);

        ConfigurationAsCode.get().configure(cascFile.toAbsolutePath().toString());

        // Immediately after applying JCasC, declared keys should be in sync
        DriftReport initialReport = JcascDriftService.get().runScan();
        assertTrue(initialReport.isCascConfigured(), () -> "Warnings: " + initialReport.getWarnings());
        assertFalse(initialReport.getSources().isEmpty());
        assertTrue(initialReport.getWarnings().isEmpty(), () -> "Warnings: " + initialReport.getWarnings());
        assertTrue(initialReport.getSummary().isInSync(), () -> "Unexpected drift: " + initialReport.getEntries());

        DriftAdministrativeMonitor monitor =
                r.jenkins.getExtensionList(DriftAdministrativeMonitor.class).get(0);
        assertFalse(monitor.isActivated());

        // Introduce live drift via controller API (simulating UI edit)
        r.jenkins.setNumExecutors(4);
        r.jenkins.setSystemMessage("Edited manually in UI");

        DriftReport driftedReport = JcascDriftService.get().runScan();
        assertFalse(driftedReport.getSummary().isInSync());
        assertEquals(2, driftedReport.getSummary().getModified());
        assertTrue(driftedReport.getEntries().stream()
                .anyMatch(e -> e.getPath().equals("jenkins.numExecutors")
                        && e.getType() == DriftType.MODIFIED
                        && "1".equals(e.getDeclaredValue())
                        && "4".equals(e.getLiveValue())));
        assertTrue(driftedReport.getEntries().stream()
                .anyMatch(e -> e.getPath().equals("jenkins.systemMessage") && e.getType() == DriftType.MODIFIED));
        assertTrue(driftedReport.getReconciliationPatchYaml().contains("numExecutors: 4"));
        assertTrue(monitor.isActivated());
        assertEquals(2, monitor.getManagedDriftCount());

        // Ignoring both paths brings controller back to in-sync
        JcascDriftGlobalConfiguration cfg = JcascDriftGlobalConfiguration.get();
        cfg.addIgnorePattern("jenkins.numExecutors");
        cfg.addIgnorePattern("jenkins.systemMessage");

        DriftReport ignoredReport = JcascDriftService.get().runScan();
        assertTrue(ignoredReport.getSummary().isInSync());
        assertEquals(2, ignoredReport.getIgnoredCount());
        assertFalse(monitor.isActivated());
    }

    @Test
    void managementLinkAndEndpointsRenderCleanly(JenkinsRule r) throws Exception {
        Path cascFile = tempDir.resolve("jenkins-ui.yaml");
        Files.writeString(cascFile, """
                jenkins:
                  numExecutors: 2
                """, StandardCharsets.UTF_8);
        ConfigurationAsCode.get().configure(cascFile.toAbsolutePath().toString());

        try (JenkinsRule.WebClient wc = r.createWebClient()) {
            Page htmlPage = wc.goTo("configuration-as-code-drift");
            assertEquals(200, htmlPage.getWebResponse().getStatusCode());
            assertTrue(htmlPage.getWebResponse().getContentAsString().contains("Configuration as Code Drift"));

            Page jsonPage = wc.goTo("configuration-as-code-drift/report", "application/json");
            assertEquals(200, jsonPage.getWebResponse().getStatusCode());
            String json = jsonPage.getWebResponse().getContentAsString();
            assertNotNull(json);
            assertTrue(json.contains("\"cascConfigured\" : true"));

            Page patchPage = wc.goTo("configuration-as-code-drift/patch", "text/yaml");
            assertEquals(200, patchPage.getWebResponse().getStatusCode());
            assertTrue(patchPage.getWebResponse().getContentAsString().contains("#"));
        }
    }

    @Test
    void enforcesAdminPermissionsAndPostMethods(JenkinsRule r) throws Exception {
        r.jenkins.setSecurityRealm(r.createDummySecurityRealm());
        r.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.ADMINISTER)
                .everywhere()
                .to("admin")
                .grant(Jenkins.READ)
                .everywhere()
                .to("viewer"));

        // Non-admin user must be denied access (403) on UI and API endpoints
        try (JenkinsRule.WebClient viewerWc = r.createWebClient()) {
            viewerWc.login("viewer");
            viewerWc.setThrowExceptionOnFailingStatusCode(false);
            assertEquals(
                    403,
                    viewerWc.goTo("configuration-as-code-drift")
                            .getWebResponse()
                            .getStatusCode());
            assertEquals(
                    403,
                    viewerWc.goTo("configuration-as-code-drift/report", null)
                            .getWebResponse()
                            .getStatusCode());
            assertEquals(
                    403,
                    viewerWc.goTo("configuration-as-code-drift/patch", null)
                            .getWebResponse()
                            .getStatusCode());
        }

        // State-changing endpoints must reject GET (405) and succeed via POST for admins
        try (JenkinsRule.WebClient adminWc = r.createWebClient()) {
            adminWc.login("admin");
            adminWc.setThrowExceptionOnFailingStatusCode(false);

            assertEquals(
                    405,
                    adminWc.goTo("configuration-as-code-drift/scan")
                            .getWebResponse()
                            .getStatusCode());
            assertEquals(
                    405,
                    adminWc.goTo("configuration-as-code-drift/ignore?path=jenkins.numExecutors")
                            .getWebResponse()
                            .getStatusCode());
            assertEquals(
                    405,
                    adminWc.goTo("configuration-as-code-drift/unignore?path=jenkins.numExecutors")
                            .getWebResponse()
                            .getStatusCode());

            WebRequest ignoreReq = new WebRequest(
                    URI.create(r.getURL() + "configuration-as-code-drift/ignore?path=jenkins.numExecutors")
                            .toURL(),
                    HttpMethod.POST);
            adminWc.addCrumb(ignoreReq);
            Page ignoreResp = adminWc.getPage(ignoreReq);
            assertEquals(200, ignoreResp.getWebResponse().getStatusCode());
            assertTrue(
                    JcascDriftGlobalConfiguration.get().getIgnorePatternList().contains("jenkins.numExecutors"));

            WebRequest unignoreReq = new WebRequest(
                    URI.create(r.getURL() + "configuration-as-code-drift/unignore?path=jenkins.numExecutors")
                            .toURL(),
                    HttpMethod.POST);
            adminWc.addCrumb(unignoreReq);
            Page unignoreResp = adminWc.getPage(unignoreReq);
            assertEquals(200, unignoreResp.getWebResponse().getStatusCode());
            assertFalse(
                    JcascDriftGlobalConfiguration.get().getIgnorePatternList().contains("jenkins.numExecutors"));
        }
    }

    @Test
    void supportsJcascSelfConfigurationAndHistoryCap(JenkinsRule r) throws Exception {
        Path cascFile = tempDir.resolve("self-config.yaml");
        Files.writeString(cascFile, """
                unclassified:
                  configurationAsCodeDrift:
                    ignorePatterns: |
                      jenkins.crumbIssuer
                      unclassified.location.url
                    checkIntervalMinutes: 30
                    enableAdministrativeMonitor: false
                    normalizeLineEndings: true
                    strictExtraProperties: true
                    maxHistoryEntries: 5
                """, StandardCharsets.UTF_8);

        ConfigurationAsCode.get().configure(cascFile.toAbsolutePath().toString());

        JcascDriftGlobalConfiguration cfg = JcascDriftGlobalConfiguration.get();
        assertEquals(30, cfg.getCheckIntervalMinutes());
        assertFalse(cfg.isEnableAdministrativeMonitor());
        assertTrue(cfg.isStrictExtraProperties());
        assertEquals(5, cfg.getMaxHistoryEntries());
        assertEquals(2, cfg.getIgnorePatternList().size());

        // Run 8 scans and confirm history is capped at maxHistoryEntries (5)
        for (int i = 0; i < 8; i++) {
            JcascDriftService.get().runScan();
        }
        assertEquals(5, JcascDriftService.get().getHistory().size());
    }
}
