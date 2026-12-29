package dev.cim.live;

import com.google.gson.Gson;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.registries.BuiltInRegistries;
import java.nio.file.*;
import java.util.*;

/** Opt-in source-registry audit. Does not fabricate a world for dynamic
 * light; dynamic getters are explicitly marked until complete source BE
 * state and local context are available. No renderer or GPU needed. */
final class NativeSourceLightCatalog {
    private NativeSourceLightCatalog(){}
    static void run(String output){
        if(output==null||output.isBlank())return;
        var logger=org.slf4j.LoggerFactory.getLogger("cimlive");
        try{
            Path path=Path.of(output).toAbsolutePath();Files.createDirectories(path.getParent());
            Gson json=new Gson();int blocks=0,states=0,dynamic=0,emissive=0,gaps=0;
            try(var writer=Files.newBufferedWriter(path,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE)){
                for(var block:BuiltInRegistries.BLOCK){
                    String id=BuiltInRegistries.BLOCK.getKey(block).toString();blocks++;
                    for(var state:block.getStateDefinition().getPossibleStates()){
                        states++;var row=new LinkedHashMap<String,Object>();row.put("block",id);row.put("state",BlockStateParser.serialize(state));row.put("defaultState",state==block.defaultBlockState());
                        try{
                            boolean varied=state.hasDynamicLightEmission();row.put("dynamicEmission",varied);
                            row.put("blockEntity",state.hasBlockEntity());row.put("canOcclude",state.canOcclude());
                            if(Boolean.getBoolean("cim.nativeSourceOcclusionCatalog")){
                                try{
                                    var level=net.minecraft.world.level.EmptyBlockGetter.INSTANCE;var pos=net.minecraft.core.BlockPos.ZERO;
                                    var profile=new LinkedHashMap<String,Object>();profile.put("dynamicShape",block.hasDynamicShape());
                                    var occ=state.getOcclusionShape(level,pos);
                                    profile.put("solidRender",state.isSolidRender(level,pos));profile.put("fullOcclusion",!net.minecraft.world.phys.shapes.Shapes.joinIsNotEmpty(occ,net.minecraft.world.phys.shapes.Shapes.block(),net.minecraft.world.phys.shapes.BooleanOp.NOT_SAME));
                                    profile.put("selectionFull",!net.minecraft.world.phys.shapes.Shapes.joinIsNotEmpty(state.getShape(level,pos),net.minecraft.world.phys.shapes.Shapes.block(),net.minecraft.world.phys.shapes.BooleanOp.NOT_SAME));profile.put("collisionFull",state.isCollisionShapeFullBlock(level,pos));profile.put("shade",state.getShadeBrightness(level,pos));profile.put("shapeForLight",state.useShapeForLightOcclusion());profile.put("viewBlocking",state.isViewBlocking(level,pos));profile.put("lightBlock",state.getLightBlock(level,pos));
                                    profile.put("status",block.hasDynamicShape()||state.hasBlockEntity()||varied?"neutral-context-only":"static-neutral-context");row.put("occlusionProfile",profile);
                                }catch(Exception|LinkageError gap){row.put("occlusionProfile",Map.of("status","native-gap","gap",gap.toString()));}
                            }
                            if(varied){dynamic++;row.put("status","world-context-required");}
                            else{int emission=state.getLightEmission();if(emission<0||emission>15)throw new IllegalStateException("source emission out of bounds");row.put("staticEmission",emission);if(emission>0)emissive++;row.put("status","static-source-state");}
                        }catch(Exception|LinkageError failure){gaps++;row.put("status","source-gap");row.put("gap",failure.toString());}
                        writer.write(json.toJson(row));writer.newLine();
                    }
                }
                writer.write(json.toJson(Map.of("completeRegistry",true,"blocks",blocks,"states",states,"dynamicStates",dynamic,"emissiveStaticStates",emissive,"gaps",gaps)));writer.newLine();
            }
            logger.info("[cim-light] original registry light audit {} blocks {} states {} dynamic {} static emissive {} gaps",blocks,states,dynamic,emissive,gaps);
        }catch(Exception|LinkageError failure){logger.warn("[cim-light] original registry light audit failed",failure);}
    }
}
