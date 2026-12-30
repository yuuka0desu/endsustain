package com.endsustain.assistant;

/** 验证可选生活调料接口在类路径缺失和存在时的反射兼容。 */
public final class GuideFoodSolCarrotBridgeTest {
    public static void main(String[] args) {
        if (args.length != 1 || !(args[0].equals("present") || args[0].equals("absent"))) {
            throw new IllegalArgumentException("Expected present or absent");
        }
        boolean expected = args[0].equals("present");
        boolean actual = GuideFood.solCarrotBridgeAvailable();
        if (actual != expected) {
            throw new AssertionError("SolCarrot bridge expected " + expected + " but was " + actual);
        }
        System.out.println("GuideFood SolCarrot bridge " + args[0] + " check passed");
    }
}
