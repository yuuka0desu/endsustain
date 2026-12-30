package com.endsustain.event;

import com.endsustain.EndSustain;
import com.endsustain.FinaleEnvironmentState;
import com.endsustain.combat.BladeDamagePolicy;
import com.endsustain.combat.TrueKillUtil;
import com.endsustain.compat.CompatHandler;
import com.endsustain.entity.boss.EndsustainBladeEntity;
import com.endsustain.entity.boss.FinaleEndsustainEntity;
import com.endsustain.entity.projectile.EndsustainBladeDamageCarrierEntity;
import com.endsustain.entity.boss.SpellProjectile;
import com.endsustain.item.ModItems;
import com.endsustain.item.weapon.EndsustainBladeItem;
import com.mojang.brigadier.Command;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.EnchantedBookItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.ServerChatEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingDropsEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.server.ServerAboutToStartEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.LogicalSide;
import net.minecraftforge.fml.common.Mod;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * FORGE 总线监听：在服务器完全加载后才初始化 compat，避开所有配置/注册阶段。
 */
@Mod.EventBusSubscriber(modid = EndSustain.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public class ForgeBusEvents {

    private static boolean compatInitialized = false;
    private static final Map<UUID,net.minecraft.resources.ResourceKey<Level>> FINALE_PRESENCE = new HashMap<>();

    public static void cleanupFinalePresence() { FINALE_PRESENCE.clear(); }
    public static void observeFinaleBoss(FinaleEndsustainEntity boss) {
        if (!boss.level().isClientSide && boss.isEnvironmentActive())
            FINALE_PRESENCE.put(boss.getUUID(),boss.level().dimension());
    }
    public static void markFinaleRemoval(FinaleEndsustainEntity boss, Entity.RemovalReason reason) {
        FINALE_PRESENCE.remove(boss.getUUID(),boss.level().dimension());
    }
    private static void tickFinalePresence(MinecraftServer server) {
        FINALE_PRESENCE.entrySet().removeIf(entry -> {
            ServerLevel level=server.getLevel(entry.getValue());
            return level==null || !(level.getEntity(entry.getKey()) instanceof FinaleEndsustainEntity boss)
                    || !boss.isEnvironmentActive();
        });
        FinaleEnvironmentState.setPresenceState(server,!FINALE_PRESENCE.isEmpty());
    }

    @SubscribeEvent
    public static void onServerAboutToStart(ServerAboutToStartEvent event) {
        if (!compatInitialized) {
            compatInitialized = true;
            // 此时所有 mod、配置、资源均已完成加载；
            // 兼容模块加载失败不应影响服务器启动
            try {
                CompatHandler.init(null);
            } catch (Throwable t) {
                EndSustain.LOGGER.error("[终焉维系] 兼容初始化失败（不影响核心流程）", t);
            }
        }
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            TrueKillUtil.tickPendingDeaths(event.getServer());
            EndsustainBladeEntity.tickPresence(event.getServer());
            tickFinalePresence(event.getServer());
            com.endsustain.combat.TimeStopManager.tick(event.getServer());
        }
    }

    @SubscribeEvent
    public static void onOrangeChat(ServerChatEvent event) {
        if (!"橙".equals(event.getRawText())) return;
        ServerPlayer player = event.getPlayer();
        ItemStack ilusi = new ItemStack(ModItems.ILUSI.get());
        if (!player.getInventory().add(ilusi)) {
            player.drop(ilusi, false);
        }
        player.sendSystemMessage(Component.literal("你获得了 ilusi 可爱橙。"));
    }

    @SubscribeEvent
    public static void onPigNamedVoodom(PlayerInteractEvent.EntityInteract event) {
        if (event.getLevel().isClientSide) return;
        if (!(event.getTarget() instanceof Pig pig)) return;
        ItemStack held = event.getItemStack();
        if (!held.is(Items.NAME_TAG) || !held.hasCustomHoverName()) return;
        if (!"VOODOM".equals(held.getHoverName().getString())) return;
        if (pig.getTags().contains("endsustain_voodom_blessed")) return;

        pig.addTag("endsustain_voodom_blessed");
        Player player = event.getEntity();
        ItemStack blessing = new ItemStack(ModItems.HAKI_WITCH_PIG_BLESSING.get());
        if (!player.getInventory().add(blessing)) {
            player.drop(blessing, false);
        }
        player.sendSystemMessage(Component.literal("VOODOM 感受到了你的呼唤。"));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void giveFinaleDropsToPlayer(LivingDropsEvent event) {
        if (!(event.getEntity() instanceof FinaleEndsustainEntity boss)) return;
        if (!boss.claimDeathReward(event.getSource())) {
            boss.reportDeathAttempt();
            event.getDrops().clear();
            event.setCanceled(true);
            return;
        }
        net.minecraft.world.item.Item halo = ForgeRegistries.ITEMS.getValue(
                new net.minecraft.resources.ResourceLocation("goety_revelation", "halo_of_the_end"));
        // 每一次死亡掉落事件都先移除专属地面掉落，再判断背包奖励事务是否已经完成。
        event.getDrops().removeIf(drop -> isFinaleExclusiveDrop(drop.getItem(), halo));
        ServerPlayer recipient = event.getSource().getEntity() instanceof ServerPlayer sourcePlayer
                ? sourcePlayer : boss.getLastAttackingPlayer() instanceof ServerPlayer lastPlayer ? lastPlayer : null;
        if (recipient == null && boss.level() instanceof ServerLevel level) {
            recipient = level.getEntitiesOfClass(ServerPlayer.class, boss.getBoundingBox().inflate(64.0D),
                    player -> player.isAlive() && !player.isSpectator()).stream().findFirst().orElse(null);
        }
        if (recipient == null) return;
        var rewards=new java.util.ArrayList<ItemStack>();
        rewards.add(new ItemStack(ModItems.ENDSUSTAIN_CORE.get()));

        net.minecraft.resources.ResourceLocation enhancedSharpnessId =
                new net.minecraft.resources.ResourceLocation("tonsofenchants", "enhanced_sharpness");
        net.minecraft.world.item.enchantment.Enchantment enhancedSharpness =
                ForgeRegistries.ENCHANTMENTS.getValue(enhancedSharpnessId);
        ItemStack sharpnessBook = new ItemStack(Items.ENCHANTED_BOOK);
        if (enhancedSharpness != null) {
            EnchantedBookItem.addEnchantment(sharpnessBook,
                    new net.minecraft.world.item.enchantment.EnchantmentInstance(enhancedSharpness, 32767));
        } else {
            EndSustain.LOGGER.error("未找到 {}，锋利奖励回退为原版 Sharpness 32767", enhancedSharpnessId);
            EnchantedBookItem.addEnchantment(sharpnessBook,
                    new net.minecraft.world.item.enchantment.EnchantmentInstance(Enchantments.SHARPNESS, 32767));
        }
        rewards.add(sharpnessBook);

        ItemStack powerBook = new ItemStack(Items.ENCHANTED_BOOK);
        EnchantedBookItem.addEnchantment(powerBook,
                new net.minecraft.world.item.enchantment.EnchantmentInstance(Enchantments.POWER_ARROWS, 32767));
        rewards.add(powerBook);
        if (halo != null) rewards.add(new ItemStack(halo));
        if (boss.deliverRewards(event.getSource(),recipient,rewards))
            recipient.sendSystemMessage(Component.literal("末影蘸酱的专属掉落已直接放入你的背包。"));
    }

    private static boolean isFinaleExclusiveDrop(ItemStack stack, net.minecraft.world.item.Item halo) {
        if (stack.is(ModItems.ENDSUSTAIN_CORE.get()) || halo != null && stack.is(halo)) return true;
        if (!stack.is(Items.ENCHANTED_BOOK)) return false;
        java.util.Map<net.minecraft.world.item.enchantment.Enchantment, Integer> enchantments =
                EnchantmentHelper.getEnchantments(stack);
        net.minecraft.world.item.enchantment.Enchantment enhancedSharpness =
                ForgeRegistries.ENCHANTMENTS.getValue(new net.minecraft.resources.ResourceLocation(
                        "tonsofenchants", "enhanced_sharpness"));
        return enchantments.containsKey(enhancedSharpness)
                || enchantments.containsKey(Enchantments.SHARPNESS)
                || enchantments.getOrDefault(Enchantments.POWER_ARROWS, 0) >= 255;
    }

    /** 事件先于原版 dead 写入；只对当前命中的实例撤销取消，不把收到事件视为结算完成。 */
    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onTerminalDeathFinalization(LivingDeathEvent event) {
        if (event.getEntity() instanceof FinaleEndsustainEntity boss) {
            event.setCanceled(!boss.permitsDeathEvent(event.getSource()));
            return;
        }
        if (com.endsustain.combat.EndsustainTerminal.isMarked(event.getEntity())) {
            event.setCanceled(false);
        }
    }

    @SubscribeEvent
    public static void onQunUDeath(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof com.endsustain.entity.boss.QunUEntity qun)) return;
        if (!(qun.level() instanceof ServerLevel level) || qun.getOwnerBoss() == null) return;
        Entity owner = level.getEntity(qun.getOwnerBoss());
        if (owner instanceof FinaleEndsustainEntity boss) {
            if (event.getSource().getEntity() instanceof ServerPlayer player) {
                boss.addSleepDamageBonus(player.getUUID());
            }
            boss.onQunUKilled(qun.getUUID());
        }
    }

    /** 终末之路：击杀对应技能 Boss 且上一级已解锁时，直接解锁该等级与对应故事幕。 */
    @SubscribeEvent
    public static void onSkillBossKilled(LivingDeathEvent event) {
        if (!(event.getEntity().level() instanceof ServerLevel)) return;
        if (event.getEntity() instanceof FinaleEndsustainEntity boss && !boss.claimProgress(event.getSource())) return;
        ResourceLocation typeId = ForgeRegistries.ENTITY_TYPES.getKey(event.getEntity().getType());
        if (typeId == null) return;
        ServerPlayer killer = event.getSource().getEntity() instanceof ServerPlayer sourcePlayer
                ? sourcePlayer
                : event.getEntity().getLastHurtByMob() instanceof ServerPlayer lastPlayer ? lastPlayer : null;
        if (killer == null) return;
        com.endsustain.progress.FinalePathProgress.onBossKilled(killer, typeId);
        // 故事线同步：与终末技能一致，击杀实体开启对应幕
        com.endsustain.progress.FinalePathProgress.witnessStoryForBossKill(killer, typeId);
    }

    /** 故事线第三幕：检测到达过下界。 */
    @SubscribeEvent
    public static void onPlayerStoryDimension(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || event.side != LogicalSide.SERVER) return;
        if (!(event.player instanceof ServerPlayer player)) return;
        if (player.level().dimension() != Level.NETHER) return;
        String dimKey = player.level().dimension().location().toString();
        String last = player.getPersistentData().getString("EndsustainLastStoryDimension");
        if (dimKey.equals(last)) return;
        player.getPersistentData().putString("EndsustainLastStoryDimension", dimKey);
        com.endsustain.progress.FinalePathProgress.witnessStory(player,
                com.endsustain.progress.FinalePathProgress.STORY_NETHER_NODE);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public static void onFinaleIncomingAttack(LivingAttackEvent event) {
        if (event.getEntity() instanceof com.endsustain.entity.companion.SmallZhanjiangCompanionEntity) {
            event.setCanceled(true);
            return;
        }
        if (event.getEntity() instanceof FinaleEndsustainEntity boss
                && event.getSource().getEntity() instanceof ServerPlayer attacker) {
            boss.wakeFromPlayerAttack(attacker);
        }
        if (event.getEntity() instanceof Player player && isFinaleDamage(event.getSource())) {
            player.invulnerableTime = 0;
            player.setInvulnerable(false);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public static void onFinaleDamageHurt(LivingHurtEvent event) {
        if (event.getEntity() instanceof com.endsustain.entity.companion.SmallZhanjiangCompanionEntity) {
            event.setCanceled(true);
            return;
        }
        if (event.getEntity() instanceof FinaleEndsustainEntity boss
                && event.getSource().getEntity() instanceof ServerPlayer player) {
            int stacks = boss.getSleepDamageBonusStacks(player.getUUID());
            if (stacks > 0 && boss.canReceiveDamageNow()) {
                event.setAmount(event.getAmount() * (float) Math.pow(1.10D, stacks));
                boss.clearSleepDamageBonusStacks(player.getUUID());
            }
        }
        if (event.getEntity() instanceof Player player && isFinaleDamage(event.getSource())) {
            player.invulnerableTime = 0;
            player.setInvulnerable(false);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public static void interceptFinaleCombatDeathEvent(LivingDeathEvent event) {
        if (event.getEntity() instanceof FinaleEndsustainEntity boss && !boss.permitsDeathEvent(event.getSource())) {
            boss.reportDeathAttempt();
            event.setCanceled(true);
        }
    }

    /**
     * 终焉之刃只改变伤害参数，不取消攻击，也不启动目标级死亡事务。
     * receiveCanceled 仅用于记录第三方取消，不撤销第三方决定。
     */
    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onEndsustainBladeDamage(LivingHurtEvent event) {
        BladeDamagePolicy.SourceKind kind = BladeDamagePolicy.sourceKind(event.getSource());
        if (kind == BladeDamagePolicy.SourceKind.NONE) return;
        if (event.isCanceled()) {
            com.endsustain.combat.KillChainMonitor.log("BLADE_CHAIN_HURT_EVENT_CANCELLED kind=" + kind);
            return;
        }
        float before = event.getAmount();
        float after = BladeDamagePolicy.amountFor(event.getSource(), before);
        event.setAmount(after);
        com.endsustain.combat.KillChainMonitor.log("BLADE_CHAIN_HURT_AMOUNT_SET kind=" + kind
                + " before=" + before + " after=" + after);
    }

    /** 只审计标准死亡事件，不读取或操作死亡实体。 */
    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void auditEndsustainBladeDeath(LivingDeathEvent event) {
        BladeDamagePolicy.SourceKind kind = BladeDamagePolicy.sourceKind(event.getSource());
        if (kind == BladeDamagePolicy.SourceKind.NONE) return;
        com.endsustain.combat.KillChainMonitor.log("BLADE_CHAIN_DEATH_EVENT kind=" + kind
                + " canceled=" + event.isCanceled());
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onFinaleDamageApplied(LivingDamageEvent event) {
        if (event.getEntity() instanceof com.endsustain.entity.companion.SmallZhanjiangCompanionEntity) {
            event.setCanceled(true);
            return;
        }
        if (event.getEntity() instanceof Player player && isFinaleDamage(event.getSource())) {
            player.invulnerableTime = 0;
            player.setInvulnerable(false);
        }
    }


    private static boolean isFinaleDamage(DamageSource source) {
        Entity attacker = source.getEntity();
        Entity direct = source.getDirectEntity();
        // Only legacy player weapons retain their original damage handling.
        return !(attacker instanceof FinaleEndsustainEntity) && !(direct instanceof FinaleEndsustainEntity)
                && (direct instanceof SpellProjectile || direct instanceof EndsustainBladeEntity
                || direct instanceof EndsustainBladeDamageCarrierEntity);
    }

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        for (var skill : com.endsustain.entity.boss.FinaleSkill.ALL) {
            event.getDispatcher().register(Commands.literal("endsustain_test_"+skill.id)
                    .requires(source -> source.hasPermission(2)).executes(ctx -> testSkill(ctx.getSource(),skill)));
        }
        event.getDispatcher().register(Commands.literal("endsustain_test_ultimate")
                .requires(source -> source.hasPermission(2)).executes(ctx -> testSkill(ctx.getSource(), com.endsustain.entity.boss.FinaleSkill.ULTIMATE)));
        event.getDispatcher().register(Commands.literal("endsustain_test_charm")
                .requires(source -> source.hasPermission(2)).executes(ctx -> testSkill(ctx.getSource(), com.endsustain.entity.boss.FinaleSkill.RING)));
        // 测试指令：一键解锁全部故事幕与技能阶位
        event.getDispatcher().register(Commands.literal("endsustain_unlock_all")
                .requires(source -> source.hasPermission(2))
                .executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    com.endsustain.progress.FinalePathProgress.unlockAll(player);
                    ctx.getSource().sendSuccess(() ->
                            Component.literal("已解锁全部终末之路故事幕与技能阶位"), true);
                    return Command.SINGLE_SUCCESS;
                }));
        // 测试指令：使玩家的终焉之刃直接获得终焉强杀能力（等效 50 小时游戏时长）
        event.getDispatcher().register(Commands.literal("endsustain_grant_blade")
                .requires(source -> source.hasPermission(2))
                .executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    player.getPersistentData().putBoolean(
                            com.endsustain.item.weapon.EndsustainBladeItem.OVERFLOW_GRANT_KEY, true);
                    ctx.getSource().sendSuccess(() ->
                            Component.literal("终焉之刃强杀能力已授予（溢出伤害激活）"), true);
                    return Command.SINGLE_SUCCESS;
                }));
    }

    private static int testSkill(net.minecraft.commands.CommandSourceStack source,com.endsustain.entity.boss.FinaleSkill skill) {
        Vec3 origin=source.getPosition();
        var boss=source.getLevel().getEntitiesOfClass(FinaleEndsustainEntity.class,
                net.minecraft.world.phys.AABB.ofSize(origin,256,256,256),FinaleEndsustainEntity::isAlive)
                .stream().min(java.util.Comparator.comparingDouble(e -> e.distanceToSqr(origin))).orElse(null);
        if (boss!=null && skill==com.endsustain.entity.boss.FinaleSkill.BARRAGE && !boss.phaseAllows(skill)) {
            source.sendFailure(Component.literal("回生连弩仅在第三阶段可用"));
            return 0;
        }
        Player target=boss==null ? null : boss.findNearestPlayerInFollowRange();
        if (target==null || !boss.forceSkill(target,skill)) {
            source.sendFailure(Component.literal("未找到可战斗的末影蘸酱、有效生存/冒险玩家或安全路径"));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("末影蘸酱 · "+skill.title), true);
        return Command.SINGLE_SUCCESS;
    }
}
