package com.qcom.aistack_objdetect;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The unit's link to the central map server (08_City_AQI_Server).
 *
 * Every few seconds, on its own thread:
 *   up    the readings taken since the last time (a few numbers each: time, place, AQI, its uncertainty, speed)
 *   down  the server's cells around the unit: what all buses together know about the roads here
 * With no network the readings wait in a queue (the newest 5,000) and go up when the server is reachable again.
 * Only numbers leave the unit; pictures never do.
 */
public class MapSync {

    private static final String TAG = "MapSync";
    private static final long PERIOD_MS = 3000;
    private static final int MAX_QUEUE = 5000, BATCH = 200;
    public static final double AROUND_M = 800;

    /** One cell as the server knows it. */
    public static class ServerCell {
        public double swLat, swLon, neLat, neLon, aqi, sd, conf, ageS, staleS;
        public int cat, n, buses;
    }

    private final List<JSONObject> queue = new ArrayList<>();
    private volatile String server;
    private final String bus;
    private volatile boolean test;
    private volatile double[] around;                          // {lat, lon}: where to ask the map for
    private volatile List<ServerCell> cells = new ArrayList<>();
    private volatile long lastOkMs, cellsAtMs;
    private volatile String status = "Not connected yet";
    private volatile int sent;
    private Thread thread;

    public MapSync(String server, String bus) {
        this.server = clean(server);
        this.bus = bus;
    }

    private static String clean(String s) {
        s = s == null ? "" : s.trim();
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s;
    }

    public void setServer(String s) { server = clean(s); status = "Not connected yet"; lastOkMs = 0; }
    public String server() { return server; }
    public String bus() { return bus; }
    /** True while the position is a fixed test position: the readings are then marked as tests. */
    public void setTest(boolean t) { test = t; }

    public void start() {
        if (thread != null) return;
        thread = new Thread(this::run, "map-sync");
        thread.start();
    }

    public void stop() {
        if (thread != null) thread.interrupt();
        thread = null;
    }

    /** A reading to send (t in seconds). */
    public void add(double t, double lat, double lon, double aqi, double sd, double speedKmh) {
        try {
            JSONObject r = new JSONObject();
            r.put("t", t); r.put("lat", lat); r.put("lon", lon);
            r.put("aqi", Math.round(aqi * 10) / 10.0); r.put("sd", Math.round(sd * 10) / 10.0);
            if (!Double.isNaN(speedKmh)) r.put("speed", Math.round(speedKmh * 10) / 10.0);
            synchronized (queue) {
                queue.add(r);
                while (queue.size() > MAX_QUEUE) queue.remove(0);
            }
        } catch (Exception ignored) { }
    }

    public void setPlace(double lat, double lon) { around = new double[]{lat, lon}; }

    public int sent() { return sent; }
    public int waiting() { synchronized (queue) { return queue.size(); } }
    public boolean connected() { return System.currentTimeMillis() - lastOkMs < 3 * PERIOD_MS + 2000; }
    public String status() { return status; }
    /** The server's cells around the unit, if they were fetched in the last 30 s; else an empty list. */
    public List<ServerCell> cells() { return System.currentTimeMillis() - cellsAtMs < 30_000 ? cells : new ArrayList<>(); }

    private void run() {
        while (!Thread.currentThread().isInterrupted()) {
            try {
                if (server.isEmpty()) { status = "No server address set"; Thread.sleep(PERIOD_MS); continue; }
                upload();
                download();
                lastOkMs = System.currentTimeMillis();
                status = "Connected";
            } catch (InterruptedException e) {
                return;
            } catch (Exception e) {
                status = "Server not reachable (" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()) + ")";
                Log.d(TAG, "sync failed: " + e);
            }
            try { Thread.sleep(PERIOD_MS); } catch (InterruptedException e) { return; }
        }
    }

    private void upload() throws Exception {
        while (true) {
            List<JSONObject> batch;
            synchronized (queue) {
                if (queue.isEmpty()) return;
                batch = new ArrayList<>(queue.subList(0, Math.min(BATCH, queue.size())));
            }
            JSONObject body = new JSONObject();
            body.put("bus", bus);
            body.put("test", test);
            body.put("kind", "camera");
            body.put("readings", new JSONArray(batch));
            http("POST", server + "/api/readings", body.toString());
            synchronized (queue) { queue.subList(0, Math.min(batch.size(), queue.size())).clear(); }   // sent: forget them
            sent += batch.size();
        }
    }

    private void download() throws Exception {
        double[] at = around;
        if (at == null) return;
        String json = http("GET", String.format(Locale.US, "%s/api/map?lat=%.6f&lon=%.6f&r=%.0f", server, at[0], at[1], AROUND_M), null);
        JSONArray arr = new JSONObject(json).getJSONArray("cells");
        List<ServerCell> out = new ArrayList<>(arr.length());
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            ServerCell c = new ServerCell();
            c.swLat = o.getJSONArray("sw").getDouble(0); c.swLon = o.getJSONArray("sw").getDouble(1);
            c.neLat = o.getJSONArray("ne").getDouble(0); c.neLon = o.getJSONArray("ne").getDouble(1);
            c.aqi = o.getDouble("aqi"); c.sd = o.getDouble("sd"); c.conf = o.getDouble("conf"); c.ageS = o.getDouble("age_s");
            c.cat = o.getInt("cat"); c.n = o.getInt("n"); c.buses = o.getInt("buses");
            c.staleS = o.optDouble("stale_s", Double.NaN);
            out.add(c);
        }
        cells = out;
        cellsAtMs = System.currentTimeMillis();
    }

    private static String http(String method, String url, String body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(3000);
            c.setReadTimeout(5000);
            c.setRequestMethod(method);
            if (body != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                try (OutputStream o = c.getOutputStream()) { o.write(body.getBytes(StandardCharsets.UTF_8)); }
            }
            int code = c.getResponseCode();
            if (code != 200) throw new IllegalStateException("server answered " + code);
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream buf = new ByteArrayOutputStream();
                byte[] chunk = new byte[8192];
                int n;
                while ((n = in.read(chunk)) != -1) buf.write(chunk, 0, n);
                return buf.toString("UTF-8");
            }
        } finally {
            c.disconnect();
        }
    }
}
