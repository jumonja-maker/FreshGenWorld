package dev.freshgenerator.mixin.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.textures.FilterMode;
import dev.freshgenerator.client.FreshWeatherState;
import dev.freshgenerator.client.PhysicalRainEngine;
import dev.freshgenerator.client.PhysicalRainRenderer;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.WeatherEffectRenderer;
import net.minecraft.client.renderer.WeatherEffectRenderer.ColumnInstance;
import net.minecraft.client.renderer.oit.OitStage;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.client.renderer.pipeline.variant.ParticleRenderPipelineVariant;
import net.minecraft.client.renderer.state.level.WeatherRenderState;
import net.minecraft.client.renderer.texture.TextureHandle;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.nio.ByteBuffer;
import java.util.List;

/**
 * Replaces vanilla's vertical rain curtains with FreshGenerator's velocity-aligned 3D multi-spectrum
 * raindrops and storm spray in the exact same RenderPearl weather pass, preserving snow columns above
 * {@code SnowCover} and remaining natively compatible with Iris / Photon {@code gbuffers_weather}.
 */
@Mixin(WeatherEffectRenderer.class)
public abstract class WeatherEffectRendererMixin {
    @Shadow @Final private static Identifier SNOW_LOCATION;
    @Shadow @Final private GameRenderer gameRenderer;
    @Shadow @Final private TextureManager textureManager;
    @Shadow private TextureHandle rainTexture;
    @Shadow private TextureHandle snowTexture;
    @Shadow private GpuBuffer vertexBuffer;
    @Shadow private PrimitiveTopology primitiveTopology;
    @Shadow private int indexCount;
    @Unique private int freshgenerator$weatherVertexSize;

    @Shadow protected abstract void prepareInstances(VertexConsumer out, List<ColumnInstance> columns, Vec3 cam, float alpha, int radius, float intensity);
    @Shadow protected abstract void uploadVertexBuffer(ByteBuffer data);
    @Shadow protected abstract void renderWeather(RenderPass pass, TextureHandle texture, int firstQuad, int quadCount);

    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void freshgenerator$extractPhysicalRain(ClientLevel level, float partialTick, Vec3 cameraPos, WeatherRenderState state, CallbackInfo ci) {
        if (!PhysicalRainEngine.isActive(level)) {
            FreshWeatherState.setRainQuads(state, 0);
            return;
        }
        int quads = PhysicalRainEngine.renderableCount(level);
        if (quads <= 0) {
            FreshWeatherState.setRainQuads(state, 0);
            return;
        }
        // Replace vanilla vertical rain curtains while preserving snowColumns above SnowCover's snow line
        state.rainColumns.clear();
        FreshWeatherState.setRainQuads(state, quads);
        FreshWeatherState.setPartialTick(state, partialTick);
    }

    @Inject(method = "prepare", at = @At("HEAD"), cancellable = true)
    private void freshgenerator$preparePhysicalRain(Vec3 cameraPos, WeatherRenderState state, CallbackInfo ci) {
        int rainQuads = FreshWeatherState.rainQuads(state);
        if (rainQuads <= 0) return;

        int snowQuads = state.snowColumns.size();
        int totalQuads = rainQuads + snowQuads;
        // Iris can widen PARTICLE when constructing BufferBuilder. Allow the first frame
        // after a format change to grow, then reserve the observed stride up front.
        int stride = Math.max(DefaultVertexFormat.PARTICLE.getVertexSize(), freshgenerator$weatherVertexSize);
        try (ByteBufferBuilder builder = new ByteBufferBuilder(totalQuads * 4 * stride)) {
            BufferBuilder buffer = new BufferBuilder(builder, PrimitiveTopology.QUADS, DefaultVertexFormat.PARTICLE);
            PhysicalRainRenderer.emitQuads(buffer, cameraPos, rainQuads, FreshWeatherState.partialTick(state));
            if (snowQuads > 0) {
                prepareInstances(buffer, state.snowColumns, cameraPos, 0.8f, state.radius, state.intensity);
            }
            try (MeshData mesh = buffer.buildOrThrow()) {
                ByteBuffer vertices = mesh.vertexBuffer();
                freshgenerator$weatherVertexSize = vertices.remaining() / mesh.drawState().vertexCount();
                uploadVertexBuffer(vertices);
                primitiveTopology = mesh.drawState().primitiveTopology();
                indexCount = mesh.drawState().indexCount();
            }
        }
        RenderSystem.getSequentialBuffer(primitiveTopology).requestIndexCount(indexCount);
        rainTexture = textureManager.getTexture(PhysicalRainRenderer.RAINDROPS_TEXTURE);
        snowTexture = textureManager.getTexture(SNOW_LOCATION);
        ci.cancel();
    }

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void freshgenerator$renderPhysicalRain(WeatherRenderState state, RenderPass pass, OitStage oitStage, CallbackInfo ci) {
        int rainQuads = FreshWeatherState.rainQuads(state);
        if (rainQuads <= 0) return;
        if (vertexBuffer == null) {
            ci.cancel();
            return;
        }
        int snowQuads = state.snowColumns.size();
        pass.pushDebugGroup(() -> "FreshGenerator Physical Rain");
        var dynamic = RenderSystem.getDynamicUniforms().writeTransform(RenderSystem.getModelViewMatrixCopy());
        var seq = RenderSystem.getSequentialBuffer(primitiveTopology);
        var pipeline = RenderPipelines.particle(new RenderPipelines.ParticleParameters(ParticleRenderPipelineVariant.WEATHER, oitStage));
        pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline, pass.activeSubpass()));
        RenderSystem.bindDefaultUniforms(pass);
        pass.setUniform("DynamicTransforms", dynamic);
        pass.setUniform("Sampler2", gameRenderer.lightmap(),
                RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
        pass.setIndexBuffer(seq.getBuffer(), seq.type());
        pass.setVertexBuffer(0, vertexBuffer.slice());
        renderWeather(pass, rainTexture, 0, rainQuads);
        if (snowQuads > 0) {
            renderWeather(pass, snowTexture, rainQuads, snowQuads);
        }
        pass.popDebugGroup();
        ci.cancel();
    }
}
