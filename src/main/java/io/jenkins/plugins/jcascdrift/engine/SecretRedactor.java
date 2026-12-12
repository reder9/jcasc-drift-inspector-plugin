package io.jenkins.plugins.jcascdrift.engine;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Redacts sensitive keys and encrypted Jenkins secrets, and safely resolves non-sensitive
 * JCasC {@code ${VAR:-default}} placeholders for comparison.
 */
public final class SecretRedactor {

    public static final String REDACTED_PLACEHOLDER = "[REDACTED]";

    private static final Pattern PLACEHOLDER_PATTERN = Pattern.compile("\\$\\{([^}:]+)(?::-(.*?))?}");
    private static final Pattern ENCRYPTED_SECRET_PATTERN = Pattern.compile("^\\{[A-Za-z0-9+/=]{16,}}$");

    private static final Set<String> SENSITIVE_KEY_TOKENS = Set.of(
            "password",
            "secret",
            "token",
            "apikey",
            "api_key",
            "privatekey",
            "private_key",
            "passphrase",
            "credential",
            "credentials",
            "secretkey",
            "secret_key",
            "accesskey",
            "access_key",
            "clientsecret",
            "client_secret",
            "authkey",
            "auth_key",
            "signingkey",
            "signing_key",
            "hash",
            "encrypted");

    private SecretRedactor() {}

    /**
     * Returns true if the YAML path or leaf key name indicates a sensitive field.
     */
    public static boolean isSensitivePath(@NonNull String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        String[] segments = lower.split("[.\\[\\]]+");
        for (String seg : segments) {
            if (seg.isEmpty()) {
                continue;
            }
            for (String token : SENSITIVE_KEY_TOKENS) {
                if (seg.equals(token) || seg.endsWith(token)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Returns true if a scalar value appears to be a Jenkins encrypted secret (e.g. {@code {AQAA...}}).
     */
    public static boolean isEncryptedValue(@CheckForNull Object value) {
        if (value == null) {
            return false;
        }
        String text = value.toString().trim();
        return ENCRYPTED_SECRET_PATTERN.matcher(text).matches();
    }

    /**
     * Returns true if a string contains a JCasC placeholder like {@code ${VAR}} or {@code ${VAR:-default}}.
     */
    public static boolean containsPlaceholder(@CheckForNull Object value) {
        if (!(value instanceof String str)) {
            return false;
        }
        return PLACEHOLDER_PATTERN.matcher(str).find();
    }

    /**
     * Resolves non-sensitive {@code ${VAR:-default}} expressions using the provided environment map.
     * If a variable has no env value and no default, keeps the original placeholder token.
     */
    @NonNull
    public static String resolveNonSensitivePlaceholders(@NonNull String input, @NonNull Map<String, String> env) {
        Matcher matcher = PLACEHOLDER_PATTERN.matcher(input);
        StringBuilder sb = new StringBuilder();
        while (matcher.find()) {
            String varName = matcher.group(1).trim();
            String defaultVal = matcher.group(2);
            String resolved = env.get(varName);
            if (resolved == null) {
                resolved = defaultVal;
            }
            if (resolved == null) {
                matcher.appendReplacement(sb, Matcher.quoteReplacement(matcher.group(0)));
            } else {
                matcher.appendReplacement(sb, Matcher.quoteReplacement(resolved));
            }
        }
        matcher.appendTail(sb);
        return sb.toString();
    }
}
