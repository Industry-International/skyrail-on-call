package com.xkmxz.skyrail_on_call.server.train.component;

import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.server.train.physics.PhysicsDrivingComponents;
import com.xkmxz.skyrail_on_call.server.train.runtime.ComponentLifecycle;
import com.xkmxz.skyrail_on_call.server.train.safety.BodyComponents;
import com.xkmxz.skyrail_on_call.server.train.signal.SignalControl;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/** 每个服务端一组稀疏组件。按实际列车实例存取，避免同 UUID 的替换车继承旧组件。 */
public final class JourneyComponents {
    public final DrivingComponents driving;
    public final SafetyComponents safety;
    public final TrafficComponents traffic;
    public final NavigationComponents navigation;
    public final BodyComponents spatial;
    public final MotionComponents motion;
    public final SignalComponents<SignalControl.Scan> signals;
    public final PhysicsDrivingComponents physics;

    public JourneyComponents(ComponentLifecycle events) {
        // 驾驶会话释放控制权时仍需读取本刻约束，运动组件在其后释放。
        driving = new DrivingComponents(events);
        signals = new SignalComponents<>(events);
        safety = new SafetyComponents(events);
        motion = new MotionComponents(events);
        traffic = new TrafficComponents(events);
        navigation = new NavigationComponents(events);
        spatial = new BodyComponents(events);
        physics = new PhysicsDrivingComponents();
    }

    public record BodyStatistics(long queries, long builds, long updates) {}

    public BodyStatistics bodyStatistics() {
        return spatial.statistics();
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
}
