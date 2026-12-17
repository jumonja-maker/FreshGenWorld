package dev.freshgenerator.client;

import dev.freshgenerator.core.climate.LeafAerodynamics.Profile;
import net.minecraft.client.Minecraft;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.data.AtlasIds;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.random.RandomGenerator;

/** Colour is sampled at detachment, so a leaf cannot change species or tint while crossing a biome boundary. */
enum LeafVisualProfile {
    OAK(Blocks.OAK_LEAVES, Profile.BROAD, Shape.BROAD),
    DARK_OAK(Blocks.DARK_OAK_LEAVES, Profile.BROAD, Shape.BROAD),
    BIRCH(Blocks.BIRCH_LEAVES, Profile.LIGHT, Shape.OVAL, 0x80a755),
    SPRUCE(Blocks.SPRUCE_LEAVES, Profile.CONIFER_NEEDLE, Shape.NEEDLE, 0x619961),
    JUNGLE(Blocks.JUNGLE_LEAVES, Profile.TROPICAL, Shape.BROAD),
    MANGROVE(Blocks.MANGROVE_LEAVES, Profile.TROPICAL, Shape.BROAD),
    ACACIA(Blocks.ACACIA_LEAVES, Profile.SMALL, Shape.SMALL),
    CHERRY(Blocks.CHERRY_LEAVES, Profile.LIGHT, Shape.PETAL, 0xe076ae, 0xe899c3, 0xf7b9dc),
    PALE_OAK(Blocks.PALE_OAK_LEAVES, Profile.BROAD, Shape.BROAD, 0x545753, 0x626660, 0x747871, 0x838880),
    RED_POPLAR(Blocks.RED_POPLAR_LEAVES, Profile.LIGHT, Shape.OVAL, 0x8a2929, 0xac3021, 0xd43c2f),
    ORANGE_POPLAR(Blocks.ORANGE_POPLAR_LEAVES, Profile.LIGHT, Shape.OVAL, 0xb34914, 0xd45b15, 0xed7d1a),
    YELLOW_POPLAR(Blocks.YELLOW_POPLAR_LEAVES, Profile.LIGHT, Shape.OVAL, 0xd17229, 0xed8f32, 0xffc424),
    AZALEA(Blocks.AZALEA_LEAVES, Profile.SMALL, Shape.SMALL, 0x70922d),
    FLOWERING_AZALEA(Blocks.FLOWERING_AZALEA_LEAVES, Profile.SMALL, Shape.SMALL, 0x70922d);

    enum Shape {
        BROAD("leaf_broad", .118f), OVAL("leaf_oval", .11f), SMALL("leaf_small", .092f),
        PETAL("leaf_petal", .089f), NEEDLE("falling_needle", .101f);

        final Identifier id;
        final float radius;

        Shape(String path, float radius) {
            this.id = Identifier.fromNamespaceAndPath("freshgenerator", path);
            this.radius = radius;
        }

        // The particles atlas loads textures/particle from all namespaces. Never retain a sprite across F3+T.
        TextureAtlasSprite sprite(Minecraft mc) {
            return mc.getAtlasManager().getAtlasOrThrow(AtlasIds.PARTICLES).getSprite(id);
        }
    }

    private static final Map<Block, LeafVisualProfile> BY_BLOCK = new IdentityHashMap<>();
    private static Block lastBlock;
    private static LeafVisualProfile lastProfile;
    static {
        for (LeafVisualProfile profile : values()) BY_BLOCK.put(profile.block, profile);
    }

    final Block block;
    final Profile physics;
    private final Shape shape;
    private final int[] palette;

    LeafVisualProfile(Block block, Profile physics, Shape shape, int... palette) {
        this.block = block;
        this.physics = physics;
        this.shape = shape;
        this.palette = palette;
    }

    static LeafVisualProfile of(Block block) {
        if (block == lastBlock) return lastProfile;
        LeafVisualProfile p = BY_BLOCK.get(block);
        lastBlock = block;
        lastProfile = p;
        return p;
    }

    static LeafVisualProfile natural(BlockState state) {
        Block block = state.getBlock();
        if (!(block instanceof LeavesBlock)) return null;
        var profile = of(block);
        if (profile == null || state.getValue(LeavesBlock.PERSISTENT) || state.getValue(LeavesBlock.WATERLOGGED)) return null;
        return profile;
    }

    Shape shape(double draw) {
        return this == FLOWERING_AZALEA && draw < .30 ? Shape.PETAL : shape;
    }

    int tint(BlockColors colors, BlockAndTintGetter level, BlockState state, BlockPos pos, Shape shape,
             boolean dryWind, RandomGenerator random, boolean exact) {
        int rgb;
        if (palette.length == 0) {
            var source = colors.getTintSource(state, 0);
            rgb = source != null ? source.colorInWorld(state, level, pos) : 0x48b518;
        } else if (this == FLOWERING_AZALEA && shape == Shape.PETAL) {
            rgb = 0xd978c6;
        } else if (this == SPRUCE && dryWind && random.nextDouble() < .20) {
            rgb = 0x7d834e;
        } else {
            rgb = palette[random.nextInt(palette.length)];
        }
        if (exact) return 0xff000000 | (rgb & 0xffffff);
        double light = .95 + random.nextDouble() * .10;
        return 0xff000000 | (channel(rgb >>> 16, light) << 16)
                | (channel(rgb >>> 8, light) << 8) | channel(rgb, light);
    }

    private static int channel(int c, double light) {
        return Math.min(255, (int) ((c & 255) * light + .5));
    }
}
