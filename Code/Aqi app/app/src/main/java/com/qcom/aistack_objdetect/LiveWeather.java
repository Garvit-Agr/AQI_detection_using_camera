package com.qcom.aistack_objdetect;

import android.annotation.SuppressLint;
import android.content.Context;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Looper;
import android.util.Log;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Calendar;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Gets the weather inputs of the model automatically:
 *
 *   1. Where are we?  GPS (precise) -> network location -> internet address (city level)
 *   2. Weather there: Open-Meteo (free, no key) gives temperature, humidity and day/night
 *   3. Season:        from the month, same months as the TRAQID dataset
 *
 * Runs blocking network calls, so call fetch() from a background thread.
 */
public class LiveWeather {

    private static final String TAG = "LiveWeather";
    private static final int GPS_WAIT_SECONDS = 8;

    public static class Result {
        public double lat, lon;
        public String place = "";          // e.g. "Hyderabad"
        public String locationSource = ""; // "GPS", "Network" or "internet, city level"
        public double temperatureC, humidityPct;
        public boolean night;
        public String season;              // "Summer", "Winter" or "Monsoon"
        public long fetchedAtMs;

        /** Weather input in the app's encoding: scaled temperature, scaled humidity, season (0 Summer, 1 Winter, 2 Monsoon), night (0/1). */
        public float[] modelInput() {
            float s = season.equals("Summer") ? 0f : season.equals("Winter") ? 1f : 2f;
            return new float[]{(float) ((temperatureC - 30.99) / 5.61), (float) ((humidityPct - 38.61) / 13.62), s, night ? 1f : 0f};
        }
    }

    private final Context ctx;

    public LiveWeather(Context ctx) {
        this.ctx = ctx.getApplicationContext();
    }

    /** Full lookup: location, then weather. Throws if there is no internet. */
    public Result fetch(boolean locationPermission) throws Exception {
        Result r = new Result();
        Location loc = locationPermission ? deviceLocation() : null;
        if (loc != null) {
            r.lat = loc.getLatitude();
            r.lon = loc.getLongitude();
            r.locationSource = LocationManager.GPS_PROVIDER.equals(loc.getProvider()) ? "GPS" : "Network";
        } else {
            // No GPS fix (e.g. indoors): use the location of our internet address
            JSONObject ip = getJson("http://ip-api.com/json/?fields=status,city,lat,lon");
            r.lat = ip.getDouble("lat");
            r.lon = ip.getDouble("lon");
            r.place = ip.optString("city", "");
            r.locationSource = "internet, city level";
        }

        JSONObject w = getJson(String.format(java.util.Locale.US,
                "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f&current=temperature_2m,relative_humidity_2m,is_day",
                r.lat, r.lon)).getJSONObject("current");
        r.temperatureC = w.getDouble("temperature_2m");
        r.humidityPct = w.getDouble("relative_humidity_2m");
        r.night = w.getInt("is_day") == 0;
        r.season = seasonFor(Calendar.getInstance().get(Calendar.MONTH) + 1);
        r.fetchedAtMs = System.currentTimeMillis();
        Log.i(TAG, String.format("%s (%s) %.4f,%.4f: %.1f C, %.0f%%, %s, %s", r.place, r.locationSource, r.lat, r.lon,
                r.temperatureC, r.humidityPct, r.night ? "Night" : "Day", r.season));
        return r;
    }

    /** Same month groups as the dataset: Mar-Jun Summer, Jul-Oct Monsoon, Nov-Feb Winter. */
    public static String seasonFor(int month) {
        if (month >= 3 && month <= 6) return "Summer";
        if (month >= 7 && month <= 10) return "Monsoon";
        return "Winter";
    }

    /** Waits up to GPS_WAIT_SECONDS for a fresh GPS or network fix; returns null if none. */
    @SuppressLint("MissingPermission")
    private Location deviceLocation() {
        LocationManager lm = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) return null;
        final Location[] found = {null};
        CountDownLatch latch = new CountDownLatch(1);
        LocationListener listener = l -> {
            if (found[0] == null) found[0] = l;
            latch.countDown();
        };
        try {
            for (String p : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
                if (lm.isProviderEnabled(p)) lm.requestLocationUpdates(p, 1000, 0, listener, Looper.getMainLooper());
            }
            latch.await(GPS_WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (Exception e) {
            Log.w(TAG, "location request failed", e);
        } finally {
            lm.removeUpdates(listener);
        }
        if (found[0] == null) Log.i(TAG, "No GPS/network fix within " + GPS_WAIT_SECONDS + " s, using internet location");
        return found[0];
    }

    private static JSONObject getJson(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(8000);
        try (BufferedReader in = new BufferedReader(new InputStreamReader(c.getInputStream()))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = in.readLine()) != null) sb.append(line);
            return new JSONObject(sb.toString());
        } finally {
            c.disconnect();
        }
    }
}
