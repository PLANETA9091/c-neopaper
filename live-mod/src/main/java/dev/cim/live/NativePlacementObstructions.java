package dev.cim.live;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

/** Exact real Paper entity hull receipts scoped to one original use-on.
 * Native BlockItem.canPlace asks isUnobstructed with its true voxel shape
 * before writing state or consuming the stack. */
final class NativePlacementObstructions {
    record Hull(UUID entity,AABB box){}
    static List<Hull> parse(String[] lines){
        List<Hull> hulls=new ArrayList<>();var ids=new HashSet<UUID>();
        for(String line:lines){
            if(!line.startsWith("obstruction\t"))continue;
            String[] f=line.split("\\t",-1);
            if(f.length!=8||hulls.size()>=256)throw new IllegalArgumentException("bad placement obstruction receipt");
            UUID id=UUID.fromString(f[1]);double[] v=new double[6];
            for(int i=0;i<6;i++){
                v[i]=Double.parseDouble(f[i+2]);
                if(!Double.isFinite(v[i])||Math.abs(v[i])>30000100)throw new IllegalArgumentException("nonfinite/out-of-bounds obstruction");
            }
            if(!ids.add(id)||v[3]<=v[0]||v[4]<=v[1]||v[5]<=v[2])throw new IllegalArgumentException("invalid obstruction box");
            hulls.add(new Hull(id,new AABB(v[0],v[1],v[2],v[3],v[4],v[5])));
        }
        return List.copyOf(hulls);
    }
    static boolean clear(VoxelShape worldShape,List<Hull> hulls){
        if(worldShape.isEmpty())return true;
        // Exact original native EntityGetter.isUnobstructed intersection.
        for(var h:hulls)if(worldShape.bounds().intersects(h.box())
                &&Shapes.joinIsNotEmpty(worldShape,Shapes.create(h.box()),BooleanOp.AND))return false;
        return true;
    }
}
