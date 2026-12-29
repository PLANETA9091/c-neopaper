package dev.cim.live;

import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import java.io.*;
import java.util.*;

/** Private proof combining actual source action receipts in one native column.
 * No generated entity or auxiliary values: each comes directly from a real
 * original source use-on, while the actual original native field verifies
 * complete registered dynamic coverage in the supplied palette.
 */
final class NativeDynamicColumnActionProof {
    private static final int MAGIC=0x43494d42;
    private static final int MIN_Y=176,HEIGHT=16;
    private record Row(BlockPos p,String sourceState,byte[] entity,byte[] auxiliary,int emission){}
    private static Row row(String actual){
        String[] f=actual.lines().filter(l->l.startsWith("native-dynamic-context\t")).findFirst().orElseThrow().split("\\t",-1);
        if(f.length!=10)throw new IllegalStateException("actual source receipt expected");
        return new Row(new BlockPos(Integer.parseInt(f[3]),Integer.parseInt(f[4]),Integer.parseInt(f[5])),f[6],Base64.getDecoder().decode(f[8]),
                f[9].equals("-")?null:Base64.getDecoder().decode(f[9]),Integer.parseInt(f[7]));
    }
    private static void blob(DataOutputStream d,byte[] b)throws IOException{d.writeInt(b.length);d.write(b);}
    private static byte[] section(int cx,int cz,List<Row> both)throws IOException{
        var cells=new HashMap<BlockPos,String>();
        for(var r:both){cells.put(r.p,r.sourceState);cells.put(r.p.below(),"minecraft:stone");}
        var names=new LinkedHashMap<String,Integer>();short[] ids=new short[4096];
        for(int i=0;i<4096;i++){
            var p=new BlockPos((cx<<4)+(i&15),MIN_Y+(i>>8),(cz<<4)+((i>>4)&15));
            String state=cells.getOrDefault(p,"minecraft:air");
            ids[i]=(short)(int)names.computeIfAbsent(state,k->names.size());
        }
        var b=new ByteArrayOutputStream();try(var d=new DataOutputStream(b)){
            d.writeInt(0x43494d53);d.writeInt(1);d.writeShort(names.size());for(var s:names.keySet())d.writeUTF(s);for(short i:ids)d.writeShort(i);
        }return b.toByteArray();
    }
    private static void context(DataOutputStream d,int x,int z,List<Row> observed)throws IOException{
        var rows=observed.stream().filter(r->r.p.getX()>>4==x&&r.p.getZ()>>4==z).toList();
        if(rows.isEmpty()){d.writeBoolean(false);return;}
        d.writeBoolean(true);d.writeInt(rows.size());
        for(var r:rows){
            d.writeInt(r.p.getX());d.writeInt(r.p.getY());d.writeInt(r.p.getZ());blob(d,r.entity);
            d.writeBoolean(r.auxiliary!=null);if(r.auxiliary!=null)blob(d,r.auxiliary);
        }
    }
    private static void header(DataOutputStream d,int op,int cx,int cz,long rev,long prior)throws IOException{
        d.writeInt(MAGIC);d.writeInt(1);d.writeByte(op);d.writeUTF("actual-original-action-column-proof");d.writeInt(cx);d.writeInt(cz);d.writeLong(rev);d.writeLong(prior);
        d.writeInt(MIN_Y);d.writeInt(HEIGHT);d.writeBoolean(false);
    }
    private static int[] apply(NativeLightBridge b,int cx,int cz,int op,long rev,long prior,List<Row> palette,List<Row> observed,boolean wanted)throws IOException{
        var out=new ByteArrayOutputStream();
        try(var d=new DataOutputStream(out)){
            header(d,op,cx,cz,rev,prior);
            if(op==7)d.writeInt(0); // context-only update, exact original palette unchanged
            d.writeInt(9);
            for(int z=cz-1;z<=cz+1;z++)for(int x=cx-1;x<=cx+1;x++){
                d.writeInt(x);d.writeInt(z);
                if(op==6){d.writeInt(1);blob(d,section(x,z,palette));}
                context(d,x,z,observed);
            }
        }
        try(var d=new DataInputStream(new ByteArrayInputStream(b.call(out.toByteArray())))){
            if(d.readInt()!=MAGIC||d.readInt()!=1)throw new IOException("original action column header");
            int ok=d.readUnsignedByte();if(d.readLong()!=rev)throw new IOException("original action column revision");
            if(ok==0){String gap=d.readUTF();if(wanted)throw new IOException(gap);return new int[]{-1,-1};}
            if(!wanted||ok!=1||!d.readBoolean())throw new IOException("unexpected original action column response");
            d.readInt();d.readInt();return new int[]{d.readInt(),d.readInt()};
        }
    }
    private static int[] sample(NativeLightBridge b,int cx,int cz,long rev,BlockPos a,BlockPos z,boolean wanted)throws IOException{
        var out=new ByteArrayOutputStream();try(var d=new DataOutputStream(out)){
            header(d,3,cx,cz,rev,rev);d.writeInt(2);
            for(var p:List.of(a,z)){d.writeInt(p.getX());d.writeInt(p.getY());d.writeInt(p.getZ());}
        }
        try(var d=new DataInputStream(new ByteArrayInputStream(b.call(out.toByteArray())))){
            if(d.readInt()!=MAGIC||d.readInt()!=1)throw new IOException("sample header");
            int ok=d.readUnsignedByte();if(d.readLong()!=rev)throw new IOException("sample revision");
            if(ok==0){if(wanted)throw new IOException(d.readUTF());return null;}
            if(!wanted||ok!=1||d.readInt()!=2)throw new IOException("invalid source sample");
            var outRows=new int[8];for(int i=0;i<8;i++)outRows[i]=d.readUnsignedByte();if(d.read()!=-1)throw new IOException("sample tail");return outRows;
        }
    }
    static Map<String,Object> run(RegistryAccess registry,List<Map<String,Object>> actions)throws Exception{
        if(actions.size()!=2||actions.stream().anyMatch(a->!"passed".equals(a.get("status"))))throw new IOException("actual original actions must both pass");
        Row a=row((String)actions.get(0).get("placementReply")),b=row((String)actions.get(1).get("placementReply")),
                aa=row((String)actions.get(0).get("materialReply")),bb=row((String)actions.get(1).get("materialReply"));
        if(!a.p.equals(aa.p)||!b.p.equals(bb.p)||!a.sourceState.equals(aa.sourceState)||!b.sourceState.equals(bb.sourceState)||
                a.emission!=0||b.emission!=0||aa.emission!=15||bb.emission!=15)throw new IOException("non-vacuous original action proof required");
        int cx=a.p.getX()>>4,cz=a.p.getZ()>>4;if(b.p.getX()>>4!=cx||b.p.getZ()>>4!=cz)throw new IOException("source cells must share native column");
        var wire=new NativeLightBridge(registry);var palette=List.of(a,b);
        apply(wire,cx,cz,6,1,-1,palette,palette,true);int[] base=sample(wire,cx,cz,1,a.p,b.p,true);
        if(base[0]!=0||base[3]!=0||base[4]!=0||base[7]!=0)throw new IOException("zero original field");
        int[] one=apply(wire,cx,cz,7,2,1,palette,List.of(aa,b),true);int[] light1=sample(wire,cx,cz,2,a.p,b.p,true);
        if(light1[0]!=15||light1[3]!=15||light1[7]!=0||one[0]<=0||one[1]<=0)throw new IOException("one genuine material change not reflected");
        int[] two=apply(wire,cx,cz,7,3,2,palette,List.of(aa,bb),true);int[] light2=sample(wire,cx,cz,3,a.p,b.p,true);
        if(light2[0]!=15||light2[3]!=15||light2[4]!=15||light2[7]!=15||two[0]<=0||two[1]<=0)throw new IOException("two actual source emitters mismatch");
        int[] stable=apply(wire,cx,cz,7,4,3,palette,List.of(aa,bb),true);if(stable[0]!=0||stable[1]!=0)throw new IOException("unchanged original data recomputed");
        // Mixed position auxiliary must not publish a fake light.
        var swapped=new Row(aa.p,aa.sourceState,aa.entity,bb.auxiliary,aa.emission);
        apply(wire,cx,cz,7,5,4,palette,List.of(swapped,bb),false);sample(wire,cx,cz,4,a.p,b.p,false);
        apply(wire,cx,cz,6,6,-1,palette,List.of(aa),false);sample(wire,cx,cz,6,a.p,b.p,false);
        apply(wire,cx,cz,6,7,-1,palette,List.of(aa,bb),true);int[] recovered=sample(wire,cx,cz,7,a.p,b.p,true);
        if(!Arrays.equals(recovered,light2))throw new IOException("actual original complete column recovery mismatch");
        return Map.of("passed",true,"sourceCells",2,"base",base,"one",light1,"two",light2,"oneChangedNativeCells",one[0],"twoChangedNativeCells",two[0],"unchangedNativeUpdates",stable[1],"missingAndForeignRejected",true,"fullRecoveryExact",true);
    }
}
