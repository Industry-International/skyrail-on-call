package com.xkmxz.skyrail_on_call.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import com.xkmxz.skyrail_on_call.item.SkyrailItems;
import com.xkmxz.skyrail_on_call.item.TrainCollectorItem;
import com.xkmxz.skyrail_on_call.server.train.capture.TrainCapture;
import com.xkmxz.skyrail_on_call.server.train.capture.TrainCaptureCornerPayload;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

@EventBusSubscriber(modid = Skyrail_on_call.ID, value = Dist.CLIENT)
public final class TrainCollectorOutline {
    private static boolean markedThisPress;

    @SubscribeEvent
    public static void onUse(InputEvent.InteractionKeyMappingTriggered event) {
        var game = Minecraft.getInstance();
        if (!event.isUseItem() || game.player == null || game.player.isSpectator() || !controlDown(game)) return;
        var hand = collectorHand(game.player);
        if (hand == null) return;

        event.setCanceled(true);
        event.setSwingHand(false);
        if (markedThisPress) return;
        markedThisPress = true;
        PacketDistributor.sendToServer(new TrainCaptureCornerPayload(hand == InteractionHand.OFF_HAND));
    }

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        var game = Minecraft.getInstance();
        if (!game.options.keyUse.isDown() || !controlDown(game) || game.screen != null) markedThisPress = false;
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
        var game = Minecraft.getInstance();
        if (game.player == null || game.level == null) return;
        var hand = collectorHand(game.player);
        if (hand == null) return;
        var stack = game.player.getItemInHand(hand);
        var first = TrainCollectorItem.corner(stack, game.level);
        boolean air = controlDown(game);
        var target = air ? TrainCollectorItem.airCorner(game.player)
            : game.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK
                ? hit.getBlockPos() : null;
        if (first == null && (!air || target == null)) return;
        AABB box = new AABB(first == null ? target : first);
        if (first != null && target != null) {
            var selection = TrainCapture.bounds(first, target);
            if (TrainCapture.withinLimit(selection)) box = selection;
        }
        var camera = event.getCamera().getPosition();
        var buffers = game.renderBuffers().bufferSource();
        var lines = RenderType.lines();
        LevelRenderer.renderLineBox(event.getPoseStack(), buffers.getBuffer(lines),
            box.inflate(0.005).move(-camera.x, -camera.y, -camera.z), 1f, 0.72f, 0.28f, 1f);
        buffers.endBatch(lines);
    }

    @Nullable
    private static InteractionHand collectorHand(Player player) {
        var collector = SkyrailItems.TRAIN_COLLECTOR.get();
        if (player.getMainHandItem().is(collector)) return InteractionHand.MAIN_HAND;
        return player.getOffhandItem().is(collector) ? InteractionHand.OFF_HAND : null;
    }

    private static boolean controlDown(Minecraft game) {
        long window = game.getWindow().getWindow();
        return InputConstants.isKeyDown(window, GLFW.GLFW_KEY_LEFT_CONTROL)
            || InputConstants.isKeyDown(window, GLFW.GLFW_KEY_RIGHT_CONTROL);
    }

    private TrainCollectorOutline() {}
}
