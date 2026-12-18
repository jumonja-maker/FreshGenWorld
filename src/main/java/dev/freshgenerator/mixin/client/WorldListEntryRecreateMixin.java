package dev.freshgenerator.mixin.client;

import dev.freshgenerator.client.FreshWorldUiBridge;
import it.unimi.dsi.fastutil.booleans.BooleanConsumer;
import net.minecraft.client.gui.screens.worldselection.WorldSelectionList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * Clears pending Recreate world-config transfer immediately if the user cancels the
 * experimental-world confirmation dialog during {@code WorldListEntry.recreateWorld()}.
 */
@Mixin(WorldSelectionList.WorldListEntry.class)
abstract class WorldListEntryRecreateMixin {
    @ModifyArg(
            method = "recreateWorld",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/screens/ConfirmScreen;<init>(Lit/unimi/dsi/fastutil/booleans/BooleanConsumer;Lnet/minecraft/network/chat/Component;Lnet/minecraft/network/chat/Component;Lnet/minecraft/network/chat/Component;Lnet/minecraft/network/chat/Component;)V"
            ),
            index = 0
    )
    private BooleanConsumer freshgenerator$clearPendingOnRecreateCancel(BooleanConsumer original) {
        return confirmed -> {
            if (!confirmed) {
                FreshWorldUiBridge.RecreateTransfer.clear();
            }
            original.accept(confirmed);
        };
    }
}
