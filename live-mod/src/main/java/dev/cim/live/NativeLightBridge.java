package dev.cim.live;

import net.minecraft.core.RegistryAccess;
import java.io.*;
import java.util.*;
import java.util.function.Function;

/**
 * Opt-in binary seam for the live renderer/engine. No public socket.
 * A dedicated Paper worker may compute immutable original state snapshots
 * independently of the gameplay tick. Revisions and bounded cache prevent
 * applying a stale or approximate source-light result. Front-end authoritative
 * chunk snapshot, revision checks at send, and client light packet routing
 * are separate integration gates.
 */
public final class NativeLightBridge {
    public static final String KEY="cim.native.light";
    public static final String SAMPLE_VERSION_KEY="cim.native.light.sample.version",CONTEXT_VERSION_KEY="cim.native.light.context.version",ACTION_CONTEXT_VERSION_KEY="cim.native.light.action.context.version";
    private static final int MAGIC=0x43494d42,VERSION=1,MAX_REQUEST=16*1024*1024,MAX_CACHED=Math.max(1,Math.min(32,Integer.getInteger("cim.nativeSourceLightingCacheCapacity",8)));
    private static final int FULL=0,DELTA=1,DROP=2,SAMPLE=3,FULL_CONTEXT=4,DELTA_CONTEXT=5,FULL_ACTION_CONTEXT=6,DELTA_ACTION_CONTEXT=7;
    private record Key(String world,int x,int z){}
    private record Section(int x,int z,int y,byte[] bytes){}
    private record Field(long revision,NativeSourceLightField.Input input,NativeSourceLightField.Session session,NativeSourceLightField.Result previous){}
    private final RegistryAccess registry;
    private final LinkedHashMap<Key,Field> cache=new LinkedHashMap<>(16,.75f,true);
    public NativeLightBridge(RegistryAccess registry){this.registry=Objects.requireNonNull(registry);}
    public static void publish(RegistryAccess registry){
        var bridge=new NativeLightBridge(registry);
        System.getProperties().put(KEY,(Function<byte[],byte[]>)bridge::call);
        System.setProperty(SAMPLE_VERSION_KEY,"2");System.setProperty(CONTEXT_VERSION_KEY,"1");System.setProperty(ACTION_CONTEXT_VERSION_KEY,"1");
    }
    /** Embedded runtime may initialise source server lifecycle after common setup.
     * Install the opt-in seam now, but resolve the true registry only after the actual source is ready. */
    public static void publishDeferred(){
        System.setProperty(SAMPLE_VERSION_KEY,"2");System.setProperty(CONTEXT_VERSION_KEY,"1");System.setProperty(ACTION_CONTEXT_VERSION_KEY,"1");
        System.getProperties().putIfAbsent(KEY,new Function<byte[],byte[]>() {
            private NativeLightBridge delegate;
            @Override public synchronized byte[] apply(byte[] request){
                if(delegate==null){
                    var server=net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer();
                    if(server==null||server instanceof FacadeServer||!server.isReady())
                        throw new IllegalStateException("native source server registry not ready");
                    delegate=new NativeLightBridge(server.registryAccess());
                    org.slf4j.LoggerFactory.getLogger("cimlive").info("[cim-light] original registry binary seam resolved from live server");
                }
                return delegate.call(request);
            }
        });
    }
    private static byte[] readBlob(DataInputStream d)throws IOException{
        int n=d.readInt();if(n<16||n>2_500_000)throw new IOException("invalid source section byte length");
        byte[] raw=d.readNBytes(n);if(raw.length!=n)throw new EOFException("truncated source section");return raw;
    }
    private record ColumnContext(List<NativeSourceLightField.DynamicCell> cells,net.minecraft.nbt.ListTag auxiliary,boolean complete){}
    private static net.minecraft.nbt.CompoundTag nativeTag(DataInputStream d)throws IOException{
        int size=d.readInt();if(size<=0||size>262144)throw new IOException("bounded original context NBT");
        byte[] raw=d.readNBytes(size);if(raw.length!=size)throw new EOFException("truncated original context NBT");
        try(var in=new DataInputStream(new ByteArrayInputStream(raw))){
            var tag=net.minecraft.nbt.NbtIo.read(in,net.minecraft.nbt.NbtAccounter.create(2*1024*1024));
            eof(in);if(tag==null)throw new IOException("missing original compound NBT");return tag;
        }
    }
    private static ColumnContext context(DataInputStream d,int x,int z,int minY,int height)throws IOException{
        if(!d.readBoolean())return new ColumnContext(List.of(),null,false);
        int n=d.readInt();if(n<0||n>4096)throw new IOException("bounded original dynamic context count");
        var cells=new ArrayList<NativeSourceLightField.DynamicCell>();var seen=new HashSet<net.minecraft.core.BlockPos>();
        for(int i=0;i<n;i++){
            var p=new net.minecraft.core.BlockPos(d.readInt(),d.readInt(),d.readInt());
            if(p.getX()>>4!=x||p.getZ()>>4!=z||p.getY()<minY||p.getY()>=minY+height||!seen.add(p))throw new IOException("original dynamic context position");
            cells.add(new NativeSourceLightField.DynamicCell(p,nativeTag(d)));
        }
        net.minecraft.nbt.ListTag aux=null;
        if(d.readBoolean()){
            var wrap=nativeTag(d);if(!wrap.contains("auxiliary",net.minecraft.nbt.Tag.TAG_LIST)||wrap.getAllKeys().size()!=1)throw new IOException("original auxiliary list expected");
            aux=wrap.getList("auxiliary",net.minecraft.nbt.Tag.TAG_COMPOUND);
        }
        return new ColumnContext(List.copyOf(cells),aux,true);
    }
    /** Assemble a complete candidate native column from the original
     * per-cell action data. Never invent an emitter or re-encode a light
     * value from a material. The original source field independently
     * enumerates all dynamic cells and rejects missing/extra contexts.
     */
    private static ColumnContext actionContext(DataInputStream d,int x,int z,int minY,int height)throws IOException{
        if(!d.readBoolean())return new ColumnContext(List.of(),null,false);
        int n=d.readInt();if(n<0||n>4096)throw new IOException("bounded original action context count");
        var cells=new ArrayList<NativeSourceLightField.DynamicCell>();
        var seen=new HashSet<net.minecraft.core.BlockPos>();var merged=new net.minecraft.nbt.ListTag();
        for(int i=0;i<n;i++){
            var p=new net.minecraft.core.BlockPos(d.readInt(),d.readInt(),d.readInt());
            if(p.getX()>>4!=x||p.getZ()>>4!=z||p.getY()<minY||p.getY()>=minY+height||!seen.add(p))
                throw new IOException("original action context position");
            cells.add(new NativeSourceLightField.DynamicCell(p,nativeTag(d)));
            if(d.readBoolean()){
                var wrap=nativeTag(d);
                if(!wrap.contains("auxiliary",net.minecraft.nbt.Tag.TAG_LIST)||wrap.getAllKeys().size()!=1)
                    throw new IOException("original per-cell auxiliary list expected");
                var list=wrap.getList("auxiliary",net.minecraft.nbt.Tag.TAG_COMPOUND);
                if(list.size()!=1)throw new IOException("original per-cell auxiliary extent");
                var row=list.getCompound(0);
                if(!row.contains("pos",net.minecraft.nbt.Tag.TAG_LONG)||!row.contains("level",net.minecraft.nbt.Tag.TAG_BYTE)||
                        !net.minecraft.core.BlockPos.of(row.getLong("pos")).equals(p)||row.getByte("level")<1||row.getByte("level")>15)
                    throw new IOException("original auxiliary cell identity/level");
                merged.add(row.copy());
            }
        }
        return new ColumnContext(List.copyOf(cells),merged.isEmpty()?null:merged,true);
    }
    private static NativeSourceLightField.InputColumn column(int x,int z,List<byte[]> sections,ColumnContext context){
        return new NativeSourceLightField.InputColumn(x,z,sections,context.cells,context.auxiliary,context.complete);
    }
    private static void eof(DataInputStream d)throws IOException{if(d.read()!=-1)throw new IOException("unexpected request tail");}
    private static byte[] fail(long revision,String reason){
        try{
            var b=new ByteArrayOutputStream();try(var d=new DataOutputStream(b)){
                d.writeInt(MAGIC);d.writeInt(VERSION);d.writeByte(0);d.writeLong(revision);
                String message=reason==null?"unknown source failure":reason;
                d.writeUTF(message.substring(0,Math.min(4096,message.length())));
            }return b.toByteArray();
        }catch(IOException impossible){throw new UncheckedIOException(impossible);}
    }
    public synchronized byte[] call(byte[] request){
        long revision=-1;Key key=null;int operation=-1;
        if(request==null||request.length>MAX_REQUEST)return fail(revision,"bounded source request");
        try(var d=new DataInputStream(new ByteArrayInputStream(request))){
            if(d.readInt()!=MAGIC||d.readInt()!=VERSION)throw new IOException("source light protocol mismatch");
            int op=d.readUnsignedByte();operation=op;String world=d.readUTF();int x=d.readInt(),z=d.readInt();
            if(world.isBlank()||world.length()>128)throw new IOException("invalid opaque world key");key=new Key(world,x,z);
            revision=d.readLong();long prior=d.readLong();
            if(revision<0)throw new IOException("invalid state revision");
            if(op==DROP){eof(d);cache.remove(key);return success(revision,null,null);}
            int minY=d.readInt(),height=d.readInt();boolean sky=d.readBoolean();
            if(height<16||height>1024||height%16!=0||minY%16!=0)throw new IOException("invalid source dimension");
            Field old=cache.get(key);
            if(op==SAMPLE){
                // Read-only, revision-bound actual native getter (including implicit sky).
                if(old==null||old.revision!=revision||prior!=revision||minY!=old.input.minY()||height!=old.input.height()||sky!=old.input.skylight())throw new IOException("stale source light sample");
                int count=d.readInt();if(count<0||count>65536)throw new IOException("invalid source sample count");
                var out=new ByteArrayOutputStream();try(var writer=new DataOutputStream(out)){
                    writer.writeInt(MAGIC);writer.writeInt(VERSION);writer.writeByte(1);writer.writeLong(revision);writer.writeInt(count);
                    for(int i=0;i<count;i++){int[] row=old.session.sample(d.readInt(),d.readInt(),d.readInt());for(int v:row)writer.writeByte(v);}
                    eof(d);
                }return out.toByteArray();
            }

            if(op==FULL||op==FULL_CONTEXT||op==FULL_ACTION_CONTEXT){
                if(old!=null&&revision<=old.revision)throw new IOException("stale full state revision");
                int columns=d.readInt();if(columns!=9)throw new IOException("complete source boundary required");
                var input=new ArrayList<NativeSourceLightField.InputColumn>();var coords=new HashSet<Long>();
                for(int i=0;i<columns;i++){
                    int cx=d.readInt(),cz=d.readInt();long ck=net.minecraft.world.level.ChunkPos.asLong(cx,cz);
                    if(Math.abs(cx-x)>1||Math.abs(cz-z)>1||!coords.add(ck))throw new IOException("invalid source column boundary");
                    int n=d.readInt();if(n!=height/16)throw new IOException("incomplete source height");
                    var sections=new ArrayList<byte[]>();
                    for(int j=0;j<n;j++)sections.add(readBlob(d));
                    input.add(op==FULL_ACTION_CONTEXT?column(cx,cz,List.copyOf(sections),actionContext(d,cx,cz,minY,height)):op==FULL_CONTEXT?column(cx,cz,List.copyOf(sections),context(d,cx,cz,minY,height)):new NativeSourceLightField.InputColumn(cx,cz,List.copyOf(sections)));
                }
                eof(d);
                var state=new NativeSourceLightField.Input(minY,height,sky,x,z,List.copyOf(input));
                var session=NativeSourceLightField.open(registry,state);var result=session.initialResult();
                cache.put(key,new Field(revision,state,session,result));
                if(cache.size()>MAX_CACHED){var it=cache.keySet().iterator();it.next();it.remove();}
                return success(revision,result,null);
            }
            if(op!=DELTA&&op!=DELTA_CONTEXT&&op!=DELTA_ACTION_CONTEXT)throw new IOException("unknown source light operation");
            if(old==null||prior!=old.revision||revision<=prior)throw new IOException("missing/stale source revision; full snapshot required");
            if(minY!=old.input.minY()||height!=old.input.height()||sky!=old.input.skylight())throw new IOException("source dimension changed");
            int count=d.readInt();if(count<0||count>9*height/16)throw new IOException("invalid source delta count");
            var changed=new LinkedHashMap<Long,Map<Integer,byte[]>>();
            for(int i=0;i<count;i++){
                int cx=d.readInt(),cz=d.readInt(),sy=d.readInt(),index=sy-(minY>>4);
                if(Math.abs(cx-x)>1||Math.abs(cz-z)>1||index<0||index>=height/16)throw new IOException("delta outside source boundary");
                long ck=net.minecraft.world.level.ChunkPos.asLong(cx,cz);
                if(changed.computeIfAbsent(ck,k->new HashMap<>()).put(index,readBlob(d))!=null)throw new IOException("duplicate source section delta");
            }
            var contexts=new HashMap<Long,ColumnContext>();
            if(op==DELTA_CONTEXT||op==DELTA_ACTION_CONTEXT){
                int n=d.readInt();if(n!=9)throw new IOException("complete original context boundary required");
                for(int i=0;i<n;i++){
                    int cx=d.readInt(),cz=d.readInt();long ck=net.minecraft.world.level.ChunkPos.asLong(cx,cz);
                    if(Math.abs(cx-x)>1||Math.abs(cz-z)>1||contexts.containsKey(ck))throw new IOException("invalid original context boundary");
                    contexts.put(ck,op==DELTA_ACTION_CONTEXT?actionContext(d,cx,cz,minY,height):context(d,cx,cz,minY,height));
                }
            }else if(old.input.columns().stream().anyMatch(NativeSourceLightField.InputColumn::auxComplete))throw new IOException("legacy delta cannot update original dynamic context");
            eof(d);
            var cols=new ArrayList<NativeSourceLightField.InputColumn>();
            for(var c:old.input.columns()){
                var edits=changed.get(net.minecraft.world.level.ChunkPos.asLong(c.x(),c.z()));
                if(edits==null&&op==DELTA){cols.add(c);continue;}
                var updated=new ArrayList<byte[]>(c.sections());
                if(edits!=null)for(var entry:edits.entrySet())updated.set(entry.getKey(),entry.getValue());
                cols.add((op==DELTA_CONTEXT||op==DELTA_ACTION_CONTEXT)?column(c.x(),c.z(),List.copyOf(updated),Objects.requireNonNull(contexts.get(net.minecraft.world.level.ChunkPos.asLong(c.x(),c.z())))):new NativeSourceLightField.InputColumn(c.x(),c.z(),List.copyOf(updated)));
            }
            var input=new NativeSourceLightField.Input(minY,height,sky,x,z,List.copyOf(cols));
            var result=old.session.apply(input);
            byte[] answer=success(revision,result,old.previous);
            cache.put(key,new Field(revision,input,old.session,result));
            return answer;
        }catch(Exception|LinkageError gap){
            // A failed solve, version mismatch or partial revision must not
            // accidentally permit newer updates atop stale light.
            if(key!=null&&operation!=SAMPLE)cache.remove(key); // readonly sample failure does not invalidate current light
            return fail(revision,gap.toString());
        }
    }
    private static byte[] success(long revision,NativeSourceLightField.Result next,NativeSourceLightField.Result prior)throws IOException{
        var b=new ByteArrayOutputStream();try(var d=new DataOutputStream(b)){
            d.writeInt(MAGIC);d.writeInt(VERSION);d.writeByte(1);d.writeLong(revision);
            d.writeBoolean(next!=null);
            if(next!=null){
                d.writeInt(next.minLightSection());d.writeInt(next.maxLightSectionExclusive());
                d.writeInt(next.changedStates());d.writeInt(next.nativeUpdates());d.writeDouble(next.elapsedMs());
                lanes(d,next.sky(),prior==null?null:prior.sky());
                lanes(d,next.block(),prior==null?null:prior.block());
            }
        }return b.toByteArray();
    }
    private static void lanes(DataOutputStream d,List<NativeSourceLightField.Layer> next,List<NativeSourceLightField.Layer> prior)throws IOException{
        var updates=new ArrayList<NativeSourceLightField.Layer>();
        for(int i=0;i<next.size();i++){
            var n=next.get(i);var p=prior==null?null:prior.get(i);
            if(p!=null&&p.y()!=n.y())throw new IOException("native light section offset changed");
            if(p!=null&&p.mode()==n.mode()&&Arrays.equals(p.nibbleData(),n.nibbleData()))continue;
            // Native absence is not a fabricated all-zero layer. Receiver must
            // explicitly handle loss of a previously present field as a gap.
            if(n.mode()==0&&p!=null&&p.mode()!=0)throw new IOException("source layer became absent; full authoritative resync required");
            if(n.mode()!=0)updates.add(n);
        }
        d.writeInt(updates.size());
        for(var l:updates){d.writeInt(l.y());d.writeByte(l.mode());if(l.mode()==2){if(l.nibbleData().length!=2048)throw new IOException("native light extent");d.write(l.nibbleData());}}
    }
}
