package dev.recipeeditor.ui.rendering;

import dev.recipeeditor.companionprotocol.ItemPreviewResponse;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;

/**
 * A bounded record per render identity, independent of the snapshot database.
 */
final class PersistentItemPreviews {
  enum Status {READY, NOT_COLLECTED, STALE, CORRUPTED, FAILED, UNSUPPORTED, TEMPORARILY_UNAVAILABLE}

  record Entry(Status status, byte[] png, String diagnostic, ItemPreviewResponse.LocalizedName localizedName) {
    Entry(final Status status, final byte[] png, final String diagnostic) {
      this(status, png, diagnostic, null);
    }
  }

  private final Path root;

  PersistentItemPreviews(final Path root) {
    this.root = root;
  }

  Entry read(final String scope, final String key, final int size, final String currentContext) {
    final var path = file(scope, key);
    try (final var input = new DataInputStream(Files.newInputStream(path))) {
      final var context = input.readUTF();
      final var failure = input.readUTF();
      final int length = input.readInt();
      if (currentContext != null && !currentContext.equals(context))
        return new Entry(Status.STALE, null, path.toString());
      if (length == 0 && input.read() == -1) return new Entry(failureStatus(failure), null, failure);
      if (length < 33 || length > ItemPreviewResponse.MAX_PNG_BYTES) throw new IOException("Invalid PNG size");
      final var checksum = input.readUTF();
      final var bytes = input.readNBytes(length);
      if (bytes.length != length || !checksum.equals(hash(bytes))) throw new IOException("Preview checksum mismatch");
      validate(bytes, size);
      final int extension = input.read();
      final var name = extension == 1 ? new ItemPreviewResponse.LocalizedName(input.readUTF(), input.readUTF(), input.readUTF()) : null;
      if (extension != -1 && (extension != 1 || input.read() != -1)) throw new IOException("Invalid preview metadata");
      return new Entry(Status.READY, bytes, path.toString(), name);
    } catch (NoSuchFileException absent) {
      return new Entry(Status.NOT_COLLECTED, null, path.toString());
    } catch (IOException | IllegalArgumentException invalid) {
      return new Entry(Status.CORRUPTED, null, path + ": " + invalid.getMessage());
    }
  }

  void write(final String scope, final String key, final String context, final int size, final byte[] png, final String failure) throws IOException {
    write(scope, key, context, size, png, failure, null);
  }

  synchronized void write(final String scope, final String key, final String context, final int size, final byte[] png, final String failure,
                          final ItemPreviewResponse.LocalizedName name) throws IOException {
    if (png.length > 0) validate(png, size);
    final var path = file(scope, key);
    Files.createDirectories(path.getParent());
    final var temp = Files.createTempFile(path.getParent(), "preview-", ".tmp");
    try {
      try (final var output = new DataOutputStream(Files.newOutputStream(temp))) {
        output.writeUTF(context);
        output.writeUTF(failure);
        output.writeInt(png.length);
        if (png.length > 0) {
          output.writeUTF(hash(png));
          output.write(png);
          if (name != null) {
            output.writeByte(1);
            output.writeUTF(name.language());
            output.writeUTF(name.translationKey());
            output.writeUTF(name.displayName());
          }
        }
      }
      try {
        Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
      } catch (AtomicMoveNotSupportedException unavailable) {
        Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING);
      }
    } finally {
      Files.deleteIfExists(temp);
    }
  }

  synchronized void migrate(final String scope, final String key, final int size, final Entry legacy) throws IOException {
    if (read(scope, key, size, null).status() != Status.READY)
      write(scope, key, "legacy", size, legacy.png(), "Migrated compatible native PNG", legacy.localizedName());
  }

  synchronized void writeVerified(final String scope, final String key, final ItemPreviewResponse response) throws IOException {
    final int size = response.request().size();
    final byte[] png = response.png();
    write(scope, key, response.context(), size, png, response.diagnostic(), response.localizedName());
    final var persisted = read(scope, key, size, null);
    if (persisted.status() != Status.READY || !Arrays.equals(png, persisted.png()))
      throw new IOException("CACHE_READ_BACK_FAILED: " + persisted.diagnostic());
  }

  synchronized Entry recordFailure(final String scope, final String key, final String context, final int size,
                                   final String diagnostic) throws IOException {
    final var existing = read(scope, key, size, null);
    if (existing.status() == Status.READY) return existing;
    final var status = failureStatus(diagnostic);
    if (status != Status.TEMPORARILY_UNAVAILABLE) write(scope, key, context, size, new byte[0], diagnostic);
    return new Entry(status, null, diagnostic);
  }

  static Status failureStatus(final String diagnostic) {
    return switch (diagnostic) {
      case "CLIENT_PREVIEW_QUEUE_FULL", "PNG_ENCODER_BUSY", "RESOURCE_PACK_CHANGED", "RESOURCE_RELOAD_IN_PROGRESS",
           "CLIENT_MODULE_PENDING", "RESOURCE_INITIALIZATION_PENDING", "CLIENT_DISCONNECTED",
           "NATIVE_MEMORY_EXHAUSTED", "VERTEX_BUFFER_UNAVAILABLE" -> Status.TEMPORARILY_UNAVAILABLE;
      case "EMPTY_DEFAULT_STACK", "MISSING_BAKED_ITEM_MODEL" -> Status.UNSUPPORTED;
      default -> Status.FAILED;
    };
  }

  void validate(final byte[] png, final int size) throws IOException {
    ItemPreviewResponse.validatePng(png, size);
    final var reader = ImageIO.getImageReadersByFormatName("png").next();
    try (final var stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(png))) {
      reader.setInput(stream, true, true);
      final var decoded = reader.read(0);
      if (decoded == null || decoded.getWidth() != size || decoded.getHeight() != size)
        throw new IOException("Preview PNG cannot be decoded");
      final int[] pixels = decoded.getRGB(0, 0, size, size, null, 0, size);
      for (final int pixel : pixels) if ((pixel >>> 24) != 0) return;
      throw new IOException("Preview PNG contains no visible pixels");
    } finally {
      reader.dispose();
    }
  }

  private Path file(final String scope, final String key) {
    final String id = hash(key.getBytes(StandardCharsets.UTF_8));
    return root.resolve(hash(scope.getBytes(StandardCharsets.UTF_8))).resolve(id.substring(0, 2)).resolve(id + ".bin");
  }

  private String hash(final byte[] bytes) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException(impossible);
    }
  }
}
