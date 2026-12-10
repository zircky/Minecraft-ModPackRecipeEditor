package dev.recipeeditor.recipeengine.editor;

import dev.recipeeditor.core.ResourceLocation;
import dev.recipeeditor.core.importing.ModpackDefinition;
import dev.recipeeditor.recipeengine.RecipeSource;
import dev.recipeeditor.registry.SourceType;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/** Binds validation to the exact draft and the imported instance. */
public final class DynamicRecipeSource {
  public static final String ADAPTER = "dynamic-codec-v1";
  private static final String DRAFT = "Dynamic recipe draft | ";
  private static final String VALIDATED = "Dynamic recipe validated | ";

  public String scope(final ModpackDefinition pack) {
    final var mods = pack.mods().stream().map(mod -> mod.metadata().id() + "=" + mod.metadata().version())
        .sorted().toList();
    return digest(pack.gameDirectory().toAbsolutePath().normalize() + "\n" + pack.minecraftVersion().value()
        + "\n" + pack.loader().type() + "\n" + pack.loader().version() + "\n" + String.join("\n", mods));
  }

  public RecipeSource draft(final ModpackDefinition pack, final ResourceLocation id) {
    return new RecipeSource(SourceType.LOCAL_RESOURCE, List.of(), pack.gameDirectory().toAbsolutePath().normalize(),
        "changes/" + id, DRAFT + scope(pack));
  }

  public RecipeSource validated(final RecipeSource draft, final ResourceLocation id, final String json) {
    if (!draft.discoveryMethod().startsWith(DRAFT)) throw new IllegalArgumentException("Expected a dynamic draft");
    return new RecipeSource(draft.type(), draft.modIds(), draft.archivePath(), draft.internalPath(),
        VALIDATED + draft.discoveryMethod().substring(DRAFT.length()) + " | " + digest(id + "\n" + json));
  }

  public boolean verified(final RecipeSource source, final ModpackDefinition pack, final ResourceLocation id, final String json) {
    return source.type() == SourceType.LOCAL_RESOURCE && source.discoveryMethod().startsWith(VALIDATED)
        && source.discoveryMethod().equals(VALIDATED + scope(pack) + " | " + digest(id + "\n" + json));
  }

  public boolean isBase(final RecipeSource source, final String serializer) {
    if (!new RuntimeRecipeBase().matches(source)) return false;
    final var identity = source.discoveryMethod().split(" \\| ", -1);
    return identity.length == 4 && identity[1].equals(ADAPTER) && identity[3].equals(serializer);
  }

  public boolean hasValidation(final RecipeSource source, final ResourceLocation id, final String json) {
    return source.discoveryMethod().startsWith(VALIDATED)
        && source.discoveryMethod().endsWith(" | " + digest(id + "\n" + json));
  }

  public RecipeSource unvalidated(final RecipeSource source, final ResourceLocation id) {
    if (!isDraft(source)) throw new IllegalArgumentException("Expected a dynamic draft");
    return pendingCopy(source, id);
  }

  RecipeSource pendingCopy(final RecipeSource source, final ResourceLocation target) {
    final String method = source.discoveryMethod();
    final String scope = isPending(source) ? method.substring(DRAFT.length())
        : method.substring(VALIDATED.length(), method.lastIndexOf(" | "));
    return new RecipeSource(source.type(), source.modIds(), source.archivePath(), "changes/" + target, DRAFT + scope);
  }

  public boolean isPending(final RecipeSource source) {
    return source.type() == SourceType.LOCAL_RESOURCE && source.discoveryMethod().startsWith(DRAFT);
  }

  public boolean isPending(final RecipeSource source, final ModpackDefinition pack) {
    return isPending(source) && source.discoveryMethod().equals(DRAFT + scope(pack));
  }

  public boolean isDraft(final RecipeSource source) {
    return source.discoveryMethod().startsWith(DRAFT) || source.discoveryMethod().startsWith(VALIDATED);
  }

  private String digest(final String text) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException failure) {
      throw new IllegalStateException(failure);
    }
  }
}
