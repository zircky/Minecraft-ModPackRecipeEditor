package dev.recipeeditor.app.dev;

import java.util.regex.Pattern;

final class LogRedaction {
    private static final Pattern SECRET=Pattern.compile(
            "(?i)([\"']?(?:password|passwd|token|access[-_ ]?token|refresh[-_ ]?token|auth(?:entication)?[-_ ]?(?:token|secret)|session[-_ ]?(?:token|secret|credentials)|secret|credentials|api[-_ ]?key|authorization)[\"']?\\s*[:=]\\s*)(?:\"(?:\\\\.|[^\"\\\\])*\"|'[^']*'|(?:bearer|basic)\\s+[^\\s,;}\\]]+|[^\\s,;}\\]]+)");
    private static final Pattern BEARER=Pattern.compile("(?i)(\\b(?:bearer|basic)\\s+)[A-Za-z0-9._~+/=-]{8,}");
    private LogRedaction() {}

    static String redact(final String value) {
        return BEARER.matcher(SECRET.matcher(value).replaceAll("$1[REDACTED]")).replaceAll("$1[REDACTED]");
    }
}
