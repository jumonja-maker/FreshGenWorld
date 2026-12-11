package dev.freshgenerator.mixin;

import dev.freshgenerator.hydrology.FastPerlinSlice;
import net.minecraft.world.level.levelgen.synth.NoiseStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.lang.reflect.Field;

/** Bit-exact 2D slice fast path for {@code NoiseStack$Perlin.get(x, y, z)} when {@code y == 0.0} or {@code z == 0.0}. */
@Mixin(targets = "net.minecraft.world.level.levelgen.synth.NoiseStack$Perlin")
abstract class NoiseStackPerlinMixin implements FastPerlinSlice.Access {
    @Unique
    private static final Field FRESHGENERATOR$LAYERS_FIELD = freshgenerator$findLayersField();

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

    @Inject(method = "<init>", at = @At("TAIL"))
    private void freshgenerator$initSlice(CallbackInfo ci) {
        Field f = FRESHGENERATOR$LAYERS_FIELD;
        if (f == null) return;
        try {
            this.freshgenerator$layers = (Object[]) f.get(this);
        } catch (ReflectiveOperationException ignored) {
        }
    }

    @Inject(method = "get(DDD)F", at = @At("HEAD"), cancellable = true)
    private void freshgenerator$fastSlice(double x, double y, double z, CallbackInfoReturnable<Float> cir) {
        if (y == 0.0) {
            FastPerlinSlice s = this.freshgenerator$y0;
            if (s == null) {
                s = freshgenerator$y0();
                if (s == null) return;
            }
            cir.setReturnValue(s.get(x, z));
            return;
        }
        if (z == 0.0) {
            FastPerlinSlice.Z0 s = this.freshgenerator$z0;
            if (s == null) {
                s = freshgenerator$z0();
                if (s == null) return;
            }
            cir.setReturnValue(s.get(x, y));
        }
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
