package com.xkmxz.skyrail_on_call.server.train.component;

import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.physics.PhysicsDrivingComponents;
import com.xkmxz.skyrail_on_call.server.train.safety.BodyComponents;
import com.xkmxz.skyrail_on_call.server.train.signal.SignalControl;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/** 每个服务端一组稀疏组件。按实际列车实例存取，避免同 UUID 的替换车继承旧组件。 */
public final class JourneyComponents {
    public final DrivingComponents driving = new DrivingComponents();
    public final SafetyComponents safety = new SafetyComponents();
    public final TrafficComponents traffic = new TrafficComponents();
    public final NavigationComponents navigation = new NavigationComponents();
    public final BodyComponents spatial = new BodyComponents();
    public final MotionComponents motion = new MotionComponents();
    public final SignalComponents<SignalControl.Scan> signals = new SignalComponents<>();
    public final PhysicsDrivingComponents physics = new PhysicsDrivingComponents();

    public record BodyStatistics(long queries, long builds, long updates) {}

    public BodyStatistics bodyStatistics() {
        return spatial.statistics();
    }

    public void finishMotion() {
        motion.finishTick();
    }

    public void clearBodies() {
        spatial.clearBodies();
    }

    public void moved(Train train) {
        spatial.moved(train);
    }

    public void moved(Train train, ResourceKey<Level> dimension) {
        spatial.moved(train, dimension);
    }

    public void registryChanged(Train train) {
        spatial.registryChanged(train);
    }

    public void protectionChanged(Train train) {
        spatial.protectionChanged(train);
    }

    public void close() {
        signals.close();
        clearBodies();
        finishMotion();
    }

    public void detach(Train train) {
        driving.detach(train);
        signals.detach(train);
        safety.detach(train);
        motion.detach(train);
        traffic.detach(train);
        navigation.detach(train);
    }
}
