package com.qcom.aistack_objdetect;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Looper;
import android.os.PowerManager;

/**
 * Everything drive mode senses by itself, with no user input:
 *   speed        GPS speed when there is a fix; otherwise the accelerometer tells moving vs stopped
 *   temperature  CPU / GPU / NPU thermal sensors + Android's own thermal status
 *   power        battery level and whether it is charging (e.g. on the car charger)
 * A demo speed can override GPS for a demonstration (shown as "demo" everywhere).
 */
public class DriveSensors implements SensorEventListener, LocationListener {

    private static final long GPS_FRESH_MS = 5000;
    private static final double MOVING_STD = 0.25;          // m/s^2 of shaking that means "the vehicle moves"
    private static final double MOTION_ONLY_KMH = 30;       // speed assumed when moving but no GPS (city traffic)

    private final Context ctx;
    private final SensorManager sensors;
    private final LocationManager location;
    private final PowerManager power;

    private volatile double gpsKmh = -1;
    private volatile long gpsMs;
    private volatile double lat, lon;
    private volatile long fixMs;
    private volatile Double demoKmh;                         // null = not in demo mode

    // accelerometer: running mean / variance of the acceleration size over ~2 s
    private final double[] window = new double[100];
    private int count, pos;
    private final float[] gravity = new float[3];
    private boolean linear;

    public DriveSensors(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        sensors = (SensorManager) ctx.getSystemService(Context.SENSOR_SERVICE);
        location = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
        power = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
    }

    public void start() {
        Sensor s = sensors.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION);
        linear = s != null;
        if (s == null) s = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        if (s != null) sensors.registerListener(this, s, SensorManager.SENSOR_DELAY_GAME);
        startGps();
    }

    /** Called again after the location permission is granted. */
    public void startGps() {
        if (ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return;
        try {
            location.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, this, Looper.getMainLooper());
        } catch (Exception ignored) { }
    }

    public void stop() {
        sensors.unregisterListener(this);
        try { location.removeUpdates(this); } catch (Exception ignored) { }
    }

    private volatile double[] testFix;                       // {lat, lon, km/h}: a fixed position, for tests indoors

    /** A fixed test position instead of GPS (null = real GPS again). Readings placed with it must be marked as tests. */
    public void setTestFix(double[] latLonKmh) { testFix = latLonKmh; }
    public boolean isTestFix() { return testFix != null; }

    /** {latitude, longitude, speed km/h} of the last GPS fix if it is at most 5 s old, else null. */
    public double[] gpsFix() {
        double[] test = testFix;
        if (test != null) return test.clone();
        if (System.currentTimeMillis() - fixMs > GPS_FRESH_MS) return null;
        return new double[]{lat, lon, gpsKmh >= 0 && System.currentTimeMillis() - gpsMs < GPS_FRESH_MS ? gpsKmh : Double.NaN};
    }

    public void setDemoSpeed(Double kmh) { demoKmh = kmh; }
    public boolean isDemo() { return demoKmh != null; }

    /** Fills the sensed part of the controller's inputs. */
    public void read(AutoController.Inputs in) {
        in.moving = isMoving();
        if (demoKmh != null) {
            in.speedKmh = demoKmh;
            in.speedSource = "set with the demo slider";
        } else if (testFix != null) {
            in.speedKmh = testFix[2];
            in.speedSource = "test position";
        } else if (gpsKmh >= 0 && System.currentTimeMillis() - gpsMs < GPS_FRESH_MS) {
            in.speedKmh = gpsKmh;
            in.speedSource = "from GPS";
        } else {
            in.speedKmh = in.moving ? MOTION_ONLY_KMH : 0;
            in.speedSource = in.moving ? "no GPS, estimated from motion" : "no GPS, standing still";
        }
        in.npuC = PowerMonitor.npuTemp();
        in.cpuC = PowerMonitor.cpuTemp();
        in.thermalStatus = Build.VERSION.SDK_INT >= 29 ? power.getCurrentThermalStatus() : 0;
        Intent b = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (b != null) {
            int level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            in.batteryPct = level >= 0 ? level * 100 / Math.max(1, scale) : -1;
            int plugged = b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
            int status = b.getIntExtra(BatteryManager.EXTRA_STATUS, 0);
            in.charging = plugged != 0 || status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL;
        }
    }

    public static float gpuTemp() { return PowerMonitor.zoneTemp("gpuss-", true); }

    public synchronized boolean isMoving() {
        if (count < 20) return false;
        double sum = 0, sq = 0;
        for (int i = 0; i < count; i++) { sum += window[i]; sq += window[i] * window[i]; }
        double mean = sum / count;
        return Math.sqrt(Math.max(0, sq / count - mean * mean)) > MOVING_STD;
    }

    @Override
    public synchronized void onSensorChanged(SensorEvent e) {
        float x = e.values[0], y = e.values[1], z = e.values[2];
        if (!linear) {                                   // remove gravity with a slow low-pass filter
            for (int i = 0; i < 3; i++) gravity[i] = 0.9f * gravity[i] + 0.1f * e.values[i];
            x -= gravity[0]; y -= gravity[1]; z -= gravity[2];
        }
        window[pos] = Math.sqrt(x * x + y * y + z * z);
        pos = (pos + 1) % window.length;
        count = Math.min(count + 1, window.length);
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) { }

    @Override
    public void onLocationChanged(Location loc) {
        if (loc.hasSpeed()) { gpsKmh = loc.getSpeed() * 3.6; gpsMs = System.currentTimeMillis(); }
        lat = loc.getLatitude(); lon = loc.getLongitude(); fixMs = System.currentTimeMillis();
    }

    @Override public void onStatusChanged(String provider, int status, Bundle extras) { }
    @Override public void onProviderEnabled(String provider) { }
    @Override public void onProviderDisabled(String provider) { }
}
