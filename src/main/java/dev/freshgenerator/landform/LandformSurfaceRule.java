package dev.freshgenerator.landform;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.LandformMaterials;
import dev.freshgenerator.core.Landforms;
import dev.freshgenerator.mixin.MaterialRuleContextAccessor;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.material.MaterialRuleContext;
import net.minecraft.world.level.levelgen.material.MaterialRules;
import net.minecraft.world.level.levelgen.material.rule.MaterialRule;
import net.minecraft.world.level.levelgen.material.rule.RuleEvaluator;

import java.util.List;
import java.util.Optional;

/** Ground cover of volcanoes, impact craters and rifts ({@link LandformMaterials}). {@code height} is the landform
 * height field (its sampler carries the world's landform model); {@code top} selects the floor block or the blocks under
 * it. Passes (null) away from the landforms and under water.
 * <p>With {@code cracks} (user request 02.12) the rule covers the cracks of the rifts instead (a fissure, the ends of a
 * gorge): they are cut after the drainage model where its field is dry (Landforms.crackGround), and with {@code terrain}
 * (the carved ground) and {@code dry_banks} (its dry-bank mask) the rule reads the same cut. It runs at every depth (the
 * floor of a crack lies far under the preliminary surface the other covers keep to): the floor of a crack takes the
 * rubble of its walls, and the walls of a fissure from its floor to a block under the ground the rock of its setting
 * (basalt, sandstone, the clay bands of badlands). Away from the cracks it passes at once. */
public record LandformSurfaceRule(DensityFunction height, boolean top, boolean cracks, Optional<DensityFunction> terrain,
                                  Optional<DensityFunction> dryBanks) implements MaterialRule {
    public static final Identifier ID = Identifier.parse("freshgenerator:landform_surface");
    public static final MapCodec<LandformSurfaceRule> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
            DensityFunction.CODEC.fieldOf("height").forGetter(LandformSurfaceRule::height),
            Codec.BOOL.optionalFieldOf("top", true).forGetter(LandformSurfaceRule::top),
            Codec.BOOL.optionalFieldOf("cracks", false).forGetter(LandformSurfaceRule::cracks),
            DensityFunction.CODEC.optionalFieldOf("terrain").forGetter(LandformSurfaceRule::terrain),
            DensityFunction.CODEC.optionalFieldOf("dry_banks").forGetter(LandformSurfaceRule::dryBanks)
    ).apply(i, LandformSurfaceRule::new));

    @Override public MapCodec<LandformSurfaceRule> codec() { return CODEC; }

    @Override public RuleEvaluator compile(MaterialRuleContext c) {
        var state = ((MaterialRuleContextAccessor) (Object) c).freshgenerator$randomState();
        LandformDensity.World world = LandformDensity.worldOf(state.getSampler(height));
        if (world == null) return MaterialRuleOptimizer.NEVER_RULE;
        if ((Object) c instanceof dev.freshgenerator.mixin.MaterialRuleContextExtAccessor ext) {
            var vol = ext.freshgenerator$expectedVolume();
            if (vol != null) {
                int x0 = vol.minBlockX(), x1 = vol.maxBlockX(), z0 = vol.minBlockZ(), z1 = vol.maxBlockZ();
                if (cracks) {
                    if (!world.cracksNear(x0, z0) && !world.cracksNear(x1, z0)
                            && !world.cracksNear(x0, z1) && !world.cracksNear(x1, z1))
                        return MaterialRuleOptimizer.NEVER_RULE;
                } else {
                    if (!world.anyNearCell(x0, z0) && !world.anyNearCell(x1, z0)
                            && !world.anyNearCell(x0, z1) && !world.anyNearCell(x1, z1))
                        return MaterialRuleOptimizer.NEVER_RULE;
                }
            }
        }
        long seed = c.getOrCreateRandomFactory(ID).at(0, 0, 0).nextLong();
        GradientNoise patch = new GradientNoise(seed);
        if (cracks) {
            if (terrain.isEmpty() || dryBanks.isEmpty()) return MaterialRuleOptimizer.NEVER_RULE;
            // The carved ground and the dry-bank mask of the column the context stands on (2-D: one value per column).
            MaterialRules.DensityGetter ground = c.getDensitiesInChunk(terrain.get(), false), dry = c.getDensitiesInChunk(dryBanks.get(), false);
            return new RuleEvaluator() {
                int lastX = Integer.MIN_VALUE, lastZ = Integer.MIN_VALUE;
                /** The floor of the crack cut in this column, the floor of the crack whose wall the column is (NaN: none). */
                double floor = Double.NaN, wall = Double.NaN;
                Landforms.Rift rift;
                int biome;
                @Override public BlockState tryApply(int x, int y, int z) {
                    if (x != lastX || z != lastZ) {
                        lastX = x; lastZ = z; floor = Double.NaN; wall = Double.NaN;
                        // One array read for almost every column: no crack in its influence cell.
                        if (world.cracksNear(x, z)) {
                            List<Object> sites = world.near(x, z);
                            rift = Landforms.crackAt(sites, x, z, Landforms.WALL_LINE + 1);
                            if (rift != null) {
                                double t = ground.get(), cut = Landforms.crackGround(sites, x, z, t, dry::get);
                                if (cut < t - 0.5) floor = cut;
                                // The walls (also of a rim crumbled by a block or two: under its rubble).
                                if (rift.kind == Landforms.RiftKind.FISSURE) wall = Landforms.crackWall(sites, x, z, t, dry::get);
                                if (!Double.isNaN(floor) || !Double.isNaN(wall)) biome = biomeClass(c);
                            }
                        }
                    }
                    int depth = c.stoneDepthAbove();
                    // The floor block of the crack (the first rock under its air) and the few blocks under it.
                    if (!Double.isNaN(floor) && y < floor && y >= floor - 5 && depth <= 4)
                        return block(LandformMaterials.crackFloor(rift, x, y, z, depth == 1, biome, patch), c);
                    // The walls of a fissure below the top block of the column, down to the floor of the crack beside it.
                    if (Double.isNaN(wall) || y < wall - 1.5 || depth < 2) return null;
                    return block(LandformMaterials.crackWall(rift, x, y, z, biome, patch), c);
                }
            };
        }
        return new RuleEvaluator() {
            int lastX = Integer.MIN_VALUE, lastZ = Integer.MIN_VALUE;
            List<Object> sites = List.of();
            boolean lava;
            @Override public BlockState tryApply(int x, int y, int z) {
                if (x != lastX || z != lastZ) {
                    sites = world.near(x, z); lastX = x; lastZ = z;
                    lava = !sites.isEmpty() && !Double.isNaN(world.lavaAt(x, z));
                }
                if (sites.isEmpty()) return null;
                // Also under snow: the rock and ash of an upper cone carry no forest; the snow layer is laid on top later.
                // Under water only seamounts and the drowned flanks of volcanic islands take a cover. The fluid of an
                // active crater is its lava lake, not water: its floor is the crater's rock (audit 28.11 P-01: dirt under
                // 63 of 63 open lava columns in three of four craters, seed -869037079925913110 X4869 Y201 Z-18860).
                return block(LandformMaterials.pick(sites, x, y, z, top, !lava && c.waterHeight() > y, seed, patch), c);
            }
        };
    }

    /** The biome class of the rock of a crack at the context's block: badlands, desert, other. */
    static int biomeClass(MaterialRuleContext c) {
        var b = c.getBiome();
        if (b.is(BiomeTags.IS_BADLANDS)) return LandformMaterials.CRACK_BADLANDS;
        if (b.is(Biomes.DESERT)) return LandformMaterials.CRACK_DESERT;
        return LandformMaterials.CRACK_OTHER;
    }

    static BlockState block(LandformMaterials.Cover cover, MaterialRuleContext c) {
        if (cover == LandformMaterials.Cover.BAND) return c.getBand(c.blockX(), c.blockY(), c.blockZ());
        return block(cover);
    }

    static BlockState block(LandformMaterials.Cover cover) {
        return switch (cover) {
            case NATIVE, BAND -> null;
            case BASALT -> Blocks.BASALT.defaultBlockState();
            case SMOOTH_BASALT -> Blocks.SMOOTH_BASALT.defaultBlockState();
            case BLACKSTONE -> Blocks.BLACKSTONE.defaultBlockState();
            case TUFF -> Blocks.TUFF.defaultBlockState();
            case ANDESITE -> Blocks.ANDESITE.defaultBlockState();
            case GRAVEL -> Blocks.GRAVEL.defaultBlockState();
            case COARSE_DIRT -> Blocks.COARSE_DIRT.defaultBlockState();
            case MAGMA -> Blocks.MAGMA_BLOCK.defaultBlockState();
            case OBSIDIAN -> Blocks.OBSIDIAN.defaultBlockState();
            case STONE -> Blocks.STONE.defaultBlockState();
            case SANDSTONE -> Blocks.SANDSTONE.defaultBlockState();
            case SMOOTH_SANDSTONE -> Blocks.SMOOTH_SANDSTONE.defaultBlockState();
            case RED_SANDSTONE -> Blocks.RED_SANDSTONE.defaultBlockState();
            // Oxidized scoria round vents and on quiet summits (red-brown, Mauna Kea's cones, SP Crater).
            case OXIDIZED -> Blocks.DYED_TERRACOTTA.pick(net.minecraft.world.item.DyeColor.BROWN).defaultBlockState();
        };
    }
}
