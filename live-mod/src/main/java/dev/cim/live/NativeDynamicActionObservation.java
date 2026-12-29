package dev.cim.live;

import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.block.state.BlockState;
import java.io.*;
import java.util.*;

/** Provisional, per-cell original-source observation. No global mutable
 * placement cache, no claim of column completeness. Source native action
 * caller must supply exact known neighbourhood and real captured native NBT
 * before its temporary world is discarded.
 */
final class NativeDynamicActionObservation {
    private static final int MAX_TAG=262144;
    record Request(UUID world,UUID nonce){}
    private NativeDynamicActionObservation(){}
    static Request request(String[] head) {
        if(head.length!=19)return null;
        try{
            UUID w=UUID.fromString(head[17]),n=UUID.fromString(head[18]);
            if(!w.toString().equals(head[17])||!n.toString().equals(head[18]))return null;
            return new Request(w,n);
        }catch(IllegalArgumentException ex){return null;}
    }
    private static String tag(CompoundTag exact)throws IOException{
        var bytes=new ByteArrayOutputStream();
        try(var out=new DataOutputStream(bytes)){NbtIo.write(exact,out);}
        byte[] raw=bytes.toByteArray();
        if(raw.length==0||raw.length>MAX_TAG)throw new IOException("bounded original action NBT");
        return Base64.getEncoder().encodeToString(raw);
    }
    static String capture(Request request,RegistryAccess.Frozen registry,BlockPos center,
                          Map<BlockPos,BlockState> exact,CompoundTag original)throws IOException{
        if(request==null)throw new IOException("unbound original action");
        var receipt=NativeDynamicContextReplica.capture(registry,center,exact,original);
        var state=exact.get(center);
        String aux="-";
        if(receipt.nativeAuxiliary()!=null){
            var wrap=new CompoundTag();wrap.put("auxiliary",receipt.nativeAuxiliary());aux=tag(wrap);
        }
        // The target may bind this receipt only to the same committed source state, position,
        // accepted action and world. Per-cell original aux is not a full native column list.
        return String.join("\t","native-dynamic-context",request.world().toString(),request.nonce().toString(),
                Integer.toString(center.getX()),Integer.toString(center.getY()),Integer.toString(center.getZ()),
                BlockStateParser.serialize(state),Integer.toString(receipt.emission()),tag(receipt.exactEntity()),aux);
    }
}
