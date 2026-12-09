package com.qcom.aistack_objdetect;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Debug;
import android.os.Process;
import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * What the QIDK itself reports, read cheaply. The board has 75 thermal zones; each sensor's files are found once
 * and remembered, so a temperature is one small file read instead of a scan of every zone.
 * Read from a background thread: snapshot() takes a few milliseconds.
 */
final class QidkSensors {

    private static final Map<String, File[]> ZONES = new HashMap<>();

    private QidkSensors() { }

    /** The temp files of the zones whose type is name (or starts with it), found on first use. */
    private static File[] zones(String name, boolean prefix) {
        String key = name + (prefix ? "*" : "");
        synchronized (ZONES) {
            File[] found = ZONES.get(key);
            if (found != null) return found;
            List<File> list = new ArrayList<>();
            File[] all = new File("/sys/class/thermal").listFiles((d, n) -> n.startsWith("thermal_zone"));
            if (all != null) for (File z : all) {
                String type = line(new File(z, "type"));
                if (type != null && (prefix ? type.startsWith(name) : type.equals(name))) list.add(new File(z, "temp"));
            }
            found = list.toArray(new File[0]);
            ZONES.put(key, found);
            return found;
        }
    }

    /** The hottest of those zones in °C, 0 when the board has none. */
    static float temp(String name, boolean prefix) {
        float best = 0;
        for (File f : zones(name, prefix)) {
            String t = line(f);
            try { best = Math.max(best, Integer.parseInt(t.trim()) / 1000f); } catch (Exception ignored) { }
        }
        return best;
    }

    static float npuC() { return temp("nsph", true); }
    static float cpuC() { return temp("cpu-", true); }
    static float gpuC() { return temp("gpuss-", true); }
    static float ddrC() { return temp("ddr", false); }
    static float skinC() { return temp("skin-msm-therm", false); }

    /** Current clock of a CPU core in GHz (NaN if hidden). */
    static double coreGhz(int core) {
        String s = line(new File("/sys/devices/system/cpu/cpu" + core + "/cpufreq/scaling_cur_freq"));
        try { return Long.parseLong(s.trim()) / 1e6; } catch (Exception e) { return Double.NaN; }
    }

    /** Everything the QIDK panel shows that does not come from the model, at one moment. */
    static final class Snapshot {
        double npuC, cpuC, gpuC, ddrC, skinC;
        double bigGhz, littleGhz;
        double appMb, freeMb;
        double watts;                      // NaN when the board does not report battery current
        double appCpuPct;                  // this app, one core = 100%
    }

    private static long lastCpuMs = -1, lastWallMs;
    private static long lastPssAt;
    private static double lastPssMb = Double.NaN;

    static Snapshot snapshot(Context ctx) {
        Snapshot s = new Snapshot();
        s.npuC = valid(npuC());
        s.cpuC = valid(cpuC());
        s.gpuC = valid(gpuC());
        s.ddrC = valid(ddrC());
        s.skinC = valid(skinC());
        s.bigGhz = coreGhz(7);
        s.littleGhz = coreGhz(0);
        long now = SystemClock.elapsedRealtime();
        if (now - lastPssAt > 3000 || Double.isNaN(lastPssMb)) {     // PSS walks the page tables: not every second
            lastPssMb = Debug.getPss() / 1024.0;
            lastPssAt = now;
        }
        s.appMb = lastPssMb;
        ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        s.freeMb = mi.availMem / 1048576.0;
        s.watts = watts(ctx);
        long cpu = Process.getElapsedCpuTime();
        s.appCpuPct = lastCpuMs < 0 ? Double.NaN : 100.0 * (cpu - lastCpuMs) / Math.max(1, now - lastWallMs);
        lastCpuMs = cpu;
        lastWallMs = now;
        return s;
    }

    /** Battery power in watts; NaN if the board only has a stub (no current, or an impossibly small one). */
    private static double watts(Context ctx) {
        BatteryManager b = (BatteryManager) ctx.getSystemService(Context.BATTERY_SERVICE);
        long microAmps = b.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
        Intent status = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int milliVolts = status != null ? status.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) : 0;
        if (microAmps == Long.MIN_VALUE || microAmps == 0 || milliVolts <= 0) return Double.NaN;
        double w = Math.abs(microAmps) / 1e6 * milliVolts / 1e3;
        return w < 0.3 || w > 40 ? Double.NaN : w;
    }

    private static double valid(float t) { return t > 0 && t < 150 ? t : Double.NaN; }

    private static String line(File f) {
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            return r.readLine();
        } catch (Exception e) {
            return null;
        }
    }
}
