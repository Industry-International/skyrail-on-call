package com.xkmxz.skyrail_on_call.mixin.create;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.simibubi.create.content.trains.entity.Carriage;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.xkmxz.skyrail_on_call.server.train.journey.ApproachRoute;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainPhase;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainRuntime;
import com.xkmxz.skyrail_on_call.server.train.motion.MotionResolver;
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
            TravellingPoint.ITrackSelector trackSelector, TravellingPoint.IEdgePointListener signalListener,
            TravellingPoint.ITurnListener turnListener, TravellingPoint.IPortalListener portalListener,
            Operation<Double> original, @Local(argsOnly = true) Level level,
            @Local(argsOnly = true, ordinal = 0) TravellingPoint frontCarriage,
            @Local(argsOnly = true, ordinal = 1) TravellingPoint backCarriage,
            @Local(name = "prevPoint") TravellingPoint previousPoint,
            @Local(name = "nextPoint") TravellingPoint nextPoint) {
        if (level.isClientSide)
            return original.call(point, graph, distance, trackSelector, signalListener, turnListener, portalListener);
        var previous = TrainRuntime.enterMovement(TrainPhase.TRAVEL);
        try {
            if (distance != 0) {
                // 注入方法在目标 Carriage 实例上执行。
                //noinspection DataFlowIssue
                var carriage = (Carriage) (Object) this;
                // Match the neighbour used by Create to build the selected front/back selector.
                var follow = distance > 0
                    ? (previousPoint != null ? previousPoint : frontCarriage)
                    : (nextPoint != null ? nextPoint : backCarriage);
                if (follow == null && distance > 0) {
                    trackSelector = ApproachRoute.control(carriage.train, point, trackSelector);
                }
                distance = MotionResolver.limitTravel(carriage.train, point, distance, follow);
            }
            var edge = point.edge;
            double position = point.position;
            double travelled = original.call(point, graph, distance, trackSelector, signalListener, turnListener, portalListener);
            if (edge != point.edge || position != point.position) {
                //noinspection DataFlowIssue
                var carriage = (Carriage) (Object) this;
                var dimension = edge == point.edge && edge != null && !edge.isInterDimensional() && point.node1 != null
                    ? point.node1.getLocation().getDimension() : null;
                ((TrainRuntime.Motion) carriage.train).skyrail$wheelMoved(dimension);
            }
            return travelled;
        } finally {
            TrainRuntime.leaveMovement(previous);
        }
    }
}
