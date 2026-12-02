package dev.recipeeditor.integrations.api;

import dev.recipeeditor.recipeengine.editor.ValidationIssue;

import java.util.List;

public interface IntegrationRecipeValidator<T> {
  List<ValidationIssue> validate(T recipe);
}
