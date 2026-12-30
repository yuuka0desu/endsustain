package com.endsustain.assistant;

import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionUtils;
import net.minecraft.world.item.alchemy.Potions;

/** 无需启动游戏或世界的机器策略回归测试。 */
public final class GuideMachinesPolicyTest {
    private static int checks;

    private static void check(boolean value, String message) {
        checks++;
        if (!value) throw new AssertionError("GuideMachines #" + checks + ": " + message);
    }

    public static void main(String[] args) {
        Bootstrap.bootStrap();

        ItemStack water = PotionUtils.setPotion(new ItemStack(Items.POTION), Potions.WATER);
        ItemStack awkward = GuideMachines.brewOutput(water, new ItemStack(Items.NETHER_WART));
        check(awkward.is(Items.POTION), "下界疣应保留普通药水容器");
        check(PotionUtils.getPotion(awkward) == Potions.AWKWARD, "水瓶与下界疣应预览为粗制药水");
        check(GuideMachines.brewOutput(new ItemStack(Items.NETHER_WART), water).isEmpty(),
                "基础药水与催化剂参数顺序不可颠倒");

        ItemStack bucket = GuideMachines.expectedRemainder(new ItemStack(Items.LAVA_BUCKET));
        check(bucket.is(Items.BUCKET) && bucket.getCount() == 1, "熔炉燃料桶副产物必须被识别");
        check(GuideMachines.expectedRemainder(new ItemStack(Items.COAL)).isEmpty(), "煤不应产生伪造副产物");

        ItemStack namedA = new ItemStack(Items.IRON_INGOT);
        namedA.getOrCreateTag().putInt("qa", 1);
        ItemStack namedB = namedA.copy();
        ItemStack otherTag = new ItemStack(Items.IRON_INGOT);
        otherTag.getOrCreateTag().putInt("qa", 2);
        check(GuideMachines.exact(namedA, namedB), "同物品同 NBT 应精确匹配");
        check(!GuideMachines.exact(namedA, otherTag), "同物品不同 NBT 不得被当成任务产物");

        check(GuideMachines.timeoutTicks(1) == 2400, "短配方至少保留两分钟安全时限");
        check(GuideMachines.timeoutTicks(600) == 3600, "普通配方时限应随原机器工时增长");
        check(GuideMachines.timeoutTicks(Integer.MAX_VALUE) == 24000, "异常工时必须封顶避免永久繁忙");

        check(!GuideMachines.isIronFurnaceClass(GuideMachinesPolicyTest.class), "普通类不能误判为 Iron Furnaces");
        check(!GuideMachines.isCookingPotClass(GuideMachinesPolicyTest.class), "普通类不能误判为农夫乐事锅");

        System.out.println("GuideMachinesPolicyTest passed: " + checks + " checks");
    }
}
