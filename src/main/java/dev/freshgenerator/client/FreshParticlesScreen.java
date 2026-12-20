package dev.freshgenerator.client;

import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.layouts.GridLayout;
import net.minecraft.client.gui.layouts.HeaderAndFooterLayout;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

import java.util.function.IntConsumer;
import java.util.function.IntSupplier;

/**
 * In-game client configuration screen for FreshGenerator's falling leaves,
 * multi-spectrum physical rain, and nocturnal azalea fireflies.
 */
public final class FreshParticlesScreen extends Screen {
    private static final int COL_WIDTH = 150;
    private static final int ROW_HEIGHT = 20;

    private final Screen lastScreen;
    private final String initial = FreshParticleSettings.get().snapshot();
    private HeaderAndFooterLayout layout;

    public FreshParticlesScreen(Screen lastScreen) {
        super(Component.translatable("screen.freshgenerator.particles.title"));
        this.lastScreen = lastScreen;
    }

    @Override
    protected void init() {
        this.layout = new HeaderAndFooterLayout(this);
        this.layout.addTitleHeader(this.title, this.font);

        FreshParticleSettings cfg = FreshParticleSettings.get();
        GridLayout grid = new GridLayout();
        grid.defaultCellSetting().paddingHorizontal(4).paddingBottom(4).alignHorizontallyCenter();
        GridLayout.RowHelper rows = grid.createRowHelper(2);

        // Row 1: Leaves toggle + Leaf amount %
        rows.addChild(CycleButton.onOffBuilder(cfg.leavesEnabled())
                .withTooltip(v -> Tooltip.create(Component.translatable("options.freshgenerator.leaves.enabled.tooltip")))
                .create(0, 0, COL_WIDTH, ROW_HEIGHT,
                        Component.translatable("options.freshgenerator.leaves.enabled"),
                        (btn, val) -> {
                            cfg.setLeavesEnabled(val);
                            ClientWindState.onSettingsChanged(this.minecraft);
                        }));
        rows.addChild(new IntSlider(
                "options.freshgenerator.leaves.amount", "%",
                FreshParticleSettings.MIN_LEAF_AMOUNT, FreshParticleSettings.MAX_LEAF_AMOUNT, 10,
                cfg::leafAmountPercent,
                v -> {
                    cfg.setLeafAmountPercent(v);
                    ClientWindState.onSettingsChanged(this.minecraft);
                }));

        // Row 2: Leaf render distance + Physical rain toggle
        rows.addChild(new IntSlider(
                "options.freshgenerator.leaves.distance", " " + Component.translatable("options.freshgenerator.blocks").getString(),
                FreshParticleSettings.MIN_LEAF_DISTANCE, FreshParticleSettings.MAX_LEAF_DISTANCE, 32,
                cfg::leafRenderDistance,
                cfg::setLeafRenderDistance));
        rows.addChild(CycleButton.onOffBuilder(cfg.physicalRainEnabled())
                .withTooltip(v -> Tooltip.create(Component.translatable("options.freshgenerator.rain.enabled.tooltip")))
                .create(0, 0, COL_WIDTH, ROW_HEIGHT,
                        Component.translatable("options.freshgenerator.rain.enabled"),
                        (btn, val) -> {
                            cfg.setPhysicalRainEnabled(val);
                            ClientWindState.onSettingsChanged(this.minecraft);
                        }));

        // Row 3: Rain density % + Rain distance
        rows.addChild(new IntSlider(
                "options.freshgenerator.rain.density", "%",
                FreshParticleSettings.MIN_RAIN_DENSITY, FreshParticleSettings.MAX_RAIN_DENSITY, 10,
                cfg::rainDensityPercent,
                v -> {
                    cfg.setRainDensityPercent(v);
                    ClientWindState.onSettingsChanged(this.minecraft);
                }));
        rows.addChild(new IntSlider(
                "options.freshgenerator.rain.distance", " " + Component.translatable("options.freshgenerator.blocks").getString(),
                FreshParticleSettings.MIN_RAIN_DISTANCE, FreshParticleSettings.MAX_RAIN_DISTANCE, 2,
                cfg::rainRenderDistance,
                cfg::setRainRenderDistance));

        // Row 4: Rain splashes + Azalea fireflies toggle
        rows.addChild(CycleButton.onOffBuilder(cfg.rainSplashesEnabled())
                .create(0, 0, COL_WIDTH, ROW_HEIGHT,
                        Component.translatable("options.freshgenerator.rain.splashes"),
                        (btn, val) -> cfg.setRainSplashesEnabled(val)));
        rows.addChild(CycleButton.onOffBuilder(cfg.firefliesEnabled())
                .create(0, 0, COL_WIDTH, ROW_HEIGHT,
                        Component.translatable("options.freshgenerator.fireflies.enabled"),
                        (btn, val) -> {
                            cfg.setFirefliesEnabled(val);
                            ClientWindState.onSettingsChanged(this.minecraft);
                        }));

        // Row 5: Firefly amount % + Firefly distance
        rows.addChild(new IntSlider(
                "options.freshgenerator.fireflies.amount", "%",
                FreshParticleSettings.MIN_FIREFLY_AMOUNT, FreshParticleSettings.MAX_FIREFLY_AMOUNT, 10,
                cfg::fireflyAmountPercent,
                v -> {
                    cfg.setFireflyAmountPercent(v);
                    ClientWindState.onSettingsChanged(this.minecraft);
                }));
        rows.addChild(new IntSlider(
                "options.freshgenerator.fireflies.distance", " " + Component.translatable("options.freshgenerator.blocks").getString(),
                FreshParticleSettings.MIN_FIREFLY_DISTANCE, FreshParticleSettings.MAX_FIREFLY_DISTANCE, 1,
                cfg::fireflyRenderDistance,
                cfg::setFireflyRenderDistance));

        this.layout.addToContents(grid);

        LinearLayout footer = this.layout.addToFooter(LinearLayout.horizontal().spacing(8));
        footer.addChild(Button.builder(Component.translatable("options.freshgenerator.reset"), btn -> {
            cfg.resetDefaults();
            ClientWindState.onSettingsChanged(this.minecraft);
            this.rebuildWidgets();
        }).width(150).build());
        footer.addChild(Button.builder(CommonComponents.GUI_DONE, btn -> this.close(true)).width(150).build());

        this.layout.visitWidgets(this::addRenderableWidget);
        this.repositionElements();
    }

    @Override
    protected void repositionElements() {
        if (this.layout != null) {
            this.layout.arrangeElements();
        }
    }

    @Override
    public void onClose() {
        close(false);
    }

    private void close(boolean apply) {
        var settings = FreshParticleSettings.get();
        if (!initial.equals(settings.snapshot())) {
            if (apply && !settings.trySave()) {
                this.minecraft.setScreenAndShow(new ConfirmScreen(retry -> {
                    this.minecraft.setScreenAndShow(this);
                    if (retry) close(true);
                }, this.title,
                        Component.translatable("worldeditor.freshgenerator.save_failed_hint", FreshParticleSettings.FILE_NAME),
                        Component.translatable("worldeditor.freshgenerator.retry"), CommonComponents.GUI_BACK));
                return;
            }
            if (!apply) settings.restore(initial);
            ClientWindState.onSettingsChanged(this.minecraft);
        }
        if (this.minecraft != null) {
            this.minecraft.setScreenAndShow(this.lastScreen);
        }
    }

    private static final class IntSlider extends AbstractSliderButton {
        private final String key;
        private final String suffix;
        private final int min;
        private final int max;
        private final int step;
        private final IntConsumer setter;

        IntSlider(String key, String suffix, int min, int max, int step, IntSupplier getter, IntConsumer setter) {
            super(0, 0, COL_WIDTH, ROW_HEIGHT, CommonComponents.EMPTY, toNormalized(getter.getAsInt(), min, max));
            this.key = key;
            this.suffix = suffix;
            this.min = min;
            this.max = max;
            this.step = step;
            this.setter = setter;
            updateMessage();
        }

        private static double toNormalized(int value, int min, int max) {
            if (max <= min) return 0.0;
            return Math.clamp((value - min) / (double) (max - min), 0.0, 1.0);
        }

        private int rawValue() {
            return min + (int) Math.round(this.value * (max - min));
        }

        private int currentValue() {
            int raw = rawValue();
            int snapped = min + Math.round((raw - min) / (float) step) * step;
            return Math.clamp(snapped, min, max);
        }

        @Override
        protected void updateMessage() {
            this.setMessage(Component.translatable(key).append(": ").append(rawValue() + suffix));
        }

        @Override
        protected void applyValue() {
            int v = currentValue();
            this.value = toNormalized(v, min, max);
            setter.accept(v);
        }
    }
}
