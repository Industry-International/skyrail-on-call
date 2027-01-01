package com.xkmxz.skyrail_on_call.server.menu;

import java.util.Objects;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.Tag;

/** 路线引用只在菜单补丁的基准版本内有效。先还原正式路线，再还原预检路线。 */
final class NavigationRoutes {
    private static final String ROUTE = "RouteCurves";
    private static final String CHECK = "MapCheck";
    private static final byte PREVIOUS_CHECK = 1;
    private static final byte PREVIOUS_ROUTE = 2;
    private static final byte CURRENT_ROUTE = 3;

    static int compact(CompoundTag previous, CompoundTag next, CompoundTag changes) {
        Tag preview = previous.getCompound(CHECK).get(ROUTE);
        int saved = 0;
        if (changes.get(ROUTE) instanceof LongArrayTag route && route.equals(preview)) {
            changes.putByte(ROUTE, PREVIOUS_CHECK);
            saved += 3 + route.size() * Long.BYTES;
        }

        CompoundTag check = changes.getCompound(CHECK);
        if (!(check.get(ROUTE) instanceof LongArrayTag geometry)) return saved;
        byte source;
        if (geometry.equals(preview)) source = PREVIOUS_CHECK;
        else if (geometry.equals(next.get(ROUTE))) source = CURRENT_ROUTE;
        else if (geometry.equals(previous.get(ROUTE))) source = PREVIOUS_ROUTE;
        else return saved;

        // 顶层差量与服务端快照共享子标签，单独复制预检元数据。
        var metadata = new CompoundTag();
        for (String key : check.getAllKeys()) {
            if (!ROUTE.equals(key)) metadata.put(key, Objects.requireNonNull(check.get(key)));
        }
        metadata.putByte(ROUTE, source);
        changes.put(CHECK, metadata);
        return saved + 3 + geometry.size() * Long.BYTES;
    }

    static boolean expand(CompoundTag previous, CompoundTag next) {
        Tag preview = previous.getCompound(CHECK).get(ROUTE);
        if (next.contains(ROUTE, Tag.TAG_BYTE)) {
            if (next.getByte(ROUTE) != PREVIOUS_CHECK || !(preview instanceof LongArrayTag)) return false;
            next.put(ROUTE, preview);
        }
        CompoundTag check = next.getCompound(CHECK);
        if (!check.contains(ROUTE, Tag.TAG_BYTE)) return true;
        Tag source = switch (check.getByte(ROUTE)) {
            case PREVIOUS_CHECK -> preview;
            case PREVIOUS_ROUTE -> previous.get(ROUTE);
            case CURRENT_ROUTE -> next.get(ROUTE);
            default -> null;
        };
        if (!(source instanceof LongArrayTag)) return false;
        check.put(ROUTE, source);
        return true;
    }

    private NavigationRoutes() {}
}
