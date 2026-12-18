package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.freshgenerator.hydrology.FastPerlinSlice;
import net.minecraft.world.level.levelgen.synth.NoiseStack;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.lang.reflect.Array;
import java.lang.reflect.Field;

/** Bit-exact 2D slice fast path for {@code NoiseStack$Perlin.get(x, y, z)} when {@code y == 0.0} or {@code z == 0.0}. */
@Mixin(targets = "net.minecraft.world.level.levelgen.synth.NoiseStack$Perlin")
abstract class NoiseStackPerlinMixin implements FastPerlinSlice.Access {
    @Unique
    private static final Field FRESHGENERATOR$LAYERS_FIELD = freshgenerator$findLayersField();
    @Unique
    private static final Object[] FRESHGENERATOR$EMPTY_LAYERS = freshgenerator$makeEmptyLayers();

    @Unique
    private volatile Object[] freshgenerator$layers;
    @Unique
    private volatile FastPerlinSlice freshgenerator$y0;
    @Unique
    private volatile FastPerlinSlice.Z0 freshgenerator$z0;

    @Unique
    private static Field freshgenerator$findLayersField() {
        try {
            Field f = NoiseStack.class.getDeclaredField("layers");
            f.setAccessible(true);
            return f;
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    @Unique
    private static Object[] freshgenerator$makeEmptyLayers() {
        Field f = FRESHGENERATOR$LAYERS_FIELD;
        if (f != null && f.getType().isArray()) {
            return (Object[]) Array.newInstance(f.getType().getComponentType(), 0);
        }
        return null;
    }

    @Inject(method = "<init>", at = @At("TAIL"))
    private void freshgenerator$initSlice(CallbackInfo ci) {
        Field f = FRESHGENERATOR$LAYERS_FIELD;
        if (f == null) return;
        try {
            this.freshgenerator$layers = (Object[]) f.get(this);
        } catch (ReflectiveOperationException ignored) {
        }
    }

    @ModifyExpressionValue(
        method = "get(DDD)F",
        at = @At(value = "CONSTANT", args = "floatValue=0.0")
    )
    private float freshgenerator$fastSliceValue(
        float original,
        @Local(argsOnly = true, ordinal = 0) double x,
        @Local(argsOnly = true, ordinal = 1) double y,
        @Local(argsOnly = true, ordinal = 2) double z
    ) {
        if (FRESHGENERATOR$EMPTY_LAYERS == null) return original;
        if (y == 0.0) {
            FastPerlinSlice s = this.freshgenerator$y0;
            if (s == null) s = freshgenerator$y0();
            if (s != null) return s.get(x, z);
        } else if (z == 0.0) {
            FastPerlinSlice.Z0 s = this.freshgenerator$z0;
            if (s == null) s = freshgenerator$z0();
            if (s != null) return s.get(x, y);
        }
        return original;
    }

    @ModifyExpressionValue(
        method = "get(DDD)F",
        at = @At(
            value = "FIELD",
            target = "Lnet/minecraft/world/level/levelgen/synth/NoiseStack$Perlin;layers:[Lnet/minecraft/world/level/levelgen/synth/NoiseStack$Layer;",
            opcode = Opcodes.GETFIELD
        )
    )
    private @Coerce Object[] freshgenerator$skipLayersForFastSlice(
        @Coerce Object[] original,
        @Local(argsOnly = true, ordinal = 1) double y,
        @Local(argsOnly = true, ordinal = 2) double z
    ) {
        Object[] empty = FRESHGENERATOR$EMPTY_LAYERS;
        if (empty == null) return original;
        if (y == 0.0) {
            if (this.freshgenerator$y0 != null) return empty;
        } else if (z == 0.0) {
            if (this.freshgenerator$z0 != null) return empty;
        }
        return original;
    }

    @Override
    public FastPerlinSlice freshgenerator$y0() {
        FastPerlinSlice s = this.freshgenerator$y0;
        if (s != null) return s;
        Object[] ls = this.freshgenerator$layers;
        if (ls == null) return null;
        s = FastPerlinSlice.buildY(ls, 0.0);
        if (s == null) {
            this.freshgenerator$layers = null;
            return null;
        }
        this.freshgenerator$y0 = s;
        return s;
    }

    @Override
    public FastPerlinSlice.Z0 freshgenerator$z0() {
        FastPerlinSlice.Z0 s = this.freshgenerator$z0;
        if (s != null) return s;
        Object[] ls = this.freshgenerator$layers;
        if (ls == null) return null;
        s = FastPerlinSlice.Z0.build(ls);
        if (s == null) {
            this.freshgenerator$layers = null;
            return null;
        }
        this.freshgenerator$z0 = s;
        return s;
    }

    @Override
    public FastPerlinSlice freshgenerator$forY(double constY) {
        if (constY == 0.0) return freshgenerator$y0();
        Object[] ls = this.freshgenerator$layers;
        return ls == null ? null : FastPerlinSlice.buildY(ls, constY);
    }
}
