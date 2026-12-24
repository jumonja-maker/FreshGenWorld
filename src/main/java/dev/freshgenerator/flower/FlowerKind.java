package dev.freshgenerator.flower;

import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Map;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/** Mature height envelopes in metres (1 block per metre, standing player 1.8).
 * Light and root-zone moisture are preferences, not monotonic growth multipliers.
 * Tree organs and chorus keep the supporting block's native dimensions. */
public enum FlowerKind {
    DANDELION(Blocks.DANDELION, .05f, .30f, .45f, .87f, 4),
    POPPY(Blocks.POPPY, .23f, .82f, .35f, .95f, 3),
    BLUE_ORCHID(Blocks.BLUE_ORCHID, .24f, .62f, .91f, .65f, 3),
    ALLIUM(Blocks.ALLIUM, .34f, .82f, .46f, .92f, 3),
    AZURE_BLUET(Blocks.AZURE_BLUET, .08f, .15f, .66f, .73f, 7),
    RED_TULIP(Blocks.RED_TULIP, .19f, .55f, .55f, .84f, 3),
    ORANGE_TULIP(Blocks.ORANGE_TULIP, .2f, .52f, .53f, .84f, 3),
    WHITE_TULIP(Blocks.WHITE_TULIP, .18f, .54f, .56f, .83f, 3),
    PINK_TULIP(Blocks.PINK_TULIP, .2f, .56f, .55f, .85f, 3),
    OXEYE_DAISY(Blocks.OXEYE_DAISY, .30f, .87f, .51f, .93f, 3),
    CORNFLOWER(Blocks.CORNFLOWER, .30f, .91f, .37f, .96f, 4),
    LILY_OF_THE_VALLEY(Blocks.LILY_OF_THE_VALLEY, .15f, .25f, .72f, .39f, 4),
    WITHER_ROSE(Blocks.WITHER_ROSE, .35f, .63f, .28f, .45f, 1),
    TORCHFLOWER(Blocks.TORCHFLOWER, .50f, .93f, .7f, .85f, 1),
    GOLDEN_DANDELION(Blocks.GOLDEN_DANDELION, .18f, .41f, .52f, .82f, 1),
    OPEN_EYEBLOSSOM(Blocks.OPEN_EYEBLOSSOM, .25f, .53f, .57f, .35f, 1),
    CLOSED_EYEBLOSSOM(Blocks.CLOSED_EYEBLOSSOM, .25f, .53f, .57f, .35f, 1),
    SUNFLOWER(Blocks.SUNFLOWER, 1.35f, 1.99f, .45f, 1f, 1),
    LILAC(Blocks.LILAC, 1.22f, 1.98f, .57f, .79f, 1),
    PEONY(Blocks.PEONY, .42f, .91f, .61f, .81f, 1),
    ROSE_BUSH(Blocks.ROSE_BUSH, 1.04f, 1.88f, .55f, .84f, 1),
    PITCHER_PLANT(Blocks.PITCHER_PLANT, 1.07f, 1.63f, .85f, .74f, 1),
    WILDFLOWERS(Blocks.WILDFLOWERS, .045f, .17f, .56f, .81f, 4),
    PINK_PETALS(Blocks.PINK_PETALS, .02f, .08f, .58f, .60f, 4),
    CACTUS_FLOWER(Blocks.CACTUS_FLOWER, .12f, .26f, .11f, 1f, 1),
    SPORE_BLOSSOM(Blocks.SPORE_BLOSSOM, .25f, .50f, .80f, .14f, 1),
    FLOWERING_AZALEA(Blocks.FLOWERING_AZALEA),
    FLOWERING_AZALEA_LEAVES(Blocks.FLOWERING_AZALEA_LEAVES),
    CHERRY_LEAVES(Blocks.CHERRY_LEAVES),
    MANGROVE_PROPAGULE(Blocks.MANGROVE_PROPAGULE),
    CHORUS_FLOWER(Blocks.CHORUS_FLOWER);

    private static final Map<Block, FlowerKind> KINDS = new IdentityHashMap<>();
    static {
        for (FlowerKind k : values()) KINDS.put(k.block, k);
    }

    public final Block block;
    public final float minHeight, maxHeight, moisture, light;
    public final int maxCount;

    FlowerKind(Block block) { this(block, 1, 1, .5f, .5f, 0); }

    FlowerKind(Block block, float minHeight, float maxHeight, float moisture, float light, int maxCount) {
        this.block = block;
        this.minHeight = minHeight;
        this.maxHeight = maxHeight;
        this.moisture = moisture;
        this.light = light;
        this.maxCount = maxCount;
    }

    public static FlowerKind of(Block block) { return KINDS.get(block); }
    public String key() { return name().toLowerCase(Locale.ROOT); }
    public boolean ordinary() { return ordinal() <= LILY_OF_THE_VALLEY.ordinal(); }
    public boolean attached() { return maxCount == 0; }

    public boolean carpet() { return this == WILDFLOWERS || this == PINK_PETALS; }
    public boolean seasonal() {
        return ordinary() || carpet() || this == LILAC || this == ROSE_BUSH || this == PEONY || this == SUNFLOWER;
    }

    /** A clump has a single vanilla block and item. Keep sparse singles even in rich soil. */
    public int stems(float vigor, float roll) {
        if (maxCount <= 1) return maxCount;
        float growth = Math.clamp((vigor - .25f) / .70f, 0, 1);
        float fill = growth * (.52f + .48f * growth);
        return Math.min(maxCount, 1 + (int)(Math.clamp(roll, 0, 1) * fill * maxCount));
    }

    /** A companion shares its host's microhabitat. It has no item, root record or seeds. */
    public FlowerKind companion(float wet, float sky, float roll) {
        if (!seasonal() || sky < .24f || suitability(wet, sky) < .48f) return null;
        FlowerKind other = switch (this) {
            case SUNFLOWER -> roll < .6f ? DANDELION : CORNFLOWER;
            case LILAC, ROSE_BUSH, PEONY -> sky < .63f ? LILY_OF_THE_VALLEY :
                    wet > .58f || roll < .5f ? AZURE_BLUET : DANDELION;
            case PINK_PETALS -> AZURE_BLUET;
            case WILDFLOWERS -> roll < .62f ? AZURE_BLUET : DANDELION;
            case BLUE_ORCHID -> sky < .53f ? LILY_OF_THE_VALLEY : AZURE_BLUET;
            case LILY_OF_THE_VALLEY -> wet > .76f ? BLUE_ORCHID : AZURE_BLUET;
            case AZURE_BLUET -> wet > .76f ? BLUE_ORCHID : sky < .62f ? LILY_OF_THE_VALLEY : DANDELION;
            case CORNFLOWER -> roll < .65f ? POPPY : OXEYE_DAISY;
            case POPPY -> roll < .67f ? CORNFLOWER : OXEYE_DAISY;
            case DANDELION -> roll < .6f ? AZURE_BLUET : OXEYE_DAISY;
            case OXEYE_DAISY -> wet > .60f ? AZURE_BLUET : roll < .5f ? DANDELION : CORNFLOWER;
            case ALLIUM -> roll < .5f ? OXEYE_DAISY : DANDELION;
            case RED_TULIP, ORANGE_TULIP, PINK_TULIP, WHITE_TULIP -> roll < .5f ? DANDELION : AZURE_BLUET;
            default -> null;
        };
        return other != null && other.suitability(wet, sky) >= .53f ? other : null;
    }

    /** Ground to highest living point in metres. Woody plants keep their framework between flushes. */
    public float height(float factor, int stage) {
        factor = Math.clamp(factor, 0, 1);
        if (this == DANDELION) factor *= factor * factor;
        float adult = Math.clamp(minHeight + (maxHeight - minHeight) * factor, minHeight, maxHeight);
        if (!seasonal() || stage == 2) return adult;
        if (stage == 0) return adult * switch (this) {
            case PINK_PETALS, WILDFLOWERS -> .38f;
            case LILAC, ROSE_BUSH -> .86f;
            case DANDELION, AZURE_BLUET -> .18f;
            case POPPY, CORNFLOWER, OXEYE_DAISY -> .115f;
            case SUNFLOWER -> .105f;
            case LILY_OF_THE_VALLEY, BLUE_ORCHID -> .29f;
            default -> .21f;
        };
        if (stage == 1) return adult * switch (this) {
            case PINK_PETALS, WILDFLOWERS -> .71f;
            case LILAC, ROSE_BUSH -> .94f;
            case DANDELION, OXEYE_DAISY -> .68f;
            case SUNFLOWER, ALLIUM -> .86f;
            default -> .79f;
        };
        return adult * switch (this) {
            case PINK_PETALS, WILDFLOWERS -> .82f;
            case LILAC, ROSE_BUSH, POPPY, DANDELION, ALLIUM -> .98f;
            case SUNFLOWER, LILY_OF_THE_VALLEY, BLUE_ORCHID -> .88f;
            default -> .92f;
        };
    }

    public float suitability(float wet, float sky) {
        float waterPenalty = (wet - moisture) * 1.52f;
        float lightPenalty = (sky - light) * (sky < light ? 1.47f : 1.16f);
        return Math.max(0, 1 - waterPenalty * waterPenalty - lightPenalty * lightPenalty);
    }
}
