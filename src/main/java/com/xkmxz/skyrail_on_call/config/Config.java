package com.xkmxz.skyrail_on_call.config;

import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import com.xkmxz.skyrail_on_call.server.train.runtime.TrainTimings.Stage;
import java.util.EnumMap;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import net.neoforged.fml.event.config.ModConfigEvent;
import java.util.Locale;
import com.xkmxz.skyrail_on_call.train.template.TrainTemplates;
import java.util.List;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.ModConfigSpec;

public final class Config {
    private static final ModConfigSpec SPEC;
    private static final ModConfigSpec.BooleanValue REMOTE_ADMIN;
    private static final ModConfigSpec.BooleanValue MONITOR;
    private static final ModConfigSpec.BooleanValue NETWORK;
    public static final ModConfigSpec.IntValue BROADCAST_DELIVERIES;
    public static final ModConfigSpec.IntValue BROADCAST_KIB;
    public static final ModConfigSpec.IntValue BROADCAST_BURST;
    public static final ModConfigSpec.IntValue BROADCAST_PRIORITY;
    public static final ModConfigSpec.BooleanValue ESTIMATOR_ENABLED;
    public static final ModConfigSpec.IntValue ESTIMATOR_WINDOW;
    public static final ModConfigSpec.IntValue ESTIMATOR_MARGIN;
    public static final ModConfigSpec.BooleanValue DIAGNOSTICS_ENABLED;
    public static final ModConfigSpec.BooleanValue NAV_BUDGET;
    public static final ModConfigSpec.IntValue NAV_THRESHOLD;
    public static final ModConfigSpec.IntValue NAV_RATE;
    public static final ModConfigSpec.IntValue NAV_BURST;
    public static final ModConfigSpec.IntValue NAV_GLOBAL;
    public static final ModConfigSpec.IntValue NAV_DELAY;
    public static final ModConfigSpec.IntValue BROADCAST_DELAY;
    public static final ModConfigSpec.IntValue PREVIEW_BUDGET;
    public static final ModConfigSpec.IntValue PREVIEW_REQUESTS;

    record Values(long version, long reload, Map<String, Long> modules,
                          Map<ModConfigSpec.ConfigValue<?>, Object> fields) {
        UUID revision(String scope, UUID session) {
            long revision = scope.equals("all") ? version : modules.getOrDefault(scope, reload);
            return UUID.nameUUIDFromBytes((session + ":" + scope + ":" + revision).getBytes(StandardCharsets.UTF_8));
        }
    }

    private record TickValues(Thread owner, Values values) {}
    private static final Map<ModConfigSpec.ConfigValue<?>, Object> DEFAULTS;
    private static volatile Values accepted;
    private static volatile TickValues published;
    private static volatile ModConfig fileConfig;
    private static volatile boolean recoveryRequired;

    public record Version(String scope, UUID revision, UUID session) {}

    public static Version version(String scope) {
        UUID session = ConfigHistory.session();
        return new Version(scope, accepted.revision(scope, session), session);
    }

    static Version resultVersion(Version version) {
        return new Version(version.scope(), accepted.revision(version.scope(), version.session()), version.session());
    }

    static boolean isStale(Version version) {
        return !ConfigHistory.active(version.session()) || revisionChanged(version);
    }

    static boolean revisionChanged(Version version) {
        return !accepted.revision(version.scope(), version.session()).equals(version.revision());
    }

    public static void loaded(ModConfigEvent.Loading event) {
        readLoaded(event);
    }

    public static void reloaded(ModConfigEvent.Reloading event) {
        if (event.getConfig() != fileConfig) return;
        var previous = accepted;
        if (recoveryRequired && previous != null && previous.fields.equals(loadedFields()))
            recoveryRequired = false;
    }

    private static void readLoaded(ModConfigEvent event) {
        if (event.getConfig().getSpec() != SPEC) return;
        fileConfig = event.getConfig();
        var previous = accepted;
        var fields = loadedFields();
        if (recoveryRequired) {
            if (previous.fields.equals(fields)) recoveryRequired = false;
            return;
        }
        if (previous == null || !previous.fields.equals(fields)) {
            long next = previous == null ? 0 : previous.version + 1;
            accept(new Values(next, next, Map.of(), fields));
        }
    }

    private static Map<ModConfigSpec.ConfigValue<?>, Object> loadedFields() {
        var fields = new HashMap<ModConfigSpec.ConfigValue<?>, Object>();
        for (var field : DEFAULTS.keySet()) {
            Object value = field.get();
            fields.put(field, value instanceof List<?> list ? List.copyOf(list) : value);
        }
        return Map.copyOf(fields);
    }

    static boolean loadedValuesChanged() {
        return !accepted.fields.equals(loadedFields());
    }

    static ModConfig fileConfig() {
        return fileConfig;
    }

    static boolean recoveryRequired() {
        return recoveryRequired;
    }

    static void freeze() {
        recoveryRequired = true;
    }

    static Map<ModConfigSpec.ConfigValue<?>, Object> configuredValues() {
        return accepted.fields;
    }

    static <T> void apply(ModConfigSpec.ConfigValue<T> field, Object value) {
        @SuppressWarnings("unchecked")
        T typed = (T) value;
        field.set(typed);
    }

    static Values prepareValues(List<Change> changes) {
        var previous = accepted;
        long next = previous.version + 1;
        var fields = new HashMap<>(previous.fields);
        var modules = new HashMap<>(previous.modules);
        for (var change : changes) {
            var field = change.field();
            fields.put(field, change.value());
            String scope = field == PACK_WEIGHTS || field == ENABLED_GROUPS ? "generation" : remoteModule(field);
            modules.put(scope, next);
        }
        var prepared = new Values(next, previous.reload, Map.copyOf(modules), Map.copyOf(fields));
        requireComplete(prepared);
        return prepared;
    }

    static void accept(Values values) {
        accepted = values;
    }

    private static void requireComplete(Values values) {
        if (!values.fields.keySet().equals(DEFAULTS.keySet()))
            throw new IllegalStateException("Incomplete common configuration snapshot");
    }

    public static boolean publishTick() {
        var values = accepted;
        var previous = published;
        if (values == null || !values.fields.keySet().equals(DEFAULTS.keySet())
            || previous != null && previous.owner == Thread.currentThread() && previous.values == values)
            return false;
        published = new TickValues(Thread.currentThread(), values);
        return true;
    }

    public static void releaseTick() {
        published = null;
    }

    public static <T> T configured(ModConfigSpec.ConfigValue<T> field) {
        return read(field, accepted);
    }

    private static <T> T read(ModConfigSpec.ConfigValue<T> field, Values values) {
        // Each entry was read from, or written through, this same ConfigValue.
        @SuppressWarnings("unchecked")
        T value = (T) (values == null ? DEFAULTS : values.fields).get(field);
        return java.util.Objects.requireNonNull(value, () -> "Unregistered common config field: " + field.getPath());
    }

    public static <T> T runtime(ModConfigSpec.ConfigValue<T> field) {
        return read(field, runtimeValues());
    }

    private static Values runtimeValues() {
        var snapshot = published;
        return snapshot != null && snapshot.owner == Thread.currentThread() ? snapshot.values : accepted;
    }

    public static boolean monitorNetwork() {
        return runtime(MONITOR) && runtime(NETWORK);
    }

    public static final ModConfigSpec.IntValue SAMPLE_SECONDS;
    public static final ModConfigSpec.IntValue HISTORY_SIZE;
    private static final EnumMap<Stage, ModConfigSpec.BooleanValue> MODULES = new EnumMap<>(Stage.class);

    public static boolean monitorPreviews() {
        return runtime(MONITOR) && runtime(MODULES.get(Stage.NAVIGATION));
    }

    public static int monitoredStages() {
        if (!runtime(MONITOR)) return 0;
        int mask = 0;
        for (var entry : MODULES.entrySet()) {
            if (runtime(entry.getValue())) mask |= 1 << entry.getKey().ordinal();
        }
        return mask;
    }
    private static final ModConfigSpec.EnumValue<StationMode> STATION_MODE;
    private static final ModConfigSpec.IntValue EMPTY_TIMEOUT_SECONDS;
    private static final ModConfigSpec.IntValue DELETE_COOLDOWN_SECONDS;
    public static final int MAX_DELETE_COOLDOWN_SECONDS = 600;
    private static final ModConfigSpec.BooleanValue ALLOW_STANDARD_STATION_DISASSEMBLY;
    private static final ModConfigSpec.DoubleValue MAX_CRUISE_SPEED;
    private static final ModConfigSpec.DoubleValue MAX_PHYSICS_CRUISE_SPEED;
    private static final double MIN_CRUISE_SPEED = 1.0;
    private static final double CRUISE_SPEED_LIMIT = 40.0;
    public static final int MAX_STATION_STOP_SECONDS = 600;
    private static final ModConfigSpec.IntValue STATION_STOP_SECONDS;
    private static final ModConfigSpec.IntValue CLAIM_LIMIT;
    private static final ModConfigSpec.IntValue CLAIM_COST_COUNT;
    private static final ModConfigSpec.ConfigValue<String> CLAIM_COST_ITEM;
    private static final ModConfigSpec.ConfigValue<List<? extends String>> PACK_WEIGHTS;
    private static final ModConfigSpec.ConfigValue<List<? extends String>> ENABLED_GROUPS;

    public enum StationMode { AUTO, OFFICIAL, SKYEXPLORER, DISABLED }

    public enum Signal {
        SPAWN("spawnCheck"), CHAIN("chainCheck"), RESERVE("cruiseReservation"),
        WAIT("pauseTimeout"), PASSING("passingCheck");

        public final String key;
        public final String translation;
        private ModConfigSpec.BooleanValue value;

        Signal(String key) {
            this.key = key;
            translation = "skyrail_on_call.configuration.signals." + key;
        }

        public boolean enabled() {
            return runtime(value);
        }
    }

    public static final String WAIT_KEY = "skyrail_on_call.configuration.signals.maxWaitSeconds";
    public static final int DEFAULT_WAIT = 300, MIN_WAIT = 30, MAX_WAIT = 1800;
    private static final ModConfigSpec.IntValue MAX_WAIT_SECONDS;

    public static int maxWaitSeconds() {
        return runtime(MAX_WAIT_SECONDS);
    }

    public static int maxWaitTicks() {
        return maxWaitSeconds() * 20;
    }

    public static CompletableFuture<Void> saveSignals(java.util.Set<Signal> enabled, int seconds) {
        if (seconds < MIN_WAIT || seconds > MAX_WAIT) throw new IllegalArgumentException(WAIT_KEY);
        var changes = new java.util.ArrayList<Change>();
        changes.add(change(MAX_WAIT_SECONDS, seconds));
        for (Signal option : Signal.values()) changes.add(change(option.value, enabled.contains(option)));
        return commit(changes);
    }

    public static final int DEFAULT_SLOW = 32, MIN_SLOW = 8, MAX_SLOW = 64;
    public static final int DEFAULT_STOP = 16, MIN_STOP = 4, MAX_STOP = 32;
    private static final ModConfigSpec.BooleanValue PREVENT_COLLISIONS, INTERCEPT_COLLISIONS;
    private static final ModConfigSpec.IntValue SLOW_DISTANCE, STOP_DISTANCE;

    public static boolean preventCollisions() { return runtime(PREVENT_COLLISIONS); }
    public static boolean interceptCollisions() { return runtime(INTERCEPT_COLLISIONS); }
    public static int stopDistance() { return runtime(STOP_DISTANCE); }

    public static int slowDistance() {
        // 手动编辑 TOML 可能导致距离顺序颠倒，优先保留停车距离。
        return Math.max(runtime(SLOW_DISTANCE), stopDistance() + 1);
    }

    public static CompletableFuture<Void> saveSafety(boolean prevent, boolean intercept, int slow, int stop) {
        if (slow < MIN_SLOW || slow > MAX_SLOW || stop < MIN_STOP || stop > MAX_STOP || stop >= slow) {
            throw new IllegalArgumentException("Invalid safety distances");
        }
        return commit(List.of(change(PREVENT_COLLISIONS, prevent), change(INTERCEPT_COLLISIONS, intercept),
            change(SLOW_DISTANCE, slow), change(STOP_DISTANCE, stop)));
    }

    public enum Performance {
        DISPATCH_LIMIT("dispatchLimit", 8, 1, 16),
        CHUNKS("candidateChunks", 64, 16, 128),
        CHECKS("candidateChecks", 16, 1, 64),
        SNAPSHOTS("snapshotLimit", 64, 16, 256),
        PREPARATIONS("preparationLimit", 8, 1, 16),
        BUDGET("preparationMillis", 4, 1, 12),
        NAVIGATION("navigationTicks", 10, 2, 60),
        MEETINGS("meetingTicks", 5, 1, 20),
        CYCLES("cycleTicks", 20, 5, 100),
        PASSENGER_STATUS("passengerStatusTicks", 10, 2, 60),
        SIGNAL_SEARCH("signalSearchEdges", 256, 16, 4096),
        PROBES("dispatchProbes", 512, 32, 4096),
        REQUEST_PROBES("requestProbes", 128, 8, 1024),
        BRANCHES("approachBranches", 16, 1, 64),
        SIDE_STEPS("approachSteps", 2048, 128, 8192),
        DISTANCE("approachDistance", 256, 48, 256),
        DISPATCH_MS("dispatchMillis", 2, 1, 12),
        SAMPLES("candidateSamples", 512, 16, 4096),
        REVIEW("signalReviewWork", 4096, 64, 32768),
        SEARCH_LIMIT("signalSearchLimit", 4096, 64, 4096),
        APPROACH_SECONDS("approachSeconds", 120, 10, 1800),
        LOAD_SECONDS("callLoadSeconds", 15, 1, 120),
        CANDIDATE_SECONDS("candidateLoadSeconds", 4, 1, 60),
        PREP_SECONDS("callPrepareSeconds", 30, 5, 300),
        REROUTE_TICKS("rerouteTicks", 20, 1, 1200),
        APPROACH_CACHE("approachCacheCandidates", 16384, 0, 131072),
        PREVIEW_LIMIT("previewCacheLimit", 128, 0, 4096),
        DISK_MB("routeDiskMiB", 256, 0, 4096),
        DISK_DAYS("routeDiskDays", 30, 0, 3650),
        IO_BATCHES("cacheIoBatches", 4, 1, 32),
        CARRIAGE_READS("carriageReadsPerTick", 1, 1, 8),
        CARRIAGE_FILES("carriageFiles", 256, 0, 4096),
        GEOMETRY_CACHE("routeGeometryKiB", 4096, 0, 65536),
        WARMUP_STEPS("warmupSteps", 16, 0, 128),
        WARMUP_MS("warmupPauseMillis", 40, 5, 50),
        WARMUP_MICROS("warmupMicros", 250, 50, 2000),
        WARMUP_RESUME_MS("warmupResumeMillis", 35, 1, 49),
        WARMUP_HEALTHY("warmupHealthyTicks", 40, 1, 1200);

        public final String key;
        public final int initial;
        public final int min;
        public final int max;
        private ModConfigSpec.IntValue value;

        Performance(String key, int initial, int min, int max) {
            this.key = key;
            this.initial = initial;
            this.min = min;
            this.max = max;
        }

        public int get() {
            return runtime(value);
        }
    }

    public static CompletableFuture<Void> savePerformance(java.util.Map<Performance, Integer> settings) {
        settings.forEach((option, value) -> {
            if (value < option.min || value > option.max) throw new IllegalArgumentException(option.key);
        });
        if (settings.getOrDefault(Performance.WARMUP_RESUME_MS, configured(Performance.WARMUP_RESUME_MS.value))
            >= settings.getOrDefault(Performance.WARMUP_MS, configured(Performance.WARMUP_MS.value)))
            throw new IllegalArgumentException("warmupResumeMillis");
        return commit(settings.entrySet().stream().map(entry -> change(entry.getKey().value, entry.getValue())).toList());
    }

    public record Settings(int emptySeconds, double maxSpeed, double maxPhysicsSpeed, int stopSeconds, int deleteCooldownSeconds,
                           int claimLimit, ResourceLocation costItem, int costCount, TrainGeneration generation,
                           StationMode stationMode, boolean blockSummonedTrainDisassembly) {}

    static {
        var builder = new ModConfigSpec.Builder();
        builder.translation("skyrail_on_call.configuration.temporaryTrain").push("temporaryTrain");
        EMPTY_TIMEOUT_SECONDS = builder
            .comment("临时列车持续无人乘坐多久后回收，单位为秒。按每秒 20 个游戏刻计算。")
            .translation("skyrail_on_call.configuration.emptyTimeoutSeconds")
            .defineInRange("emptyTimeoutSeconds", 120, 1, Integer.MAX_VALUE);
        DELETE_COOLDOWN_SECONDS = builder
            .comment("同一叫车牌成功删除临时列车后的共享冷却时间，单位为秒。")
            .translation("skyrail_on_call.configuration.deleteCooldownSeconds")
            .defineInRange("deleteCooldownSeconds", 15, 1, MAX_DELETE_COOLDOWN_SECONDS);
        MAX_CRUISE_SPEED = builder
            .comment("列车自动巡航的最高速度，单位为格/秒。驾驶台的五挡使用此上限。")
            .translation("skyrail_on_call.configuration.maxCruiseSpeed")
            .defineInRange("maxCruiseSpeed", 12.0, MIN_CRUISE_SPEED, CRUISE_SPEED_LIMIT);
        MAX_PHYSICS_CRUISE_SPEED = builder
            .comment("航空学列车的最高速度，单位为格/秒。自动巡航五挡和手动驾驶共用此上限。")
            .translation("skyrail_on_call.configuration.maxPhysicsCruiseSpeed")
            .defineInRange("maxPhysicsCruiseSpeed", 6.0, MIN_CRUISE_SPEED, CRUISE_SPEED_LIMIT);
        STATION_STOP_SECONDS = builder.translation("skyrail_on_call.configuration.stationStopSeconds")
            .defineInRange("stationStopSeconds", 30, 1, MAX_STATION_STOP_SECONDS);
        ALLOW_STANDARD_STATION_DISASSEMBLY = builder
            .comment("设为 true 时，允许机械动力列车站解除组装召唤列车。")
            .define("allowStandardStationDisassembly", false);
        // 列表由模组界面维护，保留 NeoForge 的空新增项工厂。
        //noinspection DataFlowIssue
        PACK_WEIGHTS = builder.comment("Pack IDs with a global weight, as pack_id=weight. Omit to weight groups directly.")
            .defineListAllowEmpty("packWeights", List.of(), null, TrainGeneration::validPack);
        //noinspection DataFlowIssue
        ENABLED_GROUPS = builder.comment("Train groups as template_id=weight or pack_id:series_id=weight. Negative weights keep a group disabled.")
            .defineListAllowEmpty("enabledGroups", List.of(TrainTemplates.EXAMPLE_SERIES + "=1"),
                null, TrainGeneration::validGroup);
        builder.pop();
        builder.translation("skyrail_on_call.configuration.trainClaims").push("trainClaims");
        CLAIM_LIMIT = builder.translation("skyrail_on_call.configuration.claimLimit")
            .defineInRange("maxPerPlayer", 3, 0, Integer.MAX_VALUE);
        CLAIM_COST_ITEM = builder.translation("skyrail_on_call.configuration.claimCostItem")
            .define("costItem", "minecraft:gold_ingot",
                value -> value instanceof String id && ResourceLocation.tryParse(id) != null);
        CLAIM_COST_COUNT = builder.translation("skyrail_on_call.configuration.claimCostCount")
            .defineInRange("costCount", 16, 1, Integer.MAX_VALUE);
        builder.pop();
        builder.push("stationGeneration");
        STATION_MODE = builder.comment("自动挂牌模式。AUTO 按已安装的通达铁路版本选择。指定版本不匹配时跳过挂牌。")
            .defineEnum("mode", StationMode.AUTO);
        builder.pop();
        String performanceKey = "skyrail_on_call.configuration.performance";
        builder.translation(performanceKey).push("performance");
        for (var option : Performance.values()) {
            String key = performanceKey + "." + option.key;
            option.value = builder.translation(key)
                .comment(BundledLanguages.comments(key + ".tooltip"))
                .defineInRange(option.key, option.initial, option.min, option.max);
        }
        builder.pop();
        builder.comment("列车性能图表历史，由逻辑服务端采集。").push("monitor");
        MONITOR = builder.comment("无玩家查看时也持续采样。关闭后清空服务端图表历史，保留文字查询计时。")
            .define("enabled", true);
        NETWORK = builder.comment("按秒统计最近 60 秒云轨网络载荷与 Create 广播次数。").define("network", true);
        SAMPLE_SECONDS = builder.comment("每条记录覆盖的秒数。").defineInRange("sampleSeconds", 5, 1, 300);
        HISTORY_SIZE = builder.comment("服务端保留的最近记录条数。").defineInRange("historySize", 720, 1, 3600);
        builder.comment("按模块记录每刻平均耗时及峰值。").push("modules");
        for (Stage stage : Stage.values()) {
            MODULES.put(stage, builder.define(stage.name().toLowerCase(Locale.ROOT), true));
        }
        builder.pop(2);
        builder.push("navigationPreview");
        PREVIEW_BUDGET = builder.comment("每刻导航预检计算时间软预算，单位毫秒。").defineInRange("budgetMillis", 3, 1, 20);
        PREVIEW_REQUESTS = builder.comment("每刻最多完成的导航预检请求数。").defineInRange("requestsPerTick", 4, 1, 64);
        builder.pop();
        builder.push("broadcast");
        BROADCAST_DELIVERIES = builder.comment("每刻列车广播接收人次软上限，0 关闭。首次发布、移除和到期更新优先。")
            .defineInRange("deliveriesPerTick", 128, 0, 1000000);
        BROADCAST_KIB = builder.comment("每刻预计下行载荷 KiB 软上限，按编组长度和编码样本估算，0 关闭。")
            .defineInRange("kibPerTick", 256, 0, 1048576);
        BROADCAST_DELAY = builder.comment("合并更新最多推迟的服务端刻数，0 表示当刻发送。")
            .defineInRange("maxDelayTicks", 5, 0, 100);
        BROADCAST_BURST = builder.defineInRange("burstTicks", 2, 1, 20);
        BROADCAST_PRIORITY = builder.defineInRange("priorityDelayTicks", 2, 0, 100);
        builder.pop();
        builder.push("networkEstimator");
        ESTIMATOR_ENABLED = builder.define("enabled", true);
        ESTIMATOR_WINDOW = builder.defineInRange("sampleWindow", 64, 8, 512);
        ESTIMATOR_MARGIN = builder.defineInRange("safetyMarginPercent", 10, 0, 100);
        builder.pop();
        builder.push("networkDiagnostics");
        DIAGNOSTICS_ENABLED = builder.define("enabled", true);
        builder.pop();
        builder.push("navigationBudget");
        NAV_BUDGET = builder.define("enabled", true);
        NAV_THRESHOLD = builder.defineInRange("thresholdKiB", 16, 0, 1024);
        NAV_RATE = builder.defineInRange("kibPerSecond", 256, 0, 1048576);
        NAV_BURST = builder.defineInRange("burstKiB", 128, 1, 1048576);
        NAV_GLOBAL = builder.defineInRange("globalKibPerSecond", 4096, 0, 1048576);
        NAV_DELAY = builder.defineInRange("maxDelayTicks", 10, 0, 100);
        builder.pop();
        builder.translation("skyrail_on_call.configuration.signals").push("signals");
        for (var option : Signal.values()) {
            option.value = builder.translation(option.translation)
                .comment(BundledLanguages.comments(option.translation + ".tooltip"))
                .define(option.key, true);
        }
        MAX_WAIT_SECONDS = builder.translation(WAIT_KEY).comment(BundledLanguages.comments(WAIT_KEY + ".comment"))
            .defineInRange("maxWaitSeconds", DEFAULT_WAIT, MIN_WAIT, MAX_WAIT);
        builder.pop();
        String safety = "skyrail_on_call.configuration.safety";
        builder.translation(safety).push("safety");
        PREVENT_COLLISIONS = builder.translation(safety + ".preventCollisions")
            .comment(BundledLanguages.comments(safety + ".preventCollisions.tooltip"))
            .define("preventCollisions", true);
        SLOW_DISTANCE = builder.translation(safety + ".slowDistance")
            .comment(BundledLanguages.comments(safety + ".slowDistance.tooltip"))
            .defineInRange("slowDistance", DEFAULT_SLOW, MIN_SLOW, MAX_SLOW);
        STOP_DISTANCE = builder.translation(safety + ".stopDistance")
            .comment(BundledLanguages.comments(safety + ".stopDistance.tooltip"))
            .defineInRange("stopDistance", DEFAULT_STOP, MIN_STOP, MAX_STOP);
        INTERCEPT_COLLISIONS = builder.translation(safety + ".interceptCollisions")
            .comment(BundledLanguages.comments(safety + ".interceptCollisions.tooltip"))
            .define("interceptCollisions", true);
        builder.pop();
        REMOTE_ADMIN = builder.comment("允许管理员远程管理本模组配置（含生成权重）。仅能在本地修改。")
            .define("allowRemoteAdministration", true);
        SPEC = builder.build();
        var initial = new HashMap<ModConfigSpec.ConfigValue<?>, Object>();
        for (var field : remoteFields()) initial.put(field, field.getDefault());
        initial.put(PACK_WEIGHTS, List.copyOf(PACK_WEIGHTS.getDefault()));
        initial.put(ENABLED_GROUPS, List.copyOf(ENABLED_GROUPS.getDefault()));
        initial.put(REMOTE_ADMIN, REMOTE_ADMIN.getDefault());
        DEFAULTS = Map.copyOf(initial);
    }

    public static boolean remoteAdministration() {
        return SPEC.isLoaded() && configured(REMOTE_ADMIN);
    }

    public static String remoteModule(ModConfigSpec.ConfigValue<?> field) {
        return field == ALLOW_STANDARD_STATION_DISASSEMBLY ? "compatibility" : field.getPath().getFirst();
    }

    // 显式开放标量字段，生成列表由目录协议按行校验。
    public static List<ModConfigSpec.ConfigValue<?>> remoteFields() {
        var fields = new java.util.ArrayList<ModConfigSpec.ConfigValue<?>>();
        java.util.Collections.addAll(fields, EMPTY_TIMEOUT_SECONDS, DELETE_COOLDOWN_SECONDS,
            MAX_CRUISE_SPEED, MAX_PHYSICS_CRUISE_SPEED, STATION_STOP_SECONDS, ALLOW_STANDARD_STATION_DISASSEMBLY,
            CLAIM_LIMIT, CLAIM_COST_ITEM, CLAIM_COST_COUNT, STATION_MODE, MONITOR, NETWORK, SAMPLE_SECONDS,
            HISTORY_SIZE, PREVIEW_BUDGET, PREVIEW_REQUESTS, BROADCAST_DELIVERIES, BROADCAST_KIB,
            BROADCAST_DELAY, BROADCAST_BURST, BROADCAST_PRIORITY, ESTIMATOR_ENABLED, ESTIMATOR_WINDOW,
            ESTIMATOR_MARGIN, DIAGNOSTICS_ENABLED, NAV_BUDGET, NAV_THRESHOLD, NAV_RATE, NAV_BURST,
            NAV_GLOBAL, NAV_DELAY, MAX_WAIT_SECONDS, PREVENT_COLLISIONS, INTERCEPT_COLLISIONS,
            SLOW_DISTANCE, STOP_DISTANCE);
        fields.addAll(MODULES.values());
        for (var option : Signal.values()) fields.add(option.value);
        for (var option : Performance.values()) fields.add(option.value);
        return List.copyOf(fields);
    }

    public static void register(ModContainer container) {
        container.registerConfig(ModConfig.Type.COMMON, SPEC, Skyrail_on_call.ID + "/common.toml");
    }

    public static long emptyTimeoutTicks() {
        return runtime(EMPTY_TIMEOUT_SECONDS) * 20L;
    }

    public static boolean allowStandardStationDisassembly() {
        return runtime(ALLOW_STANDARD_STATION_DISASSEMBLY);
    }

    public static TrainGeneration generation() {
        var values = runtimeValues();
        return generation(read(PACK_WEIGHTS, values), read(ENABLED_GROUPS, values));
    }

    public static TrainGeneration configuredGeneration() {
        var values = accepted;
        return generation(read(PACK_WEIGHTS, values), read(ENABLED_GROUPS, values));
    }

    private static TrainGeneration generation(List<? extends String> packs, List<? extends String> enabled) {
        var groups = TrainGeneration.decode(enabled);
        var legacyDefault = groups.remove(TrainTemplates.DEFAULT_ID);
        if (legacyDefault != null) groups.putIfAbsent(TrainTemplates.EXAMPLE_SERIES, legacyDefault);
        return new TrainGeneration(TrainGeneration.decode(packs), groups);
    }

    public static int deleteCooldownSeconds() {
        return runtime(DELETE_COOLDOWN_SECONDS);
    }

    public static Settings settings() {
        return new Settings(runtime(EMPTY_TIMEOUT_SECONDS), runtime(MAX_CRUISE_SPEED), maxPhysicsCruiseSpeed(),
            runtime(STATION_STOP_SECONDS), deleteCooldownSeconds(),
            runtime(CLAIM_LIMIT), claimCostItem(), runtime(CLAIM_COST_COUNT), generation(), stationMode(),
            !allowStandardStationDisassembly());
    }

    public static StationMode stationMode() {
        return runtime(STATION_MODE);
    }

    public static boolean isLoaded() {
        return SPEC.isLoaded();
    }

    public static CompletableFuture<Void> saveCompatibility(StationMode mode, boolean blockSummonedTrainDisassembly) {
        return commit(List.of(change(STATION_MODE, mode),
            change(ALLOW_STANDARD_STATION_DISASSEMBLY, !blockSummonedTrainDisassembly)));
    }

    public static CompletableFuture<Void> save(Settings settings) {
        return commit(List.of(change(EMPTY_TIMEOUT_SECONDS, settings.emptySeconds()),
            change(MAX_CRUISE_SPEED, settings.maxSpeed()), change(MAX_PHYSICS_CRUISE_SPEED, settings.maxPhysicsSpeed()),
            change(STATION_STOP_SECONDS, settings.stopSeconds()), change(DELETE_COOLDOWN_SECONDS, settings.deleteCooldownSeconds()),
            change(ALLOW_STANDARD_STATION_DISASSEMBLY, !settings.blockSummonedTrainDisassembly()),
            change(CLAIM_LIMIT, settings.claimLimit()), change(CLAIM_COST_ITEM, settings.costItem().toString()),
            change(CLAIM_COST_COUNT, settings.costCount()), change(STATION_MODE, settings.stationMode()),
            change(PACK_WEIGHTS, TrainGeneration.encode(settings.generation().packs())),
            change(ENABLED_GROUPS, TrainGeneration.encode(settings.generation().groups()))));
    }

    public static List<Change> generationChanges(TrainGeneration generation) {
        return List.of(change(PACK_WEIGHTS, TrainGeneration.encode(generation.packs())),
            change(ENABLED_GROUPS, TrainGeneration.encode(generation.groups())));
    }

    public static List<ModConfigSpec.ConfigValue<?>> importFields() {
        var fields = new java.util.ArrayList<>(remoteFields());
        fields.add(PACK_WEIGHTS);
        fields.add(ENABLED_GROUPS);
        return List.copyOf(fields);
    }

    public record Change(ModConfigSpec.ConfigValue<?> field, Object value) {}

    public static <T> Change change(ModConfigSpec.ConfigValue<T> field, T next) {
        return new Change(field, next);
    }

    public static final class Conflict extends RuntimeException {}
    public static final class PermissionDenied extends RuntimeException {}
    public static final class RollbackFailure extends RuntimeException {
        RollbackFailure(Throwable cause) {
            super("Could not restore the loaded common configuration", cause);
        }
    }

    private static CompletableFuture<Void> commit(List<Change> changes) {
        var server = net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer();
        if (server != null && server.isSameThread() && !server.isDedicatedServer()) {
            for (var player : server.getPlayerList().getPlayers()) {
                if (server.isSingleplayerOwner(player.getGameProfile())) {
                    return commit(changes, ConfigHistory.Actor.player(player, "LOCAL_GUI", "common"),
                        version("all"), () -> true).thenAccept(saved -> {});
                }
            }
        }
        return commit(changes, new ConfigHistory.Actor("local", null, 0, "LOCAL_GUI", "common"),
            version("all"), () -> true).thenAccept(saved -> {});
    }

    public static CompletableFuture<Version> commit(List<Change> changes, ConfigHistory.Actor actor,
                                                  Version version, BooleanSupplier allowed) {
        var updates = List.copyOf(changes);
        return ConfigHistory.submit(version.session(), () -> ConfigTransaction.commit(updates, actor, version, allowed));
    }

    public static CompletableFuture<Version> importStaged(Version version, ConfigHistory.Actor actor,
            java.util.function.Function<Map<String, Object>, List<Change>> validate, BooleanSupplier allowed) {
        return ConfigHistory.submit(version.session(), () -> {
            if (!allowed.getAsBoolean()) throw new PermissionDenied();
            if (isStale(version)) throw new Conflict();
            var changes = validate.apply(ConfigTransaction.readStaged());
            return ConfigTransaction.commit(List.copyOf(changes), actor, version, allowed);
        });
    }

    public static double maxCruiseSpeed() {
        return runtime(MAX_CRUISE_SPEED) / 20;
    }

    public static double maxPhysicsCruiseSpeed() {
        return runtime(MAX_PHYSICS_CRUISE_SPEED);
    }

    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    public static boolean validCruiseSpeed(double speed) {
        return speed >= MIN_CRUISE_SPEED && speed <= CRUISE_SPEED_LIMIT;
    }

    public static int stationStopSeconds() {
        return runtime(STATION_STOP_SECONDS);
    }

    public static int claimLimit() {
        return runtime(CLAIM_LIMIT);
    }

    public static ResourceLocation claimCostItem() {
        return ResourceLocation.parse(runtime(CLAIM_COST_ITEM));
    }

    public static int claimCostCount() {
        return runtime(CLAIM_COST_COUNT);
    }

    private Config() {
    }
}
