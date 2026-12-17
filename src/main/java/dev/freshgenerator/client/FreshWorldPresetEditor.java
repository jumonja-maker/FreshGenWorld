package dev.freshgenerator.client;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.gui.screens.worldselection.PresetEditor;
import net.minecraft.client.gui.screens.worldselection.WorldCreationContext;

/**
 * {@link PresetEditor} bound to {@code minecraft:normal} ({@code FreshGenWorld}) so the
 * standard "Настроить" / "Customize" button in {@link CreateWorldScreen} opens {@link FreshWorldEditorScreen}.
 */
public final class FreshWorldPresetEditor implements PresetEditor {
    public static final FreshWorldPresetEditor INSTANCE = new FreshWorldPresetEditor();

    private FreshWorldPresetEditor() { }

    @Override
    public Screen createEditScreen(CreateWorldScreen parent, WorldCreationContext context) {
        return new FreshWorldEditorScreen(parent, parent.getUiState());
    }
}
