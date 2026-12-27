package dev.cim.live;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import java.lang.reflect.Method;
import java.util.Collection;
import java.util.Base64;
import java.nio.charset.StandardCharsets;
import net.minecraft.network.chat.Component;
import java.util.Map;

/**
 * Narrow bridge to the actual Create 6 motor ValueSettingsBehaviour, not a
 * synthetic Speed NBT assignment. Paper owns viewer reach/permission. Only
 * an already adopted motor may be queried/changed, with a matching native
 * outline ray and native ValueBox hit predicate. Client-only board rendering
 * and feedback audio are separate lanes.
 */
final class NativeMotorControl {
    private static final String MOTOR="com.simibubi.create.content.kinetics.motor.CreativeMotorBlockEntity";
    private static final String BEHAVIOUR="com.simibubi.create.content.kinetics.motor.KineticScrollValueBehaviour";
    private static final String TRANSFORM="com.simibubi.create.foundation.blockEntity.behaviour.ValueBoxTransform$Sided";
    private static final String SETTINGS="com.simibubi.create.foundation.blockEntity.behaviour.ValueSettingsBehaviour$ValueSettings";
    private NativeMotorControl(){}

    static String run(String[] head, FacadeServerLevel level, Map<BlockPos,String> adopted) throws Exception {
        if(head.length!=5 && head.length!=11 && head.length!=13)throw new IllegalArgumentException("motor-control syntax");
        BlockPos at=new BlockPos(Integer.parseInt(head[1]),Integer.parseInt(head[2]),Integer.parseInt(head[3]));
        if(!"create:creative_motor".equals(adopted.get(at)))throw new IllegalArgumentException("no adopted Create motor");
        BlockEntity be=level.getBlockEntity(at);
        if(be==null||!be.getClass().getName().equals(MOTOR))throw new IllegalStateException("actual native motor absent");
        ClassLoader loader=be.getClass().getClassLoader();
        Class<?> behaviourClass=Class.forName(BEHAVIOUR,false,loader);
        Object behaviour=null;
        for(Object b:(Collection<?>)be.getClass().getMethod("getAllBehaviours").invoke(be)){
            if(b.getClass()==behaviourClass){
                if(behaviour!=null)throw new IllegalStateException("ambiguous native motor control");
                behaviour=b;
            }
        }
        if(behaviour==null)throw new IllegalStateException("native speed behaviour absent");
        Method get=behaviourClass.getMethod("getValue");
        int value=(int)get.invoke(behaviour);
        String op=head[4];
        if(op.equals("get")&&head.length==5)return "motor-value\t"+value+"\n";
        if(!op.equals("ray")&&!op.equals("set")&&!op.equals("describe"))throw new IllegalArgumentException("motor-control operation");
        if(head.length!=(op.equals("set")?13:11))throw new IllegalArgumentException("motor-control ray fields");
        Vec3 start=vec(head,5),end=vec(head,8);
        if(!finite(start)||!finite(end)||start.distanceTo(end)>6.01||start.distanceTo(end)<0.001)
            throw new IllegalArgumentException("native motor reach");
        // Test actual shapes of adopted blocks, preserving the nearest hit.
        BlockHitResult hit=null;
        double distance=Double.POSITIVE_INFINITY;
        for(BlockPos pos:adopted.keySet()){
            BlockState s=level.getBlockState(pos);
            BlockHitResult candidate=s.getShape(level,pos,CollisionContext.empty()).clip(start,end,pos);
            if(candidate!=null&&candidate.getLocation().distanceToSqr(start)<distance){
                hit=candidate;distance=candidate.getLocation().distanceToSqr(start);
            }
        }
        if(hit==null||!hit.getBlockPos().equals(at))return "motor-miss\n";
        if(!(boolean)behaviourClass.getMethod("isActive").invoke(behaviour))return "motor-miss\n";
        Class<?> sided=Class.forName(TRANSFORM,false,loader);
        Object transform=behaviourClass.getMethod("getSlotPositioning").invoke(behaviour);
        if(!sided.isInstance(transform))throw new IllegalStateException("native sided motor value box absent");
        Method fromSide=sided.getMethod("fromSide",Direction.class);
        Direction old=(Direction)sided.getMethod("getSide").invoke(transform);
        try{
            Direction face=hit.getDirection();
            fromSide.invoke(transform,face);
            if(!(boolean)behaviourClass.getMethod("testHit",Vec3.class).invoke(behaviour,hit.getLocation()))
                return "motor-miss\n";
            Vec3 offset=(Vec3)sided.getMethod("getLocalOffset",LevelAccessor.class,BlockPos.class,BlockState.class)
                    .invoke(transform,level,at,be.getBlockState());
            float scale=(float)sided.getMethod("getScale").invoke(transform);
            float font=(float)sided.getMethod("getFontScale").invoke(transform);
            if(op.equals("describe")){
                // This exact motor implementation's createBoard does not read
                // Player; it constructs the real native board and formatter.
                // Other provider families must supply their real player context.
                Object board=behaviourClass.getMethod("createBoard",Player.class,BlockHitResult.class)
                        .invoke(behaviour,null,hit);
                Class<?> type=board.getClass();
                Object initial=behaviourClass.getMethod("getValueSettings").invoke(behaviour);
                int row=(int)initial.getClass().getMethod("row").invoke(initial);
                int amount=(int)initial.getClass().getMethod("value").invoke(initial);
                Component title=(Component)type.getMethod("title").invoke(board);
                int maximum=(int)type.getMethod("maxValue").invoke(board);
                int milestone=(int)type.getMethod("milestoneInterval").invoke(board);
                Object formatter=type.getMethod("formatter").invoke(board);
                boolean icon=Class.forName(
                        "com.simibubi.create.foundation.blockEntity.behaviour.ValueSettingsFormatter$ScrollOptionSettingsFormatter",false,loader)
                        .isInstance(formatter);
                Collection<?> rows=(Collection<?>)type.getMethod("rows").invoke(board);
                StringBuilder out=new StringBuilder("value-board\t")
                        .append(maximum).append('\t').append(milestone).append('\t').append(icon)
                        .append('\t').append(row).append('\t').append(amount)
                        .append('\t').append(encoded(title)).append('\t').append(rows.size());
                for(Object label:rows)out.append('\t').append(encoded((Component)label));
                return out.append('\n').toString();
            }
            if(op.equals("set")){
                int row=Integer.parseInt(head[11]),amount=Integer.parseInt(head[12]);
                if(row<0||row>1||amount<1||amount>256)throw new IllegalArgumentException("native motor board selection");
                Class<?> settings=Class.forName(SETTINGS,false,loader);
                Object selection=settings.getConstructor(int.class,int.class).newInstance(row,amount);
                // This exact KineticScrollValueBehaviour implementation never
                // reads its Player parameter; it invokes feedback and setValue,
                // which invokes the actual native kinetic callback.
                behaviourClass.getMethod("setValueSettings",Player.class,settings,boolean.class)
                        .invoke(behaviour,null,selection,false);
                value=(int)get.invoke(behaviour);
                if(value!=(row==0?-amount:amount))throw new IllegalStateException("native setter did not accept value");
            }
            return "motor-hit\t"+face.getName()+"\t"+(at.getX()+offset.x)+"\t"+(at.getY()+offset.y)+"\t"+(at.getZ()+offset.z)+"\t"+scale+"\t"+font+"\t"+value+"\n";
        }finally{fromSide.invoke(transform,old);}
    }
    private static String encoded(Component c){
        return Base64.getEncoder().encodeToString(c.getString().getBytes(StandardCharsets.UTF_8));
    }
    private static boolean finite(Vec3 p){return Double.isFinite(p.x)&&Double.isFinite(p.y)&&Double.isFinite(p.z);}
    private static Vec3 vec(String[] head,int i){
        return new Vec3(Double.parseDouble(head[i]),Double.parseDouble(head[i+1]),Double.parseDouble(head[i+2]));
    }
}
