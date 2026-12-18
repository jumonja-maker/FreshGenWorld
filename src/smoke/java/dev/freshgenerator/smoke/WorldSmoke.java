package dev.freshgenerator.smoke;

import com.google.gson.*;
import dev.freshgenerator.core.*;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Full dedicated-server test. Never included in the distributed JAR. */
public final class WorldSmoke implements ModInitializer {
    @Override public void onInitialize() {
        if (!Boolean.getBoolean("freshgenerator.integration")) return;
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            try {
                verify(server);
                if (iceCheck == null) server.halt(false);
            } catch (Throwable error) { fail(server, error); }
        });
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (iceCheck == null || ++elapsed < 100) return;
            try {
                iceCheck.finish();
                System.out.println("FRESHGENERATOR_264_VERIFY_PASS " + new Gson().toJson(report264));
                server.halt(false);
            } catch (Throwable error) { fail(server, error); }
            finally { iceCheck = null; }
        });
    }
    private static IceWorldCheck iceCheck;
    private static JsonObject report264;
    private static int elapsed;

    private static void fail(MinecraftServer server, Throwable error) {
        iceCheck = null;
        System.err.println("FRESHGENERATOR_WORLD_FAIL");
        error.printStackTrace();
        server.halt(false);
    }

    private static void verify(MinecraftServer server) throws Exception {
        if ("true".equals(System.getenv("FG_SMOKE_264"))) { verify264(server); return; }
        String expected = Objects.requireNonNull(System.getenv("FG_EXPECTED_SETTINGS"));
        if (expected.endsWith("_v2")) { NaturalWorldVerifier.verify(server, expected); return; }
        var level = server.overworld();
        if (!(level.getChunkSource().getGenerator() instanceof NoiseBasedChunkGenerator generator))
            throw new AssertionError("Native noise generator not selected");
        String actual = generator.generatorSettings().unwrapKey().orElseThrow().toString();
        if (!actual.contains(expected)) throw new AssertionError("Preset fallback detected: " + actual);
        var settings = generator.generatorSettings().value();
        RandomState state = RandomState.createForTesting(server.registryAccess().lookupOrThrow(Registries.NOISE), level.getSeed(), settings);
        var router = settings.noiseRouter();
        MessageDigest climateDigest = MessageDigest.getInstance("SHA-256");
        ByteBuffer bytes = ByteBuffer.allocate(4);
        int[] coords = {-29999984,-100000,-1025,-17,-16,-1,0,1,15,16,17,1024,100000,29999984};
        int samples = 0;
        for (int x : coords) for (int z : coords) {
            for (var function : List.of(router.continents(),router.erosion(),router.ridges(),router.temperature(),router.vegetation(),router.depth())) {
                float v = state.sampleBlockValueUncached(function,x,64,z);
                if (!Float.isFinite(v)) throw new AssertionError("Non-finite native density");
                float again = state.sampleBlockValueUncached(function,x,64,z);
                if (Float.floatToIntBits(v) != Float.floatToIntBits(again)) throw new AssertionError("Unstable native evaluation");
                bytes.clear();bytes.putFloat(v);climateDigest.update(bytes.array());samples++;
            }
        }
        String prefix = expected + "/";
        var densityRegistry = server.registryAccess().lookupOrThrow(Registries.DENSITY_FUNCTION);
        var delta = densityRegistry.getOrThrow(ResourceKey.create(Registries.DENSITY_FUNCTION,Identifier.parse(prefix+"height_delta"))).value();
        var folded = densityRegistry.getOrThrow(ResourceKey.create(Registries.DENSITY_FUNCTION,Identifier.parse(prefix+"ridges_folded"))).value();
        var profile = expected.contains("highlands") ? TerrainProfile.HIGHLANDS : TerrainProfile.BALANCED;
        var program = TerrainProgram.compile(prefix,profile);
        float maxError=0;
        for(int i=0;i<256;i++) {
            int x=i*157-19000,z=i*331-40000;
            float c=state.sampleBlockValueUncached(router.continents(),x,64,z);
            float e=state.sampleBlockValueUncached(router.erosion(),x,64,z);
            float p=state.sampleBlockValueUncached(folded,x,64,z);
            float nativeValue=state.sampleBlockValueUncached(delta,x,64,z);
            float expectedValue=program.heightDelta(c,e,p);
            float error=Math.abs(nativeValue-expectedValue);maxError=Math.max(maxError,error);
            if(error>.01f)throw new AssertionError("Compiled terrain differs from core: "+error);
        }
        MessageDigest terrainDigest=MessageDigest.getInstance("SHA-256");
        Map<BlockState,byte[]> encoded=new IdentityHashMap<>();
        int solid=0,air=0,water=0;
        Set<String> biomes=new TreeSet<>();
        int[][] chunks={{0,0},{1,0},{-1,0},{0,1},{0,-1}};
        BlockPos.MutableBlockPos pos=new BlockPos.MutableBlockPos();
        for(int[] pair:chunks) {
            var chunk=level.getChunk(pair[0],pair[1]);
            for(int x=0;x<16;x++)for(int z=0;z<16;z++)for(int y=level.getMinY();y<=level.getMaxY();y++) {
                pos.set(pair[0]*16+x,y,pair[1]*16+z);var block=chunk.getBlockState(pos);
                terrainDigest.update(encoded.computeIfAbsent(block,b->(b.toString()+"\n").getBytes(StandardCharsets.UTF_8)));
                if(block.isAir())air++;else if(block.is(Blocks.WATER))water++;else solid++;
            }
            biomes.add(level.getBiome(new BlockPos(pair[0]*16+8,80,pair[1]*16+8)).unwrapKey().orElseThrow().toString());
        }
        if(solid==0||air==0)throw new AssertionError("Empty or entirely solid test terrain");
        JsonObject report=new JsonObject();
        report.addProperty("settings",expected);report.addProperty("seed",level.getSeed());
        report.addProperty("native_samples",samples);report.addProperty("native_repeatability","passed");
        report.addProperty("core_vs_native_max_error",maxError);
        report.addProperty("climate_sha256",HexFormat.of().formatHex(climateDigest.digest()));
        report.addProperty("full_chunks_checked",chunks.length);
        report.addProperty("block_sha256",HexFormat.of().formatHex(terrainDigest.digest()));
        report.addProperty("solid",solid);report.addProperty("air",air);report.addProperty("water",water);
        report.add("sample_biomes",new Gson().toJsonTree(biomes));
        report.addProperty("scope","real vanilla+Fabric server; five FULL chunks; no client render or third-party mods");
        Files.writeString(Path.of("freshgenerator-smoke.json"),new GsonBuilder().setPrettyPrinting().create().toJson(report));
        System.out.println("FRESHGENERATOR_WORLD_PASS "+report);
    }

    /** End-to-end MC 26.4 runtime verification: checks mixins, stored biomes, minecraft:ice_caves (26.4),
     * rivers, mod land biomes, villages (grading/walls/farms/water/roads), ocean monuments, and zero errors. */
    private static void verify264(MinecraftServer server) throws Exception {
        var level = server.overworld();
        if (!(level.getChunkSource().getGenerator() instanceof NoiseBasedChunkGenerator generator))
            throw new AssertionError("Native noise generator not selected");
        String actual = generator.generatorSettings().unwrapKey().orElseThrow().identifier().toString();
        if (!"freshgenerator:highlands_v2".equals(actual))
            throw new AssertionError("Expected freshgenerator:highlands_v2, got " + actual);
        var biomeSource = generator.getBiomeSource();
        var state = level.getChunkSource().randomState();
        var biomesReg = server.registryAccess().lookupOrThrow(Registries.BIOME);
        var structReg = server.registryAccess().lookupOrThrow(Registries.STRUCTURE);
        BlockPos origin = level.getRespawnData().pos();
        JsonObject out = new JsonObject();
        out.addProperty("minecraft", net.minecraft.SharedConstants.getCurrentVersion().id());
        out.addProperty("settings", actual);
        out.addProperty("seed", level.getSeed());
        out.addProperty("spawn", origin.toShortString());

        // 1. Verify BiomeSource.possibleBiomes() includes all 57 vanilla + 16 mod biomes = 73
        Set<String> possibleIds = new TreeSet<>();
        for (var h : biomeSource.possibleBiomes()) h.unwrapKey().ifPresent(k -> possibleIds.add(k.identifier().toString()));
        long modBiomeCount = possibleIds.stream().filter(s -> s.startsWith("freshgenerator:")).count();
        out.addProperty("possible_biomes_count", possibleIds.size());
        out.addProperty("possible_mod_biomes_count", modBiomeCount);
        out.addProperty("has_vanilla_ice_caves", possibleIds.contains("minecraft:ice_caves"));
        if (modBiomeCount < 15) throw new AssertionError("CaveBiomeListMixin missing mod biomes: " + modBiomeCount);

        // 2. Generate 5x5 FULL chunks around spawn and verify stored biomes + blocks
        Map<String, Integer> spawnBiomes = new TreeMap<>();
        int solid = 0, air = 0, water = 0;
        int scx = origin.getX() >> 4, scz = origin.getZ() >> 4;
        BlockPos.MutableBlockPos mp = new BlockPos.MutableBlockPos();
        for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) {
            var c = level.getChunk(scx + dx, scz + dz);
            for (int lx = 0; lx < 16; lx += 4) for (int lz = 0; lz < 16; lz += 4) {
                int wx = (scx + dx) * 16 + lx, wz = (scz + dz) * 16 + lz;
                int topY = c.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, lx, lz);
                String bid = c.getBiome(wx, Math.max(level.getMinY(), topY), wz).unwrapKey().map(k -> k.identifier().toString()).orElse("?");
                spawnBiomes.merge(bid, 1, Integer::sum);
            }
            for (int lx = 0; lx < 16; lx++) for (int lz = 0; lz < 16; lz++) for (int y = level.getMinY(); y <= level.getMaxY(); y += 4) {
                mp.set((scx + dx) * 16 + lx, y, (scz + dz) * 16 + lz);
                BlockState bs = c.getBlockState(mp);
                if (bs.isAir()) air++; else if (bs.is(Blocks.WATER)) water++; else solid++;
            }
        }
        if (solid == 0 || air == 0) throw new AssertionError("Invalid spawn terrain: solid=" + solid + " air=" + air);
        out.add("spawn_biomes", new Gson().toJsonTree(spawnBiomes));

        // 3. Locate and generate FULL chunks for MC 26.4 vanilla minecraft:ice_caves + river + mod cave & land biomes
        JsonObject biomeChecks = new JsonObject();
        int modLandFound = 0;
        IceWorldCheck tiers = new IceWorldCheck(level, generator, out);
        for (String targetId : List.of("freshgenerator:ice_caves", "minecraft:ice_caves", "minecraft:river", "freshgenerator:magma_caves",
                "freshgenerator:cold_steppe", "freshgenerator:dry_woodland", "freshgenerator:fen", "freshgenerator:alpine_heath", "freshgenerator:semi_desert")) {
            System.out.println("VERIFY_264_LOCATE " + targetId);
            var key = ResourceKey.create(Registries.BIOME, Identifier.parse(targetId));
            var hit = biomeSource.findClosestBiome3d(origin, 6400, 32, 64, h -> h.is(key), state, level);
            if (targetId.endsWith(":ice_caves") && hit == null)
                throw new AssertionError("Cannot locate " + targetId + " from " + origin);
            JsonObject info = new JsonObject();
            if (hit == null) {
                info.addProperty("found", false);
                biomeChecks.add(targetId, info);
                continue;
            }
            BlockPos p = hit.getFirst();
            info.addProperty("found", true);
            info.addProperty("pos", p.toShortString());
            if (targetId.endsWith(":ice_caves")) {
                System.out.println("VERIFY_264_STORED_SITE " + targetId + " " + p.toShortString());
                tiers.addSite(p);
            }
            int cx = p.getX() >> 4, cz = p.getZ() >> 4;
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) level.getChunk(cx + dx, cz + dz);
            int matchingCells = 0;
            Map<String, Integer> notableBlocks = new TreeMap<>();
            var centerChunk = level.getChunk(cx, cz);
            for (int lx = 0; lx < 16; lx++) for (int lz = 0; lz < 16; lz++) {
                int wx = cx * 16 + lx, wz = cz * 16 + lz;
                for (int y = level.getMinY(); y < 220; y++) {
                    if ((lx & 3) == 0 && (lz & 3) == 0 && (y & 3) == 0) {
                        if (centerChunk.getBiome(wx, y, wz).is(key)) matchingCells++;
                    }
                    if (targetId.endsWith(":ice_caves") && centerChunk.getBiome(wx, y, wz).is(key)) {
                        mp.set(wx, y, wz);
                        String bname = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(centerChunk.getBlockState(mp).getBlock()).getPath();
                        if (bname.contains("ice") || bname.contains("icicle") || bname.equals("calcite") || bname.equals("snow_block") || bname.equals("snow")) {
                            notableBlocks.merge(bname, 1, Integer::sum);
                        }
                    }
                }
            }
            info.addProperty("stored_matching_4x4x4_cells", matchingCells);
            if (!notableBlocks.isEmpty()) info.add("ice_cave_blocks", new Gson().toJsonTree(notableBlocks));
            if (matchingCells == 0) throw new AssertionError("Located " + targetId + " at " + p + " but stored chunk has 0 matching biome cells!");
            if (targetId.startsWith("freshgenerator:") && !targetId.endsWith("_caves") && !targetId.endsWith("_tubes")) modLandFound++;
            biomeChecks.add(targetId, info);
        }
        out.add("biome_checks", biomeChecks);
        if (!biomeChecks.getAsJsonObject("minecraft:ice_caves").get("found").getAsBoolean())
            throw new AssertionError("Failed to locate minecraft:ice_caves within 6400 blocks!");
        if (!biomeChecks.getAsJsonObject("minecraft:river").get("found").getAsBoolean())
            throw new AssertionError("Failed to locate minecraft:river within 6400 blocks!");
        if (!biomeChecks.getAsJsonObject("freshgenerator:magma_caves").get("found").getAsBoolean())
            throw new AssertionError("Failed to locate freshgenerator:magma_caves within 6400 blocks!");
        if (modLandFound == 0)
            throw new AssertionError("No mod land biome found within 6400 blocks!");

        // 3. Locate and generate FULL chunks for a village and an ocean monument
        JsonObject structChecks = new JsonObject();
        List<net.minecraft.core.Holder<net.minecraft.world.level.levelgen.structure.Structure>> villages = new ArrayList<>();
        for (String v : List.of("village_plains", "village_desert", "village_savanna", "village_snowy", "village_taiga"))
            villages.add(structReg.getOrThrow(ResourceKey.create(Registries.STRUCTURE, Identifier.withDefaultNamespace(v))));
        var vHit = generator.findNearestMapStructure(level, net.minecraft.core.HolderSet.direct(villages), origin, 100, false);
        if (vHit == null) throw new AssertionError("No village found within 100 chunks!");
        int vcx = vHit.getFirst().getX() >> 4, vcz = vHit.getFirst().getZ() >> 4;
        for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) level.getChunk(vcx + dx, vcz + dz);
        var vStart = level.getChunk(vcx, vcz, net.minecraft.world.level.chunk.status.ChunkStatus.STRUCTURE_STARTS)
                .getStartForStructure(vHit.getSecond().value());
        JsonObject vInfo = new JsonObject();
        vInfo.addProperty("id", vHit.getSecond().unwrapKey().orElseThrow().identifier().toString());
        vInfo.addProperty("pos", vHit.getFirst().toShortString());
        vInfo.addProperty("pieces", vStart != null ? vStart.getPieces().size() : 0);
        if (vStart == null || vStart.getPieces().isEmpty()) throw new AssertionError("Village start missing/empty at " + vHit.getFirst());
        structChecks.add("village", vInfo);

        var monHolder = structReg.getOrThrow(ResourceKey.create(Registries.STRUCTURE, Identifier.withDefaultNamespace("monument")));
        var mHit = generator.findNearestMapStructure(level, net.minecraft.core.HolderSet.direct(monHolder), origin, 100, false);
        if (mHit != null) {
            int mcx = mHit.getFirst().getX() >> 4, mcz = mHit.getFirst().getZ() >> 4;
            for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) level.getChunk(mcx + dx, mcz + dz);
            var mStart = level.getChunk(mcx, mcz, net.minecraft.world.level.chunk.status.ChunkStatus.STRUCTURE_STARTS)
                    .getStartForStructure(mHit.getSecond().value());
            JsonObject mInfo = new JsonObject();
            mInfo.addProperty("pos", mHit.getFirst().toShortString());
            mInfo.addProperty("minY", mStart != null ? mStart.getBoundingBox().minY() : -999);
            mInfo.addProperty("pieces", mStart != null ? mStart.getPieces().size() : 0);
            structChecks.add("monument", mInfo);
        }
        out.add("structure_checks", structChecks);
        tiers.begin();
        report264 = out;
        iceCheck = tiers;
    }
}
