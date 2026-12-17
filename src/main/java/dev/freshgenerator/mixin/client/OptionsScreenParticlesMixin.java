package dev.freshgenerator.mixin.client;

import dev.freshgenerator.client.FreshParticlesScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.layouts.GridLayout;
import net.minecraft.client.gui.layouts.LayoutElement;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** Adds the FreshGenerator particles & weather settings button directly into Minecraft's Options screen. */
@Mixin(OptionsScreen.class)
abstract class OptionsScreenParticlesMixin {
    @ModifyArg(
            method = "init",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/layouts/HeaderAndFooterLayout;addToContents(Lnet/minecraft/client/gui/layouts/LayoutElement;)Lnet/minecraft/client/gui/layouts/LayoutElement;"
            ),
            index = 0
    )
    private LayoutElement freshgenerator$addParticlesButton(LayoutElement contents) {
        if (contents instanceof GridLayout grid) {
            int[] count = {0};
            grid.visitChildren(child -> count[0]++);
            int row = count[0] / 2;
            int col = count[0] % 2;
            Screen self = (Screen) (Object) this;
            Button button = Button.builder(
                    Component.translatable("options.freshgenerator.particles"),
                    b -> Minecraft.getInstance().setScreenAndShow(new FreshParticlesScreen(self))
            ).width(150).build();
            grid.addChild(button, row, col);
        }
        return contents;
    }
}
