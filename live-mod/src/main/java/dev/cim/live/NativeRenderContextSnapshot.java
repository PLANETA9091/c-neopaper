package dev.cim.live;

import com.google.gson.*;
import net.minecraft.core.BlockPos;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.world.level.block.state.BlockState;
import java.io.*;
import java.util.*;

/** Read-only original registry/model-data snapshot for a CPU renderer query.
 * The authoritative caller supplies every live target state; tracked native
 * block entities are independently checked against exact original state and
 * world ownership before their full source NBT is serialized. No world writes,
 * ticking, fabricated air, generated geometry, or substituted light. */
final class NativeRenderContextSnapshot {
    private static final String SCHEMA="cim-native-surface-query-v1";
    private static int bounded(String s,int min,int max){int n=Integer.parseInt(s);if(n<min||n>max)throw new IllegalArgumentException("bound");return n;}
    private static UUID uuid(String s){UUID u=UUID.fromString(s);if(!u.toString().equals(s))throw new IllegalArgumentException("uuid");return u;}
    private static JsonArray xyz(BlockPos p){JsonArray a=new JsonArray();a.add(p.getX());a.add(p.getY());a.add(p.getZ());return a;}
    static String read(String[] h,String[] lines,FacadeServerLevel level,Map<BlockPos,String> tracked,NativeActionWorldOwnership<BlockPos> ownership)throws Exception{
        if(h.length!=10||lines.length!=127)return "gap\tincomplete render context envelope\n";
        UUID w=uuid(h[1]), nonce=uuid(h[2]);
        long rev=Long.parseLong(h[3]),expiry=Long.parseLong(h[4]),now=System.currentTimeMillis();
        if(rev<=0||expiry<now||expiry>now+60000||!"minecraft:overworld".equals(h[5]))return "gap\tstale or foreign render context\n";
        BlockPos at=new BlockPos(bounded(h[6],-29999998,29999998),bounded(h[7],-62,317),bounded(h[8],-29999998,29999998));
        if(!"2".equals(h[9])||!w.equals(NativeActionWorldOwnership.parse(lines)))return "gap\tworld/radius binding\n";
        Set<BlockPos> required=new HashSet<>();for(int dx=-2;dx<=2;dx++)for(int dy=-2;dy<=2;dy++)for(int dz=-2;dz<=2;dz++)required.add(at.offset(dx,dy,dz));
        if(!Collections.disjoint(required,ownership.foreign(tracked.keySet(),w)))return "gap\tforeign native cell\n";
        TreeMap<BlockPos,JsonObject> rows=new TreeMap<>(Comparator.comparingInt((BlockPos p)->p.getX()).thenComparingInt(BlockPos::getY).thenComparingInt(BlockPos::getZ));
        var exactStates=new HashMap<BlockPos,BlockState>();
        var nativeTags=new HashMap<BlockPos,net.minecraft.nbt.CompoundTag>();
        int total=0;
        for(int i=1;i<lines.length;i++){
            if(lines[i].startsWith("source-world\t"))continue;
            String[] a=lines[i].split("\t",-1);
            if(a.length!=7||!"cell".equals(a[0])||a[4].length()>4096)return "gap\tmalformed context cell\n";
            BlockPos p=new BlockPos(Integer.parseInt(a[1]),Integer.parseInt(a[2]),Integer.parseInt(a[3]));
            if(!required.contains(p)||rows.containsKey(p))return "gap\tforeign or duplicate context cell\n";
            BlockState s=BlockStates.parseExact(Neighbour.layerState(a[4]));
            if(s==null)return "gap\tunknown native state\n";
            if(tracked.containsKey(p)&&level.getBlockState(p)!=s)return "gap\tstale tracked source cell\n";
            exactStates.put(p,s);
            JsonObject row=new JsonObject();row.add("pos",xyz(p));row.addProperty("state",BlockStateParser.serialize(s));
            row.addProperty("auxKnown",false);row.addProperty("auxPresent",false);row.add("aux",JsonNull.INSTANCE);
            // Light is only admitted from the independently revision-certified
            // original source field. '-' explicitly records unavailable data.
            for(int j=5;j<7;j++){String key=j==5?"sky":"block";if("-".equals(a[j]))row.add(key,JsonNull.INSTANCE);else row.addProperty(key,bounded(a[j],0,15));}
            if(s.hasBlockEntity()){
                if(!tracked.containsKey(p)||level.getBlockState(p)!=s){row.addProperty("beKnown",false);row.add("be",JsonNull.INSTANCE);rows.put(p,row);continue;}
                var be=level.getBlockEntity(p);if(be==null||be.getBlockState()!=s){row.addProperty("beKnown",false);row.add("be",JsonNull.INSTANCE);rows.put(p,row);continue;}
                row.addProperty("beKnown",true);
                var original=be.saveWithFullMetadata(level.registryAccess());nativeTags.put(p,original);
                ByteArrayOutputStream buf=new ByteArrayOutputStream();try(var out=new DataOutputStream(buf)){net.minecraft.nbt.NbtIo.write(original,out);}
                byte[] raw=buf.toByteArray();total+=raw.length;if(raw.length==0||raw.length>262144||total>1048576)return "gap\tcontext NBT bound\n";row.addProperty("be",Base64.getEncoder().encodeToString(raw));
            }else {row.addProperty("beKnown",true);row.add("be",JsonNull.INSTANCE);}
            rows.put(p,row);
        }
        if(!rows.keySet().equals(required))return "gap\tincomplete native cells\n";
        // The global facade deliberately has no native auxiliary manager.
        // Re-run the exact original dynamic BE's detached native onLoad
        // using validated states and NBT, then read the genuine manager's
        // per-cell value; an ordinary emission value is not a substitute.
        var candidates=new ArrayList<>(nativeTags.keySet());candidates.sort(Comparator.comparingInt((BlockPos p)->p.equals(at)?0:1).thenComparingInt(p->p.distManhattan(at)));
        int auxBudget=8;
        for(var p:candidates){
            if(!exactStates.get(p).hasDynamicLightEmission()||auxBudget--<=0)continue;
            try{
                var receipt=NativeDynamicContextReplica.capture(level.registryAccess().freeze(),p,exactStates,nativeTags.get(p));
                var manager=new net.neoforged.neoforge.common.world.LevelChunkAuxiliaryLightManager(null);
                if(receipt.nativeAuxiliary()!=null)manager.deserializeNBT(level.registryAccess(),receipt.nativeAuxiliary().copy());
                int v=manager.getLightAt(p);if(v<0||v>15)continue;
                JsonObject row=rows.get(p);row.addProperty("auxKnown",true);row.addProperty("auxPresent",true);row.addProperty("aux",v);
            }catch(Exception|LinkageError unavailable){/* Original auxiliary read stays explicitly unknown. */}
        }

        JsonObject out=new JsonObject();out.addProperty("schema",SCHEMA);out.addProperty("world",w.toString());out.addProperty("dimension",h[5]);out.addProperty("request",nonce.toString());out.addProperty("revision",rev);out.addProperty("expires",expiry);out.add("pos",xyz(at));out.addProperty("state",rows.get(at).get("state").getAsString());out.addProperty("minY",-64);out.addProperty("height",384);
        JsonArray cells=new JsonArray();rows.values().forEach(cells::add);out.add("cells",cells);return out.toString();
    }
}
