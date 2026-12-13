package dev.freshgenerator.tree;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.freshgenerator.pack.TreeAssetGenerator;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelDispatcher;
import net.minecraft.client.resources.model.cuboid.CuboidModel;
import static org.junit.jupiter.api.Assertions.*;

/** Parse the resources from the built classpath, using the native 26.4 client codecs without starting a client. */
class TreeAssetCodecTest {
    @Test void everyEmittedTreeModelAndStateDecodesWithVanilla() throws Exception {
        int states=0, models=0;
        for (String path:TreeAssetGenerator.compile().keySet()) {
            try(var input=getClass().getResourceAsStream("/"+path)) {
                assertNotNull(input,path);
                var reader=new InputStreamReader(input, StandardCharsets.UTF_8);
                if(path.contains("/blockstates/")){
                    assertNotNull(BlockStateModelDispatcher.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseReader(reader)).getOrThrow(),path);
                    states++;
                } else {
                    assertNotNull(CuboidModel.fromStream(reader),path);models++;
                }
            }
        }
        assertEquals(34,states);assertEquals(561,models);
    }
}
