package dev.cim.live;

import java.lang.reflect.Method;
import java.util.Objects;
import java.util.TreeMap;

/** Use the existing source/target registry drift table, but admit only reversible
 * target vanilla aliases. Nonexistent or lossy states still fail closed. */
final class NativeSourceStateMapping {
    private NativeSourceStateMapping(){}
    static String exactLayerAlias(String target){
        if(target==null||!target.startsWith("minecraft:"))return null;
        try{
            Class<?> type=Class.forName("dev.cim.bridge.StateMapper",true,NativeSourceStateMapping.class.getClassLoader());
            Object mapper=type.getMethod("get").invoke(null);
            Method inverse=type.getMethod("kernelToLayerState",String.class);
            Method forward=type.getMethod("layerToKernelState",String.class);
            String layer=(String)inverse.invoke(mapper,target);
            if(layer==null||layer.equals(target)||!layer.startsWith("minecraft:"))return null;
            String back=(String)forward.invoke(mapper,layer);
            return Objects.equals(normalize(target),normalize(back))?layer:null;
        }catch(ReflectiveOperationException|RuntimeException|LinkageError unavailable){return null;}
    }
    private static String normalize(String s){
        if(s==null)return null;
        int i=s.indexOf('[');if(i<0)return s;
        if(!s.endsWith("]"))throw new IllegalArgumentException("malformed native state");
        var props=new TreeMap<String,String>();
        for(String pair:s.substring(i+1,s.length()-1).split(",")){
            int eq=pair.indexOf('=');if(eq<=0||eq==pair.length()-1||props.put(pair.substring(0,eq),pair.substring(eq+1))!=null)
                throw new IllegalArgumentException("malformed native properties");
        }
        return s.substring(0,i)+"["+props+"]";
    }
    public static void main(String[] args){
        for(String axis:new String[]{"x","y","z"})for(boolean wet:new boolean[]{false,true}){
            String property="[axis="+axis+",waterlogged="+wet+"]";
            if(!("minecraft:chain"+property).equals(exactLayerAlias("minecraft:iron_chain"+property)))throw new AssertionError("reversible registry rename "+property);
        }
        for(String unsupported:new String[]{"minecraft:nonexistent_cim_state","create:copycat_panel[facing=south,waterlogged=false]","minecraft:note_block[instrument=trumpet_oxidized]","minecraft:stone"}){
            if(exactLayerAlias(unsupported)!=null)throw new AssertionError("unexpected alias "+unsupported);
        }
        System.out.println("PASS: six real reversible registry states, four non-alias/lossy rejections");
    }
}
