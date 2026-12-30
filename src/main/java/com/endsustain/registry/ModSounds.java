package com.endsustain.registry;

import com.endsustain.EndSustain;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

public final class ModSounds {
    private static final DeferredRegister<SoundEvent> SOUND_EVENTS =
            DeferredRegister.create(ForgeRegistries.SOUND_EVENTS, EndSustain.MOD_ID);

    public static final RegistryObject<SoundEvent> FINALE_BATTLE = SOUND_EVENTS.register("music.finale.battle",
            () -> SoundEvent.createVariableRangeEvent(
                    new ResourceLocation(EndSustain.MOD_ID, "music.finale.battle")));

    private ModSounds() {}

    public static void register(IEventBus modBus) {
        SOUND_EVENTS.register(modBus);
    }
}
