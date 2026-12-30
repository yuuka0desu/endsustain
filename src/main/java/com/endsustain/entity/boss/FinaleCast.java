package com.endsustain.entity.boss;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import com.endsustain.entity.boss.FinalePattern.Zone;

/** One atomic metadata update per change, including the original world coordinates for late trackers. */
public record FinaleCast(int state, long started, double y, List<Zone> zones, FinaleTempo tempo) {
    public static final FinaleCast IDLE = new FinaleCast(0,0,0,List.of());
    public FinaleCast(int state, long started, double y, List<Zone> zones) {
        this(state, started, y, zones, FinaleTempo.NORMAL);
    }
    public int pose(int elapsed) { return tempo.pose(state, elapsed, zones); }
    public int age(long now) { return state == 0 ? 0 : (int)Math.max(0, now-started); }
    public CompoundTag encode() {
        CompoundTag tag = new CompoundTag();
        if (state == 0) return tag;
        tag.putInt("skill",state);
        tag.putLong("start",started);
        tag.putInt("tempo",tempo.percent());
        tag.putDouble("y",y);
        ListTag list = new ListTag();
        for (Zone z : zones) {
            CompoundTag e = new CompoundTag();
            e.putString("shape", z.shape().name());
            e.putIntArray("ticks",new int[]{z.beat(), z.show(), z.start(), z.end()});
            e.putDouble("x",z.x()); e.putDouble("z",z.z()); e.putDouble("a",z.angle());
            e.putDouble("l",z.length()); e.putDouble("w",z.width()); e.putDouble("arc",z.arc());
            list.add(e);
        }
        tag.put("zones",list);
        return tag;
    }
    public static FinaleCast decode(CompoundTag tag) {
        if (tag.isEmpty()) return IDLE;
        List<Zone> zones = new ArrayList<>();
        for (Tag entry : tag.getList("zones", Tag.TAG_COMPOUND)) {
            CompoundTag e = (CompoundTag)entry;
            int[] t = e.getIntArray("ticks");
            zones.add(new Zone(FinalePattern.Shape.valueOf(e.getString("shape")), t[0],t[1],t[2],t[3],
                    e.getDouble("x"),e.getDouble("z"),e.getDouble("a"),e.getDouble("l"),e.getDouble("w"),e.getDouble("arc")));
        }
        return new FinaleCast(tag.getInt("skill"),tag.getLong("start"),tag.getDouble("y"),List.copyOf(zones),
                new FinaleTempo(tag.getInt("tempo")));
    }
}
