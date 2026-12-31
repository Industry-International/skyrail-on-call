package com.xkmxz.skyrail_on_call.client;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.trains.station.StationBlockEntity;
import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import com.xkmxz.skyrail_on_call.block.entity.CallSignEntity;
import com.xkmxz.skyrail_on_call.item.CallSignItem;
import com.xkmxz.skyrail_on_call.server.callsign.BindingActions;
import com.xkmxz.skyrail_on_call.server.callsign.BindingSelection;
import com.xkmxz.skyrail_on_call.server.callsign.CallSignActions;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

@EventBusSubscriber(modid = Skyrail_on_call.ID, value = Dist.CLIENT)
public final class BindingOverlay {
    private BindingOverlay() {}

    private static BindingSelection selection(Minecraft game) {
        var player = game.player;
        if (player == null || game.screen != null || game.options.hideGui) return null;
        var preview = BindingSelection.preview(player);
        if (preview == null) return null;
        if (preview.sign() && player.isHolding(AllBlocks.TRACK_STATION.asItem())) return preview;
        return player.isHolding(stack -> stack.getItem() instanceof CallSignItem) ? preview : null;
    }

    @SubscribeEvent
    public static void hint(RenderGuiEvent.Post event) {
        var game = Minecraft.getInstance();
        var selected = selection(game);
        if (selected == null || game.player == null) return;
        var g = event.getGuiGraphics();
        var font = game.font;
        var message = selected.sign() && game.player.getMainHandItem().is(AllBlocks.TRACK_STATION.asItem())
            ? BindingActions.text("use_platform") : BindingActions.text(selected.sign() ? "select_platform" : "select_sign");
        var lines = font.split(message, g.guiWidth() - 24);
        int center = g.guiWidth() / 2;
        int y = g.guiHeight() - 74 - lines.size() * 11;
        for (var line : lines) {
            int half = font.width(line) / 2 + 6;
            g.fill(center - half, y - 2, center + half, y + 10, 0xDA141512);
            g.drawCenteredString(font, line, center, y, 0xFFF4F1E8);
            y += 11;
        }
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
        var game = Minecraft.getInstance();
        var selected = selection(game);
        if (selected == null) return;
        var camera = event.getCamera().getPosition();
        var pose = event.getPoseStack();
        var buffers = game.renderBuffers().bufferSource();
        var lines = buffers.getBuffer(RenderType.lines());
        var first = selected.pos();
        LevelRenderer.renderLineBox(pose, lines, new AABB(first).inflate(0.02).move(camera.reverse()),
            0.96f, 0.8f, 0.46f, 1);
        BlockPos target = null;
        Component caption = null;
        if (game.level != null && game.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK) {
            var pos = hit.getBlockPos();
            var block = game.level.getBlockEntity(pos);
            if (selected.sign() && block instanceof StationBlockEntity || !selected.sign() && block instanceof CallSignEntity) {
                target = pos;
                double distance = Math.sqrt(first.distSqr(pos));
                boolean near = distance <= CallSignActions.MAX_BIND_DISTANCE;
                LevelRenderer.renderLineBox(pose, lines, new AABB(pos).inflate(0.025).move(camera.reverse()),
                    near ? 0.55f : 1, near ? 0.95f : 0.3f, 0.5f, 1);
                var from = Vec3.atCenterOf(first).subtract(camera);
                var delta = Vec3.atCenterOf(pos).subtract(camera).subtract(from);
                var normal = delta.normalize().toVector3f();
                for (double d = 0; near && d < distance; d += 0.2) {
                    var start = from.add(delta.scale(d / distance)).toVector3f();
                    var end = from.add(delta.scale(Math.min(1, (d + 0.12) / distance))).toVector3f();
                    lines.addVertex(pose.last(), start.x, start.y, start.z).setColor(0xFFF4CD76)
                        .setNormal(pose.last(), normal.x, normal.y, normal.z);
                    lines.addVertex(pose.last(), end.x, end.y, end.z).setColor(0xFFF4CD76)
                        .setNormal(pose.last(), normal.x, normal.y, normal.z);
                }
                var station = block instanceof StationBlockEntity entity ? entity.getStation() : null;
                var name = station != null ? Component.literal(station.name)
                    : BindingActions.text(selected.sign() ? "platform" : "sign");
                caption = near ? BindingActions.text("distance", name, Math.round(distance)) : BindingActions.text("range");
            }
        }
        buffers.endBatch(RenderType.lines());
        label(event, first, BindingActions.text(selected.sign() ? "chosen_sign" : "chosen_platform"), 0xFFF4CD76);
        if (target != null) label(event, target, caption, 0xFF92F5B3);
        buffers.endBatch();
    }

    private static void label(RenderLevelStageEvent event, BlockPos pos, Component text, int color) {
        var game = Minecraft.getInstance();
        var offset = Vec3.atCenterOf(pos).add(0, 0.77, 0).subtract(event.getCamera().getPosition());
        var pose = event.getPoseStack();
        pose.pushPose();
        pose.translate(offset.x, offset.y, offset.z);
        pose.mulPose(event.getCamera().rotation());
        pose.scale(-0.022f, -0.022f, 0.022f);
        String line = game.font.plainSubstrByWidth(text.getString(), 180);
        game.font.drawInBatch(line, -game.font.width(line) / 2f, 0, color, false, pose.last().pose(),
            game.renderBuffers().bufferSource(), Font.DisplayMode.SEE_THROUGH, 0xDA141512, LightTexture.FULL_BRIGHT);
        pose.popPose();
    }
}
