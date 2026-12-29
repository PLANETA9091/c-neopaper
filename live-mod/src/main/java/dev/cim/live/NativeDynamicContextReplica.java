package dev.cim.live;

import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import java.io.IOException;
import java.util.Map;

/**
 * Isolated native source load lifecycle for dynamic material/auxiliary light.
 * Not a replacement for the real source client callback; this emits only
 * original native data from the actual original tag on an exact read-only
 * known neighbourhood. Any missing read, world write, type mismatch or
 * unexpected NBT mutation is a refused proof, never a guessed light level.
 */
final class NativeDynamicContextReplica {
    record Receipt(CompoundTag exactEntity,ListTag nativeAuxiliary,int emission){}
    private NativeDynamicContextReplica(){}
    static Receipt capture(RegistryAccess.Frozen registry,BlockPos center,Map<BlockPos,BlockState> exact,CompoundTag original)throws IOException{
        var state=exact.get(center);
        if(state==null||!state.hasDynamicLightEmission()||!state.hasBlockEntity()||original==null
                ||!original.contains("x")||!original.contains("y")||!original.contains("z")
                ||original.getInt("x")!=center.getX()||original.getInt("y")!=center.getY()||original.getInt("z")!=center.getZ())
            throw new IOException("exact original dynamic state and original tag required");
        try{
            var replica=BlockEntity.loadStatic(center,state,original.copy(),registry);
            if(replica==null||!replica.getType().isValid(state)||replica.getBlockState()!=state)
                throw new IOException("original native source replica refused");
            var store=new FacadeLevel(registry);var isolated=FacadeServerLevel.create(store);
            store.loadDynamicSnapshot(exact,Map.of(center,replica));
            try{
                replica.onLoad(); // original registered source lifecycle; never a synthetic emitter.
                int emission=state.getLightEmission(isolated,center);
                var manager=isolated.getAuxLightManager(center);
                if(!(manager instanceof net.neoforged.neoforge.common.world.LevelChunkAuxiliaryLightManager actual))
                    throw new IOException("original native auxiliary manager unavailable");
                var aux=actual.serializeNBT(registry);
                if(!original.equals(replica.saveWithFullMetadata(registry)))throw new IOException("original native dynamic load mutated supplied BE data");
                if(emission<0||emission>15)throw new IOException("native dynamic emission range");
                // No other original block entity/auxiliary context was provided here.
                if(aux!=null)for(int i=0;i<aux.size();i++)if(!center.equals(BlockPos.of(aux.getCompound(i).getLong("pos"))))
                    throw new IOException("native callback affected unrelated auxiliary position");
                return new Receipt(original.copy(),aux==null?null:aux.copy(),emission);
            }finally{store.endMiningRead();}
        }catch(RuntimeException|LinkageError failure){throw new IOException("original dynamic replica context gap",failure);}
    }
}
