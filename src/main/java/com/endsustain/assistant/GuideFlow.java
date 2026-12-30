package com.endsustain.assistant;

import java.util.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.item.ItemStack;
import static com.endsustain.assistant.CraftPlanner.*;

/** Value-only server quote. Never cache a recipe closure, Nearby, player or level between requests. */
record GuideFlow(List<Amount<GuideFlow.Key>> debit, List<GuideFlow.Stage> steps,
                 List<Amount<GuideFlow.Key>> surplus, boolean external) {
    record Key(ItemStack stack) {
        Key {
            if (stack.isEmpty()) throw new IllegalArgumentException("Empty ingredient");
            stack = stack.copyWithCount(1);
        }
        @Override public boolean equals(Object o) {
            return o instanceof Key k && ItemStack.isSameItemSameTags(stack, k.stack);
        }
        @Override public int hashCode() { return Objects.hash(stack.getItem(), stack.getTag()); }
    }
    record Stage(String id, String station, List<Key> inputs, Yield<Key> result, boolean terminal) {}

    static Amount<Key> amount(ItemStack stack) { return new Amount<>(new Key(stack), stack.getCount()); }
    static GuideFlow manual(Plan<Key> plan) {
        return new GuideFlow(plan.debit(), plan.steps().stream().map(s -> new Stage(s.rule().id(),
                s.rule().station(), s.inputs(), s.result(), s.terminal())).toList(), plan.surplus(), false);
    }
    static GuideFlow external(String id, String station, List<ItemStack> inputs, ItemStack output) {
        List<Key> keys = inputs.stream().map(Key::new).toList();
        var step = new Stage(id, station, keys, new Yield<>(amount(output), List.of()), true);
        return new GuideFlow(group(keys), List.of(step), List.of(), true);
    }
    private static List<Amount<Key>> group(List<Key> keys) {
        Map<Key, Integer> sums = new LinkedHashMap<>();
        for (var key : keys) sums.merge(key, 1, Integer::sum);
        return sums.entrySet().stream().map(e -> new Amount<>(e.getKey(), e.getValue())).toList();
    }
    int total() {
        return steps.stream().filter(Stage::terminal).mapToInt(s -> s.result.output().count()).sum();
    }

    // The client receives display data only. Quantities are ints, not the signed byte in ItemStack.save.
    CompoundTag display() {
        var palette = new LinkedHashMap<Key, Integer>();
        var data = new CompoundTag();
        data.putBoolean("external", external);
        data.putInt("total", total());
        data.putIntArray("debit", pairs(palette, debit));
        data.putIntArray("surplus", pairs(palette, surplus));
        var rows = new ListTag();
        for (int i = 0; i < steps.size();) {
            var step = steps.get(i++);
            int times = 1;
            while (i < steps.size() && steps.get(i).equals(step)) { i++; times++; }
            var row = new CompoundTag();
            row.putString("station", step.station);
            row.putBoolean("final", step.terminal);
            row.putInt("times", times);
            row.putIntArray("in", pairs(palette, group(step.inputs)));
            row.putIntArray("out", pairs(palette, List.of(step.result.output())));
            row.putIntArray("rest", pairs(palette, step.result.remainders()));
            rows.add(row);
        }
        data.put("steps", rows);
        var icons = new ListTag();
        long bytes = data.sizeInBytes();
        for (var key : palette.keySet()) {
            var stack = key.stack;
            var icon = new ItemStack(stack.getItem()).save(new CompoundTag());
            var share = stack.getShareTag();
            if (share != null) icon.put("tag", share.copy());
            bytes += icon.sizeInBytes();
            if (bytes > 384 * 1024 || icons.size() >= 512) return null;
            icons.add(icon);
        }
        data.put("icons", icons);
        return data;
    }
    private static int[] pairs(Map<Key, Integer> palette, List<Amount<Key>> stacks) {
        int[] result = new int[2 * stacks.size()];
        int i = 0;
        for (var stack : stacks) {
            result[i++] = palette.computeIfAbsent(stack.item(), k -> palette.size());
            result[i++] = stack.count();
        }
        return result;
    }
}
