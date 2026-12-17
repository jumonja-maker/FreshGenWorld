package dev.freshgenerator.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Persistent client-side configuration for FreshGenerator's wind-driven leaves,
 * multi-spectrum physical rain, and nocturnal azalea fireflies.
 */
public final class FreshParticleSettings {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final String FILE_NAME = "freshgenerator_particles.json";

    public static final int MIN_LEAF_AMOUNT = 0, MAX_LEAF_AMOUNT = 200;
    public static final int MIN_LEAF_DISTANCE = 32, MAX_LEAF_DISTANCE = 256;
    public static final int MIN_RAIN_DENSITY = 0, MAX_RAIN_DENSITY = 150;
    public static final int MIN_RAIN_DISTANCE = 12, MAX_RAIN_DISTANCE = 40;
    public static final int MIN_FIREFLY_AMOUNT = 0, MAX_FIREFLY_AMOUNT = 200;
    public static final int MIN_FIREFLY_DISTANCE = 24, MAX_FIREFLY_DISTANCE = 96;

    private static volatile FreshParticleSettings instance;

    private boolean leavesEnabled = true;
    private int leafAmountPercent = 100;
    private int leafRenderDistance = 256;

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
                String json = Files.readString(path, StandardCharsets.UTF_8);
                FreshParticleSettings parsed = GSON.fromJson(json, FreshParticleSettings.class);
                if (parsed != null) s = parsed;
            } catch (Exception ignored) {
                // Fall back cleanly to defaults if the file is malformed
            }
        }
        s.clampAll();
        return s;
    }

    public void save() {
        saveTo(configPath());
    }

    public void saveTo(Path path) {
        clampAll();
        if (path == null) return;
        try {
            Path parent = path.getParent();
            if (parent != null) Files.createDirectories(parent);
            Files.writeString(path, GSON.toJson(this), StandardCharsets.UTF_8);
        } catch (IOException ignored) {
        }
    }

    public void resetDefaults() {
        leavesEnabled = true;
        leafAmountPercent = 100;
        leafRenderDistance = 256;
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
