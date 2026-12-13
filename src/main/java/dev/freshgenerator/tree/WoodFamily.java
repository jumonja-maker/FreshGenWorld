package dev.freshgenerator.tree;

import dev.freshgenerator.core.tree.TreeSpecies;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import java.util.Locale;

/** Block identities for wood. Scots pine shares spruce bark, but has its own species on the soil. */
public enum WoodFamily {
    OAK(Blocks.OAK_LOG, Blocks.STRIPPED_OAK_LOG, Blocks.OAK_LEAVES),
    DARK_OAK(Blocks.DARK_OAK_LOG, Blocks.STRIPPED_DARK_OAK_LOG, Blocks.DARK_OAK_LEAVES),
    BIRCH(Blocks.BIRCH_LOG, Blocks.STRIPPED_BIRCH_LOG, Blocks.BIRCH_LEAVES),
    POPLAR(Blocks.POPLAR_LOG, Blocks.STRIPPED_POPLAR_LOG, Blocks.YELLOW_POPLAR_LEAVES),
    SPRUCE(Blocks.SPRUCE_LOG, Blocks.STRIPPED_SPRUCE_LOG, Blocks.SPRUCE_LEAVES),
    JUNGLE(Blocks.JUNGLE_LOG, Blocks.STRIPPED_JUNGLE_LOG, Blocks.JUNGLE_LEAVES),
    ACACIA(Blocks.ACACIA_LOG, Blocks.STRIPPED_ACACIA_LOG, Blocks.ACACIA_LEAVES),
    CHERRY(Blocks.CHERRY_LOG, Blocks.STRIPPED_CHERRY_LOG, Blocks.CHERRY_LEAVES),
    MANGROVE(Blocks.MANGROVE_LOG, Blocks.STRIPPED_MANGROVE_LOG, Blocks.MANGROVE_LEAVES),
    PALE_OAK(Blocks.PALE_OAK_LOG, Blocks.STRIPPED_PALE_OAK_LOG, Blocks.PALE_OAK_LEAVES),
    AZALEA(Blocks.OAK_LOG, Blocks.STRIPPED_OAK_LOG, Blocks.AZALEA_LEAVES);

    private final Block log, strippedLog, leaves;
    private final String id = name().toLowerCase(Locale.ROOT);
    WoodFamily(Block log, Block strippedLog, Block leaves) {
        this.log = log; this.strippedLog = strippedLog; this.leaves = leaves;
    }
    public String id() { return id; }
    public Block log(boolean stripped) { return stripped ? strippedLog : log; }
    public Block leaves() { return leaves; }
    public static WoodFamily of(TreeSpecies species) {
        return species == TreeSpecies.PINE ? SPRUCE : valueOf(species.name());
    }
}
