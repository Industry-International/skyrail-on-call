package com.xkmxz.skyrail_on_call.client.screen;

import com.xkmxz.skyrail_on_call.client.network.ClientNetwork;
import com.xkmxz.skyrail_on_call.client.network.ClientSession;
import static com.xkmxz.skyrail_on_call.client.screen.ClaimGui.*;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.xkmxz.skyrail_on_call.server.menu.NavigationMenu;
import com.xkmxz.skyrail_on_call.server.menu.NavigationMenu.Action;
import com.xkmxz.skyrail_on_call.server.menu.NavigationPayload;
import com.xkmxz.skyrail_on_call.train.template.TrainTemplates;
import com.xkmxz.skyrail_on_call.train.TrackGeometry;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import javax.annotation.Nonnull;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.phys.Vec3;

final class NavigationScreen extends AbstractContainerScreen<NavigationMenu> {
    private static final int MAP_HEIGHT = 401;
    private static boolean preferDispatchLayout;
    private static final double MAP_DRAG_THRESHOLD = 6;
    private static final ResourceLocation MAP_BACKGROUND =
        ResourceLocation.fromNamespaceAndPath("skyrail_on_call", "textures/gui/navigation_background.png");
    private static final int GOLD = 0xFFF1C46D;
    private static final int MAP_INK = 0xFF303A30;
    private final ClientSession session;
    private final NavigationTracks trackCache;
    private final long opened = System.nanoTime();
    private int frames;
    private boolean confirmedFrame;
    private boolean checkedTracks;
    private boolean checkedSamples;

    private void trace(String module, String event) {
        if (session != null && menu.mode == NavigationMenu.Mode.SIGN) {
            session.debug.record(module, menu.traceId() + " elapsedUs=" + (System.nanoTime() - opened) / 1000 + " " + event);
        }
    }

    private List<List<Vec3>> sampledRoute = List.of();
    private long[] routeCurves = new long[0];
    private RouteEnds routeEnds;
    private double routeTolerance;

    private final EditBox[] axes = new EditBox[3];
    private final List<CompoundTag> stations = new ArrayList<>();
    private EditBox search;
    private EditBox rename;
    private NavigationButton primary;
    private Button call;
    private Button deleteTrain;
    private Button confirmDelete;
    private java.util.UUID deleteToken;
    private boolean deletionSubmitted;
    private int lastDeleteSeconds;
    private Button coordinateTab;
    private Button renameStation;
    private Button saveName;
    private boolean renamePage;
    private NavigationSearch enhancedSearch;
    private String searchText = "";
    private CompoundTag previous;
    private boolean coordinates;
    private boolean mapPressed;
    private boolean dragging;
    private double mapPressX;
    private double mapPressY;
    private boolean fitted;
    private double centerX;
    private double centerZ;
    private double scale = 0.25;
    private float guiScale = 1;
    private float guiX;
    private float guiY;
    private Component localFeedback;
    private Component viaStation;
    private int mapTicks;
    private enum View { OVERVIEW, SELECT, PICKUP, JOURNEY, GENERATION }
    private View view = View.OVERVIEW;
    private CompoundTag pickupCandidate;
    private CompoundTag appliedRoute;
    private NavigationButton openPickup;
    private final List<NavigationButton> trainRows = new ArrayList<>();
    private final List<NavigationButton> sourceTabs = new ArrayList<>();
    private EditBox trainSearch;
    private String trainSearchText = "";
    private int trainSearchDelay;
    private NavigationButton refreshTrains;
    private NavigationButton spawnPreview;
    private NavigationButton previousTrain;
    private NavigationButton nextTrain;
    private Integer generationVersion;
    private CompoundTag destinationCandidate;
    private BlockPos mapCoordinates;
    private int pendingMapRequest;
    private boolean mapDirty;
    private int checkRequest;
    private int checkDelay;
    private boolean inspecting;
    private boolean confirmDiscard;
    private NavigationButton pickupTab;
    private NavigationButton destinationTab;
    private NavigationButton mapBack;

    private boolean selecting() { return view == View.SELECT || view == View.PICKUP; }

    private void changeSource(int source) {
        if (source == menu.snapshot().getInt("TrainSource")) return;
        if (trainSearch != null) {
            trainSearch.setValue("");
        }
        trainSearchDelay = 0;
        selectSource(source);
    }

    private void filterTrains() {
        trainSearchDelay = 0;
        var data = new CompoundTag();
        data.putString("Query", trainSearch == null ? "" : trainSearch.getValue());
        send(Action.FILTER_TRAINS, data);
    }

    private void chooseTrain(int index) {
        var rows = menu.snapshot().getList("TrainRows", 10);
        if (index >= rows.size()) return;
        var data = new CompoundTag();
        data.putUUID("Train", rows.getCompound(index).getUUID("Train"));
        send(rows.getCompound(index).getBoolean("Journey") ? Action.VIEW_TRIP : Action.SELECT_TRAIN, data);
    }

    private void selectSource(int source) {
        var data = new CompoundTag();
        data.putInt("Source", source);
        send(Action.SOURCE, data);
    }

    private void pageTrains(boolean previous) {
        if (trainSearchDelay > 0) {
            filterTrains();
            return;
        }
        var data = new CompoundTag();
        data.putBoolean("Previous", previous);
        send(Action.TRAIN_PAGE, data);
    }
    private NavigationButton openMap;
    private NavigationButton dispatchTrain;

    private boolean registry() {
        return menu.mode == NavigationMenu.Mode.PERSONAL || menu.mode == NavigationMenu.Mode.ADMIN;
    }

    private boolean overview() { return registry() && view == View.OVERVIEW; }

    private boolean mapDetail() { return registry() && !overview(); }

    private void show(View next) {
        if (overview() && (next == View.PICKUP || next == View.SELECT)) {
            var state = menu.snapshot();
            pickupCandidate = state.contains("Pickup") ? state.getCompound("Pickup").copy() : null;
            destinationCandidate = appliedRoute != null && appliedRoute.contains("Selected")
                ? appliedRoute.getCompound("Selected").copy() : null;
            mapCoordinates = appliedRoute != null && appliedRoute.contains("Revision")
                ? BlockPos.of(appliedRoute.getLong("Target")) : null;
            mapDirty = false;
            checkDelay = 0;
            checkRequest = state.getCompound("MapCheck").getInt("Request");
            confirmDiscard = false;
        }
        view = next;
        coordinates = false;
        localFeedback = null;
        if (!selecting()) searchText = "";
        rebuildWidgets();
        if (mapDetail()) fitDetail();
    }

    private static boolean samePreview(CompoundTag applied, CompoundTag live) {
        if (applied == null || !live.getBoolean("Ready") || !same(applied.getCompound("Pickup"), live.getCompound("Pickup"))) return false;
        if (applied.contains("Selected")) return live.contains("Selected")
            && same(applied.getCompound("Selected"), live.getCompound("Selected"));
        return applied.contains("Revision") && live.contains("Revision")
            && applied.getInt("Revision") == live.getInt("Revision")
            && applied.getLong("Target") == live.getLong("Target");
    }

    private void applyMap() {
        if (pendingMapRequest != 0 || coordinates && !captureCoordinates()) return;
        if (pickupCandidate == null && destinationCandidate == null && mapCoordinates == null) return;
        var data = mapSelection();
        pendingMapRequest = menu.snapshot().getInt("MapRequest") + 1;
        data.putInt("Request", pendingMapRequest);
        localFeedback = null;
        send(Action.APPLY_MAP, data);
        updateControls();
    }

    private CompoundTag mapSelection() {
        var data = new CompoundTag();
        if (pickupCandidate != null) data.put("Pickup", pickupCandidate);
        if (destinationCandidate != null) data.put("Destination", destinationCandidate);
        if (mapCoordinates != null) data.putLong("Coordinates", mapCoordinates.asLong());
        return data;
    }

    private void returnToOverview() {
        if (inspecting) {
            send(Action.CLOSE_TRIP);
            return;
        }
        if (menu.opensJourney()) {
            send(Action.BACK);
            return;
        }
        if (pendingMapRequest != 0) return;
        if (selecting() && mapDirty && !confirmDiscard) {
            confirmDiscard = true;
            updateControls();
            return;
        }
        if (view == View.GENERATION) {
            var state = menu.snapshot();
            if (samePreview(appliedRoute, state)) generationVersion = state.getInt("PreviewVersion");
        }
        show(View.OVERVIEW);
    }

    private void previewGeneration() {
        var state = menu.snapshot();
        if (!state.getBoolean("Active") && state.getInt("TrainSource") == 2 && samePreview(appliedRoute, state)) show(View.GENERATION);
    }

    private void dispatchAppliedRoute() {
        var state = menu.snapshot();
        if (!samePreview(appliedRoute, state) || state.getBoolean("Active")) return;
        int version = state.getInt("PreviewVersion");
        if (state.getInt("TrainSource") == 2 && !Integer.valueOf(version).equals(generationVersion)) {
            previewGeneration();
            return;
        }
        var data = new CompoundTag();
        data.putInt("PreviewVersion", version);
        send(Action.START, data);
    }

    NavigationScreen(NavigationMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        session = ClientSession.current();
        trackCache = session == null ? new NavigationTracks() : session.tracks;
        if (menu.mode == NavigationMenu.Mode.SIGN) {
            menu.restoreSign(session);
            menu.tracePackets(event -> trace("network", event));
            trace("gui", "OPEN cache=" + (menu.snapshot().contains("Stations") ? "HIT" : "MISS"));
        }
        if (menu.opensJourney()) view = View.JOURNEY;
    }

    private boolean dispatchLayout() {
        return menu.mode == NavigationMenu.Mode.SIGN && preferDispatchLayout;
    }

    @Override
    protected void init() {
        boolean dispatch = dispatchLayout();
        boolean dialog = renamePage || deleteToken != null;
        imageWidth = dialog ? 460 : overview() ? 824 : 864;
        imageHeight = dialog ? 272 : overview() ? 548 : mapDetail() ? 708 : dispatch ? 664 : 546;
        NavigationMapCache.get().update(minecraft);
        super.init();
        guiScale = Math.min(Math.max(1, width - 12f) / imageWidth, Math.max(1, height - 12f) / imageHeight);
        guiX = (width - guiScale * imageWidth) / 2;
        guiY = (height - guiScale * imageHeight) / 2;
        leftPos = 0;
        topPos = 0;
        mapPressed = false;
        dragging = false;
        if (enhancedSearch != null) enhancedSearch.remove();
        enhancedSearch = null;
        if (overview()) {
            boolean admin = menu.mode == NavigationMenu.Mode.ADMIN;
            openPickup = button(648, 120, 94, 28, "map_select", METAL, () -> show(View.PICKUP));
            openMap = button(648, 174, 94, 28, "map_select", METAL, () -> show(View.SELECT));
            sourceTabs.clear();
            trainRows.clear();
            if (admin) {
                sourceTabs.add(button(29, 110, 122, 30, "claimed_source", METAL, () -> changeSource(0)));
                sourceTabs.add(button(155, 110, 122, 30, "existing_train", METAL, () -> changeSource(1)));
                sourceTabs.add(button(281, 110, 124, 30, "new_train", METAL, () -> changeSource(2)));
                trainSearch = edit(28, 153, 280, 33, "train_search", 64);
                trainSearch.setValue(trainSearchText);
                trainSearch.setResponder(value -> {
                    trainSearchText = value;
                    trainSearchDelay = 5;
                });
                refreshTrains = button(316, 153, 90, 33, "refresh_trains", METAL, this::filterTrains);
                spawnPreview = button(281, 289, 112, 30, "generation_preview", METAL, () -> {
                    if (menu.snapshot().getBoolean("AwaitingTrain")) show(View.JOURNEY);
                    else previewGeneration();
                });
            } else refreshTrains = button(29, 202, 115, 28, "refresh_list", METAL, this::filterTrains);
            for (int i = 0; i < (admin ? 3 : 2); i++) {
                int row = i;
                var widget = button(29, (admin ? 222 : 109) + i * (admin ? 39 : 65),
                    377, admin ? 35 : 57, "", METAL, () -> chooseTrain(row));
                widget.trainRow = row;
                trainRows.add(widget);
            }
            previousTrain = button(29, admin ? 342 : 241, 38, 25, "<", METAL, () -> pageTrains(true));
            nextTrain = button(73, admin ? 342 : 241, 38, 25, ">", METAL, () -> pageTrains(false));
            dispatchTrain = button(610, 478, 195, 38, "personal_dispatch", AMBER, this::dispatchAppliedRoute);
            button(734, 10, 72, 27, "back", METAL, () -> send(Action.BACK));
            updateControls();
            return;
        }
        if (deleteToken != null) {
            button(20, 221, 76, 30, "rename_cancel", METAL, () -> finishDeletion(false));
            confirmDelete = button(324, 221, 116, 30, "delete_confirm", RED, () -> finishDeletion(true));
            confirmDelete.active = !deletionSubmitted;
            return;
        }
        if (renamePage) {
            initRenamePage();
            return;
        }
        if (mapDetail()) {
            initMapDetail();
            return;
        }
        enhancedSearch = minecraft == null || minecraft.player == null ? null
            : NavigationSearch.create(this, minecraft.player, imageWidth, imageHeight,
                34, 95, 174, caption("search"), searchText, this::updateSearch);
        search = enhancedSearch == null ? edit(34, 95, 174, 32, "search", 64) : null;
        if (search != null) {
            search.setValue(searchText);
            search.setResponder(this::updateSearch);
        } else addWidget(enhancedSearch);
        primary = dispatch ? button(674, 552, 154, 31, "start", AMBER, this::primary)
            : button(620, 425, 208, 40, "start", AMBER, this::primary);
        call = dispatch ? button(548, 552, 116, 31, "call", METAL, () -> send(Action.CALL))
            : button(620, 381, 208, 27, "call", METAL, () -> send(Action.CALL));
        renameStation = dispatch ? button(166, 552, 128, 31, "rename", METAL, () -> showRenamePage(true))
            : button(620, 311, 208, 31, "rename", METAL, () -> showRenamePage(true));
        if (menu.mode == NavigationMenu.Mode.SIGN) {
            lastDeleteSeconds = -1;
            deleteTrain = button(dispatch ? 36 : 620, dispatch ? 552 : 348, dispatch ? 122 : 208,
                dispatch ? 31 : 27, "delete_train", RED, () -> send(Action.DELETE_NEAREST));
            deleteTrain.setTooltip(net.minecraft.client.gui.components.Tooltip.create(caption("delete_hint")));
            button(650, 25, 130, 32, dispatch ? "standard_layout" : "dispatch_layout", METAL, () -> {
                preferDispatchLayout = !preferDispatchLayout;
                rebuildWidgets();
            });
        }
        button(20, dispatch ? 618 : 500, 55, 30, "back", METAL, () -> {
            if (menu.mode == NavigationMenu.Mode.SIGN) onClose();
            else if (registry()) returnToOverview();
            else send(Action.BACK);
        });
        int mapRight = mapX() + mapWidth();
        button(mapRight - 57, 422, 46, 28, "fit", WELL, () -> fit(menu.snapshot()));
        button(mapRight - 51, 352, 34, 30, "+", WELL, () -> zoom(1.35, mapX() + mapWidth() / 2d, mapY() + MAP_HEIGHT / 2d));
        button(mapRight - 51, 383, 34, 30, "−", WELL, () -> zoom(1 / 1.35, mapX() + mapWidth() / 2d, mapY() + MAP_HEIGHT / 2d));
        stations(menu.snapshot());
        if (menu.mode == NavigationMenu.Mode.SIGN && previous == null && menu.snapshot().contains("Center")) {
            previous = menu.snapshot();
            fit(previous);
            updateMap(previous);
            mapTicks = 1;
        }
        updateControls();
    }

    private void initMapDetail() {
        mapBack = button(756, 24, 74, 29, selecting() ? "map_cancel" : "back", METAL, this::returnToOverview);
        button(793, 394, 34, 29, "+", WELL, () -> zoom(1.35, 432, 322.5));
        button(793, 424, 34, 29, "−", WELL, () -> zoom(1 / 1.35, 432, 322.5));
        button(715, 459, 112, 28, view == View.JOURNEY ? "locate_train" : view == View.GENERATION ? "locate_spawn" : "locate", WELL, this::fitDetail);
        if (selecting()) {
            search = edit(20, 80, 166, 31, "search", 64);
            search.setValue(searchText);
            search.setResponder(this::updateSearch);
            pickupTab = button(198, 80, 73, 31, "boarding_station", METAL, () -> switchStationRole(View.PICKUP));
            destinationTab = button(277, 80, 73, 31, "destination_station", METAL, () -> switchStationRole(View.SELECT));
            coordinateTab = button(742, 80, 102, 31, "coordinates", METAL, () -> {
                if (coordinates && !captureCoordinates()) return;
                coordinates = !coordinates;
                updateControls();
            });
            var player = minecraft == null ? null : minecraft.player;
            var point = mapCoordinates != null ? mapCoordinates : player == null ? BlockPos.ZERO : player.blockPosition();
            int[] values = {point.getX(), point.getY(), point.getZ()};
            for (int i = 0; i < axes.length; i++) {
                axes[i] = edit(367 + i * 76, 80, 72, 31, new String[]{"X", "Y", "Z"}[i], 9);
                axes[i].setFilter(value -> value.matches("-?[0-9]{0,8}"));
                axes[i].setValue(Integer.toString(values[i]));
                axes[i].setResponder(value -> dirtyMap());
            }
            primary = button(671, 588, 156, 34, "map_apply", AMBER, this::applyMap);
        } else {
            primary = view == View.GENERATION
                ? button(671, 588, 156, 34, "return_dispatch", AMBER, this::returnToOverview)
                : button(671, 588, 156, 34, "cancel", METAL, () -> send(Action.CANCEL));
        }
        stations(menu.snapshot());
        updateControls();
    }

    private void switchStationRole(View role) {
        if (view == role || coordinates && !captureCoordinates()) return;
        coordinates = false;
        view = role;
        updateControls();
    }

    private void dirtyMap() {
        mapDirty = true;
        checkRequest++;
        checkDelay = 5;
        confirmDiscard = false;
        localFeedback = null;
        updateControls();
    }

    private boolean captureCoordinates() {
        try {
            int x = Integer.parseInt(axes[0].getValue());
            int y = Integer.parseInt(axes[1].getValue());
            int z = Integer.parseInt(axes[2].getValue());
            if (Math.abs((long) x) > 30_000_000 || Math.abs((long) z) > 30_000_000 || y < -2048 || y > 2047) {
                throw new NumberFormatException();
            }
            var point = new BlockPos(x, y, z);
            if (!point.equals(mapCoordinates) || destinationCandidate != null) {
                mapCoordinates = point;
                destinationCandidate = null;
                dirtyMap();
            }
            return true;
        } catch (NumberFormatException ignored) {
            localFeedback = caption("invalid_coordinates");
            return false;
        }
    }

    private void fitDetail() {
        var state = visibleState();
        fit(state);
        String point = view == View.JOURNEY ? "Vehicle" : view == View.GENERATION ? "PickupTrack" : "";
        if (state.contains(point)) {
            var pos = BlockPos.of(state.getLong(point));
            centerX = pos.getX();
            centerZ = pos.getZ();
        }
    }

    private void finishDeletion(boolean confirm) {
        if (deletionSubmitted) return;
        deletionSubmitted = true;
        confirmDelete.active = false;
        var data = new CompoundTag();
        data.putUUID("Token", deleteToken);
        send(confirm ? Action.CONFIRM_DELETE : Action.CANCEL_DELETE, data);
    }

    private void initRenamePage() {
        String draft = rename == null ? "" : rename.getValue();
        rename = edit(36, 160, 388, 30, "rename_hint", 128);
        rename.setValue(draft);
        button(20, 221, 76, 30, "rename_cancel", METAL, () -> showRenamePage(false));
        saveName = button(324, 221, 116, 30, "rename_confirm", METAL, this::submitName);
        rename.setResponder(value -> updateControls());
        setInitialFocus(rename);
        updateControls();
    }

    private void showRenamePage(boolean open) {
        renamePage = open;
        rename = null;
        rebuildWidgets();
    }

    private void submitName() {
        if (!saveName.active) return;
        var data = new CompoundTag();
        data.putString("Name", rename.getValue().strip());
        send(Action.RENAME, data);
        showRenamePage(false);
    }

    @Override
    public void onClose() {
        if (deleteToken != null) finishDeletion(false);
        else if (renamePage) showRenamePage(false);
        else if (registry() && !overview()) returnToOverview();
        else if (overview()) send(Action.BACK);
        else super.onClose();
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (overview() && trainSearch != null && trainSearch.visible && getFocused() == trainSearch
            && (key == org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER || key == org.lwjgl.glfw.GLFW.GLFW_KEY_KP_ENTER)) {
            filterTrains();
            return true;
        }
        if (renamePage && (key == org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER || key == org.lwjgl.glfw.GLFW.GLFW_KEY_KP_ENTER)
            && getFocused() == rename) {
            submitName();
            return true;
        }
        return super.keyPressed(key, scanCode, modifiers);
    }

    private void updateSearch(String value) {
        searchText = value;
        stations(menu.snapshot());
    }

    private EditBox edit(int x, int y, int fieldWidth, int fieldHeight, String key, int max) {
        var field = new EditBox(font, x + 12, y + (fieldHeight - 10) / 2, fieldWidth - 20, 14, caption(key)) {
            @Override
            public void renderWidget(@Nonnull GuiGraphics g, int mouseX, int mouseY, float partial) {
                bevel(g, x, y, fieldWidth, fieldHeight, isFocused() ? 0xFF987743 : 0xFF716E5D,
                    0xFFF5EFDD, 0xFFF5EFDD, 1);
                super.renderWidget(g, mouseX, mouseY, partial);
            }

            @Override
            public boolean isMouseOver(double mouseX, double mouseY) {
                return visible && mouseX >= x && mouseX < x + fieldWidth && mouseY >= y && mouseY < y + fieldHeight;
            }

            @Override
            protected boolean clicked(double mouseX, double mouseY) {
                return active && isMouseOver(mouseX, mouseY);
            }
        };
        field.setBordered(false);
        field.setMaxLength(max);
        field.setHint(caption(key));
        field.setTextColor(0xFF565747);
        return addRenderableWidget(field);
    }

    private NavigationButton button(int x, int y, int width, int height, String key, int color, Runnable action) {
        return addRenderableWidget(new NavigationButton(x, y, width, height, caption(key), color == AMBER, action));
    }

    private final class NavigationButton extends Button {
        private boolean gold;
        private int trainRow = -1;

        private NavigationButton(int x, int y, int width, int height, Component title, boolean gold, Runnable action) {
            super(x, y, width, height, title, button -> action.run(), DEFAULT_NARRATION);
            this.gold = gold;
        }

        @Override
        protected void renderWidget(@Nonnull GuiGraphics g, int mouseX, int mouseY, float partial) {
            boolean highlighted = isHoveredOrFocused() && active;
            if (overview()) {
                if (trainRow >= 0) {
                    var rows = menu.snapshot().getList("TrainRows", 10);
                    if (trainRow < rows.size()) drawTrainRow(g, this, rows.getCompound(trainRow), highlighted);
                } else {
                    int face = !active ? 0xFF535149 : gold ? 0xFFF4CD76 : highlighted ? 0xFFE7E7E7 : 0xFFC4C4C4;
                    bevel(g, getX(), getY(), getWidth(), getHeight(), 0xFF191A17, face,
                        gold ? 0xFFFFE0A0 : 0xFFEAEAEA, 2);
                    int inset = Math.max(5, (getWidth() - Math.round(font.width(getMessage()) * 14 / 9f)) / 2);
                    label(g, getMessage(), getX() + inset, getY() + (getHeight() - 14) / 2,
                        14, getWidth() - inset - 4, active ? 0xFF1B1B19 : 0xFFD0CBBD);
                }
                return;
            }
            int face = !active ? 0xFF38352E : gold ? (highlighted ? 0xFFF1C879 : 0xFFE7BA67)
                : this == deleteTrain || this == confirmDelete ? (highlighted ? RED : 0xFF683B32)
                : (highlighted ? 0xFF555044 : 0xFF444138);
            bevel(g, getX(), getY(), getWidth(), getHeight(), gold ? 0xFF775934 : 0xFF14130F,
                face, gold && active ? 0xFFF3D491 : 0xFF676156, 2);
            String title = getMessage().getString();
            int textWidth = Math.round(font.width(title) * 14 / 9f);
            label(g, getMessage(), getX() + Math.max(5, (getWidth() - textWidth) / 2),
                getY() + (getHeight() - 14) / 2, 14, getWidth() - 10,
                !active ? 0xFFA69E8C : gold ? 0xFF171511 : 0xFFF2E9D7);
        }
    }

    static void bevel(GuiGraphics g, int x, int y, int width, int height, int border, int face, int top, int inset) {
        g.fill(x, y, x + width, y + height, border);
        g.fill(x + inset, y + inset, x + width - inset, y + height - inset, face);
        g.fill(x + inset, y + inset, x + width - inset, y + inset + 1, top);
    }
    private static Component caption(String key, Object... args) {
        return key.length() == 1 ? Component.literal(key) : Component.translatable("skyrail_on_call.nav." + key, args);
    }

    private Component component(CompoundTag tag, String key) {
        if (!tag.contains(key) || minecraft == null || minecraft.level == null) return Component.empty();
        var result = Component.Serializer.fromJson(tag.getString(key), minecraft.level.registryAccess());
        return result == null ? Component.empty() : result;
    }

    private void stations(CompoundTag state) {
        stations.clear();
        var query = searchText.toLowerCase(Locale.ROOT).strip();
        for (var tag : state.getList("Stations", 10)) {
            var station = (CompoundTag) tag;
            if (!station.getString("Dimension").equals(state.getString("Dimension"))) continue;
            if (query.isEmpty() || component(station, "Name").getString().toLowerCase(Locale.ROOT).contains(query)
                || BlockPos.of(station.getLong("Track")).toShortString().contains(query)) stations.add(station);
        }
        stations.sort(Comparator.comparing(station -> component(station, "Name").getString()));
    }

    private void updateControls() {
        if (deleteToken != null) return;
        var state = menu.snapshot();
        boolean active = state.getBoolean("Active");
        boolean sign = menu.mode == NavigationMenu.Mode.SIGN;
        if (overview()) {
            if (state.contains("Phase") && !state.hasUUID("Inspecting")) {
                appliedRoute = null;
                generationVersion = null;
            }
            int source = state.getInt("TrainSource");
            boolean generate = source == 2;
            boolean canPlan = !active && state.getBoolean("CanChooseStations");
            boolean ready = canPlan && samePreview(appliedRoute, state);
            openMap.active = canPlan;
            openPickup.active = canPlan;
            var rows = state.getList("TrainRows", 10);
            for (int i = 0; i < trainRows.size(); i++) {
                var row = trainRows.get(i);
                row.visible = !generate && i < rows.size();
                var info = rows.getCompound(i);
                row.active = row.visible && (info.getBoolean("Journey") || !active && !info.getBoolean("Running"));
                if (row.visible) row.setMessage(component(rows.getCompound(i), "Name"));
            }
            for (int i = 0; i < sourceTabs.size(); i++) {
                var tab = sourceTabs.get(i);
                tab.gold = i == source;
                tab.active = true;
            }
            if (menu.mode == NavigationMenu.Mode.ADMIN) {
                trainSearch.visible = refreshTrains.visible = !generate;
                trainSearch.setHint(caption(source == 1 ? "temporary_search" : "train_search"));
                if (generate) trainSearch.setFocused(false);
                spawnPreview.visible = generate;
                boolean waiting = state.getBoolean("AwaitingTrain");
                spawnPreview.setMessage(caption(waiting ? "view_trip" : "generation_preview"));
                spawnPreview.active = ready || waiting;
            } else refreshTrains.visible = rows.isEmpty();
            int page = state.getInt("TrainPage");
            int lastPage = state.getInt("LastTrainPage");
            previousTrain.visible = nextTrain.visible = !generate && lastPage > 0;
            previousTrain.active = page > 0;
            nextTrain.active = page < lastPage;
            dispatchTrain.setMessage(caption(generate && !Integer.valueOf(state.getInt("PreviewVersion")).equals(generationVersion) ? "generation_preview"
                : generate ? "summon_train" : menu.mode == NavigationMenu.Mode.ADMIN ? "dispatch_confirm" : "personal_dispatch"));
            dispatchTrain.active = ready;
            return;
        }
        if (renamePage) {
            saveName.active = !active && state.getBoolean("Rename")
                && TrainTemplates.validStationName(rename.getValue().strip());
            return;
        }
        if (mapDetail()) {
            if (selecting()) {
                boolean editable = pendingMapRequest == 0 && !active && state.getBoolean("CanChooseStations");
                mapBack.active = pendingMapRequest == 0;
                mapBack.setMessage(caption(confirmDiscard ? "discard_map" : "map_cancel"));
                pickupTab.gold = view == View.PICKUP;
                destinationTab.gold = view == View.SELECT;
                pickupTab.active = destinationTab.active = search.active = editable;
                coordinateTab.visible = view == View.SELECT && state.getInt("TrainSource") != 2;
                coordinateTab.active = editable;
                coordinateTab.setMessage(caption(coordinates ? "map_select" : "coordinates"));
                for (var axis : axes) {
                    axis.visible = coordinates;
                    axis.active = editable;
                }
                primary.active = editable && (coordinates || pickupCandidate != null || destinationCandidate != null || mapCoordinates != null);
            } else if (view == View.JOURNEY) primary.visible = active && !state.getBoolean("ReadOnly");
            return;
        }
        call.visible = sign && !active;
        if (sign) deleteTrain.active = false;
        if (sign && minecraft != null && minecraft.level != null && minecraft.player != null) {
            deleteTrain.visible = !active;
            long ticks = state.getLong("DeleteReadyAt") - minecraft.level.getGameTime();
            int seconds = (int) ((Math.max(0L, ticks) + 19) / 20);
            deleteTrain.active = state.contains("DeleteReadyAt") && seconds == 0 && !minecraft.player.isSpectator();
            if (seconds != lastDeleteSeconds) {
                lastDeleteSeconds = seconds;
                deleteTrain.setMessage(seconds > 0 ? caption("delete_wait", seconds)
                    : caption(dispatchLayout() ? "delete_short" : "delete_train"));
            }
        }
        renameStation.visible = sign && !active && (dispatchLayout() || !state.contains("Target"));
        renameStation.active = state.getBoolean("Rename");
        primary.setMessage(caption(active ? "cancel" : sign ? "call_to" : "start"));
        primary.gold = !active;
        primary.active = active || state.getBoolean("Ready") && state.contains("Selected");
    }

    private void primary() {
        var state = menu.snapshot();
        if (state.getBoolean("Active")) {
            send(Action.CANCEL);
        } else if (state.getBoolean("Ready") && state.contains("Selected")) {
            send(Action.START, state.getCompound("Selected"));
        }
    }

    private CompoundTag visibleState() {
        var state = menu.snapshot();
        if (view == View.JOURNEY || view == View.GENERATION) return state;
        if (selecting()) {
            var visible = state.copy();
            visible.remove("Pickup");
            visible.remove("Selected");
            visible.remove("Target");
            boolean preview = !mapDirty && samePreview(appliedRoute, state);
            var check = checkedMap(state);
            if (!preview) {
                visible.remove("Parking");
                visible.remove("RouteCurves");
            }
            if (pickupCandidate != null) visible.put("Pickup", pickupCandidate);
            if (destinationCandidate != null) {
                visible.put("Selected", destinationCandidate);
                if (preview) visible.putLong("Target", state.getLong("Target"));
            } else if (mapCoordinates != null) visible.putLong("Target", mapCoordinates.asLong());
            if (check != null && check.contains("RouteCurves")) {
                visible.putLongArray("RouteCurves", check.getLongArray("RouteCurves"));
                visible.putLong("PickupTrack", check.getLong("PickupTrack"));
                visible.putLong("Target", check.getLong("Target"));
                visible.putBoolean("Approach", state.getInt("TrainSource") != 2);
            }
            return visible;
        }
        if (overview() || state.contains("Phase") || !state.contains("Target")) return state;
        if (state.contains("Selected")) return state;
        var visible = state.copy();
        for (String key : List.of("Target", "Selected", "Ready", "Parking", "Distance", "RouteCurves", "Feedback")) visible.remove(key);
        return visible;
    }

    private void send(Action action) { send(action, new CompoundTag()); }

    private void send(Action action, CompoundTag data) {
        ClientNetwork.send(new NavigationPayload.Request(menu.containerId, action, data));
    }

    private CompoundTag checkedMap(CompoundTag state) {
        var check = state.getCompound("MapCheck");
        return mapDirty && check.contains("Request") && check.getInt("Request") == checkRequest ? check : null;
    }

    @Override
    protected void containerTick() {
        var state = menu.snapshot();
        var token = state.hasUUID("DeleteToken") ? state.getUUID("DeleteToken") : null;
        if (!java.util.Objects.equals(token, deleteToken)) {
            deleteToken = token;
            deletionSubmitted = false;
            rebuildWidgets();
        }
        if (deleteToken != null) return;
        if (view == View.JOURNEY && !inspecting && state.contains("Dimension") && !state.contains("Phase")
            && (previous == null || !previous.contains("Dimension") || previous.contains("Phase"))) {
            returnToOverview();
        }
        if (state.hasUUID("Inspecting") && overview()) {
            inspecting = true;
            show(View.JOURNEY);
        } else if (inspecting && !state.hasUUID("Inspecting")) {
            inspecting = false;
            show(View.OVERVIEW);
        }
        if (overview() && trainSearchDelay > 0 && --trainSearchDelay == 0 && state.getInt("TrainSource") != 2) {
            filterTrains();
        }
        if (selecting() && checkDelay > 0 && --checkDelay == 0 && pendingMapRequest == 0
            && (!coordinates || captureCoordinates()) && pickupCandidate != null
            && (destinationCandidate != null || mapCoordinates != null)) {
            checkDelay = 0;
            var data = mapSelection();
            data.putInt("Request", checkRequest);
            send(Action.CHECK_MAP, data);
        }
        if (pendingMapRequest != 0 && (state.getInt("MapRequest") == pendingMapRequest || state.getBoolean("Active"))) {
            pendingMapRequest = 0;
            if (!state.getBoolean("Active") && state.getBoolean("MapAccepted")) {
                appliedRoute = state.contains("Target") ? state.copy() : null;
                show(View.OVERVIEW);
            } else localFeedback = caption("map_rejected");
        }
        if (previous != state) {
            boolean stationsChanged = previous == null || previous.get("Stations") != state.get("Stations")
                || !previous.getString("Dimension").equals(state.getString("Dimension"));
            if (stationsChanged) stations(state);
            if (previous == null || !previous.getString("Dimension").equals(state.getString("Dimension"))) mapTicks = 0;
            if (registry() && state.getInt("TrainSource") == 2 && state.getBoolean("Ready")
                && (previous == null || !previous.getBoolean("Ready")
                || previous.getInt("PreviewVersion") != state.getInt("PreviewVersion"))) {
                viaStation = findViaStation(state);
            }
            if (!fitted && state.contains("Center")
                || menu.mode == NavigationMenu.Mode.SIGN && previous != null
                    && (stationsChanged || previous.getLong("Center") != state.getLong("Center"))
                || !mapDetail() && previous != null && !Arrays.equals(previous.getLongArray("RouteCurves"), state.getLongArray("RouteCurves"))) {
                if (menu.opensJourney()) fitDetail();
                else fit(state);
            }
            previous = state;
        }
        NavigationMapCache.get().update(minecraft);
        if (mapTicks++ % 20 == 0) updateMap(state);
        updateControls();
    }

    private void updateMap(CompoundTag state) {
        var level = minecraft == null ? null : minecraft.level;
        if (level == null || !level.dimension().location().toString().equals(state.getString("Dimension"))) return;
        long start = System.nanoTime();
        boolean rebuilt = trackCache.update(level);
        if (rebuilt || !checkedTracks) {
            trace("map", "geometry=" + (rebuilt ? "REBUILD" : "HIT") + " us=" + (System.nanoTime() - start) / 1000);
            checkedTracks = true;
        }
    }

    private int mapX() { return 20; }
    private int mapY() { return mapDetail() ? 122 : 81; }
    private int mapWidth() { return mapDetail() || dispatchLayout() ? 824 : 572; }
    private int px(double x) { return (int) Math.round(mapX() + mapWidth() / 2d + (x - centerX) * scale); }
    private int py(double z) { return (int) Math.round(mapY() + MAP_HEIGHT / 2d + (z - centerZ) * scale); }

    private void fit(CompoundTag state) {
        if (!state.contains("Center")) return;
        var center = BlockPos.of(state.getLong("Center"));
        double minX = center.getX(), maxX = minX, minZ = center.getZ(), maxZ = minZ;
        var route = sampleRoute(state.getLongArray("RouteCurves"), routeEnds(state), 0.1);
        for (var path : route) {
            for (var point : path) {
                minX = Math.min(minX, point.x);
                maxX = Math.max(maxX, point.x);
                minZ = Math.min(minZ, point.z);
                maxZ = Math.max(maxZ, point.z);
            }
        }
        if (route.isEmpty()) {
            for (var station : stations) {
                var point = BlockPos.of(station.getLong("Track"));
                minX = Math.min(minX, point.getX());
                maxX = Math.max(maxX, point.getX());
                minZ = Math.min(minZ, point.getZ());
                maxZ = Math.max(maxZ, point.getZ());
            }
        }
        centerX = (minX + maxX) / 2d;
        centerZ = (minZ + maxZ) / 2d;
        scale = Math.clamp(Math.min(mapWidth() * (224d / 572) / Math.max(1, maxX - minX),
            132d / Math.max(1, maxZ - minZ)), 0.000001, 4d);
        fitted = true;
    }

    @Override
    protected void renderBg(@Nonnull GuiGraphics g, float partial, int mouseX, int mouseY) {
        var state = visibleState();
        if (overview()) {
            renderOverview(g, state);
            return;
        }
        if (deleteToken != null) {
            renderDeletePage(g, menu.snapshot());
            return;
        }
        if (renamePage) {
            renderRenamePage(g, state);
            return;
        }
        if (mapDetail()) {
            renderMapDetail(g, state);
            return;
        }
        boolean dispatch = dispatchLayout();
        renderFrame(g, dispatch ? 651 : 533);
        boolean active = state.getBoolean("Active");
        label(g, caption("title"), 34, 29, 19, 122, 0xFF171511);
        label(g, component(state, state.contains("Source") ? "Source" : "Train"), 164, 33, 13, 460, 0xFF4D3823);
        label(g, Component.literal("Esc"), 798, 32, 15, 42, 0xFF171511);
        renderMap(g, state);
        if (dispatch) renderDispatch(g, state);
        else renderReview(g, state, active);
        int footer = dispatch ? 610 : 493;
        g.fill(20, footer, 844, footer + 1, 0xFF5C5548);
        label(g, caption("map_hint"), 91, footer + 12, 12, 470, 0xFFC0B6A0);
        label(g, caption(dispatch && !state.contains("Target") ? "dispatch_legend" : "legend"),
            dispatch ? 650 : 594, footer + 12, 12, dispatch ? 194 : 250, 0xFFC0B6A0);
    }

    private void renderMapDetail(GuiGraphics g, CompoundTag state) {
        g.fill(0, 0, imageWidth, imageHeight, 0xFF242421);
        g.renderOutline(0, 0, imageWidth, imageHeight, 0xFF514E43);
        bevel(g, 20, 17, 824, 44, 0xFF775934, 0xFFD0A25D, 0xFFF0CC8A, 2);
        boolean journey = view == View.JOURNEY;
        boolean generation = view == View.GENERATION;
        label(g, caption(journey ? "journey" : generation ? "generation_preview" : "map_select"), 34, 29, 19, 218, 0xFF171511);
        Component context = menu.mode == NavigationMenu.Mode.PERSONAL ? component(state, "Train")
            : caption(switch (state.getInt("TrainSource")) {
                case 1 -> "existing_train";
                case 2 -> "new_train";
                default -> "claimed_source";
            });
        if (journey && state.contains("Train")) context = component(state, "Train").copy().append(" · ").append(feedback(state));
        label(g, context, 260, 33, 13, 460, 0xFF4D3823);
        Component boarding = state.contains("PickupName") ? component(state, "PickupName") : caption("choose_pickup");
        if (selecting()) {
            boarding = caption("choose_pickup");
            for (var tag : state.getList("Stations", 10)) {
                var station = (CompoundTag) tag;
                if (pickupCandidate != null && same(station, pickupCandidate)) {
                    boarding = component(station, "Name");
                    break;
                }
            }
            if (!coordinates) label(g, caption(view == View.PICKUP ? "choose_pickup" : "choose"), 367, 90, 13, 366, MUTED);
        } else {
            panel(g, 20, 80, 824, 31);
            label(g, generation ? caption("generation_not_started") : feedback(state), 32, 89, 14, 354, GOLD);
            label(g, generation ? caption("generation_pickup_hint") : caption("map_boarding_summary", boarding), 404, 89, 14, 424, TEXT);
        }
        renderMap(g, state);
        g.renderOutline(20, 122, 824, MAP_HEIGHT, 0xFF716E5D);
        if (generation) {
            g.fill(34, 136, 251, 164, 0xFFF5EFDD);
            label(g, caption("map_generation_label", boarding), 43, 144, 13, 200, MAP_INK);
        }
        panel(g, 20, 537, 297, 103);
        panel(g, 329, 537, 515, 103);
        label(g, caption(journey ? "journey_progress" : generation ? "generation_point" : "boarding_station"), 35, 549, 14, 267, GOLD);
        Component progressText = !state.contains("Passing") && "pickup".equals(state.getString("Phase")) ? caption("heading_to", boarding) : feedback(state);
        label(g, journey ? progressText : boarding, 35, 574, 17, 267, TEXT);
        label(g, caption("destination_station"), 345, 549, 14, 479, GOLD);
        Component target = selecting() && mapCoordinates != null ? Component.literal(mapCoordinates.toShortString())
            : state.contains("Selected") || state.contains("Target") ? destination(state) : caption("no_destination");
        label(g, target, 345, 574, 17, 301, TEXT);
        if (journey && state.contains("Remaining")) {
            g.fill(35, 597, 301, 603, 0xFF514A3E);
            g.fill(35, 597, 35 + (int) (266 * progress(state)), 603, GREEN);
            if (state.getBoolean("Approach")) label(g, caption("board_hint"), 35, 614, 12, 267, MUTED);
            label(g, caption("journey_remaining", Math.round(state.getDouble("Remaining"))), 345, 605, 13, 310, MUTED);
        } else if (generation) {
            label(g, caption("generation_config_current"), 35, 607, 13, 267, MUTED);
            label(g, caption("generation_wait"), 345, 606, 13, 310, MUTED);
        } else if (selecting()) {
            Component status = confirmDiscard ? caption("discard_map_hint")
                : pendingMapRequest != 0 ? caption("map_saving") : localFeedback;
            var check = checkedMap(state);
            if (status == null && check != null) {
                status = check.contains("RouteCurves") ? caption(state.getInt("TrainSource") == 2 ? "pending_route" : "pending_pickup")
                    : caption("no_route");
            }
            if (status == null) status = caption(mapDirty ? "apply_hint" : state.getBoolean("Ready") ? "reachable" : "select_hint");
            label(g, status, 345, 607, 13, 310, GOLD);
            label(g, context, 35, 607, 13, 267, MUTED);
        }
        g.hLine(20, 843, 654, 0xFF5C5548);
        label(g, caption("map_hint"), 20, 668, 12, 300, MUTED);
        if (journey) {
            mapLegend(g, 428, GREEN, "legend_completed");
            mapLegend(g, 557, GOLD, "legend_pickup");
            mapLegend(g, 703, 0xFF83BCD6, "legend_travel");
        } else {
            mapLegend(g, 548, 0xFF9BC8AB, generation ? "generation_point" : "boarding_station");
            mapLegend(g, 703, GOLD, "destination_station");
        }
    }

    private void mapLegend(GuiGraphics g, int x, int color, String key) {
        g.fill(x, 673, x + 15, 676, color);
        label(g, caption(key), x + 21, 668, 12, 121, MUTED);
    }

    private void renderOverview(GuiGraphics g, CompoundTag state) {
        boolean admin = menu.mode == NavigationMenu.Mode.ADMIN;
        int source = state.getInt("TrainSource");
        g.fill(0, 0, 824, 548, 0xFF242421);
        g.renderOutline(0, 0, 824, 548, 0xFF514E43);
        g.fill(2, 2, 822, 49, 0xFFC4C4C4);
        g.fill(3, 3, 821, 5, 0xFFEAEAEA);
        label(g, caption("title"), 18, 10, 20, 105, 0xFF1B1B19);
        label(g, caption(admin ? "train_manager" : "personal_registry"), 129, 16, 13, 250, 0xFF4B4941);
        overviewPanel(g, 16, 64, 402, 374, 0xFF191A17);
        overviewPanel(g, 434, 64, 374, 374, 0xFF191A17);
        label(g, caption(admin ? "dispatch_train" : "claimed_train"), 30, 75, 18, 374, GOLD);
        label(g, caption(admin ? "dispatch_route" : "personal_route"), 448, 75, 18, 328, GOLD);
        Component train = state.contains("Train") ? component(state, "Train") : caption("choose_train");
        Component pickup = state.contains("PickupName") ? component(state, "PickupName") : caption("choose_pickup");
        CompoundTag route = state.contains("Phase") ? state : appliedRoute;
        Component destination = route == null ? caption("no_destination") : destination(route);
        var info = state.getCompound("SelectedInfo");
        boolean active = state.getBoolean("Active");
        if (source == 2) {
            if (!active) train = caption("new_train");
            overviewPanel(g, 28, 156, 378, 92, 0xFF2B2B25);
            label(g, caption("generation_config"), 41, 166, 14, 350, GOLD);
            label(g, caption("generation_config_current"), 41, 194, 16, 350, TEXT);
            label(g, caption("generation_point"), 29, 269, 13, 240, MUTED);
            label(g, pickup, 29, 294, 16, 242, TEXT);
            g.hLine(28, 405, 333, 0xFF514E43);
            label(g, caption("spawn_hint"), 29, 346, 14, 374, TEXT);
            label(g, caption("generation_wait"), 29, 372, 13, 374, MUTED);
        } else if (admin) {
            label(g, caption("train_column"), 59, 198, 12, 116, MUTED);
            label(g, caption(source == 1 ? "location_column" : "owner_column"), 184, 198, 12, 120, MUTED);
            label(g, caption("dispatch_status"), 314, 198, 12, 90, MUTED);
            int offset = state.getInt("LastTrainPage") > 0 ? 19 : 0;
            g.hLine(28, 388, 355 + offset, 0xFF514E43);
            Component selected = info.isEmpty() ? caption("choose_train") : component(info, "Name");
            label(g, caption("selected_train", selected), 29, 363 + offset, 14, 374, TEXT);
            if (state.getBoolean("Recycled")) {
                label(g, caption("recycled"), 29, 389 + offset, 13, 374, GOLD);
            } else if (!info.isEmpty()) {
                var load = caption(info.getBoolean("Occupied") ? "train_occupied" : "empty_train");
                var detail = source == 1 ? caption("temporary_detail", load, info.getInt("Cars"))
                    : caption("claimed_detail", info.getString("Owner"), location(info), load);
                label(g, detail, 29, 389 + offset, 13, 374, MUTED);
            }
        } else {
            int offset = state.getInt("LastTrainPage") > 0 ? 36 : 0;
            g.hLine(30, 403, 248 + offset, 0xFF514E43);
            label(g, caption("pickup_method"), 30, 265 + offset, 14, 374, GOLD);
            label(g, caption("pickup_wait"), 30, 291 + offset, 14, 374, TEXT);
            label(g, caption("pickup_continue"), 30, 317 + offset, 13, 374, MUTED);
        }
        if (source != 2 && state.getList("TrainRows", 10).isEmpty()) {
            label(g, caption(admin && trainSearch != null && !trainSearch.getValue().isBlank() ? "train_no_results" : "no_train"),
                30, admin ? 230 : 120, 15, 374, MUTED);
            if (!admin) label(g, caption("empty_registry"), 30, 154, 13, 374, MUTED);
        }
        int lastPage = state.getInt("LastTrainPage");
        if (source != 2 && lastPage > 0) {
            label(g, Component.literal((state.getInt("TrainPage") + 1) + " / " + (lastPage + 1)),
                122, admin ? 350 : 249, 13, 90, MUTED);
        }
        stationCard(g, 111, "boarding_station", pickup);
        stationCard(g, 165, "destination_station", destination);
        overviewPanel(g, 448, 226, 328, 156, 0xFF2B2B25);
        label(g, caption("route_preview"), 460, 235, 14, 145, TEXT);
        boolean ready = samePreview(appliedRoute, state);
        if (ready || active) label(g, caption(active ? "train_running" : "route_ok"), 660, 237, 12, 106, GREEN);
        else if (route != null && state.contains("Pickup") && state.getBoolean("CanChooseStations"))
            label(g, caption("no_route"), 656, 237, 12, 112, GOLD);
        g.fill(465, 276, 467, 351, 0xFFF4CD76);
        if (source == 2 && !active) {
            routeStop(g, 266, pickup, "spawn_station");
            if (ready && viaStation != null) routeStop(g, 303, viaStation, "via_station");
        } else {
            Component position = location(info);
            if (active && state.contains("TripLocation")) position = component(state, "TripLocation");
            else if (active && state.contains("Vehicle")) position = Component.literal(BlockPos.of(state.getLong("Vehicle")).toShortString());
            routeStop(g, 266, position, "route_origin");
            routeStop(g, 303, pickup, "boarding_station");
        }
        routeStop(g, 340, destination, "destination_station");
        Component hint = feedback(state);
        if (!state.contains("Phase") && ready && state.getBoolean("PreviewSuccess")) {
            hint = admin ? caption("recheck") : caption("wait_at", pickup);
        } else if (!state.contains("Phase") && !state.getBoolean("CanChooseStations")) {
            hint = info.getBoolean("Journey") ? caption("running_hint")
                : info.isEmpty() ? caption("choose_train") : component(info, "Status");
        }
        label(g, hint, 448, 398, 13, 342, MUTED);
        g.fill(2, 453, 822, 546, 0xFF303028);
        g.hLine(2, 821, 453, 0xFF514E43);
        Component summary = source == 2 && !active ? caption("spawn_at", pickup)
            : Component.empty().append(train).append(" → ").append(pickup);
        label(g, summary, 18, 466, 15, 395, TEXT);
        label(g, caption(admin ? source == 2 && !active ? "after_spawn" : "after_pickup" : "continue_to", destination),
            18, 493, 13, 395, MUTED);
    }

    private Component findViaStation(CompoundTag state) {
        var paths = sampleRoute(state.getLongArray("RouteCurves"), routeEnds(state), 0.1);
        for (var path : paths) {
            for (int i = 1; i < path.size(); i++) {
                var start = path.get(i - 1);
                var delta = path.get(i).subtract(start);
                if (delta.lengthSqr() == 0) continue;
                double first = Double.POSITIVE_INFINITY;
                CompoundTag via = null;
                for (var tag : state.getList("Stations", 10)) {
                    var station = (CompoundTag) tag;
                    if (!station.getBoolean("Available") || same(station, state.getCompound("Pickup"))
                        || same(station, state.getCompound("Selected"))) continue;
                    var point = Vec3.atBottomCenterOf(BlockPos.of(station.getLong("Track")));
                    double fraction = Math.clamp(point.subtract(start).dot(delta) / delta.lengthSqr(), 0, 1);
                    if (fraction < first && point.distanceToSqr(start.add(delta.scale(fraction))) <= 0.81) {
                        first = fraction;
                        via = station;
                    }
                }
                if (via != null) return component(via, "Name");
            }
        }
        return null;
    }

    private Component location(CompoundTag info) {
        return info.contains("Location") ? component(info, "Location") : Component.literal("—");
    }

    private void stationCard(GuiGraphics g, int y, String title, Component station) {
        overviewPanel(g, 448, y, 328, 46, 0xFF2B2B25);
        label(g, caption(title), 458, y + 5, 12, 180, MUTED);
        label(g, station, 458, y + 21, 15, 180, TEXT);
        label(g, Component.literal("⌄"), 754, y + 14, 14, 16, GOLD);
    }

    private void routeStop(GuiGraphics g, int y, Component name, String role) {
        g.fill(462, y + 8, 470, y + 16, 0xFFF4CD76);
        label(g, name, 480, y + 4, 14, 180, TEXT);
        label(g, caption(role), 668, y + 7, 12, 96, MUTED);
    }

    private static void overviewPanel(GuiGraphics g, int x, int y, int w, int h, int fill) {
        g.fill(x, y, x + w, y + h, fill);
        g.renderOutline(x, y, w, h, 0xFF514E43);
    }

    private void drawTrainRow(GuiGraphics g, NavigationButton button, CompoundTag row, boolean highlighted) {
        int x = button.getX();
        int y = button.getY();
        boolean selected = row.getBoolean("Selected");
        boolean admin = menu.mode == NavigationMenu.Mode.ADMIN;
        overviewPanel(g, x, y, button.getWidth(), button.getHeight(),
            selected ? 0xFF3B3324 : highlighted ? 0xFF3A3932 : 0xFF2B2B25);
        if (selected) g.fill(x + 1, y + 1, x + 4, y + button.getHeight() - 1, 0xFFF4CD76);
        boolean journey = row.getBoolean("Journey");
        int statusColor = row.getBoolean("Running") ? GOLD : row.getBoolean("Occupied") ? MUTED : GREEN;
        if (admin) {
            label(g, Component.literal(selected ? "●" : "○"), x + 9, y + 11, 12, 18, selected ? GOLD : MUTED);
            label(g, component(row, "Name"), x + 30, y + 10, 14, 118, selected ? GOLD : TEXT);
            var detail = menu.snapshot().getInt("TrainSource") == 1 ? location(row) : Component.literal(row.getString("Owner"));
            label(g, detail, x + 155, y + 11, 12, 118, MUTED);
            label(g, component(row, "Status"), x + (journey ? 274 : 285), y + 11, 12, journey ? 47 : 86, statusColor);
        } else {
            label(g, Component.literal(selected ? "●" : "○"), x + 10, y + 19, 14, 22, selected ? GOLD : MUTED);
            label(g, component(row, "Name"), x + 38, y + 8, 15, journey ? 170 : 257, selected ? GOLD : TEXT);
            label(g, component(row, "Status"), x + (journey ? 214 : 305), y + 10, 13, 76, statusColor);
            var description = journey ? caption("running_hint")
                : caption(row.getBoolean("AtStation") ? "stopped_at" : "located_at", location(row));
            label(g, description, x + 38, y + 32, 12, journey ? 235 : 325, MUTED);
        }
        if (journey) {
            int left = x + (admin ? 323 : 288);
            int top = y + (admin ? 6 : 16);
            int width = admin ? 50 : 81;
            bevel(g, left, top, width, 23, 0xFF191A17, highlighted ? 0xFFFFE0A0 : GOLD, 0xFFFFE0A0, 1);
            label(g, caption("view_trip"), left + (admin ? 3 : 12), top + 6, admin ? 10 : 12, width - 5, MAP_INK);
        }
    }

    private void renderFrame(GuiGraphics g, int bottom) {
        g.fill(0, 0, imageWidth, imageHeight, 0xFF171511);
        g.fill(10, 10, imageWidth - 10, 12, 0xFFE8E3D5);
        g.fill(10, 12, 12, bottom, 0xFFBAB9B0);
        g.fill(imageWidth - 12, 12, imageWidth - 10, bottom, 0xFF77746A);
        g.fill(10, bottom, imageWidth - 10, bottom + 2, 0xFF77746A);
        g.fill(20, 20, imageWidth - 20, 63, 0xFFD0A25D);
        g.fill(20, 20, imageWidth - 20, 22, 0xFFF0CC8A);
    }

    private void renderDeletePage(GuiGraphics g, CompoundTag state) {
        renderFrame(g, 260);
        label(g, caption("delete_title"), 34, 29, 19, 350, 0xFF171511);
        label(g, Component.literal("Esc"), 396, 32, 15, 42, 0xFF171511);
        panel(g, 20, 78, 420, 123);
        label(g, caption("delete_name"), 36, 93, 14, 84, MUTED);
        label(g, component(state, "DeleteName"), 124, 91, 16, 300, TEXT);
        label(g, caption("delete_distance"), 36, 124, 14, 84, MUTED);
        String distance = String.format(Locale.ROOT, "%.1f", state.getDouble("DeleteDistance"));
        label(g, caption("delete_blocks", distance), 124, 122, 16, 300, GOLD);
        g.fill(36, 151, 424, 152, 0xFF5C5548);
        label(g, caption("delete_warning"), 36, 166, 14, 388, 0xFFE49F90);
        g.fill(20, 211, 440, 212, 0xFF5C5548);
    }

    private void renderRenamePage(GuiGraphics g, CompoundTag state) {
        renderFrame(g, 260);
        label(g, caption("rename"), 34, 29, 19, 350, 0xFF171511);
        label(g, Component.literal("Esc"), 396, 32, 15, 42, 0xFF171511);
        panel(g, 20, 78, 420, 123);
        label(g, caption("current_name"), 36, 94, 13, 79, 0xFFC0B6A0);
        label(g, component(state, "Source"), 118, 92, 16, 306, 0xFFF2E9D7);
        g.fill(36, 125, 424, 126, 0xFF5C5548);
        label(g, caption("new_name"), 36, 137, 14, 388, 0xFFE6BC6B);
        g.fill(20, 211, 440, 212, 0xFF5C5548);
    }

    private static void panel(GuiGraphics g, int x, int y, int w, int h) {
        g.fill(x, y, x + w, y + h, 0xFF666255);
        g.fill(x + 2, y + 2, x + w - 2, y + h - 2, 0xFF282620);
    }

    private Component feedback(CompoundTag state) {
        return localFeedback != null && !state.contains("Phase") ? localFeedback
            : state.getInt("QueuePosition") > 0 ? caption("queued", state.getInt("QueuePosition"))
            : state.contains("Passing") ? caption(state.getString("Passing"))
            : state.getBoolean("TrafficWait") ? caption("traffic_wait")
            : state.contains("Failure") ? component(state, "Failure")
            : state.contains("Phase") ? caption(state.getString("Phase")) : component(state, "Feedback");
    }

    private static int feedbackColor(CompoundTag state, boolean unavailable) {
        boolean error = state.contains("Deleted") ? !state.getBoolean("Deleted")
            : state.contains("Failure") || unavailable;
        return error ? 0xFFE49F90 : 0xFFB1D18D;
    }

    private void renderDispatch(GuiGraphics g, CompoundTag state) {
        panel(g, 20, 493, 290, 106);
        panel(g, 322, 493, 522, 106);
        boolean active = state.getBoolean("Active");
        label(g, caption("boarding_station"), 36, 505, 14, 258, 0xFFE6BC6B);
        label(g, component(state, "Source"), 36, 527, 14, 258, 0xFFF2E9D7);
        label(g, caption(active ? "journey" : "dispatch_layout"), 338, 505, 14, 490, 0xFFE6BC6B);
        var summary = state.contains("Target") ? destination(state).copy() : caption("no_destination").copy();
        if (state.contains("Distance")) summary.append("  ·  ").append(caption("distance", Math.round(state.getDouble("Distance"))));
        label(g, summary, 338, 527, 15, 490, 0xFFF2E9D7);
        label(g, feedback(state), 338, 560, 13, active ? 326 : 200,
            feedbackColor(state, state.contains("Target") && !state.getBoolean("Ready") && !active));
        if (active && state.contains("Remaining")) {
            g.fill(338, 584, 664, 589, 0xFF514A3E);
            g.fill(338, 584, 338 + (int) (326 * progress(state)), 589, 0xFFA5BF80);
        }
    }

    private void renderReview(GuiGraphics g, CompoundTag state, boolean active) {
        g.fill(604, 81, 844, 482, 0xFF666255);
        g.fill(606, 83, 842, 480, 0xFF282620);
        g.fill(620, 189, 828, 190, 0xFF5C5548);
        g.fill(620, 404, 828, 405, 0xFF5C5548);
        label(g, caption(view == View.GENERATION ? "generation_preview" : view == View.PICKUP ? "boarding_station"
            : active ? "journey" : "review"),
            620, 96, 14, 208, 0xFFE6BC6B);
        if (state.contains("Target")) {
            label(g, destination(state), 620, 123, 26, 208, 0xFFF2E9D7);
            var point = BlockPos.of(state.getLong("Target"));
            label(g, Component.literal("X  " + point.getX() + "   Y  " + point.getY() + "   Z  " + point.getZ()),
                620, 162, 12, 208, 0xFFC0B6A0);
        } else {
            label(g, caption("choose"), 620, 123, 16, 208, 0xFFC0B6A0);
        }
        label(g, feedback(state), 620, 228, 16, 208,
            feedbackColor(state, !state.getBoolean("Ready") && !active));
        if (state.contains("Source") && !active) {
            label(g, caption("map_boarding_summary", component(state, "PickupName")), 620,
                state.contains("Target") ? 266 : 281, 14, 208, 0xFFF2E9D7);
        }
        if (view == View.GENERATION && state.contains("PickupTrack")) {
            var point = BlockPos.of(state.getLong("PickupTrack"));
            label(g, caption("generation_point").copy().append("  " + point.toShortString()),
                620, 369, 13, 208, GOLD);
        }
        if (state.contains("Parking")) {
            var parking = BlockPos.of(state.getLong("Parking"));
            double distance = state.getDouble("Distance");
            label(g, caption("parking").copy().append("  " + parking.toShortString()), 620, 292, 13, 208, 0xFFC0B6A0);
            label(g, caption("distance", (int) Math.round(distance)), 620, 328, 13, 208, 0xFFF2E9D7);
            if (active && state.contains("Remaining")) {
                label(g, caption("next", destination(state)), 620, 266, 14, 208, 0xFFF2E9D7);
                g.fill(620, 355, 828, 361, 0xFF514A3E);
                g.fill(620, 355, 620 + (int) (208 * progress(state)), 361, 0xFFA5BF80);
            }
        }
    }

    private void label(GuiGraphics g, Component text, int x, int y, int size, int width, int color) {
        float factor = size / 9f;
        g.pose().pushPose();
        g.pose().translate(x, y, 0);
        g.pose().scale(factor, factor, 1);
        int room = (int) (width / factor);
        var line = font.width(text) <= room ? text.getVisualOrderText()
            : Component.literal(font.plainSubstrByWidth(text.getString(), Math.max(0, room - font.width("…"))) + "…")
                .getVisualOrderText();
        ModernNavigationText.draw(g, font, line, color);
        g.pose().popPose();
    }

    private Component destination(CompoundTag state) {
        if (state.getBoolean("Active") && state.contains("Destination")) return component(state, "Destination");
        if (state.contains("Revision") && state.contains("Target") && !state.contains("Selected") && !state.contains("Destination"))
            return Component.literal(BlockPos.of(state.getLong("Target")).toShortString());
        var selected = state.getCompound("Selected");
        for (var tag : state.getList("Stations", 10)) {
            var station = (CompoundTag) tag;
            if (same(station, selected)) return component(station, "Name");
        }
        return state.contains("Destination") ? component(state, "Destination") : caption("coordinates");
    }

    private void renderMap(GuiGraphics g, CompoundTag state) {
        int x = mapX(), y = mapY();
        g.enableScissor((int) (guiX + x * guiScale), (int) (guiY + y * guiScale),
            (int) (guiX + (x + mapWidth()) * guiScale), (int) (guiY + (y + MAP_HEIGHT) * guiScale));
        boolean localDimension = minecraft != null && minecraft.level != null
            && minecraft.level.dimension().location().toString().equals(state.getString("Dimension"));
        g.blit(MAP_BACKGROUND, x, y, mapWidth(), MAP_HEIGHT, 0, 0, 282, 198, 282, 198);
        if (localDimension) {
            var terrain = NavigationMapCache.get().texture(minecraft, centerX, centerZ, scale, mapWidth(), MAP_HEIGHT);
            if (terrain != null) {
                RenderSystem.enableBlend();
                RenderSystem.defaultBlendFunc();
                g.blit(terrain, x, y, 0, 0, mapWidth(), MAP_HEIGHT, mapWidth(), MAP_HEIGHT);
                RenderSystem.disableBlend();
            }
        }
        drawTracks(g, state, localDimension);
        var origin = state.getCompound(state.contains("Pickup") ? "Pickup" : "Origin");
        var selected = state.getCompound("Selected");
        for (var station : stations) {
            var point = BlockPos.of(station.getLong("Track"));
            marker(g, point, component(station, "Name"), same(station, selected) ? GOLD
                : same(station, origin) ? 0xFF9BC8AB : station.getBoolean("Available") ? 0xFFF0EAD7 : 0xFF8E9186);
        }
        if (state.contains("Target") && !state.contains("Selected")) {
            marker(g, routeTarget(state), destination(state), GOLD);
        }
        if (state.contains("Vehicle")) {
            var point = BlockPos.of(state.getLong("Vehicle"));
            int vx = px(point.getX()), vy = py(point.getZ());
            if (view == View.JOURNEY) marker(g, point, component(state, "Train"), 0xFF83BCD6);
            g.fill(vx - 4, vy - 4, vx + 5, vy + 5, MAP_INK);
            g.fill(vx - 2, vy - 2, vx + 3, vy + 2, 0xFFFFE8A4);
        }
        if (mapDetail()) {
            g.fill(x + 773, y + 14, x + 807, y + 52, 0xFFF5EFDD);
            label(g, Component.literal("N"), x + 786, y + 19, 12, 14, MAP_INK);
            g.fill(x + 789, y + 33, x + 791, y + 46, MAP_INK);
        }
        int blocks = Math.max(1, (int) Math.round(35 / scale));
        g.fill(x + 14, y + 367, x + 118, y + 390, 0xFFF5EFDD);
        g.fill(x + 22, y + 382, x + 57, y + 384, 0xFF43483D);
        label(g, caption("scale", blocks), x + 61, y + 371, 10, 54, MAP_INK);
        g.disableScissor();
    }

    private void marker(GuiGraphics g, BlockPos point, Component name, int color) {
        int x = px(point.getX()), y = py(point.getZ());
        if (x < mapX() || x > mapX() + mapWidth() || y < mapY() || y > mapY() + MAP_HEIGHT) return;
        var plate = stationPlate(x, y, name);
        int outer = color == GOLD ? 0xFF795722 : color == 0xFF9BC8AB ? 0xFF285650 : 0xFF54594D;
        disc(g, x, y, 7, outer);
        disc(g, x, y, 5, color);
        g.fill(plate.x, plate.y, plate.x + plate.width, plate.y + 32,
            color == GOLD ? 0xFFF2DA9B : 0xFFF5F1E1);
        label(g, name, plate.x + 8, plate.y + 7, 13, plate.width - 16, 0xFF2F382F);
    }

    private static void disc(GuiGraphics g, int x, int y, int radius, int color) {
        for (int dy = -radius; dy <= radius; dy++) {
            int span = (int) Math.sqrt(radius * radius - dy * dy);
            g.fill(x - span, y + dy, x + span + 1, y + dy + 1, color);
        }
    }

    private record StationPlate(int x, int y, int width) {
        boolean contains(double mouseX, double mouseY) {
            return mouseX >= x - 4 && mouseX < x + width + 4 && mouseY >= y - 4 && mouseY < y + 36;
        }
    }

    private StationPlate stationPlate(int x, int y, Component name) {
        int width = Math.clamp((int) Math.ceil(font.width(name) * 13 / 9f) + 16, 76, 208);
        return new StationPlate(Math.clamp(x + 12, mapX() + 4, mapX() + mapWidth() - width - 4), y - 16, width);
    }

    private static double progress(CompoundTag state) {
        if ("arrived".equals(state.getString("Phase"))) return 1;
        double total = state.getDouble("Distance");
        return total <= 0 ? 0 : Math.clamp(1 - state.getDouble("Remaining") / total, 0, 1);
    }

    private void drawTracks(GuiGraphics g, CompoundTag state, boolean localDimension) {
        if (minecraft == null) return;
        // Subdivide by framebuffer pixels, including the game GUI scale.
        double tolerance = .15 / (scale * guiScale * minecraft.getWindow().getGuiScale());
        if (localDimension) {
            long start = System.nanoTime();
            boolean sampled = trackCache.resample(tolerance);
            if (sampled || !checkedSamples) {
                trace("map", "samples=" + (sampled ? "REBUILD" : "HIT") + " curves=" + trackCache.paths.size()
                    + " tolerance=" + tolerance + " us=" + (System.nanoTime() - start) / 1000);
                checkedSamples = true;
            }
        }
        var geometry = state.getLongArray("RouteCurves");
        var ends = routeEnds(state);
        if (routeTolerance != tolerance || !ends.equals(routeEnds) || !Arrays.equals(routeCurves, geometry)) {
            routeCurves = geometry;
            routeEnds = ends;
            sampledRoute = sampleRoute(geometry, ends, tolerance);
            routeTolerance = tolerance;
        }
        g.flush();
        var type = RenderType.gui();
        var buffer = g.bufferSource().getBuffer(type);
        if (localDimension) drawPaths(g, buffer, trackCache.paths, 2.5, 0xFF848675);
        drawPaths(g, buffer, sampledRoute, 5, 0xFF5E4B2F);
        drawPaths(g, buffer, sampledRoute, 2.5,
            view == View.JOURNEY && (state.getString("Phase").equals("travel") || state.getString("Phase").equals("arrived"))
                ? 0xFF83BCD6 : GOLD);
        double fraction = state.getString("Phase").equals("arrived") ? 1
            : state.contains("Remaining") ? progress(state) : 0;
        if (fraction > 0) drawCompleted(g, buffer, fraction);
        g.flush();
    }

    private record RouteEnds(BlockPos start, BlockPos end) {}

    private static BlockPos routeTarget(CompoundTag state) {
        boolean useParking = !state.getBoolean("Approach") && !state.contains("Selected") && state.contains("Parking");
        return BlockPos.of(state.getLong(useParking ? "Parking" : "Target"));
    }

    private RouteEnds routeEnds(CompoundTag state) {
        if (state.getBoolean("Approach")) {
            // 行驶时保留路线记录的出发位置，避免已行驶部分跟着列车消失。
            var start = !state.contains("Phase") && state.contains("Vehicle")
                ? BlockPos.of(state.getLong("Vehicle")) : null;
            return new RouteEnds(start, BlockPos.of(state.getLong("PickupTrack")));
        }
        return new RouteEnds(state.contains("PickupTrack") ? BlockPos.of(state.getLong("PickupTrack")) : null,
            state.contains("Target") ? routeTarget(state) : null);
    }

    static List<List<Vec3>> sampleRoute(long[] geometry, RouteEnds ends, double tolerance) {
        var paths = sample(TrackGeometry.decode(geometry), tolerance);
        if (ends.start() != null) trimToStation(paths, ends.start(), true);
        if (ends.end() != null) trimToStation(paths, ends.end(), false);
        return paths;
    }

    private static void trimToStation(List<List<Vec3>> paths, BlockPos station, boolean start) {
        if (paths.isEmpty()) return;
        var marker = Vec3.atLowerCornerOf(station);
        var ordered = start ? paths : paths.reversed();
        // 长编组的停车位置可能越过站点多个轨道段。
        double nearest = Double.POSITIVE_INFINITY;
        int cutPath = 0;
        int cutPoint = 0;
        for (int i = 0; i < ordered.size(); i++) {
            var points = start ? ordered.get(i) : ordered.get(i).reversed();
            for (int j = 1; j < points.size(); j++) {
                var from = points.get(j - 1);
                var delta = points.get(j).subtract(from);
                double lengthSq = delta.lengthSqr();
                if (lengthSq == 0) continue;
                double t = Math.clamp(marker.subtract(from).dot(delta) / lengthSq, 0, 1);
                double distance = from.add(delta.scale(t)).distanceToSqr(marker);
                if (distance < nearest) {
                    nearest = distance;
                    cutPath = i;
                    cutPoint = j - 1;
                }
            }
        }
        ordered.subList(0, cutPath).clear();
        var points = start ? ordered.getFirst() : ordered.getFirst().reversed();
        points.subList(0, cutPoint).clear();
        points.set(0, marker);
    }

    static List<List<Vec3>> sample(List<TrackGeometry> curves, double tolerance) {
        var paths = new ArrayList<List<Vec3>>(curves.size());
        for (var curve : curves) {
            var points = new ArrayList<Vec3>();
            curve.sample(tolerance, points::add);
            paths.add(points);
        }
        return paths;
    }

    private void drawPaths(GuiGraphics g, VertexConsumer buffer, List<List<Vec3>> paths, double radius, int color) {
        for (var path : paths) stroke(g, buffer, path, radius, color, Double.POSITIVE_INFINITY);
    }

    private void drawCompleted(GuiGraphics g, VertexConsumer buffer, double fraction) {
        double total = 0;
        for (var path : sampledRoute) total += pathLength(path);
        double remaining = total * fraction;
        for (var path : sampledRoute) {
            if (remaining <= 0) break;
            stroke(g, buffer, path, 2.5, 0xFFA5BF80, remaining);
            remaining -= pathLength(path);
        }
    }

    private static double pathLength(List<Vec3> path) {
        double length = 0;
        for (int i = 1; i < path.size(); i++) length += path.get(i - 1).distanceTo(path.get(i));
        return length;
    }

    private void stroke(GuiGraphics g, VertexConsumer buffer, List<Vec3> points, double radius, int color, double remaining) {
        Vec3 join = normal(points.get(0), points.get(1)).scale(radius);
        for (int i = 1; i < points.size() && remaining > 0; i++) {
            var from = points.get(i - 1);
            var to = points.get(i);
            double length = from.distanceTo(to);
            if (length == 0) continue;
            var normal = normal(from, to);
            boolean clipped = remaining < length;
            if (clipped) to = from.lerp(to, remaining / length);
            var endJoin = normal.scale(radius);
            if (!clipped && i + 1 < points.size()) {
                var bisector = normal.add(normal(to, points.get(i + 1))).normalize();
                double projection = bisector.dot(normal);
                if (projection > .5) endJoin = bisector.scale(radius / projection);
            }

            double ax = mapX() + mapWidth() / 2d + (from.x - centerX) * scale;
            double ay = mapY() + MAP_HEIGHT / 2d + (from.z - centerZ) * scale;
            double bx = mapX() + mapWidth() / 2d + (to.x - centerX) * scale;
            double by = mapY() + MAP_HEIGHT / 2d + (to.z - centerZ) * scale;
            double margin = radius * 2;
            if (Math.max(ax, bx) + margin >= mapX() && Math.min(ax, bx) - margin <= mapX() + mapWidth()
                && Math.max(ay, by) + margin >= mapY() && Math.min(ay, by) - margin <= mapY() + MAP_HEIGHT) {
                var pose = g.pose().last().pose();
                buffer.addVertex(pose, (float) (ax + join.x), (float) (ay + join.z), 0).setColor(color);
                buffer.addVertex(pose, (float) (bx + endJoin.x), (float) (by + endJoin.z), 0).setColor(color);
                buffer.addVertex(pose, (float) (bx - endJoin.x), (float) (by - endJoin.z), 0).setColor(color);
                buffer.addVertex(pose, (float) (ax - join.x), (float) (ay - join.z), 0).setColor(color);
            }
            join = endJoin;
            remaining -= length;
        }
    }

    private static Vec3 normal(Vec3 from, Vec3 to) {
        return new Vec3(from.z - to.z, 0, to.x - from.x).normalize();
    }

    private static boolean same(CompoundTag a, CompoundTag b) {
        return b.contains("Pos") && a.getLong("Pos") == b.getLong("Pos")
            && a.getString("Dimension").equals(b.getString("Dimension"));
    }

    private boolean inMap(double x, double y) {
        return deleteToken == null && !renamePage && !overview() && x >= mapX() && x < mapX() + mapWidth()
            && y >= mapY() && y < mapY() + MAP_HEIGHT;
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        x = (x - guiX) / guiScale;
        y = (y - guiY) / guiScale;
        if (button != 0 || !inMap(x, y) || isOverControl(x, y)) {
            return super.mouseClicked(x, y, button);
        }
        setFocused(null);
        mapPressed = true;
        dragging = false;
        mapPressX = x;
        mapPressY = y;
        return true;
    }

    private boolean isOverControl(double x, double y) {
        return children().stream().anyMatch(child -> child.isMouseOver(x, y));
    }

    private void selectStationAt(double x, double y) {
        if (!coordinates && pendingMapRequest == 0 && (!registry() || selecting() && menu.snapshot().getBoolean("CanChooseStations")) && !menu.snapshot().getBoolean("Active")) {
            for (var station : stations) {
                var p = BlockPos.of(station.getLong("Track"));
                var name = component(station, "Name");
                int sx = px(p.getX()), sy = py(p.getZ());
                if (!inMap(sx, sy)) continue;
                if (Math.hypot(x - sx, y - sy) <= 14 || stationPlate(sx, sy, name).contains(x, y)) {
                    if (station.getBoolean("Available")) {
                        var data = new CompoundTag();
                        data.putLong("Pos", station.getLong("Pos"));
                        data.putString("Dimension", station.getString("Dimension"));
                        if (!registry()) {
                            send(Action.PREVIEW_STATION, data);
                            return;
                        }
                        if (view == View.PICKUP) {
                            pickupCandidate = data;
                        } else {
                            destinationCandidate = data;
                            mapCoordinates = null;
                        }
                        dirtyMap();
                    }
                    return;
                }
            }
        }
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        x = (x - guiX) / guiScale;
        y = (y - guiY) / guiScale;
        dx /= guiScale;
        dy /= guiScale;
        if (button != 0 || !mapPressed) return super.mouseDragged(x, y, button, dx, dy);
        if (!dragging) {
            dx = x - mapPressX;
            dy = y - mapPressY;
            if (Math.hypot(dx, dy) < MAP_DRAG_THRESHOLD) return true;
            dragging = true;
        }
        centerX -= dx / scale;
        centerZ -= dy / scale;
        return true;
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        x = (x - guiX) / guiScale;
        y = (y - guiY) / guiScale;
        if (button != 0 || !mapPressed) {
            return super.mouseReleased(x, y, button);
        }
        mapPressed = false;
        if (!dragging && inMap(x, y) && Math.hypot(x - mapPressX, y - mapPressY) < MAP_DRAG_THRESHOLD) {
            selectStationAt(mapPressX, mapPressY);
        }
        dragging = false;
        return true;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        x = (x - guiX) / guiScale;
        y = (y - guiY) / guiScale;
        if (!inMap(x, y) || isOverControl(x, y)) {
            return super.mouseScrolled(x, y, horizontal, vertical);
        }
        zoom(Math.pow(1.25, vertical), x, y);
        return true;
    }

    private void zoom(double factor, double x, double y) {
        double old = scale;
        scale = Math.clamp(scale * factor, 0.000001, 12);
        centerX += (x - mapX() - mapWidth() / 2d) * (1 / old - 1 / scale);
        centerZ += (y - mapY() - MAP_HEIGHT / 2d) * (1 / old - 1 / scale);
    }

    @Override
    public void removed() {
        if (enhancedSearch != null) enhancedSearch.remove();
        trace("gui", "CLOSE frames=" + frames + " waiting=" + menu.synchronizing());
        menu.tracePackets(null);
        super.removed();
    }

    @Override
    public void render(@Nonnull GuiGraphics g, int x, int y, float partial) {
        long start = System.nanoTime();
        renderTransparentBackground(g);
        g.pose().pushPose();
        g.pose().translate(guiX, guiY, 0);
        g.pose().scale(guiScale, guiScale, 1);
        renderBg(g, partial, x, y);
        int localX = (int) ((x - guiX) / guiScale);
        int localY = (int) ((y - guiY) / guiScale);
        for (var child : children()) {
            if (child instanceof net.minecraft.client.gui.components.Renderable drawable && child != enhancedSearch) {
                drawable.render(g, localX, localY, partial);
            }
        }
        if (enhancedSearch != null) enhancedSearch.render(g, x, y, partial);
        g.pose().popPose();
        frames++;
        if (frames == 1 || !confirmedFrame && !menu.synchronizing()) {
            confirmedFrame = !menu.synchronizing();
            trace("gui", "FRAME index=" + frames + " confirmed=" + confirmedFrame
                + " stations=" + menu.snapshot().getList("Stations", 10).size() + " renderUs=" + (System.nanoTime() - start) / 1000);
        }
    }
}
