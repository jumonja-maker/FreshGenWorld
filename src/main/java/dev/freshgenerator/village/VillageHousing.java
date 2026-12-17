package dev.freshgenerator.village;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer;
import net.minecraft.world.level.levelgen.structure.pools.SinglePoolElement;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;

/** Allocate the existing spawn markers after terrain filtering and the tier decision.
 * This is a plan, never a scan of neighbouring chunks or a population cap at runtime. */
public final class VillageHousing {
    private VillageHousing() { }

    static boolean resident(String name) {
        return name.contains("/villagers/") && !name.contains("/zombie/")
                && (name.endsWith("/baby") || name.endsWith("/nitwit") || name.endsWith("/unemployed"));
    }

    /** First serve households from their own markers. A marker on the square may use a
     * spare place only after every house has had its turn. Retain the original piece order. */
    static boolean[] allocate(int[] beds, int[] household, boolean[] child) {
        int remaining = 0;
        for (int n : beds) remaining += n;
        boolean[] keep = new boolean[household.length];
        int[] free = beds.clone();
        for (int pass = 0; pass < 3 && remaining > 0; pass++) {
            for (int i = 0; i < household.length && remaining > 0; i++) {
                int h = household[i];
                if (keep[i]) continue;
                if (pass < 2) {
                    if (h < 0 || free[h] == 0 || child[i] != (pass == 1)) continue;
                    free[h]--;
                }
                keep[i] = true;
                remaining--;
            }
        }
        return keep;
    }

    private static int beds(StructureTemplateManager manager, PoolElementStructurePiece house) {
        var id = ((SinglePoolElement) house.getElement()).getTemplateLocation();
        var template = manager.get(id).orElse(null);
        if (template == null) return 0;
        var settings = new StructurePlaceSettings();
        int count = 0;
        var beds = new ArrayList<>(Blocks.BED.asList());
        beds.add(Blocks.STRAW_BED);
        for (Block bed : beds) {
            var cells = template.filterBlocks(BlockPos.ZERO, settings, bed);
            if (cells.isEmpty()) continue;
            for (var foot : cells) {
                if (foot.state().getValue(BlockStateProperties.BED_PART) != BedPart.FOOT) continue;
                Direction facing = foot.state().getValue(BlockStateProperties.HORIZONTAL_FACING);
                for (var head : cells) {
                    if (head.state().getValue(BlockStateProperties.BED_PART) == BedPart.HEAD
                            && head.state().getValue(BlockStateProperties.HORIZONTAL_FACING) == facing
                            && head.pos().equals(foot.pos().relative(facing))) {
                        count++;
                        break;
                    }
                }
            }
        }
        return count;
    }

    public static boolean managed(StructureStart start) {
        if (start.getPieces().isEmpty()) return false;
        String centre = VillageExpansion.path(start.getPieces().getFirst());
        return centre.startsWith("village/") && centre.contains("/town_centers/") && !centre.contains("/zombie/");
    }

    public static StructureStart assign(StructureStart start, StructureTemplateManager templates) {
        var pieces = start.getPieces();
        List<StructurePiece> houses = new ArrayList<>(), markers = new ArrayList<>();
        for (var p : pieces) {
            String name = VillageExpansion.path(p);
            if (VillageExpansion.dwelling(name)) houses.add(p);
            else if (resident(name)) markers.add(p);
        }
        if (markers.isEmpty()) return start;
        int[] capacity = new int[houses.size()];
        var counts = new HashMap<String,Integer>();
        for (int h = 0; h < houses.size(); h++) {
            var p = (PoolElementStructurePiece) houses.get(h);
            capacity[h] = counts.computeIfAbsent(VillageExpansion.path(p), key -> beds(templates, p));
        }
        int[] home = new int[markers.size()];
        boolean[] child = new boolean[home.length];
        for (int i = 0; i < home.length; i++) {
            var p = markers.get(i);
            child[i] = VillageExpansion.path(p).endsWith("/baby");
            home[i] = -1;
            for (int h = 0; h < houses.size(); h++) {
                if (houses.get(h).getBoundingBox().intersects(p.getBoundingBox())) {
                    home[i] = h;
                    break;
                }
            }
        }
        boolean[] keep = allocate(capacity, home, child);
        // Never prune a surviving village down to 0 or 1 villager (ghost/unbreedable settlement) when
        // water/slope filtering removed dwelling houses but left workshops, farms, and the meeting square.
        int kept = 0;
        for (boolean b : keep) if (b) kept++;
        int minResidents = Math.min(2, markers.size());
        for (int pass = 0; pass < 2 && kept < minResidents; pass++) {
            for (int i = 0; i < keep.length && kept < minResidents; i++) {
                if (keep[i] || child[i] != (pass == 1)) continue;
                keep[i] = true;
                kept++;
            }
        }
        var skip = new HashSet<StructurePiece>();
        for (int i = 0; i < keep.length; i++) if (!keep[i]) skip.add(markers.get(i));
        if (skip.isEmpty()) return start;
        List<StructurePiece> filtered = new ArrayList<>(pieces);
        filtered.removeIf(skip::contains);
        return new StructureStart(start.getStructure(), start.getChunkPos(), start.getReferences(), new PiecesContainer(filtered));
    }
}
