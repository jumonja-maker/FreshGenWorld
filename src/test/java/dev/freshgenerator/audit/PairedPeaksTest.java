package dev.freshgenerator.audit;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class PairedPeaksTest {
    @Test void exactNegativeSeedAndSameMountainCentres(@TempDir Path dir) throws Exception {
        long seed=-5647352812997684129L;
        Path path=dir.resolve("paired-fg.json");
        String report="""
                {"completed":true,"freshgenerator_loaded":true,"case":"fg--5647352812997684129",
                 "settings":"freshgenerator:highlands_v2","seed":-5647352812997684129,
                 "regions":[{"label":"spawn"},
                 {"label":"mountain-1","min_chunk_x":-34,"min_chunk_z":62,"full_chunks_scanned":25,"fg_selection_uplift":72},
                 {"label":"mountain-2","min_chunk_x":510,"min_chunk_z":-2,"full_chunks_scanned":25,"fg_selection_uplift":62}]}
                """;
        Files.writeString(path,report);
        var peaks=TechnicalWorldAudit.pairedPeaks(path,seed);
        assertEquals(new TechnicalWorldAudit.Peak(-512,1024,72),peaks.getFirst());
        assertEquals(new TechnicalWorldAudit.Peak(8192,0,62),peaks.getLast());
        assertThrows(IllegalArgumentException.class,()->TechnicalWorldAudit.pairedPeaks(path,seed+1));
        for(String invalid : new String[]{report.replace("true","false"),report.replace("mountain-2","spawn"),
                report.replace("mountain-2","mountain-1"), report.replace(":25",":9")}){
            Files.writeString(path,invalid);
            assertThrows(IllegalArgumentException.class,()->TechnicalWorldAudit.pairedPeaks(path,seed));
        }
    }
}
