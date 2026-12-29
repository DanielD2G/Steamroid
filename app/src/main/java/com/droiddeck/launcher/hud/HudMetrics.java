/*
 * FusionHUD — a lightweight in-game performance HUD for Android / Winlator overlays.
 * Copyright (C) The412Banner  <https://github.com/The412Banner>
 *
 * Licensed under the GNU General Public License v3.0 (see LICENSE), with an
 * ADDITIONAL attribution requirement under GPL-3.0 §7(b) (see ATTRIBUTION.md):
 * any use, fork, or distribution must preserve credit to "The412Banner" and a
 * link to https://github.com/The412Banner/FusionHUD in the project documentation
 * AND in the in-app credits/about screen.
 *
 * Ported to DroidDeck from FusionHUD (Bannerlator's HUD) and modified for DroidDeck.
 * Metric readers from @xXJSONDeruloXx's work.
 */

package com.droiddeck.launcher.hud;


import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.SystemClock;


import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

public class HudMetrics {
    private final Context context;

    public HudMetrics(Context context) { this.context = context; }

    private final CpuLoad cpu = new CpuLoad();

    private List<String> gpuUsagePathsCache = null;
    private Integer lastGpuBusy = null;
    private long lastGpuBusyMs = 0L;
    private Long lastMaliGpuInfoMs = null;
    private long lastMaliGpuInfoWallMs = 0L;

    public Integer getGpuUsagePercent() {
        for (String path : discoverGpuUsagePaths()) {
            Integer p = readGpuUsageSample(path);
            if (p != null) return p;
        }
        return null;
    }

    private List<String> discoverGpuUsagePaths() {
        if (gpuUsagePathsCache == null) gpuUsagePathsCache = gpuUsagePaths();
        return gpuUsagePathsCache;
    }

    public static List<String> gpuUsagePaths() {
        LinkedHashSet<String> candidates = new LinkedHashSet<>();

        for (String p : GPU_USAGE_STATIC_PATHS) {
            if (new File(p).canRead() && isGpuUsagePathSupported(p)) candidates.add(p);
        }

        File platformDir = new File("/sys/devices/platform");
        File[] platformNodes = platformDir.listFiles(File::isDirectory);
        if (platformNodes != null) {
            for (File node : platformNodes) {
                String name = node.getName().toLowerCase(Locale.US);
                boolean looksLikeGpu = false;
                for (String t : GPU_NODE_TOKENS) {
                    if (name.contains(t)) { looksLikeGpu = true; break; }
                }
                if (!looksLikeGpu) continue;
                for (String fileName : GPU_USAGE_FILES) {
                    File f = new File(node, fileName);
                    if (f.canRead() && isGpuUsagePathSupported(f.getPath())) candidates.add(f.getPath());
                }
            }
        }

        File[] devfreqRoots = {
            new File("/sys/class/devfreq"),
            new File("/sys/devices/virtual/devfreq"),
        };
        for (File root : devfreqRoots) {
            if (!root.isDirectory()) continue;
            File[] nodeDirs = root.listFiles(File::isDirectory);
            if (nodeDirs == null) continue;
            for (File node : nodeDirs) {
                String nodePath = node.getPath().toLowerCase(Locale.US);
                boolean looksLikeGpu = false;
                for (String t : GPU_NODE_TOKENS) {
                    if (nodePath.contains(t)) { looksLikeGpu = true; break; }
                }
                for (String fileName : GPU_USAGE_FILES) {
                    File f = new File(node, fileName);
                    if (!f.canRead()) continue;
                    if ((looksLikeGpu || fileName.equals("gpu_busy_percentage")
                            || fileName.equals("gpu_busy_percent") || fileName.equals("gpuinfo"))
                            && isGpuUsagePathSupported(f.getPath())) {
                        candidates.add(f.getPath());
                    }
                }
            }
        }

        return new ArrayList<>(candidates);
    }

    private static final long GPU_BUSY_HOLD_MS = 5_000L;
    private static final String[] GPU_USAGE_STATIC_PATHS = {
        "/sys/class/kgsl/kgsl-3d0/gpubusy",
        "/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage",
        "/sys/class/kgsl/kgsl-3d0/devfreq/gpu_load",
        "/sys/class/misc/mali0/device/utilisation",
        "/sys/class/misc/mali0/device/utilization",
        "/sys/class/misc/mali0/device/gpuinfo",
        "/sys/devices/platform/mali/utilization",
        "/sys/kernel/gpu/gpu_busy",
        "/sys/devices/platform/gpusysfs/gpu_busy",
        "/sys/class/misc/pvrsrvkm/device/utilisation",
        "/sys/class/pvr/utilisation",
        "/sys/class/pvr/gpu_utilisation",
        "/sys/class/drm/card0/device/gpu_busy_percent",
        "/sys/class/devfreq/gpu/load",
        "/sys/kernel/ged/hal/gpu_utilization",
        "/sys/module/ged/parameters/gpu_loading",
    };
    private static final String[] GPU_USAGE_FILES = {
        "gpu_busy_percentage", "gpu_busy_percent", "gpu_load", "utilisation", "utilization",
        "load", "gpu_busy", "gpuinfo",
    };
    private static final String[] GPU_NODE_TOKENS = {
        "gpu", "mali", "g3d", "kgsl", "panfrost", "pvr", "powervr", "xclipse", "sgpu",
    };

    /** Reject identity-only gpuinfo files while retaining cumulative-counter formats. */
    public static boolean isGpuUsagePathSupported(String path) {
        if (!path.endsWith("/gpuinfo")) return true;
        String line = readNthLine(path, 1);
        if (line == null) return false;
        String[] tokens = line.trim().split("\\s+");
        return tokens.length > 0 && parseLong(tokens[tokens.length - 1]) != null;
    }

    private Integer readGpuUsageSample(String path) {
        String fileName = path.substring(path.lastIndexOf('/') + 1);
        switch (fileName) {
            case "gpubusy": {
                String raw = readFirstLine(path);
                if (raw == null) return null;
                String[] parts = raw.trim().split("\\s+");
                if (parts.length < 2) return null;
                Long busy = parseLong(parts[0]);
                Long total = parseLong(parts[1]);
                if (busy == null || total == null) return null;
                long now = SystemClock.elapsedRealtime();
                // Empty between two windows of the driver, and while the GPU sleeps.
                if (total > 0L) {
                    lastGpuBusy = clampPercent((int) ((busy * 100L) / total));
                    lastGpuBusyMs = now;
                } else if (now - lastGpuBusyMs > GPU_BUSY_HOLD_MS) lastGpuBusy = 0;
                return lastGpuBusy;
            }
            case "gpuinfo": {
                String line = readNthLine(path, 1);
                if (line == null) return null;
                String[] toks = line.trim().split("\\s+");
                Long gpuMs = parseLong(toks[toks.length - 1]);
                if (gpuMs == null) return null;
                long now = SystemClock.elapsedRealtime();
                Long prevMs = lastMaliGpuInfoMs;
                long prevWall = lastMaliGpuInfoWallMs;
                lastMaliGpuInfoMs = gpuMs;
                lastMaliGpuInfoWallMs = now;
                if (prevMs == null || prevWall <= 0L) return null;
                long wallDelta = now - prevWall;
                if (wallDelta <= 0L) return null;
                long gpuDelta = Math.max(0L, gpuMs - prevMs);
                return clampPercent((int) ((gpuDelta * 100L) / wallDelta));
            }
            default:
                return readPercentFromLine(path);
        }
    }

    private Integer readPercentFromLine(String path) {
        String raw = readFirstLine(path);
        if (raw == null) return null;
        for (String tok : raw.trim().split("\\s+")) {
            String digits = tok.replaceAll("[^0-9]", "");
            if (!digits.isEmpty()) {
                Integer v = parseInt(digits);
                return v == null ? null : clampPercent(v);
            }
        }
        return null;
    }

    private List<String[]> thermalZonesCache = null;

    public Integer getCpuTempC() {
        return readTemperatureC(discoverPrioritizedCpuTempPaths());
    }

    public Integer getGpuTempC() {
        ArrayList<String> paths = new ArrayList<>();
        paths.add("/sys/class/kgsl/kgsl-3d0/temp");
        paths.add("/sys/class/kgsl/kgsl-3d0/devfreq/temp");
        paths.add("/sys/class/misc/mali0/device/temp");
        paths.add("/sys/kernel/gpu/temp");
        paths.addAll(discoverPrioritizedGpuTempPaths());
        return readTemperatureC(paths);
    }

    private List<String> discoverPrioritizedCpuTempPaths() {
        return prioritizePaths(type -> {
            if (type.contains("gpu")) return null;
            if (type.contains("cpu-silicon")) return 0;
            if (type.contains("cpu-0")) return 1;
            if (type.contains("cpuss")) return 2;
            if (type.contains("mtktscpu")) return 2;
            if (type.contains("cpu")) return 2;
            if (type.contains("s5p-tmu")) return 3;
            if (type.contains("soc")) return 4;
            if (type.contains("cputop")) return 5;
            if (type.contains("tsens")) return 6;
            if (type.contains("cluster")) return 7;
            if (type.contains("big") || type.contains("little")) return 8;
            return null;
        });
    }

    private List<String> discoverPrioritizedGpuTempPaths() {
        return prioritizePaths(type -> {
            if (type.contains("gpu-silicon")) return 0;
            if (type.contains("gpuss")) return 1;
            if (type.contains("mtktsgpu")) return 1;
            if (type.contains("gpu-virt")) return 2;
            if (type.contains("gpu")) return 2;
            if (type.contains("g3d")) return 3;
            if (type.contains("kgsl")) return 4;
            if (type.contains("mali")) return 5;
            if (type.contains("xclipse") || type.contains("sgpu")) return 6;
            return null;
        });
    }

    private interface Ranker { Integer rank(String type); }

    private List<String> prioritizePaths(Ranker ranker) {
        List<String[]> zones = discoverAllThermalZones();
        ArrayList<int[]> order = new ArrayList<>();
        for (int i = 0; i < zones.size(); i++) {
            Integer r = ranker.rank(zones.get(i)[0]);
            if (r != null) order.add(new int[]{i, r});
        }
        order.sort((a, b) -> {
            if (a[1] != b[1]) return Integer.compare(a[1], b[1]);
            return zones.get(a[0])[1].compareTo(zones.get(b[0])[1]);
        });
        ArrayList<String> result = new ArrayList<>();
        for (int[] e : order) result.add(zones.get(e[0])[1]);
        return result;
    }

    private List<String[]> discoverAllThermalZones() {
        if (thermalZonesCache != null) return thermalZonesCache;
        ArrayList<String[]> zones = new ArrayList<>();
        LinkedHashSet<String> seenPaths = new LinkedHashSet<>();
        File[] thermalDirs = {
            new File("/sys/class/thermal"),
            new File("/sys/devices/virtual/thermal"),
        };
        for (File dir : thermalDirs) {
            File[] zoneDirs = dir.listFiles((d, name) -> name.startsWith("thermal_zone"));
            if (zoneDirs == null) continue;
            for (File zone : zoneDirs) {
                if (!zone.isDirectory()) continue;
                String type = readFirstLine(new File(zone, "type").getPath());
                if (type == null) continue;
                type = type.trim().toLowerCase(Locale.US);
                String tempPath = new File(zone, "temp").getPath();
                if (seenPaths.add(tempPath)) zones.add(new String[]{type, tempPath});
            }
        }
        thermalZonesCache = zones;
        return zones;
    }

    private Integer readTemperatureC(List<String> paths) {
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        for (String path : paths) {
            if (!seen.add(path)) continue;
            Integer raw = readIntFromLine(path);
            if (raw == null) continue;
            int celsius = raw > 1000 ? (raw + 500) / 1000 : raw;
            if (celsius >= 1 && celsius <= 150) return celsius;
        }
        return null;
    }

    private String resolveTempPath(List<String> paths) {
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        for (String path : paths) {
            if (!seen.add(path)) continue;
            Integer raw = readIntFromLine(path);
            if (raw == null) continue;
            int celsius = raw > 1000 ? (raw + 500) / 1000 : raw;
            if (celsius >= 1 && celsius <= 150) return path;
        }
        return null;
    }

    public enum TempSensor { CPU, GPU, BATTERY }

    public static final class Thresholds {
        public final int amberC;
        public final int redC;
        Thresholds(int amberC, int redC) { this.amberC = amberC; this.redC = redC; }
    }

    public static final int TEMP_COLOR_OK    = 0xFF66BB6A;
    public static final int TEMP_COLOR_AMBER = 0xFFFFB74D;
    public static final int TEMP_COLOR_RED   = 0xFFEF5350;

    private static final int DEFAULT_RED_CPU = 90;
    private static final int DEFAULT_RED_GPU = 90;
    private static final int DEFAULT_RED_BAT = 48;

    public static int amberForRed(int redC) {
        return Math.round(redC * 0.88f);
    }

    public static final class TempDisplay {
        public final boolean fahrenheit;
        public final boolean colorBands;
        public final boolean auto;
        public final int redCpu, redGpu, redBat;

        public TempDisplay(boolean fahrenheit, boolean colorBands, boolean auto,
                           int redCpu, int redGpu, int redBat) {
            this.fahrenheit = fahrenheit;
            this.colorBands = colorBands;
            this.auto = auto;
            this.redCpu = redCpu;
            this.redGpu = redGpu;
            this.redBat = redBat;
        }

        public static TempDisplay from(KeyValueSet cfg) {
            if (cfg == null) return new TempDisplay(false, true, true,
                DEFAULT_RED_CPU, DEFAULT_RED_GPU, DEFAULT_RED_BAT);
            return new TempDisplay(
                cfg.get("tempUnit", "c").equalsIgnoreCase("f"),
                !cfg.get("tempBands", "1").equals("0"),
                !cfg.get("tempAuto", "1").equals("0"),
                parseInt(cfg.get("tempRedCpu", ""), DEFAULT_RED_CPU),
                parseInt(cfg.get("tempRedGpu", ""), DEFAULT_RED_GPU),
                parseInt(cfg.get("tempRedBat", ""), DEFAULT_RED_BAT));
        }

        int manualRedFor(TempSensor s) {
            switch (s) {
                case GPU:     return redGpu;
                case BATTERY: return redBat;
                default:      return redCpu;
            }
        }

        private static int parseInt(String s, int fallback) {
            try { return s == null || s.isEmpty() ? fallback : Integer.parseInt(s.trim()); }
            catch (NumberFormatException e) { return fallback; }
        }
    }

    private final java.util.EnumMap<TempSensor, Thresholds> autoThresholdCache =
        new java.util.EnumMap<>(TempSensor.class);
    private final java.util.EnumSet<TempSensor> autoThresholdResolved =
        java.util.EnumSet.noneOf(TempSensor.class);

    public Thresholds resolveThresholds(TempSensor sensor, TempDisplay display) {
        if (display != null && !display.auto) {
            int red = display.manualRedFor(sensor);
            return new Thresholds(amberForRed(red), red);
        }
        if (!autoThresholdResolved.contains(sensor)) {
            autoThresholdResolved.add(sensor);
            Thresholds fromDevice = readTripPointThresholds(sensor);
            if (fromDevice != null) autoThresholdCache.put(sensor, fromDevice);
        }
        Thresholds cached = autoThresholdCache.get(sensor);
        if (cached != null) return cached;
        int red = sensor == TempSensor.GPU ? DEFAULT_RED_GPU
                : sensor == TempSensor.BATTERY ? DEFAULT_RED_BAT
                : DEFAULT_RED_CPU;
        return new Thresholds(amberForRed(red), red);
    }

    private Thresholds readTripPointThresholds(TempSensor sensor) {
        String tempPath;
        switch (sensor) {
            case GPU:
                tempPath = resolveTempPath(discoverPrioritizedGpuTempPaths());
                break;
            case BATTERY:
                return null;
            default:
                tempPath = resolveTempPath(discoverPrioritizedCpuTempPaths());
        }
        if (tempPath == null) return null;
        File zoneDir = new File(tempPath).getParentFile();
        if (zoneDir == null) return null;

        File[] tripTemps = zoneDir.listFiles(
            (d, name) -> name.startsWith("trip_point_") && name.endsWith("_temp"));
        if (tripTemps == null || tripTemps.length == 0) return null;

        Integer amber = null, red = null;
        for (File tripTemp : tripTemps) {
            Integer raw = readIntFromLine(tripTemp.getPath());
            if (raw == null) continue;
            int celsius = raw > 1000 ? (raw + 500) / 1000 : raw;
            if (celsius < 20 || celsius > 120) continue;

            String typePath = tripTemp.getPath().replaceAll("_temp$", "_type");
            String type = readFirstLine(typePath);
            if (type == null) continue;
            type = type.trim().toLowerCase(Locale.US);

            if (type.contains("critical") || type.contains("hot")) {
                if (red == null || celsius < red) red = celsius;
            } else if (type.contains("passive")) {
                if (amber == null || celsius < amber) amber = celsius;
            }
        }
        if (red == null) return null;
        if (amber == null || amber >= red) amber = amberForRed(red);
        return new Thresholds(amber, red);
    }

    public static int tempColor(Float celsius, Thresholds t, TempDisplay display, int fallbackColor) {
        if (celsius == null || t == null || display == null || !display.colorBands) return fallbackColor;
        if (celsius >= t.redC) return TEMP_COLOR_RED;
        if (celsius >= t.amberC) return TEMP_COLOR_AMBER;
        return TEMP_COLOR_OK;
    }

    public static String formatTemp(float celsius, TempDisplay display, boolean oneDecimal) {
        boolean f = display != null && display.fahrenheit;
        float value = f ? celsius * 9f / 5f + 32f : celsius;
        String unit = f ? "°F" : "°C";
        return oneDecimal
            ? String.format(Locale.ENGLISH, "%.1f%s", value, unit)
            : String.format(Locale.ENGLISH, "%d%s", Math.round(value), unit);
    }

    public static final class Battery {
        public final float watts;
        public final boolean charging;
        public final Integer percent;
        public final Integer tempC;
        public final String runtimeText;

        Battery(float watts, boolean charging) {
            this(watts, charging, null, null, null);
        }
        Battery(float watts, boolean charging, Integer percent, Integer tempC, String runtimeText) {
            this.watts = watts;
            this.charging = charging;
            this.percent = percent;
            this.tempC = tempC;
            this.runtimeText = runtimeText;
        }
    }

    private static final String[] CURRENT_CHANNELS = {
        "/sys/class/power_supply/battery/current_now",
        "/sys/class/power_supply/bms/current_now",
        "/sys/class/power_supply/main/current_now",
    };

    private static final String[] VOLTAGE_CHANNELS = {
        "/sys/class/power_supply/battery/voltage_now",
        "/sys/class/power_supply/bms/voltage_now",
        "/sys/class/power_supply/main/voltage_now",
    };
    private static final String[] POWER_CHANNELS = {
        "/sys/class/power_supply/battery/power_now",
        "/sys/class/power_supply/bms/power_now",
        "/sys/class/power_supply/main/power_now",
    };

    private static Long readLongFromChannels(String[] paths) {
        for (String p : paths) {
            Long v = readLongFromLine(p);
            if (v != null) return v;
        }
        return null;
    }

    private static Boolean readChargingFromPowerSupply() {
        File[] supplies = new File("/sys/class/power_supply").listFiles();
        if (supplies == null || supplies.length == 0) return null;
        Boolean sawSignal = null;
        for (File supply : supplies) {
            String name = supply.getName().toLowerCase(Locale.US);
            String type = readFirstLine(new File(supply, "type").getPath());
            type = type == null ? "" : type.trim().toLowerCase(Locale.US);
            boolean isBattery = type.equals("battery") || name.equals("battery") || name.equals("bms");
            if (isBattery) {
                String st = readFirstLine(new File(supply, "status").getPath());
                if (st == null) continue;
                st = st.trim().toLowerCase(Locale.US);
                sawSignal = Boolean.FALSE;
                if (st.equals("charging") || st.equals("full")) return Boolean.TRUE;
            } else {
                Long online = readLongFromLine(new File(supply, "online").getPath());
                if (online == null) continue;
                sawSignal = Boolean.FALSE;
                if (online == 1L) return Boolean.TRUE;
            }
        }
        return sawSignal;
    }

    private final BatteryRuntimeEstimator batteryRuntimeEstimator = new BatteryRuntimeEstimator();
    private Boolean lastBatteryDischarging = null;
    private Boolean lastBatteryCharging = null;

    public Battery collectBattery() {
        BatteryManager bm = (BatteryManager) context.getSystemService(Context.BATTERY_SERVICE);
        if (bm == null) return new Battery(0f, false);

        Integer percent = null;
        int cap = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
        if (cap >= 0 && cap <= 100) percent = cap;

        Intent status = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (status == null) {
            Boolean sysCharging = readChargingFromPowerSupply();
            return new Battery(0f, sysCharging != null && sysCharging, percent, null, null);
        }

        int st = status.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN);
        boolean charging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL;
        boolean discharging = st == BatteryManager.BATTERY_STATUS_DISCHARGING
                || st == BatteryManager.BATTERY_STATUS_NOT_CHARGING;
        if (lastBatteryDischarging != null && lastBatteryDischarging.booleanValue() != discharging) {
            batteryRuntimeEstimator.reset();
        }
        lastBatteryDischarging = discharging;
        if (st == BatteryManager.BATTERY_STATUS_UNKNOWN) {
            Boolean sysCharging = readChargingFromPowerSupply();
            if (sysCharging != null) charging = sysCharging;
        }
        if (lastBatteryCharging != null
                && lastBatteryCharging.booleanValue() != charging) {
            batteryRuntimeEstimator.reset();
        }
        lastBatteryCharging = charging;
        long currentMicroAmps = BatteryRuntimeEstimator.toMicroamps(bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW));
        long chargeCounter = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER);
        int voltageMv = status.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0);

        Integer tempC = null;
        int rawTemp = status.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0);
        if (rawTemp > 0) tempC = Math.round(rawTemp / 10f);

        if (voltageMv <= 0) {
            Long uv = readLongFromChannels(VOLTAGE_CHANNELS);
            if (uv != null && uv > 0) voltageMv = (int) (Math.abs(uv) / 1000L);
        }
        float amps = batteryCurrentAmps(bm);
        float watts = 0f;
        if (amps > 0f && voltageMv > 0) {
            watts = (voltageMv / 1000f) * amps;
        } else {
            Long uw = readLongFromChannels(POWER_CHANNELS);
            if (uw != null && uw != 0L) watts = (float) (Math.abs(uw) / 1_000_000.0);
        }

        Double runtimeHours = !charging
                ? batteryRuntimeEstimator.estimateHours(chargeCounter, Math.abs((double) currentMicroAmps))
                : null;
        String runtimeText;
        if (st == BatteryManager.BATTERY_STATUS_FULL || (percent != null && percent >= 100)) runtimeText = "Full";
        else if (charging) runtimeText = "Charging";
        else runtimeText = BatteryRuntimeEstimator.formatDuration(runtimeHours);
        return new Battery(watts, charging, percent, tempC, runtimeText);
    }

    private static float currentRawToAmps(long raw) {
        if (raw == 0L || raw == Long.MIN_VALUE) return 0f;
        long a = Math.abs(raw);
        return a < 20000L ? a / 1000f : a / 1_000_000f;
    }

    private float batteryCurrentAmps(BatteryManager bm) {
        long raw = (bm != null) ? bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) : 0L;
        if (raw == 0L || raw == Long.MIN_VALUE) {
            Long sys = readLongFromChannels(CURRENT_CHANNELS);
            raw = (sys != null) ? sys : 0L;
        }
        return currentRawToAmps(raw);
    }

    static Integer fastestCoreMhz(int[] perCoreMhz) {
        int max = 0;
        for (int mhz : perCoreMhz) max = Math.max(max, mhz);
        return max > 0 ? max : null;
    }

    private List<String> gpuClockPathsCache = null;
    private static final String[] GPU_CLOCK_PATHS = {
        "/sys/class/kgsl/kgsl-3d0/gpuclk",
        "/sys/class/kgsl/kgsl-3d0/devfreq/cur_freq",
        "/sys/class/kgsl/kgsl-3d0/clock_mhz",
        "/sys/kernel/gpu/gpu_clock",
        "/sys/devices/platform/gpusysfs/gpu_clock",
        "/sys/class/misc/mali0/device/clock",
        "/sys/class/devfreq/gpu/cur_freq",
        "/sys/kernel/ged/hal/current_freqency",
        "/sys/kernel/ged/hal/gpu_clock",
    };

    private List<String> discoverGpuClockPaths() {
        if (gpuClockPathsCache != null) return gpuClockPathsCache;
        LinkedHashSet<String> found = new LinkedHashSet<>();
        for (String p : GPU_CLOCK_PATHS) if (new File(p).canRead()) found.add(p);
        File[] devfreqRoots = {
            new File("/sys/class/devfreq"),
            new File("/sys/devices/virtual/devfreq"),
        };
        for (File root : devfreqRoots) {
            if (!root.isDirectory()) continue;
            File[] nodeDirs = root.listFiles(File::isDirectory);
            if (nodeDirs == null) continue;
            for (File node : nodeDirs) {
                String nodePath = node.getPath().toLowerCase(Locale.US);
                boolean looksLikeGpu = false;
                for (String t : GPU_NODE_TOKENS) {
                    if (nodePath.contains(t)) { looksLikeGpu = true; break; }
                }
                if (!looksLikeGpu) continue;
                File f = new File(node, "cur_freq");
                if (f.canRead()) found.add(f.getPath());
            }
        }
        gpuClockPathsCache = new ArrayList<>(found);
        return gpuClockPathsCache;
    }

    public Integer getGpuClockMhz() {
        for (String p : discoverGpuClockPaths()) {
            Long raw = readLongFromLine(p);
            if (raw == null || raw <= 0) continue;
            long mhz;
            if (raw >= 1_000_000L) mhz = raw / 1_000_000L;
            else if (raw >= 10_000L) mhz = raw / 1_000L;
            else mhz = raw;
            if (mhz >= 1 && mhz <= 3000) return (int) mhz;
        }
        return null;
    }

    private List<String> vramUsedPathsCache = null;
    private static final String[] VRAM_USED_PATHS = {
        "/sys/class/kgsl/kgsl-3d0/gpumem_mapped",
        "/sys/class/kgsl/kgsl-3d0/page_alloc",
        "/sys/class/kgsl/kgsl-3d0/mapped",
        "/sys/class/drm/card0/device/mem_info_vram_used",
        "/sys/class/kgsl/kgsl-3d0/page_alloc_max",
    };
    private static final String[] VRAM_TOTAL_PATHS = {
        "/sys/class/drm/card0/device/mem_info_vram_total",
    };

    public Long getVramUsedBytes() {
        if (vramUsedPathsCache == null) {
            ArrayList<String> found = new ArrayList<>();
            for (String p : VRAM_USED_PATHS) if (new File(p).canRead()) found.add(p);
            vramUsedPathsCache = found;
        }
        for (String p : vramUsedPathsCache) {
            Long b = sanitizeVramBytes(readLongFromLine(p));
            if (b != null) return b;
        }
        return null;
    }

    private static Long sanitizeVramBytes(Long v) {
        if (v == null) return null;
        if (v < (1L << 20)) return null;
        if (v > 64L * (1L << 30)) return null;
        return v;
    }

    static String formatGiB(long bytes) {
        return String.format(Locale.US, "%.1fGiB", bytes / (1024.0 * 1024.0 * 1024.0));
    }

    public static final class Snapshot {
        public final Integer cpuPercent;
        public final Integer gpuPercent;
        public final Integer cpuClockMhz;
        public final Integer gpuClockMhz;
        public final Integer cpuTempC;
        public final Integer gpuTempC;
        public final long ramUsedBytes;
        public final long ramTotalBytes;
        public final float ramPercent;
        public final Long vramUsedBytes;
        public final Battery battery;
        public final int[] perCorePercent;
        public final int[] perCoreClockMhz;
        public final Long swapUsedBytes;
        public final Long swapTotalBytes;
        public final Long netDownBps;
        public final Long netUpBps;

        Snapshot(Integer cpuPercent, Integer gpuPercent, Integer cpuClockMhz, Integer gpuClockMhz,
                 Integer cpuTempC, Integer gpuTempC, long ramUsedBytes, long ramTotalBytes,
                 float ramPercent, Long vramUsedBytes, Battery battery,
                 int[] perCorePercent, int[] perCoreClockMhz, Long swapUsedBytes, Long swapTotalBytes,
                 Long netDownBps, Long netUpBps) {
            this.cpuPercent = cpuPercent;
            this.gpuPercent = gpuPercent;
            this.cpuClockMhz = cpuClockMhz;
            this.gpuClockMhz = gpuClockMhz;
            this.cpuTempC = cpuTempC;
            this.gpuTempC = gpuTempC;
            this.ramUsedBytes = ramUsedBytes;
            this.ramTotalBytes = ramTotalBytes;
            this.ramPercent = ramPercent;
            this.vramUsedBytes = vramUsedBytes;
            this.battery = battery;
            this.perCorePercent = perCorePercent != null ? perCorePercent : new int[0];
            this.perCoreClockMhz = perCoreClockMhz != null ? perCoreClockMhz : new int[0];
            this.swapUsedBytes = swapUsedBytes;
            this.swapTotalBytes = swapTotalBytes;
            this.netDownBps = netDownBps;
            this.netUpBps = netUpBps;
        }

        public String ramUsedText() { return formatBytesGb(ramUsedBytes); }
        public String ramTotalText() { return formatBytesGb(ramTotalBytes); }
        public String vramText() { return vramUsedBytes == null ? null : formatGiB(vramUsedBytes); }
        public String swapUsedText() { return swapUsedBytes == null ? null : formatBytesGb(swapUsedBytes); }
        public String swapTotalText() { return swapTotalBytes == null ? null : formatBytesGb(swapTotalBytes); }

        private static String formatBytesGb(long bytes) {
            return String.format(Locale.US, "%.1fGiB", bytes / (1024.0 * 1024.0 * 1024.0));
        }
    }

    public Snapshot snapshot() {
        return snapshot(null);
    }

    /** Reads only what [rows] show; everything for null. */
    Snapshot snapshot(List<String> rows) {
        boolean all = rows == null;
        boolean cores = all || rows.contains("showPerCore");
        boolean wantCpu = cores || rows.contains("showCPUUsage");
        if (!wantCpu) cpu.pause();
        if (!cores) lastTimeInState.clear();
        CpuLoad.Load load = wantCpu ? cpu.read() : null;
        int[] perCoreClk = cores ? getPerCoreClockMhz() : new int[0];

        long used = 0, total = 0;
        if (all || rows.contains("showRAM")) {
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            context.getSystemService(ActivityManager.class).getMemoryInfo(mi);
            total = Math.max(0L, mi.totalMem);
            used = Math.max(0L, mi.totalMem - mi.availMem);
        }
        long[] swap = all || rows.contains("showSwap") ? getSwapBytes() : null;

        boolean wantBattery = all || rows.contains("showBattery") || rows.contains("showBatteryTime")
            || rows.contains("showBatteryTemp") || rows.contains("showPower");
        if (!wantBattery) {
            batteryRuntimeEstimator.reset();
            lastBatteryDischarging = null;
        }
        boolean wantNet = all || rows.contains("showNet");
        if (!wantNet) lastNetWallMs = 0;
        long[] net = wantNet ? readNetRateBps() : null;

        return new Snapshot(load == null ? null : load.getPercent(), all || rows.contains("showGPULoad") ? getGpuUsagePercent() : null,
            fastestCoreMhz(perCoreClk), all ? getGpuClockMhz() : null,
            all || rows.contains("showTemp") ? getCpuTempC() : null, all || rows.contains("showGpuTemp") ? getGpuTempC() : null,
            used, total, total > 0 ? used * 100f / total : 0f, all || rows.contains("showVram") ? getVramUsedBytes() : null,
            wantBattery ? collectBattery() : new Battery(0f, false),
            load == null ? new int[0] : load.getPerCore(), perCoreClk,
            swap == null ? null : swap[0], swap == null ? null : swap[1],
            net == null ? null : net[0], net == null ? null : net[1]);
    }

    private final java.util.Map<Integer, long[][]> lastTimeInState = new java.util.HashMap<>();

    public synchronized int[] getPerCoreClockMhz() {
        int cores = Runtime.getRuntime().availableProcessors();
        int[] out = new int[Math.max(0, cores)];
        for (int i = 0; i < out.length; i++) {
            long[][] table = readTimeInState("/sys/devices/system/cpu/cpu" + i + "/cpufreq/stats/time_in_state");
            long khz = table == null ? -1L : averageKhz(lastTimeInState.put(i, table), table);
            if (khz <= 0L) {
                Long cur = readLongFromLine("/sys/devices/system/cpu/cpu" + i + "/cpufreq/scaling_cur_freq");
                khz = cur != null ? cur : 0L;
            }
            out[i] = khz > 0L ? (int) (khz / 1000L) : 0;
        }
        return out;
    }

    static long averageKhz(long[][] before, long[][] after) {
        if (before == null || after == null || !java.util.Arrays.equals(before[0], after[0])) return -1L;
        long weighted = 0L, time = 0L;
        for (int i = 0; i < after[0].length; i++) {
            long dt = after[1][i] - before[1][i];
            if (dt <= 0L) continue;
            weighted += after[0][i] * dt;
            time += dt;
        }
        return time > 0L ? weighted / time : -1L;
    }

    private static long[][] readTimeInState(String path) {
        List<long[]> rows = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new FileReader(path))) {
            String line;
            while ((line = r.readLine()) != null) {
                String[] parts = line.trim().split("\\s+");
                if (parts.length < 2) continue;
                try { rows.add(new long[] { Long.parseLong(parts[0]), Long.parseLong(parts[1]) }); }
                catch (NumberFormatException ignored) {}
            }
        } catch (Exception e) {
            return null;
        }
        if (rows.isEmpty()) return null;
        long[][] table = new long[2][rows.size()];
        for (int i = 0; i < rows.size(); i++) { table[0][i] = rows.get(i)[0]; table[1][i] = rows.get(i)[1]; }
        return table;
    }

    public long[] getSwapBytes() {
        long totalKb = -1, freeKb = -1;
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/meminfo"))) {
            String line;
            while ((line = r.readLine()) != null && (totalKb < 0 || freeKb < 0)) {
                if (line.startsWith("SwapTotal:")) totalKb = parseMeminfoKb(line);
                else if (line.startsWith("SwapFree:")) freeKb = parseMeminfoKb(line);
            }
        } catch (Exception e) { return null; }
        if (totalKb <= 0) return null;
        long used = Math.max(0L, (totalKb - Math.max(0L, freeKb))) * 1024L;
        return new long[]{used, totalKb * 1024L};
    }

    private static long parseMeminfoKb(String line) {
        String[] parts = line.trim().split("\\s+");
        if (parts.length < 2) return -1;
        Long v = parseLong(parts[1]);
        return v == null ? -1 : v;
    }

    private long lastNetRx = -1, lastNetTx = -1, lastNetWallMs = 0;

    public long[] readNetRateBps() {
        long rx = android.net.TrafficStats.getTotalRxBytes(), tx = android.net.TrafficStats.getTotalTxBytes();
        if (rx < 0 || tx < 0) return null;
        long now = SystemClock.elapsedRealtime();
        long prevRx = lastNetRx, prevTx = lastNetTx, prevWall = lastNetWallMs;
        lastNetRx = rx; lastNetTx = tx; lastNetWallMs = now;
        if (prevRx < 0 || prevWall <= 0) return null;
        long dt = now - prevWall;
        if (dt <= 0) return null;
        long down = Math.max(0L, (rx - prevRx) * 1000L / dt);
        long up = Math.max(0L, (tx - prevTx) * 1000L / dt);
        return new long[]{down, up};
    }

    private static int clampPercent(int v) { return v < 0 ? 0 : (v > 100 ? 100 : v); }

    private static String readFirstLine(String path) {
        try (BufferedReader r = new BufferedReader(new FileReader(path))) {
            return r.readLine();
        } catch (Exception e) {
            return null;
        }
    }

    private static String readNthLine(String path, int lineIndex) {
        try (BufferedReader r = new BufferedReader(new FileReader(path))) {
            String line = null;
            for (int i = 0; i <= lineIndex; i++) {
                line = r.readLine();
                if (line == null) return null;
            }
            return line;
        } catch (Exception e) {
            return null;
        }
    }

    private static Long readLongFromLine(String path) {
        String line = readFirstLine(path);
        return line == null ? null : parseLong(line.trim());
    }

    private static Integer readIntFromLine(String path) {
        String line = readFirstLine(path);
        return line == null ? null : parseInt(line.trim());
    }

    private static Long parseLong(String s) {
        try { return Long.parseLong(s); } catch (Exception e) { return null; }
    }

    private static Integer parseInt(String s) {
        try { return Integer.parseInt(s); } catch (Exception e) { return null; }
    }
}
