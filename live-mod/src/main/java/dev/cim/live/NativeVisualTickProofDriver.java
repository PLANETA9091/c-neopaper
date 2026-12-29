package dev.cim.live;
import com.google.gson.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Private headless native visual callback proof, actual source fixture
 * states and original source entity factory, not copied particle positions.
 * Default BE replica only: live authoritatively saved NBT remains a gate.
 */
final class NativeVisualTickProofDriver {
    private static String hash(byte[] b)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));}
    static void run(ServerStartedEvent event){
        String input=System.getProperty("cim.nativeVisualTickProofInput"),output=System.getProperty("cim.nativeVisualTickProofOutput");
        if(input==null||output==null)return;
        try{
            Path manifest=Path.of(input),out=Path.of(output);
            byte[] raw=Files.readAllBytes(manifest);if(!hash(raw).equals(manifest.getFileName().toString().replace(".bin","")))throw new IOException("source registry state manifest digest");
            var root=JsonParser.parseString(new String(raw,java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
            String[] coords=System.getProperty("cim.nativeVisualTickProofCenter","").split(",");if(coords.length!=3)throw new IOException("explicit fixture center required");
            var center=new BlockPos(Integer.parseInt(coords[0]),Integer.parseInt(coords[1]),Integer.parseInt(coords[2]));
            var sections=new HashMap<String,JsonObject>();
            for(var c0:root.getAsJsonArray("columns")){var c=c0.getAsJsonObject();for(var s0:c.getAsJsonArray("sections")){var s=s0.getAsJsonObject();sections.put(c.get("chunkX").getAsInt()+":"+s.get("sectionY").getAsInt()+":"+c.get("chunkZ").getAsInt(),s);}}
            Path blobs=manifest.getParent().getParent().resolve("source-state-sections");
            var decoded=new HashMap<String,BlockState[]>();var exact=new HashMap<BlockPos,BlockState>();
            for(int y=center.getY()-4;y<=center.getY()+4;y++)for(int z=center.getZ()-4;z<=center.getZ()+4;z++)for(int x=center.getX()-4;x<=center.getX()+4;x++){
                var section=sections.get((x>>4)+":"+(y>>4)+":"+(z>>4));if(section==null)throw new IOException("source visual boundary absent");
                String sha=section.get("sha256").getAsString();var states=decoded.get(sha);
                if(states==null){
                    byte[] data=Files.readAllBytes(blobs.resolve(sha+".bin"));if(!hash(data).equals(sha))throw new IOException("source visual palette digest");
                    try(var d=new DataInputStream(new ByteArrayInputStream(data))){
                        if(d.readInt()!=0x43494d53||d.readInt()!=1)throw new IOException("source visual palette header");
                        int n=d.readUnsignedShort();if(n<1||n>4096)throw new IOException("source visual palette count");
                        var palette=new BlockState[n];for(int i=0;i<n;i++){palette[i]=BlockStates.parseExact(d.readUTF());if(palette[i]==null)throw new IOException("unmapped original source state");}
                        states=new BlockState[4096];for(int i=0;i<4096;i++)states[i]=palette[d.readUnsignedShort()];
                        if(d.read()!=-1)throw new IOException("source visual palette tail");
                    }decoded.put(sha,states);
                }
                exact.put(new BlockPos(x,y,z),states[(x&15)|((z&15)<<4)|((y&15)<<8)]);
            }
            var tick=new NativeVisualTick((net.minecraft.core.RegistryAccess.Frozen)event.getServer().registryAccess(),center,exact);
            int steps=Math.max(1,Math.min(120,Integer.getInteger("cim.nativeVisualTickProofSteps",120)));
            long clock=Long.getLong("cim.nativeVisualTickProofGameTime",0L),day=Long.getLong("cim.nativeVisualTickProofDayTime",6000L);
            var events=new StringBuilder();int gaps=0;
            for(int i=0;i<steps;i++){
                String r=tick.blockEntityStep(clock+i,day+i);
                events.append("step\t").append(i).append('\n').append(r);
                if(r.startsWith("visual-gap")){gaps++;break;}
            }
            String animate=tick.blockAnimationStep(clock,day);events.append(animate);
            Files.createDirectories(out.getParent());Files.writeString(out,events.toString());
            long particles=events.toString().lines().filter(s->s.startsWith("particle\t")).count();
            org.slf4j.LoggerFactory.getLogger("cimlive").info("CIM_HEADLESS_NATIVE_VISUAL_PROOF state={} steps={} particles={} gaps={} animation={}",BlockStates.format(exact.get(center)),steps,particles,gaps,animate.lines().findFirst().orElse(""));
        }catch(Exception|LinkageError failure){org.slf4j.LoggerFactory.getLogger("cimlive").warn("CIM_HEADLESS_NATIVE_VISUAL_PROOF_FAILED",failure);}
    }
}
