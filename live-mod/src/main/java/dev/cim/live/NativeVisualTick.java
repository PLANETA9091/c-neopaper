package dev.cim.live;

import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.state.BlockState;
import java.util.*;

/** Opt-in read-only client-visual replica, not a server gameplay tick.
 * Calls only the source block's original registered visual callbacks.
 * Missing context/client-only classes fail explicitly, never replaced by
 * fabricated particles. Initial proof uses an actual registered native BE
 * created for an actual source state; production must load its original
 * authoritative block entity tag and actual visual time/context. */
final class NativeVisualTick {
    private final FacadeLevel view;
    private final BlockPos center;
    private final BlockState state;
    private final BlockEntity replica;
    private final BlockEntityTicker<?> ticker;
    NativeVisualTick(RegistryAccess.Frozen registry,BlockPos center,Map<BlockPos,BlockState> exact){
        this.center=center;this.state=Objects.requireNonNull(exact.get(center),"missing original visual center");
        view=new FacadeLevel(registry,true);
        if(state.getBlock() instanceof EntityBlock block){
            replica=block.newBlockEntity(center,state);
            if(replica==null)throw new IllegalStateException("source BE factory returned no replica");
            view.loadVisualSnapshot(exact,Map.of(center,replica));
            ticker=block.getTicker(view,state,replica.getType());
        }else{replica=null;ticker=null;view.loadVisualSnapshot(exact,Map.of());}
    }
    @SuppressWarnings({"rawtypes","unchecked"})
    String blockEntityStep(long gameTime,long dayTime){
        view.visualClock(gameTime,dayTime);
        if(ticker==null)return "visual-gap\tno native client ticker\n";
        ParticleReceipts.begin();
        try{
            ((BlockEntityTicker)ticker).tick(view,center,state,replica);
            return ParticleReceipts.finish("visual-tick\t"+replica.getType()+"\n");
        }catch(Exception|LinkageError gap){return "visual-gap\t"+gap.toString()+"\n";}
        finally{ParticleReceipts.clear();}
    }
    String blockAnimationStep(long gameTime,long dayTime){
        view.visualClock(gameTime,dayTime);
        ParticleReceipts.begin();
        try{
            // Resolve the original source method on the actual registered
            // block. Dedicated server may strip it; report rather than fake.
            var method=state.getBlock().getClass().getMethod("animateTick",BlockState.class,net.minecraft.world.level.Level.class,BlockPos.class,net.minecraft.util.RandomSource.class);
            method.invoke(state.getBlock(),state,view,center,view.getRandom());
            return ParticleReceipts.finish("visual-animate\n");
        }catch(Exception|LinkageError gap){return "visual-gap\t"+gap.toString()+"\n";}
        finally{ParticleReceipts.clear();}
    }
}
