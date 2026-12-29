package dev.cim.live;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import java.io.*;
import java.util.*;

/** Private actual source use-on trial; no client or world is modified.
 * Invokes registered item/block callbacks in the ordinary live source facade,
 * and only observes the opt-in original action receipt already returned.
 */
final class NativeDynamicUseProofDriver {
    private static final UUID WORLD=UUID.fromString("12345678-1000-4000-8000-000000000001");
    private record Action(String result, UUID nonce){}
    private static Action action(UUID player,BlockPos clicked,String clickedId,String knownState,String kept,String item,
                                 BlockPos ground,boolean bound,boolean omitNeighbour){
        return action(player,clicked,clickedId,knownState,kept,item,ground,bound,omitNeighbour,WORLD);
    }
    private static Action action(UUID player,BlockPos clicked,String clickedId,String knownState,String kept,String item,
                                 BlockPos ground,boolean bound,boolean omitNeighbour,UUID actionWorld){
        UUID nonce=UUID.randomUUID();var target=clicked.above();
        var rows=new LinkedHashMap<BlockPos,String>();
        for(var c:List.of(clicked,target))for(int x=-1;x<=1;x++)for(int y=-1;y<=1;y++)for(int z=-1;z<=1;z++){
            var p=c.offset(x,y,z);rows.put(p,p.equals(clicked)?knownState:p.equals(ground)?"minecraft:stone":"minecraft:air");
        }
        if(omitNeighbour)rows.remove(clicked.offset(-1,-1,-1));
        StringBuilder in=new StringBuilder(String.join("\t","use-on",player.toString(),"CIMNativeProof",
                Integer.toString(clicked.getX()),Integer.toString(clicked.getY()),Integer.toString(clicked.getZ()),"up",clickedId,"0",
                Double.toString(clicked.getX()+.5),Double.toString(clicked.getY()+1.0),Double.toString(clicked.getZ()+.5),
                Double.toString(clicked.getX()+.5),Double.toString(clicked.getY()+1.0),Double.toString(clicked.getZ()+2.5),"180","45"));
        if(bound)in.append('\t').append(actionWorld).append('\t').append(nonce);
        rows.forEach((p,state)->in.append("\nnb\t").append(p.getX()).append('\t').append(p.getY()).append('\t').append(p.getZ()).append('\t').append(state));
        if(kept!=null)in.append("\nclickbe\t").append(kept);
        var stack=new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse(item)));
        if(stack.isEmpty())throw new IllegalStateException("unknown original item "+item);
        in.append("\ninv\t0\t").append(LiveProtocol.encode(stack));
        return new Action(LiveProtocol.call(in.toString()),nonce);
    }
    private static String single(String reply,String prefix)throws IOException{
        var lines=reply.lines().filter(l->l.startsWith(prefix)).toList();
        if(lines.size()!=1)throw new IOException("expected one "+prefix+" got "+lines.size()+"\n"+reply);
        return lines.getFirst().substring(prefix.length());
    }
    private static CompoundTag tag(String encoded)throws IOException{
        try(var in=new DataInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(encoded)))){
            var out=NbtIo.read(in,NbtAccounter.create(2*1024*1024));
            if(in.read()!=-1)throw new IOException("original tag tail");return out;
        }
    }
    private static void receipt(Action action,BlockPos p,String state,String snbt,int expected)throws Exception{
        String[] f=single(action.result,"native-dynamic-context\t").split("\\t",-1);
        if(f.length!=9||!f[0].equals(WORLD.toString())||!f[1].equals(action.nonce.toString())||
            !f[2].equals(Integer.toString(p.getX()))||!f[3].equals(Integer.toString(p.getY()))||!f[4].equals(Integer.toString(p.getZ()))||
            !f[5].equals(state)||Integer.parseInt(f[6])!=expected||!tag(f[7]).equals(TagParser.parseTag(snbt)))throw new IOException("original action identity/entity mismatch");
        if(expected==0&&!f[8].equals("-"))throw new IOException("unexpected zero original auxiliary");
        if(expected>0){
            var list=tag(f[8]).getList("auxiliary",Tag.TAG_COMPOUND);
            if(list.size()!=1||!BlockPos.of(list.getCompound(0).getLong("pos")).equals(p))throw new IOException("wrong original auxiliary cell");
        }
    }
    static List<Map<String,Object>> run(){
        var evidence=new ArrayList<Map<String,Object>>();
        int offset=0;
        for(String id:List.of("create:copycat_panel","create:copycat_step")){
            var row=new LinkedHashMap<String,Object>();row.put("source",id);
            UUID player=UUID.randomUUID();var ground=new BlockPos(9700+offset,180,9700);offset+=8;
            var target=ground.above();
            try{
                var placed=action(player,ground,"-","minecraft:stone",null,id,ground,true,false);row.put("placementReply",placed.result);
                String[] nativePlaced=single(placed.result,"placed\t").split("\\t",5);
                if(nativePlaced.length!=5||!nativePlaced[0].equals(id))throw new IOException("original block placement mismatch");
                String state=nativePlaced[4],kept=single(placed.result,"placedbe\t");
                receipt(placed,target,state,kept,0);
                if(!LiveMenus.level().getBlockState(target).isAir()||LiveMenus.level().getBlockEntity(target)!=null)throw new IOException("temporary source cell not cleared");
                var applied=action(player,target,id,state,kept,"minecraft:glowstone",ground,true,false);row.put("materialReply",applied.result);
                if(!applied.result.contains("blockacted\t1"))throw new IOException("actual source material interaction not consumed");
                String changed=single(applied.result,"usedbe\t");receipt(applied,target,state,changed,15);
                if(!LiveMenus.level().getBlockState(target).isAir()||LiveMenus.level().getBlockEntity(target)!=null)throw new IOException("temporary source cell not cleared");
                var legacy=action(player,ground,"-","minecraft:stone",null,id,ground,false,false);
                if(!legacy.result.contains("placed\t"+id)||legacy.result.contains("native-dynamic-context\t"))throw new IOException("legacy action behavior or receipt gap");
                var incomplete=action(player,ground,"-","minecraft:stone",null,id,ground,true,true);
                if(!incomplete.result.contains("placed\t"+id)||incomplete.result.contains("native-dynamic-context\t"))throw new IOException("incomplete context accepted or changed ordinary placement");
                if(Boolean.getBoolean("cim.nativeDynamicActionTrackedProof")){
                    String adopt=String.join("\t","adopt",Integer.toString(target.getX()),Integer.toString(target.getY()),Integer.toString(target.getZ()),id,state)+"\nbe\t"+kept+"\nsource-world\t"+WORLD;
                    String adopted=LiveProtocol.call(adopt);row.put("trackedAdoptReply",adopted);
                    if(!adopted.startsWith("adopted\t"))throw new IOException("actual original adoption rejected: "+adopted);
                    try{
                        UUID foreign=UUID.fromString("12345678-1000-4000-8000-000000000099");
                        String foreignAdopt=LiveProtocol.call(adopt.substring(0,adopt.lastIndexOf('\t')+1)+foreign);
                        if(!foreignAdopt.startsWith("error\t"))throw new IOException("foreign original adoption accepted");
                        Action tracked=action(player,target,id,state,kept,"minecraft:glowstone",ground,true,false);row.put("trackedMaterialReply",tracked.result);
                        if(!tracked.result.contains("blockacted\t1"))throw new IOException("actual adopted source material interaction not consumed");
                        String changedTracked=single(tracked.result,"usedbe\t");receipt(tracked,target,state,changedTracked,15);
                        var live=LiveMenus.level().getBlockEntity(target);
                        if(live==null||!live.saveWithFullMetadata(LiveMenus.level().registryAccess()).equals(TagParser.parseTag(changedTracked)))throw new IOException("actual adopted source tag mismatch");
                        Action refused=action(player,target,id,state,changedTracked,"minecraft:stone",ground,true,false,foreign);
                        if(!refused.result.startsWith("error\t")||refused.result.contains("native-dynamic-context\t"))throw new IOException("foreign adopted source action accepted");
                        var retained=LiveMenus.level().getBlockEntity(target);
                        if(retained==null||!retained.saveWithFullMetadata(LiveMenus.level().registryAccess()).equals(TagParser.parseTag(changedTracked)))throw new IOException("foreign source use changed original live BE");
                        row.put("foreignAdoptUseRejected",true);row.put("trackedOriginalActionExact",true);
                    }finally{
                        LiveProtocol.call(String.join("\t","release",Integer.toString(target.getX()),Integer.toString(target.getY()),Integer.toString(target.getZ()),"gone"));
                    }
                    if(!LiveMenus.level().getBlockState(target).isAir()||LiveMenus.level().getBlockEntity(target)!=null)throw new IOException("actual adopted source fixture failed to clear");
                }
                row.put("status","passed");
            }catch(Exception|LinkageError failure){row.put("status","gap");row.put("gap",failure.toString());}
            evidence.add(row);
        }
        return evidence;
    }
}
