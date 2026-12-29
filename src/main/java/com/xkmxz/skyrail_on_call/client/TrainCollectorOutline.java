package com.xkmxz.skyrail_on_call.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import com.xkmxz.skyrail_on_call.item.SkyrailItems;
import com.xkmxz.skyrail_on_call.item.TrainCollectorItem;
import com.xkmxz.skyrail_on_call.item.TrainExpansionToolItem;
import com.xkmxz.skyrail_on_call.server.train.capture.TrainCapture;
import com.xkmxz.skyrail_on_call.server.train.capture.TrainCaptureCornerPayload;
import java.util.HashSet;
import java.util.OptionalDouble;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.core.BlockPos;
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
    private static final RenderType CONFIRMATION_LINES = RenderType.create(
        Skyrail_on_call.ID + ":expansion_confirmation", DefaultVertexFormat.POSITION_COLOR_NORMAL,
        VertexFormat.Mode.LINES, 1536, RenderType.CompositeState.builder()
            .setShaderState(RenderStateShard.RENDERTYPE_LINES_SHADER)
            .setLineState(new RenderStateShard.LineStateShard(OptionalDouble.of(3)))
            .setDepthTestState(RenderStateShard.NO_DEPTH_TEST)
            .setWriteMaskState(RenderStateShard.COLOR_WRITE)
            .setCullState(RenderStateShard.NO_CULL)
            .createCompositeState(false));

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
        renderExpansion(event, game);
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

    private static void renderExpansion(RenderLevelStageEvent event, Minecraft game) {
        var player = game.player;
        var tool = SkyrailItems.TRAIN_EXPANSION_TOOL.get();
        var stack = player.getMainHandItem().is(tool) ? player.getMainHandItem() : player.getOffhandItem();
        if (!stack.is(tool)) return;
        var outline = TrainExpansionToolItem.expansionOutline(stack, game.level.dimension().location().toString());
        if (outline == null) return;
        var end = outline.second();
        if (end == null) {
            end = game.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK
                ? hit.getBlockPos() : outline.first();
        }
        var camera = event.getCamera().getPosition();
        var buffers = game.renderBuffers().bufferSource();
        var lines = RenderType.lines();
        var vertices = buffers.getBuffer(lines);
        LevelRenderer.renderLineBox(event.getPoseStack(), vertices,
            new AABB(outline.first()).minmax(new AABB(end)).inflate(0.01).move(-camera.x, -camera.y, -camera.z),
            1f, 0.72f, 0.28f, 1f);
        var excluded = new HashSet<Long>();
        for (long packed : outline.excluded()) excluded.add(packed);
        for (long packed : outline.blocks()) {
            if (excluded.contains(packed)) continue;
            var pos = BlockPos.of(packed);
            if (pos.distToCenterSqr(camera.x, camera.y, camera.z) > 64 * 64) continue;
            LevelRenderer.renderLineBox(event.getPoseStack(), vertices,
                new AABB(pos).inflate(0.018).move(-camera.x, -camera.y, -camera.z), 0.35f, 1f, 0.48f, 1f);
        }
        buffers.endBatch(lines);
        if (outline.confirmationStation() != null) {
            renderConfirmationStation(event, game, outline.confirmationStation());
        }
    }

    private static void renderConfirmationStation(RenderLevelStageEvent event, Minecraft game, BlockPos station) {
        var camera = event.getCamera().getPosition();
        var buffers = game.renderBuffers().bufferSource();
        var vertices = buffers.getBuffer(CONFIRMATION_LINES);
        var pose = event.getPoseStack();
        var box = new AABB(station).inflate(0.06).move(-camera.x, -camera.y, -camera.z);
        LevelRenderer.renderLineBox(pose, vertices, box, 0.18f, 0.85f, 1f, 1f);

        // 从编辑站顶部向上延伸，远处也能看清方向。
        float x = (float) (station.getX() + 0.5 - camera.x);
        float y = (float) (box.maxY);
        float z = (float) (station.getZ() + 0.5 - camera.z);
        vertices.addVertex(pose.last(), x, y, z).setColor(0.18f, 0.85f, 1f, 1f).setNormal(pose.last(), 0, 1, 0);
        vertices.addVertex(pose.last(), x, y + 4, z).setColor(0.18f, 0.85f, 1f, 1f).setNormal(pose.last(), 0, 1, 0);
        buffers.endBatch(CONFIRMATION_LINES);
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
