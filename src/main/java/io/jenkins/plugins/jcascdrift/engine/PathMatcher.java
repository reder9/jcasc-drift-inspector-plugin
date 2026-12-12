package io.jenkins.plugins.jcascdrift.engine;

import edu.umd.cs.findbugs.annotations.NonNull;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Matches YAML drift paths against user-configured glob ignore patterns.
 *
 * <p>Supported syntax:
 * <ul>
 *   <li>{@code *} matches any characters except {@code .}</li>
 *   <li>{@code **} matches any characters including {@code .}</li>
 *   <li>Exact paths like {@code jenkins.crumbIssuer} also match descendants ({@code jenkins.crumbIssuer.excludeClientIPFromCrumb})</li>
 * </ul>
 */
public final class PathMatcher {

    private final List<Pattern> patterns;

    public PathMatcher(@NonNull List<String> rawPatterns) {
        List<Pattern> compiled = new ArrayList<>();
        for (String raw : rawPatterns) {
            if (raw == null) {
                continue;
            }
            String trimmed = raw.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            compiled.add(compileGlob(trimmed));
        }
        this.patterns = List.copyOf(compiled);
    }

    public boolean isIgnored(@NonNull String path) {
        for (Pattern pattern : patterns) {
            if (pattern.matcher(path).matches()) {
                return true;
            }
        }
        return false;
    }

    public int getPatternCount() {
        return patterns.size();
    }

    private static Pattern compileGlob(String glob) {
        StringBuilder regex = new StringBuilder("^");
        int i = 0;
        while (i < glob.length()) {
            char c = glob.charAt(i);
            if (c == '*') {
                if (i + 1 < glob.length() && glob.charAt(i + 1) == '*') {
                    regex.append(".*");
                    i += 2;
                } else {
                    regex.append("[^.]*");
                    i++;
                }
            } else if ("\\.^$|?+()[]{}".indexOf(c) >= 0) {
                regex.append('\\').append(c);
                i++;
            } else {
                regex.append(c);
                i++;
            }
        }
        // Match exact path or any child path under it
        regex.append("(?:\\..*|\\[.*)?$");
        return Pattern.compile(regex.toString());
    }
}
