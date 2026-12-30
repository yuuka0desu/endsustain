package com.endsustain.entity.boss;

import com.endsustain.EndSustain;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import java.util.Comparator;
import java.util.Locale;
import java.util.function.Function;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Operator-only controls. Phase overrides are local to this entity, never written to ritual progress. */
@Mod.EventBusSubscriber(modid=EndSustain.MOD_ID)
public final class FinaleDebug {
    private FinaleDebug() {}
    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var root=Commands.literal("endsustain_boss").requires(s -> s.hasPermission(2));
        var cast=Commands.literal("cast");
        for (var skill:FinaleSkill.ALL) {
            cast.then(Commands.literal(skill.name().toLowerCase(Locale.ROOT)).executes(c -> cast(c.getSource(),skill,0)));
        }
        cast.then(Commands.literal("throw").executes(c -> cast(c.getSource(),FinaleSkill.ULTIMATE,FinaleSkill.THROW)));
        cast.then(Commands.literal("cleave").executes(c -> cast(c.getSource(),FinaleSkill.ULTIMATE,FinaleSkill.CLEAVE)));
        root.then(cast);
        root.then(Commands.literal("phase").then(Commands.argument("number",IntegerArgumentType.integer(1,3))
                .executes(c -> run(c.getSource(),boss -> boss.debugPhase(IntegerArgumentType.getInteger(c,"number")-1))))
                .then(Commands.literal("auto").executes(c -> run(c.getSource(),boss -> boss.debugPhase(-1)))));
        root.then(Commands.literal("status").executes(c -> run(c.getSource(),boss -> "阶段="+(boss.combatPhase()+1)
                +" 状态="+boss.getSocialPhase()+" 动作="+boss.getAttackState()+" tick="+boss.getAttackTick()
                +" 帧="+boss.getPoseTick()+" 速度="+boss.cast().tempo().percent()+"%"
                +" 技能="+boss.combat().current()+boss.combat().bladeStatus()
                +" 禁跳="+(c.getSource().getEntity() instanceof ServerPlayer p && FinaleJumpLock.active(p))
                +" 生命="+(c.getSource().getEntity() instanceof ServerPlayer p ? p.getHealth() : -1))));
        root.then(Commands.literal("sleep").executes(c -> run(c.getSource(),boss -> {
            boss.enterSleepingInternal(); return "已进入睡眠";
        })));
        root.then(Commands.literal("cancel").executes(c -> run(c.getSource(),FinaleEndsustainEntity::debugCancel)));
        // A debug command must not be a second way to kill a protected encounter.
        event.getDispatcher().register(root);
    }
    private static int cast(CommandSourceStack src,FinaleSkill skill,int branch) {
        return run(src,boss -> {
            var target=src.getEntity() instanceof ServerPlayer p && boss.validTarget(p) ? p : boss.findNearestPlayerInFollowRange();
            if (target==null || !boss.forceSkill(target,skill,branch)) return null;
            return "释放："+(branch==FinaleSkill.THROW ? "抬手投刀" : branch==FinaleSkill.CLEAVE ? "穿身下劈" : skill.title);
        });
    }
    private static int run(CommandSourceStack src, Function<FinaleEndsustainEntity,String> action) {
        var origin=src.getPosition();
        var boss=src.getLevel().getEntitiesOfClass(FinaleEndsustainEntity.class,AABB.ofSize(origin,256,256,256),
                b -> b.isAlive() && !b.isCombatDeathTailStarted() && !DimensionPhaseManager.isTransitioning(b))
                .stream().min(Comparator.comparingDouble(b -> b.distanceToSqr(origin))).orElse(null);
        String message=boss==null ? null : action.apply(boss);
        if (message==null) {
            src.sendFailure(Component.literal("请检查 Boss、目标、视线及阶段。拔刀二连和万猪穿心需要蘸酱刀联动且仅限第一、二阶段，回生连弩仅第三阶段"));
            return 0;
        }
        src.sendSuccess(() -> Component.literal("末影蘸酱 · "+message),false);
        return 1;
    }
}
