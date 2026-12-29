package dev.cim.live;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.TagParser;
import net.minecraft.world.level.block.state.BlockState;
import java.util.*;

/** Optional first action-bound source trial. Refuses the global ticking or
 * menu-held context, incomplete exact neighbours, and other native BEs. The
 * detached original load observation is provisional, not click timing parity
 * or a complete native light column.
 */
final class NativeDynamicUseCapture {
    private final NativeDynamicActionObservation.Request binding;
    private final Map<BlockPos,BlockState> before;
    private final BlockPos clicked;
    private final CompoundTag kept;
    private NativeDynamicUseCapture(NativeDynamicActionObservation.Request binding,Map<BlockPos,BlockState> before,BlockPos clicked,CompoundTag kept){
        this.binding=binding;this.before=Map.copyOf(before);this.clicked=clicked;this.kept=kept;
    }
    static NativeDynamicUseCapture begin(String[] head,String[] lines,BlockPos clicked,BlockPos target,
                                         Map<BlockPos,BlockState> seeded,Set<BlockPos> foreign)throws Exception{
        var binding=NativeDynamicActionObservation.request(head);
        if(binding==null)return null;
        var required=new HashSet<BlockPos>();
        for(var c:List.of(clicked,target))for(int x=-1;x<=1;x++)for(int y=-1;y<=1;y++)for(int z=-1;z<=1;z++)required.add(c.offset(x,y,z));
        if(!seeded.keySet().equals(required)||!Collections.disjoint(required,foreign))return null;
        var states=new HashMap<BlockPos,BlockState>();
        for(var n:Neighbour.parse(lines)){
            var p=new BlockPos(n.x(),n.y(),n.z());var state=BlockStates.parseExact(Neighbour.layerState(n.state()));
            if(state==null||!required.contains(p)||state!=seeded.get(p)||states.putIfAbsent(p,state)!=null)return null;
            if(state.hasBlockEntity()&&!p.equals(clicked))return null;
        }
        // Every cell must actually be provided exactly, never a guessed air/stone.
        if(!states.keySet().equals(required))return null;
        CompoundTag tag=null;
        if(states.get(clicked).hasBlockEntity()){
            for(var line:lines)if(line.startsWith("clickbe\t")){
                if(tag!=null)return null;tag=TagParser.parseTag(line.substring(8));
            }
            if(tag==null)return null;
            boolean any=tag.contains("id")||tag.contains("x")||tag.contains("y")||tag.contains("z");
            if(any&&!(tag.contains("id")&&tag.contains("x")&&tag.contains("y")&&tag.contains("z")))return null;
        }
        return new NativeDynamicUseCapture(binding,states,clicked,tag);
    }
    boolean exactBeforeAction(FacadeServerLevel level){
        for(var e:before.entrySet()){
            if(level.getBlockState(e.getKey())!=e.getValue())return false;
        }
        if(kept!=null){
            var original=level.getBlockEntity(clicked);
            if(original==null)return false;
            CompoundTag actual=kept.contains("id")?original.saveWithFullMetadata(level.registryAccess()):original.saveWithoutMetadata(level.registryAccess());
            if(!kept.equals(actual))return false;
        }
        return true;
    }
    List<String> capture(FacadeServerLevel level,Map<BlockPos,BlockState> writes,boolean blockActed,Set<BlockPos> foreign)throws Exception{
        if(!before.keySet().containsAll(writes.keySet())||!Collections.disjoint(before.keySet(),foreign))return List.of();
        var after=new HashMap<BlockPos,BlockState>();
        for(var p:before.keySet()){
            var state=level.getBlockState(p);
            if(state!=before.get(p)&&!writes.containsKey(p))return List.of();
            after.put(p,state);
        }
        var candidates=new LinkedHashSet<BlockPos>();
        for(var e:writes.entrySet()){
            if(after.get(e.getKey())!=e.getValue())candidates.add(e.getKey());
        }
        if(blockActed&&kept!=null)candidates.add(clicked);
        var out=new ArrayList<String>();
        for(var p:candidates){
            var state=after.get(p);
            if(!state.hasDynamicLightEmission()||!state.hasBlockEntity())continue;
            // A preexisting source BE is only allowed when loaded and verified from exact clicked tag.
            if(before.get(p).hasBlockEntity()&&(!p.equals(clicked)||kept==null))return List.of();
            var original=level.getBlockEntity(p);
            if(original==null||original.getBlockState()!=state)return List.of();
            out.add(NativeDynamicActionObservation.capture(binding,level.registryAccess().freeze(),p,after,original.saveWithFullMetadata(level.registryAccess())));
        }
        return List.copyOf(out);
    }
}
