package com.endsustain.entity.boss;

import com.endsustain.EndSustain;
import com.endsustain.compat.goety.ClosingRitualReceipts;
import java.io.IOException;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityTravelToDimensionEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import static com.endsustain.entity.boss.FinaleLedger.*;

/** The server thread owns the projection. Only an acknowledged transition changes combat state. */
@Mod.EventBusSubscriber(modid=EndSustain.MOD_ID)
public final class FinaleHealth {
    static final int CHECK_BLADE=8, AFTER_HURT=9, UNAUTHORIZED=10, DEATH_REQUEST=11, CHECK_HEAVY=12;
    private static final Map<MinecraftServer,Session> SESSIONS=new IdentityHashMap<>();
    private static final class Session {
        FinaleLedger pipe;
        long retryAt;
        final Map<FinaleEndsustainEntity,FinaleHealth> tracked=new IdentityHashMap<>();
        void close() {
            if (pipe!=null) pipe.close();
            pipe=null;
        }
        boolean connect(MinecraftServer server) throws IOException {
            if (pipe!=null) return true;
            if (retryAt!=0 && System.nanoTime()-retryAt<0) return false;
            pipe=new FinaleLedger(server.getWorldPath(LevelResource.ROOT));
            EndSustain.LOGGER.info("蘸酱生命快照进程已启动，PID={}",pipe.pid());
            return true;
        }
        void failed(Exception failure) {
            close(); retryAt=System.nanoTime()+5_000_000_000L;
            EndSustain.LOGGER.error("蘸酱生命快照不可用，保留上次确认的生命值，暂停结算并于 5 秒后重试",failure);
        }
    }
    @SubscribeEvent public static void stopped(ServerStoppedEvent event) {
        var session=SESSIONS.remove(event.getServer());
        if (session!=null) session.close();
    }
    // Portal travel adds a copy before releasing the source. Only a matching
    // same-tick transfer can replace a still-bound instance. teleportTo releases first.
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void travel(EntityTravelToDimensionEvent event) {
        if (!(event.getEntity() instanceof FinaleEndsustainEntity boss) || !(boss.level() instanceof ServerLevel level)
                || !level.getServer().isSameThread()) return;
        Session s=SESSIONS.get(level.getServer());
        FinaleHealth h=s==null ? null : s.tracked.get(boss);
        if (h!=null) h.destination=event.getDimension();
    }
    @SubscribeEvent public static void audit(TickEvent.ServerTickEvent event) {
        if (event.phase!=TickEvent.Phase.END) return;
        Session s=SESSIONS.get(event.getServer());
        if (s==null || s.tracked.isEmpty()) return;
        for (FinaleHealth entry:java.util.List.copyOf(s.tracked.values())) {
            var boss=entry.boss;
            entry.destination=null;
            if (s.tracked.get(boss)!=entry) continue;
            if (entry.departing || entry.current.mode()==DEAD || entry.current.mode()==DISMISSED) {
                if (boss.isRemoved()) entry.release();
                continue;
            }
            boolean ticking=entry.level.isPositionEntityTicking(boss.blockPosition());
            if (boss.isRemoved() || !entry.tracked() || ticking && (entry.level.getEntity(entry.id)!=boss
                    || entry.level.getEntity(boss.getId())!=boss)) entry.detached=true;
            // Spawn chunks may still report ENTITY_TICKING after an empty dimension
            // stops ticking mobs. Missing heartbeats alone are never proof of removal.
            entry.missed=FinaleHeartbeat.next(entry.missed,ticking,!entry.level.players().isEmpty(),
                    boss.isPassenger(),entry.heartbeat==event.getServer().getTickCount());
            if (entry.missed==FinaleHeartbeat.LIMIT && !entry.stalled) {
                entry.stalled=true;
                EndSustain.LOGGER.warn("蘸酱心跳暂停，等待实体恢复，不作异常退场：{}",entry.encounter);
            }
            if (entry.missed==0) entry.stalled=false;
            boss.auditEncounter(entry);
        }
    }
    static boolean hasEncounter(ServerLevel level) {
        Session s=SESSIONS.get(level.getServer());
        return s!=null && s.tracked.values().stream().anyMatch(entry -> entry.level==level && !entry.departing
                && (entry.current.mode()==ACTIVE || entry.current.mode()==CURTAIN));
    }
    void release() {
        var s=SESSIONS.get(level.getServer());
        if (s!=null && s.tracked.remove(boss,this)) exchange(RELEASE,0,current.hp());
    }
    boolean tracked() {
        var s=SESSIONS.get(level.getServer());
        return s!=null && s.tracked.get(boss)==this && id.equals(boss.getUUID()) && encounter.equals(boss.encounterId());
    }
    final UUID id,encounter;
    final Binding binding;
    boolean departing,detached;
    private net.minecraft.resources.ResourceKey<Level> destination;
    private final FinaleEndsustainEntity boss;
    private final ServerLevel level;
    private final AttributeInstance originalMax=new AttributeInstance(Attributes.MAX_HEALTH,a -> {});
    private FinaleLedger bound;
    private volatile State current;
    private int pendingReview,heartbeat,missed,progress;
    private boolean paused,conflict,stalled;
    private long revision;
    private UUID uncertain=NONE;
    private Operation death;
    int pendingReview() { return pendingReview; }
    int progress() { return progress; }
    long revision() { return revision; }
    boolean paused() { return paused || conflict; }
    void heartbeat() { heartbeat=level.getServer().getTickCount(); }
    static boolean exceedsSingleHitLimit(float max,float amount) {
        return !(amount>0) || !Float.isFinite(amount) || amount>max*.9f;
    }
    private boolean unavailable(int op,float amount) {
        paused=true;
        // A transport error is not evidence of cheating. Preserve explicit incidents
        // (including over-limit preflight), not an otherwise legal unanswered hit.
        if (op==DEATH_REQUEST) pendingReview|=128;
        if (op==UNAUTHORIZED || op==CHECK && level.getGameTime()>=current.until() && !DimensionPhaseManager.isTransitioning(boss)
                && exceedsSingleHitLimit(current.max(),amount)) pendingReview|=64;
        return false;
    }
    FinaleHealth(FinaleEndsustainEntity boss,ServerLevel level,long until,boolean ending,long savedRevision) {
        this.boss=boss; this.level=level; revision=savedRevision;
        id=boss.getUUID(); encounter=boss.encounterId();
        originalMax.replaceFrom(boss.getAttribute(Attributes.MAX_HEALTH));
        FinaleHealthGuard.protect(boss.getAttribute(Attributes.MAX_HEALTH));
        float max=boss.getMaxHealth(), hp=boss.getHealth();
        // RangedAttribute.getValue() 会把最大生命夹到属性上限（原版 1024，AttributeFix 为 100 万），
        // 因此取未夹取的 baseValue 作为下限，保证 1.2 亿最大生命不被属性上限吞掉。
        double base=boss.getAttribute(Attributes.MAX_HEALTH).getBaseValue();
        if (Double.isFinite(base) && base>max) max=(float)base;
        if (!Float.isFinite(max) || max<1) {
            originalMax.removeModifiers(); originalMax.setBaseValue(120000000); max=(float)originalMax.getBaseValue();
        }
        if (!(hp>0) || !Float.isFinite(hp)) hp=max;
        current=new State(ending ? 1 : Math.min(hp,max),max,Math.max(0,Math.min(until,level.getGameTime()+30)),ending ? CURTAIN : ACTIVE);
        Session s=SESSIONS.computeIfAbsent(level.getServer(),key -> new Session());
        UUID previous=NONE;
        for (var old:s.tracked.values()) if (old.id.equals(id) && old.encounter.equals(encounter)) {
            if (old.destination==level.dimension() || old.departing) previous=old.binding.instance();
            else conflict=true;
        }
        binding=new Binding(encounter,id,UUID.randomUUID(),previous);
        if (conflict) EndSustain.LOGGER.error("重复蘸酱实例，暂停核对：{}",encounter);
        s.tracked.put(boss,this); heartbeat();
    }
    State state() { return current; }
    boolean deathApproved() { return current.mode()==DEAD; }
    void restoreMax() {
        FinaleHealthGuard.runInternal(() -> {
            var attr=boss.getAttribute(Attributes.MAX_HEALTH);
            // 比较 baseValue：getValue() 会被 RangedAttribute 的属性上限夹取（1.2 亿永远达不到）。
            if (originalMax.getBaseValue()!=current.max()) {
                originalMax.removeModifiers(); originalMax.setBaseValue(current.max());
            }
            if (attr.getBaseValue()!=originalMax.getBaseValue()) attr.replaceFrom(originalMax);
        });
    }
    private View view(float shown) {
        int flags=pendingReview;
        if (level.dimension()==Level.END) flags|=1;
        if (level.dimension()==Level.NETHER) flags|=2;
        if (level.dimension()==Level.OVERWORLD) flags|=512;
        boolean ritual=boss.getPersistentData().getBoolean("EndsustainRitualFight") || bound==null && ClosingRitualReceipts.ritualProjection(boss);
        if (ritual) flags|=256;
        if (DimensionPhaseManager.isTransitioning(boss)) flags|=4;
        if (boss.isNoAi()) flags|=8;
        if (boss.unconfirmedDeath()) flags|=16;
        if (current.mode()==CURTAIN && FinaleDeaths.of(level).holds(boss)) flags|=32;
        if (boss.getPersistentData().getBoolean("EndsustainDropsGranted")) flags|=1024;
        if (revision>0) flags|=2048;
        return new View(boss.getX(),boss.getY(),boss.getZ(),level.dimension().location().hashCode(),
                ritual ? boss.officialStage() : boss.combatPhase(),boss.getSocialPhase(),boss.getAttackState(),boss.getAttackTick(),flags,
                shown,(float)boss.getAttribute(Attributes.MAX_HEALTH).getValue());
    }
    private boolean accept(Reply result) {
        if (result.code()==REVIEW || result.code()==MISSING || result.revision()<revision) {
            conflict=true;
            EndSustain.LOGGER.error("蘸酱账本身份、阶段或修订冲突，暂停核对：{} saved={} ledger={}",encounter,revision,result.revision());
            return false;
        }
        current=result.state(); revision=result.revision(); progress=result.progress(); paused=false;
        if (result.stage()>=0) boss.applyOfficialStage(result.stage());
        return true;
    }
    boolean exchange(int op,float amount,float shown) {
        var server=level.getServer();
        if (!server.isSameThread() || conflict) return false;
        long now=level.getGameTime();
        var session=SESSIONS.get(server);
        if (session==null || op==RELEASE && (bound==null || session.pipe!=bound)) return false;
        if (op!=RELEASE && (!tracked() || detached || boss.isRemoved())) op=DEATH_REQUEST;
        if (stalled && op!=OBSERVE && op!=DEATH_REQUEST && op!=UNAUTHORIZED && op!=RELEASE) return false;
        try {
            if (!session.connect(server)) return unavailable(op,amount);
            if (bound!=session.pipe) {
                var opened=session.pipe.request(binding,now,OPEN,0,current,view(shown),Operation.EMPTY);
                if (!accept(opened)) return false;
                bound=session.pipe;
                if (!NONE.equals(uncertain)) {
                    EndSustain.LOGGER.info("蘸酱重连核对 encounter={} op={} committed={}",encounter,uncertain,uncertain.equals(opened.last()));
                    uncertain=NONE;
                }
                if (current.mode()>CURTAIN) {boss.restoreTerminal();return false;}
                boss.restoreProjection();
                shown=current.hp();
                // Never continue a partial hurt transaction on a different pipe.
                if (op==AFTER_HURT || op==HIT || op==BLADE || op==FINISH) return false;
                if (op==OBSERVE) return true;
            }
            Operation action=switch(op) {
                case OBSERVE,PULSE,RELEASE -> Operation.EMPTY;
                case FINISH -> FinaleClaims.death(binding,boss.deathRecipient());
                default -> Operation.mutation();
            };
            uncertain=action.token();
            var response=bound.request(binding,now,op,amount,current,view(shown),action);
            uncertain=NONE;
            if (op==RELEASE) bound=null;
            else if (!accept(response)) return false;
            if (op==FINISH && response.accepted()) death=action;
            return response.accepted();
        } catch (IOException | RuntimeException failure) {
            session.failed(failure);return unavailable(op,amount);
        }
    }
    void acknowledgeDeath() {
        if (death!=null) FinaleClaims.acknowledge(level.getServer(),binding,death);
        death=null;
    }
    static Reply settlement(MinecraftServer server,Binding id,int op,Operation operation) {
        if (!server.isSameThread()) return null;
        var session=SESSIONS.computeIfAbsent(server,key -> new Session());
        try {
            if (!session.connect(server)) return null;
            return session.pipe.request(id,server.overworld().getGameTime(),op,0,new State(0,0,0,0),
                    new View(0,0,0,0,0,0,0,0,0,0,0),operation);
        } catch (IOException | RuntimeException failure) {
            session.failed(failure);return null;
        }
    }
}
