package com.xkmxz.skyrail_on_call.client.input;

import com.xkmxz.skyrail_on_call.client.network.ClientNetwork;
import static com.xkmxz.skyrail_on_call.server.train.network.PhysicsDrivePayload.*;

import com.xkmxz.skyrail_on_call.server.train.network.PhysicsDrivePayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.Input;
import org.lwjgl.glfw.GLFW;

final class PhysicsCabControls {
    private static ClientLevel level;
    private static int session;
    private static int gear;
    private static int lastKeys = -1;
    private static int heartbeat;
    private static double stationPressedAt;
    private static boolean stationHeld;
    private static boolean stationOpened;

    private PhysicsCabControls() {}

    static void unload(ClientLevel unloaded) {
        if (unloaded != null && level != unloaded) return;
        receive(new State(0, 0));
        heartbeat = 0;
        stationHeld = false;
        stationOpened = false;
        stationPressedAt = 0;
    }

    static void receive(State state) {
        if (session != state.session()) {
            stationHeld = false;
            lastKeys = -1;
        }
        session = state.session();
        gear = state.gear();
        level = session == 0 ? null : Minecraft.getInstance().level;
    }

    private static boolean active() {
        var minecraft = Minecraft.getInstance();
        return session != 0 && level != null && minecraft.level == level && minecraft.player != null
            && minecraft.player.isAlive();
    }

    static boolean station(int action, double holdSeconds) {
        if (action == GLFW.GLFW_RELEASE && stationHeld) {
            if (!stationOpened && active() && Minecraft.getInstance().screen == null) {
                send(GLFW.glfwGetTime() - stationPressedAt >= holdSeconds ? OPEN_SETTINGS : SKIP_STATION);
            }
            stationHeld = false;
            return true;
        }
        if (!active() || Minecraft.getInstance().screen != null) return false;
        if (action == GLFW.GLFW_PRESS) {
            stationHeld = true;
            stationOpened = false;
            stationPressedAt = GLFW.glfwGetTime();
        }
        return true;
    }

    static boolean toggle(int action) {
        if (!active() || Minecraft.getInstance().screen != null) return false;
        if (action == GLFW.GLFW_PRESS) send(TOGGLE_CRUISE);
        return true;
    }

    static boolean scroll(double amount) {
        if (!active() || Minecraft.getInstance().screen != null || gear == 0 || amount == 0) return false;
        send(amount > 0 ? GEAR_UP : GEAR_DOWN);
        return true;
    }

    static void tick(double holdSeconds) {
        if (!active()) {
            if (session != 0) receive(new State(0, 0));
            return;
        }
        var minecraft = Minecraft.getInstance();
        int keys = 0;
        if (!minecraft.isWindowActive()) stationHeld = false;
        if (minecraft.screen == null && minecraft.isWindowActive()) {
            if (stationHeld && !stationOpened && GLFW.glfwGetTime() - stationPressedAt >= holdSeconds) {
                send(OPEN_SETTINGS);
                stationOpened = true;
            }
            var options = minecraft.options;
            if (options.keyShift.isDown()) {
                send(LEAVE);
                receive(new State(0, 0));
                return;
            }
            if (options.keyUp.isDown()) keys |= FORWARD;
            if (options.keyDown.isDown()) keys |= BACKWARD;
            if (options.keyLeft.isDown()) keys |= LEFT;
            if (options.keyRight.isDown()) keys |= RIGHT;
            if (options.keyJump.isDown()) keys |= BRAKE;
        }
        if (keys != lastKeys || ++heartbeat >= 5) {
            send(keys);
            lastKeys = keys;
            heartbeat = 0;
        }
    }

    static void suppressMovement(Input input) {
        if (!active()) return;
        input.forwardImpulse = 0;
        input.leftImpulse = 0;
        input.up = false;
        input.down = false;
        input.left = false;
        input.right = false;
        input.jumping = false;
        input.shiftKeyDown = false;
    }

    private static void send(int action) {
        ClientNetwork.send(new PhysicsDrivePayload(session, action));
    }
}
