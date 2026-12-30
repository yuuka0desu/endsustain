package com.endsustain.assistant;

import java.util.List;
import java.util.function.Predicate;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;

/** The same machine selection code runs twice. Only the matching execution may acquire a Take. */
final class GuideWork {
    private final Nearby sources;
    private final boolean preview;
    private final GuideFlow expected;
    private List<ItemStack> inputs;
    private GuideFlow offer;
    private List<ItemStack> samples;
    private int probes, combinations;
    boolean tryCombination() { return ++combinations <= 32768; }

    GuideWork(Nearby sources, boolean preview, GuideFlow expected) {
        this.sources = sources;
        this.preview = preview;
        this.expected = expected;
    }
    List<BlockEntity> blocks() { return sources.blocks(); }
    List<ItemStack> items() {
        if (samples == null) samples = sources.items();
        return samples;
    }
    boolean preview() { return preview; }
    GuideFlow offer() { return offer; }
    List<ItemStack> match(List<? extends Predicate<ItemStack>> needs) {
        return ++probes > 512 ? null : sources.simulate(needs);
    }
    boolean select(BlockEntity machine, String label, String recipe, List<ItemStack> actual, ItemStack result) {
        var choice = GuideFlow.external(recipe + "@" + machine.getBlockPos().asLong(), label, actual, result);
        if (expected != null && !expected.equals(choice)) return false;
        offer = choice;
        inputs = actual;
        return true;
    }
    Nearby.Take take() {
        if (preview || offer == null) throw new IllegalStateException("No confirmed machine inputs");
        return sources.takeExact(inputs);
    }
}
