package dev.cim.paper;

import com.google.gson.JsonParser;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.SoundCategory;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.event.block.BlockDamageAbortEvent;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.zip.ZipFile;

/**
 * Opt-in sound demultiplexer for the impossible per-view sculk-vein input
 * state. The paired pack reserves only the raw hit event; a new direct sound
 * alias uses the exact six original source samples and subtitle. All genuine
 * authoritative hit effects and explicit sound packets must reach that alias.
 * No global change for clients not acknowledging this exact pack.
 *
 * Server snapshots are populated only on the main thread. The outbound
 * handler reads concurrent immutable position keys and never queries a world.
 */
final class NativeCarrierAudio implements Listener {
    static final String RAW="minecraft:block.sculk_vein.hit",ALIAS="cim-audio:block.sculk_vein.hit";
    static final String MARKER="assets/cimhud/native-carrier-audio.json";
    private static final long RECEIPT_GRACE=2_000_000_000L;
    record Cell(UUID world,int x,int y,int z){}
    private final CimPlugin plugin;
    private final UUID packId;
    private final Map<UUID,UUID> worlds=new ConcurrentHashMap<>();
    private final Map<UUID,Boolean> loaded=new ConcurrentHashMap<>();
    private final Map<UUID,Cell> active=new java.util.HashMap<>();
    private final Map<Cell,Long> sculk=new ConcurrentHashMap<>();
    private final Packets packets;
    private NativeCarrierAudio(CimPlugin plugin,UUID packId,Packets packets){
        this.plugin=plugin;this.packId=packId;this.packets=packets;
        Bukkit.getPluginManager().registerEvents(this,plugin);
        Bukkit.getScheduler().runTaskTimer(plugin,this::refresh,1,1);
    }
    static UUID packId(String sha1) {
        return UUID.nameUUIDFromBytes(("cim-audio:"+sha1).getBytes(StandardCharsets.UTF_8));
    }
    static NativeCarrierAudio start(CimPlugin plugin){
        if(!Boolean.getBoolean("cim.nativeCarrierAudio"))return null;
        try{
            Path pack=Path.of(System.getProperty("user.dir"),"c-imagine","f2v","pack.zip");
            try(var z=new ZipFile(pack.toFile())){
                var entry=z.getEntry(MARKER);
                if(entry==null)throw new IllegalStateException("no matched audio transport pack");
                try(var in=z.getInputStream(entry)){
                    var m=JsonParser.parseString(new String(in.readAllBytes(),StandardCharsets.UTF_8)).getAsJsonObject();
                    if(m.get("version").getAsInt()!=1||!m.get("requiresServerBridge").getAsBoolean()
                       ||!RAW.equals(m.get("raw").getAsString())||!ALIAS.equals(m.get("alias").getAsString()))
                        throw new IllegalStateException("wrong audio marker");
                }
            }
            String sha=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(Files.readAllBytes(pack)));
            Object server=Bukkit.getServer().getClass().getMethod("getServer").invoke(Bukkit.getServer());
            Object registry=server.getClass().getMethod("registryAccess").invoke(server);
            var ready=new NativeCarrierAudio(plugin,packId(sha),new Packets(registry));
            System.setProperty("cim.nativeCarrierAudio.ready",ready.packId.toString());
            return ready;
        }catch(Exception e){
            plugin.getLogger().severe("[cim-carrier-audio] refused: "+e);
            return null;
        }
    }
    @EventHandler public void join(PlayerJoinEvent e){worlds.put(e.getPlayer().getUniqueId(),e.getPlayer().getWorld().getUID());}
    @EventHandler public void world(PlayerChangedWorldEvent e){
        UUID id=e.getPlayer().getUniqueId();worlds.put(id,e.getPlayer().getWorld().getUID());active.remove(id);
    }
    @EventHandler public void quit(PlayerQuitEvent e){
        UUID id=e.getPlayer().getUniqueId();loaded.remove(id);worlds.remove(id);active.remove(id);
    }
    @EventHandler public void pack(PlayerResourcePackStatusEvent e){
        if(!packId.equals(e.getID()))return;
        if(e.getStatus()==PlayerResourcePackStatusEvent.Status.SUCCESSFULLY_LOADED){
            loaded.put(e.getPlayer().getUniqueId(),true);
            plugin.getLogger().info("[cim-carrier-audio] acknowledged exact audio transport for "+e.getPlayer().getName());
        }else loaded.remove(e.getPlayer().getUniqueId());
    }
    private static Cell cell(Block b){return new Cell(b.getWorld().getUID(),b.getX(),b.getY(),b.getZ());}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void startHit(BlockDamageEvent e){
        if(e.getBlock().getType()!=Material.SCULK_VEIN)return;
        var player=e.getPlayer();
        Cell c=cell(e.getBlock());
        active.put(player.getUniqueId(),c);sculk.put(c,System.nanoTime()+RECEIPT_GRACE);
        // Initial vanilla prediction is local; the reserved event has no
        // samples. Restore the original hit only to the genuine stock actor.
        // Insta-break uses the native (unmodified) break event, not this hit.
        if(!e.getInstaBreak()&&loaded.containsKey(player.getUniqueId())){
            player.playSound(e.getBlock().getLocation().add(.5,.5,.5),ALIAS,SoundCategory.BLOCKS,.25f,.5f);
            plugin.getLogger().info("[cim-carrier-audio] original sculk initial hit "+c);
        }
    }
    @EventHandler public void abort(BlockDamageAbortEvent e){active.remove(e.getPlayer().getUniqueId());}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void broken(BlockBreakEvent e){
        Cell c=cell(e.getBlock());active.values().removeIf(c::equals);
        // Keep a short receipt for already-queued actual level effects.
    }
    private void refresh(){
        long now=System.nanoTime();
        active.entrySet().removeIf(entry->{
            var p=Bukkit.getPlayer(entry.getKey());Cell c=entry.getValue();
            if(p==null||!p.getWorld().getUID().equals(c.world)||!p.getWorld().isChunkLoaded(c.x>>4,c.z>>4)
                    ||p.getWorld().getBlockAt(c.x,c.y,c.z).getType()!=Material.SCULK_VEIN)return true;
            sculk.put(c,now+RECEIPT_GRACE);return false;
        });
        sculk.entrySet().removeIf(e->e.getValue()<now);
    }
    Object rewrite(UUID player,Object packet)throws Exception {
        if(!loaded.containsKey(player))return packet;
        List<Object> out=rewriteOne(player,packet);
        return out.size()==1?out.getFirst():packets.bundle.newInstance(out);
    }
    private List<Object> rewriteOne(UUID player,Object packet)throws Exception{
        String name=packet.getClass().getSimpleName();
        if(name.equals("ClientboundBundlePacket")){
            List<Object> children=new ArrayList<>();boolean changed=false;
            for(Object p:(Iterable<?>)packets.parts.invoke(packet)){
                var newParts=rewriteOne(player,p);children.addAll(newParts);
                changed|=newParts.size()!=1||newParts.getFirst()!=p;
            }
            return List.of(changed?packets.bundle.newInstance(children):packet);
        }
        if((name.equals("ClientboundSoundPacket")||name.equals("ClientboundSoundEntityPacket"))&&packets.isRaw(packet)){
            if(Boolean.getBoolean("cim.nativeCarrierAudio.proof"))plugin.getLogger().info("[cim-carrier-audio] explicit original sound alias "+name+" "+player);
            return List.of(packets.alias(packet));
        }
        if(name.equals("ClientboundLevelEventPacket")&&(int)packets.eventType.invoke(packet)==2020){
            Object pos=packets.eventPos.invoke(packet);UUID w=worlds.get(player);
            if(w==null)return List.of(packet);
            Cell c=new Cell(w,(int)packets.x.invoke(pos),(int)packets.y.invoke(pos),(int)packets.z.invoke(pos));
            Long expiry=sculk.get(c);
            if(expiry!=null&&expiry>System.nanoTime()){
                // Native 26.3 level event 2020 is the server-selected fourth
                // mining tick with sound. Keep its actual terrain particles.
                if(Boolean.getBoolean("cim.nativeCarrierAudio.proof"))plugin.getLogger().info("[cim-carrier-audio] genuine level-event hit alias "+c);
                return List.of(packet,packets.position.newInstance(packets.aliasHolder,packets.blocks,
                        c.x+.5,c.y+.5,c.z+.5,.25f,.5f,ThreadLocalRandom.current().nextLong()));
            }
        }
        return List.of(packet);
    }

    /** Decode/re-encode the official wire structure, retaining all original
     * source, position/entity, volume, pitch and random seed fields. */
    static final class Packets {
        final Object registry,aliasHolder,blocks;
        final Class<?> holder,sound,source,buffer,codec,registryClass;
        final Constructor<?> position,entity,buf,bundle;
        final Method value,location,encode,writeEnum,writeVarInt,eventType,eventPos,x,y,z,parts;
        final Object soundCodec;
        Packets(Object registry)throws ReflectiveOperationException{
            this.registry=registry;registryClass=Class.forName("net.minecraft.core.RegistryAccess");
            holder=Class.forName("net.minecraft.core.Holder");sound=Class.forName("net.minecraft.sounds.SoundEvent");
            source=Class.forName("net.minecraft.sounds.SoundSource");codec=Class.forName("net.minecraft.network.codec.StreamCodec");
            buffer=Class.forName("net.minecraft.network.RegistryFriendlyByteBuf");
            Class<?> id=Class.forName("net.minecraft.resources.Identifier");
            Object identifier=id.getMethod("parse",String.class).invoke(null,ALIAS);
            aliasHolder=holder.getMethod("direct",Object.class).invoke(null,
                    sound.getMethod("createVariableRangeEvent",id).invoke(null,identifier));
            blocks=source.getField("BLOCKS").get(null);
            value=holder.getMethod("value");location=sound.getMethod("location");
            soundCodec=sound.getField("STREAM_CODEC").get(null);encode=codec.getMethod("encode",Object.class,Object.class);
            buf=buffer.getConstructor(ByteBuf.class,registryClass);
            writeEnum=buffer.getMethod("writeEnum",Enum.class);writeVarInt=buffer.getMethod("writeVarInt",int.class);
            Class<?> positioned=Class.forName("net.minecraft.network.protocol.game.ClientboundSoundPacket"),
              bound=Class.forName("net.minecraft.network.protocol.game.ClientboundSoundEntityPacket"),
              level=Class.forName("net.minecraft.network.protocol.game.ClientboundLevelEventPacket"),
              bp=Class.forName("net.minecraft.core.BlockPos"),
              bundled=Class.forName("net.minecraft.network.protocol.game.ClientboundBundlePacket");
            position=positioned.getConstructor(holder,source,double.class,double.class,double.class,float.class,float.class,long.class);
            entity=bound.getDeclaredConstructor(buffer);entity.setAccessible(true);
            bundle=bundled.getConstructor(Iterable.class);parts=bundled.getMethod("subPackets");
            eventType=level.getMethod("getType");eventPos=level.getMethod("getPos");
            x=bp.getMethod("getX");y=bp.getMethod("getY");z=bp.getMethod("getZ");
        }
        Object get(Object p,String getter)throws ReflectiveOperationException{return p.getClass().getMethod(getter).invoke(p);}
        boolean isRaw(Object p)throws ReflectiveOperationException{
            return RAW.equals(location.invoke(value.invoke(get(p,"getSound"))).toString());
        }
        Object alias(Object p)throws ReflectiveOperationException{
            Object src=get(p,"getSource");Object volume=get(p,"getVolume"),pitch=get(p,"getPitch"),seed=get(p,"getSeed");
            if(p.getClass()==position.getDeclaringClass()){
                return position.newInstance(aliasHolder,src,get(p,"getX"),get(p,"getY"),get(p,"getZ"),volume,pitch,seed);
            }
            ByteBuf raw=Unpooled.buffer();
            try{
                Object b=buf.newInstance(raw,registry);encode.invoke(soundCodec,b,aliasHolder);
                writeEnum.invoke(b,src);writeVarInt.invoke(b,get(p,"getId"));
                ((ByteBuf)b).writeFloat((float)volume).writeFloat((float)pitch).writeLong((long)seed);
                return entity.newInstance(b);
            }finally{raw.release();}
        }
    }
}
