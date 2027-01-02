package com.xkmxz.skyrail_on_call.client.screen;

import com.xkmxz.skyrail_on_call.client.network.ClientSession;
import com.xkmxz.skyrail_on_call.client.screen.ClaimGui.MetalButton;
import static com.xkmxz.skyrail_on_call.client.screen.ConfigLabels.label;

import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.client.config.ClientConfig;
import com.xkmxz.skyrail_on_call.config.TrainGeneration;
import com.xkmxz.skyrail_on_call.server.train.network.GenerationPayload.Patch;
import com.xkmxz.skyrail_on_call.server.train.network.GenerationPayload.Result;
import com.xkmxz.skyrail_on_call.server.train.network.GenerationPayload.State;
import com.xkmxz.skyrail_on_call.server.train.network.GenerationPayload.Weights;
import com.xkmxz.skyrail_on_call.train.template.TrainSeries.CarriageRange;
import com.xkmxz.skyrail_on_call.train.template.TrainTemplates;
import com.mojang.logging.LogUtils;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javax.annotation.Nonnull;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.controls.KeyBindsScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.tinyfd.TinyFileDialogs;

import org.slf4j.Logger;

public final class ModConfigScreen extends ConfigScreen {
    enum Page {
        OVERVIEW("overview"), RUN("run"), GENERATION("generation"), CLAIM("claim"),
        NAMES("names"), STATIONS("station_names"), ASSETS("assets"), TEMPLATES("template_editor"), KEYS("keys"), COMPATIBILITY("compatibility"),
        PERFORMANCE("performance"), SAFETY("safety");

        final String key;
        Page(String key) { this.key = key; }

        static final int VISIBLE = 10;

        int top(int offset) {
            return 31 + Math.round((ordinal() - offset) * 21.5f);
        }
    }

    private record Caption(Component text, int x, int y, int width, int color) {}
    private record Panel(int x, int y, int width, int height, int color) {}
    private record TreeRow(String pack, String id) {}

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int ROW = 20;
    private final Screen parent;
    private final List<Caption> captions = new ArrayList<>();
    private final List<Panel> panels = new ArrayList<>();
    private final Set<String> expanded = new HashSet<>();
    private final Map<String, Integer> packs = new LinkedHashMap<>();
    private final Map<String, Integer> groups = new LinkedHashMap<>();
    private final Map<String, Integer> inactivePackWeights = new LinkedHashMap<>();
    private Map<String, Component> choices = Map.of();
    private Page page = Page.OVERVIEW;
    private RemoteGeneration remote;
    RemoteSettings settings;
    private final ServerOptions extra = new ServerOptions(this);
    private boolean showExtra;
    private ConfigAssets assets;
    private ConfigAssets editorImport;
    private ConfigNames names;
    private ConfigStationNames stationNames;
    private ConfigTemplateEditor templates;
    private final ConfigPerformance performance = new ConfigPerformance(this);
    private final ConfigSafety safety = new ConfigSafety(this);
    private final List<ConfigButton> categories = new ArrayList<>();
    private int categoryOffset;
    private int overviewOffset;
    private boolean runScrolled;
    private boolean compatibilityScrolled;
    private boolean signalSettings;
    private boolean signalsScrolled;
    private String waitSeconds;
    private final java.util.EnumSet<Config.Signal> signals = java.util.EnumSet.noneOf(Config.Signal.class);
    private boolean enableTab;
    private int treeOffset;
    private final int left = 96, right = 417, body = 73;
    private String timeout, speed, physicsSpeed, stop, deleteCooldown, limit, item, cost;
    private Config.StationMode stationMode = Config.StationMode.AUTO;
    private boolean blockSummonedTrainDisassembly;
    private Component feedback = Component.empty();
    private boolean savingLocal;

    static ModConfigScreen cacheSettings(Screen parent) {
        var screen = new ModConfigScreen(parent);
        screen.page = Page.PERFORMANCE;
        return screen;
    }

    public ModConfigScreen(Screen parent) {
        super(label("title"));
        this.parent = parent;
    }

    public static void receiveGenerationWeights(Weights packet) {
        if (Minecraft.getInstance().screen instanceof ModConfigScreen screen && screen.remote != null) {
            State state = screen.remote.restore(packet);
            if (state != null) receiveGeneration(state);
        }
    }

    public static void receiveGenerationSaved(Patch patch) {
        if (Minecraft.getInstance().screen instanceof ModConfigScreen screen && screen.remote != null
            && screen.remote.receiveSaved(patch) && screen.page == Page.GENERATION) screen.redraw();
    }

    public static void receiveGeneration(State state) {
        if (state.result() == Result.DENIED) {
            var session = ClientSession.current();
            if (session != null) session.setCatalog(null);
        }
        var client = Minecraft.getInstance();
        if (state.result() == Result.OPEN) {
            var screen = new ModConfigScreen(client.screen);
            screen.page = Page.GENERATION;
            client.setScreen(screen);
        } else if (client.screen instanceof ModConfigScreen screen && screen.remote != null
            && screen.remote.receive(state, screen.packs, screen.groups)) {
            if (state.result() == Result.READY || state.refreshedAfterConflict()) {
                screen.inactivePackWeights.clear();
            }
            if (screen.page == Page.GENERATION) screen.redraw();
        }
    }

    @Override
    protected void layoutScreen() {
        if (names == null) {
            names = new ConfigNames(this);
            stationNames = new ConfigStationNames(this);
            assets = new ConfigAssets(this);
            editorImport = new ConfigAssets(this);
            templates = new ConfigTemplateEditor(this);
            if (minecraft != null && minecraft.level != null && !minecraft.hasSingleplayerServer()) {
                remote = new RemoteGeneration();
                settings = new RemoteSettings(this);
                choices = remote.choices();
            }
            if (editable()) {
                var saved = Config.settings();
                timeout = Integer.toString(saved.emptySeconds());
                speed = Double.toString(saved.maxSpeed());
                physicsSpeed = Double.toString(saved.maxPhysicsSpeed());
                stop = Integer.toString(saved.stopSeconds());
                deleteCooldown = Integer.toString(saved.deleteCooldownSeconds());
                limit = Integer.toString(saved.claimLimit());
                item = saved.costItem().toString();
                cost = Integer.toString(saved.costCount());
                stationMode = saved.stationMode();
                blockSummonedTrainDisassembly = saved.blockSummonedTrainDisassembly();
                packs.putAll(saved.generation().packs());
                groups.putAll(saved.generation().groups());
            }
            if (page == Page.PERFORMANCE) performance.openCache();
            if (page == Page.GENERATION) openGeneration();
            reloadSettings();
        }
        redraw();
    }

    boolean settingsReady() {
        return settings == null ? editable() : settings.ready();
    }

    private boolean serverPage(Page target) {
        return settings != null && switch (target) {
            case RUN, CLAIM, COMPATIBILITY, SAFETY, PERFORMANCE -> true;
            default -> false;
        };
    }

    private void reloadSettings() {
        if (settings == null) return;
        feedback = Component.empty();
        switch (page) {
            case RUN -> settings.open("temporaryTrain");
            case CLAIM -> settings.open("trainClaims");
            case SAFETY -> settings.open("safety");
            case PERFORMANCE -> settings.open(showExtra ? extra.module() : "performance");
            case COMPATIBILITY -> {
                if (signalSettings) settings.open("signals");
                else settings.open("compatibility", "stationGeneration");
            }
            default -> settings.open();
        }
    }

    boolean loadSettingsFailed(String module, Map<String, String> values) {
        switch (module) {
            case "temporaryTrain" -> {
                timeout = values.get("temporaryTrain.emptyTimeoutSeconds");
                speed = values.get("temporaryTrain.maxCruiseSpeed");
                physicsSpeed = values.get("temporaryTrain.maxPhysicsCruiseSpeed");
                stop = values.get("temporaryTrain.stationStopSeconds");
                deleteCooldown = values.get("temporaryTrain.deleteCooldownSeconds");
            }
            case "trainClaims" -> {
                limit = values.get("trainClaims.maxPerPlayer");
                item = values.get("trainClaims.costItem");
                cost = values.get("trainClaims.costCount");
            }
            case "compatibility" -> blockSummonedTrainDisassembly =
                !Boolean.parseBoolean(values.get("temporaryTrain.allowStandardStationDisassembly"));
            case "stationGeneration" -> {
                try {
                    String mode = values.get("stationGeneration.mode");
                    if (mode == null) return true;
                    stationMode = Config.StationMode.valueOf(mode);
                } catch (IllegalArgumentException invalid) {
                    return true;
                }
            }
            case "signals" -> {
                signals.clear();
                for (var option : Config.Signal.values()) {
                    if (Boolean.parseBoolean(values.get("signals." + option.key))) signals.add(option);
                }
                waitSeconds = values.get("signals.maxWaitSeconds");
            }
            case "performance" -> performance.load(values);
            case "safety" -> safety.load(values);
            default -> extra.load(values);
        }
        return false;
    }

    void openExtra() {
        showExtra = true;
        reloadSettings();
        redraw();
    }

    boolean editable() {
        //noinspection resource
        Minecraft minecraft = game();
        return remote == null && Config.isLoaded() && (minecraft.level == null || minecraft.hasSingleplayerServer());
    }

    void chooseZip(Component title, Path suggestion, Consumer<Path> onSelected) {
        if (!editable()) return;
        Path selected;
        try (var stack = MemoryStack.stackPush()) {
            String pattern = "*.zip";
            var filters = stack.pointers(stack.UTF8(pattern));
            String result = suggestion == null
                ? TinyFileDialogs.tinyfd_openFileDialog(title.getString(), "", filters, pattern, false)
                : TinyFileDialogs.tinyfd_saveFileDialog(title.getString(), suggestion.toString(), filters, pattern);
            if (result == null) return;
            selected = Path.of(result);
        } catch (RuntimeException | LinkageError failure) {
            LOGGER.warn("Could not open the zip file dialog", failure);
            message(label(suggestion == null ? "file_picker_failed" : "file_save_picker_failed"));
            return;
        }
        //noinspection resource
        if (game().screen == this && editable()) onSelected.accept(selected);
    }

    @Override
    public void onClose() {
        if (settings != null && settings.saving()) return;
        if (showExtra) {
            showExtra = false;
            reloadSettings();
            redraw();
            return;
        }
        if (page == Page.PERFORMANCE && performance.back()) return;
        if (signalSettings) {
            select(Page.COMPATIBILITY);
            return;
        }
        if (page == Page.COMPATIBILITY || page == Page.PERFORMANCE || page == Page.SAFETY) {
            select(Page.OVERVIEW);
            return;
        }
        //noinspection resource
        game().setScreen(parent);
    }

    void redraw() {
        clearWidgets();
        captions.clear();
        panels.clear();
        visibleChances.clear();
        categories.clear();
        for (Page entry : Page.values()) {
            categories.add(addRenderableWidget(new ConfigButton(10, entry.top(categoryOffset), 66, 17,
                label(entry.key), entry == page ? AMBER : BRONZE, () -> select(entry))));
        }
        positionCategories();
        boolean server = serverPage(page);
        caption(title, 10, 7, server ? 140 : 250, INK);
        String source = page == Page.KEYS ? "local" : editable() ? "local_config" : "readonly";
        if (server || page == Page.GENERATION && remote != null) source = "admin.server";
        if (settings != null && (page == Page.OVERVIEW || page == Page.COMPATIBILITY && !signalSettings))
            source = "admin.mixed";
        caption(label(source), 319, 7, 88, INK);
        caption(Component.literal("Esc"), 412, 7, 16, INK);
        boolean threeButtons = page == Page.TEMPLATES || page == Page.PERFORMANCE || page == Page.SAFETY || signalSettings;
        Component note = feedback;
        if (server) {
            if (page == Page.PERFORMANCE && !showExtra)
                button(153, 4, 98, label("admin.more"), METAL, this::openExtra);
            button(255, 4, 58, label("remote_refresh"), METAL, () -> {
                reloadSettings();
                redraw();
            }).describe(label("admin.hint"));
            if (note.getString().isEmpty() || settings.locked()) note = settings.status();
        }
        if (!note.getString().isEmpty()) caption(note, 9, 257, threeButtons ? 224 : 300, INK);
        switch (page) {
            case OVERVIEW -> overview();
            case RUN -> run();
            case GENERATION -> generation();
            case CLAIM -> claim();
            case NAMES -> names.render();
            case STATIONS -> stationNames.render();
            case ASSETS -> assets.render();
            case TEMPLATES -> {
                if (editorImport.importingIntoEditor()) editorImport.render();
                else templates.layout();
            }
            case KEYS -> keys();
            case COMPATIBILITY -> compatibility();
            case PERFORMANCE -> {
                if (showExtra) extra.render();
                else performance.render();
            }
            case SAFETY -> safety.render();
        }
        if (server && settings.saving()) {
            for (var child : children()) {
                if (child instanceof net.minecraft.client.gui.components.AbstractWidget widget) widget.active = false;
            }
        }
    }

    boolean canApplySettings() {
        return settingsReady() && (settings == null || !settings.locked());
    }

    boolean canPickItem() {
        return page == Page.CLAIM ? canApplySettings() : editable();
    }

    private void positionCategories() {
        for (Page entry : Page.values()) {
            var button = categories.get(entry.ordinal());
            button.setY(entry.top(categoryOffset));
            button.visible = entry.ordinal() >= categoryOffset && entry.ordinal() < categoryOffset + Page.VISIBLE;
            if (!button.visible && getFocused() == button) setFocused(null);
        }
    }

    private void select(Page entry) {
        if (entry == page && !signalSettings && !showExtra && serverPage(page)) return;
        showExtra = false;
        categoryOffset = Math.clamp(categoryOffset, entry.ordinal() - Page.VISIBLE + 1, entry.ordinal());
        if (entry == Page.SAFETY && page != entry) safety.open();
        paletteOpen = false;
        if (entry == Page.PERFORMANCE && page != entry) performance.open();
        signalSettings = false;
        if (entry != Page.RUN) runScrolled = false;
        if (entry != Page.COMPATIBILITY) compatibilityScrolled = false;
        page = entry;
        reloadSettings();
        feedback = Component.empty();
        treeOffset = 0;
        if (entry == Page.GENERATION) openGeneration();
        if (editable() && entry == Page.ASSETS) refreshChoices();
        if (editable() && entry == Page.STATIONS) stationNames.refresh();
        redraw();
    }

    void importSeries(ConfigAssets.ImportAction action) { editorImport.choose(action); }

    void refreshChoices() { choices = TrainTemplates.choices(); }
    Map<String, Component> choices() { return choices; }
    String section() { return page.key; }
    int left() { return left; }
    int right() { return right; }
    int body() { return body; }
    int footer() { return 254; }
    @Nonnull
    Minecraft game() { return Minecraft.getInstance(); }

    void message(Component message) {
        feedback = message;
        redraw();
    }

    void caption(Component text, int x, int y, int width, int color) {
        captions.add(new Caption(text, x, y, width, color));
    }

    void row(int x, int y, int width, int height, int color) {
        panels.add(new Panel(x, y, width, height, color));
    }

    ConfigButton button(int x, int y, int width, Component text, int color, Runnable action) {
        return addRenderableWidget(new ConfigButton(x, y, width, 15, text, color, action));
    }

    EditBox field(int x, int y, int width, Component label, String value, int maxLength,
                  java.util.function.Consumer<String> responder) {
        row(x, y, width, 16, INK);
        row(x + 1, y + 1, width - 2, 14, 0xFF1E1C18);
        var box = new EditBox(font, x + 4, y + 4, width - 8, 11, label);
        box.setBordered(false);
        box.setTextColor(TEXT);
        box.setMaxLength(maxLength);
        box.setValue(value);
        box.setResponder(responder);
        return addRenderableWidget(box);
    }

    private boolean paletteOpen;

    void colorPicker(String value, Consumer<String> change) {
        var button = button(96, 140, 98, value.isBlank() ? label("default_style") : Component.literal(value),
            SURFACE, () -> {
                paletteOpen = !paletteOpen;
                redraw();
            });
        button.swatch = colorValue(value);
        if (!paletteOpen) return;
        int x = 96;
        for (var color : net.minecraft.ChatFormatting.values()) {
            var rgb = color.getColor();
            if (!color.isColor() || rgb == null) continue;
            var name = Component.literal(color.getName());
            button(x, 159, 13, Component.empty(), 0xFF000000 | rgb, () -> {
                change.accept(color.getName());
                paletteOpen = false;
                redraw();
            }).describe(name);
            x += 14;
        }
        button(321, 159, 18, Component.literal("×"), METAL, () -> {
            change.accept("");
            paletteOpen = false;
            redraw();
        }).describe(label("default_style"));
        field(342, 159, 70, label("color"), value, 32, input -> {
            change.accept(input);
            button.swatch = colorValue(input);
            button.setMessage(input.isBlank() ? label("default_style") : Component.literal(input));
        }).setHint(Component.literal("#RRGGBB"));
    }

    private int colorValue(String value) {
        return net.minecraft.network.chat.TextColor.parseColor(value.trim()).result()
            .map(color -> 0xFF000000 | color.getValue()).orElse(TEXT);
    }

    void heading(Component title, Component subtitle) {
        caption(title, 97, 37, 317, TEXT);
        caption(subtitle, 97, 53, 317, MUTED);
        row(97, 66, 318, 1, RULE);
    }

    void footerNote(Component note) {
        if (!serverPage(page) && feedback.getString().isEmpty()) caption(note, 9, 257, 305, INK);
    }

    void notice(int top, Component title, Component description) {
        row(left, top, right - left, 31, 0xFF322B20);
        row(left, top, 2, 31, AMBER);
        caption(title, left + 7, top + 4, right - left - 14, AMBER);
        caption(description, left + 7, top + 17, right - left - 14, TEXT);
    }

    MetalButton card(int x, int y, int width, int height, Component title, Runnable action) {
        row(x, y, width, height, CARD);
        return addRenderableWidget(new ConfigButton(x, y, width, height, title, CARD, action, false));
    }

    void back(Runnable action) {
        button(375, footer(), 47, label("back"), METAL, action);
    }

    void actions(Component apply, Runnable action, boolean enabled) {
        button(326, footer(), 46, label("cancel"), METAL, this::onClose);
        button(375, footer(), 47, apply, AMBER, action).active = enabled;
    }

    private static int overviewMaxOffset() {
        return Math.max(0, Page.values().length / 2 - 4);
    }

    private void overview() {
        heading(label("overview"), label("overview_hint"));
        var session = ClientSession.current();
        if (session != null) button(298, 33, 118, label("history.title"), METAL, () -> {
            //noinspection resource
            game().setScreen(new ConfigHistoryScreen(this, parent, session));
        });
        Page[] pages = Page.values();
        int first = 1 + overviewOffset * 2;
        for (int i = first; i < Math.min(first + 8, pages.length); i++) {
            Page target = pages[i];
            int px = left + (i - first) % 2 * 158;
            int py = body + (i - first) / 2 * 43;
            card(px, py, 154, 39, label(target.key), () -> select(target));
            caption(label(target.key), px + 7, py + 5, 130, TEXT);
            caption(Component.literal("›"), px + 140, py + 5, 9, AMBER);
            caption(label(target.key + "_summary"), px + 7, py + 17, 140, MUTED);
            String source = target.key + "_source";
            if (target == Page.GENERATION && remote != null || serverPage(target)) {
                source = switch (target) {
                    case GENERATION, CLAIM, RUN -> "remote_source";
                    case COMPATIBILITY -> "admin.mixed";
                    default -> "admin.op3";
                };
            }
            caption(label(source), px + 7, py + 28, 140, AMBER);
        }
        int thumb = 168 * 4 / (overviewMaxOffset() + 4);
        int offset = overviewMaxOffset() == 0 ? 0 : (168 - thumb) * overviewOffset / overviewMaxOffset();
        row(412, body, 4, 168, INK);
        row(413, body + offset, 3, thumb, METAL);
        footerNote(label(settings == null ? "config_path" : "admin.overview"));
        back(this::onClose);
    }

    private void compatibility() {
        if (signalSettings) {
            renderSignals();
            return;
        }
        heading(label("compatibility"), label("compatibility_hint"));
        caption(label("compatibility_client"), left + 1, 72, 160, AMBER);
        if (!compatibilityScrolled) {
            boolean available = ModernNavigationText.available();
            compatibilityRow(85, "modern_ui_navigation", available ? "modern_ui_navigation_hint"
                : ModernNavigationText.installed() ? "modern_ui_text_disabled" : "modern_ui_missing", available);
            compatibilitySwitch(92, "toggle_off", "toggle_on", ClientConfig.modernUiNavigationText(), available,
                ClientConfig::setModernUiNavigationText);
        }
        int y = compatibilityScrolled ? 85 : 120;
        var availability = NavigationSearch.availability();
        boolean auto = ClientConfig.ldlib2NavigationControls();
        boolean available = availability == NavigationSearch.Availability.AVAILABLE;
        compatibilityRow(y, "ldlib2_navigation", switch (availability) {
            case MISSING -> "ldlib2_missing";
            case UNSUPPORTED -> "ldlib2_unsupported";
            case AVAILABLE -> auto ? "ldlib2_enhanced" : "ldlib2_manual";
        }, available);
        compatibilitySwitch(y + 7, "ldlib2_vanilla", "ldlib2_auto", auto, available,
            ClientConfig::setLdlib2NavigationControls);

        caption(label("compatibility_server"), left + 1, y + 35, 160, AMBER);
        caption(editable() ? Component.literal("common.toml") : label("compatibility_server_managed"),
            350, y + 35, 56, MUTED);
        y += 48;
        compatibilityRow(y, "block_disassembly", "block_disassembly_hint", true);
        button(settings == null ? 318 : 286, y + 7, settings == null ? 81 : 70, label(settingsReady() ? blockSummonedTrainDisassembly ? "toggle_on" : "toggle_off"
            : "compatibility_unreadable"), settingsReady() && blockSummonedTrainDisassembly ? AMBER : METAL, () -> {
                blockSummonedTrainDisassembly = !blockSummonedTrainDisassembly;
                redraw();
            }).active = settingsReady();
        if (settings != null) button(360, y + 7, 42, label("apply"), AMBER, () ->
            settings.save("compatibility", Map.of("temporaryTrain.allowStandardStationDisassembly",
                Boolean.toString(!blockSummonedTrainDisassembly)))).active = canApplySettings();
        y += 35;
        compatibilityRow(y, "station_mode", "station_mode_hint", true);
        button(settings == null ? 318 : 286, y + 7, settings == null ? 81 : 70, label(settingsReady() ? "station_mode_" + stationMode.name()
            : "compatibility_unreadable"), METAL, () -> {
                var modes = Config.StationMode.values();
                stationMode = modes[(stationMode.ordinal() + 1) % modes.length];
                redraw();
            }).active = settingsReady();
        if (settings != null) button(360, y + 7, 42, label("apply"), AMBER, () ->
            settings.save("stationGeneration", Map.of("stationGeneration.mode", stationMode.name()))).active = canApplySettings();
        if (compatibilityScrolled) {
            compatibilityRow(y + 35, "signals", "signals_summary", true);
            button(318, y + 42, 81, label("signals_open"), AMBER, this::openSignals);
        }
        row(412, 72, 4, 168, INK);
        row(413, compatibilityScrolled ? 96 : 72, 3, 144, METAL);
        footerNote(label("compatibility_immediate"));
        if (editable()) {
            button(325, footer(), 47, label("back"), METAL, () -> select(Page.OVERVIEW));
            button(375, footer(), 47, label("apply"), AMBER, this::saveCompatibility);
        } else back(() -> select(Page.OVERVIEW));
    }

    private void compatibilityRow(int y, String title, String hint, boolean available) {
        row(left, y, 311, 31, CARD);
        int width = settings != null && (title.equals("block_disassembly") || title.equals("station_mode")) ? 179 : 210;
        caption(label(title), left + 7, y + 4, width, TEXT);
        caption(label(hint), left + 7, y + 17, width, available ? MUTED : 0xFFD9A090);
    }

    private void compatibilitySwitch(int y, String off, String on, boolean enabled, boolean available,
                                     Consumer<Boolean> change) {
        for (int index = 0; index < 2; index++) {
            boolean target = index == 1;
            button(318 + index * 41, y, 40, label(target ? on : off),
                available && enabled == target ? AMBER : METAL, () -> {
                    change.accept(target);
                    redraw();
                }).active = available;
        }
    }

    private void openSignals() {
        signals.clear();
        if (editable()) {
            for (var option : Config.Signal.values()) if (option.enabled()) signals.add(option);
        }
        waitSeconds = editable() ? Integer.toString(Config.maxWaitSeconds()) : "";
        signalsScrolled = false;
        signalSettings = true;
        reloadSettings();
        message(Component.empty());
    }

    private void renderSignals() {
        boolean local = settingsReady();
        heading(label("signals_title"), label(local ? "signals_hint" : "readonly_hint"));
        int y = 72;
        var waitTitle = Component.translatable(Config.WAIT_KEY);
        for (var option : Config.Signal.values()) {
            if (option == Config.Signal.SPAWN && signalsScrolled) continue;
            if (option == Config.Signal.PASSING) {
                row(left, y, 311, 35, CARD);
                caption(waitTitle, left + 7, y + 3, 210, TEXT);
                caption(Component.translatable(Config.WAIT_KEY + ".tooltip"), left + 7, y + 14, 210, MUTED);
                caption(Component.translatable("skyrail_on_call.config_screen.wait_range",
                    Config.DEFAULT_WAIT, Config.MIN_WAIT, Config.MAX_WAIT), left + 7, y + 25, 210, AMBER);
                if (local) {
                    field(318, y + 9, 63, waitTitle, waitSeconds, 6, value -> waitSeconds = value)
                        .setFilter(value -> value.chars().allMatch(Character::isDigit));
                    caption(label("seconds"), 391, y + 13, 15, TEXT);
                } else {
                    caption(label("compatibility_unreadable"), 318, y + 13, 81, MUTED);
                }
                if (!signalsScrolled) break;
                y += 38;
            }
            boolean enabled = signals.contains(option);
            row(left, y, 311, 30, CARD);
            caption(Component.translatable(option.translation), left + 7, y + 4, 210, TEXT);
            caption(Component.translatable(option.translation + ".tooltip"), left + 7, y + 17, 210, MUTED);
            button(318, y + 7, 81, label(local ? enabled ? "toggle_on" : "toggle_off" : "compatibility_unreadable"),
                local && enabled ? AMBER : METAL, () -> {
                    if (!signals.remove(option)) signals.add(option);
                    message(Component.empty());
                }).active = local;
            y += 33;
        }
        row(412, 72, 4, 167, INK);
        row(413, signalsScrolled ? 100 : 72, 3, 138, METAL);
        footerNote(label("run_source"));
        if (!local) {
            back(this::onClose);
            return;
        }
        button(241, footer(), 78, label("performance.reset"), METAL, () -> {
            signals.addAll(java.util.EnumSet.allOf(Config.Signal.class));
            waitSeconds = Integer.toString(Config.DEFAULT_WAIT);
            message(Component.empty());
        });
        button(324, footer(), 47, label("back"), METAL, this::onClose);
        button(375, footer(), 47, label("apply"), AMBER, () -> {
            int seconds = waitSeconds.isEmpty() ? 0 : Integer.parseInt(waitSeconds);
            if (seconds < Config.MIN_WAIT || seconds > Config.MAX_WAIT) {
                message(Component.translatable("skyrail_on_call.config_screen.performance.invalid",
                    waitTitle, Config.MIN_WAIT, Config.MAX_WAIT));
                return;
            }
            if (settings != null) {
                var values = new LinkedHashMap<String, String>();
                for (var option : Config.Signal.values())
                    values.put("signals." + option.key, Boolean.toString(signals.contains(option)));
                values.put("signals.maxWaitSeconds", Integer.toString(seconds));
                settings.save("signals", values);
                return;
            }
            var draft = signals.clone();
            saveCommon(() -> Config.saveSignals(draft, seconds));
        }).active = canApplySettings();
    }

    private void saveCompatibility() {
        if (!editable()) return;
        var mode = stationMode;
        boolean block = blockSummonedTrainDisassembly;
        saveCommon(() -> Config.saveCompatibility(mode, block));
    }

    @Override
    public boolean isPauseScreen() {
        return !savingLocal;
    }

    void saveCommon(Supplier<CompletableFuture<Void>> change) {
        if (!editable() || savingLocal) return;
        savingLocal = true;
        message(label("remote_saving"));
        //noinspection resource
        var minecraft = game();
        var server = minecraft.getSingleplayerServer();
        Runnable save = () -> {
            try {
                change.get().whenCompleteAsync((ignored, failure) -> localSaveFinished(failure), minecraft);
            } catch (RuntimeException error) {
                minecraft.execute(() -> localSaveFinished(error));
            }
        };
        if (server != null) server.execute(save);
        else save.run();
    }

    private void localSaveFinished(Throwable failure) {
        savingLocal = false;
        var status = failure == null ? "saved" : switch (
            com.xkmxz.skyrail_on_call.server.config.ConfigPayload.failureResult(failure)) {
            case BUSY -> "admin.busy";
            case CONFLICT -> "remote_conflict";
            case ROLLBACK_FAILED -> "admin.rollback";
            default -> "save_failed";
        };
        message(label(status));
    }

    private void run() {
        heading(label("run"), label(settingsReady() ? "run_hint" : "readonly_hint"));
        int y = body;
        if (!runScrolled) {
            setting(y, 31, "timeout", "seconds", timeout, value -> timeout = value);
            y += 45;
        }
        setting(y, 31, "speed", "blocks_per_second", speed, value -> speed = value);
        setting(y + 45, 31, "stop", "seconds", stop, value -> stop = value);
        setting(y + 90, 31, "physics_speed", "blocks_per_second", label("physics_speed_hint"),
            physicsSpeed, value -> physicsSpeed = value);
        if (runScrolled) {
            setting(y + 135, 31, "delete_cooldown", "seconds", deleteCooldown, value -> deleteCooldown = value);
        }
        row(412, body, 4, 166, INK);
        row(413, body + (runScrolled ? 34 : 0), 3, 132, METAL);
        commonActions();
    }
    private void claim() {
        heading(label("claim"), label("claim_hint"));
        setting(73, 36, "limit", "trains", limit, value -> limit = value);
        claimItemSetting();
        setting(154, 36, "cost_count", "items", cost, value -> cost = value);
        if (settingsReady()) {
            row(left, 201, right - left, 31, 0xFF322B20);
            row(left, 201, 2, 31, AMBER);
            caption(label("claim_cost"), left + 7, 205, right - left - 14, AMBER);
        } else if (settings == null) notice(201, label("unavailable_values"), label("server_hint"));
        commonActions();
    }

    private void claimItemSetting() {
        row(left, 114, right - left, 36, CARD);
        caption(label("cost_item"), left + 7, 120, 167, TEXT);
        caption(label("cost_item_hint"), left + 7, 135, 167, MUTED);
        if (!settingsReady()) {
            button(293, 124, 91, Component.literal("—"), CARD, () -> {}).active = false;
            return;
        }
        itemPicker(293, 124, 91, item, value -> item = value);
    }

    @SuppressWarnings("resource")
    void itemPicker(int x, int y, int width, String value, java.util.function.Consumer<String> change) {
        var id = ResourceLocation.tryParse(value);
        var selected = id == null ? ItemStack.EMPTY : BuiltInRegistries.ITEM.get(id).getDefaultInstance();
        var choice = button(x, y, width, selected.isEmpty() ? label("pick_item") : selected.getHoverName(),
            BRONZE, () -> game().setScreen(new ClaimItemPickerScreen(this, id, page.key, picked -> {
                change.accept(picked.toString());
                feedback = Component.empty();
            })));
        choice.describe(label("pick_item"));
        choice.icon = selected;
    }

    private void setting(int py, int height, String key, String unit, String value, Consumer<String> change) {
        setting(py, height, key, unit, label(unit == null ? key + "_hint" : key + "_unit"), value, change);
    }

    private void setting(int py, int height, String key, String unit, Component hint, String value,
                         Consumer<String> change) {
        int fieldY = py + (height - 16) / 2;
        int inset = page == Page.RUN ? 8 : 0;
        row(left, py, right - left - inset, height, CARD);
        caption(label(key), left + 7, py + 6, 185 - inset, TEXT);
        caption(hint, left + 7, fieldY + 11, 185 - inset, MUTED);
        if (settingsReady()) field(293 - inset, fieldY, 91, label(key), value, 128, change);
        else button(293 - inset, fieldY, 91, Component.literal("—"), CARD, () -> {}).active = false;
        if (unit != null) caption(label(unit), 388 - inset, fieldY + 4, 29, MUTED);
    }

    private void commonActions() {
        footerNote(label(settingsReady() ? "run_source" : "config_path"));
        actions(label("apply"), this::save, canApplySettings());
    }

    private void save() {
        if (settings != null) {
            if (page == Page.RUN) {
                settings.save("temporaryTrain", Map.of(
                    "temporaryTrain.emptyTimeoutSeconds", timeout,
                    "temporaryTrain.maxCruiseSpeed", speed,
                    "temporaryTrain.maxPhysicsCruiseSpeed", physicsSpeed,
                    "temporaryTrain.stationStopSeconds", stop,
                    "temporaryTrain.deleteCooldownSeconds", deleteCooldown));
            } else if (page == Page.CLAIM) {
                settings.save("trainClaims", Map.of("trainClaims.maxPerPlayer", limit,
                    "trainClaims.costItem", item, "trainClaims.costCount", cost));
            }
            return;
        }
        if (!editable()) return;
        try {
            int empty = Integer.parseInt(timeout);
            double max = Double.parseDouble(speed);
            double maxPhysics = Double.parseDouble(physicsSpeed);
            int dwell = Integer.parseInt(stop);
            int cooldown = Integer.parseInt(deleteCooldown);
            int cap = Integer.parseInt(limit);
            int count = Integer.parseInt(cost);
            ResourceLocation resource = ResourceLocation.tryParse(item);
            if (empty < 1 || !Config.validCruiseSpeed(max) || !Config.validCruiseSpeed(maxPhysics)
                || dwell < 1 || dwell > Config.MAX_STATION_STOP_SECONDS || cap < 0 || count < 1
                || cooldown < 1 || cooldown > Config.MAX_DELETE_COOLDOWN_SECONDS
                || resource == null || !BuiltInRegistries.ITEM.containsKey(resource)
                || resource.equals(ResourceLocation.withDefaultNamespace("air"))) {
                message(label("invalid_values"));
                return;
            }
            var next = new Config.Settings(empty, max, maxPhysics, dwell, cooldown, cap, resource, count, generationDraft(),
                Config.stationMode(), !Config.allowStandardStationDisassembly());
            saveCommon(() -> Config.save(next));
        } catch (NumberFormatException error) {
            message(label("invalid_values"));
        } catch (RuntimeException error) {
            message(label("save_failed"));
        }
    }

    private TrainGeneration generationDraft() { return new TrainGeneration(packs, groups); }

    @Override
    public void tick() {
        super.tick();
        if (settings != null) settings.tick();
        if (remote != null && remote.timedOut() && page == Page.GENERATION) redraw();
    }

    private void openGeneration() {
        if (remote != null) {
            if (!remote.ready() && remote.idle()) remote.refresh();
        } else if (editable()) refreshChoices();
    }

    private boolean generationReady() {
        return remote == null ? editable() : remote.ready();
    }

    private void generation() {
        caption(label("generation_title"), 97, 37, 317, TEXT);
        if (remote != null) {
            caption(label("remote_source"), 229, 58, 135, AMBER);
            button(369, 54, 48, label("remote_refresh"), METAL, () -> {
                remote.refresh();
                redraw();
            }).active = remote.idle();
            actions(label("apply"), () -> {
                remote.apply(generationDraft());
                redraw();
            }, remote.canApply());
            if (!remote.ready()) {
                notice(80, remote.status(), label("remote_only"));
                return;
            }
        } else actions(label("apply"), this::save, editable());
        if (!generationReady()) {
            notice(73, label("unavailable_values"), label("server_hint"));
            return;
        }
        int available = right - left;
        button(left, 54, 65, label("probability"), enableTab ? METAL : AMBER, () -> switchTab(false));
        button(164, 54, 54, label("enabled"), enableTab ? AMBER : METAL, () -> switchTab(true));
        caption(label("tree_groups"), 99, 76, 121, MUTED);
        caption(label(enableTab ? "enabled_count" : "weight_mode"), 224, 76, 62, MUTED);
        if (!enableTab) caption(label("weight"), 300, 76, 48, MUTED);
        caption(label(enableTab ? "pack_toggle" : "global_chance"), 356, 76, 61, MUTED);
        Map<String, List<String>> tree = new LinkedHashMap<>();
        choices.keySet().forEach(id -> tree.computeIfAbsent(TrainGeneration.packOf(id), key -> new ArrayList<>()).add(id));
        var missing = remote == null ? TrainTemplates.unavailableSeries() : remote.missing();
        missing.forEach(id -> tree.computeIfAbsent(TrainGeneration.packOf(id), key -> new ArrayList<>()).add(id));
        var probabilities = generationDraft().probabilities(choices.keySet());
        chances = probabilities;
        var rows = new ArrayList<TreeRow>();
        tree.forEach((pack, children) -> {
            if (enableTab || pack.isEmpty() || children.stream().anyMatch(id -> probabilities.containsKey(id) || missing.contains(id))) {
                rows.add(new TreeRow(pack, null));
                if (expanded.contains(pack)) for (String id : children) {
                    if (enableTab || probabilities.containsKey(id) || missing.contains(id)) rows.add(new TreeRow(pack, id));
                }
            }
        });

        int pageSize = 7;
        treeOffset = Math.clamp(treeOffset, 0, Math.max(0, rows.size() - pageSize));
        int last = Math.min(rows.size(), treeOffset + pageSize);
        for (int i = treeOffset; i < last; i++) {
            TreeRow entry = rows.get(i);
            int py = 88 + (i - treeOffset) * ROW;
            if (entry.id == null) packRow(entry.pack, tree.get(entry.pack).stream().filter(choices::containsKey).toList(), py);
            else groupRow(entry.id, py);
        }
        int bar = 229;
        if (probabilities.isEmpty() && rows.size() - treeOffset <= 3) {
            caption(label("empty_pool"), 116, 165, 273, AMBER);
            caption(label("enable_hint"), 116, 182, 273, MUTED);
        }
        if (enableTab) caption(label("enabled_summary", probabilities.size(), choices.size()), left, bar + 3, 187, MUTED);
        else if (!probabilities.isEmpty()) caption(label("chance_total"), 347, bar + 3, 68, AMBER);
        if (remote == null) footerNote(label(enableTab ? probabilities.isEmpty() ? "empty_pool" : "enable_footer" : "probability_footer"));
        if (!enableTab) caption(label(probabilities.isEmpty() ? "empty_pool" : "active_groups", probabilities.size()),
            left, bar + 3, available - 120, probabilities.isEmpty() ? AMBER : MUTED);
        if (rows.size() <= pageSize) return;
        button(303, bar, 18, Component.literal("▲"), METAL, () -> scrollTree(-1)).active = treeOffset > 0;
        button(324, bar, 18, Component.literal("▼"), METAL, () -> scrollTree(1)).active = last < rows.size();
    }

    private void switchTab(boolean enabled) {
        enableTab = enabled;
        treeOffset = 0;
        redraw();
    }

    private void scrollTree(int step) {
        treeOffset = Math.max(0, treeOffset + step);
        redraw();
    }

    private void packRow(String pack, List<String> ids, int py) {
        int controls = enableTab ? 132 : 199;
        var expand = button(left, py, right - left - controls - 3, Component.literal(expanded.contains(pack) ? "▾ " : "▸ ")
            .append(remote == null ? TrainTemplates.packLabel(pack) : remote.packLabel(pack)), BRONZE, () -> {
                if (!expanded.add(pack)) expanded.remove(pack);
                redraw();
            });
        if (remote == null) {
            var dependencies = ConfigLabels.packDependencies(pack);
            if (!dependencies.getSiblings().isEmpty()) expand.describe(dependencies);
        } else if (!pack.isEmpty()) expand.describe(Component.literal(pack));
        if (ids.isEmpty()) {
            caption(label("missing_series"), right - 123, py + 4, 122, AMBER);
            return;
        }
        if (enableTab) {
            long count = ids.stream().filter(id -> groups.getOrDefault(id, 0) > 0).count();
            caption(Component.literal(count + "/" + ids.size()), right - 129, py + 4, 31, MUTED);
            button(right - 96, py, 45, label("all_on"), AMBER, () -> bulk(ids, true));
            button(right - 48, py, 47, label("all_off"), METAL, () -> bulk(ids, false));
            return;
        }
        int weight = packs.getOrDefault(pack, 0);
        var mode = button(right - 199, py, 60, label(weight > 0 ? "pack_mode" : "direct_mode"),
            weight > 0 ? AMBER : METAL, () -> {
                if (remote != null) remote.edited();
                if (weight > 0) {
                    inactivePackWeights.put(pack, weight);
                    packs.remove(pack);
                } else packs.put(pack, inactivePackWeights.getOrDefault(pack, 1));
                redraw();
            });
        mode.active = !pack.isEmpty();
        mode.describe(label(weight > 0 ? "pack_mode_hint" : "direct_mode_hint"));
        if (weight > 0) weight(py, () -> packs.get(pack), value -> packs.put(pack, value));
        visibleChances.put(py, ids);
    }

    private void bulk(List<String> ids, boolean enabled) {
        if (remote != null) remote.edited();
        ids.forEach(id -> groups.put(id, Math.abs(groups.getOrDefault(id, 1)) * (enabled ? 1 : -1)));
        redraw();
    }

    @SuppressWarnings("resource")
    private void groupRow(String id, int py) {
        row(left + 7, py - 3, 1, 13, RULE);
        row(left + 7, py + 7, 8, 1, RULE);
        row(left + 16, py, right - left - 16, 18, CARD);
        var entry = remote == null ? null : remote.group(id);
        var label = entry == null ? TrainTemplates.groupLabel(id, choices.get(id)) : Component.literal(entry.name());
        caption(label, left + 22, py + 4, enableTab ? 162 : 95, TEXT);
        boolean missing = remote == null ? TrainTemplates.unavailableSeries().contains(id) : remote.missing().contains(id);
        boolean dependencies = entry == null ? !TrainTemplates.requiredMods(id).isEmpty() : !entry.dependencies().isEmpty();
        int value = groups.getOrDefault(id, -1);
        if (missing || dependencies) {
            int x = missing ? right - 100 : right - (enableTab ? 132 : 198);
            button(x, py, missing ? 99 : 60, label("dependencies"), missing ? AMBER : BRONZE,
                () -> game().setScreen(entry == null ? new SeriesDependenciesScreen(this, id)
                    : new SeriesDependenciesScreen(this, entry)));
            if (missing) return;
        } else if (!enableTab && entry != null) {
            caption(label("carriage_count", entry.carriages()), 222, py + 4, 58, MUTED);
        } else if (!enableTab) {
            var series = TrainTemplates.selection(id);
            if (series != null) {
                int min = series.formation().stream().mapToInt(CarriageRange::min).sum();
                int max = series.formation().stream().mapToInt(CarriageRange::max).sum();
                caption(label("carriage_count", min == max ? "" + min : min + "–" + max), 222, py + 4, 58, MUTED);
            }
        }
        if (enableTab) {
            button(right - 69, py, 68, label(value > 0 ? "on" : "off"), value > 0 ? AMBER : METAL,
                () -> bulk(List.of(id), value < 0)).describe(Component.literal(id));
        } else {
            weight(py, () -> groups.get(id), next -> groups.put(id, next));
            visibleChances.put(py, List.of(id));
        }
    }

    private void weight(int py, java.util.function.IntSupplier value, java.util.function.IntConsumer change) {
        button(right - 129, py, 14, Component.literal("−"), METAL, () -> {
            if (remote != null) remote.edited();
            change.accept(Math.max(1, value.getAsInt() - 1));
            redraw();
        });
        var field = field(right - 113, py, 37, label("weight"), Integer.toString(value.getAsInt()), 7, text -> {
            try {
                int weight = Integer.parseInt(text);
                if (weight < 1 || weight > TrainGeneration.MAX_WEIGHT) return;
                if (remote != null) remote.edited();
                change.accept(weight);
                chances = generationDraft().probabilities(choices.keySet());

            } catch (NumberFormatException ignored) {
                // An incomplete entry keeps the most recent valid weight.
            }
        });
        field.setFilter(text -> text.chars().allMatch(ch -> ch >= '0' && ch <= '9'));
        button(right - 74, py, 14, Component.literal("+"), METAL, () -> {
            if (remote != null) remote.edited();
            change.accept(Math.min(TrainGeneration.MAX_WEIGHT, value.getAsInt() + 1));
            redraw();
        });
    }

    private Map<String, Double> chances = Map.of();
    private final Map<Integer, List<String>> visibleChances = new LinkedHashMap<>();

    @Override
    public boolean mouseScrolled(double mx, double my, double horizontal, double vertical) {
        mx = designX(mx);
        my = designY(my);
        if (vertical != 0 && mx >= 7 && mx < 83 && my >= 27 && my < 246) {
            categoryOffset = Math.clamp(categoryOffset + (vertical > 0 ? -1 : 1), 0, categories.size() - Page.VISIBLE);
            positionCategories();
            return true;
        }
        if (vertical != 0 && page == Page.RUN && mx >= left && mx < right && my >= body && my < 240) {
            if (runScrolled != (vertical < 0)) {
                runScrolled = vertical < 0;
                redraw();
            }
            return true;
        }
        if (vertical != 0 && page == Page.PERFORMANCE && mx >= left && mx < right && my >= 91 && my < 240) {
            if (showExtra) extra.scroll(vertical > 0 ? -1 : 1);
            else performance.scroll(vertical > 0 ? -1 : 1);
            return true;
        }
        if (vertical != 0 && page == Page.COMPATIBILITY
            && mx >= left && mx < right && my >= 72 && my < 240) {
            if (signalSettings) signalsScrolled = vertical < 0;
            else compatibilityScrolled = vertical < 0;
            redraw();
            return true;
        }
        if (vertical != 0 && page == Page.OVERVIEW && mx >= left && mx < right && my >= body && my < body + 168) {
            overviewOffset = Math.clamp(overviewOffset + (vertical > 0 ? -1 : 1), 0, overviewMaxOffset());
            redraw();
            return true;
        }
        if (vertical != 0 && page == Page.GENERATION && generationReady() && mx >= left && mx <= right && my >= body && my < footer()) {
            scrollTree(vertical > 0 ? -1 : 1);
            return true;
        }
        if (vertical != 0 && page == Page.STATIONS && editable() && stationNames.scroll(mx, my, vertical > 0 ? -1 : 1)) {
            return true;
        }
        return super.mouseScrolled(mx, my, horizontal, vertical);
    }

    private void keys() {
        //noinspection resource
        Minecraft minecraft = game();
        heading(label("keys"), label("keys_hint"));
        int line = 75;
        for (String key : List.of("cruise", "station")) {
            row(left, line, right - left, 25, CARD);
            caption(Component.translatable("key.skyrail_on_call." + key), left + 7, line + 3, right - left - 59, TEXT);
            var mapping = java.util.Arrays.stream(minecraft.options.keyMappings)
                .filter(binding -> binding.getName().equals("key.skyrail_on_call." + key)).findFirst();
            int py = line;
            mapping.ifPresent(value -> {
                row(right - 46, py + 4, 38, 17, SURFACE);
                caption(value.getTranslatedKeyMessage(), right - 42, py + 8, 34, AMBER);
            });
            caption(label(key + "_hint"), left + 7, line + 14, right - left - 59, MUTED);
            line += 28;
        }
        button(left, 138, 100, label("open_keys"), AMBER,
            () -> minecraft.setScreen(new KeyBindsScreen(this, minecraft.options)));
        footerNote(label("keys_footer"));
        back(this::onClose);
    }

    @Override
    public void onFilesDrop(@Nonnull List<java.nio.file.Path> files) {
        if (page == Page.ASSETS && editable()) assets.drop(files);
    }

    @Override
    public void renderBackground(@Nonnull GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        configFrame(graphics);
        drawCategoryScroll(graphics, categoryOffset);
        for (var box : panels) graphics.fill(box.x, box.y, box.x + box.width, box.y + box.height, box.color);
        for (var line : captions) text(graphics, font, line.text, line.x, line.y, line.width, line.color);
        if (page == Page.GENERATION && remote != null && remote.ready()) {
            text(graphics, font, remote.status(), 9, 257, 305, INK);
        }
        if (page == Page.GENERATION && !enableTab && generationReady()) {
            visibleChances.forEach((py, ids) -> {
                double chance = ids.stream().mapToDouble(id -> chances.getOrDefault(id, 0d)).sum();
                text(graphics, font, Component.literal(String.format(java.util.Locale.ROOT, "%.1f%%", chance * 100)),
                    360, py + 4, 31, TEXT);
                graphics.fill(392, py + 7, 413, py + 10, INK);
                graphics.fill(392, py + 7, 392 + (int) Math.round(21 * chance), py + 10, AMBER);
            });
        }
        if (page == Page.STATIONS) stationNames.renderPreview(graphics, font);
        if (page == Page.NAMES) names.renderPreview(graphics, font);
        if (page == Page.CLAIM && settingsReady()) {
            var id = ResourceLocation.tryParse(item);
            if (id != null && BuiltInRegistries.ITEM.containsKey(id)) {
                text(graphics, font, label("claim_cost_preview", cost, BuiltInRegistries.ITEM.get(id).getDescription(), limit),
                    left + 7, 218, right - left - 14, TEXT);
            }
        }
    }

    static void configFrame(GuiGraphics graphics) {
        graphics.fill(0, 0, FRAME_WIDTH, FRAME_HEIGHT, 0xFF171511);
        graphics.fill(1, 1, 431, 272, STEEL);
        graphics.fill(1, 1, 431, 2, 0xFFE8E3D5);
        graphics.fill(1, 271, 431, 272, 0xFF716F66);
        graphics.fill(1, 22, 431, 23, 0xFF716F66);
        graphics.fill(1, 250, 431, 251, 0xFF716F66);
        configPanel(graphics, 7, 27, 76, 219, SURFACE, 0xFF827D70, INK);
        configPanel(graphics, 88, 27, 337, 219, SURFACE, 0xFF827D70, INK);
    }

    static void configPanel(GuiGraphics g, int x, int y, int width, int height, int fill, int light, int shade) {
        g.fill(x, y, x + width, y + height, INK);
        g.fill(x + 1, y + 1, x + width - 1, y + height - 1, fill);
        g.fill(x + 1, y + 1, x + width - 1, y + 2, light);
        g.fill(x + 1, y + 1, x + 2, y + height - 1, light);
        g.fill(x + 1, y + height - 2, x + width - 1, y + height - 1, shade);
        g.fill(x + width - 2, y + 1, x + width - 1, y + height - 1, shade);
    }

    static class ConfigButton extends MetalButton {
        private final boolean drawLabel;
        ItemStack icon = ItemStack.EMPTY;
        Integer swatch;

        ConfigButton(int x, int y, int width, int height, Component label, int color, Runnable action) {
            this(x, y, width, height, label, color, action, true);
        }

        ConfigButton(int x, int y, int width, int height, Component label, int color, Runnable action, boolean drawLabel) {
            super(x, y, width, height, label, color, action);
            this.drawLabel = drawLabel;
        }

        @Override
        protected void renderWidget(@Nonnull GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            int x = getX(), y = getY();
            boolean light = active && (color == AMBER || color == METAL);
            if (drawLabel) {
                int fill = active ? color : 0xFF403C33;
                configPanel(g, x, y, width, height, fill, light ? 0xFFFFE1A4 : 0xFF675F4D,
                    light ? 0xFF96713B : 0xFF292720);
                var font = net.minecraft.client.Minecraft.getInstance().font;
                boolean navigation = x == 10 && width == 66;
                int prefix = icon.isEmpty() ? 0 : 15;
                int space = width - 6 - prefix;
                int start = x + (width - Math.min((int) (font.width(styled(getMessage(), true)) * 0.88f), space) - prefix) / 2;
                if (navigation) {
                    g.fill(x + 4, y + 6, x + 6, y + 11, light ? BRONZE : AMBER);
                    start = x + 10;
                    space = width - 13;
                } else if (swatch != null) {
                    g.fill(x + 4, y + 4, x + 12, y + 12, swatch);
                    text(g, font, Component.literal("▼"), x + width - 11, y + 4, 9, TEXT);
                    start = x + 15;
                    space = width - 28;
                } else if (!icon.isEmpty()) {
                    g.pose().pushPose();
                    g.pose().translate(start, y + (height - 12) / 2f, 0);
                    g.pose().scale(0.75f, 0.75f, 1);
                    g.renderItem(icon, 0, 0);
                    g.pose().popPose();
                }
                drawText(g, font, getMessage(), start + prefix, y + (height - 7) / 2,
                    space, light ? INK : TEXT, 0.88f, true);
            }
            if (active && isHoveredOrFocused()) g.renderOutline(x, y, width, height, AMBER);
        }
    }
}
