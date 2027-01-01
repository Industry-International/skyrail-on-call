package com.xkmxz.skyrail_on_call.mixin.create;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.simibubi.create.content.trains.entity.Carriage;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import com.xkmxz.skyrail_on_call.server.train.journey.SignalControl;
import com.xkmxz.skyrail_on_call.server.train.journey.TrainSafety;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@SuppressWarnings("unused")
@Mixin(value = Carriage.class, remap = false)
abstract class CarriageTravelMixin {
    @WrapOperation(method = "travel", at = @At(value = "INVOKE",
        target = "Lcom/simibubi/create/content/trains/entity/TravellingPoint;travel("
            + "Lcom/simibubi/create/content/trains/graph/TrackGraph;D"
            + "Lcom/simibubi/create/content/trains/entity/TravellingPoint$ITrackSelector;"
            + "Lcom/simibubi/create/content/trains/entity/TravellingPoint$IEdgePointListener;"
            + "Lcom/simibubi/create/content/trains/entity/TravellingPoint$ITurnListener;"
            + "Lcom/simibubi/create/content/trains/entity/TravellingPoint$IPortalListener;)D"))
    private double skyrail$guardTravel(TravellingPoint point, TrackGraph graph, double distance,
            TravellingPoint.ITrackSelector selector, TravellingPoint.IEdgePointListener signals,
            TravellingPoint.ITurnListener turns, TravellingPoint.IPortalListener portals,
            Operation<Double> original, @Local(argsOnly = true) Level level) {
        if (!level.isClientSide && distance != 0) {
            var carriage = (Carriage) (Object) this;
            distance = TrainSafety.limitTravel(carriage.train, point, distance);
            if (distance != 0) distance = SignalControl.limitTravel(carriage.train, point, distance);
        }
        var edge = point.edge;
        double position = point.position;
        double travelled = original.call(point, graph, distance, selector, signals, turns, portals);
        if (!level.isClientSide && (edge != point.edge || position != point.position)) {
            var carriage = (Carriage) (Object) this;
            var dimension = edge == point.edge && edge != null && !edge.isInterDimensional() && point.node1 != null
                ? point.node1.getLocation().getDimension() : null;
            ((TrainRuntime.Motion) carriage.train).skyrail$wheelMoved(dimension);
        }
        return travelled;
    }
}
