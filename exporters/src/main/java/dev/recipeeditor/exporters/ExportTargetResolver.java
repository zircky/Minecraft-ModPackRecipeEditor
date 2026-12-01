package dev.recipeeditor.exporters;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.recipeengine.RecipeOutput;
import dev.recipeeditor.recipeengine.editor.RecipeChange;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;

public final class ExportTargetResolver {
    static final String DEFAULT_DATAPACK="custom_recipes";
    static final String DEFAULT_SCRIPT="kubejs/server_scripts/recipes/custom_recipes.js";
    private static final Pattern RECIPE_DIRECTORY=Pattern.compile("(?:^|/)data/[^/]+/recipes?(?:/.*)?$");
    public enum State { READY, FILE_EXISTS, FORMAT_UNRESOLVED, INVALID_FILENAME, INVALID_DIRECTORY, OUTSIDE_ROOT,
        READ_ONLY, FORMAT_MISMATCH, RECIPE_ID_CONFLICT }

    public record Inspection(State state, Path path, String detail) {}

    static final class InvalidTarget extends IllegalArgumentException {
        private final State state;

        InvalidTarget(final State state, final String message) {
            super(message);
            this.state=state;
        }
        State state() {return state;}
    }

    public String extension(final ExportFormat format, final boolean dataJson) {
        return switch (format) {
            case KUBEJS -> dataJson ? ".json" : ".js";
            case KUBEJS_JSON -> ".json";
            case KUBEJS_JAVASCRIPT -> ".js";
            case DATAPACK -> ".json";
            case CRAFTTWEAKER -> ".zs";
            case AUTO -> "";
        };
    }

    public String defaultPath(final ExportProfile profile, final ResourceLocation id, final ExportFormat format, final boolean dataJson) {
        final String generated="recipe_editor_"+profile.id();
        return switch(format) {
            case KUBEJS -> defaultPath(profile,id,dataJson?ExportFormat.KUBEJS_JSON:ExportFormat.KUBEJS_JAVASCRIPT,dataJson);
            case KUBEJS_JSON -> "kubejs/"+new RecipeDataPathResolver().resolve(profile.minecraftVersion(),id);
            case KUBEJS_JAVASCRIPT -> DEFAULT_SCRIPT;
            case DATAPACK -> DEFAULT_DATAPACK+"/"+new RecipeDataPathResolver().resolve(profile.minecraftVersion(),id);
            case CRAFTTWEAKER -> "scripts/"+generated+"_generated.zs";
            case AUTO -> throw new InvalidTarget(State.FORMAT_MISMATCH,"Select a compatible export format");
        };
    }

    public String resolve(final ExportProfile profile, final RecipeChange change, final ExportFormat format, final boolean dataJson) {
        return resolve(profile,change,format,dataJson,true);
    }

    String resolve(final ExportProfile profile, final RecipeChange change, final ExportFormat format,
            final boolean dataJson, final boolean useOverrides) {
        final boolean kubeData=format==ExportFormat.KUBEJS_JSON||format==ExportFormat.KUBEJS&&dataJson;
        final String fallback=kubeData?new RecipeDataPathResolver().kubeJsPath(profile.minecraftVersion(),change):
            defaultPath(profile,change.id(),format,dataJson);
        final String extension=extension(format,dataJson);
        final var defaults=profile.targets().target(format,dataJson);
        final var override=useOverrides?profile.targets().overrides().get(change.id()):null;
        final var target=override==null?defaults:override.target().over(defaults);
        String folder=target.folder().isEmpty()?fallback.substring(0,fallback.lastIndexOf('/')):folder(target.folder());
        if(extension.equals(".json")&&!target.folder().isEmpty()&&!RECIPE_DIRECTORY.matcher(folder).find()) {
            final String suffix=new RecipeDataPathResolver().resolve(profile.minecraftVersion(),change.id());
            folder=(folder.isEmpty()?"":folder+"/")+suffix.substring(0,suffix.lastIndexOf('/'));
        }
        final String file=target.fileName().isEmpty()?fallback.substring(fallback.lastIndexOf('/')+1):
            fileName(expand(target.fileName(),change),extension);
        final String path=folder.isEmpty()?file:folder+"/"+file;
        if(extension.equals(".json"))verifyIdentity(profile.minecraftVersion(),change.id(),path);
        if(kubeData&&!path.equals(fallback))
            throw new InvalidTarget(State.INVALID_DIRECTORY,"KubeJS reads recipe data from kubejs/data; choose the export root to relocate that tree");
        ExportPaths.managed(profile.id(),path);
        return path;
    }

    public Inspection inspect(final ExportProfile profile, final RecipeChange change, final ExportFormat format, final boolean dataJson) {
        return inspect(profile,change,format,dataJson,true);
    }

    Inspection inspect(final ExportProfile profile, final RecipeChange change, final ExportFormat format,
            final boolean dataJson,final boolean useOverrides) {
        Path path=null;
        try {
            final String relative=resolve(profile,change,format,dataJson,useOverrides);
            path=profile.targetDirectory().resolve(relative).normalize();
            final var root=ExportPaths.root(profile.targetDirectory());
            path=ExportPaths.inside(root,relative);
            if(Files.exists(path,LinkOption.NOFOLLOW_LINKS)) {
                if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS))
                    return new Inspection(State.INVALID_DIRECTORY,path,"Target is not a regular file");
                if(!Files.isWritable(path)||!Files.isWritable(path.getParent()))
                    return new Inspection(State.READ_ONLY,path,"Existing target or its parent is read-only");
                return new Inspection(State.FILE_EXISTS,path,"Existing file · "+profile.overwritePolicy()
                    +" · ownership checked in the export plan");
            }
            final Path parent=existingParent(path);
            if(!Files.isWritable(parent))return new Inspection(State.READ_ONLY,path,"Directory is read-only: "+parent);
            return new Inspection(State.READY,path,Files.isDirectory(path.getParent())?"New file":"Parent folders will be created during export");
        } catch(InvalidTarget invalid) {
            return new Inspection(invalid.state,path,invalid.getMessage());
        } catch(IOException | IllegalArgumentException invalid) {
            final String message=invalid.getMessage();
            final State state=message!=null&&(message.contains("link")||message.contains("redirection")||message.contains("escapes"))
                ?State.OUTSIDE_ROOT:message!=null&&message.contains("not writable")?State.READ_ONLY:State.INVALID_DIRECTORY;
            return new Inspection(state,path,message);
        }
    }

    public List<String> suggestions(final ExportProfile profile,final ExportFormat format,final boolean json,final Path gameDirectory) {
        final var suggestions=new LinkedHashSet<String>();
        final var root=profile.targetDirectory().normalize();
        if(format==ExportFormat.DATAPACK) {
            if(!root.equals(gameDirectory.normalize()))suggestions.add(DEFAULT_DATAPACK);
            try {
                final var safeRoot=ExportPaths.root(root);
                for(final var world:children(safeRoot,"saves",32)) {
                    final String packs=world+"/datapacks";
                    if(Files.isRegularFile(ExportPaths.inside(safeRoot,world+"/level.dat"),LinkOption.NOFOLLOW_LINKS))
                        suggestions.add(packs);
                }
            } catch(IOException | IllegalArgumentException unavailable) {
                // Editable suggestions remain available even if the root is temporarily inaccessible.
            }
        } else if(format==ExportFormat.KUBEJS&&json) {
            if(!profile.targets().namespace().isEmpty()) {
                final var path=new RecipeDataPathResolver().resolve(profile.minecraftVersion(),
                    new ResourceLocation(profile.targets().namespace(),"recipe"));
                suggestions.add("kubejs/"+path.substring(0,path.lastIndexOf('/')));
            }
        } else if(format==ExportFormat.CRAFTTWEAKER) {
            suggestions.add("scripts");
        } else {
            final String scripts="kubejs/server_scripts";
            suggestions.add(scripts);
            for(final String name:List.of("generated","recipes","gregtech","vanilla","modded"))suggestions.add(scripts+"/"+name);
            try {
                final var safeRoot=ExportPaths.root(root);
                final var first=children(safeRoot,scripts,24);
                suggestions.addAll(first);
                for(final var folder:first) {
                    if(suggestions.size()>=96)break;
                    suggestions.addAll(children(safeRoot,folder,8));
                }
            } catch(IOException | IllegalArgumentException unavailable) {
                // Default folders do not depend on the current filesystem contents.
            }
        }
        return List.copyOf(suggestions.stream().limit(128).toList());
    }

    private List<String> children(final Path root,final String relative,final int limit)throws IOException {
        final Path folder=ExportPaths.inside(root,relative);
        if(!Files.isDirectory(folder,LinkOption.NOFOLLOW_LINKS))return List.of();
        final var children=new ArrayList<String>();
        try(final var paths=Files.newDirectoryStream(folder)){
            int visited=0;
            for(final var path:paths) {
                if(++visited>limit*4||children.size()==limit)break;
                if(!Files.isDirectory(path,LinkOption.NOFOLLOW_LINKS))continue;
                final String child=relative+"/"+path.getFileName();
                try{ExportPaths.inside(root,child);children.add(child);}
                catch(IOException | IllegalArgumentException rejected) { /* Exclude redirected or invalid directories. */ }
            }
        }
        return children.stream().sorted().toList();
    }

    Path existingParent(final Path path) {
        Path parent=path.getParent();
        while(parent!=null&&!Files.exists(parent,LinkOption.NOFOLLOW_LINKS))parent=parent.getParent();
        return parent;
    }

    private String folder(final String value) {
        if(value.equals("."))return "";
        try{return ExportPaths.relative(value.replace('\\','/'));}
        catch(IllegalArgumentException invalid) {
            final boolean traversal=value.startsWith("/")||value.startsWith("\\")||value.matches("^[A-Za-z]:.*")
                ||Arrays.asList(value.replace('\\','/').split("/")).contains("..");
            throw new InvalidTarget(traversal?State.OUTSIDE_ROOT:State.INVALID_DIRECTORY,invalid.getMessage());
        }
    }

    private String fileName(final String value, final String extension) {
        final String lower=value.toLowerCase(Locale.ROOT);
        if(!lower.endsWith(extension)&&List.of(".js",".json",".zs").stream().anyMatch(lower::endsWith))
            throw new InvalidTarget(State.FORMAT_MISMATCH,"Use the "+extension+" extension for this format");
        final String base=lower.endsWith(extension)?value.substring(0,value.length()-extension.length()):value;
        try {
            if(base.contains("/")||base.contains("\\")||base.isBlank())throw new IllegalArgumentException();
            ExportPaths.relative(base);
            return ExportPaths.relative(base+extension);
        } catch(IllegalArgumentException invalid) {
            throw new InvalidTarget(State.INVALID_FILENAME,"Invalid Windows file name: "+value);
        }
    }

    private String expand(final String template, final RecipeChange change) {
        if(template.indexOf('{')<0&&template.indexOf('}')<0)return template;
        final var definition=change.replacement().stream().findFirst().orElse(null);
        final var sourceIds=change.originals().isEmpty()
            ? definition==null?List.<String>of():definition.source().sourceModIds()
            : change.originals().stream().flatMap(reference->reference.source().sourceModIds().stream()).distinct().toList();
        final var variables=Map.of("namespace",change.id().namespace(),"mod_id",sourceIds.size()==1?sourceIds.getFirst():"",
            "recipe_path",change.id().path().replace('/','_'),
            "recipe_type",definition==null?"":safePart(definition.type().displayId()),
            "result_id",definition==null?"":definition.outputs().stream().filter(RecipeOutput.Fixed.class::isInstance)
                .map(RecipeOutput.Fixed.class::cast).findFirst().map(output->safePart(output.id().toString())).orElse(""));
        final var tokens=Pattern.compile("\\{([^{}]+)}").matcher(template);
        final String expanded=tokens.replaceAll(match->{
            final String key=match.group(1);
            if(!variables.containsKey(key)||variables.get(key).isEmpty())
                throw new InvalidTarget(State.INVALID_FILENAME,"Unavailable filename template variable: {"+key+"}");
            return java.util.regex.Matcher.quoteReplacement(variables.get(key));
        });
        if(expanded.indexOf('{')>=0||expanded.indexOf('}')>=0)
            throw new InvalidTarget(State.INVALID_FILENAME,"Invalid filename template: "+template);
        return expanded;
    }

    private String safePart(final String value) {
        return value.replace(':','_').replace('/','_');
    }

    private void verifyIdentity(final String minecraftVersion, final ResourceLocation id, final String path) {
        final String identity=new RecipeDataPathResolver().resolve(minecraftVersion,id);
        if(path.equals(identity)||path.endsWith("/"+identity))return;
        final var matcher=Pattern.compile("(?:^|/)data/([a-z0-9_.-]+)/recipes?/([a-z0-9/._-]+)\\.json$").matcher(path);
        final String proposed=matcher.find()?matcher.group(1)+":"+matcher.group(2):"unrecognized recipe path";
        throw new InvalidTarget(State.RECIPE_ID_CONFLICT,"Original recipe ID "+id+" would become "+proposed
            +". Keep "+identity+" to replace the original; changing its ID requires an explicit recipe change.");
    }
}
