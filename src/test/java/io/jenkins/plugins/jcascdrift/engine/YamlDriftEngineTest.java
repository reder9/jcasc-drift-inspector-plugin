package io.jenkins.plugins.jcascdrift.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.jenkins.plugins.jcascdrift.model.DriftEntry;
import io.jenkins.plugins.jcascdrift.model.DriftSeverity;
import io.jenkins.plugins.jcascdrift.model.DriftType;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class YamlDriftEngineTest {

    @Test
    void identicalTreesAreInSync() {
        String yaml = """
                jenkins:
                  numExecutors: 0
                  mode: NORMAL
                  systemMessage: "Hello Jenkins"
                unclassified:
                  location:
                    adminAddress: "admin@example.com"
                """;
        Map<String, Object> declared = YamlMergeUtil.parseYaml(yaml);
        Map<String, Object> live = YamlMergeUtil.parseYaml(yaml);

        YamlDriftEngine engine = new YamlDriftEngine(List.of(), Map.of(), true);
        YamlDriftEngine.DiffResult result = engine.compare(declared, live);

        assertTrue(result.getSummary().isInSync());
        assertEquals(0, result.getSummary().getTotalManaged());
        assertTrue(result.getEntries().isEmpty());
    }

    @Test
    void detectsModifiedScalarAndGeneratesMinimalPatch() {
        String declaredYaml = """
                jenkins:
                  numExecutors: 0
                  scmCheckoutRetryCount: 2
                unclassified:
                  location:
                    adminAddress: "admin@example.com"
                """;
        String liveYaml = """
                jenkins:
                  numExecutors: 4
                  scmCheckoutRetryCount: 2
                  quietPeriod: 5
                unclassified:
                  location:
                    adminAddress: "ops@example.com"
                """;

        YamlDriftEngine engine = new YamlDriftEngine(List.of(), Map.of(), true);
        YamlDriftEngine.DiffResult result =
                engine.compare(YamlMergeUtil.parseYaml(declaredYaml), YamlMergeUtil.parseYaml(liveYaml));

        assertFalse(result.getSummary().isInSync());
        assertEquals(2, result.getSummary().getTotalManaged());
        assertEquals(2, result.getSummary().getModified());
        assertEquals(1, result.getSummary().getUnmanagedExtra()); // jenkins.quietPeriod

        String patch = result.getReconciliationPatchYaml();
        assertTrue(patch.contains("numExecutors: 4"));
        assertTrue(patch.contains("adminAddress: ops@example.com"));
        assertFalse(patch.contains("quietPeriod"));
    }

    @Test
    void matchesNamedListItemsRegardlessOfOrder() {
        String declaredYaml = """
                jenkins:
                  nodes:
                    - permanent:
                        name: "agent-a"
                        numExecutors: 2
                    - permanent:
                        name: "agent-b"
                        numExecutors: 2
                """;
        String liveYaml = """
                jenkins:
                  nodes:
                    - permanent:
                        name: "agent-b"
                        numExecutors: 4
                    - permanent:
                        name: "agent-a"
                        numExecutors: 2
                """;

        YamlDriftEngine engine = new YamlDriftEngine(List.of(), Map.of(), true);
        YamlDriftEngine.DiffResult result =
                engine.compare(YamlMergeUtil.parseYaml(declaredYaml), YamlMergeUtil.parseYaml(liveYaml));

        assertEquals(1, result.getSummary().getTotalManaged());
        DriftEntry entry = result.getEntries().get(0);
        assertEquals(DriftType.MODIFIED, entry.getType());
        assertTrue(entry.getPath().contains("agent-b"));
        assertEquals("2", entry.getDeclaredValue());
        assertEquals("4", entry.getLiveValue());

        // Verify reconciliation patch emits valid JCasC list syntax with identity preserved
        String patch = result.getReconciliationPatchYaml();
        assertTrue(patch.contains("- permanent:"), () -> "Expected YAML list entry in patch:\n" + patch);
        assertTrue(patch.contains("name: agent-b"), () -> "Expected identity key in patch:\n" + patch);
        assertTrue(patch.contains("numExecutors: 4"), () -> "Expected updated value in patch:\n" + patch);
        Map<String, Object> parsedPatch = YamlMergeUtil.parseYaml(patch);
        assertTrue(parsedPatch.containsKey("jenkins"));
    }

    @Test
    void separatesImplicitNestedDefaultsFromRealAddedListItems() {
        String declaredYaml = """
                jenkins:
                  securityRealm:
                    local:
                      allowsSignup: false
                  nodes:
                    - permanent:
                        name: "agent-a"
                        numExecutors: 2
                """;
        String liveYaml = """
                jenkins:
                  securityRealm:
                    local:
                      allowsSignup: false
                      enableCaptcha: false
                  nodes:
                    - permanent:
                        name: "agent-a"
                        numExecutors: 2
                    - permanent:
                        name: "rogue-ui-agent"
                        numExecutors: 1
                """;

        // Default mode: implicit nested default (enableCaptcha) is UNMANAGED_EXTRA,
        // while the newly added list item (rogue-ui-agent) IS managed ADDED_IN_LIVE drift.
        YamlDriftEngine defaultEngine = new YamlDriftEngine(List.of(), Map.of(), true, false);
        YamlDriftEngine.DiffResult defaultResult =
                defaultEngine.compare(YamlMergeUtil.parseYaml(declaredYaml), YamlMergeUtil.parseYaml(liveYaml));
        assertFalse(defaultResult.getSummary().isInSync());
        assertEquals(1, defaultResult.getSummary().getTotalManaged());
        assertEquals(1, defaultResult.getSummary().getAddedInLive());
        assertEquals(1, defaultResult.getSummary().getUnmanagedExtra());

        // Strict mode promotes implicit nested defaults to ADDED_IN_LIVE
        YamlDriftEngine strictEngine = new YamlDriftEngine(List.of(), Map.of(), true, true);
        YamlDriftEngine.DiffResult strictResult =
                strictEngine.compare(YamlMergeUtil.parseYaml(declaredYaml), YamlMergeUtil.parseYaml(liveYaml));
        assertEquals(2, strictResult.getSummary().getTotalManaged());
        assertEquals(2, strictResult.getSummary().getAddedInLive());
        assertEquals(0, strictResult.getSummary().getUnmanagedExtra());
    }

    @Test
    void resolvesNonSensitivePlaceholdersAndRedactsSecrets() {
        String declaredYaml = """
                jenkins:
                  securityRealm:
                    local:
                      users:
                        - id: "${JENKINS_ADMIN_ID:-admin}"
                          password: "${JENKINS_ADMIN_PASSWORD:-admin123}"
                unclassified:
                  location:
                    url: "${JENKINS_URL:-http://localhost:8080/}"
                  myPlugin:
                    apiToken: "plain-old-token"
                """;
        String liveYaml = """
                jenkins:
                  securityRealm:
                    local:
                      users:
                        - id: "admin"
                          password: "{AQAAABAAAAAQ1234567890abcdef1234567890==}"
                unclassified:
                  location:
                    url: "http://localhost:8080/"
                  myPlugin:
                    apiToken: "super-secret-new-token"
                """;

        YamlDriftEngine engine = new YamlDriftEngine(List.of(), Map.of(), true);
        YamlDriftEngine.DiffResult result =
                engine.compare(YamlMergeUtil.parseYaml(declaredYaml), YamlMergeUtil.parseYaml(liveYaml));

        assertEquals(1, result.getSummary().getTotalManaged());
        DriftEntry tokenEntry = result.getEntries().get(0);
        assertEquals("unclassified.myPlugin.apiToken", tokenEntry.getPath());
        assertTrue(tokenEntry.isRedacted());
        assertEquals(SecretRedactor.REDACTED_PLACEHOLDER, tokenEntry.getDeclaredValue());
        assertEquals(SecretRedactor.REDACTED_PLACEHOLDER, tokenEntry.getLiveValue());
        assertFalse(result.getReconciliationPatchYaml().contains("super-secret-new-token"));
    }

    @Test
    void respectsIgnorePatternsAndClassifiesSecurityAsHigh() {
        String declaredYaml = """
                jenkins:
                  numExecutors: 0
                security:
                  globalJobDslSecurityConfiguration:
                    useScriptSecurity: true
                """;
        String liveYaml = """
                jenkins:
                  numExecutors: 3
                security:
                  globalJobDslSecurityConfiguration:
                    useScriptSecurity: false
                """;

        YamlDriftEngine engine = new YamlDriftEngine(List.of("jenkins.numExecutors"), Map.of(), true);
        YamlDriftEngine.DiffResult result =
                engine.compare(YamlMergeUtil.parseYaml(declaredYaml), YamlMergeUtil.parseYaml(liveYaml));

        assertEquals(1, result.getIgnoredCount());
        assertEquals(1, result.getSummary().getTotalManaged());
        assertEquals(1, result.getSummary().getHighSeverity());
        DriftEntry secEntry = result.getEntries().get(0);
        assertEquals(DriftSeverity.HIGH, secEntry.getSeverity());
        assertEquals("security.globalJobDslSecurityConfiguration.useScriptSecurity", secEntry.getPath());
    }

    @Test
    void normalizesLineEndingsInMultilineValues() {
        Map<String, Object> declared = Map.of("jenkins", Map.of("systemMessage", "Line 1\r\nLine 2\r\n"));
        Map<String, Object> live = Map.of("jenkins", Map.of("systemMessage", "Line 1\nLine 2"));

        YamlDriftEngine engine = new YamlDriftEngine(List.of(), Map.of(), true);
        assertTrue(engine.compare(declared, live).getSummary().isInSync());
    }

    @Test
    void deepMergesMultiDocumentYaml() {
        String multi = """
                jenkins:
                  numExecutors: 0
                ---
                jenkins:
                  scmCheckoutRetryCount: 3
                """;
        Map<String, Object> merged = YamlMergeUtil.parseYaml(multi);
        @SuppressWarnings("unchecked")
        Map<String, Object> jenkins = (Map<String, Object>) merged.get("jenkins");
        assertEquals(0, jenkins.get("numExecutors"));
        assertEquals(3, jenkins.get("scmCheckoutRetryCount"));
    }

    @Test
    void handlesJcascExportQuirksWithoutFalsePositives() {
        String declaredYaml = """
                jenkins:
                  securityRealm:
                    local:
                      users:
                        - id: "admin"
                          password: "${ADMIN_PASS:-secret}"
                  nodes:
                    - permanent:
                        name: "docker-agent"
                        mode: NORMAL
                """;
        String liveYaml = """
                jenkins:
                  securityRealm:
                    local:
                      users:
                        - name: "admin"
                  nodes:
                    - permanent:
                        name: "docker-agent"
                """;

        YamlDriftEngine engine = new YamlDriftEngine(List.of(), Map.of(), true);
        YamlDriftEngine.DiffResult result =
                engine.compare(YamlMergeUtil.parseYaml(declaredYaml), YamlMergeUtil.parseYaml(liveYaml));

        assertTrue(result.getSummary().isInSync(), () -> "Unexpected drift: " + result.getEntries());
        assertFalse(SecretRedactor.isSensitivePath("jenkins.securityRealm.local.passwordComplexityRule"));
        assertTrue(SecretRedactor.isSensitivePath("jenkins.securityRealm.local.users[name=admin].password"));
    }
}
