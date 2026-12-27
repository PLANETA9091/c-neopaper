package dev.cim.live;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Native ValueSettings provider family. The interface and input predicates
 * come from the loaded mod, not from individual block or behaviour IDs.
 * Paper owns authoritative viewer identity, actual world/ray occlusion,
 * and inventory synchronization. The layer rechecks the native adopted
 * shape, exact behaviour, actor rules, board bounds and one-use session.
 */
final class NativeValueWidgets {
    private static final String ROOT="com.simibubi.create.foundation.blockEntity.behaviour.";
    private static final String FAMILY="create:value_settings";
    private static final long TTL_NS=120_000_000_000L;
    private static final Map<UUID,Pending> pending=new HashMap<>();
    private record Board(int maximum,int milestone,boolean icon,int row,int value,Component title,
                         java.util.List<Component> labels) {}
    private record Pending(UUID token,BlockPos pos,BlockEntity block,Object control,BlockState state,
                           Vec3 start,Vec3 end,Direction face,Board board,long until) {}
    private record Match(BlockEntity block,Object control,Object transform,BlockHitResult hit,
                         Class<?> api,Class<?> transformType,Class<?> sided,Direction old) {}
    private NativeValueWidgets(){}

    static String run(String[] head,SessionServerPlayer actor,FacadeServerLevel level,
                      Map<BlockPos,String> adopted) throws Exception {
        String op=head[3];
        UUID actorId=actor.getUUID();
        long now=System.nanoTime();
        pending.values().removeIf(p->p.until<now);
        if("cancel".equals(op)){
            if(head.length!=5)throw new IllegalArgumentException("widget cancel fields");
            Pending p=pending.get(actorId);
            if(p!=null&&p.token.equals(UUID.fromString(head[4])))pending.remove(actorId);
            return "widget-cancelled\n";
        }
        boolean apply="apply".equals(op);
        if(!apply&&!"open".equals(op)&&!"probe".equals(op))throw new IllegalArgumentException("widget operation");
        if(head.length!=(apply?18:15))throw new IllegalArgumentException("widget ray fields");
        BlockPos at=new BlockPos(Integer.parseInt(head[4]),Integer.parseInt(head[5]),Integer.parseInt(head[6]));
        Vec3 start=vec(head,7),end=vec(head,10);
        if(!finite(start)||!finite(end)||start.distanceTo(end)>6.01||start.distanceTo(end)<.001)
            throw new IllegalArgumentException("widget reach");
        GameType mode=GameType.byName(head[13]);
        if(mode!=GameType.CREATIVE&&mode!=GameType.SURVIVAL)return "widget-miss\n";
        if(!"0".equals(head[14])&&!"1".equals(head[14]))throw new IllegalArgumentException("widget sneak");
        if("1".equals(head[14]))return "widget-miss\n";
        Pending original=null;
        if(apply){
            original=pending.remove(actorId); // one-use even on rejected or stale confirmation
            if(original==null||!original.token.equals(UUID.fromString(head[15]))||
                    !original.pos.equals(at)||!original.start.equals(start)||!original.end.equals(end))
                return "widget-stale\n";
        }
        if(!adopted.containsKey(at))return "widget-miss\n";
        BlockEntity be=level.getBlockEntity(at);
        if(be==null)return "widget-miss\n";
        if(original!=null&&(be!=original.block||!be.getBlockState().equals(original.state)))return "widget-stale\n";
        final ClassLoader loader=be.getClass().getClassLoader();
        Class<?> api,smart;
        try{
            api=Class.forName(ROOT+"ValueSettingsBehaviour",false,loader);
            smart=Class.forName("com.simibubi.create.foundation.blockEntity.SmartBlockEntity",false,loader);
        }catch(ClassNotFoundException e){return "widget-unsupported\n";}
        if(!smart.isInstance(be))return "widget-unsupported\n";
        BlockHitResult hit=nearest(level,adopted,start,end);
        if(hit==null||!hit.getBlockPos().equals(at))return "widget-miss\n";
        // Mirror the real initiating actor for native canInteract/mayInteract,
        // not a null/FakePlayer or a fabricated settings setter.
        GameType savedMode=actor.gameMode.getGameModeForPlayer();
        boolean savedSneak=actor.isShiftKeyDown();
        Vec3 savedPos=actor.position();
        float savedYaw=actor.getYRot(),savedPitch=actor.getXRot();
        ((SessionServerPlayer.SessionMode)actor.gameMode).sync(mode);
        actor.setShiftKeyDown(false);
        actor.setPos(start.x,start.y-actor.getEyeHeight(),start.z);
        Vec3 direction=end.subtract(start);
        actor.setYRot((float)Math.toDegrees(Math.atan2(-direction.x,direction.z)));
        actor.setXRot((float)Math.toDegrees(Math.atan2(-direction.y,Math.hypot(direction.x,direction.z))));
        try{
            Class<?> input=Class.forName(ROOT+"ValueSettingsInputHandler",false,loader);
            if(!(boolean)input.getMethod("canInteract",Player.class).invoke(null,actor))return "widget-miss\n";
            var clipboard=net.minecraft.core.registries.BuiltInRegistries.ITEM.get(
                    net.minecraft.resources.ResourceLocation.parse("create:clipboard"));
            if(clipboard!=net.minecraft.world.item.Items.AIR&&actor.getMainHandItem().is(clipboard))return "widget-miss\n";
            Match match=match(be,smart,api,actor,level,hit,loader);
            if(match==null)return "widget-miss\n";
            try{
                if(original!=null&&(match.control!=original.control||hit.getDirection()!=original.face))return "widget-stale\n";
                Board board=board(api,match.control,actor,hit,loader);
                if(original!=null){
                    if(!board.equals(original.board))return "widget-stale\n";
                    int row=Integer.parseInt(head[16]),value=Integer.parseInt(head[17]);
                    if(row<0||row>=board.labels.size()||value<0||value>board.maximum)
                        return "widget-invalid-selection\n";
                    Class<?> selection=Class.forName(ROOT+"ValueSettingsBehaviour$ValueSettings",false,loader);
                    Object setting=selection.getConstructor(int.class,int.class).newInstance(row,value);
                    api.getMethod("setValueSettings",Player.class,selection,boolean.class)
                        .invoke(match.control,actor,setting,false);
                    board=board(api,match.control,actor,hit,loader);
                }
                UUID token=null;
                if("open".equals(op)){
                    token=UUID.randomUUID();
                    pending.put(actorId,new Pending(token,at,be,match.control,be.getBlockState(),start,end,
                            hit.getDirection(),board,now+TTL_NS));
                }
                return receipt(match,board,token,apply,level);
            }finally{restore(match);}
        }finally{
            actor.setPos(savedPos.x,savedPos.y,savedPos.z);
            actor.setYRot(savedYaw);actor.setXRot(savedPitch);
            actor.setShiftKeyDown(savedSneak);
            ((SessionServerPlayer.SessionMode)actor.gameMode).sync(savedMode);
        }
    }

    /** Read-only census from actual adopted native BE behaviours. Returns
     * source-defined anchor and eligible sides, not guessed block geometry. */
    static String census(BlockPos pos,FacadeServerLevel level,Map<BlockPos,String> adopted)throws Exception {
        BlockEntity be=level.getBlockEntity(pos);
        if(be==null||!adopted.containsKey(pos))return "widget-census-empty\n";
        ClassLoader loader=be.getClass().getClassLoader();
        Class<?> api,smart;
        try{
            api=Class.forName(ROOT+"ValueSettingsBehaviour",false,loader);
            smart=Class.forName("com.simibubi.create.foundation.blockEntity.SmartBlockEntity",false,loader);
        }catch(ClassNotFoundException e){return "widget-census-unsupported\n";}
        if(!smart.isInstance(be))return "widget-census-unsupported\n";
        Class<?> base=Class.forName(ROOT+"ValueBoxTransform",false,loader);
        Class<?> sided=Class.forName(ROOT+"ValueBoxTransform$Sided",false,loader);
        StringBuilder out=new StringBuilder("widget-census\t").append(adopted.get(pos)).append('\n');
        for(Object b:(Collection<?>)smart.getMethod("getAllBehaviours").invoke(be)){
            if(!api.isInstance(b))continue;
            Object transform=api.getMethod("getSlotPositioning").invoke(b);
            if(!base.isInstance(transform))continue;
            Direction old=sided.isInstance(transform)?(Direction)sided.getMethod("getSide").invoke(transform):null;
            try{
                for(Direction face:Direction.values()){
                    if(sided.isInstance(transform)){
                        Method active=sided.getDeclaredMethod("isSideActive",BlockState.class,Direction.class);
                        active.setAccessible(true);
                        if(!(boolean)active.invoke(transform,be.getBlockState(),face))continue;
                        sided.getMethod("fromSide",Direction.class).invoke(transform,face);
                    }
                    Vec3 anchor=(Vec3)base.getMethod("getLocalOffset",LevelAccessor.class,BlockPos.class,BlockState.class)
                        .invoke(transform,level,pos,be.getBlockState());
                    out.append("widget-anchor\t").append(b.getClass().getName()).append('\t')
                        .append(api.getMethod("netId").invoke(b)).append('\t').append(face.getName()).append('\t')
                        .append(anchor.x+pos.getX()).append('\t').append(anchor.y+pos.getY()).append('\t').append(anchor.z+pos.getZ())
                        .append('\t').append(api.getMethod("acceptsValueSettings").invoke(b)).append('\n');
                }
            }finally{if(sided.isInstance(transform))sided.getMethod("fromSide",Direction.class).invoke(transform,old);}
        }
        return out.toString();
    }

    private static Match match(BlockEntity be,Class<?> smart,Class<?> api,SessionServerPlayer actor,
                               FacadeServerLevel level,BlockHitResult hit,ClassLoader loader) throws Exception {
        Class<?> base=Class.forName(ROOT+"ValueBoxTransform",false,loader);
        Class<?> sided=Class.forName(ROOT+"ValueBoxTransform$Sided",false,loader);
        for(Object b:(Collection<?>)smart.getMethod("getAllBehaviours").invoke(be)){
            if(!api.isInstance(b))continue;
            if((boolean)api.getMethod("bypassesInput",ItemStack.class).invoke(b,actor.getMainHandItem())||
                !(boolean)api.getMethod("mayInteract",Player.class).invoke(b,actor)||
                !(boolean)api.getMethod("isActive").invoke(b))continue;
            if((boolean)api.getMethod("onlyVisibleWithWrench").invoke(b)&&
                    !actor.getMainHandItem().is(net.neoforged.neoforge.common.Tags.Items.TOOLS_WRENCH))continue;
            Object transform=api.getMethod("getSlotPositioning").invoke(b);
            if(!base.isInstance(transform))continue;
            Direction old=null;
            if(sided.isInstance(transform)){
                Method active=sided.getDeclaredMethod("isSideActive",BlockState.class,Direction.class);
                active.setAccessible(true);
                if(!(boolean)active.invoke(transform,be.getBlockState(),hit.getDirection()))continue;
                old=(Direction)sided.getMethod("getSide").invoke(transform);
                sided.getMethod("fromSide",Direction.class).invoke(transform,hit.getDirection());
            }
            Match m=new Match(be,b,transform,hit,api,base,sided,old);
            boolean keep=false;
            try{
                if(!(boolean)api.getMethod("testHit",Vec3.class).invoke(b,hit.getLocation()))continue;
                // Native input stops at the first qualifying interaction. If
                // this is not a board, do not skip it to open a later one.
                if(!(boolean)api.getMethod("acceptsValueSettings").invoke(b))return null;
                // Native packet routes by netId. Ambiguous IDs must not target
                // a different native behaviour than the ray selected.
                int id=(int)api.getMethod("netId").invoke(b);
                int candidates=0;
                for(Object other:(Collection<?>)smart.getMethod("getAllBehaviours").invoke(be))
                    if(api.isInstance(other)&&(boolean)api.getMethod("acceptsValueSettings").invoke(other)
                        &&(int)api.getMethod("netId").invoke(other)==id)candidates++;
                if(candidates!=1)return null;
                keep=true;return m;
            }finally{if(!keep)restore(m);}
        }
        return null;
    }
    private static void restore(Match m)throws Exception{
        if(m.sided.isInstance(m.transform))m.sided.getMethod("fromSide",Direction.class).invoke(m.transform,m.old);
    }
    private static Board board(Class<?> api,Object control,SessionServerPlayer player,BlockHitResult hit,
                               ClassLoader loader)throws Exception{
        Object b=api.getMethod("createBoard",Player.class,BlockHitResult.class).invoke(control,player,hit);
        Class<?> type=b.getClass();
        Object s=api.getMethod("getValueSettings").invoke(control);
        var labels=new java.util.ArrayList<Component>();
        for(Object label:(Collection<?>)type.getMethod("rows").invoke(b))labels.add((Component)label);
        int maximum=(int)type.getMethod("maxValue").invoke(b),milestone=(int)type.getMethod("milestoneInterval").invoke(b);
        int row=(int)s.getClass().getMethod("row").invoke(s),value=(int)s.getClass().getMethod("value").invoke(s);
        if(maximum<0||milestone<1||labels.isEmpty()||row<0||row>=labels.size()||value<0||value>maximum)
            throw new IllegalStateException("invalid native board");
        boolean icon=Class.forName(ROOT+"ValueSettingsFormatter$ScrollOptionSettingsFormatter",false,loader)
                .isInstance(type.getMethod("formatter").invoke(b));
        return new Board(maximum,milestone,icon,row,value,(Component)type.getMethod("title").invoke(b),
                java.util.List.copyOf(labels));
    }
    private static String receipt(Match m,Board board,UUID token,boolean applied,FacadeServerLevel level)throws Exception{
        BlockPos pos=m.hit.getBlockPos();
        Vec3 local=(Vec3)m.transformType.getMethod("getLocalOffset",LevelAccessor.class,BlockPos.class,BlockState.class)
                .invoke(m.transform,level,pos,m.block.getBlockState());
        StringBuilder out=new StringBuilder("widget-hit\t").append(FAMILY).append('\t')
                .append(m.control.getClass().getName()).append('\t')
                .append(m.hit.getDirection().getName()).append('\t')
                .append(pos.getX()+local.x).append('\t').append(pos.getY()+local.y).append('\t').append(pos.getZ()+local.z).append('\t')
                .append(m.transformType.getMethod("getScale").invoke(m.transform)).append('\t')
                .append(m.transformType.getMethod("getFontScale").invoke(m.transform)).append('\t')
                .append(token==null?"-":token).append('\t').append(applied).append('\n')
                .append("value-board\t").append(board.maximum).append('\t').append(board.milestone).append('\t')
                .append(board.icon).append('\t').append(board.row).append('\t').append(board.value).append('\t')
                .append(encoded(board.title)).append('\t').append(board.labels.size());
        for(Component label:board.labels)out.append('\t').append(encoded(label));
        return out.append('\n').toString();
    }
    private static BlockHitResult nearest(FacadeServerLevel level,Map<BlockPos,String> adopted,Vec3 start,Vec3 end){
        BlockHitResult hit=null;double dist=Double.POSITIVE_INFINITY;
        // Limit shape requests to the segment AABB, including adjacent cells
        // whose native outline may reach past the unit block.
        for(BlockPos pos:adopted.keySet()){
            if(pos.getX()<Math.min(start.x,end.x)-2||pos.getX()>Math.max(start.x,end.x)+1||
               pos.getY()<Math.min(start.y,end.y)-2||pos.getY()>Math.max(start.y,end.y)+1||
               pos.getZ()<Math.min(start.z,end.z)-2||pos.getZ()>Math.max(start.z,end.z)+1)continue;
            BlockHitResult h=level.getBlockState(pos).getShape(level,pos,CollisionContext.empty()).clip(start,end,pos);
            if(h!=null&&h.getLocation().distanceToSqr(start)<dist){hit=h;dist=h.getLocation().distanceToSqr(start);}
        }
        return hit;
    }
    private static boolean finite(Vec3 p){return Double.isFinite(p.x)&&Double.isFinite(p.y)&&Double.isFinite(p.z);}
    private static Vec3 vec(String[] h,int i){return new Vec3(Double.parseDouble(h[i]),Double.parseDouble(h[i+1]),Double.parseDouble(h[i+2]));}
    private static String encoded(Component c){return Base64.getEncoder().encodeToString(c.getString().getBytes(StandardCharsets.UTF_8));}
}
