package com.endsustain.entity.boss;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

/** Persist only externally accepted lethal hits. A mob's editable NBT is not proof of permission. */
final class FinaleDeaths extends SavedData {
    private final Map<UUID,UUID> pending=new HashMap<>();
    static FinaleDeaths of(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(FinaleDeaths::load,FinaleDeaths::new,"endsustain_pending_curtains");
    }
    boolean holds(FinaleEndsustainEntity boss) { return boss.encounterId().equals(pending.get(boss.getUUID())); }
    void record(FinaleEndsustainEntity boss) {
        if (!holds(boss)) { pending.put(boss.getUUID(),boss.encounterId()); setDirty(); }
    }
    UUID legacyEncounter(UUID boss) { return pending.getOrDefault(boss,boss); }
    void forget(FinaleEndsustainEntity boss) { if (pending.remove(boss.getUUID(),boss.encounterId())) setDirty(); }
    private static FinaleDeaths load(CompoundTag root) {
        var data=new FinaleDeaths();
        for (Tag item:root.getList("Permits",Tag.TAG_COMPOUND)) {
            var tag=(CompoundTag)item;
            if (tag.hasUUID("Boss") && tag.hasUUID("Encounter")) data.pending.put(tag.getUUID("Boss"),tag.getUUID("Encounter"));
        }
        return data;
    }
    @Override public CompoundTag save(CompoundTag root) {
        var items=new ListTag();
        pending.forEach((id,encounter) -> {
            var tag=new CompoundTag(); tag.putUUID("Boss",id); tag.putUUID("Encounter",encounter); items.add(tag);
        });
        root.put("Permits",items);
        return root;
    }
}
