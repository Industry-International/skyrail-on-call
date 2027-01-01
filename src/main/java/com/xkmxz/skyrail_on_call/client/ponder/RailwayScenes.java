package com.xkmxz.skyrail_on_call.client.ponder;

import static com.xkmxz.skyrail_on_call.client.ponder.RailwayModel.*;

import com.simibubi.create.AllBlocks;
import com.xkmxz.skyrail_on_call.item.SkyrailItems;
import net.createmod.catnip.math.Pointing;
import net.createmod.ponder.api.PonderPalette;
import net.createmod.ponder.api.scene.SceneBuilder;
import net.createmod.ponder.api.scene.SceneBuildingUtil;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

final class RailwayScenes {
    private RailwayScenes() {}

    static void binding(SceneBuilder scene, SceneBuildingUtil util) {
        var model = new RailwayModel(scene, util, "binding", "Choosing a stopping point");
        model.click(RAIL).withItem(SkyrailItems.CALL_SIGN.toStack());
        model.outline(RAIL, RAIL, PonderPalette.GREEN);
        model.explain(RAIL,
            "Right-click a straight Create track with a Call Sign to choose where trains stop.");
        model.click(SIGN.below()).withItem(SkyrailItems.CALL_SIGN.toStack());
        model.show(SIGN);
        model.line(SIGN, RAIL);
        model.explain(SIGN,
            "Place the sign beside the track within 16 blocks of the chosen point.");
        model.outline(RAIL.west(4), RAIL.east(4), PonderPalette.BLUE);
        model.explain(RAIL,
            "Without a selection, the sign searches within 8 blocks for the nearest usable track.");
        scene.markAsFinished();
    }

    static void platform(SceneBuilder scene, SceneBuildingUtil util) {
        var model = new RailwayModel(scene, util, "platform", "Linking a Create station");
        model.show(PLATFORM);
        model.click(PLATFORM).withItem(SkyrailItems.CALL_SIGN.toStack());
        model.explain(PLATFORM,
            "Leave assembly mode, then right-click the station with a Call Sign.");
        model.show(SIGN);
        model.click(SIGN).withItem(SkyrailItems.CALL_SIGN.toStack()).whileSneaking();
        model.line(PLATFORM, SIGN);
        model.explain(SIGN,
            "Place a sign within 16 blocks, or sneak and right-click an existing sign to link it.");
        var car = model.car(0);
        model.move(car, 7, 0);
        model.line(PLATFORM, RAIL.east(2));
        model.explain(PLATFORM,
            "Arriving trains now follow the stopping point and approach direction of the station.");
        scene.markAsFinished();
    }

    static void summon(SceneBuilder scene, SceneBuildingUtil util) {
        var model = new RailwayModel(scene, util, "summon", "Calling and boarding a temporary train");
        model.show(SIGN);
        model.click(SIGN);
        model.explain(SIGN,
            "Right-click with an empty hand to activate the stop. Open it again and choose Direct Call.");
        model.outline(RAIL.west(9), RAIL, PonderPalette.GREEN);
        model.explain(RAIL,
            "Leave enough clear track for the entire train to enter without crossing a fork.");
        var car = model.car(0);
        model.move(car, 5, 0);
        model.click(SEAT.east(5));
        model.explain(SEAT.east(5),
            "Right-click a seat. The train departs in the direction it arrived from.");
        model.move(car, 4, 0);
        model.explain(SEAT.east(9),
            "After the last rider leaves a direct call, the train slows down. An idle temporary train is eventually reclaimed.");
        scene.world().hideIndependentSection(car, Direction.UP);
        scene.idle(20);
        scene.markAsFinished();
    }

    static void queue(SceneBuilder scene, SceneBuildingUtil util) {
        var model = new RailwayModel(scene, util, "queue", "Sharing one pickup point");
        model.show(SIGN);
        var first = model.car(0);
        model.move(first, 5, 0);
        model.click(SIGN);
        model.explain(SIGN,
            "Requests for the same stop queue in order. Check your position in the trip view.");
        model.outline(RAIL, RAIL, PonderPalette.RED);
        model.explain(RAIL,
            "The stop stays reserved until the rear of the first train has travelled 32 blocks past it.");
        model.move(first, 5, 0);
        scene.world().hideIndependentSection(first, Direction.EAST);
        scene.idle(20);
        var next = model.car(0);
        model.move(next, 5, 0);
        model.explain(SIGN,
            "The next train can enter once its departure area and approach are clear.");
        scene.markAsFinished();
    }

    static void claim(SceneBuilder scene, SceneBuildingUtil util) {
        var model = new RailwayModel(scene, util, "claim", "Claiming a temporary train");
        model.car(0);
        model.click(SEAT).whileSneaking();
        model.explain(SEAT,
            "Sneak and right-click a temporary carriage, or open Nearby Trains in your personal register within 16 blocks.");
        scene.overlay().showControls(Vec3.atCenterOf(CAB), Pointing.DOWN, 50).withItem(SkyrailItems.TRAIN_REGISTER.toStack());
        model.explain(CAB,
            "Check the train number. Move the required materials into the payment slots and confirm the claim.");
        model.outline(new BlockPos(0, 2, 6), new BlockPos(4, 4, 8), PonderPalette.GREEN);
        model.explain(SEAT,
            "The train is now listed under your name and stays in the world when empty.");
        scene.markAsFinished();
    }

    static void admin(SceneBuilder scene, SceneBuildingUtil util) {
        var model = new RailwayModel(scene, util, "admin", "Registering a train for a player");
        model.car(0);
        model.car(10);
        model.click(SEAT).withItem(SkyrailItems.TRAIN_REGISTRY_MANAGER.toStack());
        model.explain(SEAT,
            "With permission level 2, right-click the Registry Manager. Search by owner, name or UUID.");
        model.outline(new BlockPos(10, 2, 6), new BlockPos(14, 4, 8), PonderPalette.BLUE);
        model.explain(SEAT.east(10),
            "In the nearby list, check the train and choose an online player as its owner.");
        model.explain(SEAT.east(10),
            "Admin registration waives the fee. The 16-block range and player limit still apply.");
        scene.markAsFinished();
    }

    static void remote(SceneBuilder scene, SceneBuildingUtil util) {
        var model = new RailwayModel(scene, util, "remote", "Calling a claimed train to your location");
        var car = model.car(0);
        model.click(RAIL.below()).withItem(SkyrailItems.TRAIN_REGISTER.toStack());
        model.explain(RAIL,
            "Stand near a railway, open your register and choose Remote Call for an empty claimed train.");
        model.line(CAB, RAIL);
        model.explain(RAIL,
            "The train targets a reachable track near your position at the time of the call. No station is needed.");
        model.move(car, 5, 0);
        model.outline(RAIL, RAIL, PonderPalette.RED);
        model.explain(CAB.east(5),
            "Emergency Stop cancels navigation and cruise, releases the driver and pauses the schedule.");
        scene.markAsFinished();
    }

    static void dispatch(SceneBuilder scene, SceneBuildingUtil util) {
        var model = new RailwayModel(scene, util, "dispatch", "Planning a pickup");
        model.show(SIGN);
        model.show(SIGN.east(4));
        var car = model.car(0);
        model.click(SEAT).withItem(SkyrailItems.TRAIN_REGISTER.toStack());
        model.explain(SEAT,
            "Select an available train in the register and choose a boarding station for pickup.");
        model.line(CAB, SIGN);
        model.explain(SIGN,
            "Check the pickup leg in the route preview. Confirm and wait at the boarding station.");
        model.move(car, 5, 0);
        model.click(SEAT.east(5));
        model.line(SIGN, SIGN.east(4));
        model.explain(SEAT.east(5),
            "If you selected a destination, board the train to start the passenger leg.");
        model.move(car, 4, 0);
        scene.markAsFinished();
    }

    static void release(SceneBuilder scene, SceneBuildingUtil util) {
        var model = new RailwayModel(scene, util, "release", "Releasing ownership or deleting a train");
        model.car(0);
        var other = model.car(10);
        model.outline(new BlockPos(0, 2, 6), new BlockPos(4, 4, 8), PonderPalette.GREEN);
        model.explain(SEAT,
            "Confirm Release Claim in the train details to free a slot. The train stays where it is.");
        model.outline(new BlockPos(10, 2, 6), new BlockPos(14, 4, 8), PonderPalette.RED);
        model.explain(SEAT.east(10),
            "To remove a train completely, first let everyone off. Check its identity before confirming deletion.");
        scene.world().hideIndependentSection(other, Direction.UP);
        scene.idle(18);
        model.explain(RAIL.east(3),
            "Deletion frees a slot and removes the train. Claim materials are not refunded.");
        scene.markAsFinished();
    }

    static void navigation(SceneBuilder scene, SceneBuildingUtil util) {
        var model = new RailwayModel(scene, util, "navigation", "Navigating to another stop");
        model.show(SIGN);
        model.show(SIGN.east(4));
        model.click(SIGN);
        model.explain(SIGN,
            "Activate both stops by visiting them. At your starting sign choose Call and Navigate.");
        model.line(SIGN, SIGN.east(4));
        model.explain(SIGN.east(4),
            "Drag the map, scroll to zoom, then select a destination. Apply the route and confirm the trip.");
        var car = model.car(0);
        model.move(car, 5, 0);
        model.click(SEAT.east(5));
        model.explain(SEAT.east(5),
            "Board at the pickup stop. Check the trip view for the remaining distance.");
        model.move(car, 4, 0);
        model.explain(SIGN.east(4),
            "Even if you get off early, the trip completes when the train stops at its destination.");
        scene.markAsFinished();
    }

    static void driving(SceneBuilder scene, SceneBuildingUtil util) {
        var model = new RailwayModel(scene, util, "driving", "Taking control and cruising");
        var car = model.car(0);
        model.click(CAB);
        model.explain(CAB,
            "Right-click the Create controls on a Skyrail train to take over. Use movement keys to drive and steer.");
        model.move(car, 2, 0);
        scene.overlay().showControls(Vec3.atCenterOf(CAB.east(2)), Pointing.DOWN, 50).scroll();
        model.explain(CAB.east(2),
            "Press B to cruise in first gear. Scroll through five gears, from 20% to 100% of the cruise limit.");
        model.move(car, 4, 0);
        model.explain(CAB.east(6),
            "Press B again, drive forward or backward, or brake to return to manual control.");
        scene.markAsFinished();
    }

    static void stops(SceneBuilder scene, SceneBuildingUtil util) {
        var model = new RailwayModel(scene, util, "stops", "Stopping at signs and stations");
        model.show(SIGN);
        model.show(PLATFORM);
        var car = model.car(0);
        model.line(CAB, RAIL);
        model.explain(CAB,
            "While driving manually, hold Space near a stop to approach a bound track or Create station.");
        model.move(car, 5, 0);
        model.outline(RAIL, RAIL, PonderPalette.GREEN);
        model.explain(RAIL,
            "Hold until stopped. Cruise stops automatically and normally waits 30 seconds.");
        model.line(SIGN, PLATFORM);
        model.explain(PLATFORM,
            "Tap N to skip the next stop or end the current wait.");
        model.move(car, 2, 0);
        model.explain(CAB.east(7),
            "Hold N for settings. Change dwell time, skip all stops or reverse after stopping.");
        scene.markAsFinished();
    }

    static void signals(SceneBuilder scene, SceneBuildingUtil util) {
        var model = new RailwayModel(scene, util, "signals", "Reading signals and keeping distance");
        model.show(SIGNAL);
        var rear = model.car(0);
        var lead = model.car(10);
        model.move(rear, 2, 0);
        model.outline(SIGNAL, SIGNAL, PonderPalette.RED);
        model.explain(SIGNAL,
            "When stopped, check the driving hint for a redstone lock, occupied section or reserved path.");
        model.outline(RAIL.west(2), RAIL, PonderPalette.RED);
        model.explain(RAIL,
            "With active protection enabled, the approaching train brakes before reaching a protected train, even under manual control.");
        scene.world().hideIndependentSection(lead, Direction.EAST);
        scene.idle(20);
        model.outline(SIGNAL, SIGNAL, PonderPalette.GREEN);
        model.explain(SIGNAL,
            "Wait for the route to clear. Skipping a station does not override signals or collision protection.");
        model.move(rear, 5, 0);
        scene.markAsFinished();
    }

    static void passing(SceneBuilder scene, SceneBuildingUtil util) {
        var model = new RailwayModel(scene, util, "passing", "Resolving a single-track standoff");
        var blue = model.car(0);
        model.car(10);
        model.move(blue, 2, 0);
        model.outline(RAIL.west(2), RAIL, PonderPalette.RED);
        model.explain(RAIL,
            "When two navigating trains block each other, dispatch first looks for a detour.");
        model.line(CAB.east(2), CAB.west(4));
        model.explain(CAB.east(2),
            "If a safe siding is available behind one train, it can reverse to give way. Watch the trip status.");
        model.move(blue, -2, 0);
        model.explain(CAB,
            "Manual and cruise-only trains do not reverse automatically. Leave space for the other train.");
        scene.markAsFinished();
    }

    static void maintenance(SceneBuilder scene, SceneBuildingUtil util) {
        var model = new RailwayModel(scene, util, "maintenance", "Managing a stop");
        model.show(SIGN);
        model.click(SIGN);
        model.explain(SIGN,
            "The station owner or an administrator can rename the stop from its sign.");
        var car = model.car(0);
        model.move(car, 5, 0);
        model.outline(new BlockPos(5, 2, 6), new BlockPos(9, 4, 8), PonderPalette.BLUE);
        model.explain(SEAT.east(5),
            "Remove Nearest Temporary Train checks the closest train within 16 blocks. It must be idle, empty and from this stop.");
        model.click(SIGN);
        model.explain(SIGN,
            "Check the name and distance before confirming. A busy or claimed train blocks removal.");
        scene.world().hideIndependentSection(car, Direction.UP);
        scene.idle(18);
        scene.markAsFinished();
    }

    static void display(SceneBuilder scene, SceneBuildingUtil util) {
        var model = new RailwayModel(scene, util, "display", "Displaying station and signal information");
        model.show(SIGN);
        model.show(PLATFORM);
        model.click(SIGN).withItem(AllBlocks.DISPLAY_LINK.asStack());
        model.explain(SIGN,
            "Select a display target with a Create Display Link, then attach the link to a Call Sign or station.");
        var car = model.car(0);
        model.move(car, 5, 0);
        model.line(SIGN, CAB.east(5));
        model.explain(SIGN,
            "Choose a Skyrail source for the stop name, dispatch status, arriving train or signal wait time.");
        model.show(SIGNAL);
        model.click(SIGNAL).withItem(AllBlocks.DISPLAY_LINK.asStack());
        model.explain(SIGNAL,
            "Attach another link to a signal to see occupancy, reservations or why a train is waiting.");
        scene.markAsFinished();
    }

    static void coordinates(SceneBuilder scene, SceneBuildingUtil util) {
        var model = new RailwayModel(scene, util, "coordinates", "Navigating to coordinates");
        var car = model.car(0);
        model.click(SEAT).withItem(SkyrailItems.TRAIN_REGISTER.toStack());
        model.explain(SEAT,
            "Open navigation from the register or manager. Choose a train and switch to Coordinates.");
        var target = RAIL.south(2);
        model.outline(target, target, PonderPalette.BLUE);
        model.line(target, RAIL);
        model.explain(target,
            "Enter whole numbers for X, Y and Z. Check which nearby track the route preview selects.");
        model.outline(RAIL, RAIL, PonderPalette.GREEN);
        model.explain(RAIL,
            "Apply the destination and confirm the trip. If unreachable, try a point on the same connected railway.");
        model.move(car, 5, 0);
        scene.markAsFinished();
    }

    static void onboard(SceneBuilder scene, SceneBuildingUtil util) {
        var model = new RailwayModel(scene, util, "onboard", "Choosing a destination on board");
        var car = model.car(0);
        model.show(SIGN);
        model.click(SEAT);
        model.explain(SEAT,
            "On a train you can configure, hold N to open train settings. Select station navigation.");
        model.line(CAB, RAIL);
        model.explain(SIGN,
            "Choose an activated stop on the map. Check the route from your train before starting.");
        model.move(car, 5, 0);
        model.outline(RAIL, RAIL, PonderPalette.GREEN);
        model.explain(RAIL,
            "Use the trip view to follow progress or cancel the trip if your plans change.");
        scene.markAsFinished();
    }
}
