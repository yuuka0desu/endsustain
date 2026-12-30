package com.endsustain.client;

import com.endsustain.EndSustain;
import com.mojang.blaze3d.systems.RenderSystem;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid=EndSustain.MOD_ID,value=Dist.CLIENT)
public final class FinalePresenceEffects {
    private static final ResourceLocation FILTER=new ResourceLocation(EndSustain.MOD_ID,"shaders/post/finale_presence.json");
    private record Effect(boolean freeze,long until) {}
    private static final Map<Integer,Effect> effects=new HashMap<>();
    private static final Map<Integer,Long> noJump=new HashMap<>();
    @SubscribeEvent(priority=net.minecraftforge.eventbus.api.EventPriority.LOWEST)
    public static void input(net.minecraftforge.client.event.MovementInputUpdateEvent event) {
        if (!noJump.isEmpty() && event.getEntity()==Minecraft.getInstance().player && event.getEntity().level()==world)
            event.getInput().jumping=false;
    }
    private static ClientLevel world;
    private static PostChain chain;
    private static int width,height;
    private static long clock;
    private static boolean environment,locked,failed;
    private static float yaw,pitch;
    private static double stoppedAt;
    private FinalePresenceEffects() {}
    public static boolean isGlobalEnvironmentActive() { return environment; }
    public static void setGlobalEnvironmentActive(boolean active) {
        if (environment==active) return;
        environment=active;
        var mc=Minecraft.getInstance();
        if (mc.level!=null) mc.gameRenderer.lightTexture().tick();
    }
    public static boolean locked() { return locked && Minecraft.getInstance().screen==null; }
    public static boolean frozen(Entity e) {
        return locked && !effects.containsKey(e.getId()) && e.level()==world;
    }
    public static double visualTime(float partial) { return locked ? stoppedAt : Minecraft.getInstance().level.getGameTime()+partial; }
    public static void ultimate(int id,int mode,int ticks) {
        var mc=Minecraft.getInstance();
        if (mc.level==null || mc.player==null) return;
        if (world!=mc.level) { clear(); world=mc.level; }
        if (mode==3) {
            if (ticks<=0) noJump.remove(id); else noJump.put(id,clock+ticks);
            return;
        }
        if (mode==0 || ticks<=0) effects.remove(id);
        else effects.put(id,new Effect(mode==2,clock+Math.min(60,ticks)));
        updateLock(mc);
    }
    private static void updateLock(Minecraft mc) {
        boolean freeze=effects.values().stream().anyMatch(Effect::freeze);
        if (freeze!=locked) {
            KeyMapping.releaseAll();
            locked=freeze;
            if (freeze) {
                yaw=mc.player.getYRot(); pitch=mc.player.getXRot(); stoppedAt=world.getGameTime();
                mc.player.setDeltaMovement(0,0,0);
            }
        }
        if (locked) {
            mc.player.setYRot(yaw); mc.player.yRotO=mc.player.yHeadRot=mc.player.yHeadRotO=yaw;
            mc.player.setXRot(pitch); mc.player.xRotO=pitch;
        }
        if (effects.isEmpty()) closeFilter();
    }
    private static void closeFilter() {
        if (chain!=null) { chain.close(); chain=null; }
        failed=false;
    }
    private static void clear() {
        if (locked) KeyMapping.releaseAll();
        effects.clear(); noJump.clear(); locked=false; world=null; closeFilter();
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) { clear(); environment=false; }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase!=TickEvent.Phase.END) return;
        Minecraft mc=Minecraft.getInstance();
        if (effects.isEmpty() && noJump.isEmpty()) return;
        if (world!=mc.level || mc.player==null || !mc.player.isAlive() || mc.player.isRemoved()) { clear(); return; }
        ++clock;
        noJump.values().removeIf(until -> until<=clock);
        effects.values().removeIf(effect -> effect.until<=clock);
        updateLock(mc);
    }
    // Independent post pass after the HUD. Never replace another mod's GameRenderer effect.
    @SubscribeEvent public static void frame(TickEvent.RenderTickEvent event) {
        if (event.phase!=TickEvent.Phase.END || effects.isEmpty() || failed) return;
        Minecraft mc=Minecraft.getInstance();
        if (mc.level!=world || mc.player==null || mc.screen!=null) return;
        var main=mc.getMainRenderTarget();
        try {
            if (chain==null) {
                chain=new PostChain(mc.getTextureManager(),mc.getResourceManager(),main,FILTER);
                width=height=0;
            }
            if (width!=main.width || height!=main.height) {
                width=main.width; height=main.height; chain.resize(width,height);
            }
            RenderSystem.disableBlend(); RenderSystem.disableDepthTest();
            chain.process(event.renderTickTime);
        } catch (IOException | RuntimeException e) {
            closeFilter(); failed=true; EndSustain.LOGGER.error("终焉黑白后处理加载失败",e);
        } finally {
            main.bindWrite(true); RenderSystem.enableDepthTest(); RenderSystem.defaultBlendFunc();
        }
    }
}
