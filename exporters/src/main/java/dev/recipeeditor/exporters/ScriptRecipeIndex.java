package dev.recipeeditor.exporters;

import dev.recipeeditor.core.ResourceLocation;
import org.mozilla.javascript.CompilerEnvirons;
import org.mozilla.javascript.Context;
import org.mozilla.javascript.Parser;
import org.mozilla.javascript.ast.*;

import java.util.*;

/**
 * A parse-only index over offsets in the original UTF-16 source.
 */
final class ScriptRecipeIndex {
  record Span(int start, int end) {
  }

  record Operation(ResourceLocation id, String method, Span span, Callback callback) {
    boolean removal() {
      return method.equals("remove");
    }
  }

  record Callback(String parameter, int end, boolean legacy) {
  }

  private static final Set<String> BUILDERS = Set.of("shaped", "shapeless", "smelting", "blasting", "smoking",
      "campfireCooking", "stonecutting", "smithing", "custom");
  final List<Operation> operations = new ArrayList<>();
  final List<Operation> replacements = new ArrayList<>();
  final List<Callback> callbacks = new ArrayList<>();
  final List<String> problems = new ArrayList<>();
  private final List<Span> comments = new ArrayList<>();
  private final Set<String> knownGregTechTypes;

  ScriptRecipeIndex(final String text) {
    this(text, Set.of());
  }

  ScriptRecipeIndex(final String text, final Set<String> knownGregTechTypes) {
    this.knownGregTechTypes = Set.copyOf(knownGregTechTypes);
    final var options = new CompilerEnvirons();
    options.setLanguageVersion(Context.VERSION_ES6);
    options.setRecordingComments(true);
    final var tree = new Parser(options).parse(text, "server script", 1);
    if (tree.getComments() != null) tree.getComments().forEach(node -> comments.add(span(node)));
    final var recognized = Collections.newSetFromMap(new IdentityHashMap<FunctionCall, Boolean>());
    for (final var node : tree)
      if (node instanceof ExpressionStatement statement && statement.getExpression() instanceof FunctionCall call
          && isEvent(call)) {
        recognized.add(call);
        addCallback(call);
      }
    tree.visit(node -> {
      if (node instanceof FunctionCall call && isEvent(call) && !recognized.contains(call))
        problems.add("Nested recipe event at line " + call.getLineno());
      if (node instanceof ElementGet element && named(element.getTarget(), "ServerEvents"))
        problems.add("Computed server event at line " + element.getLineno());
      if (node instanceof PropertyGet property && named(property.getTarget(), "ServerEvents")
          && property.getProperty().getIdentifier().equals("recipes")
          && !(property.getParent() instanceof FunctionCall direct && direct.getTarget() == property))
        problems.add("Aliased recipe event at line " + property.getLineno());
      return true;
    });
  }

  private void addCallback(final FunctionCall call) {
    final boolean legacy = call.getTarget() instanceof Name;
    final var args = call.getArguments();
    final int callbackIndex = legacy ? 1 : 0;
    if (args.size() != callbackIndex + 1 || !(args.get(callbackIndex) instanceof FunctionNode function)
        || function.getParams().size() != 1 || !(function.getParams().getFirst() instanceof Name parameter)
        || !(function.getBody() instanceof Block block)) {
      problems.add("Recipe event without a statically editable callback at line " + call.getLineno());
      return;
    }
    final var callback = new Callback(parameter.getIdentifier(), span(block).end() - 1, legacy);
    callbacks.add(callback);
    for (final var statement : block) {
      if (statement instanceof ExpressionStatement expression && expression.getExpression() instanceof FunctionCall invocation
          && "replaceInput".equals(member(invocation.getTarget())) && named(receiver(invocation.getTarget()), callback.parameter())) {
        final var replacement = filteredOperation(invocation, 3, "replaceInput", span(expression), callback);
        if (replacement != null) replacements.add(replacement);
      }
      final var operation = statement instanceof ExpressionStatement expression && expression.getExpression() instanceof FunctionCall invocation
          ? operation(invocation, span(expression), callback) : null;
      if (operation != null) operations.add(operation);
      else if (!(statement instanceof Comment))
        problems.add("Unrecognized or dynamic recipe operation at line " + ((AstNode) statement).getLineno());
    }
  }

  private Operation operation(final FunctionCall call, final Span range, final Callback callback) {
    final String name = member(call.getTarget());
    if ("remove".equals(name) && named(receiver(call.getTarget()), callback.parameter())) {
      return filteredOperation(call, 1, name, range, callback);
    }
    for (FunctionCall current = call; member(current.getTarget()) != null; ) {
      final String method = member(current.getTarget());
      final var receiver = receiver(current.getTarget());
      if (named(receiver, callback.parameter()) && BUILDERS.contains(method))
        return "id".equals(name) && call.getArguments().size() == 1 ? parsed(call.getArguments().getFirst(), method, range, callback) : null;
      final String namespace = member(receiver);
      final var recipes = receiver(receiver);
      if (namespace != null && "recipes".equals(member(recipes))
          && named(receiver(recipes), callback.parameter()) && current.getArguments().size() == 1
          && current.getArguments().getFirst() instanceof StringLiteral literal) {
        final String type = namespace + ":" + method;
        if (!namespace.equals("gtceu") && !knownGregTechTypes.contains(type)) return null;
        final var builder = ResourceLocation.parse(literal.getValue());
        final String recipeNamespace = builder.namespace().equals("minecraft") ? namespace : builder.namespace();
        return new Operation(new ResourceLocation(recipeNamespace, method + "/" + builder.path()), type, range, callback);
      }
      if (!(receiver instanceof FunctionCall previous)) break;
      current = previous;
    }
    return null;
  }

  private Operation filteredOperation(final FunctionCall call, final int arguments, final String method,
                                      final Span range, final Callback callback) {
    if (call.getArguments().size() != arguments || !(call.getArguments().getFirst() instanceof ObjectLiteral object)
        || object.getElements().size() != 1) return null;
    final var property = object.getElements().getFirst();
    if (!named(property.getLeft(), "id") && !(property.getLeft() instanceof StringLiteral key && key.getValue().equals("id")))
      return null;
    return parsed(property.getRight(), method, range, callback);
  }

  private String member(final AstNode node) {
    if (node instanceof PropertyGet property) return property.getProperty().getIdentifier();
    return node instanceof ElementGet element && element.getElement() instanceof StringLiteral literal ? literal.getValue() : null;
  }

  private AstNode receiver(final AstNode node) {
    if (node instanceof PropertyGet property) return property.getTarget();
    return node instanceof ElementGet element ? element.getTarget() : null;
  }

  static Span span(final AstNode node) {
    return new Span(node.getAbsolutePosition(), node.getAbsolutePosition() + node.getLength());
  }

  boolean containsComment(final Span range) {
    return comments.stream().anyMatch(c -> c.start() >= range.start() && c.start() < range.end());
  }

  private boolean named(final AstNode node, final String name) {
    return node instanceof Name id && id.getIdentifier().equals(name);
  }

  private boolean isEvent(final FunctionCall call) {
    return call.getTarget() instanceof PropertyGet property && named(property.getTarget(), "ServerEvents")
        && property.getProperty().getIdentifier().equals("recipes")
        || named(call.getTarget(), "onEvent") && !call.getArguments().isEmpty()
        && call.getArguments().getFirst() instanceof StringLiteral literal && literal.getValue().equals("recipes");
  }

  private Operation parsed(final AstNode node, final String method, final Span range, final Callback callback) {
    return node instanceof StringLiteral literal ? new Operation(ResourceLocation.parse(literal.getValue()), method, range, callback) : null;
  }
}
