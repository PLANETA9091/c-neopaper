package dev.cim.live;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.nbt.TagParser;
import java.util.*;

/** Read-only original auxiliary revalidation after actual placement or
 * neighbor mutation. Uses current adopted original BE, never re-adopts it
 * or mutates ticking animation state. */
final class NativeDynamicRefresh {
    private static UUID uuid(String s){var u=UUID.fromString(s);if(!u.toString().equals(s))throw new IllegalArgumentException();return u;}
    static String read(String[] h,String[] lines,FacadeServerLevel level,Map<BlockPos,String> tracked,NativeActionWorldOwnership<BlockPos> owners)throws Exception{
        if(h.length!=7||lines.length!=30)return "gap\tincomplete refresh context\n";
        UUID w=uuid(h[1]),nonce=uuid(h[2]);BlockPos p=new BlockPos(Integer.parseInt(h[3]),Integer.parseInt(h[4]),Integer.parseInt(h[5]));
        if(!w.equals(NativeActionWorldOwnership.parse(lines))||!tracked.containsKey(p)||!owners.mayAdopt(p,w,true))return "gap\tunknown source owner\n";
        BlockState actual=level.getBlockState(p),expected=BlockStates.parseExact(Neighbour.layerState(h[6]));
        if(actual!=expected)return "gap\tstale native state\n";
        if(!actual.hasDynamicLightEmission()||!actual.hasBlockEntity())return "native-dynamic-none\t"+w+"\t"+nonce+"\t"+BlockStateParser.serialize(actual)+"\n";
        var required=new HashSet<BlockPos>();for(int dx=-1;dx<=1;dx++)for(int dy=-1;dy<=1;dy++)for(int dz=-1;dz<=1;dz++)required.add(p.offset(dx,dy,dz));
        if(!Collections.disjoint(required,owners.foreign(tracked.keySet(),w)))return "gap\tforeign neighbor\n";
        var exact=new HashMap<BlockPos,BlockState>();
        for(var n:Neighbour.parse(lines)){
            var at=new BlockPos(n.x(),n.y(),n.z());var state=BlockStates.parseExact(Neighbour.layerState(n.state()));
            if(state==null||!required.contains(at)||exact.putIfAbsent(at,state)!=null||tracked.containsKey(at)&&level.getBlockState(at)!=state)return "gap\tstale or unknown source neighbor\n";
        }
        if(!required.equals(exact.keySet())||exact.get(p)!=actual)return "gap\tincomplete original neighborhood\n";
        String tag=null;for(String line:lines)if(line.startsWith("be\t")){if(tag!=null)return "gap\tduplicate tag\n";tag=line.substring(3);}
        if(tag==null||tag.length()>262144)return "gap\tmissing authoritative BE tag\n";
        var kept=TagParser.parseTag(tag);var entity=level.getBlockEntity(p);
        if(entity==null||entity.getBlockState()!=actual)return "gap\tmissing live original entity\n";
        boolean any=kept.contains("id")||kept.contains("x")||kept.contains("y")||kept.contains("z");
        if(any&&!(kept.contains("id")&&kept.contains("x")&&kept.contains("y")&&kept.contains("z")))return "gap\tpartial entity metadata\n";
        var raw=entity.saveWithFullMetadata(level.registryAccess());
        if(!kept.equals(any?raw:entity.saveWithoutMetadata(level.registryAccess())))return "gap\tstale original entity data\n";
        return NativeDynamicActionObservation.capture(new NativeDynamicActionObservation.Request(w,nonce),level.registryAccess().freeze(),p,exact,raw)+"\n";
    }
}
