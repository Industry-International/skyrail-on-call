package com.xkmxz.skyrail_on_call.train.template;

import com.xkmxz.skyrail_on_call.train.state.ClaimCost;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import javax.annotation.Nullable;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

public record TrainSeries(String id, Component label, List<CarriageRange> formation, List<Component> names,
                          @Nullable ClaimCost claimCost) {
    public ClaimCost effectiveClaimCost() {
        return claimCost == null ? ClaimCost.configuredDefault() : claimCost;
    }

    public record CarriageRange(TrainTemplate blueprint, int min, int max, boolean tail) {}

    public List<TrainTemplate> sample() {
        var result = new ArrayList<TrainTemplate>();
        for (var part : formation) {
            int count = ThreadLocalRandom.current().nextInt(part.min(), part.max() + 1);
            for (int i = 0; i < count; i++) {
                result.add(part.blueprint());
            }
        }
        return List.copyOf(result);
    }

    public List<TrainTemplate> minimum() {
        var result = new ArrayList<TrainTemplate>();
        for (var part : formation) {
            for (int i = 0; i < part.min(); i++) {
                result.add(part.blueprint());
            }
        }
        return List.copyOf(result);
    }

    public Component preview() {
        MutableComponent order = Component.empty();
        for (var part : formation) {
            if (part.max() == 0) {
                continue;
            }
            if (!order.getSiblings().isEmpty()) {
                order.append(" → ");
            }
            order.append(part.blueprint().name());
            if (part.min() != 1 || part.max() != 1) {
                order.append(part.min() == part.max() ? " ×" + part.min() : " ×" + part.min() + "–" + part.max());
            }
        }
        int min = formation.stream().mapToInt(CarriageRange::min).sum();
        int max = formation.stream().mapToInt(CarriageRange::max).sum();
        return Component.translatable("skyrail_on_call.template.formation", order,
            min == max ? Integer.toString(min) : min + "–" + max);
    }

    @Nullable
    public Component randomName() {
        return names.isEmpty() ? null : names.get(ThreadLocalRandom.current().nextInt(names.size())).copy();
    }
}
