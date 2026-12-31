package com.xkmxz.skyrail_on_call.server.train.capture;

import com.mojang.logging.LogUtils;
import com.simibubi.create.Create;
import com.simibubi.create.content.contraptions.Contraption;
import com.simibubi.create.content.contraptions.MountedStorageManager;
import com.simibubi.create.content.contraptions.glue.SuperGlueEntity;
import com.simibubi.create.content.trains.bogey.AbstractBogeyBlock;
import com.simibubi.create.content.trains.bogey.AbstractBogeyBlockEntity;
import com.simibubi.create.content.trains.entity.Carriage;
import com.simibubi.create.content.trains.entity.CarriageContraption;
import com.simibubi.create.content.trains.entity.CarriageContraptionEntity;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.foundation.blockEntity.IMultiBlockEntityContainer;
import com.xkmxz.skyrail_on_call.mixin.create.CarriageAccess;
import com.xkmxz.skyrail_on_call.mixin.create.ContraptionAccess;
import com.xkmxz.skyrail_on_call.server.menu.TrainCaptureMenu;
import com.xkmxz.skyrail_on_call.train.template.CapturedTemplates;
import com.xkmxz.skyrail_on_call.train.template.StylePackDraft;
import com.xkmxz.skyrail_on_call.train.template.TemplateValidationException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import net.createmod.catnip.levelWrappers.SchematicLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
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
        //noinspection resource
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
        for (int index = 0; index < train.carriages.size(); index++) {
            try {
                var carriage = train.carriages.get(index);
                var body = readBody(level, carriage);
                if (body == null || body.getBlocks().isEmpty() || body.getAssemblyDirection() == null) {
                    result.add(new Part(label("missing_body"), null));
                    continue;
                }
                var part = export(level, carriage, body, index == 0, train.carriages.size() > 1);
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

    private static CapturedTemplates.Part export(ServerLevel level, Carriage carriage, CarriageContraption body,
                                                 boolean head, boolean stylePack) {
        var bounds = BoundingBox.encapsulatingPositions(body.getBlocks().keySet()).orElseThrow();
        if (stylePack && (bounds.getXSpan() > 64 || bounds.getYSpan() > 64 || bounds.getZSpan() > 64)) {
            throw new TemplateValidationException("size");
        }
        BlockPos origin = new BlockPos(bounds.minX(), bounds.minY(), bounds.minZ());
        var schematic = new SchematicLevel(level);
        // Unmount a copy of the live storage into a separate schematic world.
        var storageTag = new CompoundTag();
        body.writeStorage(storageTag, level.registryAccess(), false);
        var storage = new MountedStorageManager();
        storage.read(storageTag, level.registryAccess(), false, body);
        var front = body.getAssemblyDirection().getOpposite();
        var blocks = new ArrayList<StructureBlockInfo>(body.getBlocks().size());
        var fluids = storage.getFluids().storages;
        var items = storage.getAllItemStorages();
        for (var info : body.getBlocks().values()) {
            schematic.setBlock(info.pos().subtract(origin), info.state(), 2);
        }
        for (var info : body.getBlocks().values()) {
            BlockPos pos = info.pos().subtract(origin);
            CompoundTag nbt = info.nbt() == null ? null : info.nbt().copy();
            var entity = schematic.getBlockEntity(pos);
            if (entity instanceof AbstractBogeyBlockEntity bogey && info.state().getBlock() instanceof AbstractBogeyBlock<?>) {
                if (nbt == null) nbt = bogey.saveWithId(level.registryAccess());
                var actual = info.pos().equals(BlockPos.ZERO) ? carriage.leadingBogey() : carriage.trailingBogey();
                if (actual != null && actual.bogeyData != null) {
                    nbt.put(AbstractBogeyBlockEntity.BOGEY_DATA_KEY, actual.bogeyData.copy());
                }
            }
            if (entity instanceof IMultiBlockEntityContainer && nbt != null && !nbt.contains("LastKnownPos")) {
                var controller = NbtUtils.readBlockPos(nbt, "Controller");
                if (controller.isPresent()) {
                    nbt.put("Controller", NbtUtils.writeBlockPos(controller.get().subtract(origin)));
                    nbt.put("LastKnownPos", NbtUtils.writeBlockPos(pos));
                }
            }
            // 结构中的普通方块可能没有方块实体。
            //noinspection ConstantValue
            if (entity != null && (items.containsKey(info.pos()) || fluids.containsKey(info.pos()))) {
                if (nbt != null) entity.loadWithComponents(nbt.copy(), level.registryAccess());
                storage.unmount(schematic, info, pos, entity);
                nbt = entity.saveWithId(level.registryAccess());
            }
            blocks.add(new StructureBlockInfo(pos, info.state(), nbt));
        }
        var entities = new ListTag();
        var region = new AABB(0, 0, 0, bounds.getXSpan(), bounds.getYSpan(), bounds.getZSpan());
        for (AABB glue : ((ContraptionAccess) body).skyrail$superglue()) {
            AABB shifted = glue.move(-origin.getX(), -origin.getY(), -origin.getZ());
            if (!shifted.intersects(region)) continue;
            var entity = new SuperGlueEntity(schematic, shifted.intersect(region));
            var data = new CompoundTag();
            if (!entity.save(data)) continue;
            BlockPos pos = entity.blockPosition();
            var position = new ListTag();
            position.add(DoubleTag.valueOf(entity.getX()));
            position.add(DoubleTag.valueOf(entity.getY()));
            position.add(DoubleTag.valueOf(entity.getZ()));
            var blockPos = new ListTag();
            blockPos.add(IntTag.valueOf(pos.getX()));
            blockPos.add(IntTag.valueOf(pos.getY()));
            blockPos.add(IntTag.valueOf(pos.getZ()));
            var entry = new CompoundTag();
            entry.put("pos", position);
            entry.put("blockPos", blockPos);
            entry.put("nbt", data);
            entities.add(entry);
        }
        return CapturedTemplates.capture(blocks, entities, front, head, stylePack);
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
