package dev.freshgenerator.client;

import dev.freshgenerator.core.LandBiomeRules;
import dev.freshgenerator.core.tree.FreshWorldConfig;
import dev.freshgenerator.core.tree.FreshWorldConfig.DecorCategory;
import dev.freshgenerator.core.tree.FreshWorldConfig.VillageSizeMode;
import dev.freshgenerator.core.tree.TreeSpecies;
import dev.freshgenerator.underground.CaveBiomes;
import net.minecraft.client.gui.ComponentPath;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleSupplier;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;

/**
 * Interactive 7-tab FreshGenWorld customization editor opened from the
 * "Настроить" / "Customize" button on {@link CreateWorldScreen}.
 */
public final class FreshWorldEditorScreen extends Screen {
    public enum EditorTab {
        INTENDED("worldeditor.freshgenerator.tab.intended"),
        TERRAIN("worldeditor.freshgenerator.tab.terrain"),
        CLIMATE("worldeditor.freshgenerator.tab.climate"),
        TREES("worldeditor.freshgenerator.tab.trees"),
        VILLAGES("worldeditor.freshgenerator.tab.villages"),
        BIOMES("worldeditor.freshgenerator.tab.biomes"),
        COMPAT("worldeditor.freshgenerator.tab.compat");

        private final String titleKey;
        EditorTab(String titleKey) { this.titleKey = titleKey; }
        public Component title() { return Component.translatable(titleKey); }
    }

    private static final int ROW_H = 20;
    private static final int ROW_GAP = 4;
    private static final int HEADER_TOP = 6;
    private static final int TAB_H = 18;
    private int previewY, previewH, viewportTop;
    private int panelWidth, columnWidth, extraRows;
    private boolean singleColumn;
    private static final int FOOTER_H = 30;

    private record ScrollWidget(AbstractWidget widget, int baseY) { }
    private record SectionLabel(FormattedCharSequence text, int baseY, int color) { }
    private record BiomeChoice(String id, String displayLabel, String searchKey) { }

    private final CreateWorldScreen parent;
    private final WorldCreationUiState uiState;
    private final FreshWorldConfig.Builder builder;
    private final List<ModCompatDetector.DetectedMod> detectedMods;
    private final List<BiomeChoice> allBiomes;

    private EditorTab activeTab = EditorTab.INTENDED;
    private FreshWorldConfig liveSnapshot;

    private final List<AbstractWidget> pinnedWidgets = new ArrayList<>();
    private final List<ScrollWidget> scrolledWidgets = new ArrayList<>();
    private final List<SectionLabel> sectionLabels = new ArrayList<>();

    private Button resetFooterBtn;
    private int scrollOffset = 0;
    private int contentHeight = 0;
    private boolean draggingScrollbar = false;

    // Tab 6 (Biomes & Ores) state preserved across tab/filter updates
    private String biomeFilterQuery = "";
    private List<BiomeChoice> filteredBiomes = List.of();
    private int selectedBiomeIndex = 0;
    private Button biomeCycleBtn;
    private final List<Button> decorToggleButtons = new ArrayList<>();
    private Component compatFeedback = null;

    public FreshWorldEditorScreen(CreateWorldScreen parent, WorldCreationUiState uiState) {
        super(Component.translatable("worldeditor.freshgenerator.title"));
        this.parent = parent;
        this.uiState = uiState;
        FreshWorldConfig initial = FreshWorldUiBridge.getConfig(uiState);
        this.builder = initial.toBuilder();
        this.liveSnapshot = initial;
        this.detectedMods = ModCompatDetector.detectInstalled();
        this.allBiomes = collectBiomes(uiState);
        this.filteredBiomes = this.allBiomes;
    }

    private static List<BiomeChoice> collectBiomes(WorldCreationUiState uiState) {
        List<BiomeChoice> out = new ArrayList<>();
        String globalLabel = Component.translatable("worldeditor.freshgenerator.biomes.all").getString();
        out.add(new BiomeChoice("*", globalLabel, ("* " + globalLabel).toLowerCase(Locale.ROOT)));

        Set<String> seen = new LinkedHashSet<>();
        for (String fgId : LandBiomeRules.BIOMES) {
            seen.add(fgId);
            out.add(makeBiomeChoice(fgId));
        }
        for (ResourceKey<Biome> caveKey : CaveBiomes.MOD_BIOMES) {
            String cid = caveKey.identifier().toString();
            if (seen.add(cid)) out.add(makeBiomeChoice(cid));
        }

        try {
            if (uiState != null && uiState.getSettings() != null) {
                Registry<Biome> reg = uiState.getSettings().worldgenLoadContext().lookupOrThrow(Registries.BIOME);
                List<String> extra = new ArrayList<>();
                for (Identifier id : reg.keySet()) {
                    String full = id.toString();
                    if (isNetherOrEndBiome(full)) continue;
                    if (seen.add(full)) extra.add(full);
                }
                extra.sort(Comparator.naturalOrder());
                for (String id : extra) out.add(makeBiomeChoice(id));
            }
        } catch (Exception ignored) {
        }
        return List.copyOf(out);
    }

    private static boolean isNetherOrEndBiome(String id) {
        return switch (id) {
            case "minecraft:nether_wastes", "minecraft:soul_sand_valley", "minecraft:crimson_forest",
                    "minecraft:warped_forest", "minecraft:basalt_deltas", "minecraft:the_end",
                    "minecraft:end_highlands", "minecraft:end_midlands", "minecraft:small_end_islands",
                    "minecraft:end_barrens", "minecraft:the_void" -> true;
            default -> false;
        };
    }

    private static BiomeChoice makeBiomeChoice(String id) {
        int colon = id.indexOf(':');
        String ns = colon >= 0 ? id.substring(0, colon) : "minecraft";
        String path = colon >= 0 ? id.substring(colon + 1) : id;
        String key = "biome." + ns + "." + path;
        String translated = Component.translatable(key).getString();
        String label = translated.equals(key) ? id : (translated + " [" + ns + "]");
        return new BiomeChoice(id, label, (label + " " + id).toLowerCase(Locale.ROOT));
    }

    private void refreshSnapshot() {
        this.liveSnapshot = this.builder.build();
        if (this.resetFooterBtn != null) {
            this.resetFooterBtn.active = !this.liveSnapshot.isIntendedDefault();
        }
    }

    private int viewportBottom() {
        return Math.clamp(this.height - FOOTER_H, 0, this.height);
    }

    private int maxScroll() {
        int vh = Math.max(1, viewportBottom() - viewportTop);
        return Math.max(0, this.contentHeight - vh);
    }

    private void switchTab(EditorTab tab) {
        if (this.activeTab != tab) {
            this.activeTab = tab;
            this.scrollOffset = 0;
            this.compatFeedback = null;
            this.rebuildWidgets();
        }
    }

    @Override
    protected void init() {
        this.pinnedWidgets.clear();
        this.scrolledWidgets.clear();
        this.sectionLabels.clear();
        this.decorToggleButtons.clear();
        refreshSnapshot();

        // 1. Top 7 Tab Buttons
        EditorTab[] tabs = EditorTab.values();
        int totalW = Math.max(1, Math.min(this.width - 12, 650));
        int gap = 2;
        int widest = 0;
        for (EditorTab tab : tabs) widest = Math.max(widest, this.font.width(tab.title()));
        int perRow = tabColumns(totalW, widest, this.height, tabs.length);
        int startY = 22;
        for (int i = 0; i < tabs.length; i++) {
            EditorTab t = tabs[i];
            int column = i % perRow;
            int rowSize = Math.min(perRow, tabs.length - (i - column));
            int tabW = Math.max(1, (totalW - gap * (rowSize - 1)) / rowSize);
            int startX = (this.width - (tabW + gap) * rowSize + gap) / 2;
            Button tb = Button.builder(t.title(), btn -> switchTab(t))
                    .bounds(startX + column * (tabW + gap), startY + i / perRow * (TAB_H + gap), tabW, TAB_H)
                    .tooltip(Tooltip.create(t.title()))
                    .build();
            tb.active = (t != this.activeTab);
            this.addRenderableWidget(tb);
            this.pinnedWidgets.add(tb);
        }
        previewY = startY + Math.ceilDiv(tabs.length, perRow) * (TAB_H + gap) + 2;
        previewH = Math.min(54, viewportBottom() - previewY - 68);
        if (previewH < 36) previewH = 0;
        viewportTop = Math.min(viewportBottom(), previewY + previewH + 6);
        extraRows = 0;

        // 2. Build Active Tab Scrollable Controls
        int panelW = panelWidth = Math.clamp(this.width - 28, 1, 440);
        int leftX = (this.width - panelW) / 2;
        int colW = columnWidth = Math.max(1, (panelW - 8) / 2);
        singleColumn = colW < 166;
        int rightX = leftX + colW + 8;

        int cursorY = 4;
        cursorY = switch (this.activeTab) {
            case INTENDED -> buildIntendedTab(leftX, rightX, colW, panelW, cursorY);
            case TERRAIN -> buildTerrainTab(leftX, rightX, colW, panelW, cursorY);
            case CLIMATE -> buildClimateTab(leftX, rightX, colW, panelW, cursorY);
            case TREES -> buildTreesTab(leftX, rightX, colW, panelW, cursorY);
            case VILLAGES -> buildVillagesTab(leftX, rightX, colW, panelW, cursorY);
            case BIOMES -> buildBiomesTab(leftX, rightX, colW, panelW, cursorY);
            case COMPAT -> buildCompatTab(leftX, rightX, colW, panelW, cursorY);
        };
        this.contentHeight = cursorY + extraRows + 6;
        this.scrollOffset = Math.clamp(this.scrollOffset, 0, maxScroll());
        applyScrollPositions();

        // 3. Footer Buttons (Reset "Задумано", Cancel, Done)
        int footerY = this.height - 25;
        Component reset = Component.translatable("worldeditor.freshgenerator.reset_intended");
        int totalButtons = Math.clamp(this.width - 28, 3, 432);
        int btnW = Math.clamp((totalButtons - this.font.width(reset) - 10) / 2,
                Math.max(1, totalButtons / 5), totalButtons / 3);
        int resetW = totalButtons - 2 * btnW;
        int fx = (this.width - totalButtons - 12) / 2;

        this.resetFooterBtn = Button.builder(reset, btn -> {
                            this.builder.resetToIntended();
                            this.compatFeedback = null;
                            this.scrollOffset = 0;
                            this.rebuildWidgets();
                        })
                .bounds(fx, footerY, resetW, 20)
                .tooltip(Tooltip.create(Component.translatable("worldeditor.freshgenerator.reset_intended.tooltip")))
                .build();
        this.resetFooterBtn.active = !this.liveSnapshot.isIntendedDefault();
        this.addRenderableWidget(this.resetFooterBtn);
        this.pinnedWidgets.add(this.resetFooterBtn);

        Button cancelBtn = Button.builder(CommonComponents.GUI_CANCEL, btn -> this.cancelAndClose())
                .bounds(fx + resetW + 6, footerY, btnW, 20)
                .build();
        this.addRenderableWidget(cancelBtn);
        this.pinnedWidgets.add(cancelBtn);

        Button doneBtn = Button.builder(CommonComponents.GUI_DONE, btn -> this.saveAndClose())
                .bounds(fx + resetW + btnW + 12, footerY, btnW, 20)
                .build();
        this.addRenderableWidget(doneBtn);
        this.pinnedWidgets.add(doneBtn);
    }

    private <T extends AbstractWidget> T addScrolled(T widget, int baseY) {
        // Preserve the full-width search field and the three-part biome navigator.
        if (singleColumn && widget.getWidth() == columnWidth) {
            int left = (this.width - panelWidth) / 2;
            if (widget.getX() != left) extraRows += ROW_H + ROW_GAP;
            widget.setX(left);
            widget.setWidth(panelWidth);
        }
        this.scrolledWidgets.add(new ScrollWidget(widget, baseY + extraRows));
        this.addWidget(widget);
        return widget;
    }

    private void addLabel(Component text, int baseY, int color) {
        boolean first = true;
        for (FormattedCharSequence line : font.split(text, panelWidth)) {
            if (!first) extraRows += font.lineHeight + 2;
            this.sectionLabels.add(new SectionLabel(line, baseY + extraRows, color));
            first = false;
        }
    }

    static int tabColumns(int available, int labelWidth, int height, int count) {
        int fit = Math.max(1, (available + 2) / Math.max(56, labelWidth + 10));
        // Reserve room for keyboard focus, scrolling and the footer even with a large font.
        int maxRows = Math.max(1, (height - FOOTER_H - 90) / (TAB_H + 2));
        int rows = Math.min(maxRows, Math.ceilDiv(count, fit));
        return Math.ceilDiv(count, rows);
    }

    @Override
    protected void changeFocus(ComponentPath path) {
        super.changeFocus(path);
        for (ScrollWidget sw : this.scrolledWidgets) {
            if (sw.widget() != getFocused()) continue;
            int dy = sw.widget().getY() < viewportTop ? sw.widget().getY() - viewportTop
                    : Math.max(0, sw.widget().getBottom() - viewportBottom());
            scrollOffset = Math.clamp(scrollOffset + dy, 0, maxScroll());
            applyScrollPositions();
            break;
        }
    }

    private void applyScrollPositions() {
        for (ScrollWidget sw : this.scrolledWidgets) {
            sw.widget().setY(viewportTop + sw.baseY() - this.scrollOffset);
        }
    }

    // ---- Tab 1: "Задумано" (Preset & Overview) ----

    private int buildIntendedTab(int leftX, int rightX, int colW, int panelW, int y) {
        FreshWorldConfig c = this.liveSnapshot;
        boolean intended = c.isIntendedDefault();
        addLabel(Component.translatable(
                intended
                        ? "worldeditor.freshgenerator.intended.banner_default"
                        : "worldeditor.freshgenerator.intended.banner_custom",
                c.countOverrides()),
                y, intended ? 0xFF55FF99 : 0xFFFFCC55);
        y += 14;
        addLabel(Component.translatable("worldeditor.freshgenerator.intended.desc"), y, 0xFFCCCCCC);
        y += 16;

        // Live summary lines of active subsystems
        String terrainSummary = c.yieldTerrainToExternalMod()
                ? Component.translatable("worldeditor.freshgenerator.summary.terrain_yield").getString()
                : Component.translatable("worldeditor.freshgenerator.summary.terrain_fg",
                        c.mountainsEnabled() ? c.mountainScalePercent() : 0,
                        c.foothillScalePercent(),
                        c.surfaceFloodingBlocks() >= 0 ? "+" + c.surfaceFloodingBlocks() : String.valueOf(c.surfaceFloodingBlocks()))
                .getString();
        addLabel(Component.literal("• " + terrainSummary), y, 0xFFD8E6F3);
        y += 13;

        addLabel(Component.literal("• " + Component.translatable(
                "worldeditor.freshgenerator.summary.climate",
                formatSigned(c.temperatureOffset()),
                c.climateZoneScalePercent(),
                c.altitudeCoolingPercent(),
                c.snowLineOffsetBlocks() >= 0 ? "+" + c.snowLineOffsetBlocks() : String.valueOf(c.snowLineOffsetBlocks())).getString()),
                y, 0xFFD8E6F3);
        y += 13;

        addLabel(Component.literal("• " + Component.translatable(
                c.dynamicTreesEnabled()
                        ? "worldeditor.freshgenerator.summary.trees_on"
                        : "worldeditor.freshgenerator.summary.trees_off",
                c.treeHeightPercent()).getString()),
                y, 0xFFD8E6F3);
        y += 13;

        addLabel(Component.literal("• " + Component.translatable(
                c.yieldStructureSets() ? "worldeditor.freshgenerator.summary.villages_external"
                        : "worldeditor.freshgenerator.summary.villages",
                villageModeText(c.villageSizeMode()).getString(),
                c.villageFrequencyPercent(),
                c.geologyOresEnabled() ? "ON" : "OFF").getString()),
                y, 0xFFD8E6F3);
        y += 18;

        Button applyIntended = Button.builder(
                        Component.translatable("worldeditor.freshgenerator.intended.apply_btn"),
                        btn -> {
                            this.builder.resetToIntended();
                            this.compatFeedback = null;
                            this.rebuildWidgets();
                        })
                .bounds(leftX, 0, panelW, ROW_H)
                .tooltip(Tooltip.create(Component.translatable("worldeditor.freshgenerator.reset_intended.tooltip")))
                .build();
        applyIntended.active = !intended;
        addScrolled(applyIntended, y);
        y += ROW_H + ROW_GAP + 4;

        addLabel(Component.translatable("worldeditor.freshgenerator.intended.quick_jump"), y, 0xFFAAB8C5);
        y += 13;

        addScrolled(Button.builder(EditorTab.TERRAIN.title(), b -> switchTab(EditorTab.TERRAIN))
                .bounds(leftX, 0, colW, ROW_H).build(), y);
        addScrolled(Button.builder(EditorTab.CLIMATE.title(), b -> switchTab(EditorTab.CLIMATE))
                .bounds(rightX, 0, colW, ROW_H).build(), y);
        y += ROW_H + ROW_GAP;

        addScrolled(Button.builder(EditorTab.TREES.title(), b -> switchTab(EditorTab.TREES))
                .bounds(leftX, 0, colW, ROW_H).build(), y);
        addScrolled(Button.builder(EditorTab.VILLAGES.title(), b -> switchTab(EditorTab.VILLAGES))
                .bounds(rightX, 0, colW, ROW_H).build(), y);
        y += ROW_H + ROW_GAP;

        addScrolled(Button.builder(EditorTab.BIOMES.title(), b -> switchTab(EditorTab.BIOMES))
                .bounds(leftX, 0, colW, ROW_H).build(), y);
        addScrolled(Button.builder(EditorTab.COMPAT.title(), b -> switchTab(EditorTab.COMPAT))
                .bounds(rightX, 0, colW, ROW_H).build(), y);
        return y + ROW_H;
    }

    // ---- Tab 2: Relief & Water ----

    private int buildTerrainTab(int leftX, int rightX, int colW, int panelW, int y) {
        FreshWorldConfig c = this.liveSnapshot;
        if (c.yieldTerrainToExternalMod()) {
            addLabel(Component.translatable("worldeditor.freshgenerator.terrain.yield_warning"), y, 0xFFFFBB55);
            y += 14;
        }
        addScrolled(onOffButton(leftX, colW,
                "worldeditor.freshgenerator.terrain.mountains",
                "worldeditor.freshgenerator.terrain.mountains.tooltip",
                c.mountainsEnabled(),
                v -> { builder.mountainsEnabled(v); refreshSnapshot(); }), y);
        addScrolled(new IntSlider(rightX, colW,
                "worldeditor.freshgenerator.terrain.mountain_height", "%",
                FreshWorldConfig.MIN_MOUNTAIN_SCALE, FreshWorldConfig.MAX_MOUNTAIN_SCALE, 5,
                () -> liveSnapshot.mountainScalePercent(),
                v -> { builder.mountainScalePercent(v); refreshSnapshot(); },
                "worldeditor.freshgenerator.terrain.mountain_height.tooltip"), y);
        y += ROW_H + ROW_GAP;

        addScrolled(new IntSlider(leftX, colW,
                "worldeditor.freshgenerator.terrain.foothills", "%",
                FreshWorldConfig.MIN_FOOTHILL_SCALE, FreshWorldConfig.MAX_FOOTHILL_SCALE, 5,
                () -> liveSnapshot.foothillScalePercent(),
                v -> { builder.foothillScalePercent(v); refreshSnapshot(); },
                "worldeditor.freshgenerator.terrain.foothills.tooltip"), y);
        addScrolled(new IntSlider(rightX, colW,
                "worldeditor.freshgenerator.terrain.relief_contrast", "%",
                FreshWorldConfig.MIN_RELIEF_CONTRAST, FreshWorldConfig.MAX_RELIEF_CONTRAST, 5,
                () -> liveSnapshot.reliefContrastPercent(),
                v -> { builder.reliefContrastPercent(v); refreshSnapshot(); },
                "worldeditor.freshgenerator.terrain.relief_contrast.tooltip"), y);
        y += ROW_H + ROW_GAP;

        String blocksUnit = " " + Component.translatable("options.freshgenerator.blocks").getString();
        addScrolled(new SignedIntSlider(leftX, colW,
                "worldeditor.freshgenerator.terrain.flooding", blocksUnit,
                FreshWorldConfig.MIN_FLOODING_BLOCKS, FreshWorldConfig.MAX_FLOODING_BLOCKS, 1,
                () -> liveSnapshot.surfaceFloodingBlocks(),
                v -> { builder.surfaceFloodingBlocks(v); refreshSnapshot(); },
                "worldeditor.freshgenerator.terrain.flooding.tooltip"), y);
        addScrolled(onOffButton(rightX, colW,
                "worldeditor.freshgenerator.terrain.hydrology",
                "worldeditor.freshgenerator.terrain.hydrology.tooltip",
                c.hydrologyEnabled(),
                v -> { builder.hydrologyEnabled(v); refreshSnapshot(); }), y);
        y += ROW_H + ROW_GAP;

        addScrolled(onOffButton(leftX, panelW,
                "worldeditor.freshgenerator.terrain.soft_ceiling",
                "worldeditor.freshgenerator.terrain.soft_ceiling.tooltip",
                c.softTopCompression(),
                v -> { builder.softTopCompression(v); refreshSnapshot(); }), y);
        return y + ROW_H;
    }

    // ---- Tab 3: Climate XYZ ----

    private int buildClimateTab(int leftX, int rightX, int colW, int panelW, int y) {
        addScrolled(new DoubleSlider(leftX, colW,
                "worldeditor.freshgenerator.climate.temp_offset",
                FreshWorldConfig.MIN_TEMP_OFFSET, FreshWorldConfig.MAX_TEMP_OFFSET, 0.05,
                () -> liveSnapshot.temperatureOffset(),
                v -> { builder.temperatureOffset(v); refreshSnapshot(); },
                "worldeditor.freshgenerator.climate.temp_offset.tooltip"), y);
        addScrolled(new DoubleSlider(rightX, colW,
                "worldeditor.freshgenerator.climate.moisture_offset",
                FreshWorldConfig.MIN_MOISTURE_OFFSET, FreshWorldConfig.MAX_MOISTURE_OFFSET, 0.05,
                () -> liveSnapshot.moistureOffset(),
                v -> { builder.moistureOffset(v); refreshSnapshot(); },
                "worldeditor.freshgenerator.climate.moisture_offset.tooltip"), y);
        y += ROW_H + ROW_GAP;

        addScrolled(new IntSlider(leftX, panelW,
                "worldeditor.freshgenerator.climate.zone_scale", "%",
                FreshWorldConfig.MIN_CLIMATE_SCALE, FreshWorldConfig.MAX_CLIMATE_SCALE, 5,
                () -> liveSnapshot.climateZoneScalePercent(),
                v -> { builder.climateZoneScalePercent(v); refreshSnapshot(); },
                "worldeditor.freshgenerator.climate.zone_scale.tooltip"), y);
        y += ROW_H + ROW_GAP;

        addScrolled(new IntSlider(leftX, colW,
                "worldeditor.freshgenerator.climate.stretch_x", "%",
                FreshWorldConfig.MIN_CLIMATE_SCALE, FreshWorldConfig.MAX_CLIMATE_SCALE, 5,
                () -> liveSnapshot.climateStretchXPercent(),
                v -> { builder.climateStretchXPercent(v); refreshSnapshot(); },
                "worldeditor.freshgenerator.climate.stretch_x.tooltip"), y);
        addScrolled(new IntSlider(rightX, colW,
                "worldeditor.freshgenerator.climate.stretch_z", "%",
                FreshWorldConfig.MIN_CLIMATE_SCALE, FreshWorldConfig.MAX_CLIMATE_SCALE, 5,
                () -> liveSnapshot.climateStretchZPercent(),
                v -> { builder.climateStretchZPercent(v); refreshSnapshot(); },
                "worldeditor.freshgenerator.climate.stretch_z.tooltip"), y);
        y += ROW_H + ROW_GAP;

        String blocksUnit = " " + Component.translatable("options.freshgenerator.blocks").getString();
        addScrolled(new IntSlider(leftX, colW,
                "worldeditor.freshgenerator.climate.cooling_y", "%",
                FreshWorldConfig.MIN_COOLING_PERCENT, FreshWorldConfig.MAX_COOLING_PERCENT, 5,
                () -> liveSnapshot.altitudeCoolingPercent(),
                v -> { builder.altitudeCoolingPercent(v); refreshSnapshot(); },
                "worldeditor.freshgenerator.climate.cooling_y.tooltip"), y);
        addScrolled(new SignedIntSlider(rightX, colW,
                "worldeditor.freshgenerator.climate.snow_line", blocksUnit,
                FreshWorldConfig.MIN_SNOWLINE_OFFSET, FreshWorldConfig.MAX_SNOWLINE_OFFSET, 5,
                () -> liveSnapshot.snowLineOffsetBlocks(),
                v -> { builder.snowLineOffsetBlocks(v); refreshSnapshot(); },
                "worldeditor.freshgenerator.climate.snow_line.tooltip"), y);
        return y + ROW_H;
    }

    // ---- Tab 4: Trees & 12 Individual Species ----

    private int buildTreesTab(int leftX, int rightX, int colW, int panelW, int y) {
        FreshWorldConfig c = this.liveSnapshot;
        addScrolled(onOffButton(leftX, colW,
                "worldeditor.freshgenerator.trees.enabled",
                "worldeditor.freshgenerator.trees.enabled.tooltip",
                c.dynamicTreesEnabled(),
                v -> { builder.dynamicTreesEnabled(v); refreshSnapshot(); }), y);
        addScrolled(new IntSlider(rightX, colW,
                "worldeditor.freshgenerator.trees.height", "%",
                FreshWorldConfig.MIN_TREE_HEIGHT, FreshWorldConfig.MAX_TREE_HEIGHT, 5,
                () -> liveSnapshot.treeHeightPercent(),
                v -> { builder.treeHeightPercent(v); refreshSnapshot(); },
                "worldeditor.freshgenerator.trees.height.tooltip"), y);
        y += ROW_H + ROW_GAP;

        addScrolled(onOffButton(leftX, colW,
                "worldeditor.freshgenerator.trees.live_growth",
                "worldeditor.freshgenerator.trees.live_growth.tooltip",
                c.treeLiveGrowthEnabled(),
                v -> { builder.treeLiveGrowthEnabled(v); refreshSnapshot(); }), y);
        addScrolled(onOffButton(rightX, colW,
                "worldeditor.freshgenerator.trees.self_seeding",
                "worldeditor.freshgenerator.trees.self_seeding.tooltip",
                c.treeSelfSeedingEnabled(),
                v -> { builder.treeSelfSeedingEnabled(v); refreshSnapshot(); }), y);
        y += ROW_H + ROW_GAP + 4;

        addLabel(Component.translatable("worldeditor.freshgenerator.trees.species_header"), y, 0xFFAEE2A8);
        y += 13;

        addScrolled(Button.builder(
                Component.translatable("worldeditor.freshgenerator.trees.all_100"),
                b -> {
                    for (TreeSpecies sp : TreeSpecies.values()) builder.speciesPopulation(sp, 100);
                    this.rebuildWidgets();
                }).bounds(leftX, 0, colW, ROW_H).build(), y);
        addScrolled(Button.builder(
                Component.translatable("worldeditor.freshgenerator.trees.all_0"),
                b -> {
                    for (TreeSpecies sp : TreeSpecies.values()) builder.speciesPopulation(sp, 0);
                    this.rebuildWidgets();
                }).bounds(rightX, 0, colW, ROW_H).build(), y);
        y += ROW_H + ROW_GAP;

        TreeSpecies[] species = TreeSpecies.values();
        for (int i = 0; i < species.length; i += 2) {
            TreeSpecies leftSp = species[i];
            addScrolled(speciesSlider(leftX, colW, leftSp), y);
            if (i + 1 < species.length) {
                TreeSpecies rightSp = species[i + 1];
                addScrolled(speciesSlider(rightX, colW, rightSp), y);
            }
            y += ROW_H + ROW_GAP;
        }
        return y - ROW_GAP;
    }

    private IntSlider speciesSlider(int x, int w, TreeSpecies sp) {
        String key = "worldeditor.freshgenerator.species." + sp.id();
        return new IntSlider(x, w, key, "%",
                FreshWorldConfig.MIN_SPECIES_POPULATION, FreshWorldConfig.MAX_SPECIES_POPULATION, 5,
                () -> liveSnapshot.speciesPopulationPercent(sp),
                v -> { builder.speciesPopulation(sp, v); refreshSnapshot(); },
                "worldeditor.freshgenerator.trees.species_slider.tooltip");
    }

    // ---- Tab 5: Villages & Roads ----

    private int buildVillagesTab(int leftX, int rightX, int colW, int panelW, int y) {
        FreshWorldConfig c = this.liveSnapshot;
        CycleButton<VillageSizeMode> modeBtn = CycleButton.<VillageSizeMode>builder(FreshWorldEditorScreen::villageModeText, c.villageSizeMode())
                .withValues(VillageSizeMode.values())
                .withTooltip(m -> Tooltip.create(Component.translatable("worldeditor.freshgenerator.villages.size.tooltip")))
                .create(leftX, 0, colW, ROW_H,
                        Component.translatable("worldeditor.freshgenerator.villages.size"),
                        (btn, val) -> { builder.villageSizeMode(val); refreshSnapshot(); });
        addScrolled(modeBtn, y);

        IntSlider frequency = new IntSlider(rightX, colW,
                "worldeditor.freshgenerator.villages.frequency", "%",
                FreshWorldConfig.MIN_VILLAGE_FREQUENCY, FreshWorldConfig.MAX_VILLAGE_FREQUENCY, 5,
                () -> liveSnapshot.villageFrequencyPercent(),
                v -> { builder.villageFrequencyPercent(v); refreshSnapshot(); },
                c.yieldStructureSets() ? "worldeditor.freshgenerator.villages.frequency.external"
                        : "worldeditor.freshgenerator.villages.frequency.tooltip");
        frequency.active = !c.yieldStructureSets();
        addScrolled(frequency, y);
        y += ROW_H + ROW_GAP;

        addScrolled(onOffButton(leftX, colW,
                "worldeditor.freshgenerator.villages.roads",
                "worldeditor.freshgenerator.villages.roads.tooltip",
                c.villageRoadsEnabled(),
                v -> { builder.villageRoadsEnabled(v); refreshSnapshot(); }), y);
        addScrolled(onOffButton(rightX, colW,
                "worldeditor.freshgenerator.villages.details",
                "worldeditor.freshgenerator.villages.details.tooltip",
                c.villageDetailsEnabled(),
                v -> { builder.villageDetailsEnabled(v); refreshSnapshot(); }), y);
        return y + ROW_H;
    }

    private static Component villageModeText(VillageSizeMode mode) {
        return switch (mode) {
            case VANILLA -> Component.translatable("worldeditor.freshgenerator.villages.mode.vanilla");
            case COMPACT -> Component.translatable("worldeditor.freshgenerator.villages.mode.compact");
            case INTENDED -> Component.translatable("worldeditor.freshgenerator.villages.mode.intended");
            case METROPOLIS -> Component.translatable("worldeditor.freshgenerator.villages.mode.metropolis");
        };
    }

    // ---- Tab 6: Biomes, Per-Biome Decor & Ores ----

    private int buildBiomesTab(int leftX, int rightX, int colW, int panelW, int y) {
        FreshWorldConfig c = this.liveSnapshot;
        addScrolled(onOffButton(leftX, colW,
                "worldeditor.freshgenerator.biomes.geology_ores",
                "worldeditor.freshgenerator.biomes.geology_ores.tooltip",
                c.geologyOresEnabled(),
                v -> { builder.geologyOresEnabled(v); refreshSnapshot(); }), y);
        addScrolled(onOffButton(rightX, colW,
                "worldeditor.freshgenerator.biomes.snow_system",
                "worldeditor.freshgenerator.biomes.snow_system.tooltip",
                c.snowLineEnabled(),
                v -> { builder.snowLineEnabled(v); refreshSnapshot(); }), y);
        y += ROW_H + ROW_GAP;

        addScrolled(onOffButton(leftX, colW,
                "worldeditor.freshgenerator.biomes.fg_land",
                "worldeditor.freshgenerator.biomes.fg_land.tooltip",
                c.fgLandBiomesEnabled(),
                v -> { builder.fgLandBiomesEnabled(v); refreshSnapshot(); }), y);
        addScrolled(onOffButton(rightX, colW,
                "worldeditor.freshgenerator.biomes.fg_caves",
                "worldeditor.freshgenerator.biomes.fg_caves.tooltip",
                c.fgCaveBiomesEnabled(),
                v -> { builder.fgCaveBiomesEnabled(v); refreshSnapshot(); }), y);
        y += ROW_H + ROW_GAP;

        addScrolled(onOffButton(leftX, panelW,
                "worldeditor.freshgenerator.biomes.flowers",
                "worldeditor.freshgenerator.biomes.flowers.tooltip",
                c.flowersEnabled(),
                v -> { builder.flowersEnabled(v); refreshSnapshot(); }), y);
        y += ROW_H + ROW_GAP + 4;

        addLabel(Component.translatable("worldeditor.freshgenerator.biomes.decor_header"), y, 0xFFD9C98E);
        y += 13;

        EditBox searchBox = new EditBox(this.font, leftX, 0, panelW, ROW_H,
                Component.translatable("worldeditor.freshgenerator.biomes.search"));
        searchBox.setHint(Component.translatable("worldeditor.freshgenerator.biomes.search_hint"));
        searchBox.setValue(this.biomeFilterQuery);
        searchBox.setResponder(q -> {
            this.biomeFilterQuery = q;
            applyBiomeFilter();
            refreshDecorControlsInPlace();
        });
        addScrolled(searchBox, y);
        y += ROW_H + ROW_GAP;

        applyBiomeFilter();
        int navW = 24;
        int centerW = panelW - (navW + 4) * 2;
        addScrolled(Button.builder(Component.literal("<"), b -> {
            if (!filteredBiomes.isEmpty()) {
                selectedBiomeIndex = Math.floorMod(selectedBiomeIndex - 1, filteredBiomes.size());
                refreshDecorControlsInPlace();
            }
        }).bounds(leftX, 0, navW, ROW_H).build(), y);

        this.biomeCycleBtn = Button.builder(CommonComponents.EMPTY, b -> {
            if (!filteredBiomes.isEmpty()) {
                selectedBiomeIndex = (selectedBiomeIndex + 1) % filteredBiomes.size();
                refreshDecorControlsInPlace();
            }
        }).bounds(leftX + navW + 4, 0, centerW, ROW_H).build();
        addScrolled(this.biomeCycleBtn, y);

        addScrolled(Button.builder(Component.literal(">"), b -> {
            if (!filteredBiomes.isEmpty()) {
                selectedBiomeIndex = (selectedBiomeIndex + 1) % filteredBiomes.size();
                refreshDecorControlsInPlace();
            }
        }).bounds(leftX + navW + 4 + centerW + 4, 0, navW, ROW_H).build(), y);
        y += ROW_H + ROW_GAP;

        DecorCategory[] cats = DecorCategory.values();
        for (int i = 0; i < cats.length; i += 2) {
            DecorCategory c1 = cats[i];
            Button b1 = makeDecorCategoryButton(leftX, colW, c1);
            this.decorToggleButtons.add(b1);
            addScrolled(b1, y);

            if (i + 1 < cats.length) {
                DecorCategory c2 = cats[i + 1];
                Button b2 = makeDecorCategoryButton(rightX, colW, c2);
                this.decorToggleButtons.add(b2);
                addScrolled(b2, y);
            }
            y += ROW_H + ROW_GAP;
        }

        addScrolled(Button.builder(
                Component.translatable("worldeditor.freshgenerator.biomes.enable_biome_all"),
                b -> {
                    String bid = currentBiomeId();
                    for (DecorCategory cat : DecorCategory.values()) builder.setDecorEnabled(bid, cat, true);
                    refreshSnapshot();
                    refreshDecorControlsInPlace();
                }).bounds(leftX, 0, colW, ROW_H).build(), y);

        addScrolled(Button.builder(
                Component.translatable("worldeditor.freshgenerator.biomes.clear_all_disabled"),
                b -> {
                    builder.clearAllDisabledDecor();
                    refreshSnapshot();
                    refreshDecorControlsInPlace();
                }).bounds(rightX, 0, colW, ROW_H).build(), y);

        refreshDecorControlsInPlace();
        return y + ROW_H;
    }

    private void applyBiomeFilter() {
        String q = this.biomeFilterQuery == null ? "" : this.biomeFilterQuery.trim().toLowerCase(Locale.ROOT);
        String prevId = !filteredBiomes.isEmpty() && selectedBiomeIndex >= 0 && selectedBiomeIndex < filteredBiomes.size()
                ? filteredBiomes.get(selectedBiomeIndex).id()
                : "*";
        if (q.isEmpty()) {
            this.filteredBiomes = this.allBiomes;
        } else {
            List<BiomeChoice> matches = new ArrayList<>();
            for (BiomeChoice bc : this.allBiomes) {
                if (bc.searchKey().contains(q)) matches.add(bc);
            }
            this.filteredBiomes = matches.isEmpty() ? List.of(this.allBiomes.get(0)) : List.copyOf(matches);
        }
        int idx = 0;
        for (int i = 0; i < filteredBiomes.size(); i++) {
            if (filteredBiomes.get(i).id().equals(prevId)) {
                idx = i;
                break;
            }
        }
        this.selectedBiomeIndex = idx;
    }

    private String currentBiomeId() {
        if (filteredBiomes.isEmpty()) return "*";
        return filteredBiomes.get(Math.clamp(selectedBiomeIndex, 0, filteredBiomes.size() - 1)).id();
    }

    private Button makeDecorCategoryButton(int x, int w, DecorCategory cat) {
        String tooltipKey = "worldeditor.freshgenerator.decor." + cat.name().toLowerCase(Locale.ROOT) + ".tooltip";
        return Button.builder(CommonComponents.EMPTY, btn -> {
            String bid = currentBiomeId();
            int ownMask = liveSnapshot.ownDisabledDecorMask(bid);
            boolean currentlyOwnEnabled = (ownMask & cat.bit()) == 0;
            builder.setDecorEnabled(bid, cat, !currentlyOwnEnabled);
            refreshSnapshot();
            refreshDecorControlsInPlace();
        }).bounds(x, 0, w, ROW_H)
          .tooltip(Tooltip.create(Component.translatable(tooltipKey)))
          .build();
    }

    private void refreshDecorControlsInPlace() {
        if (this.biomeCycleBtn != null && !filteredBiomes.isEmpty()) {
            BiomeChoice bc = filteredBiomes.get(Math.clamp(selectedBiomeIndex, 0, filteredBiomes.size() - 1));
            int disabledCount = Integer.bitCount(liveSnapshot.disabledDecorMask(bc.id()));
            String badge = disabledCount > 0 ? " [-" + disabledCount + "]" : "";
            this.biomeCycleBtn.setMessage(Component.literal(
                    "(" + (selectedBiomeIndex + 1) + "/" + filteredBiomes.size() + ") " + bc.displayLabel() + badge));
        }
        String bid = currentBiomeId();
        int ownMask = liveSnapshot.ownDisabledDecorMask(bid);
        int globalMask = "*".equals(bid) ? 0 : liveSnapshot.ownDisabledDecorMask("*");
        DecorCategory[] cats = DecorCategory.values();
        for (int i = 0; i < decorToggleButtons.size() && i < cats.length; i++) {
            DecorCategory cat = cats[i];
            boolean ownDisabled = (ownMask & cat.bit()) != 0;
            boolean globallyDisabled = (globalMask & cat.bit()) != 0;
            Component catName = Component.translatable("worldeditor.freshgenerator.decor." + cat.name().toLowerCase(Locale.ROOT));
            Component stateText;
            if (ownDisabled) {
                stateText = Component.literal("§c" + CommonComponents.OPTION_OFF.getString());
            } else if (globallyDisabled) {
                stateText = Component.translatable("worldeditor.freshgenerator.decor.off_global");
            } else {
                stateText = Component.literal("§a" + CommonComponents.OPTION_ON.getString());
            }
            decorToggleButtons.get(i).setMessage(Component.empty().append(catName).append(": ").append(stateText));
        }
    }

    // ---- Tab 7: Compatibility ----

    private int buildCompatTab(int leftX, int rightX, int colW, int panelW, int y) {
        FreshWorldConfig c = this.liveSnapshot;
        addLabel(Component.translatable("worldeditor.freshgenerator.compat.detected_count", detectedMods.size()),
                y, detectedMods.isEmpty() ? 0xFFAAB8C5 : 0xFF7EE2B8);
        y += 14;

        Button autoBtn = Button.builder(
                        Component.translatable("worldeditor.freshgenerator.compat.autoconfig"),
                        b -> {
                            int changed = ModCompatDetector.applyRecommended(this.builder, this.detectedMods);
                            this.compatFeedback = Component.translatable(
                                    changed > 0
                                            ? "worldeditor.freshgenerator.compat.autoconfig_done"
                                            : "worldeditor.freshgenerator.compat.autoconfig_noop",
                                    changed);
                            this.rebuildWidgets();
                        })
                .bounds(leftX, 0, panelW, ROW_H)
                .tooltip(Tooltip.create(Component.translatable("worldeditor.freshgenerator.compat.autoconfig.tooltip")))
                .build();
        addScrolled(autoBtn, y);
        y += ROW_H + ROW_GAP;

        if (this.compatFeedback != null) {
            addLabel(this.compatFeedback, y, 0xFF88FFAA);
            y += 14;
        }

        addScrolled(onOffButton(leftX, colW,
                "worldeditor.freshgenerator.compat.yield_terrain",
                "worldeditor.freshgenerator.compat.yield_terrain.tooltip",
                c.yieldTerrainToExternalMod(),
                v -> { builder.yieldTerrainToExternalMod(v); compatFeedback = null; rebuildWidgets(); }), y);
        addScrolled(onOffButton(rightX, colW,
                "worldeditor.freshgenerator.compat.living_on_foreign",
                "worldeditor.freshgenerator.compat.living_on_foreign.tooltip",
                c.allowLivingSystemsOnForeignTerrain(),
                v -> { builder.allowLivingSystemsOnForeignTerrain(v); compatFeedback = null; rebuildWidgets(); }), y);
        y += ROW_H + ROW_GAP;

        addScrolled(onOffButton(leftX, colW,
                "worldeditor.freshgenerator.compat.terrablender",
                "worldeditor.freshgenerator.compat.terrablender.tooltip",
                c.terraBlenderCompatEnabled(),
                v -> { builder.terraBlenderCompatEnabled(v); compatFeedback = null; rebuildWidgets(); }), y);
        addScrolled(onOffButton(rightX, colW,
                "worldeditor.freshgenerator.compat.yield_structures",
                "worldeditor.freshgenerator.compat.yield_structures.tooltip",
                c.yieldStructureSets(),
                v -> { builder.yieldStructureSets(v); compatFeedback = null; rebuildWidgets(); }), y);
        y += ROW_H + ROW_GAP + 4;

        addLabel(Component.translatable("worldeditor.freshgenerator.compat.list_header"), y, 0xFFAEC6DE);
        y += 13;

        if (detectedMods.isEmpty()) {
            addLabel(Component.translatable("worldeditor.freshgenerator.compat.none_detected"), y, 0xFF999999);
            y += 14;
        } else {
            for (ModCompatDetector.DetectedMod dm : detectedMods) {
                String status = ModCompatDetector.status(dm, c, detectedMods);
                String line = "• " + dm.displayName() + " (" + dm.version() + ") — "
                        + Component.translatable("worldeditor.freshgenerator.compat.status." + status).getString();
                int color = switch (status) {
                    case "tb_missing", "tb_off", "tree_overlap", "snow_overlap" -> 0xFFFFCC66;
                    default -> 0xFFD8E6F3;
                };
                addLabel(Component.literal(line), y, color);
                y += 13;
            }
        }
        return y;
    }

    // ---- Shared Widget Builders ----

    private CycleButton<Boolean> onOffButton(
            int x, int w, String labelKey, String tooltipKey, boolean initial, java.util.function.Consumer<Boolean> onChange) {
        return CycleButton.onOffBuilder(initial)
                .withTooltip(v -> Tooltip.create(Component.translatable(tooltipKey)))
                .create(x, 0, w, ROW_H,
                        Component.translatable(labelKey),
                        (btn, val) -> onChange.accept(val));
    }

    private void cancelAndClose() {
        if (this.minecraft != null) {
            this.minecraft.setScreenAndShow(this.parent);
        }
    }

    private void saveAndClose() {
        FreshWorldConfig built = this.builder.build();
        FreshWorldConfig previous = FreshWorldUiBridge.getConfig(this.uiState);
        boolean syncDim = built.yieldTerrainToExternalMod() != previous.yieldTerrainToExternalMod()
                || built.yieldTerrainToExternalMod();
        FreshWorldUiBridge.setConfig(this.uiState, built, syncDim);
        if (this.minecraft != null) {
            this.minecraft.setScreenAndShow(this.parent);
        }
    }

    @Override
    public void onClose() {
        this.saveAndClose();
    }

    // ---- Input & Scrolling ----

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        int max = maxScroll();
        if (max > 0 && mouseY >= viewportTop && mouseY <= viewportBottom()) {
            this.scrollOffset = Math.clamp(this.scrollOffset - (int) Math.round(scrollY * 22.0), 0, max);
            applyScrollPositions();
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        int vBottom = viewportBottom();
        int max = maxScroll();
        if (max > 0 && event.isLeftMouse()) {
            int barX = scrollbarX();
            if (event.x() >= barX - 2 && event.x() <= barX + 8 && event.y() >= viewportTop && event.y() <= vBottom) {
                this.draggingScrollbar = true;
                updateScrollFromMouseY(event.y());
                return true;
            }
        }
        if (event.y() < viewportTop || event.y() > vBottom) {
            for (AbstractWidget pinned : this.pinnedWidgets) {
                if (pinned.mouseClicked(event, doubleClick)) {
                    this.setFocused(pinned);
                    if (event.isLeftMouse()) this.setDragging(true);
                    return true;
                }
            }
            return false;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        if (this.draggingScrollbar) {
            updateScrollFromMouseY(event.y());
            return true;
        }
        return super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        this.draggingScrollbar = false;
        return super.mouseReleased(event);
    }

    private int scrollbarX() {
        int panelW = Math.min(this.width - 28, 440);
        return (this.width + panelW) / 2 + 6;
    }

    private void updateScrollFromMouseY(double mouseY) {
        int max = maxScroll();
        if (max <= 0) return;
        int vh = Math.max(1, viewportBottom() - viewportTop);
        double norm = Math.clamp((mouseY - viewportTop) / (double) vh, 0.0, 1.0);
        this.scrollOffset = (int) Math.round(norm * max);
        applyScrollPositions();
    }

    // ---- Rendering (Header + Live 2D World Cross-Section + Scissor Viewport) ----

    @Override
    public void extractRenderState(GuiGraphicsExtractor g) {
        super.extractRenderState(g);

        // Title & Preset Status Badge
        boolean intended = this.liveSnapshot.isIntendedDefault();
        Component badge = intended
                ? Component.translatable("worldeditor.freshgenerator.badge.intended")
                : Component.translatable("worldeditor.freshgenerator.badge.custom", this.liveSnapshot.countOverrides());
        int badgeW = this.font.width(badge);
        int titleSpace = Math.max(0, this.width - badgeW - 30);
        g.text(font, font.plainSubstrByWidth(title.getString(), titleSpace), 12, HEADER_TOP, 0xFFFFFFFF);
        g.text(this.font, badge, this.width - badgeW - 12, HEADER_TOP, intended ? 0xFF55FF99 : 0xFFFFCC55);

        // Active Tab Accent Line
        EditorTab[] tabs = EditorTab.values();
        for (int i = 0; i < tabs.length && i < this.pinnedWidgets.size(); i++) {
            if (tabs[i] == this.activeTab) {
                AbstractWidget tb = this.pinnedWidgets.get(i);
                g.fill(tb.getX(), tb.getBottom() - 2, tb.getRight(), tb.getBottom(), 0xFF55FF99);
            }
        }

        // Live 2D Cross-Section Preview
        if (previewH > 0) drawCrossSectionPreview(g);

        // Scissor-clipped Scrollable Controls & Section Labels
        int vBottom = viewportBottom();
        if (vBottom <= viewportTop || width <= 0) return;
        g.fill(0, viewportTop - 1, this.width, viewportTop, 0x44FFFFFF);
        g.fill(0, vBottom, this.width, vBottom + 1, 0x44FFFFFF);

        g.enableScissor(0, viewportTop, this.width, vBottom);
        for (SectionLabel lbl : this.sectionLabels) {
            int ly = viewportTop + lbl.baseY() - this.scrollOffset;
            if (ly + 10 >= viewportTop && ly <= vBottom) {
                int panelW = Math.min(this.width - 28, 440);
                int leftX = (this.width - panelW) / 2;
                g.text(this.font, lbl.text(), leftX, ly, lbl.color());
            }
        }
        boolean mouseInsideViewport = g.mouseY() >= viewportTop && g.mouseY() <= vBottom;
        if (mouseInsideViewport) {
            renderScrolledWidgets(g);
        } else {
            g.extractWithoutMouse(() -> renderScrolledWidgets(g));
        }
        g.disableScissor();

        // Scrollbar Track & Thumb
        int max = maxScroll();
        if (max > 0) {
            int vh = vBottom - viewportTop;
            int bx = scrollbarX();
            g.fill(bx, viewportTop, bx + 4, vBottom, 0x55000000);
            int thumbH = Math.max(18, (int) Math.round(vh * (vh / (double) this.contentHeight)));
            int thumbY = viewportTop + (int) Math.round((vh - thumbH) * (this.scrollOffset / (double) max));
            g.fill(bx, thumbY, bx + 4, thumbY + thumbH, 0xCC99BBDD);
        }
    }

    private void renderScrolledWidgets(GuiGraphicsExtractor g) {
        int vBottom = viewportBottom();
        for (ScrollWidget sw : this.scrolledWidgets) {
            AbstractWidget w = sw.widget();
            if (w.getBottom() > viewportTop && w.getY() < vBottom) {
                w.extractRenderState(g);
            }
        }
    }

    public static String externalPreviewSubtitleKey(FreshWorldConfig c) {
        return c != null && c.allowLivingSystemsOnForeignTerrain() && c.dynamicTreesEnabled()
                ? "worldeditor.freshgenerator.preview.external_living_on"
                : "worldeditor.freshgenerator.preview.external_living_off";
    }

    private void drawCrossSectionPreview(GuiGraphicsExtractor g) {
        int pw = Math.min(this.width - 24, 620);
        int px = (this.width - pw) / 2;
        int py = previewY;
        int ph = previewH;

        FreshWorldConfig c = this.liveSnapshot;
        // Sky gradient driven subtly by global temperature offset
        int skyTop = c.temperatureOffset() > 0.15 ? 0xFF28486B
                : (c.temperatureOffset() < -0.15 ? 0xFF1E3352 : 0xFF223E63);
        int skyBot = c.temperatureOffset() > 0.15 ? 0xFF6B93B5
                : (c.temperatureOffset() < -0.15 ? 0xFF5A7F9E : 0xFF5D87AD);
        g.fillGradient(px, py, px + pw, py + ph, skyTop, skyBot);

        int innerX0 = px + 2;
        int innerW = pw - 4;
        int innerY0 = py + 3;
        int innerH = ph - 6;

        // Map world Y [20..325] -> screen Y
        int seaScreenY = worldYToScreen(63.0, innerY0, innerH);
        int ceilScreenY = worldYToScreen(319.0, innerY0, innerH);

        // Dashed Y=319 build ceiling reference
        for (int dx = 0; dx < innerW; dx += 8) {
            g.horizontalLine(innerX0 + dx, Math.min(innerX0 + innerW - 1, innerX0 + dx + 3), ceilScreenY, 0x55FFDD88);
        }

        // Sea water level at Y = 63 (never moves!)
        g.fill(innerX0, seaScreenY, innerX0 + innerW, py + ph - 1, 0xAA1F5F99);
        g.horizontalLine(innerX0, innerX0 + innerW - 1, seaScreenY, 0xCC55B6FF);

        if (c.yieldTerrainToExternalMod()) {
            g.fill(px + 1, py + 1, px + pw - 1, py + ph - 1, 0x88101822);
            var title = font.split(Component.translatable("worldeditor.freshgenerator.preview.external_terrain"), pw - 8);
            var subtitle = font.split(Component.translatable(externalPreviewSubtitleKey(c)), pw - 8);
            int lineY = py + (ph - (title.size() + subtitle.size()) * font.lineHeight) / 2;
            for (var line : title) {
                g.text(font, line, px + (pw - font.width(line)) / 2, lineY, 0xFFFFCC66);
                lineY += font.lineHeight;
            }
            for (var line : subtitle) {
                g.text(font, line, px + (pw - font.width(line)) / 2, lineY, 0xFF88EEAA);
                lineY += font.lineHeight;
            }
            g.outline(px, py, pw, ph, 0xFF5A738E);
            return;
        }

        // Terrain cross-section columns
        int step = 2;
        for (int dx = 0; dx < innerW; dx += step) {
            double nx = dx / (double) Math.max(1, innerW - 1);
            double worldY = c.previewTerrainY(nx);
            // Carve subtle river notch in the midlands when hydrologyEnabled is on
            if (c.hydrologyEnabled() && nx > 0.34 && nx < 0.39) {
                double r = 1.0 - Math.abs(nx - 0.365) / 0.025;
                worldY = Math.min(worldY, Math.max(59.0, worldY - 8.5 * r));
            }
            double snowY = c.previewSnowLineY(nx);
            int topSy = worldYToScreen(worldY, innerY0, innerH);
            int xEnd = Math.min(innerX0 + innerW, innerX0 + dx + step);

            if (c.hydrologyEnabled() && nx > 0.345 && nx < 0.385 && topSy > seaScreenY - 2) {
                g.fill(innerX0 + dx, Math.min(topSy, seaScreenY), xEnd, topSy + 2, 0xCC3399EE);
            }

            // Deep rock fill
            g.fill(innerX0 + dx, topSy, xEnd, py + ph - 1, 0xFF4C525C);
            // Cap color: underwater sand/silt, snow cap, alpine rock, or biome grass tint
            int capColor;
            if (worldY < 63.0) {
                capColor = 0xFF8C8265;
            } else if (c.snowLineEnabled() && worldY >= snowY) {
                capColor = 0xFFF2F7FF;
            } else if (worldY >= 175.0) {
                capColor = 0xFF7B828C;
            } else {
                capColor = c.temperatureOffset() > 0.20 ? 0xFF7FA64B
                        : (c.temperatureOffset() < -0.20 ? 0xFF53866E : 0xFF599E4C);
            }
            g.fill(innerX0 + dx, topSy, xEnd, Math.min(py + ph - 1, topSy + 3), capColor);
        }

        // Dynamic tree silhouettes scaled by treeHeightPercent
        if (c.dynamicTreesEnabled()) {
            double[] treeSpots = {0.23, 0.28, 0.44, 0.50};
            for (double tx : treeSpots) {
                double ty = c.previewTerrainY(tx);
                double snowY = c.previewSnowLineY(tx);
                if (ty >= 63.5 && (!c.snowLineEnabled() || ty < snowY - 6.0)) {
                    int sx = innerX0 + (int) Math.round(tx * (innerW - 1));
                    int sy = worldYToScreen(ty, innerY0, innerH);
                    int th = Math.max(3, (int) Math.round(5.0 * c.treeHeightScale()));
                    g.fill(sx, sy - th, sx + 1, sy, 0xFF5A3E24);
                    g.fill(sx - 2, sy - th - 2, sx + 3, sy - th + 1, 0xFF2E7D32);
                }
            }
        }

        // Village & road marker on lowland bench
        if (c.villageGridEnabled()) {
            double vx = 0.31;
            double vy = c.previewTerrainY(vx);
            if (vy >= 63.0) {
                int sx = innerX0 + (int) Math.round(vx * (innerW - 1));
                int sy = worldYToScreen(vy, innerY0, innerH);
                int houseCount = switch (c.villageSizeMode()) {
                    case VANILLA, COMPACT -> 1;
                    case INTENDED -> 2;
                    case METROPOLIS -> 3;
                };
                for (int h = 0; h < houseCount; h++) {
                    int hx = sx + h * 5;
                    g.fill(hx, sy - 3, hx + 3, sy, 0xFFD2A679);
                    g.fill(hx - 1, sy - 4, hx + 4, sy - 3, 0xFF8D4925);
                }
                if (c.villageRoadsEnabled()) {
                    g.horizontalLine(sx - 6, sx + houseCount * 5 + 3, sy, 0xFFC2B280);
                }
            }
        }

        // Compact legend labels inside preview corners
        g.text(this.font, "Y=319", innerX0 + 3, ceilScreenY + 2, 0xAAFFDD88, false);
        g.text(this.font, "Y=63", innerX0 + 3, Math.max(innerY0 + 10, seaScreenY - 9), 0xAA88D4FF, false);
        g.outline(px, py, pw, ph, 0xFF5A738E);
    }

    private static int worldYToScreen(double worldY, int top, int height) {
        double norm = Math.clamp((worldY - 24.0) / (326.0 - 24.0), 0.0, 1.0);
        return top + height - 1 - (int) Math.round(norm * (height - 1));
    }

    private static String formatSigned(double val) {
        if (Math.abs(val) < 1e-4) return "0.00";
        return String.format(Locale.ROOT, "%+.2f", val);
    }

    // ---- Sliders ----

    private static final class IntSlider extends AbstractSliderButton {
        private final String key;
        private final String suffix;
        private final int min;
        private final int max;
        private final int step;
        private final IntConsumer setter;

        IntSlider(int x, int w, String key, String suffix, int min, int max, int step,
                  IntSupplier getter, IntConsumer setter, String tooltipKey) {
            super(x, 0, w, ROW_H, CommonComponents.EMPTY, toNorm(getter.getAsInt(), min, max));
            this.key = key;
            this.suffix = suffix;
            this.min = min;
            this.max = max;
            this.step = step;
            this.setter = setter;
            if (tooltipKey != null) {
                this.setTooltip(Tooltip.create(Component.translatable(tooltipKey)));
            }
            updateMessage();
        }

        private static double toNorm(int v, int min, int max) {
            if (max <= min) return 0.0;
            return Math.clamp((v - min) / (double) (max - min), 0.0, 1.0);
        }

        private int current() {
            int raw = min + (int) Math.round(this.value * (max - min));
            int snapped = min + Math.round((raw - min) / (float) step) * step;
            return Math.clamp(snapped, min, max);
        }

        @Override
        protected void updateMessage() {
            this.setMessage(Component.translatable(key).append(": ").append(current() + suffix));
        }

        @Override
        protected void applyValue() {
            int v = current();
            this.value = toNorm(v, min, max);
            setter.accept(v);
        }
    }

    private static final class SignedIntSlider extends AbstractSliderButton {
        private final String key;
        private final String suffix;
        private final int min;
        private final int max;
        private final int step;
        private final IntConsumer setter;

        SignedIntSlider(int x, int w, String key, String suffix, int min, int max, int step,
                        IntSupplier getter, IntConsumer setter, String tooltipKey) {
            super(x, 0, w, ROW_H, CommonComponents.EMPTY, toNorm(getter.getAsInt(), min, max));
            this.key = key;
            this.suffix = suffix;
            this.min = min;
            this.max = max;
            this.step = step;
            this.setter = setter;
            if (tooltipKey != null) {
                this.setTooltip(Tooltip.create(Component.translatable(tooltipKey)));
            }
            updateMessage();
        }

        private static double toNorm(int v, int min, int max) {
            if (max <= min) return 0.0;
            return Math.clamp((v - min) / (double) (max - min), 0.0, 1.0);
        }

        private int current() {
            int raw = min + (int) Math.round(this.value * (max - min));
            int snapped = min + Math.round((raw - min) / (float) step) * step;
            return Math.clamp(snapped, min, max);
        }

        @Override
        protected void updateMessage() {
            int v = current();
            String num = v > 0 ? "+" + v : String.valueOf(v);
            this.setMessage(Component.translatable(key).append(": ").append(num + suffix));
        }

        @Override
        protected void applyValue() {
            int v = current();
            this.value = toNorm(v, min, max);
            setter.accept(v);
        }
    }

    private static final class DoubleSlider extends AbstractSliderButton {
        private final String key;
        private final double min;
        private final double max;
        private final double step;
        private final DoubleConsumer setter;

        DoubleSlider(int x, int w, String key, double min, double max, double step,
                     DoubleSupplier getter, DoubleConsumer setter, String tooltipKey) {
            super(x, 0, w, ROW_H, CommonComponents.EMPTY, toNorm(getter.getAsDouble(), min, max));
            this.key = key;
            this.min = min;
            this.max = max;
            this.step = step;
            this.setter = setter;
            if (tooltipKey != null) {
                this.setTooltip(Tooltip.create(Component.translatable(tooltipKey)));
            }
            updateMessage();
        }

        private static double toNorm(double v, double min, double max) {
            if (max <= min) return 0.0;
            return Math.clamp((v - min) / (max - min), 0.0, 1.0);
        }

        private double current() {
            double raw = min + this.value * (max - min);
            double snapped = Math.round(raw / step) * step;
            if (Math.abs(snapped) < 1e-6) snapped = 0.0;
            return Math.clamp(snapped, min, max);
        }

        @Override
        protected void updateMessage() {
            this.setMessage(Component.translatable(key).append(": ").append(formatSigned(current())));
        }

        @Override
        protected void applyValue() {
            double v = current();
            this.value = toNorm(v, min, max);
            setter.accept(v);
        }
    }
}
