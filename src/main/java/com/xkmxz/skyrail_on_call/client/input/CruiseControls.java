package com.xkmxz.skyrail_on_call.client.input;

import com.simibubi.create.content.contraptions.actors.trainControls.ControlsHandler;
import com.simibubi.create.content.trains.entity.CarriageContraptionEntity;
import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import com.xkmxz.skyrail_on_call.server.train.network.CruiseInputPayload;
import com.xkmxz.skyrail_on_call.server.train.network.PhysicsDrivePayload;
import com.xkmxz.skyrail_on_call.server.train.network.StationInputPayload;
import com.xkmxz.skyrail_on_call.train.state.CarriageDrivingAccess;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

@EventBusSubscriber(modid = Skyrail_on_call.ID, value = Dist.CLIENT)
public final class CruiseControls {
    private static final KeyMapping TOGGLE =
        new KeyMapping("key.skyrail_on_call.cruise", GLFW.GLFW_KEY_B, "key.categories.skyrail_on_call");

    private static final KeyMapping STATION =
        new KeyMapping("key.skyrail_on_call.station", GLFW.GLFW_KEY_N, "key.categories.skyrail_on_call");
    private static final double HOLD_SECONDS = 1;
    private static CarriageContraptionEntity pressedCarriage;
    private static double pressedAt;
    private static boolean stationHeld;
    private static boolean opened;

    @SubscribeEvent
    public static void register(RegisterKeyMappingsEvent event) {
        PhysicsDrivePayload.setClientHandler(PhysicsCabControls::receive);
        event.register(TOGGLE);
        event.register(STATION);
    }

    public static boolean handleKey(int key, int scancode, int action) {
        if (STATION.matches(key, scancode) && station(action)) {
            return true;
        }
        return TOGGLE.matches(key, scancode) && toggle(action);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void mouseButton(InputEvent.MouseButton.Pre event) {
        if (STATION.matchesMouse(event.getButton()) && station(event.getAction())
            || TOGGLE.matchesMouse(event.getButton()) && toggle(event.getAction())) {
            event.setCanceled(true);
        }
    }

    private static boolean station(int action) {
        if (PhysicsCabControls.station(action, HOLD_SECONDS)) return true;
        if (action == GLFW.GLFW_RELEASE && stationHeld) {
            if (!opened && pressedCarriage != null && pressedCarriage == stationCarriage()) {
                sendStation(GLFW.glfwGetTime() - pressedAt >= HOLD_SECONDS);
            }
            stationHeld = false;
            pressedCarriage = null;
            return true;
        }
        if (stationHeld) {
            return true;
        }
        var entity = stationCarriage();
        if (action != GLFW.GLFW_PRESS || entity == null
            || ((CarriageDrivingAccess) entity).skyrail$cruiseGear() < 0) {
            return false;
        }
        stationHeld = true;
        pressedCarriage = entity;
        pressedAt = GLFW.glfwGetTime();
        opened = false;
        return true;
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        PhysicsCabControls.tick(HOLD_SECONDS);
        if (!stationHeld || opened || pressedCarriage == null) {
            return;
        }
        if (pressedCarriage != stationCarriage() || !Minecraft.getInstance().isWindowActive()) {
            pressedCarriage = null;
        } else if (GLFW.glfwGetTime() - pressedAt >= HOLD_SECONDS) {
            sendStation(true);
            opened = true;
        }
    }

    private static void sendStation(boolean settings) {
        PacketDistributor.sendToServer(new StationInputPayload(pressedCarriage.getId(), settings));
    }

    private static CarriageContraptionEntity stationCarriage() {
        var driving = drivingCarriage();
        if (driving != null) {
            return driving;
        }
        var minecraft = Minecraft.getInstance();
        return minecraft.screen == null && minecraft.player != null
            && minecraft.player.getVehicle() instanceof CarriageContraptionEntity entity && !entity.isRemoved()
            ? entity : null;
    }

    private static boolean toggle(int action) {
        if (PhysicsCabControls.toggle(action)) return true;
        var entity = drivingCarriage();
        if (entity == null || ((CarriageDrivingAccess) entity).skyrail$cruiseGear() < 0
            || action == GLFW.GLFW_RELEASE) {
            return false;
        }
        if (action == GLFW.GLFW_PRESS) {
            PacketDistributor.sendToServer(new CruiseInputPayload(entity.getId(), 0));
        }
        return true;
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void scroll(InputEvent.MouseScrollingEvent event) {
        if (PhysicsCabControls.scroll(event.getScrollDeltaY())) {
            event.setCanceled(true);
            return;
        }
        var entity = drivingCarriage();
        double scroll = event.getScrollDeltaY();
        if (entity != null && scroll != 0 && ((CarriageDrivingAccess) entity).skyrail$cruiseGear() > 0) {
            event.setCanceled(true);
            PacketDistributor.sendToServer(new CruiseInputPayload(entity.getId(), scroll > 0 ? 1 : -1));
        }
    }

    @SubscribeEvent
    public static void movement(MovementInputUpdateEvent event) {
        if (event.getEntity() == Minecraft.getInstance().player) PhysicsCabControls.suppressMovement(event.getInput());
    }

    private static CarriageContraptionEntity drivingCarriage() {
        Minecraft minecraft = Minecraft.getInstance();
        return minecraft.player != null && minecraft.screen == null
            && ControlsHandler.getContraption() instanceof CarriageContraptionEntity entity && !entity.isRemoved()
            ? entity : null;
    }

    private CruiseControls() {}
}
