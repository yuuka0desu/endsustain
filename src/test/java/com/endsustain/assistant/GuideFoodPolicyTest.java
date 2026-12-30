package com.endsustain.assistant;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.DetectedVersion;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.List;

/** 无需启动游戏的压缩格式与容量回归测试。 */
public final class GuideFoodPolicyTest {
    private static int checks;

    private static void check(boolean value, String message) {
        checks++;
        if (!value) throw new AssertionError("GuideFood #" + checks + ": " + message);
    }

    public static void main(String[] args) {
        SharedConstants.setVersion(DetectedVersion.BUILT_IN);
        Bootstrap.bootStrap();

        check(GuideFood.CANDIDATE_LIMIT == 256, "单批提取必须遵守Nearby的256项上限");
        check(GuideFood.CAPACITY == 18, "内部饼干槽容量变化必须显式审阅");
        check(GuideFood.MAX_BISCUIT_BYTES < GuideFood.MAX_GUIDE_BYTES, "单饼干字节上限应小于饰品总上限");

        ItemStack apple = new ItemStack(Items.APPLE, 16);
        apple.getOrCreateTag().putInt("test", 7);
        ItemStack eventFood = CompressedBiscuitItem.singleOriginal(apple);
        check(eventFood.is(Items.APPLE) && eventFood.getCount() == 1,
                "完成事件必须收到单份原内部食物而非压缩饼干");
        check(eventFood.getTag().equals(apple.getTag()) && apple.getCount() == 16,
                "完成事件应保留完整食物NBT且不修改存储副本");
        ItemStack carrot = new ItemStack(Items.GOLDEN_CARROT, 9);
        CompoundTag encoded = CompressedBiscuitItem.encode(List.of(apple, carrot));
        check(encoded != null, "两个普通食物应可编码");

        List<ItemStack> decoded = CompressedBiscuitItem.decode(encoded);
        check(decoded.size() == 2, "编码后应保持食物数");
        check(decoded.get(0).is(Items.APPLE) && decoded.get(0).getCount() == 1, "每种食物只封存1个");
        check(decoded.get(0).getTag().getInt("test") == 7, "食物NBT应原样保留");
        check(decoded.get(1).is(Items.GOLDEN_CARROT), "食物顺序应稳定");

        check(CompressedBiscuitItem.encode(List.of(new ItemStack(Items.APPLE), new ItemStack(Items.APPLE))) == null,
                "同一物品不能在一块饼干中重复收录");

        List<ItemStack> tooMany = new ArrayList<>();
        for (int i = 0; i < GuideFood.CANDIDATE_LIMIT + 1; i++) tooMany.add(new ItemStack(Items.APPLE));
        check(CompressedBiscuitItem.encode(tooMany) == null, "超过256个单批输入必须拒绝");

        ItemStack oversized = new ItemStack(Items.APPLE);
        oversized.getOrCreateTag().putString("oversized", "x".repeat(GuideFood.MAX_BISCUIT_BYTES + 1024));
        check(CompressedBiscuitItem.encode(List.of(oversized)) == null, "超字节食物必须在提取前拒绝");

        CompoundTag small = new CompoundTag();
        small.putString("value", "ok");
        check(CompressedBiscuitItem.nbtBytes(small) > 0, "NBT字节计数必须可用");

        TrackingFood normalFinish = new TrackingFood();
        normalFinish.eaten = true; // SolCarrot 的正常 Finish 监听已完成登记。
        check(!GuideFood.reconcileSolCarrotFood(false, true, false, false, false,
                        Items.APPLE, normalFinish), "正常事件已登记时不应再次补记");
        check(normalFinish.presenceChecks == 1 && normalFinish.adds == 0 && normalFinish.healthUpdates == 0,
                "正常事件不得重复 addFood 或重复通知生命值");

        TrackingFood skippedFinish = new TrackingFood();
        check(GuideFood.reconcileSolCarrotFood(false, true, false, false, false,
                        Items.BREAD, skippedFinish), "Finish 监听漏记时应补记一次");
        check(skippedFinish.eaten && skippedFinish.adds == 1 && skippedFinish.healthUpdates == 1,
                "补记应添加原食物并刷新一次生命值进度");
        check(!GuideFood.reconcileSolCarrotFood(false, true, false, false, false,
                        Items.BREAD, skippedFinish), "重复执行补记必须幂等");
        check(skippedFinish.adds == 1 && skippedFinish.healthUpdates == 1,
                "重复补记不得二次添加或刷新");

        TrackingFood alreadyEaten = new TrackingFood();
        check(!GuideFood.reconcileSolCarrotFood(true, true, false, false, false,
                        Items.CARROT, alreadyEaten), "事件前已登记的食物不能补记");
        check(alreadyEaten.presenceChecks == 0 && alreadyEaten.adds == 0,
                "事件前已有记录时不应读取或修改能力");
        TrackingFood absentApi = new TrackingFood();
        check(!GuideFood.reconcileSolCarrotFood(null, true, false, false, false,
                        Items.APPLE, absentApi), "SolCarrot API 缺失时应安全跳过");
        check(!GuideFood.reconcileSolCarrotFood(false, true, false, true, true,
                        Items.APPLE, new TrackingFood()), "生存模式限制下创造玩家不能补记");
        check(!GuideFood.reconcileSolCarrotFood(false, false, false, false, false,
                        Items.APPLE, new TrackingFood()), "死亡/非存活玩家不能补记");
        check(!GuideFood.reconcileSolCarrotFood(false, true, true, false, false,
                        Items.APPLE, new TrackingFood()), "正在死亡的玩家不能补记");
        check(GuideFood.reconcileSolCarrotFood(false, true, false, false, true,
                        Items.APPLE, new TrackingFood()), "未限制生存模式时创造玩家仍可补记");

        System.out.println("GuideFoodPolicyTest passed: " + checks + " checks");
    }

    private static final class TrackingFood implements GuideFood.SolCarrotFoodAccess {
        private boolean eaten;
        private int presenceChecks;
        private int adds;
        private int healthUpdates;

        @Override
        public Boolean hasEaten(net.minecraft.world.item.Item item) {
            presenceChecks++;
            return eaten;
        }

        @Override
        public void addFoodAndUpdateHealth(net.minecraft.world.item.Item item) {
            adds++;
            eaten = true;
            healthUpdates++;
        }
    }
}
