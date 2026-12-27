package com.xkmxz.skyrail_on_call.server.train.capture;

import com.mojang.logging.LogUtils;
import com.simibubi.create.Create;
import com.simibubi.create.content.contraptions.Contraption;
import com.simibubi.create.content.trains.entity.Carriage;
import com.simibubi.create.content.trains.entity.CarriageContraption;
import com.simibubi.create.content.trains.entity.CarriageContraptionEntity;
import com.simibubi.create.content.trains.entity.Train;
import com.xkmxz.skyrail_on_call.mixin.create.CarriageAccess;
import com.xkmxz.skyrail_on_call.server.menu.TrainCaptureMenu;
import com.xkmxz.skyrail_on_call.train.template.CapturedTemplates;
import com.xkmxz.skyrail_on_call.train.template.StylePackDraft;
import com.xkmxz.skyrail_on_call.train.template.TemplateValidationException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;

public final class TrainCapture {
    private static final Logger LOGGER = LogUtils.getLogger();
    public static final int MAX_SELECTION = 128;
    public static final int MAX_CANDIDATES = 32;

    public static boolean allowed(ServerPlayer player) {
        return player.hasPermissions(2) || player.server.isSingleplayerOwner(player.getGameProfile());
    }

    public static AABB bounds(BlockPos first, BlockPos second) {
        return new AABB(first).minmax(new AABB(second));
    }

    public static boolean withinLimit(AABB box) {
        return box.getXsize() <= MAX_SELECTION && box.getYsize() <= MAX_SELECTION && box.getZsize() <= MAX_SELECTION;
    }

    public static void select(ServerPlayer player, BlockPos first, BlockPos second) {
        AABB box = bounds(first, second);
        if (!withinLimit(box)) {
            player.displayClientMessage(label("selection_limit", MAX_SELECTION), true);
            return;
        }
        var trains = new LinkedHashSet<Train>();
        for (var entity : player.serverLevel().getEntitiesOfClass(CarriageContraptionEntity.class, box)) {
            var train = Create.RAILWAYS.trains.get(entity.trainId);
            if (train != null) trains.add(train);
        }
        if (trains.isEmpty() || trains.size() > MAX_CANDIDATES) {
            player.displayClientMessage(trains.isEmpty() ? label("empty") : label("too_many", MAX_CANDIDATES), true);
            return;
        }
        TrainCaptureMenu.open(player, List.copyOf(trains), trains.size() == 1 ? 0 : -1);
    }

    public record Part(Component result, CapturedTemplates.Part blueprint) {}

    public static List<Part> snapshot(ServerLevel level, Train train) {
        var result = new ArrayList<Part>();
        if (train.carriages.isEmpty() || train.carriages.size() > StylePackDraft.MAX_CARRIAGES) return result;
        boolean multi = train.carriages.size() > 1;
        for (int index = 0; index < train.carriages.size(); index++) {
            try {
                var carriage = train.carriages.get(index);
                var body = readBody(level, carriage);
                if (body == null || body.getBlocks().isEmpty() || body.getAssemblyDirection() == null) {
                    result.add(new Part(label("missing_body"), null));
                    continue;
                }
                var part = CapturedTemplates.capture(body.getBlocks().values(), body.getAssemblyDirection().getOpposite(),
                    index == 0, multi);
                result.add(new Part(label("valid", label(part.front().getName())), part));
            } catch (TemplateValidationException invalid) {
                result.add(new Part(invalid.reason(), null));
            } catch (RuntimeException failure) {
                LOGGER.warn("Could not read carriage {} of train {}", index + 1, train.id, failure);
                result.add(new Part(label("missing_body"), null));
            }
        }
        return List.copyOf(result);
    }

    private static CarriageContraption readBody(ServerLevel level, Carriage carriage) {
        var entity = carriage.anyAvailableEntity();
        if (entity != null && !entity.isRemoved() && entity.getContraption() instanceof CarriageContraption live) {
            return live;
        }
        // Create persists this same contraption when discarding the live entity at a chunk boundary.
        var saved = ((CarriageAccess) carriage).skyrail$storedEntity().getCompound("Contraption").copy();
        return !saved.isEmpty() && Contraption.fromNBT(level, saved, false) instanceof CarriageContraption restored
            ? restored : null;
    }

    public static Component label(String key, Object... args) {
        return Component.translatable("skyrail_on_call.capture." + key, args);
    }

    private TrainCapture() {}
}
