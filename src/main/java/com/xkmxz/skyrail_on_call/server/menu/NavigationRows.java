package com.xkmxz.skyrail_on_call.server.menu;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import javax.annotation.Nullable;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/** 行号只在同一版快照内有效。增删或重排时用稳定键查找旧行，再发送新顺序。 */
final class NavigationRows {
    private static final List<String> TABLES = List.of("Stations", "TrainRows");

    private static final int MIN_ROW_BYTES = 64;

    private record StationKey(String dimension, long pos) {}

    private static Object key(String table, CompoundTag row) {
        return table.equals("Stations") ? new StationKey(row.getString("Dimension"), row.getLong("Pos"))
            : row.getUUID("Train");
    }

    static int compact(CompoundTag previous, CompoundTag changes) {
        int saved = 0;
        for (String table : TABLES) {
            if (!changes.contains(table, Tag.TAG_LIST) || !previous.contains(table, Tag.TAG_LIST)) continue;
            ListTag before = previous.getList(table, Tag.TAG_COMPOUND);
            ListTag after = changes.getList(table, Tag.TAG_COMPOUND);
            if (before.isEmpty() || after.isEmpty()) continue;

            int[] indices = new int[after.size()];
            var rows = new ListTag();
            boolean reorder = before.size() != after.size();
            for (int i = 0; !reorder && i < after.size(); i++) {
                CompoundTag row = after.getCompound(i);
                CompoundTag old = before.getCompound(i);
                if (row.equals(old)) continue;
                reorder = !key(table, row).equals(key(table, old));
                indices[rows.size()] = i;
                rows.add(row);
            }
            if (reorder) {
                rows.clear();
                var positions = new HashMap<Object, Integer>();
                for (int i = 0; i < before.size(); i++) positions.put(key(table, before.getCompound(i)), i);
                for (int i = 0; i < after.size(); i++) {
                    CompoundTag row = after.getCompound(i);
                    Integer old = positions.get(key(table, row));
                    if (old != null && row.equals(before.get(old))) {
                        indices[i] = old;
                    } else {
                        // 负数按位取反后指向随包发送的新行。
                        indices[i] = ~rows.size();
                        rows.add(row);
                    }
                }
            } else {
                indices = Arrays.copyOf(indices, rows.size());
            }

            // 两类完整行均含位置或 UUID、名称和状态字段，至少 64 字节。扣除索引数组和字段开销。
            int benefit = (after.size() - rows.size()) * MIN_ROW_BYTES - 32 - 4 * indices.length;
            if (benefit <= 0) continue;
            saved += benefit;
            var patch = new CompoundTag();
            patch.putIntArray(reorder ? "Order" : "At", indices);
            patch.put("Rows", rows);
            changes.put(table, patch);
        }
        return saved;
    }

    /** 只修改刚合成的顶层快照，旧列表和行仍可能被地图界面引用。 */
    static boolean expand(CompoundTag previous, CompoundTag next) {
        for (String table : TABLES) {
            if (!next.contains(table, Tag.TAG_COMPOUND)) continue;
            if (!previous.contains(table, Tag.TAG_LIST)) return false;
            ListTag result = apply(previous.getList(table, Tag.TAG_COMPOUND), next.getCompound(table));
            if (result == null) return false;
            next.put(table, result);
        }
        return true;
    }

    @Nullable
    private static ListTag apply(ListTag before, CompoundTag patch) {
        var result = new ListTag();
        var rows = patch.getList("Rows", Tag.TAG_COMPOUND);
        if (patch.contains("Order", Tag.TAG_INT_ARRAY)) {
            for (int index : patch.getIntArray("Order")) {
                ListTag source = index < 0 ? rows : before;
                int offset = index < 0 ? ~index : index;
                if (offset >= source.size()) return null;
                result.add(source.get(offset));
            }
        } else {
            if (!patch.contains("At", Tag.TAG_INT_ARRAY)) return null;
            int[] at = patch.getIntArray("At");
            if (at.length != rows.size()) return null;
            result.addAll(before);
            for (int i = 0; i < at.length; i++) {
                if (at[i] < 0 || at[i] >= result.size()) return null;
                result.set(at[i], rows.get(i));
            }
        }
        return result;
    }

    private NavigationRows() {}
}
