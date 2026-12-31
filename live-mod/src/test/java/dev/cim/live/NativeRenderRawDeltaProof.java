package dev.cim.live;
import java.util.UUID;import java.util.Map;import net.minecraft.core.BlockPos;
public final class NativeRenderRawDeltaProof {
 static void check(String q,String expected){if(!q.equals("gap\t"+expected+"\n"))throw new AssertionError(q);}
 public static void main(String[] args){
  UUID w=UUID.randomUUID(), other=UUID.randomUUID(), nonce=UUID.randomUUID();long expiry=System.currentTimeMillis()+10000;
  var ownership=new NativeActionWorldOwnership<BlockPos>();var p=new BlockPos(0,100,0);
  String[] head={"native-render-raw-delta",w.toString(),nonce.toString(),"7",Long.toString(expiry),"minecraft:overworld","-","1"};
  String[] lines={"header","source-world\t"+w,"cell\t0\t100\t0\t-\t15\t-"};
  check(NativeRenderRawDelta.read(head,lines,null,Map.of(),ownership),"uncertified raw light");
  ownership.adopted(p,other);check(NativeRenderRawDelta.read(head,lines,null,Map.of(p,"test"),ownership),"foreign native raw cell");
  head[5]="minecraft:the_nether";check(NativeRenderRawDelta.read(head,lines,null,Map.of(),ownership),"source dimension unavailable");head[5]="minecraft:overworld";
  head[6]="6";check(NativeRenderRawDelta.read(head,lines,null,Map.of(),ownership),"raw light revision mismatch");head[6]="-";
  lines[1]="source-world\t"+other;check(NativeRenderRawDelta.read(head,lines,null,Map.of(),ownership),"raw cell count or source world mismatch");lines[1]="source-world\t"+w;
  head[4]="1";check(NativeRenderRawDelta.read(head,lines,null,Map.of(),ownership),"stale raw source revision");
  System.out.println("PASS actual original source-side raw delta guards: uncertified light, foreign world, dimension, revision, stale input and wrong world");
 }
}
