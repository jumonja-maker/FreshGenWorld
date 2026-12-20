package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.Landforms;
import dev.freshgenerator.core.SnowLine;
import dev.freshgenerator.core.hydro.CloudMoisture;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.tree.FreshWorldConfig.DecorCategory;
import dev.freshgenerator.landform.LandformDensity;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;

import static dev.freshgenerator.core.LandBiomeRules.*;
import static dev.freshgenerator.core.hydro.HydroClimate.smooth;
import static net.minecraft.world.level.block.Blocks.*;

/**
 * Ground cover of the custom land biomes. One instance belongs to one decoration call.
 * Sample relief on the shared four-block grid. The smaller patches and the choice of
 * species use absolute coordinates, including across negative chunk boundaries.
 */
final class HabitatDecor {
    private final DecorClearance ctx;
    private final NoiseGeneratorSettings settings;
    private MountainRelief terrain;
    private BiomeMargins margins;
    private LandformDensity.World volcanoWorld;
    private boolean volcanoWorldLoaded;
    private int x, g, z;
    private double hollow, slope, wet, roll, speciesVal;
    private Block top;
    private boolean checked, clear, speciesReady;
    private String currentBiome = "";

    HabitatDecor(DecorClearance ctx, NoiseGeneratorSettings settings) {
        this.ctx = ctx;
        this.settings = settings;
    }

    static boolean handles(String biome) {
        return switch (biome) {
            case ALPINE_HEATH, ARID_HIGHLANDS, COLD_STEPPE, DRY_WOODLAND, FEN, MIRE, MONSOON_FOREST,
                    PARAMO, SALT_FLAT, SEMI_DESERT, TUNDRA, VOLCANIC_FIELD -> true;
            default -> false;
        };
    }

    /** Cheap pre-gate using exact mathematical upper bounds (stand <= 2.135) before scanning column ground. */
    static boolean mayAct(String id, long seed, int x, int z, HydroField.Column c) {
        if (id.equals(SALT_FLAT) || id.equals(FEN)) return true;
        double roll = GradientNoise.unit(seed ^ 0x891331L, x, z);
        return switch (id) {
            case COLD_STEPPE -> roll < (c.wetDistance <= 4.0 ? .36 : .180);
            case VOLCANIC_FIELD -> roll < .265 || ventSlot(seed, x, z) != 0;
            case ARID_HIGHLANDS -> roll < .159;
            case SEMI_DESERT -> roll < .182;
            case TUNDRA -> roll < .287;
            case ALPINE_HEATH -> roll < .338;
            case DRY_WOODLAND -> roll < .620;
            case PARAMO -> roll < .641;
            case MIRE -> roll < .396 || c.wetDistance <= 4.0;
            case MONSOON_FOREST -> roll < .865;
            default -> false;
        };
    }

    private void relief() {
        if (terrain == null) terrain = new MountainRelief(ctx.terrain, ctx.x0, ctx.z0);
        hollow = terrain.hollow(x & 15, z & 15); // positive = concave
        slope = terrain.slope(x & 15, z & 15);
    }

    private double species() {
        if (!speciesReady) {
            speciesReady = true;
            double band = ctx.patch(x, z, 8.0, -817, 2573);
            speciesVal = .77 * ctx.unit(0x50FA13L, x, z) + .23 * smooth(-.35, .35, band);
        }
        return speciesVal;
    }

    private void column(int x, int y, int z) {
        this.x = x;
        this.g = y;
        this.z = z;
        checked = false;
        speciesReady = false;
        top = ctx.get(x, y, z).getBlock();
    }

    private boolean safe() {
        if (!checked) {
            checked = true;
            clear = top != ROOTED_DIRT && ctx.own(x,z) && DecorClearance.isNaturalGround(ctx.get(x,g,z))
                    && ctx.clear(x,z,4,3) && !ctx.nearArtificial(x,g,z);
        }
        return clear;
    }

    private boolean set(int y, BlockState state) {
        if (!safe() || !state.canSurvive(ctx.level, ctx.at.set(x,y,z))) return false;
        ctx.set(x,y,z,state);
        return true;
    }

    static BlockState scatter(Block b, int count, Direction dir) {
        return b == WILDFLOWERS
                ? b.defaultBlockState().setValue(FlowerBedBlock.AMOUNT,count).setValue(FlowerBedBlock.FACING,dir)
                : b.defaultBlockState().setValue(SegmentableBlock.AMOUNT,count).setValue(LeafLitterBlock.FACING,dir);
    }

    // Slabs count as signs of construction to nearArtificial. A natural slab must
    // never affect the clearance decision in a neighbouring decoration pass.
    static boolean slabInterior(int dx, int dz) {
        return dx > 0 && dx < 15 && dz > 0 && dz < 15;
    }

    private static DecorCategory categoryForPlant(Block b) {
        if (b instanceof SlabBlock) return DecorCategory.SURFACE_DEBRIS;
        if (b == LEAF_LITTER || b == BROWN_MUSHROOM || b == RED_MUSHROOM
                || b == MOSS_CARPET || b == PALE_MOSS_CARPET) return DecorCategory.FUNGI_LITTER;
        if (b == BUSH || b == SWEET_BERRY_BUSH || b == BAMBOO || b == LARGE_FERN
                || b == TALL_GRASS || b == BIG_DRIPLEAF) return DecorCategory.UNDERSTORY;
        return DecorCategory.GROUND_FLORA;
    }

    private boolean plant(Block b) {
        if (!ctx.decorEnabled(currentBiome, categoryForPlant(b))) return false;
        if (b instanceof SlabBlock && !slabInterior(x - ctx.x0, z - ctx.z0)) return false;
        if (!ctx.get(x,g+1,z).isAir()) return false;
        BlockState s = b.defaultBlockState();
        if (b == SWEET_BERRY_BUSH) s = s.setValue(SweetBerryBushBlock.AGE, roll < .18 ? 2 : 1);
        if (b == BIG_DRIPLEAF) s = s.setValue(BigDripleafBlock.FACING, DecorClearance.horizontalDir(ctx.unit(0x6EC743L, x, z)));
        if (b == LEAF_LITTER || b == WILDFLOWERS) {
            s = scatter(b, 1 + (int)(4 * ctx.unit(0x6EC741L,x,z)),
                    DecorClearance.horizontalDir(ctx.unit(0x6EC742L,x,z)));
        }
        if (b == TALL_GRASS || b == LARGE_FERN) {
            if (!ctx.get(x,g+2,z).isAir() || !set(g+1,s.setValue(DoublePlantBlock.HALF,DoubleBlockHalf.LOWER)))
                return false;
            if (set(g+2,s.setValue(DoublePlantBlock.HALF,DoubleBlockHalf.UPPER))) return true;
            ctx.set(x,g+1,z,AIR.defaultBlockState());
            return false;
        }
        return set(g+1,s);
    }

    private boolean replace(Block b) {
        if (top == b || !set(g,b.defaultBlockState())) return false;
        top = b;
        return true;
    }

    static boolean poolInterior(int dx, int dz) {
        return dx >= 2 && dx <= 13 && dz >= 2 && dz <= 13;
    }

    static boolean bank(BlockState b) {
        return !b.is(ROOTED_DIRT) && DecorClearance.isNaturalGround(b) && b.getFluidState().isEmpty()
                && !(b.getBlock() instanceof FallingBlock);
    }

    private boolean isEnclosedSolidDepression() {
        if (!poolInterior(x-ctx.x0,z-ctx.z0) || !bank(ctx.get(x,g-1,z))
                || !bank(ctx.get(x,g-2,z)) || !ctx.get(x,g+2,z).isAir()) return false;
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            int u = x + dir.getStepX(), v = z + dir.getStepZ();
            if (!bank(ctx.get(u,g,v)) || !ctx.get(u,g+1,v).getFluidState().isEmpty()) return false;
        }
        return true;
    }

    private boolean pool() {
        return poolInterior(x - ctx.x0, z - ctx.z0) && SmallPool.place(ctx, currentBiome, x, g, z);
    }

    private boolean nextToWater() {
        return ctx.get(x-1,g,z).is(WATER) || ctx.get(x+1,g,z).is(WATER)
                || ctx.get(x,g,z-1).is(WATER) || ctx.get(x,g,z+1).is(WATER);
    }

    // A correlated local stand, nested in a larger wind or moisture patch.
    static double stand(double broad, double local, double niche) {
        return .035 + 2.10 * smooth(-.13,.26,.56*broad + .83*local + niche);
    }

    private double clump(double scale, double niche) {
        return stand(ctx.patch(x,z,scale,513,-1282),ctx.patch(x,z,5.3,-151,652),niche);
    }

    static double wind(GradientNoise n, int x, int z) {
        return n.value((x+.38*z)/24.0, (z-.38*x)/8.0);
    }

    boolean place(String id, int x, int g, int z, HydroField.Column c) {
        this.currentBiome = id;
        column(x,g,z);
        wet = c.nearWater >= g-4 ? c.wetDistance : Double.POSITIVE_INFINITY;
        roll = ctx.unit(0x891331L,x,z);
        if (id.equals(SALT_FLAT)) return salt(c.wetDistance);
        if (!ctx.get(x,g+1,z).isAir()) return false;
        return switch (id) {
            case ARID_HIGHLANDS, SEMI_DESERT -> dryland(id.equals(ARID_HIGHLANDS), c.kind == HydroField.DRY);
            case COLD_STEPPE -> steppe();
            case ALPINE_HEATH -> heath();
            case TUNDRA -> tundra();
            case PARAMO -> paramo();
            case DRY_WOODLAND, MONSOON_FOREST -> seasonalForest(id.equals(MONSOON_FOREST));
            case FEN -> fen();
            case MIRE -> mire();
            case VOLCANIC_FIELD -> volcanic();
            default -> false;
        };
    }

    private boolean salt(double distance) {
        if (!BiomeSoil.evaporiteHost(top)) return false;
        boolean reinforced = reinforcePan();
        if (!ctx.get(x, g + 1, z).isAir()) return reinforced;
        if (roll < .025 && slopeAtPanEdge() && ctx.patch(x,z,16,-719,419) > .07 && pool()) return true;
        return replace(BiomeSoil.saltSeam(ctx.seed,x,z,distance)) || reinforced;
    }

    static Block cement(Block sediment) {
        if (sediment == SAND) return SANDSTONE;
        if (sediment == RED_SAND) return RED_SANDSTONE;
        return sediment == GRAVEL ? STONE : null;
    }

    // A shallow cavity may cut the bottom out of a buried beach. Cement the
    // lowest grain in place. Do not fill the cavity or follow it into a cave.
    private boolean reinforcePan() {
        boolean changed = false;
        int minY = ctx.level.getMinY() + 1;
        for (int y = g - 1; y >= Math.max(minY, g - 12); y--) {
            BlockState s = ctx.get(x,y,z);
            if (!s.getFluidState().isEmpty() || s.is(ROOTED_DIRT)
                    || !(DecorClearance.isNaturalGround(s) || BiomeSoil.evaporiteHost(s.getBlock()))) break;
            Block base = cement(s.getBlock());
            if (base != null && FallingBlock.isFree(ctx.get(x,y-1,z))) {
                // Always stabilise collapsing loose sediment in place so sand never cascades into a cavity.
                if (ctx.own(x, z)) {
                    ctx.set(x, y, z, base.defaultBlockState());
                    changed = true;
                }
                break;
            }
            if (y == g - 1 && (s.is(ANDESITE) || s.is(DIORITE) || s.is(STONE) || s.is(GRANITE)
                    || s.is(COPPER_ORE) || s.is(IRON_ORE) || s.is(COAL_ORE))
                    && !ctx.nearArtificial(x,y,z)) changed |= set(y,CALCITE.defaultBlockState());
        }
        return changed;
    }

    private boolean slopeAtPanEdge() {
        // Salt pans are dry. Distance to a river is not distance to the playa boundary.
        if (ctx.slope(x,z) > .06) return false;
        for (Direction d : Direction.Plane.HORIZONTAL) {
            if (ctx.field.playaDistance(x+6*d.getStepX(),z+6*d.getStepZ()) > 0) return true;
        }
        return false;
    }

    private boolean dryland(boolean high, boolean wadi) {
        if (high && (top == ANDESITE || top == TUFF || top == STONE)) {
            if (roll >= .018) return false;
            relief();
            return slope >= .35 && slope <= .65 && plant(top == TUFF ? TUFF_SLAB : ANDESITE_SLAB);
        }
        if (top != GRASS_BLOCK && top != DIRT && top != COARSE_DIRT && top != SAND && top != RED_SAND
                && top != PACKED_MUD && top != GRAVEL) return false;
        relief();
        double hollowBias = .30*hollow + (wadi || wet < 6 ? .15 : 0) + (top == COARSE_DIRT ? .035 : 0);
        double colony = clump(high ? 17 : 21,hollowBias);
        if (roll > (high ? .074 : .085) * colony || high && ctx.freezes(x,g+1,z)) return false;
        boolean moist = top == GRASS_BLOCK && (wadi || wet < 10 || hollow > .02 || ctx.patch(x,z,32,-175,187) > .05);
        double sp = species();
        Block b = moist && sp < .50 ? SHORT_GRASS
                : sp < .49 ? SHORT_DRY_GRASS : sp < .69 ? TALL_DRY_GRASS
                : sp < .84 ? DEAD_BUSH : BUSH;
        return plant(b) || b != SHORT_DRY_GRASS && plant(SHORT_DRY_GRASS);
    }

    private boolean steppe() {
        if (!DecorClearance.isSoil(ctx.get(x,g,z))) return false;
        if (wet <= 4 && roll < .36) {
            double sp = species();
            if (sp > .85 && nextToWater() && plant(SUGAR_CANE)) return true;
            return plant(sp < .56 ? SHORT_GRASS : sp < .83 ? TALL_GRASS : BUSH);
        }
        if (roll >= .180) return false;
        relief();
        double field = wind(ctx.noise,x,z);
        double fill = stand(field,ctx.patch(x,z,6,188,-599),.04+.2*hollow);
        if (roll > .084 * fill) return false;
        double sp = species();
        if (hollow > .25 && (wet < 20 || field > .12) && ctx.unit(0x9FE11L,x,z)<.09)
            return plant(sp < .45 ? ALLIUM : sp < .74 ? CORNFLOWER : OXEYE_DAISY);
        if (hollow > .07 || top == COARSE_DIRT) {
            if (sp < .24) return plant(BUSH);
            if (sp < .41) return plant(DEAD_BUSH);
        }
        if (top == GRASS_BLOCK && (wet < 16 || hollow > 0 || field > .25) && sp > .64)
            return plant(SHORT_GRASS);
        return plant(sp < .60 ? SHORT_DRY_GRASS : TALL_DRY_GRASS);
    }

    private boolean heath() {
        if (top == ANDESITE || top == STONE || top == GRAVEL || top == TUFF) {
            if (roll >= .09) return false;
            relief();
            if (roll < .035 && slope > .38 && hollow < .04)
                return plant(top == ANDESITE ? ANDESITE_SLAB : STONE_SLAB);
            return plant(PALE_MOSS_CARPET);
        }
        if (!DecorClearance.isSoil(ctx.get(x,g,z))) return false;
        relief();
        double lee = Math.clamp(.24*hollow + (top == PODZOL ? .065 : .0),-.10,.13);
        if (roll >= .158 * clump(19,lee)) return false;
        double sp = species();
        if (hollow >= .38 && ctx.patch(x,z,80,264,891) > .04 && !ctx.freezes(x,g+1,z)
                && ctx.unit(0x471AE1L,x,z) < .06)
            return plant(sp < .4 ? AZURE_BLUET : sp < .73 ? CORNFLOWER : ALLIUM);
        if (top == MOSS_BLOCK || wet < 5)
            return plant(sp < .57 ? MOSS_CARPET : sp < .85 ? FERN : BUSH);
        if (sp < .27) return plant(RED_SHRUB);
        if (sp < .42) return plant(SWEET_BERRY_BUSH);
        if (sp < .54) return plant(PALE_MOSS_CARPET);
        if (sp < .67) return plant(hollow > 0 ? MOSS_CARPET : BUSH);
        return plant(sp < .76 && hollow > .04 ? FERN : SHORT_GRASS);
    }

    private boolean tundra() {
        if (g >= 95 && (top == STONE || top == ANDESITE)) {
            if (roll >= .025) return false;
            relief();
            return hollow < 0 && plant(top == STONE ? STONE_SLAB : ANDESITE_SLAB);
        }
        if (top == GRAVEL) return false; // retain exposed frost sorting
        if (!DecorClearance.isSoil(ctx.get(x,g,z))) return false;
        if (top == PALE_MOSS_BLOCK && (g >= 85 || wet <= 2 || roll >= .16))
            return roll < .26 && plant(PALE_MOSS_CARPET);
        relief();
        if (g < 85 && slope <= .06 && hollow >= -.02 && wet > 2 && roll < .035
                && ctx.patch(x,z,11,-550,219) > .14 && pool()) return true;
        if (top == PALE_MOSS_BLOCK) return roll < .26 && plant(PALE_MOSS_CARPET);
        if (roll >= .134 * clump(12,.12*hollow)) return false;
        double sp = species();
        if (top == MOSS_BLOCK) return plant(sp < .54 ? MOSS_CARPET : SWEET_BERRY_BUSH);
        return plant(sp < .31 ? RED_SHRUB : sp < .48 ? SWEET_BERRY_BUSH
                : sp < .62 ? MOSS_CARPET : sp < .78 ? SHORT_DRY_GRASS : SHORT_GRASS);
    }

    private boolean paramo() {
        if (!DecorClearance.isSoil(ctx.get(x,g,z))) return false;
        relief();
        if (slope <= .16 && hollow > .14 && roll < .040 && wet > 2
                && ctx.patch(x,z,13,-391,851) > .13 && pool()) return true;
        boolean high = SnowLine.cold(ctx.zoneTemperature(x,z),x,g+20,z);
        if (top == MOSS_BLOCK || top == PALE_MOSS_BLOCK || wet < 4) {
            if (roll > (high ? .15 : .30)*clump(15,.035)) return false;
            double sp = species();
            if (sp < .28 && !high) return plant(sp < .14 ? MOSS_CARPET : RED_SHRUB);
            return plant(sp < .52 ? PALE_MOSS_CARPET : sp < .81 ? MOSS_CARPET : RED_SHRUB);
        }
        if (!high && roll < .052 && hollow < .02 && slope < .48
                && ctx.patch(x,z,32,717,-692) > .12 && safe()) {
            // A single rosette seated in the turf; never build a stem out of solid blocks.
            boolean changed = replace(PALE_MOSS_BLOCK);
            return plant(species() < .69 ? BUSH : PALE_MOSS_CARPET) || changed;
        }
        double band = ctx.noise.value((x-z*.66)/10.0,(z+x*.66)/31.0);
        if (roll > (high ? .081 : .19)*stand(band,ctx.patch(x,z,7,260,240),.03)) return false;
        double sp = species();
        if (high && sp < .4) return plant(PALE_MOSS_CARPET);
        if (hollow > .075 && sp < .44) return plant(sp < .31 ? FERN : LARGE_FERN);
        return plant(sp < .30 ? TALL_DRY_GRASS : sp < .59 ? SHORT_DRY_GRASS
                : sp < .79 ? SHORT_GRASS : TALL_GRASS);
    }

    private boolean fen() {
        if (!DecorClearance.isSoil(ctx.get(x,g,z))) return false;
        if (roll < .045 && wet > 2) {
            relief();
            if (slope <= .085 && hollow >= -.025 && ctx.patch(x,z,12,1700,-3400) > .115 && pool()) return true;
        }
        boolean edge = nextToWater();
        boolean silt = edge && top == GRASS_BLOCK && species() > .68 && replace(MUD);
        if (!edge && roll > ((wet < 3.5 || top == MUD) ? .812 : .428)) return silt;
        relief();
        double cover = clump(16,.04 + .16*hollow);
        if (roll > (edge ? .58 : wet < 3.5 || top == MUD ? .38 : .20)*cover) return silt;
        double sp = species();
        if (edge && sp < .28 && plant(SUGAR_CANE)) return true;
        if (wet <= 3.5 || top == MUD || edge) {
            if (sp < .17 && !ctx.freezes(x,g+1,z)) return plant(FIREFLY_BUSH);
            if (edge && sp > .89 && plant(BIG_DRIPLEAF)) return true;
            return plant(sp < .34 ? LARGE_FERN : sp < .80 ? TALL_GRASS : FERN) || silt;
        }
        if (sp < .14 && hollow > -.02) return plant(BLUE_ORCHID);
        if (sp > .86 && canopy(false)) return plant(LILY_OF_THE_VALLEY);
        return plant(sp < .57 ? SHORT_GRASS : sp < .72 ? FERN : TALL_GRASS);
    }

    private boolean mire() {
        if (!DecorClearance.isSoil(ctx.get(x,g,z))) return false;
        boolean edge = wet <= 2 || nextToWater();
        boolean peat = edge && top != MUD && species() > .37 && replace(MUD);
        if (roll > (edge ? .534 : .396)) return peat;
        relief();
        if (roll > (edge ? .25 : .185)*clump(13,.015-.14*hollow)) return peat;
        double sp = species();
        if (edge) return plant(sp > .88 ? LILY_OF_THE_VALLEY : SHORT_DRY_GRASS) || peat;
        if (top == PALE_MOSS_BLOCK) return plant(sp < .70 ? PALE_MOSS_CARPET : RED_SHRUB);
        if (roll < .035 && hollow < -.02 && slope < .13 && top == MOSS_BLOCK
                && ctx.get(x,g+2,z).isAir() && isEnclosedSolidDepression() && safe()) {
            if (set(g+1,(sp < .45 ? PALE_MOSS_BLOCK : MOSS_BLOCK).defaultBlockState())) {
                g++;
                plant(sp < .45 ? PALE_MOSS_CARPET : RED_SHRUB);
                return true;
            }
        }
        if (sp < .33) return plant(RED_SHRUB);
        if (sp < .54) return plant(SWEET_BERRY_BUSH);
        if (sp < .77) return plant(MOSS_CARPET);
        return plant(sp < .88 ? FERN : hollow > 0 ? LARGE_FERN : PALE_MOSS_CARPET);
    }

    /** A grass patch with no real foliage above it never receives canopy litter. */
    private boolean canopy(boolean oak) {
        int ceiling = Math.min(g+42, ctx.chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG,x&15,z&15));
        for (int y = ceiling; y >= g+2; y--) {
            var block = ctx.get(x,y,z);
            if (block.is(BlockTags.LEAVES)) return !oak || block.is(OAK_LEAVES) || block.is(ACACIA_LEAVES);
        }
        return false;
    }

    // A shared understorey along the contact. Leave the canopy, wet hollows,
    // native plant restrictions and the biome's own decoration switches intact.
    private boolean seasonalForest(boolean humid) {
        if (wet >= 6 && roll < .62 && DecorClearance.isSoil(ctx.get(x,g,z))) {
            if (margins == null) margins = BiomeMargins.sample(ctx.state, settings,
                    ctx.generator.getBiomeSource(), ctx.field, ctx.x0, ctx.z0);
            double other = (humid ? margins.woodland : margins.monsoon).at(x-ctx.x0, z-ctx.z0);
            if (other > 0 && ctx.unit(0x7813C4L,x,z) < smooth(.02,.53,other)) {
                relief();
                if (hollow <= .10 && top != MUD && !nextToWater()) {
                    // Keep the shared grasses present in gaps without doubling
                    // their density on the sunny side of an otherwise thin stand.
                    if (roll >= .15 + .08 * clump(16,.015)) return false;
                    double sp = species();
                    if (canopy(false)) return plant(sp < .33 ? LEAF_LITTER : sp < .63 ? FERN : SHORT_GRASS);
                    return plant(sp < .17 ? SHORT_DRY_GRASS : sp > .76 ? BUSH : SHORT_GRASS);
                }
            }
        }
        return humid ? monsoon() : woodland();
    }

    private boolean woodland() {
        if (!DecorClearance.isSoil(ctx.get(x,g,z))) return false;
        double sun = clump(14,.01);
        if (roll >= .29 * sun && roll >= .24) return false;
        boolean shade = canopy(true);
        if (shade && roll < .16 && species() > .13) return plant(LEAF_LITTER);
        relief();
        if (!shade && wet > 10 && top == COARSE_DIRT && roll < .24 && hollow < .04)
            return replace(PACKED_MUD);
        if (roll >= (shade ? .21 : .29)*sun) return false;
        double sp = species();
        if (shade) return plant(sp < .77 ? SHORT_GRASS : BUSH);
        if (sp > .90 && hollow > .06 && top == GRASS_BLOCK) return plant(WILDFLOWERS);
        if (wet < 6 || sp < .44) return plant(SHORT_GRASS);
        return plant(sp < .60 ? SHORT_DRY_GRASS : sp < .71 ? TALL_DRY_GRASS
                : sp < .84 ? BUSH : DEAD_BUSH);
    }

    private boolean monsoon() {
        if (!DecorClearance.isSoil(ctx.get(x,g,z))) return false;
        relief();
        boolean moist = wet < 6 || nextToWater() || hollow > .10 || top == MUD || top == MOSS_BLOCK || top == PODZOL;
        double cover = clump(17,.02+.10*hollow);
        boolean canLitter = !moist && roll < .135 && wet > 9;
        if (roll > (moist ? .405 : .223)*cover && !canLitter) return false;
        boolean shade = canopy(false);
        if (canLitter && shade) return plant(LEAF_LITTER);
        if (roll > (moist ? .405 : .223)*cover) return false;
        double sp = species();
        if (moist && shade) {
            if (wet <= 3.5 && sp < .27 && plant(BIG_DRIPLEAF)) return true;
            if (sp < .25 && ctx.patch(x,z,10,1185,519) > .11) return bamboo();
            if (top == PODZOL && sp > .90 && plant(BROWN_MUSHROOM)) return true;
            return plant(sp < .40 ? LARGE_FERN : sp < .79 ? FERN : SHORT_GRASS);
        }
        if (moist && sp < .54) return plant(BUSH);
        if (sp < .22 && !shade && !moist) return plant(SHORT_DRY_GRASS);
        return plant(sp > .85 ? BUSH : SHORT_GRASS);
    }

    private boolean bamboo() {
        int height = 3 + (int)(ctx.unit(0x2AFAA1L,x,z)*4);
        for (int y = g+2; y<=g+height; y++) if (!ctx.get(x,y,z).isAir()) return false;
        if (!plant(BAMBOO)) return false;
        for (int y = g+2; y<=g+height; y++) {
            var leaves = y == g+height ? net.minecraft.world.level.block.state.properties.BambooLeaves.LARGE
                    : y >= g+height-2 ? net.minecraft.world.level.block.state.properties.BambooLeaves.SMALL
                    : net.minecraft.world.level.block.state.properties.BambooLeaves.NONE;
            if (!set(y,BAMBOO.defaultBlockState().setValue(BambooStalkBlock.LEAVES,leaves))) break;
        }
        return true;
    }

    // One jittered centre per 24 x 24 region. Even without any climate or rock
    // filter the mineral footprint is at most 13/576, with at most three tips.
    // Absolute coordinates make a vent crossing chunk boundaries order-independent.
    static final int VENT_CORE = 1, VENT_TIP = 2, VENT_CRUST = 3, VENT_RIM = 4;

    static int ventSlot(long seed, int x, int z) {
        int cx = Math.floorDiv(x,24), cz = Math.floorDiv(z,24);
        int dx = x - cx*24 - 4 - (int)(16*GradientNoise.unit(seed ^ 0x79C2B1L,cx,cz));
        if (Math.abs(dx) > 3) return 0;
        int dz = z - cz*24 - 4 - (int)(16*GradientNoise.unit(seed ^ 0x79C2B2L,cx,cz));
        int radius = Math.abs(dx) + Math.abs(dz);
        if (radius > 3) return 0;
        if (radius == 0) return VENT_CORE;
        double u = GradientNoise.unit(seed ^ 0x79C2B3L,x,z);
        if (radius == 3) return u < .35 ? VENT_RIM : 0;
        if (radius == 2) return u < .56 ? VENT_CRUST : VENT_RIM;
        int direction = dx == 1 ? 0 : dz == 1 ? 1 : dx == -1 ? 2 : 3;
        int first = (int)(4*GradientNoise.unit(seed ^ 0x79C2B4L,cx,cz));
        int tips = 1 + (int)(3*GradientNoise.unit(seed ^ 0x79C2B5L,cx,cz));
        return ((direction-first)&3) < tips ? VENT_TIP : VENT_CRUST;
    }

    private boolean volcanic() {
        boolean flow = top == BASALT || top == BLACKSTONE || top == SMOOTH_BASALT;
        if (!flow && top != TUFF && top != COARSE_DIRT && top != GRAVEL
                && top != GRASS_BLOCK && top != PALE_MOSS_BLOCK && top != MOSS_BLOCK) return false;
        // The broad heat anomaly selects a region. Only small, spatially separated
        // fractures in that region can discharge gas. No per-column scatter of spikes.
        if ((flow || top == TUFF || top == COARSE_DIRT) && wet > 4 && ctx.decorEnabled(currentBiome, DecorCategory.SURFACE_DEBRIS)) {
            int slot = ventSlot(ctx.seed,x,z);
            if (slot != 0 && ctx.noise.value(x/120.0,z/120.0) + .38*ctx.patch(x,z,13,811,-157) > .58
                    && activeGround() && safe() && ctx.get(x,g+1,z).isAir()) {
                double sp = species();
                if (slot == VENT_RIM) return replace(sp < .18 ? CALCITE : TUFF);
                if (slot == VENT_CORE && sp < .34) return replace(MAGMA_BLOCK);
                boolean changed = replace(sp < .14 ? POTENT_SULFUR : SULFUR);
                if (changed && slot == VENT_TIP)
                    set(g+1,SULFUR_SPIKE.defaultBlockState().setValue(SpeleothemBlock.TIP_DIRECTION,Direction.UP));
                return changed;
            }
        }
        if (roll >= .265) return false;
        relief();
        if (roll < .11 && (flow || top == TUFF) && slope < .6 && wind(ctx.noise,x,z) > .12)
            return plant(flow ? BLACKSTONE_SLAB : TUFF_SLAB);
        if (roll > .124*clump(16,.17*hollow)) return false;
        boolean damp = terrain.moisture(x&15,z&15) > -.10 || wet < 4;
        double sp = species();
        if (damp && sp < .68) {
            if (sp < .18 && slope > .20) {
                for (var d : Direction.Plane.HORIZONTAL) {
                    if (!ctx.get(x+d.getStepX(),g+1,z+d.getStepZ()).isAir()
                            && set(g+1,GLOW_LICHEN.defaultBlockState().setValue(GlowLichenBlock.getFaceProperty(d),true)))
                        return true;
                }
            }
            return plant(sp < .39 ? PALE_MOSS_CARPET : MOSS_CARPET);
        }
        if (flow || top == TUFF || top == GRAVEL) return false;
        return plant(sp < .87 ? SHORT_DRY_GRASS : sp < .94 ? DEAD_BUSH : BUSH);
    }

    private boolean activeGround() {
        if (!volcanoWorldLoaded) {
            volcanoWorldLoaded = true;
            volcanoWorld = LandformDensity.world(ctx.state, settings);
        }
        if (volcanoWorld == null || volcanoWorld.volcanicGround(x,z) < .74) return false;
        for (Object s : volcanoWorld.near(x,z)) {
            if (s instanceof Landforms.Volcano v && v.stage != Landforms.Stage.EXTINCT
                    && Math.hypot(x-v.x,z-v.z) < 1.10*v.radius) return true;
        }
        return false;
    }

    boolean cloudFringe(int x, int g, int z, HydroField.Column c) {
        this.currentBiome = CLOUD_FOREST;
        double u = ctx.unit(0x238FF31L,x,z);
        if (u > .036) return false;
        column(x,g,z);
        if (c.wetDistance <= 2.5 && c.nearWater >= g-2 && u < .015 && canopy(false)
                && !ctx.freezes(x,g+1,z) && plant(BIG_DRIPLEAF)) return true;
        if (!ctx.decorEnabled(CLOUD_FOREST, DecorCategory.FUNGI_LITTER)) return false;
        relief();
        if (CloudMoisture.immersion(g,terrain.moisture(x&15,z&15)) <= .65 || !safe()) return false;
        for (int h = g+4; h <= g+14; h++) {
            var support = ctx.get(x,h,z);
            if (!support.is(BlockTags.LEAVES) && !(support.getBlock() instanceof dev.freshgenerator.tree.DynamicBranchBlock))
                continue;
            if (!ctx.get(x,h-1,z).isAir() || !ctx.get(x,h-2,z).isAir() || ctx.nearArtificial(x,h-1,z)) return false;
            var tip = PALE_HANGING_MOSS.defaultBlockState().setValue(HangingMossBlock.TIP,true);
            if (!set(h-1,tip)) return false;
            if (h > g+5 && u < .01 && set(h-2,tip))
                ctx.set(x,h-1,z,tip.setValue(HangingMossBlock.TIP,false));
            return true;
        }
        return false;
    }
}
