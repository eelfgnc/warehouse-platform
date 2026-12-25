package com.wfp.activity.notification;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * The English templates of {@code notification-messages.properties}: {@code <TYPE>.title} and
 * {@code <TYPE>.body[.<variant>]} with {@code {name}} placeholders. A value is inserted as it is: braces or quotes in
 * it have no meaning. A text longer than its column is cut with an ellipsis (UC-ACTIVITY-004 E2).
 */
@Component
class NotificationTexts {

    static final int MAX_TITLE = 200;
    static final int MAX_BODY = 1000;
    private static final String ELLIPSIS = "\u2026";
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([A-Za-z]+)}");

    private final Properties templates = load();

    String title(NotificationDraft draft) {
        return render(draft.type() + ".title", draft.values(), MAX_TITLE);
    }

    String body(NotificationDraft draft) {
        String variant = draft.bodyVariant() == null ? "" : "." + draft.bodyVariant();
        return render(draft.type() + ".body" + variant, draft.values(), MAX_BODY);
    }

    /** A fixed word used inside a text, for example the label of an enum value. */
    String label(String key) {
        return template(key);
    }

    private String render(String key, Map<String, String> values, int maxLength) {
        String text = PLACEHOLDER.matcher(template(key)).replaceAll(match -> {
            String value = values.get(match.group(1));
            if (value == null) {
                throw new IllegalStateException("No value for {" + match.group(1) + "} of " + key);
            }
            return Matcher.quoteReplacement(value);
        });
        return truncate(text, maxLength);
    }

    private String template(String key) {
        String template = templates.getProperty(key);
        if (template == null) {
            throw new IllegalStateException("No text " + key);
        }
        return template;
    }

    /** Column sizes count characters as PostgreSQL does: code points, not UTF-16 units. */
    private static String truncate(String text, int maxLength) {
        if (text.codePointCount(0, text.length()) <= maxLength) {
            return text;
        }
        return text.substring(0, text.offsetByCodePoints(0, maxLength - 1)) + ELLIPSIS;
    }

    private static Properties load() {
        var properties = new Properties();
        try (var reader = new InputStreamReader(
                new ClassPathResource("notification-messages.properties").getInputStream(), StandardCharsets.UTF_8)) {
            properties.load(reader);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return properties;
    }
}
