package dev.cim.live;

import com.google.gson.Gson;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import java.nio.file.*;
import java.util.*;

/**
 * Actual original dedicated-source trial. Exercise original live BE setter,
 * serialization and native loadStatic; no synthesized input NBT or guessed
 * dynamic emission rules. Strict private fixture path/empty-cell guard.
 */
final class NativeDynamicEmissionProofDriver {
    static void run(ServerStartedEvent event){
        String target=System.getProperty("cim.nativeDynamicEmissionProofOutput"),root=System.getProperty("cim.nativeDynamicEmissionProofRoot");
        if(target==null||root==null)return;
        var logger=org.slf4j.LoggerFactory.getLogger("cimlive");
        try{
            Path allowed=Path.of(root).toRealPath();
            Path actual=event.getServer().getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
            if(!actual.startsWith(allowed))throw new IllegalStateException("refused non-QA original world "+actual);
            ServerLevel world=event.getServer().overworld();
            var pos=new BlockPos(0,180,0);
            if(!world.getBlockState(pos).isAir()||world.getBlockEntity(pos)!=null)throw new IllegalStateException("source fixture cell occupied");
            var out=new ArrayList<Map<String,Object>>();int count=0,passed=0,unhandled=0;
            try{
                for(var block:BuiltInRegistries.BLOCK)for(var state:block.getStateDefinition().getPossibleStates()){
                    if(!state.hasDynamicLightEmission())continue;count++;
                    var row=new LinkedHashMap<String,Object>();row.put("source",BlockStateParser.serialize(state));
                    try{
                        world.setBlock(pos,state,3);
                        var be=world.getBlockEntity(pos);
                        if(be==null)throw new IllegalStateException("no actual original block entity");
                        // This driver only exercises the known original material setter
                        // if present. Other arbitrary dynamic contexts remain explicit gaps.
                        var setter=be.getClass().getMethod("setMaterial",BlockState.class);
                        var material=be.getClass().getMethod("getMaterial");
                        var consumed=be.getClass().getMethod("setConsumedItem",net.minecraft.world.item.ItemStack.class);
                        var tests=new ArrayList<Map<String,Object>>();NativeSourceLightField.Session deltaSession=null;NativeSourceLightField.Input initialContext=null;NativeLightBridge wire=null;
                        for(var originalMaterial:List.of(Blocks.STONE.defaultBlockState(),Blocks.GLOWSTONE.defaultBlockState())){
                            // Original setter and consumed material item, as in the actual native use path.
                            consumed.invoke(be,new net.minecraft.world.item.ItemStack(originalMaterial.getBlock()));
                            setter.invoke(be,originalMaterial);
                            Object liveMaterial=material.invoke(be);
                            int beforeLoad=state.getLightEmission(world,pos);
                            // Real original onLoad performs native auxiliary light calculation. This
                            // explicitly tests original load lifecycle, not unimplemented click timing.
                            be.onLoad();
                            int live=state.getLightEmission(world,pos);
                            var exact=be.saveWithFullMetadata(world.registryAccess());
                            var nativeAux=world.getAuxLightManager(pos);
                            if(!(nativeAux instanceof net.neoforged.neoforge.common.world.LevelChunkAuxiliaryLightManager originalAux))throw new IllegalStateException("original auxiliary manager unavailable");
                            var auxTag=originalAux.serializeNBT(world.registryAccess());
                            var detachedAux=new net.neoforged.neoforge.common.world.LevelChunkAuxiliaryLightManager(null);
                            if(auxTag!=null)detachedAux.deserializeNBT(world.registryAccess(),auxTag.copy());
                            BlockEntity restored=null;String loadMode="native-loadStatic";String loadGap="";
                            try{restored=BlockEntity.loadStatic(pos,state,exact.copy(),world.registryAccess());}catch(Exception|LinkageError failure){loadGap=failure.toString();}
                            if(restored==null||!restored.getType().equals(be.getType())||!Objects.equals(liveMaterial,material.invoke(restored))){
                                if(!(state.getBlock() instanceof net.minecraft.world.level.block.EntityBlock factory))throw new IllegalStateException("actual original BE factory unavailable");
                                restored=factory.newBlockEntity(pos,state);
                                if(restored==null||!restored.getType().equals(be.getType()))throw new IllegalStateException("actual original BE type mismatch");
                                restored.setLevel(world);restored.loadWithComponents(exact.copy(),world.registryAccess());
                                loadMode="native-context-aware-loadWithComponents";
                            }
                            var snapshot=blockView(world,pos,state,restored,detachedAux);
                            int replay=state.getLightEmission(snapshot,pos);
                            Object copiedMaterial=material.invoke(restored);
                            if(!Objects.equals(liveMaterial,copiedMaterial)||live!=replay||originalAux.getLightAt(pos)!=detachedAux.getLightAt(pos))throw new IllegalStateException("native material/emission replay mismatch material="+liveMaterial+"→"+copiedMaterial+" light="+live+"→"+replay+" aux="+originalAux.getLightAt(pos)+"→"+detachedAux.getLightAt(pos)+" nbt="+exact);
                            var sample=new LinkedHashMap<String,Object>();sample.put("material",BlockStateParser.serialize((BlockState)liveMaterial));sample.put("preLoadEmission",beforeLoad);sample.put("liveEmission",live);sample.put("restoredEmission",replay);sample.put("nbt",exact.toString());sample.put("nativeAuxNbt",auxTag==null?null:auxTag.toString());sample.put("nativeAuxLevel",originalAux.getLightAt(pos));sample.put("originalType",be.getType().toString());sample.put("loadMode",loadMode);
                            if(Boolean.getBoolean("cim.nativeDynamicReplicaProof")){
                                var known=new LinkedHashMap<BlockPos,BlockState>();
                                for(int dz=-1;dz<=1;dz++)for(int dy=-1;dy<=1;dy++)for(int dx=-1;dx<=1;dx++){
                                    var p=pos.offset(dx,dy,dz);known.put(p,world.getBlockState(p));
                                }
                                var receipt=NativeDynamicContextReplica.capture(world.registryAccess().freeze(),pos,known,exact);
                                if(receipt.emission()!=live||!Objects.equals(receipt.nativeAuxiliary(),auxTag)||!receipt.exactEntity().equals(exact))throw new IllegalStateException("detached original lifecycle diff");
                                sample.put("strictReplicaEmission",receipt.emission());sample.put("strictReplicaAuxiliaryExact",true);
                                if(Boolean.getBoolean("cim.nativeDynamicActionWireProof")){
                                    UUID actionWorld=UUID.nameUUIDFromBytes(world.dimension().location().toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                                    UUID actionNonce=UUID.randomUUID();
                                    String[] head=new String[19];head[17]=actionWorld.toString();head[18]=actionNonce.toString();
                                    var action=NativeDynamicActionObservation.request(head);
                                    String record=NativeDynamicActionObservation.capture(action,world.registryAccess().freeze(),pos,known,exact);
                                    String[] fields=record.split("\\t",-1);
                                    if(fields.length!=10||!fields[0].equals("native-dynamic-context")||!fields[1].equals(head[17])||!fields[2].equals(head[18])||
                                        Integer.parseInt(fields[3])!=pos.getX()||Integer.parseInt(fields[4])!=pos.getY()||Integer.parseInt(fields[5])!=pos.getZ()||
                                        !fields[6].equals(BlockStateParser.serialize(state))||Integer.parseInt(fields[7])!=live||
                                        !exact.equals(readActionTag(fields[8])))throw new IllegalStateException("original action envelope mismatch");
                                    if(auxTag==null?!fields[9].equals("-"):!auxTag.equals(readActionTag(fields[9]).getList("auxiliary",net.minecraft.nbt.Tag.TAG_COMPOUND)))throw new IllegalStateException("original action auxiliary lost");
                                    head[18]="invalid";if(NativeDynamicActionObservation.request(head)!=null||NativeDynamicActionObservation.request(new String[17])!=null)throw new IllegalStateException("unbound legacy request accepted");
                                    sample.put("nativeActionEnvelopeExact",true);
                                }

                            }
                            if(Boolean.getBoolean("cim.nativeDynamicLightFieldProof")){
                                var field=field(world,pos,state,exact,auxTag,true);
                                int[] center=field.sample(pos.getX(),pos.getY(),pos.getZ());
                                int adjacent=Math.max(field.sample(1,pos.getY(),0)[0],Math.max(field.sample(0,pos.getY(),1)[0],field.sample(0,pos.getY()+1,0)[0]));
                                if(center[3]!=live||center[0]!=live||(live==0?adjacent!=0:adjacent<=0))throw new IllegalStateException("native source dynamic engine propagation mismatch center="+Arrays.toString(center)+" adjacent="+adjacent+" live="+live);
                                sample.put("nativeFieldCenter",center[0]);sample.put("nativeFieldEmission",center[3]);sample.put("nativeFieldAdjacentMax",adjacent);sample.put("nativeFieldUpdates",field.initialResult().nativeUpdates());
                                if(live>0){boolean rejected=false;try{field(world,pos,state,exact,auxTag,false);}catch(java.io.IOException expected){rejected=true;}if(!rejected)throw new IllegalStateException("dynamic source field accepted missing context");sample.put("missingContextRejected",true);}
                                if(Boolean.getBoolean("cim.nativeDynamicLightDeltaProof")){
                                    var input=fieldInput(pos,state,exact,auxTag,true);
                                    if(deltaSession==null){deltaSession=NativeSourceLightField.open(world.registryAccess(),input);initialContext=input;
                                        if(Boolean.getBoolean("cim.nativeDynamicLightWireProof")){
                                            wire=new NativeLightBridge(world.registryAccess());wireResult(wire,input,4,1,-1,true);if(wireSample(wire,input,1)!=0)throw new IllegalStateException("wire original stone light");
                                        }
                                    }
                                    else{
                                        var result=deltaSession.apply(input);int[] dynamic=deltaSession.sample(0,pos.getY(),0);
                                        int side=Math.max(deltaSession.sample(1,pos.getY(),0)[0],Math.max(deltaSession.sample(0,pos.getY(),1)[0],deltaSession.sample(0,pos.getY()+1,0)[0]));
                                        if(result.changedStates()!=1||result.nativeUpdates()<=0||dynamic[0]!=live||dynamic[3]!=live||side!=adjacent)throw new IllegalStateException("material-only source delta mismatch "+result.changedStates()+" "+Arrays.toString(dynamic)+" side="+side);
                                        var stable=deltaSession.apply(input);
                                        if(stable.changedStates()!=0||stable.nativeUpdates()!=0)throw new IllegalStateException("unchanged dynamic context recomputed");
                                        boolean rejected=false;try{deltaSession.apply(fieldInput(pos,state,exact,auxTag,false));}catch(java.io.IOException expected){rejected=true;}
                                        if(!rejected||deltaSession.sample(0,pos.getY(),0)[0]!=live)throw new IllegalStateException("missing context delta not safely rejected");
                                        var reverse=deltaSession.apply(initialContext);var reversed=deltaSession.sample(0,pos.getY(),0);
                                        if(reverse.changedStates()!=1||reverse.nativeUpdates()<=0||reversed[0]!=0||reversed[3]!=0||deltaSession.sample(1,pos.getY(),0)[0]!=0)throw new IllegalStateException("dynamic source reverse delta mismatch");
                                        if(wire!=null){
                                            var d=wireResult(wire,input,5,2,1,true);if(d[0]!=1||d[1]<=0||wireSample(wire,input,2)!=15)throw new IllegalStateException("wire material delta failed");
                                            var same=wireResult(wire,input,5,3,2,true);if(same[0]!=0||same[1]!=0)throw new IllegalStateException("wire unchanged context recomputed");
                                            var back=wireResult(wire,initialContext,5,4,3,true);if(back[0]!=1||wireSample(wire,initialContext,4)!=0)throw new IllegalStateException("wire reverse failed");
                                            wireResult(wire,fieldInput(pos,state,exact,auxTag,false),5,5,4,false);
                                            boolean stale=false;try{wireSample(wire,initialContext,4);}catch(java.io.IOException expected){stale=true;}
                                            if(!stale)throw new IllegalStateException("wire stale sample published");
                                            wireResult(wire,input,4,6,-1,true);if(wireSample(wire,input,6)!=15)throw new IllegalStateException("wire full recovery failed");
                                            sample.put("nativeContextWireDeltaStates",d[0]);sample.put("nativeContextWireUnchangedUpdates",same[1]);sample.put("nativeContextWireReverseStates",back[0]);sample.put("nativeContextWireMissingRejectedAndRecovered",true);
                                        }
                                        sample.put("materialOnlyDeltaStates",result.changedStates());sample.put("materialOnlyDeltaNativeUpdates",result.nativeUpdates());
                                        sample.put("materialOnlyUnchangedUpdates",stable.nativeUpdates());sample.put("materialOnlyReverseStates",reverse.changedStates());sample.put("materialOnlyReverseUpdates",reverse.nativeUpdates());sample.put("missingDeltaContextRejectedWithoutMutation",true);
                                    }
                                }
                            }
                            if(!loadGap.isEmpty())sample.put("loadStaticGap",loadGap);tests.add(sample);

                        }
                        if(tests.size()!=2||Objects.equals(tests.get(0).get("liveEmission"),tests.get(1).get("liveEmission")))throw new IllegalStateException("nonvacuous dynamic emission not established");
                        row.put("status","original-live-roundtrip");row.put("samples",tests);passed++;
                    }catch(Exception|LinkageError failure){row.put("status","native-context-gap");row.put("gap",failure.toString());unhandled++;}
                    finally{world.setBlock(pos,Blocks.AIR.defaultBlockState(),3);var aux=world.getAuxLightManager(pos);if(aux!=null)aux.removeLightAt(pos);}
                    out.add(row);
                }
            }finally{world.setBlock(pos,Blocks.AIR.defaultBlockState(),3);var aux=world.getAuxLightManager(pos);if(aux!=null)aux.removeLightAt(pos);}
            if(!world.getBlockState(pos).isAir()||world.getBlockEntity(pos)!=null)throw new IllegalStateException("fixture restore failed");
            var report=new LinkedHashMap<String,Object>();
            report.put("sourceDynamicStates",count);report.put("passed",passed);report.put("gaps",unhandled);
            report.put("fixtureRestored",true);report.put("rows",out);
            if(Boolean.getBoolean("cim.nativeDynamicActionUseProof")){
                var actions=NativeDynamicUseProofDriver.run();report.put("actualSourceActions",actions);
                if(Boolean.getBoolean("cim.nativeDynamicActionColumnProof")){
                    try{report.put("actualSourceActionColumn",NativeDynamicColumnActionProof.run(world.registryAccess(),actions));}
                    catch(Exception|LinkageError gap){report.put("actualSourceActionColumn",Map.of("passed",false,"gap",gap.toString()));}
                }
            }
            Files.writeString(Path.of(target),new Gson().toJson(report),StandardOpenOption.CREATE_NEW);
            logger.info("CIM_DYNAMIC_ORIGINAL_EMISSION_PROOF count={} passed={} gaps={}",count,passed,unhandled);
        }catch(Exception|LinkageError failure){logger.warn("CIM_DYNAMIC_ORIGINAL_EMISSION_PROOF_FAILED",failure);}
    }
    private static void header(java.io.DataOutputStream d,NativeSourceLightField.Input input,int op,long rev,long prior)throws java.io.IOException{
        d.writeInt(0x43494d42);d.writeInt(1);d.writeByte(op);d.writeUTF("native-dynamic-source-qa");d.writeInt(input.centerX());d.writeInt(input.centerZ());d.writeLong(rev);d.writeLong(prior);d.writeInt(input.minY());d.writeInt(input.height());d.writeBoolean(input.skylight());
    }
    private static net.minecraft.nbt.CompoundTag readActionTag(String b64)throws java.io.IOException{
        try(var d=new java.io.DataInputStream(new java.io.ByteArrayInputStream(Base64.getDecoder().decode(b64)))){
            var tag=net.minecraft.nbt.NbtIo.read(d,net.minecraft.nbt.NbtAccounter.create(2*1024*1024));
            if(d.read()!=-1)throw new java.io.IOException("unexpected action NBT tail");return tag;
        }
    }
    private static void tag(java.io.DataOutputStream out,net.minecraft.nbt.CompoundTag nbt)throws java.io.IOException{
        var raw=new java.io.ByteArrayOutputStream();try(var d=new java.io.DataOutputStream(raw)){net.minecraft.nbt.NbtIo.write(nbt,d);}
        byte[] bytes=raw.toByteArray();out.writeInt(bytes.length);out.write(bytes);
    }
    private static void context(java.io.DataOutputStream out,NativeSourceLightField.InputColumn col)throws java.io.IOException{
        out.writeBoolean(col.auxComplete());if(!col.auxComplete())return;
        out.writeInt(col.dynamicCells().size());for(var c:col.dynamicCells()){var p=c.pos();out.writeInt(p.getX());out.writeInt(p.getY());out.writeInt(p.getZ());tag(out,c.originalEntity());}
        out.writeBoolean(col.originalAuxiliary()!=null);
        if(col.originalAuxiliary()!=null){var wrap=new net.minecraft.nbt.CompoundTag();wrap.put("auxiliary",col.originalAuxiliary());tag(out,wrap);}
    }
    private static int[] wireResult(NativeLightBridge bridge,NativeSourceLightField.Input input,int op,long rev,long prior,boolean success)throws java.io.IOException{
        var raw=new java.io.ByteArrayOutputStream();try(var d=new java.io.DataOutputStream(raw)){
            header(d,input,op,rev,prior);
            if(op==4){
                d.writeInt(input.columns().size());for(var c:input.columns()){d.writeInt(c.x());d.writeInt(c.z());d.writeInt(c.sections().size());for(byte[] sec:c.sections()){d.writeInt(sec.length);d.write(sec);}context(d,c);}
            }else{
                d.writeInt(0); // context-only delta, identical original section bytes
                d.writeInt(input.columns().size());for(var c:input.columns()){d.writeInt(c.x());d.writeInt(c.z());context(d,c);}
            }
        }
        try(var in=new java.io.DataInputStream(new java.io.ByteArrayInputStream(bridge.call(raw.toByteArray())))){
            if(in.readInt()!=0x43494d42||in.readInt()!=1)throw new java.io.IOException("native wire header");
            int ok=in.readUnsignedByte();if(in.readLong()!=rev)throw new java.io.IOException("native wire revision");
            if(ok==0){String gap=in.readUTF();if(success)throw new java.io.IOException(gap);return new int[]{-1,-1};}
            if(!success||ok!=1||!in.readBoolean())throw new java.io.IOException("native wire result");
            in.readInt();in.readInt();return new int[]{in.readInt(),in.readInt()};
        }
    }
    private static int wireSample(NativeLightBridge bridge,NativeSourceLightField.Input input,long rev)throws java.io.IOException{
        var raw=new java.io.ByteArrayOutputStream();try(var d=new java.io.DataOutputStream(raw)){header(d,input,3,rev,rev);d.writeInt(1);d.writeInt(0);d.writeInt(180);d.writeInt(0);}
        try(var in=new java.io.DataInputStream(new java.io.ByteArrayInputStream(bridge.call(raw.toByteArray())))){
            if(in.readInt()!=0x43494d42||in.readInt()!=1)throw new java.io.IOException("native sample header");
            int ok=in.readUnsignedByte();if(in.readLong()!=rev)throw new java.io.IOException("native sample revision");if(ok!=1)throw new java.io.IOException(in.readUTF());
            if(in.readInt()!=1)throw new java.io.IOException("native sample count");int block=in.readUnsignedByte();in.readUnsignedByte();in.readUnsignedByte();int emission=in.readUnsignedByte();if(block!=emission||in.read()!=-1)throw new java.io.IOException("native sample mismatch");return block;
        }
    }
    private static NativeSourceLightField.Session field(ServerLevel world,BlockPos pos,BlockState state,net.minecraft.nbt.CompoundTag nbt,net.minecraft.nbt.ListTag aux,boolean complete)throws java.io.IOException{
        return NativeSourceLightField.open(world.registryAccess(),fieldInput(pos,state,nbt,aux,complete));
    }
    private static NativeSourceLightField.Input fieldInput(BlockPos pos,BlockState state,net.minecraft.nbt.CompoundTag nbt,net.minecraft.nbt.ListTag aux,boolean complete)throws java.io.IOException{
        int minY=(pos.getY()>>4)*16;
        var columns=new ArrayList<NativeSourceLightField.InputColumn>();
        for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++){
            boolean center=x==0&&z==0;
            var raw=new java.io.ByteArrayOutputStream();
            try(var d=new java.io.DataOutputStream(raw)){
                d.writeInt(0x43494d53);d.writeInt(1);d.writeShort(center?2:1);d.writeUTF("minecraft:air");
                if(center)d.writeUTF(BlockStateParser.serialize(state));
                for(int q=0;q<4096;q++){int target=((pos.getY()-minY)<<8)|((pos.getZ()&15)<<4)|(pos.getX()&15);d.writeShort(center&&q==target?1:0);}
            }
            if(center&&complete)columns.add(new NativeSourceLightField.InputColumn(x,z,List.of(raw.toByteArray()),List.of(new NativeSourceLightField.DynamicCell(pos,nbt)),aux,true));
            else columns.add(new NativeSourceLightField.InputColumn(x,z,List.of(raw.toByteArray())));
        }
        return new NativeSourceLightField.Input(minY,16,false,0,0,columns);
    }
    private static BlockGetter blockView(ServerLevel world,BlockPos pos,BlockState state,BlockEntity be,net.neoforged.neoforge.common.world.AuxiliaryLightManager aux){
        return new BlockGetter(){
            @Override public net.neoforged.neoforge.common.world.AuxiliaryLightManager getAuxLightManager(BlockPos at){return at.equals(pos)?aux:world.getAuxLightManager(at);}
            @Override public int getHeight(){return world.getHeight();}
            @Override public int getMinBuildHeight(){return world.getMinBuildHeight();}
            @Override public BlockEntity getBlockEntity(BlockPos at){return at.equals(pos)?be:world.getBlockEntity(at);}
            @Override public BlockState getBlockState(BlockPos at){return at.equals(pos)?state:world.getBlockState(at);}
            @Override public FluidState getFluidState(BlockPos at){return getBlockState(at).getFluidState();}
        };
    }
}
