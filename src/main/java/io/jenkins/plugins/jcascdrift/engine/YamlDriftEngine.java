package io.jenkins.plugins.jcascdrift.engine;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import io.jenkins.plugins.jcascdrift.model.DriftEntry;
import io.jenkins.plugins.jcascdrift.model.DriftSeverity;
import io.jenkins.plugins.jcascdrift.model.DriftSummary;
import io.jenkins.plugins.jcascdrift.model.DriftType;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Semantic structural diff engine comparing declarative JCasC YAML trees against
 * live exported Jenkins JCasC YAML trees.
 */
public final class YamlDriftEngine {

    private static final List<String> IDENTITY_KEYS = List.of("name", "id", "url", "label", "description");

    private final PathMatcher ignoreMatcher;
    private final Map<String, String> environment;
    private final boolean normalizeLineEndings;
    private final boolean strictExtraProperties;

    public YamlDriftEngine(
            @NonNull List<String> ignorePatterns,
            @NonNull Map<String, String> environment,
            boolean normalizeLineEndings) {
        this(ignorePatterns, environment, normalizeLineEndings, false);
    }

    public YamlDriftEngine(
            @NonNull List<String> ignorePatterns,
            @NonNull Map<String, String> environment,
            boolean normalizeLineEndings,
            boolean strictExtraProperties) {
        this.ignoreMatcher = new PathMatcher(ignorePatterns);
        this.environment = Map.copyOf(environment);
        this.normalizeLineEndings = normalizeLineEndings;
        this.strictExtraProperties = strictExtraProperties;
    }

    /**
     * Executes a full structural comparison between {@code declared} (JCasC source) and {@code live}
     * (running controller export).
     */
    @NonNull
    public DiffResult compare(@NonNull Map<String, Object> declared, @NonNull Map<String, Object> live) {
        List<DriftEntry> entries = new ArrayList<>();
        Map<String, Object> patchRoot = new LinkedHashMap<>();
        int[] ignoredCounter = new int[] {0};

        Set<String> allTopKeys = new LinkedHashSet<>();
        allTopKeys.addAll(declared.keySet());
        allTopKeys.addAll(live.keySet());

        for (String topKey : allTopKeys) {
            boolean inDeclared = declared.containsKey(topKey);
            boolean inLive = live.containsKey(topKey);

            if (ignoreMatcher.isIgnored(topKey)) {
                ignoredCounter[0]++;
                continue;
            }

            if (inDeclared && !inLive) {
                addEntry(
                        entries,
                        topKey,
                        topKey,
                        DriftType.REMOVED,
                        declared.get(topKey),
                        null,
                        "Section declared in JCasC is absent from live export",
                        ignoredCounter);
            } else if (!inDeclared && inLive) {
                addEntry(
                        entries,
                        topKey,
                        topKey,
                        DriftType.UNMANAGED_EXTRA,
                        null,
                        live.get(topKey),
                        "Top-level section present in live Jenkins but not declared in JCasC",
                        ignoredCounter);
            } else {
                diffValues(
                        topKey,
                        topKey,
                        declared.get(topKey),
                        live.get(topKey),
                        entries,
                        patchRoot,
                        ignoredCounter,
                        true);
            }
        }

        // Sort entries: managed first, then by severity (HIGH -> MEDIUM -> LOW), then by path
        entries.sort(Comparator.comparingInt((DriftEntry e) -> e.getType() == DriftType.UNMANAGED_EXTRA ? 1 : 0)
                .thenComparingInt(e -> severityOrder(e.getSeverity()))
                .thenComparing(DriftEntry::getPath));

        DriftSummary summary = buildSummary(entries);
        String patchYaml = patchRoot.isEmpty()
                ? "# No managed configuration drift detected.\n"
                : "# Minimal JCasC reconciliation patch reflecting live controller values\n"
                        + YamlMergeUtil.dumpYaml(patchRoot);

        return new DiffResult(entries, summary, patchYaml, ignoredCounter[0]);
    }

    @SuppressWarnings("unchecked")
    private void diffValues(
            String path,
            String section,
            @CheckForNull Object declaredVal,
            @CheckForNull Object liveVal,
            List<DriftEntry> entries,
            Map<String, Object> patchRoot,
            int[] ignoredCounter,
            boolean isTopSection) {
        if (ignoreMatcher.isIgnored(path)) {
            ignoredCounter[0]++;
            return;
        }

        if (declaredVal == null && liveVal == null) {
            return;
        }

        if (declaredVal instanceof Map<?, ?> decMapRaw && liveVal instanceof Map<?, ?> liveMapRaw) {
            Map<String, Object> decMap = (Map<String, Object>) decMapRaw;
            Map<String, Object> liveMap = (Map<String, Object>) liveMapRaw;
            diffMaps(path, section, decMap, liveMap, entries, patchRoot, ignoredCounter, isTopSection);
            return;
        }

        if (declaredVal instanceof List<?> decList && liveVal instanceof List<?> liveList) {
            diffLists(path, section, decList, liveList, entries, patchRoot, ignoredCounter);
            return;
        }

        if (!scalarsEqual(path, declaredVal, liveVal)) {
            boolean sensitive = isSensitive(path, declaredVal, liveVal);
            String note = buildScalarNote(declaredVal, liveVal, sensitive);
            addEntry(entries, path, section, DriftType.MODIFIED, declaredVal, liveVal, note, ignoredCounter);
            putIntoPatch(patchRoot, path, sensitive ? SecretRedactor.REDACTED_PLACEHOLDER : liveVal);
        }
    }

    private void diffMaps(
            String basePath,
            String section,
            Map<String, Object> declaredMap,
            Map<String, Object> liveMap,
            List<DriftEntry> entries,
            Map<String, Object> patchRoot,
            int[] ignoredCounter,
            boolean isTopSection) {
        Set<String> allKeys = new LinkedHashSet<>();
        allKeys.addAll(declaredMap.keySet());
        allKeys.addAll(liveMap.keySet());

        for (String key : allKeys) {
            String childPath = basePath + "." + key;
            if (ignoreMatcher.isIgnored(childPath)) {
                ignoredCounter[0]++;
                continue;
            }
            boolean inDec = declaredMap.containsKey(key);
            boolean inLive = liveMap.containsKey(key);

            if (inDec && !inLive) {
                Object decVal = declaredMap.get(key);
                // Sensitive fields like local user passwords are often omitted or hashed differently on export
                if (SecretRedactor.isSensitivePath(childPath) && SecretRedactor.containsPlaceholder(decVal)) {
                    continue;
                }
                // JCasC omits certain default values on export (e.g., node mode: NORMAL)
                if (isKnownOmittedExportDefault(childPath, key, decVal)) {
                    continue;
                }
                // HudsonPrivateSecurityRealm accepts 'id' in YAML but exports 'name' for the same user
                if (key.equals("id")
                        && liveMap.containsKey("name")
                        && scalarsEqual(childPath, decVal, liveMap.get("name"))) {
                    continue;
                }
                addEntry(
                        entries,
                        childPath,
                        section,
                        DriftType.REMOVED,
                        decVal,
                        null,
                        "Key declared in JCasC is absent from live Jenkins export",
                        ignoredCounter);
            } else if (!inDec && inLive) {
                // Skip 'name' when 'id' was already declared and matched for the same user object
                if (key.equals("name")
                        && declaredMap.containsKey("id")
                        && scalarsEqual(childPath, declaredMap.get("id"), liveMap.get(key))) {
                    continue;
                }
                // Undeclared map properties exported by live Jenkins (both top-level plugin defaults
                // and implicit nested defaults like workDirSettings.internalDir or enableCaptcha) are
                // classified as UNMANAGED_EXTRA unless strictExtraProperties is enabled.
                boolean treatAsManaged = !isTopSection && strictExtraProperties;
                DriftType type = treatAsManaged ? DriftType.ADDED_IN_LIVE : DriftType.UNMANAGED_EXTRA;
                String note = treatAsManaged
                        ? "Extra property present in live Jenkins inside a JCasC-managed block"
                        : "Default or optional property exported by live Jenkins (not declared in JCasC)";
                Object liveVal = liveMap.get(key);
                addEntry(entries, childPath, section, type, null, liveVal, note, ignoredCounter);
                if (type == DriftType.ADDED_IN_LIVE) {
                    boolean sensitive = isSensitive(childPath, null, liveVal);
                    putIntoPatch(patchRoot, childPath, sensitive ? SecretRedactor.REDACTED_PLACEHOLDER : liveVal);
                }
            } else {
                diffValues(
                        childPath,
                        section,
                        declaredMap.get(key),
                        liveMap.get(key),
                        entries,
                        patchRoot,
                        ignoredCounter,
                        false);
            }
        }
    }

    private void diffLists(
            String basePath,
            String section,
            List<?> declaredList,
            List<?> liveList,
            List<DriftEntry> entries,
            Map<String, Object> patchRoot,
            int[] ignoredCounter) {
        Map<String, Object> decKeyed = tryIndexListByIdentity(declaredList);
        Map<String, Object> liveKeyed = tryIndexListByIdentity(liveList);

        if (decKeyed != null && liveKeyed != null) {
            Set<String> allIds = new LinkedHashSet<>();
            allIds.addAll(decKeyed.keySet());
            allIds.addAll(liveKeyed.keySet());

            for (String itemKey : allIds) {
                String itemPath = basePath + "[" + itemKey + "]";
                if (ignoreMatcher.isIgnored(itemPath)) {
                    ignoredCounter[0]++;
                    continue;
                }
                boolean inDec = decKeyed.containsKey(itemKey);
                boolean inLive = liveKeyed.containsKey(itemKey);
                if (inDec && !inLive) {
                    addEntry(
                            entries,
                            itemPath,
                            section,
                            DriftType.REMOVED,
                            decKeyed.get(itemKey),
                            null,
                            "Item declared in JCasC list is missing in live Jenkins",
                            ignoredCounter);
                } else if (!inDec && inLive) {
                    Object liveItem = liveKeyed.get(itemKey);
                    addEntry(
                            entries,
                            itemPath,
                            section,
                            DriftType.ADDED_IN_LIVE,
                            null,
                            liveItem,
                            "Item exists in live Jenkins list but is not declared in JCasC",
                            ignoredCounter);
                    putIntoPatch(patchRoot, basePath, liveList);
                } else {
                    diffValues(
                            itemPath,
                            section,
                            decKeyed.get(itemKey),
                            liveKeyed.get(itemKey),
                            entries,
                            patchRoot,
                            ignoredCounter,
                            false);
                }
            }
            return;
        }

        // Fallback: compare scalar or unnamed lists element-by-element
        int max = Math.max(declaredList.size(), liveList.size());
        for (int i = 0; i < max; i++) {
            String itemPath = basePath + "[" + i + "]";
            if (ignoreMatcher.isIgnored(itemPath)) {
                ignoredCounter[0]++;
                continue;
            }
            if (i >= liveList.size()) {
                addEntry(
                        entries,
                        itemPath,
                        section,
                        DriftType.REMOVED,
                        declaredList.get(i),
                        null,
                        "List entry declared in JCasC was removed in live Jenkins",
                        ignoredCounter);
            } else if (i >= declaredList.size()) {
                addEntry(
                        entries,
                        itemPath,
                        section,
                        DriftType.ADDED_IN_LIVE,
                        null,
                        liveList.get(i),
                        "List entry added in live Jenkins",
                        ignoredCounter);
                putIntoPatch(patchRoot, basePath, liveList);
            } else {
                diffValues(
                        itemPath,
                        section,
                        declaredList.get(i),
                        liveList.get(i),
                        entries,
                        patchRoot,
                        ignoredCounter,
                        false);
            }
        }
    }

    /**
     * Attempts to index a list of YAML objects by a stable identity key (e.g., {@code name}, {@code id},
     * or a single-key wrapper like {@code permanent.name} or {@code docker.name}).
     * Returns {@code null} if items cannot be uniquely identified.
     */
    @CheckForNull
    private Map<String, Object> tryIndexListByIdentity(List<?> list) {
        if (list.isEmpty()) {
            return new LinkedHashMap<>();
        }
        Map<String, Object> indexed = new LinkedHashMap<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> map)) {
                return null;
            }
            String id = extractIdentity(map);
            if (id == null || indexed.containsKey(id)) {
                return null;
            }
            indexed.put(id, item);
        }
        return indexed;
    }

    @CheckForNull
    private String extractIdentity(Map<?, ?> map) {
        for (String key : IDENTITY_KEYS) {
            Object val = map.get(key);
            if (val instanceof String s && !s.isBlank()) {
                String resolved = SecretRedactor.containsPlaceholder(s)
                        ? SecretRedactor.resolveNonSensitivePlaceholders(s, environment)
                        : s;
                // Normalize 'id' and 'name' to a shared identity label so JCasC export aliases
                // (e.g. securityRealm.local.users: id -> name) match cleanly.
                String canonicalKey = key.equals("id") ? "name" : key;
                return canonicalKey + "=" + resolved;
            }
        }
        // Handle single-key JCasC wrapper objects like { permanent: { name: "docker-agent", ... } }
        if (map.size() == 1) {
            Map.Entry<?, ?> only = map.entrySet().iterator().next();
            if (only.getValue() instanceof Map<?, ?> inner) {
                String innerId = extractIdentity(inner);
                if (innerId != null) {
                    return only.getKey() + ":" + innerId;
                }
            }
        }
        return null;
    }

    private static boolean isKnownOmittedExportDefault(String path, String key, @CheckForNull Object declaredVal) {
        if (declaredVal == null) {
            return true;
        }
        String valStr = String.valueOf(declaredVal).trim();
        if (key.equals("mode") && valStr.equalsIgnoreCase("NORMAL") && path.contains(".nodes[")) {
            return true;
        }
        return false;
    }

    private boolean scalarsEqual(String path, @CheckForNull Object declaredVal, @CheckForNull Object liveVal) {
        if (Objects.equals(declaredVal, liveVal)) {
            return true;
        }
        if (declaredVal == null || liveVal == null) {
            return false;
        }

        // If the declared value is a secret placeholder (e.g., ${JENKINS_ADMIN_PASSWORD:-admin123})
        // and the live exported value is an encrypted Jenkins secret ({AQAA...}) or masked string,
        // treat as matching secret rather than false-positive drift.
        if (SecretRedactor.isSensitivePath(path)
                && SecretRedactor.containsPlaceholder(declaredVal)
                && (SecretRedactor.isEncryptedValue(liveVal) || liveVal instanceof String)) {
            return true;
        }

        String decStr = normalizeString(String.valueOf(declaredVal));
        String liveStr = normalizeString(String.valueOf(liveVal));
        if (decStr.equals(liveStr)) {
            return true;
        }

        // Resolve non-sensitive ${ENV:-default} placeholders in declared string
        if (!SecretRedactor.isSensitivePath(path) && SecretRedactor.containsPlaceholder(decStr)) {
            String resolved = normalizeString(SecretRedactor.resolveNonSensitivePlaceholders(decStr, environment));
            if (resolved.equals(liveStr)) {
                return true;
            }
        }

        // Handle case-insensitive enum strings (e.g., "NORMAL" vs "normal")
        if (decStr.equalsIgnoreCase(liveStr) && isLikelyEnum(decStr)) {
            return true;
        }

        return false;
    }

    private boolean isLikelyEnum(String s) {
        return s.matches("^[A-Za-z][A-Za-z0-9_]{1,40}$")
                && (s.equals(s.toUpperCase(Locale.ROOT)) || s.equals(s.toLowerCase(Locale.ROOT)));
    }

    private String normalizeString(String input) {
        if (!normalizeLineEndings) {
            return input;
        }
        return input.replace("\r\n", "\n").replace("\r", "\n").stripTrailing();
    }

    private boolean isSensitive(String path, @CheckForNull Object declaredVal, @CheckForNull Object liveVal) {
        return SecretRedactor.isSensitivePath(path)
                || SecretRedactor.isEncryptedValue(declaredVal)
                || SecretRedactor.isEncryptedValue(liveVal);
    }

    private String buildScalarNote(@CheckForNull Object declaredVal, @CheckForNull Object liveVal, boolean sensitive) {
        if (sensitive) {
            return "Sensitive value differs (values redacted for security)";
        }
        if (declaredVal != null && liveVal != null && !declaredVal.getClass().equals(liveVal.getClass())) {
            return "Value differs (declared "
                    + declaredVal.getClass().getSimpleName()
                    + " vs live "
                    + liveVal.getClass().getSimpleName()
                    + ")";
        }
        return "Live value differs from declarative JCasC value";
    }

    private void addEntry(
            List<DriftEntry> entries,
            String path,
            String section,
            DriftType type,
            @CheckForNull Object declaredVal,
            @CheckForNull Object liveVal,
            @CheckForNull String note,
            int[] ignoredCounter) {
        if (ignoreMatcher.isIgnored(path)) {
            ignoredCounter[0]++;
            return;
        }
        boolean sensitive = isSensitive(path, declaredVal, liveVal);
        String formattedDeclared = declaredVal == null
                ? null
                : (sensitive ? SecretRedactor.REDACTED_PLACEHOLDER : YamlMergeUtil.formatValue(declaredVal));
        String formattedLive = liveVal == null
                ? null
                : (sensitive ? SecretRedactor.REDACTED_PLACEHOLDER : YamlMergeUtil.formatValue(liveVal));

        DriftSeverity severity = classifySeverity(path, section, type);
        entries.add(new DriftEntry(path, section, type, severity, formattedDeclared, formattedLive, sensitive, note));
    }

    private static DriftSeverity classifySeverity(String path, String section, DriftType type) {
        if (type == DriftType.UNMANAGED_EXTRA) {
            return DriftSeverity.LOW;
        }
        String lower = path.toLowerCase(Locale.ROOT);
        boolean isWholeNodeOrCloudRemoval =
                type == DriftType.REMOVED && (lower.matches("^jenkins\\.(nodes|clouds)(\\[[^\\]]+])?$"));
        if (section.equalsIgnoreCase("security")
                || lower.contains("securityrealm")
                || lower.contains("authorizationstrategy")
                || lower.contains("markupformatter")
                || lower.contains("crumbissuer")
                || lower.contains("scriptsecurity")
                || isWholeNodeOrCloudRemoval) {
            return DriftSeverity.HIGH;
        }
        if (type == DriftType.MODIFIED || type == DriftType.REMOVED || type == DriftType.ADDED_IN_LIVE) {
            return DriftSeverity.MEDIUM;
        }
        return DriftSeverity.LOW;
    }

    private static int severityOrder(DriftSeverity severity) {
        return switch (severity) {
            case HIGH -> 0;
            case MEDIUM -> 1;
            case LOW -> 2;
        };
    }

    private static DriftSummary buildSummary(List<DriftEntry> entries) {
        int modified = 0;
        int removed = 0;
        int addedInLive = 0;
        int unmanagedExtra = 0;
        int high = 0;
        int medium = 0;
        int low = 0;

        for (DriftEntry e : entries) {
            switch (e.getType()) {
                case MODIFIED -> modified++;
                case REMOVED -> removed++;
                case ADDED_IN_LIVE -> addedInLive++;
                case UNMANAGED_EXTRA -> unmanagedExtra++;
            }
            if (e.getType() != DriftType.UNMANAGED_EXTRA) {
                switch (e.getSeverity()) {
                    case HIGH -> high++;
                    case MEDIUM -> medium++;
                    case LOW -> low++;
                }
            }
        }
        int totalManaged = modified + removed + addedInLive;
        return new DriftSummary(totalManaged, modified, removed, addedInLive, unmanagedExtra, high, medium, low);
    }

    /**
     * Inserts a drifted live value into the minimal reconciliation patch tree,
     * preserving valid JCasC list syntax for named/wrapped list items such as
     * {@code jenkins.nodes[permanent:name=docker-agent].permanent.numExecutors}.
     */
    @SuppressWarnings("unchecked")
    private static void putIntoPatch(Map<String, Object> root, String path, @CheckForNull Object value) {
        List<String> parts = splitPathRespectingBrackets(path);
        Map<String, Object> cursor = root;
        for (int i = 0; i < parts.size() - 1; i++) {
            String segment = parts.get(i);
            int bracketIdx = segment.indexOf('[');
            if (bracketIdx >= 0 && segment.endsWith("]")) {
                String listKey = segment.substring(0, bracketIdx);
                String selector = segment.substring(bracketIdx + 1, segment.length() - 1);
                List<Object> list = (List<Object>) cursor.computeIfAbsent(listKey, k -> new ArrayList<>());

                int colonIdx = selector.indexOf(':');
                int eqIdx = selector.indexOf('=');
                if (colonIdx > 0 && eqIdx > colonIdx) {
                    // Wrapper identity e.g. permanent:name=docker-agent
                    String wrapperKey = selector.substring(0, colonIdx);
                    String idKey = selector.substring(colonIdx + 1, eqIdx);
                    String idVal = selector.substring(eqIdx + 1);
                    Map<String, Object> wrapperMap = findOrCreateWrappedListItem(list, wrapperKey, idKey, idVal);
                    // Skip the redundant next segment if it repeats wrapperKey (e.g. .permanent)
                    if (i + 1 < parts.size() - 1 && parts.get(i + 1).equals(wrapperKey)) {
                        i++;
                    }
                    cursor = wrapperMap;
                } else if (eqIdx > 0) {
                    // Direct identity e.g. name=admin
                    String idKey = selector.substring(0, eqIdx);
                    String idVal = selector.substring(eqIdx + 1);
                    cursor = findOrCreateDirectListItem(list, idKey, idVal);
                } else {
                    // Numeric index fallback
                    Map<String, Object> item = new LinkedHashMap<>();
                    list.add(item);
                    cursor = item;
                }
                continue;
            }
            Object existing = cursor.get(segment);
            if (!(existing instanceof Map<?, ?>)) {
                Map<String, Object> next = new LinkedHashMap<>();
                cursor.put(segment, next);
                cursor = next;
            } else {
                cursor = (Map<String, Object>) existing;
            }
        }
        String leaf = parts.get(parts.size() - 1);
        cursor.put(leaf, value);
    }

    private static List<String> splitPathRespectingBrackets(String path) {
        List<String> parts = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        int bracketDepth = 0;
        for (int i = 0; i < path.length(); i++) {
            char c = path.charAt(i);
            if (c == '[') {
                bracketDepth++;
                current.append(c);
            } else if (c == ']') {
                bracketDepth = Math.max(0, bracketDepth - 1);
                current.append(c);
            } else if (c == '.' && bracketDepth == 0) {
                parts.add(current.toString());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        if (!current.isEmpty()) {
            parts.add(current.toString());
        }
        return parts;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> findOrCreateWrappedListItem(
            List<Object> list, String wrapperKey, String idKey, String idVal) {
        for (Object item : list) {
            if (item instanceof Map<?, ?> outer) {
                Object innerObj = outer.get(wrapperKey);
                if (innerObj instanceof Map<?, ?> inner && idVal.equals(inner.get(idKey))) {
                    return (Map<String, Object>) inner;
                }
            }
        }
        Map<String, Object> inner = new LinkedHashMap<>();
        inner.put(idKey, idVal);
        Map<String, Object> outer = new LinkedHashMap<>();
        outer.put(wrapperKey, inner);
        list.add(outer);
        return inner;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> findOrCreateDirectListItem(List<Object> list, String idKey, String idVal) {
        for (Object item : list) {
            if (item instanceof Map<?, ?> map && idVal.equals(map.get(idKey))) {
                return (Map<String, Object>) map;
            }
        }
        Map<String, Object> map = new LinkedHashMap<>();
        map.put(idKey, idVal);
        list.add(map);
        return map;
    }

    /**
     * Result container returned by {@link #compare(Map, Map)}.
     */
    public static final class DiffResult {
        private final List<DriftEntry> entries;
        private final DriftSummary summary;
        private final String reconciliationPatchYaml;
        private final int ignoredCount;

        public DiffResult(
                @NonNull List<DriftEntry> entries,
                @NonNull DriftSummary summary,
                @NonNull String reconciliationPatchYaml,
                int ignoredCount) {
            this.entries = List.copyOf(entries);
            this.summary = summary;
            this.reconciliationPatchYaml = reconciliationPatchYaml;
            this.ignoredCount = ignoredCount;
        }

        @NonNull
        public List<DriftEntry> getEntries() {
            return entries;
        }

        @NonNull
        public DriftSummary getSummary() {
            return summary;
        }

        @NonNull
        public String getReconciliationPatchYaml() {
            return reconciliationPatchYaml;
        }

        public int getIgnoredCount() {
            return ignoredCount;
        }
    }
}
