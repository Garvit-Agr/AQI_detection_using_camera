package com.qcom.aistack_objdetect;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.wifi.WifiManager;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The fleet's link to the central AQI server on the laptop. Finds it on the Wi-Fi (the server broadcasts
 * "CITYAQI <ip> <port>" on UDP 8766), or uses the last address that worked, or localhost (USB with adb reverse).
 * Once a second it sends every bus's status (position, speed, class, how sure, device numbers) and the readings
 * each bus took since the last message. No video is ever sent.
 */
public class FleetLink {

    private static final String TAG = "FleetLink";
    private static final int BEACON_PORT = 8766;

    private final Context ctx;
    private final LiveFleet fleet;
    private volatile boolean running;
    private Thread thread;
    private volatile String server;
    public volatile String status = "Looking for the server…";
    public volatile boolean connected;
    public volatile int messages, readingsSent;
    private boolean started;

    public FleetLink(Context ctx, LiveFleet fleet) {
        this.ctx = ctx.getApplicationContext();
        this.fleet = fleet;
    }

    private SharedPreferences prefs() { return ctx.getSharedPreferences("fleet_link", Context.MODE_PRIVATE); }

    public String server() { return server; }

    public void start() {
        if (running) return;
        running = true;
        thread = new Thread(this::loop, "fleet-link");
        thread.start();
    }

    public void stop() {
        running = false;
        if (thread != null) thread.interrupt();
        String s = server;
        if (s != null) new Thread(() -> { try { http("POST", s + "/api/demo/stop", "{}"); } catch (Exception ignored) { } }).start();
    }

    private void loop() {
        while (running) {
            try {
                if (server == null) {
                    server = find();
                    if (server == null) { status = "Looking for the server…"; Thread.sleep(2000); continue; }
                    prefs().edit().putString("server", server).apply();
                }
                if (!started) {
                    http("POST", server + "/api/demo/start", String.format(Locale.US, "{\"device\":\"QIDK\",\"buses\":%d}", fleet.buses.size()));
                    started = true;
                }
                if (fleet.ready && !fleet.finished) send();
                connected = true;
                status = "Server " + server.replace("http://", "");
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                return;
            } catch (Exception e) {
                connected = false;
                status = "Server lost, looking again…";
                server = null;
                started = false;
                try { Thread.sleep(1500); } catch (InterruptedException ie) { return; }
            }
        }
    }

    /** The server's address: a beacon on the Wi-Fi, the last one that worked, or localhost over USB. */
    private String find() {
        List<String> tryThese = new ArrayList<>();
        String beacon = listen(2500);
        if (beacon != null) tryThese.add(beacon);
        String saved = prefs().getString("server", null);
        if (saved != null) tryThese.add(saved);
        tryThese.add("http://localhost:8765");
        for (String s : tryThese) {
            try {
                http("GET", s + "/api/stats", null);
                return s;
            } catch (Exception ignored) { }
        }
        return null;
    }

    private String listen(int ms) {
        WifiManager.MulticastLock lock = null;
        try {
            WifiManager wm = (WifiManager) ctx.getSystemService(Context.WIFI_SERVICE);
            if (wm != null) { lock = wm.createMulticastLock("fleet-link"); lock.acquire(); }
            try (DatagramSocket sock = new DatagramSocket(BEACON_PORT)) {
                sock.setSoTimeout(ms);
                byte[] buf = new byte[128];
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                sock.receive(p);
                String[] f = new String(p.getData(), 0, p.getLength(), StandardCharsets.UTF_8).trim().split(" ");
                if (f.length >= 3 && f[0].equals("CITYAQI")) {
                    String ip = p.getAddress().getHostAddress();
                    return "http://" + ip + ":" + f[2];
                }
            }
        } catch (Exception e) {
            Log.d(TAG, "no beacon: " + e.getMessage());
        } finally {
            if (lock != null && lock.isHeld()) lock.release();
        }
        return null;
    }

    private void send() throws Exception {
        JSONArray arr = new JSONArray();
        int n = 0;
        boolean saver = fleet.saver;
        float npuC = PowerMonitor.npuTemp(), cpuC = PowerMonitor.cpuTemp();
        for (LiveFleet.Bus b : fleet.buses) {
            JSONObject o = new JSONObject();
            o.put("bus", b.name);
            o.put("lat", b.latNow);
            o.put("lon", b.lonNow);
            o.put("speed", Math.round(b.kmh * 10) / 10.0);
            if (b.shown >= 0) { o.put("cls", b.shown); o.put("conf", Math.round(b.shownConf * 100) / 100.0); }
            o.put("npu_c", Math.round(npuC * 10) / 10.0);
            o.put("cpu_c", Math.round(cpuC * 10) / 10.0);
            o.put("npu_fps", Math.round(b.requestedHz * 100) / 100.0);      // the bus's current f(v)
            o.put("looks_s", b.looksThisSecond);                             // f(v) rounded up: looks in this second
            o.put("profile", saver ? "power_saver" : "burst");
            JSONArray rs = new JSONArray();
            long nowMs = android.os.SystemClock.elapsedRealtime();
            for (double[] r : b.takeOutbox()) {
                JSONObject j = new JSONObject();
                j.put("aqi", r[0]); j.put("sd", r[1]); j.put("lat", r[2]); j.put("lon", r[3]); j.put("conf", r[4]);
                j.put("age_s", Math.max(0, nowMs - (long) r[5]) / 1000.0);    // how long ago it was taken (no clock sync needed)
                j.put("said", (int) r[6]); j.put("shown", (int) r[7]);          // the bus's own jump guard: the server copies it
                j.put("held", (int) r[8]); j.put("confirmed", (int) r[9]); j.put("shown_conf", r[10]);
                rs.put(j);
                n++;
            }
            o.put("readings", rs);
            arr.put(o);
        }
        http("POST", server + "/api/fleet", new JSONObject().put("buses", arr).toString());
        messages++;
        readingsSent += n;
    }

    private static String http(String method, String url, String body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(1500);
        c.setReadTimeout(3000);
        c.setRequestMethod(method);
        if (body != null) {
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            try (OutputStream os = c.getOutputStream()) { os.write(body.getBytes(StandardCharsets.UTF_8)); }
        }
        int code = c.getResponseCode();
        try (InputStream in = code < 400 ? c.getInputStream() : c.getErrorStream()) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int k;
            while (in != null && (k = in.read(buf)) > 0) bo.write(buf, 0, k);
            if (code >= 400) throw new Exception("HTTP " + code);
            return bo.toString("UTF-8");
        } finally {
            c.disconnect();
        }
    }
}
