package dev.recipeeditor.recipeengine.editor;

import dev.recipeeditor.recipeengine.RecipeDefinition;
import dev.recipeeditor.recipeengine.RecipeSource;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

public record OriginalRecipeReference(RecipeSource source, String contentHash) {
  public static OriginalRecipeReference from(final RecipeDefinition recipe) {
    return new OriginalRecipeReference(recipe.source(), hash(recipe.rawJson()));
  }

  static String hash(final String raw) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException error) {
      throw new IllegalStateException(error);
    }
  }
}
