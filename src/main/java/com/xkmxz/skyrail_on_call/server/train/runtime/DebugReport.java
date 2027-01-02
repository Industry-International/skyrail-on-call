package com.xkmxz.skyrail_on_call.server.train.runtime;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.EdgePointType;
import com.xkmxz.skyrail_on_call.Skyrail_on_call;
import com.xkmxz.skyrail_on_call.config.Config;
import com.xkmxz.skyrail_on_call.config.ConfigHistory;
import com.xkmxz.skyrail_on_call.server.callsign.StationBindings;
import com.xkmxz.skyrail_on_call.server.network.NetworkDiagnostics;
import com.xkmxz.skyrail_on_call.server.train.lifecycle.TemporaryTrains;
import com.xkmxz.skyrail_on_call.server.train.signal.SignalControl;
import com.xkmxz.skyrail_on_call.train.template.TrainTemplates;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.management.ManagementFactory;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Locale;
import net.minecraft.server.MinecraftServer;
import net.neoforged.fml.ModList;

/** 在命令执行刻复制诊断信息。后台写入只接收文本。 */
public final class DebugReport {
    public static final java.util.List<String> MODULES = java.util.List.of("all", "environment", "config",
        "dispatch", "stations", "signals", "trains", "navigation", "performance", "network", "memory", "gui", "cache", "routes");
    private final StringBuilder text = new StringBuilder();

    public static String capture(MinecraftServer server, String module) {
        var report = new DebugReport();
        report.line("云轨应召 / Skyrail On Call   " + OffsetDateTime.now() + " server module=" + module + "   tick=" + server.getTickCount());
        if (module.equals("all") || module.equals("environment")) report.section("运行环境", () -> report.environment(server));
        if (module.equals("all") || module.equals("config")) report.section("配置与模板", report::settings);
        if (module.equals("audit")) report.section("配置审计 / 最近 30 条，UTC", () ->
            ConfigHistory.recent().forEach(report::line));
        if (module.equals("history")) report.section("配置备份 / 修改前，UTC", () -> {
            report.line("revision=" + ConfigHistory.currentRevision());
            ConfigHistory.list().forEach((id, time) -> report.line(time + " backup=" + id));
        });
        boolean routes = module.equals("routes");
        boolean cache = module.equals("cache");
        if (cache || routes || module.equals("dispatch") || module.equals("all")) {
            report.section("缓存与 ECS", () -> {
                if (cache) TrainRuntime.caches().describe(report::line);
                report.line("前台物理读盘 = call + reroute，合并只计一次。warm / history / geometry 为后台读取。");
                report.line("restored 为前台重绑成功，reused 为缓存出口复核，adopted 为最终采用。耗时单位为微秒。");
                report.line(TrainRuntime.cacheMetrics().toString());
            });
        }
        if (cache || routes || module.equals("all") || module.equals("gui") || module.equals("dispatch") || module.equals("signals") || module.equals("network"))
            report.section("事件时间线 / 最近 2048 条，UTC", () -> TrainRuntime.debug().snapshot(module).forEach(report::line));
        if (routes || module.equals("all") || module.equals("dispatch")) report.section("叫车队列与生成", () -> TrainRuntime.lifecycle().describeDispatch(report::line));
        if (module.equals("all") || module.equals("stations")) report.section("站点绑定与轨道图", () -> report.stations(server));
        if (module.equals("all") || module.equals("signals")) report.section("Create 信号区间", report::signals);
        if (module.equals("all") || module.equals("trains")) report.section("列车、车厢与运动裁决", report::trains);
        if (module.equals("all") || module.equals("navigation")) report.section("导航与接客", report::navigation);
        if (module.equals("all") || module.equals("performance")) report.section("ECS 耗时 / 微秒", report::timings);
        if (module.equals("all") || module.equals("network")) report.section("网络与菜单同步", report::network);
        if (module.equals("all") || module.equals("memory")) report.section("JVM 堆与模组条目 / 字节，时间为 Unix 毫秒",
            () -> TrainRuntime.memory().after(0).forEach(sample -> report.line(sample.toString())));
        report.line("=== END ===");
        return report.text.toString();
    }

    private void line(String value) {
        text.append(value.replace("\r", "\\r").replace("\n", "\\n")).append('\n');
    }

    private void section(String name, Runnable collect) {
        text.append("\n=== ").append(name).append(" ===\n");
        try {
            collect.run();
        } catch (RuntimeException error) {
            failure(error);
        }
    }

    private void failure(RuntimeException error) {
        var stack = new StringWriter();
        error.printStackTrace(new PrintWriter(stack));
        text.append("采集异常 ").append(stack);
    }

    private void environment(MinecraftServer server) {
        line("Minecraft=" + server.getServerVersion() + " dedicated=" + server.isDedicatedServer()
            + " players=" + server.getPlayerCount() + " gameTime=" + server.overworld().getGameTime()
            + " avgMSPT=" + server.getAverageTickTimeNanos() / 1_000_000.0);
        var vm = Runtime.getRuntime();
        line("Java=" + Runtime.version() + " OS=" + System.getProperty("os.name") + " CPU=" + vm.availableProcessors()
            + " uptimeMs=" + ManagementFactory.getRuntimeMXBean().getUptime()
            + " used=" + (vm.totalMemory() - vm.freeMemory()) + " committed=" + vm.totalMemory() + " max=" + vm.maxMemory());
        for (var gc : ManagementFactory.getGarbageCollectorMXBeans()) {
            line("GC=" + gc.getName() + " count=" + gc.getCollectionCount() + " ms=" + gc.getCollectionTime());
        }
        for (var id : new String[]{Skyrail_on_call.ID, "neoforge", "create", "simurail", "sable", "railways"}) {
            line(id + "=" + ModList.get().getModContainerById(id)
                .map(mod -> mod.getModInfo().getVersion().toString()).orElse("未加载"));
        }
    }

    private void settings() {
        line(Config.settings().toString());
        for (var signal : Config.Signal.values()) line(signal + "=" + signal.enabled());
        for (var option : Config.Performance.values()) line(option.key + "=" + option.get());
        line("maxWaitTicks=" + Config.maxWaitTicks() + " stopDistance=" + Config.stopDistance()
            + " slowDistance=" + Config.slowDistance() + " prevent=" + Config.preventCollisions()
            + " intercept=" + Config.interceptCollisions() + " stationMode=" + Config.stationMode());
        line("navBudget=" + Config.runtime(Config.NAV_BUDGET) + " thresholdKiB=" + Config.runtime(Config.NAV_THRESHOLD)
            + " previewMs=" + Config.runtime(Config.PREVIEW_BUDGET) + " previewRequests=" + Config.runtime(Config.PREVIEW_REQUESTS));
        line("生成=" + Config.generation() + " 编组=" + TrainTemplates.seriesIds());
        line("不可用=" + TrainTemplates.unavailableSeries() + " 缺少方块=" + TrainTemplates.missingSeriesBlocks());
    }

    private void stations(MinecraftServer server) {
        for (var level : server.getAllLevels()) {
            line("维度=" + level.dimension().location());
            StationBindings.get(level).describe(this::line);
        }
        for (var graph : Create.RAILWAYS.trackNetworks.values()) {
            line("graph=" + graph.id + " nodes=" + graph.getNodes().size()
                + " signals=" + graph.getPoints(EdgePointType.SIGNAL).size());
            for (var station : graph.getPoints(EdgePointType.STATION)) {
                line("station=" + station.id + " name=" + station.name + " assembling=" + station.assembling
                    + " edge=" + station.edgeLocation + " position=" + station.position);
            }
            for (var signal : graph.getPoints(EdgePointType.SIGNAL)) {
                line("signal=" + signal.id + " edge=" + signal.edgeLocation + " position=" + signal.position
                    + " groups=" + signal.groups.get(true) + "/" + signal.groups.get(false)
                    + " forcedRed=" + signal.isForcedRed(true) + "/" + signal.isForcedRed(false));
            }
        }
    }

    private void signals() {
        for (var group : Create.RAILWAYS.signalEdgeGroups.values()) {
            line(SignalControl.describeSection(group.id) + " occupied=" + group.isOccupiedUnless((Train) null));
        }
    }

    private void trains() {
        for (var train : Create.RAILWAYS.trains.values()) {
            line("train=" + train.id + " name=" + train.name.getString());
            try {
                var data = TemporaryTrains.data(train);
                var journey = data.skyrail$journey();
                line("  type=" + TrainIdentity.of(train) + " graph=" + (train.graph == null ? null : train.graph.id)
                    + " invalid=" + train.invalid + " derailed=" + train.derailed + " doubleEnded=" + train.doubleEnded
                    + " speed=" + train.speed + " target=" + train.targetSpeed + " station=" + train.currentStation
                    + " destination=" + (train.navigation.destination == null ? null : train.navigation.destination.id)
                    + " remaining=" + train.navigation.distanceToDestination);
                line("  origin=" + data.skyrail$station() + " journey=" + (journey == null ? null : journey.save())
                    + " motion=" + TrainRuntime.components().motion.report(train));
                line("  occupied=" + train.occupiedSignalBlocks + " reserved=" + train.reservedSignalBlocks
                    + " waiting=" + SignalControl.waiting(train) + " waitTicks=" + SignalControl.waitTicks(train));
                int index = 0;
                for (var car : train.carriages) {
                    line("  carriage=" + index++ + " head=" + point(train, car.getLeadingPoint())
                        + " tail=" + point(train, car.getTrailingPoint()));
                }
            } catch (RuntimeException error) {
                failure(error);
            }
        }
    }

    private static String point(Train train, TravellingPoint point) {
        if (train.graph == null || point == null || point.edge == null) return "未定位";
        return point.node1.getLocation().getDimension().location() + " " + point.getPosition(train.graph)
            + " offset=" + point.position + "/" + point.edge.getLength();
    }

    private void navigation() {
        var navigation = TrainRuntime.components().navigation;
        navigation.trips().forEach((player, trip) -> line("player=" + player + " train=" + trip.train()
            + " phase=" + trip.phase() + " destination=" + trip.destinationSign() + " passing=" + trip.isPassing()
            + " failure=" + trip.failure()));
        line("接客列车=" + navigation.collections().keySet());
        var preview = TrainRuntime.timings().previews.snapshot();
        if (preview == null) line("导航预检监测未开启");
        else line("60s requests=" + preview.requests() + " totals=" + preview.totals() + " peaks=" + preview.peaks()
            + " busiestTick=" + preview.busiestTick() + " tickPeaks=" + Arrays.toString(preview.tickPeaks()));
    }

    private void timings() {
        line("index=" + TrainRuntime.index().statistics() + " bodies=" + TrainRuntime.components().bodyStatistics()
            + " routes=" + TrainRuntime.components().traffic.routes.statistics());
        var timings = TrainRuntime.timings();
        line("累计刻数=" + timings.ticks() + " 最近窗口最多 1200 刻，BODY_VERIFY 已包含在调用方中");
        for (var stage : TrainTimings.Stage.values()) {
            line(String.format(Locale.ROOT, "%s avg=%.3f peak=%.3f recent=%s", stage,
                timings.averageMicros(stage), timings.peakMicros(stage), timings.recent(stage)));
        }
    }

    private void network() {
        line("sync=" + TrainRuntime.syncQueue().statistics() + " broadcast=" + TrainRuntime.syncQueue().budget());
        var diagnostics = TrainRuntime.traffic().diagnostics.snapshot();
        if (diagnostics == null) line("网络预算诊断未开启");
        else for (var metric : NetworkDiagnostics.Metric.values()) {
            line("60s " + metric + "=" + diagnostics.get(metric));
        }
        var snapshot = TrainRuntime.traffic().snapshot();
        if (snapshot == null) {
            line("网络流量监测未开启");
            return;
        }
        line("60s broadcasts=" + snapshot.broadcasts() + " recipients=" + snapshot.recipients());
        for (var channel : NetworkTraffic.Channel.values()) {
            int index = channel.ordinal();
            line(channel + " bytes=" + snapshot.bytes()[index] + " packets=" + snapshot.packets()[index]
                + " peakBytes=" + snapshot.peaks()[index] + " largest=" + snapshot.largest()[index]);
        }
    }
}
