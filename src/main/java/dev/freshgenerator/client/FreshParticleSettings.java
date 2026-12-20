package dev.freshgenerator.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.freshgenerator.underground.FreshWorldSettings;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Persistent client-side configuration for FreshGenerator's wind-driven leaves,
 * multi-spectrum physical rain, and nocturnal azalea fireflies.
 */
public final class FreshParticleSettings {
    private static final Logger LOG = LoggerFactory.getLogger("FreshGenerator");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    static final String FILE_NAME = "freshgenerator_particles.json";
    public static final long MAX_CONFIG_BYTES = 2L * 1024L * 1024L;

    public static final int MIN_LEAF_AMOUNT = 0, MAX_LEAF_AMOUNT = 300;
    public static final int MIN_LEAF_DISTANCE = 32, MAX_LEAF_DISTANCE = 1024;
    public static final int MIN_RAIN_DENSITY = 0, MAX_RAIN_DENSITY = 150;
    public static final int MIN_RAIN_DISTANCE = 12, MAX_RAIN_DISTANCE = 40;
    public static final int MIN_FIREFLY_AMOUNT = 0, MAX_FIREFLY_AMOUNT = 200;
    public static final int MIN_FIREFLY_DISTANCE = 24, MAX_FIREFLY_DISTANCE = 96;

    private static volatile FreshParticleSettings instance;

    private boolean leavesEnabled = true;
    private int leafAmountPercent = 100;
    private int leafRenderDistance = 512;

    private boolean physicalRainEnabled = true;
    private int rainDensityPercent = 100;
    private int rainRenderDistance = 28;
    private boolean rainSplashesEnabled = true;

    private boolean firefliesEnabled = true;
    private int fireflyAmountPercent = 100;
    private int fireflyRenderDistance = 84;

    public FreshParticleSettings() {}

    public static FreshParticleSettings get() {
        FreshParticleSettings s = instance;
        if (s == null) {
            synchronized (FreshParticleSettings.class) {
                s = instance;
                if (s == null) {
                    s = loadFrom(configPath());
                    instance = s;
                }
            }
        }
        return s;
    }

    private static Path configPath() {
        return FabricLoader.getInstance().getConfigDir().resolve(FILE_NAME);
    }

    public static FreshParticleSettings loadFrom(Path path) {
        FreshParticleSettings s = new FreshParticleSettings();
        if (path != null && Files.isRegularFile(path)) {
            try {
                long size = Files.size(path);
                if (size > MAX_CONFIG_BYTES) {
                    throw new IOException("Particle config exceeds " + MAX_CONFIG_BYTES + " bytes (" + size + ")");
                }
                String json = Files.readString(path, StandardCharsets.UTF_8);
                FreshParticleSettings parsed = GSON.fromJson(json, FreshParticleSettings.class);
                if (parsed != null) s = parsed;
            } catch (Exception e) {
                LOG.warn("FreshGenerator: failed to read {}, using default particle settings: {}", path, e.toString());
            }
        }
        s.clampAll();
        return s;
    }

    public void save() {
        trySave();
    }

    public void saveTo(Path path) {
        trySaveTo(path);
    }

    boolean trySave() {
        return trySaveTo(configPath());
    }

    boolean trySaveTo(Path path) {
        clampAll();
        String json = snapshot();
        return FreshWorldSettings.saveValidated(path, json,
                stored -> json.equals(GSON.fromJson(stored, FreshParticleSettings.class).snapshot()));
    }

    /** Screen-local snapshot. Restore on cancel without replacing the live singleton. */
    String snapshot() {
        return GSON.toJson(this);
    }

    void restore(String snapshot) {
        FreshParticleSettings old = GSON.fromJson(snapshot, FreshParticleSettings.class);
        leavesEnabled = old.leavesEnabled;
        leafAmountPercent = old.leafAmountPercent;
        leafRenderDistance = old.leafRenderDistance;
        physicalRainEnabled = old.physicalRainEnabled;
        rainDensityPercent = old.rainDensityPercent;
        rainRenderDistance = old.rainRenderDistance;
        rainSplashesEnabled = old.rainSplashesEnabled;
        firefliesEnabled = old.firefliesEnabled;
        fireflyAmountPercent = old.fireflyAmountPercent;
        fireflyRenderDistance = old.fireflyRenderDistance;
    }

    public void resetDefaults() {
        leavesEnabled = true;
        leafAmountPercent = 100;
        leafRenderDistance = 512;
        physicalRainEnabled = true;
        rainDensityPercent = 100;
        rainRenderDistance = 28;
        rainSplashesEnabled = true;
        firefliesEnabled = true;
        fireflyAmountPercent = 100;
        fireflyRenderDistance = 84;
    }

    public void clampAll() {
        leafAmountPercent = Math.clamp(leafAmountPercent, MIN_LEAF_AMOUNT, MAX_LEAF_AMOUNT);
        leafRenderDistance = Math.clamp(leafRenderDistance, MIN_LEAF_DISTANCE, MAX_LEAF_DISTANCE);
        rainDensityPercent = Math.clamp(rainDensityPercent, MIN_RAIN_DENSITY, MAX_RAIN_DENSITY);
        rainRenderDistance = Math.clamp(rainRenderDistance, MIN_RAIN_DISTANCE, MAX_RAIN_DISTANCE);
        fireflyAmountPercent = Math.clamp(fireflyAmountPercent, MIN_FIREFLY_AMOUNT, MAX_FIREFLY_AMOUNT);
        fireflyRenderDistance = Math.clamp(fireflyRenderDistance, MIN_FIREFLY_DISTANCE, MAX_FIREFLY_DISTANCE);
    }

    /**
     * Computes effective particle cap while strictly honoring {@code baseCap == 0} (e.g. Minecraft's
     * {@code MINIMAL} particle mode), disabled toggles, and {@code 0%} density sliders.
     */
    public static int effectiveParticleCap(int baseCap, boolean enabled, int percent) {
        if (!enabled || baseCap <= 0 || percent <= 0) return 0;
        return Math.max(1, Math.round(baseCap * (percent / 100.0f)));
    }

    public boolean leavesEnabled() { return leavesEnabled; }
    public void setLeavesEnabled(boolean v) { leavesEnabled = v; }

    public int leafAmountPercent() { return leafAmountPercent; }
    public void setLeafAmountPercent(int v) { leafAmountPercent = Math.clamp(v, MIN_LEAF_AMOUNT, MAX_LEAF_AMOUNT); }

    public int leafRenderDistance() { return leafRenderDistance; }
    public void setLeafRenderDistance(int v) { leafRenderDistance = Math.clamp(v, MIN_LEAF_DISTANCE, MAX_LEAF_DISTANCE); }

    public boolean physicalRainEnabled() { return physicalRainEnabled; }
    public void setPhysicalRainEnabled(boolean v) { physicalRainEnabled = v; }

    public int rainDensityPercent() { return rainDensityPercent; }
    public void setRainDensityPercent(int v) { rainDensityPercent = Math.clamp(v, MIN_RAIN_DENSITY, MAX_RAIN_DENSITY); }

    public int rainRenderDistance() { return rainRenderDistance; }
    public void setRainRenderDistance(int v) { rainRenderDistance = Math.clamp(v, MIN_RAIN_DISTANCE, MAX_RAIN_DISTANCE); }

    public boolean rainSplashesEnabled() { return rainSplashesEnabled; }
    public void setRainSplashesEnabled(boolean v) { rainSplashesEnabled = v; }

    public boolean firefliesEnabled() { return firefliesEnabled; }
    public void setFirefliesEnabled(boolean v) { firefliesEnabled = v; }

    public int fireflyAmountPercent() { return fireflyAmountPercent; }
    public void setFireflyAmountPercent(int v) { fireflyAmountPercent = Math.clamp(v, MIN_FIREFLY_AMOUNT, MAX_FIREFLY_AMOUNT); }

    public int fireflyRenderDistance() { return fireflyRenderDistance; }
    public void setFireflyRenderDistance(int v) { fireflyRenderDistance = Math.clamp(v, MIN_FIREFLY_DISTANCE, MAX_FIREFLY_DISTANCE); }
}
