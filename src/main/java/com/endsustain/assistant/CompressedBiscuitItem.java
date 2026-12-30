package com.endsustain.assistant;

import com.endsustain.EndSustain;
import com.endsustain.item.ModItems;
import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.UseAnim;
import net.minecraft.world.level.Level;
import net.minecraftforge.event.ForgeEventFactory;

import javax.annotation.Nullable;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/** 一次性还原内部食物实际 finishUsingItem 行为的压缩饼干。 */
public final class CompressedBiscuitItem extends Item {
    static final String FOODS_KEY = "endsustain:compressed_foods";
    private static final int DATA_VERSION = 1;
    private static final String VERSION_KEY = "endsustain:compressed_foods_version";
    private static final ThreadLocal<Boolean> CONSUMING = ThreadLocal.withInitial(() -> false);

    public CompressedBiscuitItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        List<ItemStack> payload = foods(stack);
        if (payload.isEmpty()) return InteractionResultHolder.fail(stack);
        boolean alwaysEdible = payload.stream().map(food -> food.getItem().getFoodProperties())
                .anyMatch(properties -> properties != null && properties.canAlwaysEat());
        if (!player.canEat(alwaysEdible)) return InteractionResultHolder.fail(stack);
        player.startUsingItem(hand);
        return InteractionResultHolder.consume(stack);
    }

    @Override
    public int getUseDuration(ItemStack stack) {
        return 32;
    }

    @Override
    public UseAnim getUseAnimation(ItemStack stack) {
        return UseAnim.EAT;
    }

    @Override
    public ItemStack finishUsingItem(ItemStack biscuit, Level level, LivingEntity entity) {
        if (level.isClientSide || !(entity instanceof ServerPlayer player)) return biscuit;
        List<ItemStack> payload = foods(biscuit);
        if (payload.isEmpty() || CONSUMING.get()) return biscuit;

        CONSUMING.set(true);
        try {
            for (ItemStack stored : payload) consumeOriginal(player, stored);
            GuideFood.syncEaten(player);
            if (!player.getAbilities().instabuild) biscuit.shrink(1);
            return biscuit;
        } finally {
            CONSUMING.remove();
        }
    }

    private static void consumeOriginal(ServerPlayer player, ItemStack stored) {
        if (stored.isEmpty() || !stored.isEdible() || stored.getItem() instanceof CompressedBiscuitItem) return;
        ItemStack original = singleOriginal(stored);
        Boolean recordedBeforeFinish = GuideFood.solCarrotHasEaten(player, original.getItem());
        ItemStack working = original.copy();
        ItemStack remainder;
        try {
            remainder = working.finishUsingItem(player.level(), player);
        } catch (RuntimeException exception) {
            // 单个第三方食物异常不能阻断后续食物，更不能把原食物复制给玩家。
            return;
        }

        try {
            remainder = ForgeEventFactory.onItemUseFinish(player, original, original.getUseDuration(),
                    remainder == null ? ItemStack.EMPTY : remainder);
        } catch (RuntimeException exception) {
            // 其他监听器异常可能中止生活调料的监听；继续用真实 capability 状态判定是否需要补记。
            EndSustain.LOGGER.debug("[小蘸酱] 内部食物完成监听器提前中止", exception);
        }
        GuideFood.reconcileSolCarrotFood(player, original.getItem(), recordedBeforeFinish);

        if (remainder == null || remainder.isEmpty() || remainder.getItem() == original.getItem()) return;
        ItemStack safeRemainder = remainder.copy();
        safeRemainder.setCount(1);
        Nearby.give(player, safeRemainder);
    }

    static ItemStack singleOriginal(ItemStack stored) {
        ItemStack original = stored.copy();
        original.setCount(1);
        return original;
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        List<ItemStack> payload = foods(stack);
        if (payload.isEmpty()) {
            tooltip.add(Component.translatable("tooltip.endsustain.compressed_biscuit.invalid")
                    .withStyle(ChatFormatting.RED));
            return;
        }
        tooltip.add(Component.translatable("tooltip.endsustain.compressed_biscuit.foods", payload.size())
                .withStyle(ChatFormatting.GOLD));
        // Use the stored stacks (including custom names), not the current storage contents.
        int perLine = payload.size() <= 8 ? 1 : 3;
        for (int i = 0; i < payload.size(); i += perLine) {
            var line = Component.literal("  • ").withStyle(ChatFormatting.DARK_GRAY);
            for (int j = i; j < Math.min(i + perLine, payload.size()); j++) {
                if (j > i) line.append("、");
                line.append(Component.empty().withStyle(ChatFormatting.WHITE).append(payload.get(j).getHoverName()));
            }
            tooltip.add(line);
        }
        tooltip.add(Component.translatable("tooltip.endsustain.compressed_biscuit.eat")
                .withStyle(ChatFormatting.GRAY));
    }

    static ItemStack create(List<ItemStack> input) {
        List<ItemStack> normalized = normalize(input);
        if (normalized.isEmpty()) return ItemStack.EMPTY;
        CompoundTag payload = encode(normalized);
        if (payload == null || nbtBytes(payload) > GuideFood.MAX_BISCUIT_BYTES) return ItemStack.EMPTY;

        ItemStack biscuit = new ItemStack(ModItems.COMPRESSED_BISCUIT.get());
        biscuit.setTag(payload);
        if (nbtBytes(biscuit.save(new CompoundTag())) > GuideFood.MAX_BISCUIT_BYTES) return ItemStack.EMPTY;
        return biscuit;
    }

    static List<ItemStack> foods(ItemStack biscuit) {
        if (biscuit == null || biscuit.isEmpty() || biscuit.getCount() != 1
                || !(biscuit.getItem() instanceof CompressedBiscuitItem) || !biscuit.hasTag()
                || nbtBytes(biscuit.save(new CompoundTag())) > GuideFood.MAX_BISCUIT_BYTES) return List.of();
        return decode(biscuit.getTag());
    }

    static CompoundTag encode(List<ItemStack> input) {
        List<ItemStack> normalized = normalize(input);
        if (normalized.isEmpty() || normalized.size() > GuideFood.CANDIDATE_LIMIT) return null;
        ListTag list = new ListTag();
        for (ItemStack food : normalized) list.add(food.save(new CompoundTag()));
        CompoundTag root = new CompoundTag();
        root.putInt(VERSION_KEY, DATA_VERSION);
        root.put(FOODS_KEY, list);
        return nbtBytes(root) <= GuideFood.MAX_BISCUIT_BYTES ? root : null;
    }

    static List<ItemStack> decode(@Nullable CompoundTag root) {
        if (root == null || nbtBytes(root) > GuideFood.MAX_BISCUIT_BYTES
                || root.getInt(VERSION_KEY) != DATA_VERSION
                || !root.contains(FOODS_KEY, Tag.TAG_LIST)) return List.of();
        ListTag list = root.getList(FOODS_KEY, Tag.TAG_COMPOUND);
        if (list.isEmpty() || list.size() > GuideFood.CANDIDATE_LIMIT) return List.of();

        List<ItemStack> result = new ArrayList<>(list.size());
        Set<Item> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (int i = 0; i < list.size(); i++) {
            ItemStack food;
            try {
                food = ItemStack.of(list.getCompound(i));
            } catch (RuntimeException exception) {
                return List.of();
            }
            if (food.isEmpty() || food.getCount() != 1 || !food.isEdible()
                    || food.getItem() instanceof CompressedBiscuitItem || !seen.add(food.getItem())) return List.of();
            result.add(food);
        }
        return List.copyOf(result);
    }

    static List<ItemStack> normalize(List<ItemStack> input) {
        if (input == null || input.isEmpty() || input.size() > GuideFood.CANDIDATE_LIMIT) return List.of();
        List<ItemStack> result = new ArrayList<>(input.size());
        Set<Item> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (ItemStack stack : input) {
            if (stack == null || stack.isEmpty() || !stack.isEdible()
                    || stack.getItem() instanceof CompressedBiscuitItem || !seen.add(stack.getItem())) continue;
            ItemStack copy = stack.copy();
            copy.setCount(1);
            result.add(copy);
        }
        return result.size() == input.size() ? List.copyOf(result) : List.of();
    }

    static int nbtBytes(CompoundTag tag) {
        if (tag == null) return 0;
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
             DataOutputStream output = new DataOutputStream(bytes)) {
            NbtIo.write(tag, output);
            output.flush();
            return bytes.size();
        } catch (IOException | RuntimeException exception) {
            return Integer.MAX_VALUE;
        }
    }
}
