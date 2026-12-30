package com.endsustain.assistant;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraftforge.items.IItemHandler;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;

/** Optional Refined Storage bridge. RS classes are resolved only at runtime. */
public final class GuideRs {
    private static final String RS_BLOCK_ENTITY_PREFIX = "com.refinedmods.refinedstorage.blockentity.";
    private static final String RS_PERMISSION = "com.refinedmods.refinedstorage.api.network.security.Permission";
    private static final String RS_ACTION = "com.refinedmods.refinedstorage.api.util.Action";

    private GuideRs() {
    }

    /** Identifies Refined Storage block entities without loading RS classes. */
    public static boolean isRs(BlockEntity be) {
        if (be == null) {
            return false;
        }
        for (Class<?> type = be.getClass(); type != null; type = type.getSuperclass()) {
            if (type.getName().startsWith(RS_BLOCK_ENTITY_PREFIX)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Opens a live item view of the connected RS network. The handler extracts only;
     * reinsertion is allowed only when RS separately grants INSERT permission.
     */
    public static IItemHandler open(ServerPlayer player, BlockEntity be, Set<Object> seen) {
        if (player == null || seen == null || !isRs(be)) {
            return null;
        }
        try {
            Level level = be.getLevel();
            if (level == null || level.isClientSide || player.level() != level
                    || player.getServer() == null || !player.getServer().isSameThread()) {
                return null;
            }

            Object node = invoke(be, "getNode");
            if (node == null) {
                return null;
            }
            Object network = invoke(node, "getNetwork");
            if (network == null || !canRun(network) || !seen.add(network)
                    || !hasPermission(network, player, "EXTRACT")
                    || !cardsAllow(network, player, "EXTRACT")) {
                return null;
            }

            List<ItemStack> templates = readTemplates(network);
            return new NetworkItems(network, player, templates);
        } catch (Throwable ignored) {
            // Optional integration must fail closed when RS is absent or its API differs.
            return null;
        }
    }

    private static List<ItemStack> readTemplates(Object network) throws ReflectiveOperationException {
        Object cache = invoke(network, "getItemStorageCache");
        Object list = invoke(cache, "getList");
        Object rawEntries = invoke(list, "getStacks");
        if (!(rawEntries instanceof Collection<?> entries)) {
            return List.of();
        }
        List<ItemStack> templates = new ArrayList<>(entries.size());
        for (Object entry : entries) {
            Object stack = invoke(entry, "getStack");
            if (stack instanceof ItemStack item && !item.isEmpty()) {
                ItemStack template = item.copy();
                template.setCount(1);
                // RS's cache can contain INSERT-only storage; SIMULATE is authoritative.
                if (!extractFromNetwork(network, template, 1, true).isEmpty()) {
                    templates.add(template);
                }
            }
        }
        return templates;
    }

    private static int count(Object network, ItemStack template) throws ReflectiveOperationException {
        Object cache = invoke(network, "getItemStorageCache");
        Object list = invoke(cache, "getList");
        // IStackList<T> erases T to Object in its public reflective signature.
        Object value = invoke(list, "getCount", new Class<?>[]{Object.class}, template);
        return value instanceof Integer amount ? Math.max(0, amount) : 0;
    }

    private static boolean canRun(Object network) throws ReflectiveOperationException {
        return Boolean.TRUE.equals(invoke(network, "canRun"));
    }

    private static ItemStack extractFromNetwork(Object network, ItemStack template, int amount, boolean simulate)
            throws ReflectiveOperationException {
        ClassLoader loader = network.getClass().getClassLoader();
        Class<?> actionClass = Class.forName(RS_ACTION, true, loader);
        @SuppressWarnings({"unchecked", "rawtypes"})
        Object action = Enum.valueOf((Class<? extends Enum>) actionClass.asSubclass(Enum.class),
                simulate ? "SIMULATE" : "PERFORM");
        // Use RS's convenience overload; its minimum extraction parameter is 1.
        Method extract = network.getClass().getMethod("extractItem", ItemStack.class, int.class, actionClass);
        Object result = extract.invoke(network, template.copy(), amount, action);
        return result instanceof ItemStack stack ? stack : ItemStack.EMPTY;
    }

    private static ItemStack insertIntoNetwork(Object network, ItemStack input, boolean simulate)
            throws ReflectiveOperationException {
        ClassLoader loader = network.getClass().getClassLoader();
        Class<?> actionClass = Class.forName(RS_ACTION, true, loader);
        @SuppressWarnings({"unchecked", "rawtypes"})
        Object action = Enum.valueOf((Class<? extends Enum>) actionClass.asSubclass(Enum.class),
                simulate ? "SIMULATE" : "PERFORM");
        Method insert = network.getClass().getMethod("insertItem", ItemStack.class, int.class, actionClass);
        Object result = insert.invoke(network, input.copy(), input.getCount(), action);
        return result instanceof ItemStack remainder ? remainder : input;
    }

    private static boolean hasPermission(Object network, ServerPlayer player, String permission)
            throws ReflectiveOperationException {
        Object security = invoke(network, "getSecurityManager");
        if (security == null) {
            return false;
        }
        ClassLoader loader = network.getClass().getClassLoader();
        Class<?> permissionClass = Class.forName(RS_PERMISSION, true, loader);
        @SuppressWarnings({"unchecked", "rawtypes"})
        Object permissionValue = Enum.valueOf((Class<? extends Enum>) permissionClass.asSubclass(Enum.class), permission);
        Method method = security.getClass().getMethod("hasPermission", permissionClass, Player.class);
        return Boolean.TRUE.equals(method.invoke(security, permissionValue, player));
    }

    /** Automation additionally respects explicit cards even when RS grants an operator override.
     * Personal cards take precedence over the global default; conflicting cards fail closed. */
    private static boolean cardsAllow(Object network, ServerPlayer player, String permission)
            throws ReflectiveOperationException {
        ClassLoader loader = network.getClass().getClassLoader();
        Class<?> container = Class.forName("com.refinedmods.refinedstorage.api.network.security.ISecurityCardContainer", false, loader);
        Class<?> type = Class.forName(RS_PERMISSION, true, loader);
        @SuppressWarnings({"rawtypes", "unchecked"})
        Object flag = Enum.valueOf((Class<? extends Enum>) type.asSubclass(Enum.class), permission);
        boolean personal = false, global = true;
        Object graph = invoke(network, "getNodeGraph");
        if (!(invoke(graph, "all") instanceof Collection<?> nodes)) return false;
        for (Object entry : nodes) {
            Object node = invoke(entry, "getNode");
            if (!container.isInstance(node) || !Boolean.TRUE.equals(invoke(node, "isActive"))) continue;
            if (!(invoke(node, "getCards") instanceof Collection<?> cards)) return false;
            for (Object card : cards) {
                if (!player.getUUID().equals(invoke(card, "getOwner"))) continue;
                personal = true;
                if (!Boolean.TRUE.equals(invoke(card, "hasPermission", new Class<?>[]{type}, flag))) return false;
            }
            Object fallback = invoke(node, "getGlobalCard");
            if (fallback != null && !Boolean.TRUE.equals(invoke(fallback, "hasPermission", new Class<?>[]{type}, flag))) global = false;
        }
        return personal || global;
    }

    private static Object invoke(Object target, String name) throws ReflectiveOperationException {
        return invoke(target, name, new Class<?>[0]);
    }

    private static Object invoke(Object target, String name, Class<?>[] parameterTypes, Object... arguments)
            throws ReflectiveOperationException {
        Method method = target.getClass().getMethod(name, parameterTypes);
        return method.invoke(target, arguments);
    }

    /** A virtual RS slot represents an entire variant, not just the one stack visible to a menu. */
    static ItemStack sample(IItemHandler handler, int slot, ItemStack view) {
        if (!(handler instanceof NetworkItems networkItems))
            return handler.extractItem(slot, Math.min(CraftPlanner.MAX_INPUTS, view.getCount()), true);
        try {
            int available = Math.min(CraftPlanner.MAX_INPUTS, count(networkItems.network, view.copyWithCount(1)));
            if (available <= 0 || !networkItems.mayExtract()) return ItemStack.EMPTY;
            return extractFromNetwork(networkItems.network, view.copyWithCount(1), available, true);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return ItemStack.EMPTY;
        }
    }

    private static final class NetworkItems implements IItemHandler {
        private final Object network;
        private final ServerPlayer player;
        private final List<ItemStack> templates;

        private NetworkItems(Object network, ServerPlayer player, List<ItemStack> templates) {
            this.network = network;
            this.player = player;
            this.templates = List.copyOf(templates);
        }

        @Override
        public int getSlots() {
            try {
                return mayExtract() ? templates.size() : 0;
            } catch (Throwable ignored) {
                return 0;
            }
        }

        @Override
        public ItemStack getStackInSlot(int slot) {
            if (!validSlot(slot)) {
                return ItemStack.EMPTY;
            }
            try {
                if (!mayExtract()) {
                    return ItemStack.EMPTY;
                }
                ItemStack template = templates.get(slot);
                int stored = count(network, template);
                if (stored <= 0) {
                    return ItemStack.EMPTY;
                }
                ItemStack result = template.copy();
                result.setCount(Math.min(stored, result.getMaxStackSize()));
                return result;
            } catch (Throwable ignored) {
                return ItemStack.EMPTY;
            }
        }

        @Override
        public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
            if (stack == null || stack.isEmpty()) {
                return ItemStack.EMPTY;
            }
            if (!validSlot(slot) || !ItemStack.isSameItemSameTags(stack, templates.get(slot))) {
                return stack;
            }
            try {
                return mayInsert() ? insertIntoNetwork(network, stack, simulate) : stack;
            } catch (Throwable ignored) {
                return stack;
            }
        }

        @Override
        public ItemStack extractItem(int slot, int amount, boolean simulate) {
            if (!validSlot(slot) || amount <= 0) {
                return ItemStack.EMPTY;
            }
            try {
                if (!mayExtract() || (!simulate && !cardsAllow(network, player, "EXTRACT"))) {
                    return ItemStack.EMPTY;
                }
                ItemStack template = templates.get(slot);
                int available = count(network, template);
                if (available <= 0) {
                    return ItemStack.EMPTY;
                }
                int requested = Math.min(amount, Math.min(available, template.getMaxStackSize()));
                return extractFromNetwork(network, template, requested, simulate);
            } catch (Throwable ignored) {
                return ItemStack.EMPTY;
            }
        }

        @Override
        public int getSlotLimit(int slot) {
            return 64;
        }

        @Override
        public boolean isItemValid(int slot, ItemStack stack) {
            if (!validSlot(slot) || stack == null || stack.isEmpty()
                    || !ItemStack.isSameItemSameTags(stack, templates.get(slot))) {
                return false;
            }
            try {
                return mayInsert();
            } catch (Throwable ignored) {
                return false;
            }
        }

        private boolean mayExtract() throws ReflectiveOperationException {
            return player.level() == invoke(network, "getLevel") && canRun(network)
                    && hasPermission(network, player, "EXTRACT");
        }

        private boolean mayInsert() throws ReflectiveOperationException {
            return player.level() == invoke(network, "getLevel") && canRun(network)
                    && hasPermission(network, player, "INSERT") && cardsAllow(network, player, "INSERT");
        }

        private boolean validSlot(int slot) {
            return slot >= 0 && slot < templates.size();
        }
    }
}
