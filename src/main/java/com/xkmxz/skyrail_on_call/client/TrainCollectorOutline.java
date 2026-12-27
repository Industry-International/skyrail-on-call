package com.xkmxz.skyrail_on_call.client;

import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import com.xkmxz.skyrail_on_call.item.SkyrailItems;
import com.xkmxz.skyrail_on_call.item.TrainCollectorItem;
import com.xkmxz.skyrail_on_call.server.train.capture.TrainCapture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

@EventBusSubscriber(modid = Skyrail_on_call.ID, value = Dist.CLIENT)
public final class TrainCollectorOutline {
    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
        var game = Minecraft.getInstance();
        if (game.player == null || game.level == null) return;
        var stack = game.player.getMainHandItem();
        if (!stack.is(SkyrailItems.TRAIN_COLLECTOR.get())) stack = game.player.getOffhandItem();
        if (!stack.is(SkyrailItems.TRAIN_COLLECTOR.get())) return;
        var first = TrainCollectorItem.corner(stack, game.level);
        if (first == null) return;
        AABB box = new AABB(first);
        if (game.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK) {
            var selection = TrainCapture.bounds(first, hit.getBlockPos());
            if (TrainCapture.withinLimit(selection)) box = selection;
        }
        var camera = event.getCamera().getPosition();
        var buffers = game.renderBuffers().bufferSource();
        var lines = RenderType.lines();
        LevelRenderer.renderLineBox(event.getPoseStack(), buffers.getBuffer(lines),
            box.inflate(0.005).move(-camera.x, -camera.y, -camera.z), 1f, 0.72f, 0.28f, 1f);
        buffers.endBatch(lines);
    }

    private TrainCollectorOutline() {}
}
