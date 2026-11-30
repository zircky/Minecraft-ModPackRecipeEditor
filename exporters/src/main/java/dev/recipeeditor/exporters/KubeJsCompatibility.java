package dev.recipeeditor.exporters;

import dev.recipeeditor.core.importing.ModpackDefinition;
import dev.recipeeditor.core.importing.ModLoaderType;
import java.util.Set;

public final class KubeJsCompatibility {
    private KubeJsCompatibility() { }

    public static boolean supportsPlatform(final ModpackDefinition modpack) {
        return modpack.minecraftVersion().value().equals("1.20.1") && modpack.loader().type()==ModLoaderType.FORGE;
    }

    static String check(final ExportContext context){
        final String version=context.kubeJsVersion();
        if(!context.stagingKubeJs()&&!context.hasKubeJs())
            return "KubeJS export requires KubeJS. The required mod is not installed in the current modpack.";
        if(!supportsPlatform(context.modpack()))
            return "No verified KubeJS exporter for Minecraft "+context.modpack().minecraftVersion().value()
                +" / "+context.modpack().loader().type()+" (KubeJS "+version+").";
        return Set.of("2001.6.4-build.120","2001.6.5-build.26").contains(version)?"":"Unsupported or missing KubeJS version: "+version+"; checked versions: 2001.6.4-build.120, 2001.6.5-build.26";
    }
}
