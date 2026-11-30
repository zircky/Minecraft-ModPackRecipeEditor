package dev.recipeeditor.core.importing;

import java.util.Optional;
import java.util.regex.Pattern;

/** Minimum supported release. Adapter coverage is decided separately by each subsystem. */
public final class MinecraftCompatibilityPolicy {
    public static final String MINIMUM_RELEASE = "1.16";
    private static final Release MINIMUM = new Release(1, 16, 0);
    private static final Pattern NUMBERED = Pattern.compile(
        "([0-9]{1,9})\\.([0-9]{1,9})(?:\\.([0-9]{1,9}))?(?:-(pre|rc|snapshot-)([0-9]+))?");
    private static final Pattern WEEKLY_SNAPSHOT = Pattern.compile("[0-9]{2}w[0-9]{2}[a-z]");

    public enum Eligibility { ELIGIBLE, BELOW_MINIMUM_VERSION, UNVERSIONED_SNAPSHOT, UNKNOWN_VERSION }
    public enum Channel { RELEASE, PRE_RELEASE, RELEASE_CANDIDATE, SNAPSHOT }
    public record Release(int major,int minor,int patch) implements Comparable<Release> {
        @Override public int compareTo(final Release other) {
            final int majors=Integer.compare(major,other.major);
            if(majors!=0)return majors;
            final int minors=Integer.compare(minor,other.minor);
            return minors!=0?minors:Integer.compare(patch,other.patch);
        }
    }
    public record Version(Release release,Channel channel) {}

    public Optional<Version> parse(final String reported) {
        final var match=NUMBERED.matcher(reported);
        if(!match.matches())return Optional.empty();
        final var release=new Release(Integer.parseInt(match.group(1)),Integer.parseInt(match.group(2)),
            match.group(3)==null?0:Integer.parseInt(match.group(3)));
        final var channel=switch (match.group(4)==null?"":match.group(4)) {
            case "pre" -> Channel.PRE_RELEASE;
            case "rc" -> Channel.RELEASE_CANDIDATE;
            case "snapshot-" -> Channel.SNAPSHOT;
            default -> Channel.RELEASE;
        };
        return Optional.of(new Version(release,channel));
    }

    public Eligibility eligibility(final String reported) {
        return parse(reported).map(value -> value.release().compareTo(MINIMUM)<0
            ? Eligibility.BELOW_MINIMUM_VERSION : Eligibility.ELIGIBLE)
            .orElseGet(() -> WEEKLY_SNAPSHOT.matcher(reported).matches()
                ? Eligibility.UNVERSIONED_SNAPSHOT : Eligibility.UNKNOWN_VERSION);
    }

    public static final class UnsupportedVersion extends IllegalArgumentException {
        public UnsupportedVersion(final String detected) {
            super("Detected version: "+detected+"\nMinecraft Recipe Editor requires Minecraft "+MINIMUM_RELEASE+" or newer.");
        }
    }
}
