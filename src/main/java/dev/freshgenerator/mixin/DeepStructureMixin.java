package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.freshgenerator.landform.CaveRoomDensity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.structure.Structure;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.Optional;
import java.util.Set;

/** No ancient city or trial chambers where a great breakdown chamber of the current world opens (user request 26.11:
 * "crumbs" in the chambers). Their pieces stand at their native depth whatever the cave around them; the dome of a
 * chamber carved the rock around and under them, and parts of an ancient city hung in the air of the chamber - deepslate
 * bricks, slabs, sculk and a chest (seed 31337 X480 Z152 Y-51: 755 blocks in 43 pieces, the largest 643). The structure
 * simply does not start there, decided on the generation point: the world, /locate and explorer maps all ask this
 * method, so none of them points at a structure that is not there. About one site in fifteen is lost. Surface
 * structures keep off the landforms of the current world the same way (LandformMaterials.noBuild). */
@Mixin(Structure.class)
abstract class DeepStructureMixin {
    private static final Set<String> DEEP = Set.of("minecraft:ancient_city", "minecraft:trial_chambers");
    /** Structures of the underground step that lie just under the surface. */
    private static final Set<String> NEAR_SURFACE = Set.of("minecraft:trail_ruins");
    /** Largest extent of these structures around their start (the jigsaw max_distance_from_center) and their depth
     * band (ancient city pieces Y-51 to about Y-10, trial chambers start at Y-40 to Y-20). */
    private static final int REACH = 116, Y_MIN = -66, Y_MAX = 6;
    /** How far the body of trial chambers reaches under their start (their halls, BODY_DEPTHS to 34 and a margin). */
    private static final int TRIAL_BELOW = 40;

    @ModifyReturnValue(method = "findValidGenerationPoint", at = @At("RETURN"))
    private Optional<Structure.GenerationStub> freshgenerator$noStructureInChamber(Optional<Structure.GenerationStub> stub,
                                                                                    @Local(argsOnly = true) Structure.GenerationContext context) {
        if (stub.isEmpty() || !(context.chunkGenerator() instanceof NoiseBasedChunkGenerator noise)) return stub;
        Structure self = (Structure) (Object) this;
        Identifier id = context.registryAccess() instanceof net.minecraft.core.RegistryAccess access
                ? access.lookupOrThrow(Registries.STRUCTURE).getKey(self) : null;
        if (id != null && MARINE.contains(id.toString()) && onIsland(stub, context, noise, id.toString())) return Optional.empty();
        // Nor over a submarine canyon (SeaCanyons): the start stands on the floor at its centre, and a wreck across a canyon
        // wall hung over the cut or sank into the wall (audit 30.11: 6 of 104 ocean structures of seed 20261130 stood over
        // the cut once the canyons were cut as the model has them).
        if (id != null && MARINE.contains(id.toString())
                && overCanyon(stub.get().position(), context, noise, id.toString().equals("minecraft:monument") ? 32 : 14)) return Optional.empty();
        // No wreck, ruin, monument or ocean portal in a sea biome far from the sea (CoastBiomes: dry land or inland pocket).
        if (id != null && MARINE.contains(id.toString())
                && dev.freshgenerator.hydrology.HydrologyDensity.field(context.randomState(), noise.generatorSettings().value()) != null
                && dev.freshgenerator.hydrology.CoastBiomes.inland(context.randomState(), noise.generatorSettings().value(),
                        stub.get().position().getX(), stub.get().position().getZ())) return Optional.empty();
        // Buried treasure only on true coastal beaches (not on false inland beaches or high slopes).
        if (id != null && id.toString().equals("minecraft:buried_treasure")) {
            var field = dev.freshgenerator.hydrology.HydrologyDensity.field(context.randomState(), noise.generatorSettings().value());
            if (field != null) {
                BlockPos tp = stub.get().position();
                if (field.model().terrain().at(tp.getX(), tp.getZ()) > dev.freshgenerator.hydrology.CoastBiomes.BEACH_TOP
                        || dev.freshgenerator.hydrology.CoastBiomes.inland(context.randomState(), noise.generatorSettings().value(), tp.getX(), tp.getZ())) {
                    return Optional.empty();
                }
            }
        }
        if (self.step() == GenerationStep.Decoration.SURFACE_STRUCTURES) return onLandform(stub, context, noise, self) ? Optional.empty() : stub;
        // Trail ruins lie buried just under the surface (their step is the underground structures'): the fill round them
        // stood as a box of 25 x 18 blocks with straight faces on the inner wall of a fresh crater (audit of c3dd6c0b, seed
        // -4756493632494684 X-16095 Z-14827). They keep off the landforms as the surface structures do.
        if (id != null && NEAR_SURFACE.contains(id.toString())) return onLandform(stub, context, noise, self) ? Optional.empty() : stub;
        if (id == null || !DEEP.contains(id.toString())) return stub;
        if (underDeepSea(stub, context)) return Optional.empty();
        // Trial chambers keep out of the deep dark with their body, not only with their start: the halls hang 20-35 blocks
        // below it, and the deep dark of the cave layer (from about Y-22 down) put sculk into them (audit 30.11, seed
        // 777777 X-495 Z-208: start at Y-21 just above the deep dark, halls down to Y-51 in it, 94% of the box).
        // Current world only: other worlds keep their native trial chambers (code review 30.11).
        if (id.toString().equals("minecraft:trial_chambers") && dev.freshgenerator.underground.FreshWorld.is(noise)
                && bodyInDeepDark(stub.get().position(), context)) return Optional.empty();
        BlockPos p = stub.get().position();
        // Nor in a hall of the cave biomes (CaveHalls): a city or chambers cut into its forest, ice or columns. The body of
        // the structure round its start against the domes of the halls (a box of the halls round a whole region of the start
        // lost a third of the ancient cities that no hall reached, audit 01.12): a city spreads about 60 blocks round its
        // centre down to its floor near Y-51; trial chambers about 45 round, and both ways from their start - their halls
        // hang 20-35 blocks under it (the body check above), and from 10 under the start a hall of a cave biome 10-35 blocks
        // down was not seen (code review 01.12).
        var halls = dev.freshgenerator.landform.CaveHallDensity.model(context.randomState(), noise.generatorSettings().value());
        boolean city = id.toString().equals("minecraft:ancient_city");
        int reach = city ? 64 : 48;
        double low = city ? Y_MIN - 4 : p.getY() - TRIAL_BELOW, high = city ? p.getY() + 20 : p.getY() + 40;
        if (halls != null && halls.intersects(p.getX() - reach, low, p.getZ() - reach, p.getX() + reach, high, p.getZ() + reach)) return Optional.empty();
        var field = dev.freshgenerator.hydrology.HydrologyDensity.field(context.randomState(), noise.generatorSettings().value());
        if (field != null && dev.freshgenerator.underground.IceLavaCraters.intersects(context.randomState(), noise, field,
                dev.freshgenerator.landform.LandformDensity.world(context.randomState(), noise.generatorSettings().value()),
                new net.minecraft.world.level.levelgen.structure.BoundingBox(p.getX() - reach, (int) low, p.getZ() - reach,
                        p.getX() + reach, (int) high, p.getZ() + reach))) return Optional.empty();
        CaveRoomDensity.Model rooms = CaveRoomDensity.model(context.randomState(), noise.generatorSettings().value());
        if (rooms == null) return stub;
        return rooms.domesTouch(p.getX() - REACH, Y_MIN, p.getZ() - REACH, p.getX() + REACH, Y_MAX, p.getZ() + REACH) ? Optional.empty() : stub;
    }

    /** Points of a trial chambers' body round its start (blocks) where the biome is read: the centre and four points 40
     * blocks out, 10, 22 and 34 blocks below the start. */
    private static final int[][] BODY = {{0, 0}, {40, 0}, {-40, 0}, {0, 40}, {0, -40}};
    private static final int[] BODY_DEPTHS = {10, 22, 34};
    private static boolean bodyInDeepDark(BlockPos p, Structure.GenerationContext context) {
        for (int dy : BODY_DEPTHS) for (int[] o : BODY) {
            var b = context.noiseBiomeResolver().getNoiseBiome(net.minecraft.core.QuartPos.fromBlock(p.getX() + o[0]),
                    net.minecraft.core.QuartPos.fromBlock(p.getY() - dy), net.minecraft.core.QuartPos.fromBlock(p.getZ() + o[1]));
            if (b.is(net.minecraft.world.level.biome.Biomes.DEEP_DARK)) return true;
        }
        return false;
    }

    /** Lowest sea floor over which an ancient city or trial chambers may lie, and the ring it is sampled on. Their pieces
     * reach about Y12 (trial chambers starting at Y-20 rose to Y12 with their stone shell to Y16), below the native sea
     * floor of Y30-50; the deep ocean of the current world (29.11, floor down to Y-37) let them stand out of the sea floor
     * as a mound of stone with straight walls (seed 42 X7170 Z-2620). The structure does not start there. */
    private static final int DEEP_SEA_FLOOR = 30;
    /** Rings the floor is sampled on, out to the reach of the structure (code review 29.11 #7: one ring of eight points
     * at 96 blocks left 75 blocks of arc and 20 of reach between them - a narrow trench passed unseen). */
    private static final int[] FLOOR_RINGS = {48, 96, REACH};
    private static boolean underDeepSea(Optional<Structure.GenerationStub> stub, Structure.GenerationContext context) {
        if (!(context.chunkGenerator() instanceof NoiseBasedChunkGenerator noise)) return false;
        var field = dev.freshgenerator.hydrology.HydrologyDensity.field(context.randomState(), noise.generatorSettings().value());
        if (field == null) return false;
        // The ground of the drainage model (cached grid corners: points on its 4-block grid cost one evaluation), not
        // full noise columns: those held the structure start.
        var ground = field.model().terrain();
        BlockPos p = stub.get().position();
        if (ground.corner(p.getX() & ~3, p.getZ() & ~3) < DEEP_SEA_FLOOR) return true;
        for (int ring : FLOOR_RINGS) for (int k = 0; k < 16; k++) {
            double a = k * Math.PI / 8;
            int x = p.getX() + (int) Math.round(Math.cos(a) * ring), z = p.getZ() + (int) Math.round(Math.sin(a) * ring);
            if (ground.corner(x & ~3, z & ~3) < DEEP_SEA_FLOOR) return true;
        }
        return false;
    }

    /** Whether a submarine canyon cuts the sea floor more than three blocks deep at the start or on a ring of reach round it. */
    private static boolean overCanyon(BlockPos p, Structure.GenerationContext context, NoiseBasedChunkGenerator noise, int reach) {
        var field = dev.freshgenerator.hydrology.HydrologyDensity.field(context.randomState(), noise.generatorSettings().value());
        if (field == null) return false;
        var model = field.model();
        var ground = model.terrain();
        for (int k = -1; k < 8; k++) {
            double a = k * Math.PI / 4;
            int x = k < 0 ? p.getX() : p.getX() + (int) Math.round(Math.cos(a) * reach), z = k < 0 ? p.getZ() : p.getZ() + (int) Math.round(Math.sin(a) * reach);
            double h0 = ground.at(x, z);
            if (h0 < dev.freshgenerator.core.hydro.HydroModel.SEA_LEVEL - dev.freshgenerator.core.hydro.SeaCanyons.FADE_NONE
                    && h0 - model.canyons().floor(x, z, h0) > 3) return true;
        }
        return false;
    }

    /** Marine structures and the highest island ground they may stand on: wrecks, ruins and monuments under at least
     * three blocks of water, a beached wreck on the shore. */
    private static final Set<String> MARINE = Set.of("minecraft:shipwreck", "minecraft:shipwreck_beached", "minecraft:ocean_ruin_cold",
            "minecraft:ocean_ruin_warm", "minecraft:monument", "minecraft:ruined_portal_ocean");

    /** Marine structures keep off the land of volcanic islands (audit 26.11 Opus N-2: they pick their place by the ocean
     * biome, which the island kept - 20 of 28 ocean ruins and 20 of 24 shipwrecks round three islands stood on land up
     * to Y108, a wreck on a basalt slope at Y101, seed 7391827364 X-3676 Z-5967). The start and four points 16 blocks
     * round it (a ruin cluster spreads) must lie where the island ground stays under the water. */
    private static boolean onIsland(Optional<Structure.GenerationStub> stub, Structure.GenerationContext context,
                                    NoiseBasedChunkGenerator noise, String id) {
        var landforms = dev.freshgenerator.landform.LandformDensity.world(context.randomState(), noise.generatorSettings().value());
        if (landforms == null) return false;
        BlockPos p = stub.get().position();
        double top = id.equals("minecraft:shipwreck_beached") ? 66 : 59;
        for (int k = -1; k < 4; k++) {
            int x = p.getX() + (k < 0 ? 0 : k == 0 ? 16 : k == 1 ? -16 : 0), z = p.getZ() + (k == 2 ? 16 : k == 3 ? -16 : 0);
            double g = landforms.islandGround(x, z);
            if (!Double.isNaN(g) && g > top) return true;
        }
        return false;
    }

    /** Surface structures (villages, outposts, temples, camps, surface portals) keep off volcano cones, active volcanoes,
     * fresh craters, rifts and ponors (LandformMaterials.noBuild) and the holes the noise cuts through the ground (inHole):
     * their start and eight points round it - 48 blocks out for a jigsaw village or outpost, 12 for a single building -
     * and twelve points 96 blocks out for a jigsaw. A village does not start on steep ground either (VillageSite). */
    private static boolean onLandform(Optional<Structure.GenerationStub> stub, Structure.GenerationContext context,
                                      NoiseBasedChunkGenerator noise, Structure self) {
        var landforms = dev.freshgenerator.landform.LandformDensity.world(context.randomState(), noise.generatorSettings().value());
        if (landforms == null) return false;
        BlockPos p = stub.get().position();
        if (landforms.noBuild(p.getX(), p.getZ()) || inHole(landforms, context, noise, p.getX(), p.getZ())) return true;
        boolean jigsaw = self instanceof net.minecraft.world.level.levelgen.structure.structures.JigsawStructure;
        int reach = jigsaw ? 48 : 12;
        for (int k = 0; k < 8; k++) {
            double a = k * Math.PI / 4;
            int x = p.getX() + (int) Math.round(Math.cos(a) * reach), z = p.getZ() + (int) Math.round(Math.sin(a) * reach);
            if (landforms.noBuild(x, z) || inHole(landforms, context, noise, x, z)) return true;
        }
        // A village spreads beyond 48 blocks: a second ring at 96 keeps its outer houses off the dolines of the ponors, and
        // off the skylights of the halls, the windows of the lava tubes and the collapse dolines too (code audit 01.12 M-11:
        // the ring read noBuild only, and a house 50-96 blocks out could stand over a shaft).
        if (jigsaw) for (int k = 0; k < 12; k++) {
            double a = k * Math.PI / 6;
            int x = p.getX() + (int) Math.round(Math.cos(a) * 96), z = p.getZ() + (int) Math.round(Math.sin(a) * 96);
            if (landforms.noBuild(x, z) || inHole(landforms, context, noise, x, z)) return true;
        }
        // Keep surface structures off dry endorheic salt flats (playas).
        var fieldForPlaya = dev.freshgenerator.hydrology.HydrologyDensity.field(context.randomState(), noise.generatorSettings().value());
        if (fieldForPlaya != null && fieldForPlaya.playaAt(p.getX(), p.getZ()) != dev.freshgenerator.core.hydro.HydroModel.NO_WATER) {
            var col = new dev.freshgenerator.core.hydro.HydroField.Column();
            fieldForPlaya.column(p.getX(), p.getZ(), col);
            if (col.playa != dev.freshgenerator.core.hydro.HydroModel.NO_WATER) return true;
        }
        // No village on steep ground (code audit K-07, audit 01.12: houses in cuts of 14-28 blocks and over drops).
        if (jigsaw) {
            var id = context.registryAccess() instanceof net.minecraft.core.RegistryAccess access
                    ? access.lookupOrThrow(Registries.STRUCTURE).getKey(self) : null;
            var field = dev.freshgenerator.hydrology.HydrologyDensity.field(context.randomState(), noise.generatorSettings().value());
            if (id != null && field != null && dev.freshgenerator.village.VillageTerrainPlan.villageId(id.toString())) {
                var ground = field.model().terrain();
                if (dev.freshgenerator.village.VillageSite.unfit((gx, gz) -> ground.corner((int) gx, (int) gz), p.getX(), p.getZ())) return true;
            }
        }
        return false;
    }

    /** Whether (x, z) lies in a hole the noise fill cuts through the ground: the window of a lava tube or the mouth of a
     * collapse doline (its funnel). The start's height comes from the noise column with those holes cut, and a house stood
     * at the bottom of the shaft (code review 30.11). */
    private static boolean inHole(dev.freshgenerator.landform.LandformDensity.World landforms, Structure.GenerationContext context,
                                  NoiseBasedChunkGenerator noise, int x, int z) {
        double[] tube = dev.freshgenerator.core.LavaTubes.span(landforms.near(x, z), x, z);
        if (tube != null && tube[2] > 0) return true;
        // The skylight of a garden hall of the lush caves (CaveHalls): its funnel and a margin round it - every candidate,
        // whether it opened or not (no drainage model is read here).
        var halls = dev.freshgenerator.landform.CaveHallDensity.model(context.randomState(), noise.generatorSettings().value());
        if (halls != null && halls.skyCandidateNear(x, z, 8)) return true;
        CaveRoomDensity.Model rooms = CaveRoomDensity.model(context.randomState(), noise.generatorSettings().value());
        var field = dev.freshgenerator.hydrology.HydrologyDensity.field(context.randomState(), noise.generatorSettings().value());
        if (rooms == null || field == null) return false;
        var room = rooms.near(x, z);
        var terrain = field.model().terrain();
        var d = room == null ? null : dev.freshgenerator.core.Dolines.of(room, terrain::at);
        if (d == null) return false;
        double ground = terrain.at(d.topX(), d.topZ()), mx = d.axisX(ground), mz = d.axisZ(ground);
        return Math.hypot(x - mx, z - mz) < d.radius() * 2 + 12;
    }
}
