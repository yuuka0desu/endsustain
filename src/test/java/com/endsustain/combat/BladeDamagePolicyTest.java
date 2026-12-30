package com.endsustain.combat;

/** 不启动 Minecraft 的纯数值回归测试。 */
public final class BladeDamagePolicyTest {
    private static int checks;

    private static void check(boolean condition) {
        checks++;
        if (!condition) throw new AssertionError("blade damage policy #" + checks);
    }

    public static void main(String[] args) {
        check(Float.isFinite(BladeDamagePolicy.LETHAL_DAMAGE));
        check(BladeDamagePolicy.LETHAL_DAMAGE == 1.0E11F);
        check(BladeDamagePolicy.sanitize(-1.0F) == 0.0F);
        check(BladeDamagePolicy.sanitize(Float.NaN) == 0.0F);
        check(BladeDamagePolicy.sanitize(Float.POSITIVE_INFINITY) == 0.0F);
        check(BladeDamagePolicy.sanitize(7.5F) == 7.5F);
        check(BladeDamagePolicy.sanitize(BladeDamagePolicy.LETHAL_DAMAGE * 2.0F)
                == BladeDamagePolicy.LETHAL_DAMAGE);
        check(BladeDamagePolicy.sanitizeAttribute(Double.NaN) == 0.0D);
        check(BladeDamagePolicy.sanitizeAttribute(Double.POSITIVE_INFINITY) == 0.0D);
        check(BladeDamagePolicy.sanitizeAttribute(1.0E12D) == BladeDamagePolicy.LETHAL_DAMAGE);
        System.out.println("Blade damage policy checks: " + checks);
    }
}
