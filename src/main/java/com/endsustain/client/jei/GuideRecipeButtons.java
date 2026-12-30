package com.endsustain.client.jei;

import com.endsustain.EndSustain;
import com.endsustain.assistant.GuideService;
import com.endsustain.client.screen.GuideScreen;
import mezz.jei.api.gui.handlers.IGlobalGuiHandler;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.runtime.IRecipesGui;
import mezz.jei.gui.recipes.RecipeLayoutWithButtons;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/** Loaded only by the optional JEI plugin. One selector beside each visible recipe bookmark. */
public final class GuideRecipeButtons implements IGlobalGuiHandler {
    private IRecipesGui recipes;
    private Object layouts;
    private Field rows;

    void bind(IRecipesGui gui) {
        clear();
        try {
            // JEI 15 exposes slot/anchor APIs, but not the current page through IRecipesGui.
            Field field = gui.getClass().getDeclaredField("layouts");
            field.setAccessible(true);
            layouts = field.get(gui);
            rows = layouts.getClass().getDeclaredField("recipeLayoutsWithButtons");
            rows.setAccessible(true);
            recipes = gui;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            disable(e);
        }
    }

    void clear() {
        recipes = null;
        layouts = null;
        rows = null;
    }

    private void disable(Throwable cause) {
        clear();
        EndSustain.LOGGER.warn("[小蘸酱] JEI 配方布局不可用，保留 Ctrl + 右键选物", cause);
    }

    private record Target(Rect2i area, ItemStack output) {}

    private List<Target> targets() {
        Minecraft mc = Minecraft.getInstance();
        if (recipes == null || mc.screen != recipes || mc.player == null || !mc.player.isAlive()
                || GuideService.worn(mc.player).isEmpty()) return List.of();
        try {
            List<Target> targets = new ArrayList<>();
            for (Object entry : (List<?>) rows.get(layouts)) {
                if (!(entry instanceof RecipeLayoutWithButtons<?> row)) continue;
                var layout = row.getRecipeLayout();
                Rect2i origin = layout.getRect();
                Rect2i bookmark = layout.getRecipeBookmarkButtonArea();
                int x = origin.getX() + bookmark.getX() + bookmark.getWidth() + 2;
                int y = origin.getY() + bookmark.getY();
                int size = Math.min(bookmark.getWidth(), bookmark.getHeight());
                if (size < 9 || x < 0 || y < 0 || x + size > mc.screen.width || y + size > mc.screen.height) continue;
                for (var slot : layout.getRecipeSlotsView().getSlotViews(RecipeIngredientRole.OUTPUT)) {
                    ItemStack visible = slot.getDisplayedItemStack().orElse(ItemStack.EMPTY);
                    if (visible.isEmpty()) continue;
                    targets.add(new Target(new Rect2i(x, y, size, size), visible));
                    break;
                }
            }
            return targets;
        } catch (IllegalAccessException | RuntimeException | LinkageError e) {
            disable(e);
            return List.of();
        }
    }

    @Override public List<Rect2i> getGuiExtraAreas() {
        // Keep the item grid clear even when a mod's recipe is wider than JEI's default panel.
        return targets().stream().map(Target::area).toList();
    }

    @SubscribeEvent
    public void draw(ScreenEvent.Render.Post event) {
        if (event.getScreen() != recipes) return;
        GuiGraphics g = event.getGuiGraphics();
        int mx = event.getMouseX(), my = event.getMouseY();
        for (Target target : targets()) {
            Rect2i area = target.area();
            boolean hover = area.contains(mx, my);
            int x = area.getX(), y = area.getY(), size = area.getWidth();
            int cx = x + size / 2, cy = y + size / 2;
            g.fill(x, y, x + size, y + size, hover ? 0xffffffff : 0xff101010);
            g.fill(x + 1, y + 1, x + size - 1, y + size - 1, 0xff474747);
            g.fill(x + 1, y + 1, x + size - 2, y + size - 2, 0xffc6c6c6);
            g.fill(x + 2, y + 2, x + size - 2, y + size - 2, hover ? 0xff54705b : 0xff797979);
            int green = hover ? 0xff90ff8a : 0xff54ed55;
            g.fill(cx - 1, cy - 3, cx + 2, cy + 5, 0xff154219);
            g.fill(cx - 3, cy - 1, cx + 5, cy + 2, 0xff154219);
            g.fill(cx - 1, cy - 4, cx + 2, cy + 4, green);
            g.fill(cx - 4, cy - 1, cx + 4, cy + 2, green);
            if (hover) g.renderTooltip(Minecraft.getInstance().font,
                    Component.literal("小蘸酱 · 选择合成目标：").append(target.output().getHoverName()), mx, my);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void click(ScreenEvent.MouseButtonPressed.Pre event) {
        if (event.getButton() != 0 || event.getScreen() != recipes) return;
        for (Target target : targets()) {
            if (!target.area().contains((int) event.getMouseX(), (int) event.getMouseY())) continue;
            event.setCanceled(true);
            GuideScreen.confirmTarget(target.output());
            return;
        }
    }
}
