package com.endsustain.entity.boss;

import net.minecraft.DetectedVersion;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;

/** 验证蘸酱最大生命属性保护域与内部投影写入白名单。 */
public final class FinaleHealthGuardTest {
    private static int checks;

    private static void check(boolean value, String message) {
        checks++;
        if (!value) throw new AssertionError("FinaleHealthGuard #" + checks + ": " + message);
    }

    public static void main(String[] args) {
        SharedConstants.setVersion(DetectedVersion.BUILT_IN);
        Bootstrap.bootStrap();

        AttributeInstance max = new AttributeInstance(Attributes.MAX_HEALTH, instance -> {});
        check(!FinaleHealthGuard.isProtectedMax(max), "默认属性实例不应受保护");
        FinaleHealthGuard.protect(max);
        check(FinaleHealthGuard.isProtectedMax(max), "蘸酱最大生命实例应被登记");
        check(FinaleHealthGuard.blocksMutation(max), "外部最大生命修改必须被拦截");

        FinaleHealthGuard.runInternal(() -> {
            check(!FinaleHealthGuard.blocksMutation(max), "账本内部作用域必须允许同步最大生命");
            max.setBaseValue(123.0D);
        });
        check(max.getBaseValue() == 123.0D, "内部投影写入应生效");
        check(FinaleHealthGuard.blocksMutation(max), "内部作用域结束后应立即恢复拦截");

        FinaleHealthGuard.runInternal(() -> FinaleHealthGuard.runInternal(() ->
                check(!FinaleHealthGuard.blocksMutation(max), "嵌套内部作用域应保持放行")));
        check(FinaleHealthGuard.blocksMutation(max), "嵌套作用域退出后必须恢复拦截");

        AttributeInstance armor = new AttributeInstance(Attributes.ARMOR, instance -> {});
        FinaleHealthGuard.protect(armor);
        check(!FinaleHealthGuard.isProtectedMax(armor), "非最大生命属性不得被误拦截");
        check(!FinaleHealthGuard.blocksMutation(armor), "非最大生命属性应保持原行为");

        System.out.println("FinaleHealthGuardTest passed: " + checks + " checks");
    }
}
