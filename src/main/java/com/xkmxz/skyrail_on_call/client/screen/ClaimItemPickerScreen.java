package com.xkmxz.skyrail_on_call.client.screen;

import static com.xkmxz.skyrail_on_call.client.screen.ConfigScreen.*;
import static com.xkmxz.skyrail_on_call.client.screen.ConfigLabels.label;
import static com.xkmxz.skyrail_on_call.client.screen.ModConfigScreen.*;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import javax.annotation.Nonnull;
import net.minecraft.world.item.Item;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.CreativeModeTabSearchRegistry;
import net.neoforged.neoforge.common.CreativeModeTabRegistry;

final class ClaimItemPickerScreen extends ConfigScreen {
    private static final int TABS_PER_PAGE = 5;
    private static final int COLUMNS = 8;
    private static final int ITEMS_PER_PAGE = COLUMNS * 2;
    private final ModConfigScreen parent;
    private final ResourceLocation initialItem;
    private final Consumer<ResourceLocation> onSelect;
    private final String section;
    private final List<ConfigButton> pageWidgets = new ArrayList<>();
    private List<CreativeModeTab> tabs = List.of();
    private List<ItemStack> registryItems = List.of();
    private List<ItemStack> items = List.of();
    private ItemStack selection = ItemStack.EMPTY;
    private int tabIndex = -1;
    private int tabPage;
    private int itemPage;
    private String query = "";
    private ConfigButton previousTabs, nextTabs, previousItems, nextItems, confirm;

    ClaimItemPickerScreen(ModConfigScreen parent, ResourceLocation initialItem, String section,
                          Consumer<ResourceLocation> onSelect) {
        super(label("pick_item_title"));
        this.parent = parent;
        this.initialItem = initialItem;
        this.section = section;
        this.onSelect = onSelect;
    }

    @Override
    protected void layoutScreen() {
        if (tabs.isEmpty() && registryItems.isEmpty()) loadTabsSafely();
        pageWidgets.clear();
        var search = new EditBox(font, 96, 55, 321, 19, label("pick_item_search"));
        search.setMaxLength(128);
        search.setHint(label("pick_item_search"));
        search.setValue(query);
        search.setResponder(value -> {
            query = value;
            itemPage = 0;
            filterItems();
            refreshPages();
        });
        addRenderableWidget(search);
        previousTabs = button(341, 81, 16, Component.literal("‹"), BRONZE, () -> turnTabs(-1));
        previousTabs.describe(label("pick_item_prev_tabs"));
        nextTabs = button(401, 81, 16, Component.literal("›"), BRONZE, () -> turnTabs(1));
        nextTabs.describe(label("pick_item_next_tabs"));
        previousItems = button(102, 191, 60, label("pick_item_prev"), BRONZE, () -> turnItems(-1));
        nextItems = button(228, 191, 60, label("pick_item_next"), BRONZE, () -> turnItems(1));
        button(317, 254, 46, label("cancel"), BRONZE, this::onClose);
        confirm = button(367, 254, 55, label("pick_item_confirm"), AMBER, this::confirm);
        refreshPages();
    }

    private void loadTabsSafely() {
        try {
            loadTabs();
        } catch (RuntimeException failure) {
            LogUtils.getLogger().warn("Could not load creative tabs for the claim item picker", failure);
            tabs = List.of();
            items = List.of();
            selection = ItemStack.EMPTY;
            tabIndex = -1;
            tabPage = 0;
            itemPage = 0;
        }
    }

    private void loadTabs() {
        Minecraft minecraft = Minecraft.getInstance();
        var level = minecraft.level;
        var player = minecraft.player;
        if (level == null) {
            registryItems = BuiltInRegistries.ITEM.stream().map(Item::getDefaultInstance)
                .filter(stack -> !stack.isEmpty()).toList();
            if (initialItem != null) selection = BuiltInRegistries.ITEM.get(initialItem).getDefaultInstance();
            filterItems();
            for (int i = 0; i < items.size(); i++) {
                if (items.get(i).is(selection.getItem())) {
                    itemPage = i / ITEMS_PER_PAGE;
                    break;
                }
            }
            return;
        }
        var registries = level.registryAccess();
        var connection = minecraft.getConnection();
        var features = connection == null ? FeatureFlags.DEFAULT_FLAGS : connection.enabledFeatures();
        boolean operator = player != null && player.canUseGameMasterBlocks() && minecraft.options.operatorItemsTab().get();
        if (CreativeModeTabs.tryRebuildTabContents(features, operator, registries) && connection != null) {
            var searchTrees = connection.searchTrees();
            for (var tab : CreativeModeTabs.allTabs()) {
                if (!tab.hasSearchBar()) continue;
                var stacks = List.copyOf(tab.getDisplayItems());
                var nameKey = CreativeModeTabSearchRegistry.getNameSearchKey(tab);
                if (nameKey != null) searchTrees.updateCreativeTooltips(registries, stacks, nameKey);
                var tagKey = CreativeModeTabSearchRegistry.getTagSearchKey(tab);
                if (tagKey != null) searchTrees.updateCreativeTags(stacks, tagKey);
            }
        }
        tabs = CreativeModeTabRegistry.getSortedCreativeModeTabs().stream()
            .filter(tab -> tab.getType() == CreativeModeTab.Type.CATEGORY || tab.getType() == CreativeModeTab.Type.SEARCH)
            .filter(CreativeModeTab::hasAnyItems)
            .toList();
        if (initialItem != null) {
            selection = BuiltInRegistries.ITEM.get(initialItem).getDefaultInstance();
        }
        if (tabs.isEmpty()) {
            selection = ItemStack.EMPTY;
            return;
        }
        tabIndex = 0;
        if (!selection.isEmpty()) {
            for (int i = 0; i < tabs.size(); i++) {
                var tab = tabs.get(i);
                if (tab.getType() != CreativeModeTab.Type.CATEGORY) continue;
                var match = tab.getDisplayItems().stream().filter(stack -> stack.is(selection.getItem())).findFirst();
                if (match.isPresent()) {
                    tabIndex = i;
                    selection = match.get();
                    break;
                }
            }
        }
        tabPage = tabIndex / TABS_PER_PAGE;
        filterItems();
        itemPage = Math.max(0, items.indexOf(selection)) / ITEMS_PER_PAGE;
    }

    private void filterItems() {
        String term = query.strip().toLowerCase(Locale.ROOT);
        var source = tabIndex < 0 ? registryItems.stream() : tabs.get(tabIndex).getDisplayItems().stream();
        items = source
            .filter(stack -> !stack.isEmpty())
            .filter(stack -> term.isEmpty() || stack.getHoverName().getString().toLowerCase(Locale.ROOT).contains(term)
                || itemId(stack).toString().contains(term))
            .toList();
    }

    private static ResourceLocation itemId(ItemStack stack) {
        return BuiltInRegistries.ITEM.getKey(stack.getItem());
    }

    private static int pages(int size, int pageSize) {
        return Math.max(1, (size + pageSize - 1) / pageSize);
    }

    private void turnTabs(int step) {
        tabPage += step;
        selectTab(tabPage * TABS_PER_PAGE);
    }

    private void selectTab(int index) {
        tabIndex = index;
        itemPage = 0;
        filterItems();
        refreshPages();
    }

    private void turnItems(int step) {
        int next = Math.clamp(itemPage + step, 0, pages(items.size(), ITEMS_PER_PAGE) - 1);
        if (next == itemPage) return;
        itemPage = next;
        refreshPages();
    }

    private void refreshPages() {
        for (var widget : pageWidgets) {
            if (getFocused() == widget) setFocused(null);
            removeWidget(widget);
        }
        pageWidgets.clear();
        int firstTab = tabPage * TABS_PER_PAGE;
        for (int i = firstTab; i < Math.min(firstTab + TABS_PER_PAGE, tabs.size()); i++) {
            int index = i;
            var name = tabs.get(i).getDisplayName();
            var tab = button(99 + (i - firstTab) * 48, 81, 46, name, i == tabIndex ? AMBER : BRONZE,
                () -> selectTab(index));
            tab.describe(name);
            pageWidgets.add(tab);
        }
        int firstItem = itemPage * ITEMS_PER_PAGE;
        for (int i = firstItem; i < Math.min(firstItem + ITEMS_PER_PAGE, items.size()); i++) {
            var stack = items.get(i);
            int slot = i - firstItem;
            var button = new ItemButton(102 + slot % COLUMNS * 24, 124 + slot / COLUMNS * 25, stack);
            button.describe(stack.getHoverName());
            pageWidgets.add(addRenderableWidget(button));
        }
        previousTabs.active = tabPage > 0;
        nextTabs.active = tabPage + 1 < pages(tabs.size(), TABS_PER_PAGE);
        previousItems.active = itemPage > 0;
        nextItems.active = itemPage + 1 < pages(items.size(), ITEMS_PER_PAGE);
        confirm.active = !selection.isEmpty();
    }

    private ConfigButton button(int x, int y, int width, Component title, int color, Runnable action) {
        return addRenderableWidget(new ConfigButton(x, y, width, 15, title, color, action));
    }

    private void confirm() {
        if (!selection.isEmpty() && parent.editable()) onSelect.accept(itemId(selection));
        onClose();
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().setScreen(parent);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        double dx = designX(x), dy = designY(y);
        if (vertical != 0 && dx >= 96 && dx < 302 && dy >= 112 && dy < 221) {
            turnItems(vertical > 0 ? -1 : 1);
            return true;
        }
        return super.mouseScrolled(dx, dy, horizontal, vertical);
    }

    @Override
    public void renderBackground(@Nonnull GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        configFrame(g);
        text(g, font, label("title"), 10, 7, 250, INK);
        text(g, font, label("local_config"), 366, 7, 34, INK);
        text(g, font, Component.literal("Esc"), 412, 7, 16, INK);
        drawNavigation(g, section);
        text(g, font, title, 97, 37, 200, TEXT);
        text(g, font, label("cost_item"), 339, 39, 78, MUTED);
        g.fill(96, 78, 417, 100, INK);
        if (!registryItems.isEmpty()) text(g, font, label("all_items"), 102, 85, 228, AMBER);
        drawPage(g, tabPage, pages(tabs.size(), TABS_PER_PAGE), 379, 85);
        if (tabIndex >= 0) text(g, font, tabs.get(tabIndex).getDisplayName(), 97, 102, 203, MUTED);
        text(g, font, label("pick_item_selected"), 311, 102, 105, MUTED);
        configPanel(g, 96, 112, 206, 109, CARD, RULE, INK);
        configPanel(g, 309, 112, 108, 109, CARD, RULE, INK);
        if (items.isEmpty()) {
            String message = tabs.isEmpty() && registryItems.isEmpty() ? "pick_item_no_world" : "pick_item_empty";
            text(g, font, label(message), 102, 128, 192, MUTED);
        }
        g.fill(102, 182, 295, 183, RULE);
        drawPage(g, itemPage, pages(items.size(), ITEMS_PER_PAGE), 195, 195);
        if (!selection.isEmpty()) drawSelection(g);
        text(g, font, label("pick_item_back"), 10, 257, 200, INK);
    }

    private void drawPage(GuiGraphics g, int index, int total, int center, int y) {
        var page = label("pick_item_page", index + 1, total);
        g.drawString(font, page, center - font.width(page) / 2, y, MUTED, false);
    }

    private void drawSelection(GuiGraphics g) {
        configPanel(g, 316, 121, 31, 31, BRONZE, RULE, INK);
        g.pose().pushPose();
        g.pose().translate(319, 124, 0);
        g.pose().scale(1.5f, 1.5f, 1f);
        g.renderItem(selection, 0, 0);
        g.pose().popPose();
        text(g, font, selection.getHoverName(), 316, 158, 94, TEXT);
        g.fill(316, 173, 410, 174, RULE);
        text(g, font, label("pick_item_id"), 316, 179, 94, MUTED);
        var lines = font.split(Component.literal(itemId(selection).toString()), 94);
        for (int i = 0; i < Math.min(lines.size(), 3); i++) {
            g.drawString(font, lines.get(i), 316, 190 + i * 9, TEXT, false);
        }
    }

    private final class ItemButton extends ConfigButton {
        private final ItemStack stack;

        ItemButton(int x, int y, ItemStack stack) {
            super(x, y, 22, 22, stack.getHoverName(), CARD, () -> {
                selection = stack;
                confirm.active = true;
            }, false);
            this.stack = stack;
        }

        @Override
        protected void renderWidget(@Nonnull GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            int x = getX(), y = getY();
            configPanel(g, x, y, 22, 22, ItemStack.isSameItemSameComponents(stack, selection) ? BRONZE : SURFACE, RULE, INK);
            g.renderItem(stack, x + 3, y + 3);
            if (isHoveredOrFocused() || ItemStack.isSameItemSameComponents(stack, selection)) {
                g.renderOutline(x, y, 22, 22, AMBER);
            }
        }
    }
}
