package dev.recipeeditor.neoforge;

import com.mojang.blaze3d.pipeline.*;
import com.mojang.blaze3d.platform.*;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexSorting;
import dev.recipeeditor.companionprotocol.*;
import dev.recipeeditor.companionserver.ItemPreviewProvider;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.world.item.BlockItem;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.util.RandomSource;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.neoforged.neoforge.client.RenderTypeHelper;
import net.neoforged.neoforge.client.model.data.ModelData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;

import org.joml.Matrix4f;
import org.lwjgl.opengl.*;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

/**
 * GUI ItemRenderer capture on the render thread; PNG compression runs on one bounded worker.
 */
@EventBusSubscriber(modid = "mre_companion", bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class ClientInventoryCapture implements ItemPreviewProvider, AutoCloseable {
  private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();
  private static final AtomicLong reload = new AtomicLong();

  private record Job(ItemPreviewRequest request, BooleanSupplier cancelled,
                     CompletableFuture<ItemPreviewResponse> result) {
  }

  private record Capture(NativeImage pixels, ItemPreviewResponse.LocalizedName name, String diagnostic, boolean customRenderer) {
  }

  private final ArrayBlockingQueue<Job> queue = new ArrayBlockingQueue<>(16);
  private final ThreadPoolExecutor encoder = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(8), job -> {
    final var thread = new Thread(job, "mre-icon-png");
    thread.setDaemon(true);
    return thread;
  }, new ThreadPoolExecutor.AbortPolicy());
  private final String session = UUID.randomUUID().toString();
  private volatile boolean closed;
  private volatile String rendererState = "RESOURCE_INITIALIZATION_PENDING";
  private volatile String language = "";

  @SubscribeEvent
  public static void setup(final FMLClientSetupEvent event) {
    event.enqueueWork(() -> {
      try {
        final var capture = new ClientInventoryCapture();
        NeoForge.EVENT_BUS.addListener(capture::tick);
        NeoForge.EVENT_BUS.addListener(capture::loggedIn);
        NeoForge.EVENT_BUS.addListener(capture::loggedOut);
        Runtime.getRuntime().addShutdownHook(new Thread(capture::close, "mre-icon-shutdown"));
        final var presentation = new ClientLocalization();
        NeoForge.EVENT_BUS.addListener(presentation::tick);
        ClientRuntimeBridge.install(capture, presentation::capture);
        if (net.neoforged.fml.ModList.get().isLoaded("emi")) EmiRecipeViews.install();
        ClientRuntimeBridge.installViewers();
      } catch (RuntimeException | LinkageError failure) {
        com.mojang.logging.LogUtils.getLogger().error("Inventory renderer initialization failed", failure);
      }
    });
  }

  @SubscribeEvent
  public static void reload(final RegisterClientReloadListenersEvent event) {
    event.registerReloadListener((ResourceManagerReloadListener) manager -> reload.incrementAndGet());
  }

  @Override
  public boolean available() {
    return rendererState().equals("READY");
  }

  @Override
  public boolean localizedNames() {
    return true;
  }

  @Override
  public boolean componentVariants() {
    return true;
  }

  @Override
  public String clientLanguage() {
    return language;
  }

  @Override
  public String rendererState() {
    return closed ? "CLOSED" : rendererState;
  }

  @Override
  public String context() {
    return session + ":" + reload.get();
  }

  @Override
  public CompletableFuture<List<ItemPreviewResponse>> capture(final List<ItemPreviewRequest> items, final BooleanSupplier cancelled) {
    if (items.isEmpty() || items.size() > 4)
      return CompletableFuture.failedFuture(new IllegalArgumentException("Batch limit: 1..4"));
    final var rows = new ArrayList<CompletableFuture<ItemPreviewResponse>>();
    for (final var item : items) {
      final var future = new CompletableFuture<ItemPreviewResponse>();
      rows.add(future);
      if (!queue.offer(new Job(item, cancelled, future)))
        future.complete(ItemPreviewResponse.error(item, context(), "CLIENT_PREVIEW_QUEUE_FULL"));
    }
    final var result = CompletableFuture.allOf(rows.toArray(CompletableFuture[]::new)).thenApply(ignored -> rows.stream().map(CompletableFuture::join).toList());
    result.whenComplete((value, error) -> {
      if (result.isCancelled()) rows.forEach(row -> row.cancel(false));
    });
    return result;
  }

  private void loggedIn(final net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingIn event) {
    reload.incrementAndGet();
  }

  private void loggedOut(final net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut event) {
    reload.incrementAndGet();
  }

  private void tick(final RenderFrameEvent.Post event) {
    if (closed || rendererState.equals("NATIVE_MEMORY_EXHAUSTED")
        || rendererState.equals("VERTEX_BUFFER_UNAVAILABLE")) return;
    final var mc = Minecraft.getInstance();
    if (mc.getOverlay() != null) {
      rendererState = rendererState.equals("RESOURCE_INITIALIZATION_PENDING")
          ? rendererState : "RESOURCE_RELOAD_IN_PROGRESS";
      return;
    }
    if (mc.getItemRenderer() == null || mc.getModelManager() == null || mc.getModelManager().getMissingModel() == null) {
      rendererState = "RESOURCE_INITIALIZATION_PENDING";
      return;
    }
    language = mc.getLanguageManager().getSelected();
    rendererState = "READY";
    Job next;
    while ((next = queue.poll()) != null && cancelled(next)) next.result().cancel(false);
    final var job = next;
    if (job == null) return;
    final String capturedContext = context();
    NativeImage image = null;
    try {
      final var captured = render(job.request());
      image = captured.pixels();
      final var pixels = image;
      image = null;
      try {
        encoder.execute(() -> encode(job, capturedContext, captured));
      } catch (RejectedExecutionException busy) {
        pixels.close();
        fail(job, capturedContext, "PNG_ENCODER_BUSY", null);
      }
    } catch (CaptureFailure failure) {
      fail(job, capturedContext, failure.getMessage(), failure.getCause());
    } catch (OutOfMemoryError failure) {
      disableCapture("NATIVE_MEMORY_EXHAUSTED", failure);
      fail(job, capturedContext, rendererState, failure);
    } catch (Exception | LinkageError failure) {
      fail(job, capturedContext, "ITEM_RENDER_FAILED", failure);
    } finally {
      if (image != null) image.close();
    }
  }

  private boolean cancelled(final Job job) {
    return closed || job.result().isDone() || job.cancelled().getAsBoolean();
  }

  private void encode(final Job job, final String capturedContext, final Capture capture) {
    try (final var pixels = capture.pixels()) {
      if (cancelled(job)) {
        job.result().cancel(false);
        return;
      }
      if (!visible(pixels)) {
        fail(job, capturedContext, capture.customRenderer() ? "CUSTOM_ITEM_RENDERER_EMPTY" : "EMPTY_ITEM_RENDER", null);
        return;
      }
      unpremultiply(pixels);
      final byte[] png = pixels.asByteArray();
      if (cancelled(job)) {
        job.result().cancel(false);
        return;
      }
      if (!context().equals(capturedContext)) {
        fail(job, capturedContext, "RESOURCE_PACK_CHANGED", null);
        return;
      }
      final var request = job.request();
      job.result().complete(new ItemPreviewResponse(request, "MINECRAFT_CLIENT_INVENTORY", "READY", capturedContext,
          Base64.getEncoder().encodeToString(png), capture.diagnostic(), capture.name()));
      LOGGER.debug("Native item PNG encoded: {} variant {} at {} px, {} bytes", request.resourceId(), request.variant(), request.size(), png.length);
    } catch (Exception failure) {
      fail(job, capturedContext, "PNG_CAPTURE_FAILED", failure);
    }
  }

  private void fail(final Job job, final String context, final String stage, final Throwable cause) {
    final var request = job.request();
    LOGGER.debug("Native item preview {}: {} variant {} at {} px", stage, request.resourceId(), request.variant(), request.size(), cause);
    job.result().complete(ItemPreviewResponse.error(request, context, stage));
  }

  private void disableCapture(final String reason, final Throwable failure) {
    rendererState = reason;
    LOGGER.warn("Inventory capture paused: {}", reason, failure);
    Job queued;
    while ((queued = queue.poll()) != null) fail(queued, context(), reason, null);
  }

  private static final class CaptureFailure extends Exception {
    private CaptureFailure(final String stage, final Throwable cause) {
      super(stage, cause);
    }
  }

  private Capture render(final ItemPreviewRequest request) throws Exception {
    RenderSystem.assertOnRenderThread();
    final var mc = Minecraft.getInstance();
    final var id = ResourceLocation.parse(request.resourceId());
    if (!BuiltInRegistries.ITEM.containsKey(id)) throw new CaptureFailure("ITEM_NOT_REGISTERED", null);
    final var stack = stack(mc, request, id);
    if (stack.isEmpty()) throw new CaptureFailure("EMPTY_DEFAULT_STACK", null);

    stack.setCount(1);
    final var name = localizedName(mc, stack);
    final var surfaceRock = stack.getItem() instanceof BlockItem blockItem
        && stack.getItem().getClass().getName().equals("com.gregtechceu.gtceu.api.item.SurfaceRockBlockItem")
        && request.variant().equals("default") ? blockItem : null;
    final boolean cable = stack.getItem() instanceof BlockItem blockItem
        && blockItem.getBlock().getClass().getName().equals("com.gregtechceu.gtceu.common.block.CableBlock");
    final boolean opaqueItem = usesRgbOnlyTint(id, stack, cable);
    final boolean inventoryBatch = cable || surfaceRock != null || opaqueItem;
    final var model = inventoryBatch ? mc.getItemRenderer().getModel(stack, null, null, 0)
        : mc.getItemRenderer().getModel(stack, mc.level, mc.player, 0);
    final boolean hasItemModel = model != mc.getModelManager().getMissingModel();
    if (!hasItemModel && surfaceRock == null) throw new CaptureFailure("MISSING_BAKED_ITEM_MODEL", null);
    final var colorMask = org.lwjgl.BufferUtils.createByteBuffer(4);
    GL11.glGetBooleanv(GL11.GL_COLOR_WRITEMASK, colorMask);
    final int[] viewport = new int[4];
    GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
    final int activeTexture = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
    RenderSystem.activeTexture(GL13.GL_TEXTURE0);
    final int framebuffer = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING), readFramebuffer = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING), texture = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
    final boolean blend = GL11.glIsEnabled(GL11.GL_BLEND), depth = GL11.glIsEnabled(GL11.GL_DEPTH_TEST), cull = GL11.glIsEnabled(GL11.GL_CULL_FACE), scissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
    final int blendSrc = GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB), blendDst = GL11.glGetInteger(GL14.GL_BLEND_DST_RGB), blendSrcAlpha = GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA), blendDstAlpha = GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA);
    final boolean depthMask = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
    final int[] clip = new int[4];
    GL11.glGetIntegerv(GL11.GL_SCISSOR_BOX, clip);
    final var shader = RenderSystem.getShader();
    final int depthFunc = GL11.glGetInteger(GL11.GL_DEPTH_FUNC);
    final float[] clearColor = new float[4];
    GL11.glGetFloatv(GL11.GL_COLOR_CLEAR_VALUE, clearColor);
    final var textureMatrix = new Matrix4f(RenderSystem.getTextureMatrix());
    final int[] shaderTextures = new int[12];
    for (int unit = 0; unit < shaderTextures.length; unit++) shaderTextures[unit] = RenderSystem.getShaderTexture(unit);
    final var projection = new Matrix4f(RenderSystem.getProjectionMatrix());
    final var sorting = RenderSystem.getVertexSorting();
    final float[] color = RenderSystem.getShaderColor().clone();
    final var modelView = RenderSystem.getModelViewStack();
    modelView.pushMatrix();
    TextureTarget target = null;
    NativeImage pixels = null;
    String stage = "OFFSCREEN_TARGET_FAILED";
    try {
      RenderSystem.disableScissor();
      RenderSystem.colorMask(true, true, true, true);
      RenderSystem.depthMask(true);
      target = new TextureTarget(request.size(), request.size(), true, Minecraft.ON_OSX);
      target.setClearColor(0, 0, 0, 0);
      target.clear(Minecraft.ON_OSX);
      target.bindWrite(true);
      RenderSystem.disableScissor();
      RenderSystem.setShaderColor(1, 1, 1, 1);
      RenderSystem.enableBlend();
      RenderSystem.defaultBlendFunc();
      RenderSystem.enableDepthTest();
      modelView.identity();
      RenderSystem.applyModelViewMatrix();
      RenderSystem.setProjectionMatrix(new Matrix4f().setOrtho(0, 16, 16, 0, -1000, 1000), VertexSorting.ORTHOGRAPHIC_Z);
      Lighting.setupFor3DItems();
      stage = "GUI_ITEM_RENDER_FAILED";
      boolean itemRendered = hasItemModel;
      if (hasItemModel) {
        try {
          if (inventoryBatch) renderBatchedItem(mc, stack, model, opaqueItem, false);
          else renderGuiItem(mc, stack);
        } catch (RuntimeException failure) {
          if (surfaceRock == null) throw failure;
          LOGGER.debug("Batched item render failed for {}; trying its placed block model", id, failure);
          itemRendered = false;
        }
      }
      stage = "PIXEL_READBACK_FAILED";
      if (itemRendered) pixels = readPixels(target, request.size());
      if (surfaceRock != null && (pixels == null || !visible(pixels))) {
        if (pixels != null) pixels.close();
        pixels = null;
        stage = "SURFACE_ROCK_MODEL_RENDER_FAILED";
        target.clear(Minecraft.ON_OSX);
        target.bindWrite(true);
        renderSurfaceRock(mc, stack, surfaceRock);
        stage = "PIXEL_READBACK_FAILED";
        pixels = readPixels(target, request.size());
        return new Capture(pixels, name, "GTCEU_SURFACE_ROCK_BLOCK_MODEL -> PIXELS_READ -> PNG_ENCODED", false);
      }
      // Ender IO 8.2.14 supplies MapColor.col (RGB) for glass and zero for unpainted
      // blocks. Retry only a completely empty default item, never a painted variant.
      if (stack.getItem() instanceof BlockItem && id.getNamespace().equals("enderio")
          && request.variant().equals("default") && !model.isCustomRenderer()
          && OpaqueRgbTint.retryEmptyModel(id.getPath()) && !visible(pixels)) {
        pixels.close();
        pixels = null;
        stage = "ENDER_IO_TINT_RENDER_FAILED";
        target.clear(Minecraft.ON_OSX);
        target.bindWrite(true);
        renderBatchedItem(mc, stack, model, true, id.getPath().startsWith("painted_"));
        stage = "PIXEL_READBACK_FAILED";
        pixels = readPixels(target, request.size());
        LOGGER.debug("Ender IO tint retry {} model={} visible={}", id, model.getClass().getName(), visible(pixels));
        return new Capture(pixels, name, "ENDER_IO_TINT_RETRY -> PIXELS_READ -> PNG_ENCODED", false);
      }
      return new Capture(pixels, name, opaqueItem ? "GTCEU_OPAQUE_RGB_TINT -> PIXELS_READ -> PNG_ENCODED"
          : inventoryBatch ? "BATCHED_GUI_ITEM_MODEL -> PIXELS_READ -> PNG_ENCODED"
          : "GUI_ITEM_RENDERED -> PIXELS_READ -> PNG_ENCODED", !inventoryBatch && model.isCustomRenderer());
    } catch (Exception | LinkageError failure) {
      if (pixels != null) pixels.close();

      throw new CaptureFailure(available() ? stage : rendererState, failure);
    } catch (OutOfMemoryError failure) {
      if (pixels != null) pixels.close();
      throw failure;
    } finally {
      RenderSystem.activeTexture(GL13.GL_TEXTURE0);
      if (target != null) target.destroyBuffers();
      GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, framebuffer);
      GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, readFramebuffer);
      RenderSystem.viewport(viewport[0], viewport[1], viewport[2], viewport[3]);
      modelView.popMatrix();
      RenderSystem.applyModelViewMatrix();
      RenderSystem.setProjectionMatrix(projection, sorting);
      RenderSystem.setShaderColor(color[0], color[1], color[2], color[3]);
      RenderSystem.bindTexture(texture);
      RenderSystem.activeTexture(activeTexture);
      RenderSystem.setShader(() -> shader);
      RenderSystem.depthFunc(depthFunc);
      RenderSystem.clearColor(clearColor[0], clearColor[1], clearColor[2], clearColor[3]);
      Lighting.setupFor3DItems();
      for (int unit = 0; unit < shaderTextures.length; unit++)
        RenderSystem.setShaderTexture(unit, shaderTextures[unit]);
      RenderSystem.setTextureMatrix(textureMatrix);
      RenderSystem.blendFuncSeparate(blendSrc, blendDst, blendSrcAlpha, blendDstAlpha);
      RenderSystem.depthMask(depthMask);
      RenderSystem.colorMask(colorMask.get(0) != 0, colorMask.get(1) != 0, colorMask.get(2) != 0, colorMask.get(3) != 0);
      if (blend) RenderSystem.enableBlend();
      else RenderSystem.disableBlend();
      if (depth) RenderSystem.enableDepthTest();
      else RenderSystem.disableDepthTest();
      if (cull) RenderSystem.enableCull();
      else RenderSystem.disableCull();
      if (scissor) RenderSystem.enableScissor(clip[0], clip[1], clip[2], clip[3]);
      else RenderSystem.disableScissor();
    }
  }

  private net.minecraft.world.item.ItemStack stack(final Minecraft mc, final ItemPreviewRequest request,
                                                   final ResourceLocation id) throws CaptureFailure {
    final var item = BuiltInRegistries.ITEM.get(id);
    if (request.variant().equals("default")) return item.getDefaultInstance().copy();
    if (!request.variant().equals("components") || mc.level == null)
      throw new CaptureFailure("ITEMSTACK_VARIANT_UNAVAILABLE", null);
    try {
      final var payload = new com.google.gson.JsonObject();
      payload.addProperty("id", id.toString());
      payload.add("components", com.google.gson.JsonParser.parseString(request.nbt()).getAsJsonObject());
      final var ops = net.minecraft.resources.RegistryOps.create(com.mojang.serialization.JsonOps.INSTANCE, mc.level.registryAccess());
      return net.minecraft.world.item.ItemStack.CODEC.parse(ops, payload).result()
          .orElseThrow(() -> new CaptureFailure("ITEMSTACK_COMPONENTS_INVALID", null));
    } catch (RuntimeException invalid) {
      throw new CaptureFailure("ITEMSTACK_COMPONENTS_INVALID", invalid);
    }
  }

  private ItemPreviewResponse.LocalizedName localizedName(final Minecraft client, final net.minecraft.world.item.ItemStack stack) {
    try {
      final var component = stack.getHoverName();
      final String key = component.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents translation
          ? translation.getKey() : stack.getDescriptionId();
      final String name = component.getString();
      if (name.contains(key) || !client.getLanguageManager().getSelected().matches("[a-z0-9_]{1,32}")) return null;
      return new ItemPreviewResponse.LocalizedName(client.getLanguageManager().getSelected(), key, name);
    } catch (RuntimeException | LinkageError unavailable) {
      return null;
    }
  }

  private boolean usesRgbOnlyTint(final ResourceLocation id, final ItemStack stack, final boolean cable) {
    if (cable && stack.getHoverName().getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents translation
        && translation.getKey().startsWith("tag_prefix.gtceu.cable_gt_")) return true;
    if (!id.getNamespace().equals("gtceu")) return false;
    final String itemClass = stack.getItem().getClass().getName();
    return id.getPath().endsWith("_crate") && itemClass.equals("com.gregtechceu.gtceu.api.item.MetaMachineItem")
        || id.getPath().endsWith("_drum") && itemClass.equals("com.gregtechceu.gtceu.common.item.DrumMachineItem");
  }

  private NativeImage readPixels(final TextureTarget target, final int size) {
    RenderSystem.activeTexture(GL13.GL_TEXTURE0);
    RenderSystem.bindTexture(target.getColorTextureId());
    final var pixels = new NativeImage(size, size, false);
    try {
      pixels.downloadTexture(0, false);
      pixels.flipY();
      return pixels;
    } catch (RuntimeException | Error failure) {
      pixels.close();
      throw failure;
    }
  }

  private void renderSurfaceRock(final Minecraft client, final ItemStack stack, final BlockItem item) {
    var state = item.getBlock().defaultBlockState();
    if (state.hasProperty(BlockStateProperties.FACING)) state = state.setValue(BlockStateProperties.FACING, Direction.UP);
    final var model = client.getBlockRenderer().getBlockModel(state);
    if (model == client.getModelManager().getMissingModel()) return;

    // The model lies near ground level. Center that plane in an orthographic inventory view.
    final var pose = new PoseStack();
    pose.translate(8, 8, 0);
    pose.scale(13, -13, 13);
    pose.mulPose(Axis.XP.rotationDegrees(45));
    pose.mulPose(Axis.YP.rotationDegrees(45));
    pose.translate(-0.5, 0, -0.5);
    try (var vertices = new ByteBufferBuilder(2048)) {
      final var buffers = MultiBufferSource.immediate(vertices);
      final var faces = new ArrayList<>(List.of(Direction.values()));
      faces.add(null);
      for (final var layer : model.getRenderTypes(state, RandomSource.create(42), ModelData.EMPTY)) {
        final var consumer = buffers.getBuffer(RenderTypeHelper.getEntityRenderType(layer, false));
        for (final Direction face : faces) {
          for (final var quad : model.getQuads(state, face, RandomSource.create(42), ModelData.EMPTY, layer)) {
            final int color = quad.isTinted() ? client.getItemColors().getColor(stack, quad.getTintIndex()) : -1;
            consumer.putBulkData(pose.last(), quad, ((color >> 16) & 255) / 255f, ((color >> 8) & 255) / 255f,
                (color & 255) / 255f, 1f, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
          }
        }
      }
      buffers.endBatch();
    }
  }

  private void renderBatchedItem(final Minecraft client, final ItemStack stack, final BakedModel model,
                                 final boolean rgbOnlyTint, final boolean neutralPaint) {
    final var pose = new PoseStack();
    pose.translate(8, 8, model.isGui3d() ? 150 : 100);
    pose.scale(16, -16, 16);
    final var layers = new java.util.LinkedHashMap<RenderType, ByteBufferBuilder>();
    final var builders = new java.util.LinkedHashMap<RenderType, BufferBuilder>();
    try {
      final MultiBufferSource buffers = layer -> {
        final var builder = builders.computeIfAbsent(layer, type -> {
          final var backing = new ByteBufferBuilder(type.bufferSize());
          layers.put(type, backing);
          return new BufferBuilder(backing, type.mode(), type.format());
        });
        return rgbOnlyTint ? new OpaqueRgbTint(builder, neutralPaint) : builder;
      };
      client.getItemRenderer().render(stack, ItemDisplayContext.GUI, false, pose, buffers,
          LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, model);
      for (final var entry : builders.entrySet()) {
        final var layer = entry.getKey();
        final var mesh = entry.getValue().build();
        if (mesh == null) continue;
        if (layer.mode() == VertexFormat.Mode.QUADS) mesh.sortQuads(layers.get(layer), VertexSorting.ORTHOGRAPHIC_Z);
        layer.draw(mesh);
      }
    } finally {
      layers.values().forEach(ByteBufferBuilder::close);
    }
  }

  private void renderGuiItem(final Minecraft client, final ItemStack stack) {
    final var foilBuffers = new java.util.LinkedHashMap<RenderType, ByteBufferBuilder>();
    try (var vertices = new ByteBufferBuilder(2048)) {
      // ItemRenderer writes to the base and foil consumers together. Switching
      // shared render types would finish one consumer before it is written to.
      for (final var layer : List.of(RenderType.armorEntityGlint(), RenderType.glint(),
          RenderType.glintTranslucent(), RenderType.entityGlint(), RenderType.entityGlintDirect())) {
        foilBuffers.put(layer, new ByteBufferBuilder(layer.bufferSize()));
      }
      final var graphics = new GuiGraphics(client, MultiBufferSource.immediateWithBuffers(foilBuffers, vertices));
      graphics.renderItem(stack, 0, 0);
      graphics.flush();
    } finally {
      foilBuffers.values().forEach(ByteBufferBuilder::close);
    }
  }

  private boolean visible(final NativeImage pixels) {
    for (int y = 0; y < pixels.getHeight(); y++)
      for (int x = 0; x < pixels.getWidth(); x++) if ((pixels.getPixelRGBA(x, y) >>> 24) != 0) return true;
    return false;
  }

  private void unpremultiply(final NativeImage pixels) {
    for (int y = 0; y < pixels.getHeight(); y++)
      for (int x = 0; x < pixels.getWidth(); x++) {
        final int value = pixels.getPixelRGBA(x, y), alpha = value >>> 24;
        if (alpha > 0 && alpha < 255) {
          int straight = alpha << 24;
          for (int shift = 0; shift <= 16; shift += 8)
            straight |= Math.min(255, ((value >>> shift) & 255) * 255 / alpha) << shift;
          pixels.setPixelRGBA(x, y, straight);
        }
      }
  }

  @Override
  public void close() {
    closed = true;
    Job job;
    while ((job = queue.poll()) != null) job.result().cancel(false);
    encoder.shutdown();
  }
}
