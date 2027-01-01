package com.xkmxz.skyrail_on_call.client.ponder;

import net.createmod.catnip.math.Pointing;
import net.createmod.ponder.api.PonderPalette;
import net.createmod.ponder.api.element.ElementLink;
import net.createmod.ponder.api.element.InputElementBuilder;
import net.createmod.ponder.api.element.WorldSectionElement;
import net.createmod.ponder.api.scene.SceneBuilder;
import net.createmod.ponder.api.scene.SceneBuildingUtil;
import net.createmod.ponder.api.scene.Selection;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

// railway.nbt 中两节车厢分别占据 x=0..4、10..14，站台设施按教程单独显示。
final class RailwayModel {
    static final BlockPos SIGN = new BlockPos(9, 2, 5);
    static final BlockPos RAIL = new BlockPos(9, 1, 7);
    static final BlockPos PLATFORM = new BlockPos(11, 2, 5);
    static final BlockPos EDITOR = new BlockPos(6, 2, 4);
    static final BlockPos SIGNAL = new BlockPos(8, 2, 5);
    static final BlockPos CAB = new BlockPos(4, 3, 7);
    static final BlockPos SEAT = new BlockPos(2, 3, 7);

    private final SceneBuilder scene;
    private final SceneBuildingUtil util;

    RailwayModel(SceneBuilder scene, SceneBuildingUtil util, String id, String title) {
        this.scene = scene;
        this.util = util;
        scene.title(id, title);
        scene.configureBasePlate(0, 0, 15);
        scene.scaleSceneView(0.75f);
        scene.showBasePlate();
        scene.world().showSection(util.select().layer(1), Direction.DOWN);
        scene.world().showSection(util.select().fromTo(0, 2, 10, 14, 3, 10), Direction.DOWN);
        scene.idle(15);
    }

    void show(BlockPos pos) {
        scene.world().showSection(util.select().position(pos), Direction.DOWN);
        scene.idle(10);
    }

    ElementLink<WorldSectionElement> car(int x) {
        var section = scene.world().showIndependentSection(util.select().fromTo(x, 2, 6, x + 4, 4, 8), Direction.DOWN);
        scene.idle(12);
        return section;
    }

    void move(ElementLink<WorldSectionElement> car, int x, int y) {
        int ticks = 8 * (Math.abs(x) + Math.abs(y));
        scene.world().moveSection(car, new Vec3(x, y, 0), ticks);
        scene.idle(ticks + 4);
    }

    InputElementBuilder click(BlockPos pos) {
        return scene.overlay().showControls(Vec3.atCenterOf(pos), Pointing.DOWN, 45).rightClick();
    }

    void outline(BlockPos from, BlockPos to, PonderPalette color) {
        Selection area = util.select().fromTo(from, to);
        scene.overlay().showOutline(color, area, area, 75);
    }

    void line(BlockPos from, BlockPos to) {
        scene.overlay().showBigLine(PonderPalette.GREEN, Vec3.atCenterOf(from), Vec3.atCenterOf(to), 75);
    }

    void explain(BlockPos pos, String text) {
        scene.overlay().showText(90).text(text).pointAt(Vec3.atCenterOf(pos)).attachKeyFrame();
        scene.idle(100);
    }
}
