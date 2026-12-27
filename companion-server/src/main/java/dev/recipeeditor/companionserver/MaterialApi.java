package dev.recipeeditor.companionserver;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

/** Resolve the registry and identifier independently. Do not initialize optional classes on discovery. */
public record MaterialApi(Iterable<?> registry, Class<?> material, Method id, List<String> probes) {
  public static final String API = "com.gregtechceu.gtceu.api.";

  @FunctionalInterface
  public interface Classes {
    Class<?> find(String name) throws ClassNotFoundException;
  }

  public static MaterialApi discover(Classes classes, Class<?> location) throws ReflectiveOperationException {
    var probes = new ArrayList<String>();
    var material = classes.find(API + "data.chemical.material.Material");
    Method id = null;
    for (String name : List.of("getID", "getResourceLocation")) {
      try {
        var candidate = material.getMethod(name);
        if (Modifier.isStatic(candidate.getModifiers()) || !location.isAssignableFrom(candidate.getReturnType()))
          throw new NoSuchMethodException("expected instance method returning " + location.getName());
        id = candidate;
        probes.add("OK Material." + name);
        break;
      } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
        probes.add("Material." + name + " failed: " + reason(e));
      }
    }
    if (id == null) throw new NoSuchMethodException(String.join(", ", probes));
    for (String field : List.of("registry.GTRegistries.MATERIALS", "GTCEuAPI.materialManager")) {
      try {
        int dot = field.lastIndexOf('.');
        var registryField = classes.find(API + field.substring(0, dot)).getField(field.substring(dot + 1));
        Object value = registryField.get(null);
        if (field.endsWith("materialManager")) {
          var method = registryField.getType().getMethod("getRegisteredMaterials");
          if (!Iterable.class.isAssignableFrom(method.getReturnType()))
            throw new NoSuchMethodException("getRegisteredMaterials must return Iterable");
          value = method.invoke(value);
        }
        if (!(value instanceof Iterable<?> registry)) throw new IllegalStateException("expected non-null Iterable");
        var iterator = registry.iterator();
        if (!iterator.hasNext()) throw new IllegalStateException("empty registry");
        if (!material.isInstance(iterator.next())) throw new IllegalStateException("wrong registry element type");
        probes.add("OK " + field);
        return new MaterialApi(registry, material, id, List.copyOf(probes));
      } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
        probes.add(field + " failed: " + reason(e));
      }
    }
    throw new ReflectiveOperationException(String.join(", ", probes));
  }

  public static String reason(Throwable failure) {
    var cause = failure.getCause() == null ? failure : failure.getCause();
    String text = failure.getClass().getSimpleName() + ": " + cause;
    return text.substring(0, Math.min(768, text.length()));
  }

  public static String status(String version, boolean neo, int count, int failures) {
    String base = version.split("\\+", 2)[0];
    boolean known = neo ? version.equals("8.0.0-SNAPSHOT+d49b430")
        : version.equals("7.5.3") || version.equals("8.0.0-SNAPSHOT+e24b238");
    String status = count == 0 ? "UNSUPPORTED" : failures > 0 ? "PARTIAL" : known
        ? "VERIFIED_VERSION" : "PROBED_COMPATIBLE";
    return "Materials: GTCEu " + version + (status.equals("PROBED_COMPATIBLE")
        ? " not in the verified list; probed compatible" : "") + " [" + status + "], " + count
        + " materials, " + failures + " failures" + (base.endsWith("-SNAPSHOT") ? ", family " + base : "");
  }
}
