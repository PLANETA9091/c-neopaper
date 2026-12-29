package dev.cim.live;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LightChunk;
import net.minecraft.world.level.chunk.LightChunkGetter;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import java.io.*;
import java.util.*;

/**
 * Headless original source lighting computation. Not wired in production
 * until complete mapped authoritative state snapshots are verified.
 *
 * The supplied full-height source columns are lossless palettes of actual
 * registered 1.21.1 block states (not Paper substitute states). A complete
 * 3x3 boundary is mandatory; only the middle chunk's light is certified.
 * Original NeoForge light engine performs propagation; no GPU or pixels.
 * Dynamic mod emissions requiring live block entities remain an explicit
 * gap in this first snapshot implementation.
 */
public final class NativeSourceLightField {
    private NativeSourceLightField(){}
    public record InputColumn(int x,int z,List<byte[]> sections){}
    public record Input(int minY,int height,boolean skylight,int centerX,int centerZ,List<InputColumn> columns){}
    /** mode 0 = absent, 1 = native empty/zero, 2 = native 2048-byte layer. */
    public record Layer(int y,int mode,byte[] nibbleData){}
    public record Result(int minLightSection,int maxLightSectionExclusive,List<Layer> sky,List<Layer> block,int nativeUpdates,double elapsedMs,int changedStates,String mode){}
    private static long key(int x,int z){return ChunkPos.asLong(x,z);}
    private static final class World implements BlockGetter,LightChunkGetter{
        final Map<Long,ProtoChunk> chunks=new LinkedHashMap<>();
        final LevelHeightAccessor height;
        World(LevelHeightAccessor height){this.height=height;}
        @Override public int getHeight(){return height.getHeight();}
        @Override public int getMinBuildHeight(){return height.getMinBuildHeight();}
        @Override public BlockGetter getLevel(){return this;}
        @Override public LightChunk getChunkForLighting(int x,int z){return chunks.get(key(x,z));}
        ProtoChunk known(BlockPos p){
            var chunk=chunks.get(key(p.getX()>>4,p.getZ()>>4));
            if(chunk==null)throw new IllegalStateException("unknown authoritative source chunk at "+p);
            return chunk;
        }
        @Override public BlockState getBlockState(BlockPos p){
            if(isOutsideBuildHeight(p))return Blocks.VOID_AIR.defaultBlockState();
            return known(p).getBlockState(p);
        }
        @Override public FluidState getFluidState(BlockPos p){return getBlockState(p).getFluidState();}
        @Override public BlockEntity getBlockEntity(BlockPos p){if(isOutsideBuildHeight(p))return null;return known(p).getBlockEntity(p);}
    }
    private static BlockState[] decode(byte[] input,Map<String,BlockState> registryCache)throws IOException{
        if(input.length<16||input.length>2_500_000)throw new IOException("invalid source palette extent");
        try(var in=new DataInputStream(new ByteArrayInputStream(input))){
            if(in.readInt()!=0x43494d53||in.readInt()!=1)throw new IOException("invalid native source section header");
            int n=in.readUnsignedShort();if(n<1||n>4096)throw new IOException("invalid source palette size");
            var palette=new BlockState[n];
            for(int i=0;i<n;i++){
                String name=in.readUTF();BlockState state=registryCache.get(name);
                if(state==null){state=BlockStates.parseExact(name);if(state==null)throw new IOException("unmapped original source state "+name);registryCache.put(name,state);}
                if(state.hasDynamicLightEmission())throw new IOException("source dynamic-light context required: "+name);
                palette[i]=state;
            }
            var blocks=new BlockState[4096];for(int i=0;i<4096;i++){int id=in.readUnsignedShort();if(id>=n)throw new IOException("source palette index invalid");blocks[i]=palette[id];}
            if(in.read()!=-1)throw new IOException("unexpected source section tail");
            return blocks;
        }
    }
    public static Result solve(RegistryAccess access,Input input)throws IOException{
        return open(access,input).initialResult();
    }
    public static Session open(RegistryAccess access,Input input)throws IOException{
        return new Session(access,input);
    }
    /** One independently solved source field. Apply only verified new
     * source states; absent/changing boundaries invalidate the cache. */
    public static final class Session {
        private final World world;
        private final LevelLightEngine engine;
        private final Input shape;
        private final Map<String,BlockState> registryCache=new HashMap<>();
        private final Map<Long,List<byte[]>> previous=new HashMap<>();
        private Result initial;
        private boolean unusable;
        private Session(RegistryAccess access,Input input)throws IOException{
            validate(input);shape=input;
            var height=LevelHeightAccessor.create(input.minY,input.height);world=new World(height);
            Registry<Biome> biomes=access.registryOrThrow(Registries.BIOME);
            for(InputColumn c:input.columns){
                var chunk=new ProtoChunk(new ChunkPos(c.x,c.z),UpgradeData.EMPTY,height,biomes,null);
                long key=key(c.x,c.z);if(world.chunks.put(key,chunk)!=null)throw new IOException("duplicate source chunk");
                previous.put(key,c.sections.stream().map(byte[]::clone).toList());
                for(int i=0;i<c.sections.size();i++){
                    var blocks=decode(c.sections.get(i),registryCache);var section=chunk.getSection(i);
                    for(int q=0;q<4096;q++){var state=blocks[q];if(state!=Blocks.AIR.defaultBlockState())section.setBlockState(q&15,q>>8,(q>>4)&15,state);}
                }
                chunk.getSkyLightSources().fillFrom(chunk);
            }
            if(world.chunks.size()!=9)throw new IOException("source boundary not complete");
            long t=System.nanoTime();engine=new LevelLightEngine(world,true,input.skylight);
            for(var chunk:world.chunks.values())for(int i=0;i<chunk.getSectionsCount();i++)
                engine.updateSectionStatus(SectionPos.of(chunk.getPos().x,chunk.getSectionYFromSectionIndex(i),chunk.getPos().z),chunk.getSection(i).hasOnlyAir());
            for(var chunk:world.chunks.values())engine.setLightEnabled(chunk.getPos(),true);
            for(var chunk:world.chunks.values())engine.propagateLightSources(chunk.getPos());
            initial=result(settle(),t,9*input.height*256,"initial");
        }
        public Result initialResult(){return initial;}
        private static void validate(Input input)throws IOException{
            if(input.height<16||input.height>1024||input.height%16!=0||input.minY%16!=0||input.columns.size()!=9)throw new IOException("full bounded source columns required");
            var coords=new HashSet<Long>();
            for(InputColumn c:input.columns)
                if(Math.abs(c.x-input.centerX)>1||Math.abs(c.z-input.centerZ)>1||c.sections.size()!=input.height/16||!coords.add(key(c.x,c.z)))throw new IOException("incomplete or duplicate source boundary");
        }
        private int settle()throws IOException{
            int passes=0,total=0;
            while(engine.hasLightWork()&&passes<64){total+=engine.runLightUpdates();passes++;}
            if(engine.hasLightWork())throw new IOException("source native light failed to converge");
            return total;
        }
        private Result result(int updates,long start,int changed,String mode)throws IOException{
            return new Result(engine.getMinLightSection(),engine.getMaxLightSection(),
                layers(engine,shape,LightLayer.SKY),layers(engine,shape,LightLayer.BLOCK),updates,(System.nanoTime()-start)/1e6,changed,mode);
        }
        private record SectionChange(ProtoChunk chunk,int index,BlockState[] next){}
        /** Actual native listener values, including implicit sky/absent DataLayers.
         * Only the certified center column is readable; no substituted air/light. */
        public synchronized int[] sample(int x,int y,int z)throws IOException{
            if(unusable||x>>4!=shape.centerX||z>>4!=shape.centerZ||y<shape.minY||y>=shape.minY+shape.height)
                throw new IOException("source sample outside current certified center field");
            var p=new BlockPos(x,y,z);
            int b=engine.getLayerListener(LightLayer.BLOCK).getLightValue(p),s=engine.getLayerListener(LightLayer.SKY).getLightValue(p);
            if(b<0||b>15||s<0||s>15)throw new IOException("native light sample range");
            var state=world.getBlockState(p);
            int emission=state.getLightEmission(world,p);
            if(emission<0||emission>15)throw new IOException("native original emission range");
            return new int[]{b,s,state.canOcclude()?1:0,emission};
        }
        public synchronized Result apply(Input input)throws IOException{
            if(unusable)throw new IOException("source light field invalidated");
            validate(input);
            if(input.minY!=shape.minY||input.height!=shape.height||input.skylight!=shape.skylight||input.centerX!=shape.centerX||input.centerZ!=shape.centerZ)throw new IOException("source field boundary or dimension changed");
            long start=System.nanoTime();var changes=new ArrayList<SectionChange>();var accepted=new HashMap<Long,List<byte[]>>();
            // Decode all changes first, before mutating the engine. Invalid or
            // unknown source states never leave a partially updated result.
            for(InputColumn c:input.columns){
                long key=key(c.x,c.z);var prior=previous.get(key);var chunk=world.chunks.get(key);
                if(prior==null||chunk==null)throw new IOException("source boundary changed");
                var newBytes=new ArrayList<byte[]>();
                for(int i=0;i<c.sections.size();i++){
                    byte[] now=c.sections.get(i);
                    if(!Arrays.equals(now,prior.get(i)))changes.add(new SectionChange(chunk,i,decode(now,registryCache)));
                    newBytes.add(now.clone());
                }
                accepted.put(key,List.copyOf(newBytes));
            }
            var changed=new ArrayList<BlockPos>();var dirty=new HashSet<ProtoChunk>();
            try{
                for(var change:changes){
                    var section=change.chunk.getSection(change.index);boolean empty=section.hasOnlyAir();
                    int y=change.chunk.getSectionYFromSectionIndex(change.index);
                    for(int q=0;q<4096;q++){
                        int x=q&15,ly=q>>8,z=(q>>4)&15;var state=change.next[q];
                        if(section.getBlockState(x,ly,z)==state)continue;
                        section.setBlockState(x,ly,z,state);dirty.add(change.chunk);
                        changed.add(new BlockPos(change.chunk.getPos().getMinBlockX()+x,y*16+ly,change.chunk.getPos().getMinBlockZ()+z));
                    }
                    if(empty!=section.hasOnlyAir())engine.updateSectionStatus(SectionPos.of(change.chunk.getPos().x,y,change.chunk.getPos().z),section.hasOnlyAir());
                }
                for(var c:dirty)c.getSkyLightSources().fillFrom(c);
                for(var p:changed)engine.checkBlock(p);
                int updates=settle();previous.clear();previous.putAll(accepted);
                return result(updates,start,changed.size(),"delta");
            }catch(RuntimeException|IOException|LinkageError failure){
                unusable=true;throw new IOException("source light update invalidated",failure);
            }
        }
    }
    private static List<Layer> layers(LevelLightEngine engine,Input input,LightLayer layer)throws IOException{
        var rows=new ArrayList<Layer>();var listener=engine.getLayerListener(layer);
        for(int y=engine.getMinLightSection();y<engine.getMaxLightSection();y++){
            var nativeLayer=listener.getDataLayerData(SectionPos.of(input.centerX,y,input.centerZ));
            if(nativeLayer==null)rows.add(new Layer(y,0,new byte[0]));
            else if(nativeLayer.isEmpty())rows.add(new Layer(y,1,new byte[0]));
            else{byte[] data=nativeLayer.copy().getData();if(data.length!=2048)throw new IOException("unexpected native light section size");rows.add(new Layer(y,2,data));}
        }
        return List.copyOf(rows);
    }
}
