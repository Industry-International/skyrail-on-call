package com.xkmxz.skyrail_on_call.client.ponder;

import static com.xkmxz.skyrail_on_call.client.ponder.RailwayModel.*;

import com.xkmxz.skyrail_on_call.block.CallSigns;
import com.xkmxz.skyrail_on_call.item.SkyrailItems;
import net.createmod.catnip.math.Pointing;
import net.createmod.ponder.api.PonderPalette;
import net.createmod.ponder.api.scene.SceneBuilder;
import net.createmod.ponder.api.scene.SceneBuildingUtil;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.phys.Vec3;

final class WorkshopScenes {
    private WorkshopScenes() {}

    static void editing(SceneBuilder scene, SceneBuildingUtil util) {
        var model = new RailwayModel(scene, util, "editing", "Lifting and rebuilding a train");
        model.show(EDITOR);
        var car = model.car(0);
        model.click(EDITOR);
        model.explain(EDITOR,
            "Stop on level, axis-aligned track. End navigation, let riders off and open the Train Editor.");
        model.outline(new BlockPos(0, 2, 6), new BlockPos(4, 4, 8), PonderPalette.BLUE);
        model.explain(SEAT,
            "Select an editable summoned train. Check its outline and clear the space above it.");
        model.move(car, 0, 3);
        model.explain(SEAT.above(3),
            "Disassemble to lift the train three blocks. Edit the carriage and assign any new blocks.");
        model.click(EDITOR);
        model.explain(EDITOR,
            "Confirm pending changes and choose Reassemble on Original Track. No glue is needed.");
        model.move(car, 0, -3);
        scene.markAsFinished();
    }

    static void assignment(SceneBuilder scene, SceneBuildingUtil util) {
        var model = new RailwayModel(scene, util, "assignment", "Assigning one new block");
        model.show(EDITOR);
        var car = model.car(0);
        model.move(car, 0, 3);
        model.click(EDITOR).withItem(SkyrailItems.TRAIN_EDITOR.toStack()).whileSneaking();
        model.explain(EDITOR,
            "Hold another Train Editor and sneak-right-click the active editor to bind this editing session.");
        var lamp = new BlockPos(2, 6, 6);
        scene.world().setBlock(lamp, Blocks.SEA_LANTERN.defaultBlockState(), false);
        model.show(lamp);
        model.click(lamp).withItem(SkyrailItems.TRAIN_EDITOR.toStack());
        model.explain(lamp,
            "Right-click the new block first, such as this lamp.");
        model.click(lamp.below()).withItem(SkyrailItems.TRAIN_EDITOR.toStack());
        model.line(lamp, lamp.below());
        model.explain(lamp.below(),
            "Then right-click an original block of the target carriage. Repeat for each addition.");
        model.click(lamp).withItem(SkyrailItems.TRAIN_EDITOR.toStack()).whileSneaking();
        model.explain(lamp,
            "Sneak-right-click another block to exit assignment mode.");
        scene.markAsFinished();
    }

    static void expansion(SceneBuilder scene, SceneBuildingUtil util) {
        var model = new RailwayModel(scene, util, "expansion", "Adding a group of blocks");
        model.show(EDITOR);
        var car = model.car(0);
        model.move(car, 0, 3);
        var tool = SkyrailItems.TRAIN_EXPANSION_TOOL.toStack();
        var first = new BlockPos(1, 6, 6);
        var last = first.east(2);
        model.click(first.below()).withItem(tool);
        model.explain(first.below(),
            "After disassembly, right-click an original block with the Expansion Tool to select its carriage.");
        var windows = util.select().fromTo(first, last);
        scene.world().setBlocks(windows, Blocks.LIGHT_BLUE_STAINED_GLASS.defaultBlockState(), false);
        scene.world().showSection(windows, Direction.DOWN);
        model.click(first).withItem(tool);
        model.outline(first, last, PonderPalette.BLUE);
        model.explain(first,
            "Right-click two opposite corners around the new blocks. Ctrl plus scroll adjusts air selection distance.");
        model.click(last).withItem(tool).whileSneaking();
        model.outline(last, last, PonderPalette.RED);
        model.explain(last,
            "Sneak-right-click a candidate to exclude or restore it. Sneak-right-click air to start over.");
        model.click(EDITOR).withItem(tool);
        model.outline(first, last.west(), PonderPalette.GREEN);
        model.explain(EDITOR,
            "Return to the same editor. Check the carriage number and block count, then confirm the expansion.");
        scene.markAsFinished();
    }

    static void physics(SceneBuilder scene, SceneBuildingUtil util) {
        var model = new RailwayModel(scene, util, "physics", "Driving a Simurail train");
        scene.world().setBlock(CAB, CallSigns.SIMURAIL_DRIVER_CONSOLE.get().defaultBlockState()
            .setValue(HorizontalDirectionalBlock.FACING, Direction.WEST), false);
        var car = model.car(0);
        model.line(CAB, CAB.west(3));
        model.explain(CAB,
            "On a Skyrail Simurail train, align the console with an enabled powered bogey.");
        model.click(CAB);
        model.explain(CAB,
            "Right-click to drive. Use W and S for traction, A and D to steer, and Space to brake.");
        model.move(car, 3, 0);
        scene.overlay().showControls(Vec3.atCenterOf(CAB.east(3)), Pointing.DOWN, 50).scroll();
        model.explain(CAB.east(3),
            "Press B to cruise and scroll to change gears. Forward, backward or brake returns to manual control.");
        model.show(SIGN);
        model.move(car, 2, 0);
        model.explain(SIGN,
            "Tap N in cruise to skip a stop, hold N for settings, or sneak to leave the controls.");
        scene.markAsFinished();
    }

    static void capture(SceneBuilder scene, SceneBuildingUtil util) {
        var model = new RailwayModel(scene, util, "capture", "Selecting a train and saving a schematic");
        model.car(0);
        var first = new BlockPos(0, 2, 6);
        var last = new BlockPos(4, 4, 8);
        var collector = SkyrailItems.TRAIN_COLLECTOR.toStack();
        model.click(first).withItem(collector);
        model.explain(first,
            "With permission level 2, right-click the first corner near a loaded Create train.");
        model.click(last).withItem(collector);
        model.outline(first, last, PonderPalette.BLUE);
        model.explain(last,
            "Right-click the opposite corner. The selection must intersect the carriage. Ctrl allows air selection.");
        model.outline(first, last, PonderPalette.GREEN);
        model.explain(SEAT,
            "Choose the train if several match. For a single carriage, enter a schematic name and save to schematics/.");
        scene.markAsFinished();
    }

    static void pack(SceneBuilder scene, SceneBuildingUtil util) {
        var model = new RailwayModel(scene, util, "pack", "Saving a multi-car style pack");
        var head = model.car(0);
        model.move(head, 3, 0);
        model.car(10);
        model.outline(new BlockPos(3, 2, 6), new BlockPos(14, 4, 8), PonderPalette.BLUE);
        model.explain(SEAT.east(3),
            "Select a multi-car train with the Collector. Check the order and orientation of every carriage.");
        model.line(SEAT.east(3), SEAT.east(10));
        model.explain(SEAT.east(10),
            "Enter a unique series ID and select the temporary pack or an available existing pack.");
        model.show(SIGN);
        model.click(SIGN);
        model.explain(SIGN,
            "Save the consist. Check its pack and weight in the generation settings before calling a new train.");
        scene.markAsFinished();
    }

    static void generation(SceneBuilder scene, SceneBuildingUtil util) {
        var model = new RailwayModel(scene, util, "generation", "Choosing which trains can spawn");
        model.car(0);
        model.car(10);
        model.outline(new BlockPos(0, 2, 6), new BlockPos(4, 4, 8), PonderPalette.BLUE);
        model.explain(SEAT,
            "In the temporary train generation settings, enable the train groups you want to offer.");
        model.outline(new BlockPos(10, 2, 6), new BlockPos(14, 4, 8), PonderPalette.GREEN);
        model.explain(SEAT.east(10),
            "Direct weighting puts all eligible groups in one draw. A weight of two gives twice the chance of one.");
        model.show(SIGN);
        model.line(SIGN, SEAT.east(10));
        model.explain(SIGN,
            "Pack weighting chooses a pack first, then a group inside it. Save the settings before calling a new train.");
        scene.markAsFinished();
    }
}
