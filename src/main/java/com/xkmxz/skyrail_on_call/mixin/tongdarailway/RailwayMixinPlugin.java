package com.xkmxz.skyrail_on_call.mixin.tongdarailway;

import java.util.List;
import java.util.Set;
import net.neoforged.fml.loading.LoadingModList;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

public final class RailwayMixinPlugin implements IMixinConfigPlugin {
    private static final String PACKAGE = "com.xkmxz.skyrail_on_call.mixin.tongdarailway.";

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return switch (mixinClassName) {
            case PACKAGE + "RailwayFeatureMixin" -> version().contains(".skyexplorer.");
            case PACKAGE + "OfficialRailwayFeatureMixin" -> version().equals("1.1.6+mc21.1");
            case "com.xkmxz.skyrail_on_call.mixin.simurail.PhysicsBogeyAxleMixin" ->
                LoadingModList.get().getMods().stream().anyMatch(mod -> mod.getModId().equals("simurail"));
            default -> true;
        };
    }

    private static String version() {
        return LoadingModList.get().getMods().stream()
            .filter(mod -> mod.getModId().equals("tongdarailway"))
            .map(mod -> mod.getVersion().toString())
            .findFirst().orElse("");
    }

    @Override
    public void onLoad(String mixinPackage) {}

    @Override
    public String getRefMapperConfig() { return null; }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}

    @Override
    public List<String> getMixins() { return null; }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
}
