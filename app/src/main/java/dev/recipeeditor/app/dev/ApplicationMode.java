package dev.recipeeditor.app.dev;

import java.util.Locale;

public enum ApplicationMode {
    DEV, PRODUCTION;

    public static ApplicationMode parse(final String value) {
        return value==null||value.isBlank()?PRODUCTION:valueOf(value.strip().toUpperCase(Locale.ROOT));
    }
}
