package dev.cim.live;

import java.util.*;

/** World binding for the optional native action receipt on globally keyed
 * adopted coordinates. Unknown legacy owners are foreign, never inferred
 * from the caller's world. This is not a general replacement for source
 * world routing: other tick/break/menu commands still need their own scope.
 */
final class NativeActionWorldOwnership<K> {
    private final Map<K,UUID> owners=new HashMap<>();
    static UUID parse(String[] lines){
        UUID world=null;
        for(var line:lines)if(line.startsWith("source-world\t")){
            if(world!=null)return null;
            try{
                String value=line.substring("source-world\t".length());world=UUID.fromString(value);
                if(!world.toString().equals(value))return null;
            }catch(IllegalArgumentException ex){return null;}
        }
        return world;
    }
    boolean mayAdopt(K pos,UUID world,boolean alreadyTracked){
        if(!alreadyTracked)return true;
        UUID existing=owners.get(pos);
        return Objects.equals(existing,world);
    }
    void adopted(K pos,UUID world){if(world==null)owners.remove(pos);else owners.put(pos,world);}
    void released(K pos){owners.remove(pos);}
    Set<K> foreign(Set<K> tracked,UUID world){
        var result=new HashSet<K>();
        for(var p:tracked)if(world==null||!world.equals(owners.get(p)))result.add(p);
        return result;
    }
}
