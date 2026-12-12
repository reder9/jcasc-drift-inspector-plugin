package io.jenkins.plugins.jcascdrift.engine;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * Safe SnakeYAML parsing, multi-document JCasC deep merging, and clean YAML formatting.
 */
public final class YamlMergeUtil {

    private YamlMergeUtil() {}

    /**
     * Parses a YAML document safely using {@link SafeConstructor} into a normalized Map.
     */
    @NonNull
    public static Map<String, Object> parseYaml(@CheckForNull String yamlText) {
        if (yamlText == null || yamlText.isBlank()) {
            return new LinkedHashMap<>();
        }
        LoaderOptions loaderOptions = new LoaderOptions();
        loaderOptions.setAllowDuplicateKeys(false);
        loaderOptions.setMaxAliasesForCollections(200);
        loaderOptions.setCodePointLimit(10 * 1024 * 1024); // 10 MB
        Yaml yaml = new Yaml(new SafeConstructor(loaderOptions));

        Map<String, Object> merged = new LinkedHashMap<>();
        for (Object doc : yaml.loadAll(yamlText)) {
            if (doc instanceof Map<?, ?> map) {
                Map<String, Object> normalized = normalizeMap(map);
                deepMergeInto(merged, normalized);
            }
        }
        return merged;
    }

    /**
     * Deep-merges {@code overlay} into {@code target} following JCasC multi-file merge conventions:
     * maps are merged recursively, lists are appended, scalars are overwritten.
     */
    @SuppressWarnings("unchecked")
    public static void deepMergeInto(@NonNull Map<String, Object> target, @NonNull Map<String, Object> overlay) {
        for (Map.Entry<String, Object> entry : overlay.entrySet()) {
            String key = entry.getKey();
            Object overlayVal = entry.getValue();
            Object existingVal = target.get(key);

            if (existingVal instanceof Map<?, ?> && overlayVal instanceof Map<?, ?>) {
                Map<String, Object> mergedChild = new LinkedHashMap<>((Map<String, Object>) existingVal);
                deepMergeInto(mergedChild, (Map<String, Object>) overlayVal);
                target.put(key, mergedChild);
            } else if (existingVal instanceof List<?> && overlayVal instanceof List<?>) {
                List<Object> combined = new ArrayList<>((List<Object>) existingVal);
                combined.addAll((List<Object>) overlayVal);
                target.put(key, combined);
            } else {
                target.put(key, deepCopy(overlayVal));
            }
        }
    }

    /**
     * Formats any YAML value (scalar, map, or list) into a clean human-readable YAML string.
     */
    @NonNull
    public static String formatValue(@CheckForNull Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof String str) {
            return str;
        }
        if (value instanceof Number || value instanceof Boolean) {
            return String.valueOf(value);
        }
        return dumpYaml(value).trim();
    }

    /**
     * Serializes a map or object to clean block-style YAML.
     */
    @NonNull
    public static String dumpYaml(@NonNull Object data) {
        DumperOptions options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        options.setPrettyFlow(true);
        options.setIndent(2);
        options.setWidth(120);
        options.setSplitLines(false);
        Yaml yaml = new Yaml(options);
        return yaml.dump(data);
    }

    @NonNull
    private static Map<String, Object> normalizeMap(Map<?, ?> raw) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : raw.entrySet()) {
            if (entry.getKey() != null) {
                result.put(String.valueOf(entry.getKey()), normalizeValue(entry.getValue()));
            }
        }
        return result;
    }

    @CheckForNull
    private static Object normalizeValue(@CheckForNull Object value) {
        if (value instanceof Map<?, ?> map) {
            return normalizeMap(map);
        }
        if (value instanceof List<?> list) {
            List<Object> normalizedList = new ArrayList<>(list.size());
            for (Object item : list) {
                normalizedList.add(normalizeValue(item));
            }
            return normalizedList;
        }
        return value;
    }

    @CheckForNull
    private static Object deepCopy(@CheckForNull Object value) {
        if (value instanceof Map<?, ?> map) {
            return normalizeMap(map);
        }
        if (value instanceof List<?> list) {
            List<Object> copy = new ArrayList<>(list.size());
            for (Object item : list) {
                copy.add(deepCopy(item));
            }
            return copy;
        }
        return value;
    }
}
