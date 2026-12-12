package io.jenkins.plugins.jcascdrift.service;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.ProxyConfiguration;
import io.jenkins.plugins.casc.ConfigurationAsCode;
import io.jenkins.plugins.casc.ConfigurationContext;
import io.jenkins.plugins.casc.ConfiguratorRegistry;
import io.jenkins.plugins.casc.RootElementConfigurator;
import io.jenkins.plugins.casc.model.CNode;
import io.jenkins.plugins.casc.model.Mapping;
import io.jenkins.plugins.casc.model.Scalar;
import io.jenkins.plugins.casc.model.Sequence;
import io.jenkins.plugins.jcascdrift.configuration.JcascDriftGlobalConfiguration;
import io.jenkins.plugins.jcascdrift.engine.SecretRedactor;
import io.jenkins.plugins.jcascdrift.engine.YamlDriftEngine;
import io.jenkins.plugins.jcascdrift.engine.YamlMergeUtil;
import io.jenkins.plugins.jcascdrift.model.DriftReport;
import io.jenkins.plugins.jcascdrift.model.DriftSnapshot;
import io.jenkins.plugins.jcascdrift.model.DriftSummary;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Stream;

/**
 * Core service that loads declarative JCasC sources, describes live Jenkins state via
 * {@link RootElementConfigurator}, runs {@link YamlDriftEngine}, and caches the latest
 * {@link DriftReport} + scan history.
 */
public final class JcascDriftService {

    private static final Logger LOGGER = Logger.getLogger(JcascDriftService.class.getName());
    private static final JcascDriftService INSTANCE = new JcascDriftService();

    private final AtomicReference<DriftReport> latestReport = new AtomicReference<>();
    private final Deque<DriftSnapshot> history = new ArrayDeque<>();

    private JcascDriftService() {}

    @NonNull
    public static JcascDriftService get() {
        return INSTANCE;
    }

    @CheckForNull
    public DriftReport getLatestReport() {
        return latestReport.get();
    }

    @NonNull
    public DriftReport getOrRunScan() {
        DriftReport cached = latestReport.get();
        if (cached != null) {
            return cached;
        }
        return runScan();
    }

    @NonNull
    public List<DriftSnapshot> getHistory() {
        synchronized (history) {
            return List.copyOf(history);
        }
    }

    public void clearCache() {
        latestReport.set(null);
        synchronized (history) {
            history.clear();
        }
    }

    /**
     * Runs a fresh drift scan against the live Jenkins controller and updates the cached report and history.
     */
    @NonNull
    public DriftReport runScan() {
        long startNanos = System.nanoTime();
        String timestampIso = Instant.now().toString();
        List<String> loadedSources = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        ConfigurationAsCode casc = ConfigurationAsCode.get();
        List<String> rawSources = casc != null ? casc.getSources() : List.of();
        boolean cascConfigured = rawSources != null && !rawSources.isEmpty();

        Map<String, Object> declaredTree = new LinkedHashMap<>();
        if (cascConfigured) {
            for (String source : rawSources) {
                loadSourceIntoTree(source, declaredTree, loadedSources, warnings);
            }
        } else {
            warnings.add("No JCasC sources are currently configured (CASC_JENKINS_CONFIG is unset or empty).");
        }

        Map<String, Object> liveTree = describeLiveConfiguration(warnings);

        boolean hasLoadedSources = !loadedSources.isEmpty();
        JcascDriftGlobalConfiguration cfg = JcascDriftGlobalConfiguration.get();
        DriftReport report;
        if (!cascConfigured || !hasLoadedSources) {
            long durationMs = (System.nanoTime() - startNanos) / 1_000_000L;
            report = new DriftReport(
                    timestampIso,
                    durationMs,
                    loadedSources,
                    warnings,
                    new DriftSummary(0, 0, 0, 0, 0, 0, 0, 0),
                    List.of(),
                    "# No readable JCasC sources loaded.\n",
                    0,
                    false);
        } else {
            YamlDriftEngine engine = new YamlDriftEngine(
                    cfg.getIgnorePatternList(),
                    System.getenv(),
                    cfg.isNormalizeLineEndings(),
                    cfg.isStrictExtraProperties());
            YamlDriftEngine.DiffResult result = engine.compare(declaredTree, liveTree);
            long durationMs = (System.nanoTime() - startNanos) / 1_000_000L;
            report = new DriftReport(
                    timestampIso,
                    durationMs,
                    loadedSources,
                    warnings,
                    result.getSummary(),
                    result.getEntries(),
                    result.getReconciliationPatchYaml(),
                    result.getIgnoredCount(),
                    true);
        }

        latestReport.set(report);
        recordHistory(report, cfg.getMaxHistoryEntries());
        return report;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private Map<String, Object> describeLiveConfiguration(List<String> warnings) {
        Map<String, Object> liveRoot = new LinkedHashMap<>();
        try {
            ConfiguratorRegistry registry = ConfiguratorRegistry.get();
            ConfigurationContext context = new ConfigurationContext(registry);
            for (RootElementConfigurator root : RootElementConfigurator.all()) {
                try {
                    Object target = root.getTargetComponent(context);
                    CNode described = root.describe(target, context);
                    if (described != null) {
                        Object converted = convertCNode(described);
                        if (converted != null) {
                            liveRoot.put(root.getName(), converted);
                        }
                    }
                } catch (Exception e) {
                    LOGGER.log(Level.FINE, "Skipping root configurator " + root.getName() + " during drift export", e);
                }
            }
        } catch (Exception e) {
            LOGGER.log(Level.WARNING, "Failed to inspect live JCasC configuration", e);
            warnings.add("Failed to inspect live JCasC configuration: " + e.getMessage());
        }
        return liveRoot;
    }

    @CheckForNull
    private Object convertCNode(@CheckForNull CNode node) {
        if (node == null) {
            return null;
        }
        if (node instanceof Mapping mapping) {
            Map<String, Object> sorted = new TreeMap<>();
            for (Map.Entry<String, CNode> entry : mapping.entrySet()) {
                Object child = convertCNode(entry.getValue());
                if (child != null) {
                    sorted.put(entry.getKey(), child);
                }
            }
            return new LinkedHashMap<>(sorted);
        }
        if (node instanceof Sequence sequence) {
            List<Object> list = new ArrayList<>(sequence.size());
            for (CNode item : sequence) {
                Object child = convertCNode(item);
                if (child != null) {
                    list.add(child);
                }
            }
            return list;
        }
        if (node instanceof Scalar scalar) {
            if (scalar.isSensitiveData() || scalar.isMasked()) {
                return SecretRedactor.REDACTED_PLACEHOLDER;
            }
            return parseScalarValue(scalar);
        }
        return node.toString();
    }

    private Object parseScalarValue(Scalar scalar) {
        String raw = scalar.getValue();
        if (raw == null) {
            return null;
        }
        Scalar.Format fmt = scalar.getFormat();
        if (fmt == Scalar.Format.BOOLEAN) {
            return Boolean.parseBoolean(raw);
        }
        if (fmt == Scalar.Format.NUMBER) {
            try {
                return Integer.parseInt(raw);
            } catch (NumberFormatException ignored) {
                try {
                    return Long.parseLong(raw);
                } catch (NumberFormatException ignored2) {
                    return raw;
                }
            }
        }
        return raw;
    }

    private void recordHistory(DriftReport report, int maxEntries) {
        DriftSnapshot snapshot = DriftSnapshot.fromReport(report);
        synchronized (history) {
            history.addFirst(snapshot);
            while (history.size() > maxEntries) {
                history.removeLast();
            }
        }
    }

    private void loadSourceIntoTree(
            String source, Map<String, Object> target, List<String> loadedSources, List<String> warnings) {
        if (source == null || source.isBlank()) {
            return;
        }
        try {
            String lowerSource = source.toLowerCase(Locale.ROOT);
            if (lowerSource.startsWith("http://") || lowerSource.startsWith("https://")) {
                String content = readUrl(source);
                Map<String, Object> parsed = YamlMergeUtil.parseYaml(content);
                YamlMergeUtil.deepMergeInto(target, parsed);
                loadedSources.add(source);
                return;
            }

            Path localPath = toLocalPath(source);
            List<Path> paths = resolveLocalYamlPaths(localPath);
            if (paths.isEmpty()) {
                warnings.add("JCasC source resolved to no YAML files: " + source);
                return;
            }
            for (Path path : paths) {
                String content = Files.readString(path, StandardCharsets.UTF_8);
                Map<String, Object> parsed = YamlMergeUtil.parseYaml(content);
                YamlMergeUtil.deepMergeInto(target, parsed);
                loadedSources.add(path.toString());
            }
        } catch (Exception e) {
            LOGGER.log(Level.WARNING, "Failed to read JCasC source: " + source, e);
            warnings.add("Unable to load JCasC source '" + source + "': " + e.getMessage());
        }
    }

    private static Path toLocalPath(String source) {
        if (source.startsWith("file:")) {
            return Path.of(URI.create(source));
        }
        return Path.of(source);
    }

    private static List<Path> resolveLocalYamlPaths(Path sourcePath) throws IOException {
        if (!Files.exists(sourcePath)) {
            return List.of();
        }
        if (Files.isRegularFile(sourcePath)) {
            return List.of(sourcePath);
        }
        if (Files.isDirectory(sourcePath)) {
            try (Stream<Path> walk = Files.walk(sourcePath)) {
                return walk.filter(Files::isRegularFile)
                        .filter(p -> !isHiddenSegment(sourcePath, p))
                        .filter(JcascDriftService::isYamlFile)
                        .sorted(Comparator.comparing(Path::toString))
                        .toList();
            }
        }
        return List.of();
    }

    private static boolean isHiddenSegment(Path root, Path candidate) {
        Path rel = root.relativize(candidate);
        for (Path part : rel) {
            if (part.toString().startsWith(".")) {
                return true;
            }
        }
        return false;
    }

    private static boolean isYamlFile(Path path) {
        Path fileName = path.getFileName();
        if (fileName == null) {
            return false;
        }
        String lower = fileName.toString().toLowerCase(Locale.ROOT);
        return lower.endsWith(".yaml") || lower.endsWith(".yml");
    }

    private static String readUrl(String sourceUrl) throws IOException {
        HttpClient client = ProxyConfiguration.newHttpClientBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        HttpRequest request = HttpRequest.newBuilder(URI.create(sourceUrl))
                .timeout(Duration.ofSeconds(15))
                .GET()
                .build();
        try {
            HttpResponse<String> response =
                    client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IOException("HTTP " + response.statusCode() + " fetching " + sourceUrl);
            }
            return response.body();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while fetching " + sourceUrl, e);
        }
    }
}
