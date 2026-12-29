package dev.cim.live;

import com.google.gson.*;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import java.nio.file.*;
import java.util.*;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;

/** Explicit local proof entry, disabled unless the isolated source runtime
 * is configured with a captured original native state-column fixture.
 * Never writes a real world's state or changes the live bridge protocol. */
final class NativeSourceLightProofDriver {
    private static final Gson JSON=new Gson();
    private NativeSourceLightProofDriver(){}
    private record Loaded(String hash,NativeSourceLightField.Input input){}
    static void run(ServerStartedEvent event){
        String input=System.getProperty("cim.nativeSourceLightProofInput");
        String output=System.getProperty("cim.nativeSourceLightProofOutput");
        if(input==null||output==null)return;
        try{
            Path out=Path.of(output).toAbsolutePath();Loaded first=load(Path.of(input).toAbsolutePath());
            var session=NativeSourceLightField.open(event.getServer().registryAccess(),first.input);
            write(first,session.initialResult(),out);
            String next=System.getProperty("cim.nativeSourceLightProofNextInput");
            if(next!=null){
                Loaded delta=load(Path.of(next).toAbsolutePath());
                var result=session.apply(delta.input);
                write(delta,result,out.resolveSibling(out.getFileName()+".delta.json"));
                write(delta,session.apply(delta.input),out.resolveSibling(out.getFileName()+".unchanged.json"));
            }
        }catch(Exception|LinkageError failure){
            org.slf4j.LoggerFactory.getLogger("cimlive").warn("CIM_HEADLESS_SOURCE_LIGHT_PROOF_FAILED",failure);
        }
    }
    private static Loaded load(Path manifest)throws Exception{
        byte[] raw=Files.readAllBytes(manifest);String expected=manifest.getFileName().toString().replace(".bin","");
        if(!sha(raw).equals(expected))throw new IllegalStateException("source state manifest identity mismatch");
        var root=JsonParser.parseString(new String(raw,StandardCharsets.UTF_8)).getAsJsonObject();
        int minY=root.get("minY").getAsInt(),height=root.get("height").getAsInt();
        boolean sky=root.get("hasSkyLight").getAsBoolean();
        var columns=new ArrayList<NativeSourceLightField.InputColumn>();int dynamic=0;
        Path blobs=manifest.getParent().getParent().resolve("source-state-sections");
        for(var obj:root.getAsJsonArray("columns")){
            var col=obj.getAsJsonObject();int x=col.get("chunkX").getAsInt(),z=col.get("chunkZ").getAsInt();
            var sections=new ArrayList<byte[]>();int expectedY=minY>>4;
            for(var el:col.getAsJsonArray("sections")){
                var s=el.getAsJsonObject();if(s.get("sectionY").getAsInt()!=expectedY++)throw new IllegalStateException("source section order");
                String h=s.get("sha256").getAsString();if(!h.matches("[0-9a-f]{64}"))throw new IllegalStateException("source section identity syntax");
                byte[] data=Files.readAllBytes(blobs.resolve(h+".bin"));if(!sha(data).equals(h))throw new IllegalStateException("source section identity mismatch");
                sections.add(data);dynamic+=s.get("dynamicEmissionCells").getAsInt();
            }
            columns.add(new NativeSourceLightField.InputColumn(x,z,sections));
        }
        if(dynamic!=0)throw new IllegalStateException("source has "+dynamic+" dynamic-emission cells requiring original block entity context");
        int cx=columns.stream().mapToInt(NativeSourceLightField.InputColumn::x).min().orElseThrow()+1,cz=columns.stream().mapToInt(NativeSourceLightField.InputColumn::z).min().orElseThrow()+1;
        return new Loaded(expected,new NativeSourceLightField.Input(minY,height,sky,cx,cz,columns));
    }
    private static void write(Loaded input,NativeSourceLightField.Result result,Path out)throws Exception{
        Files.createDirectories(out.getParent());Path dataDir=out.getParent().resolve("headless-source-light-sections");Files.createDirectories(dataDir);
        var report=new LinkedHashMap<String,Object>();report.put("sourceStateColumnsSha256",input.hash);report.put("nativeUpdateCount",result.nativeUpdates());report.put("elapsedMs",result.elapsedMs());report.put("changedStates",result.changedStates());report.put("mode",result.mode());report.put("headless",true);report.put("minLightSection",result.minLightSection());report.put("maxLightSectionExclusive",result.maxLightSectionExclusive());report.put("chunkX",input.input.centerX());report.put("chunkZ",input.input.centerZ());
        report.put("sky",writeLayers(result.sky(),dataDir));report.put("block",writeLayers(result.block(),dataDir));
        Files.writeString(out,JSON.toJson(report));org.slf4j.LoggerFactory.getLogger("cimlive").info("CIM_HEADLESS_SOURCE_LIGHT_PROOF mode={} changed={} updates={} elapsedMs={}",result.mode(),result.changedStates(),result.nativeUpdates(),result.elapsedMs());
    }
    private static String sha(byte[] b)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));}
    private static List<Map<String,Object>> writeLayers(List<NativeSourceLightField.Layer> rows,Path dir)throws Exception{
        var output=new ArrayList<Map<String,Object>>();
        for(var row:rows){var d=new LinkedHashMap<String,Object>();d.put("sectionY",row.y());d.put("state",switch(row.mode()){case 0->"absent";case 1->"zero";case 2->"bytes";default->throw new IllegalStateException("bad section mode");});
            if(row.mode()==2){String h=sha(row.nibbleData());Files.write(dir.resolve(h+".bin"),row.nibbleData());d.put("sha256",h);}
            output.add(d);}
        return output;
    }
}
