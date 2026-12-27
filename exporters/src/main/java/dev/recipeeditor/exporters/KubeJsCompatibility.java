package dev.recipeeditor.exporters;

import dev.recipeeditor.core.importing.ModLoaderType;
import dev.recipeeditor.core.importing.ModpackDefinition;

import java.util.Set;

public final class KubeJsCompatibility {
  public enum Status {INSTALLED, NOT_INSTALLED, VERSION_UNSUPPORTED, INTEGRATION_UNAVAILABLE, COMPATIBILITY_NOT_VERIFIED}

  public record Assessment(Status status, String reason) {
  }

  private KubeJsCompatibility() {
  }

  public static boolean supportsPlatform(final ModpackDefinition modpack) {
    return modpack.minecraftVersion().value().equals("1.20.1") && modpack.loader().type() == ModLoaderType.FORGE
        || modpack.minecraftVersion().value().equals("1.21.1") && modpack.loader().type() == ModLoaderType.NEOFORGE;
  }

  static String check(final ExportContext context) {
    return assess(context).reason();
  }

  static Assessment assess(final ExportContext context) {
    final String version = context.kubeJsVersion();
    if (!context.hasKubeJs() && (!context.stagingKubeJs() || !supportsPlatform(context.modpack())))
      return new Assessment(Status.NOT_INSTALLED, "KubeJS export requires KubeJS. The required mod is not installed in the current modpack.");
    if (!supportsPlatform(context.modpack()))
      return new Assessment(Status.INTEGRATION_UNAVAILABLE, "No verified KubeJS exporter for Minecraft "
          + context.modpack().minecraftVersion().value() + " / " + context.modpack().loader().type() + " (KubeJS " + version + ").");
    return versionAssessment(context.modpack().minecraftVersion().value(), version);
  }

  public static String versionWarning(String minecraft, String version) {
    var assessment = versionAssessment(minecraft, version);
    if (assessment.status() == Status.INSTALLED) return "";
    return assessment.reason() + ". Native JavaScript unavailable. "
        + (assessment.status() == Status.COMPATIBILITY_NOT_VERIFIED ? "Try KubeJS JSON or " : "Try ")
        + "Datapack JSON where supported.";
  }

  private static Assessment versionAssessment(String minecraft, String version) {
    final boolean modern = minecraft.equals("1.21.1");
    final var versions = modern ? Set.of("2101.7.2-build.381") : Set.of("2001.6.4-build.120", "2001.6.5-build.26");
    if (versions.contains(version)) return new Assessment(Status.INSTALLED, "");
    if (version.equals("UNKNOWN") || version.startsWith(modern ? "2101." : "2001."))
      return new Assessment(Status.COMPATIBILITY_NOT_VERIFIED, "KubeJS compatibility not verified for " + version + "; checked builds: " + versions);
    return new Assessment(Status.VERSION_UNSUPPORTED, "Unsupported KubeJS version: " + version + "; checked builds: " + versions);
  }
}
