package dev.recipeeditor.companionprotocol;

import java.io.*;
import java.util.Properties;

/** Build-generated Companion identity, independent of the desktop and protocol versions. */
public final class CompanionIdentity {
    private CompanionIdentity() { }

    public static String version() {
        final String version=properties().getProperty("version");
        if (version == null || version.isBlank()) throw new IllegalStateException("Invalid Companion build identity");
        return version;
    }

    public static String gitRevision() {
        final String revision=properties().getProperty("gitRevision","");
        return revision.matches("[0-9a-f]{40}")?revision:"UNKNOWN";
    }

    private static Properties properties() {
        final var values = new Properties();
        try (final var input = CompanionIdentity.class.getResourceAsStream("companion.properties")) {
            if (input == null) throw new IllegalStateException("Missing Companion build identity");
            values.load(input);
            return values;
        } catch (IOException error) { throw new IllegalStateException("Cannot read Companion build identity", error); }
    }
}
