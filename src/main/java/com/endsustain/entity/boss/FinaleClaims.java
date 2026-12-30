package com.endsustain.entity.boss;

import com.endsustain.EndSustain;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.MinecraftServer;
import static com.endsustain.entity.boss.FinaleLedger.*;

/** A receipt is data, never an inventory callback. Invoke a callback only on a fresh grant. */
public final class FinaleClaims {
    private FinaleClaims() {}
    public enum Status { ACTIVE, REFUND, CLOSED, UNAVAILABLE, REVIEW, DELIVERED }

    private static UUID token(UUID encounter,int slot) {
        return UUID.nameUUIDFromBytes((encounter+":"+slot).getBytes(StandardCharsets.UTF_8));
    }
    static Operation death(Binding binding,UUID recipient) {
        return new Operation(token(binding.encounter(),DEATH_SLOT),recipient,DEATH_SLOT,1,"death:score,progress,experience,loot");
    }
    private static Operation items(UUID encounter,UUID player,int slot,ListTag list) {
        // The ordered original list, including stack tags, is stable across partial delivery.
        // Keep short names in the audit log and bind the complete canonical SNBT by digest.
        StringBuilder names=new StringBuilder();
        for (int i=0;i<list.size();i++) {
            String name=list.getCompound(i).getString("id");
            if (names.length()+name.length()>430) {names.append("...");break;}
            names.append(name).append(';');
        }
        try {
            byte[] hash=MessageDigest.getInstance("SHA-256").digest(list.toString().getBytes(StandardCharsets.UTF_8));
            return new Operation(token(encounter,slot),player,slot,list.size(),HexFormat.of().formatHex(hash)+":"+names);
        } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
    public static Status receipt(MinecraftServer server,UUID boss,UUID encounter,UUID caster,ListTag items) {
        Binding id=new Binding(encounter,boss,NONE,NONE);
        Reply r=FinaleHealth.settlement(server,id,RECEIPT,items(encounter,caster,0,items));
        if (r==null || r.code()==MISSING) return Status.UNAVAILABLE;
        if (!r.accepted()) return Status.REVIEW;
        return switch (r.state().mode()) {
            case CHEATED -> Status.REFUND;
            case ACTIVE,CURTAIN -> Status.ACTIVE;
            default -> Status.CLOSED;
        };
    }
    public static Status refund(MinecraftServer server,UUID boss,UUID encounter,UUID caster,ListTag items,int index,BooleanSupplier deliver) {
        if (index<0 || index>=items.size()) return Status.REVIEW;
        return deliver(server,new Binding(encounter,boss,NONE,NONE),items(encounter,caster,index,items),deliver);
    }
    static boolean reward(MinecraftServer server,Binding id,UUID player,ListTag items,BooleanSupplier give) {
        return deliver(server,id,items(id.encounter(),player,REWARD_SLOT,items),give)==Status.DELIVERED;
    }
    private static Status deliver(MinecraftServer server,Binding id,Operation action,BooleanSupplier give) {
        Reply grant=FinaleHealth.settlement(server,id,CLAIM,action);
        if (grant==null || grant.code()==MISSING) {
            // A lost grant response is safe to query via the same slot. A later
            // CLAIM for an already reserved unit returns RESERVED, never ALLOWED.
            logReview(id,action);
            return Status.UNAVAILABLE;
        }
        if (grant.code()==EXECUTED) return Status.DELIVERED;
        if (grant.accepted()) {
            try {
                if (give.getAsBoolean()) return acknowledge(server,id,action) ? Status.DELIVERED : Status.REVIEW;
            } catch (RuntimeException failure) {
                EndSustain.LOGGER.error("蘸酱投递中断 encounter={} claim={}",id.encounter(),action.token(),failure);
            }
        }
        logReview(id,action);
        return Status.REVIEW;
    }
    // ACK means callback completed; no inference about player.dat persistence.
    static boolean acknowledge(MinecraftServer server,Binding id,Operation action) {
        Reply ack=FinaleHealth.settlement(server,id,ACK,action);
        if (ack!=null && (ack.accepted() || ack.code()==EXECUTED)) return true;
        logReview(id,action);
        return false;
    }
    private static void logReview(Binding id,Operation action) {
        EndSustain.LOGGER.warn("蘸酱领取结果待核对，禁止重复执行 encounter={} claim={} slot={} player={}",
                id.encounter(),action.token(),action.slot(),action.recipient());
    }
}
