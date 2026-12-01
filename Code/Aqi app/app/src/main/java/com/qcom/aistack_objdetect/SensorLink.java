package com.qcom.aistack_objdetect;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.util.Log;

/**
 * The sensor node in the car: an ESP32 with the sensors (temperature, humidity, and PM2.5 / PM10 if fitted), plugged
 * into the QIDK's USB port. Once a second the ESP32 prints one text line at 115200 baud:
 *
 *     AQ,<temperature °C>,<humidity %>,<PM2.5 µg/m3>,<PM10 µg/m3>        e.g.  AQ,28.52,41.3,36.0,71.5
 *
 * PM values may be left empty when no PM sensor is fitted (AQ,28.52,41.3,,). Firmware: esp32_aq_node/esp32_aq_node.ino.
 *
 * The lab's Air Node (aq_node_calibrated.ino: SDS011, AHT10, NDIR CO2, DS3231 clock, SD card) is read as it is, with
 * no change to its firmware: once a minute it prints, also at 115200 baud,
 *
 *     [DATA] 2026-11-16 18:31:00 | T 27.50 | RH 48.20 | PM2.5 40.1 -> 48.1 | PM10 62.0 -> 52.7 | CO2 512 -> 453  (raw -> cal)
 *
 * The calibrated values (after "->") are used; "NA" means that sensor gave no value this time.
 *
 * The node as lent to us (16 Nov 2026) runs other firmware: every 15 s it prints a block,
 *
 *     Time   : 16-11-2026 23:11:21
 *     Temp   : 29.15 C   Humidity: 41.79 %
 *     PM2.5  : 35.4 ug/m3   PM10: 62.1 ug/m3
 *     CO2    : 717 ppm
 *
 * read line by line (BlockParser): the reading is complete at the CO2 line (or at the next block's Time line).
 *
 * The usual USB-serial chips on ESP32 boards are handled directly, with no extra library: CP210x (Silicon Labs),
 * CH340 (WCH) and USB CDC (ESP32-S2/S3/C3 native USB, CH9102). Android asks once for permission to use the device.
 */
public class SensorLink {

    private static final String TAG = "SensorLink";
    private static final String ACTION_PERMISSION = "com.qcom.aistack_objdetect.USB_PERMISSION";
    private static final int BAUD = 115200;
    public static final long FRESH_MS = 150_000;               // the Air Node measures once a minute

    public static class Reading {
        public double tempC = Double.NaN, humPct = Double.NaN, pm25 = Double.NaN, pm10 = Double.NaN, co2 = Double.NaN;
        public long atMs;
        public String nodeTime = "";                            // the node's own clock (Air Node), "" for AQ lines

        public boolean hasPm() { return !Double.isNaN(pm25) || !Double.isNaN(pm10); }

        /** CPCB AQI from PM2.5 and PM10: the larger of the two sub-indices (as TRAQID computes it). */
        public double aqi() {
            double a = Double.isNaN(pm25) ? -1 : subIndex(pm25, PM25_BREAKS);
            double b = Double.isNaN(pm10) ? -1 : subIndex(pm10, PM10_BREAKS);
            return Math.max(a, b);
        }

        /** 0 Good .. 5 Severe, or -1 without a PM reading. */
        public int category() {
            double a = aqi();
            return a < 0 ? -1 : a <= 50 ? 0 : a <= 100 ? 1 : a <= 200 ? 2 : a <= 300 ? 3 : a <= 400 ? 4 : 5;
        }
    }

    // CPCB breakpoints: concentration (µg/m3) at AQI 0, 50, 100, 200, 300, 400, 500
    private static final double[] AQI_STEPS = {0, 50, 100, 200, 300, 400, 500};
    private static final double[] PM25_BREAKS = {0, 30, 60, 90, 120, 250, 380};
    private static final double[] PM10_BREAKS = {0, 50, 100, 250, 350, 430, 510};

    static double subIndex(double c, double[] br) {
        if (c <= 0) return 0;
        for (int i = 1; i < br.length; i++)
            if (c <= br[i]) return AQI_STEPS[i - 1] + (c - br[i - 1]) * (AQI_STEPS[i] - AQI_STEPS[i - 1]) / (br[i] - br[i - 1]);
        return 500;
    }

    /** "AQ,28.52,41.3,36.0,71.5" -> reading; null if the line is not a sensor line. */
    public static Reading parse(String line) {
        line = line.trim();
        if (line.startsWith("[DATA]")) return parseAirNode(line);
        if (!line.startsWith("AQ,")) return null;
        String[] p = line.split(",", -1);
        if (p.length < 3) return null;
        Reading r = new Reading();
        r.tempC = num(p[1]);
        r.humPct = num(p[2]);
        if (p.length > 3) r.pm25 = num(p[3]);
        if (p.length > 4) r.pm10 = num(p[4]);
        if (Double.isNaN(r.tempC) || Double.isNaN(r.humPct)) return null;
        if (r.tempC < -20 || r.tempC > 70 || r.humPct < 0 || r.humPct > 100) return null;      // a broken sensor line
        r.atMs = System.currentTimeMillis();
        return r;
    }

    private static final java.util.regex.Pattern AIR_NODE = java.util.regex.Pattern.compile(
            "\\[DATA\\]\\s*(\\S+ \\S+)\\s*\\|\\s*T\\s*(\\S+)\\s*\\|\\s*RH\\s*(\\S+)\\s*\\|\\s*PM2\\.5\\s*(.*?)\\s*\\|\\s*PM10\\s*(.*?)\\s*\\|\\s*CO2\\s*(.*?)(\\s+\\(.*)?$");

    /** The Air Node's "[DATA] …" line -> reading (calibrated PM and CO2); null if it is not one. */
    static Reading parseAirNode(String line) {
        java.util.regex.Matcher m = AIR_NODE.matcher(line);
        if (!m.find()) return null;
        Reading r = new Reading();
        r.nodeTime = m.group(1);
        r.tempC = num(m.group(2));
        r.humPct = num(m.group(3));
        r.pm25 = calibrated(m.group(4));
        r.pm10 = calibrated(m.group(5));
        r.co2 = calibrated(m.group(6));
        if (Double.isNaN(r.tempC) || Double.isNaN(r.humPct) || r.tempC < -20 || r.tempC > 70 || r.humPct < 0 || r.humPct > 100) {
            if (!r.hasPm()) return null;                       // nothing usable on this line
        }
        r.atMs = System.currentTimeMillis();
        return r;
    }

    /** "40.1 -> 48.1" -> 48.1 (the calibrated value), "NA" -> NaN. */
    private static double calibrated(String s) {
        int k = s.indexOf("->");
        return num(k >= 0 ? s.substring(k + 2) : s);
    }

    private static double num(String s) {
        try { return s.trim().isEmpty() ? Double.NaN : Double.parseDouble(s.trim()); } catch (Exception e) { return Double.NaN; }
    }

    // ---------------------------------------------------------------------------------------------

    private volatile Reading latest;
    private volatile String status = "ESP32 not connected";
    private volatile long lines;
    private volatile boolean testValues;
    private Thread thread;

    public void start(Context ctx) {
        if (thread != null) return;
        Context app = ctx.getApplicationContext();
        thread = new Thread(() -> run(app), "sensor-link");
        thread.start();
    }

    public void stop() {
        if (thread != null) thread.interrupt();
        thread = null;
    }

    /** The newest reading if it is at most 10 s old, else null. */
    public Reading fresh() {
        Reading r = latest;
        return r != null && System.currentTimeMillis() - r.atMs <= FRESH_MS ? r : null;
    }

    public String status() { return status; }
    public long lines() { return lines; }

    /** Bench test without the hardware: a steady test reading every second. */
    public void setTestValues(boolean on) { testValues = on; }
    public boolean isTestValues() { return testValues; }

    private final BlockParser block = new BlockParser();

    private void accept(String line) {
        Reading r = parse(line);
        if (r == null) r = block.add(line);
        if (r == null) return;
        latest = r;
        lines++;
    }

    /** The Air Node's 15-s block (Time / Temp + Humidity / PM2.5 + PM10 / CO2 lines), one line at a time. */
    static class BlockParser {
        private static final java.util.regex.Pattern TIME = java.util.regex.Pattern.compile("^Time\\s*:\\s*(.+)$"),
                TEMP = java.util.regex.Pattern.compile("^Temp\\s*:\\s*(\\S+)\\s*C\\s+Humidity\\s*:\\s*(\\S+)"),
                PM = java.util.regex.Pattern.compile("^PM2\\.5\\s*:\\s*(\\S+).*?PM10\\s*:\\s*(\\S+)"),
                CO2 = java.util.regex.Pattern.compile("^CO2\\s*:\\s*(\\S+)");
        private Reading open;

        /** Feeds one line; returns a reading when one block is complete. */
        Reading add(String line) {
            line = line.trim();
            java.util.regex.Matcher m;
            if ((m = TIME.matcher(line)).find()) {
                Reading done = finish();
                open = new Reading();
                open.nodeTime = m.group(1).trim();
                return done;
            }
            if (open == null) return null;
            if ((m = TEMP.matcher(line)).find()) { open.tempC = num(m.group(1)); open.humPct = num(m.group(2)); }
            else if ((m = PM.matcher(line)).find()) { open.pm25 = num(m.group(1)); open.pm10 = num(m.group(2)); }
            else if ((m = CO2.matcher(line)).find()) { open.co2 = num(m.group(1)); return finish(); }
            return null;
        }

        private Reading finish() {
            Reading r = open;
            open = null;
            if (r == null) return null;
            boolean climate = !Double.isNaN(r.tempC) && !Double.isNaN(r.humPct) && r.tempC > -20 && r.tempC < 70 && r.humPct >= 0 && r.humPct <= 100;
            if (!climate) { r.tempC = Double.NaN; r.humPct = Double.NaN; }
            if (!climate && !r.hasPm()) return null;
            r.atMs = System.currentTimeMillis();
            return r;
        }
    }

    private void run(Context ctx) {
        UsbManager usb = (UsbManager) ctx.getSystemService(Context.USB_SERVICE);
        String asked = "";
        while (!Thread.currentThread().isInterrupted()) {
            try {
                if (testValues) {
                    double t = System.currentTimeMillis() / 1000.0;
                    accept(String.format(java.util.Locale.US, "AQ,%.2f,%.1f,%.1f,%.1f", 28.5 + Math.sin(t / 30), 45 + 3 * Math.sin(t / 50),
                            55 + 20 * Math.sin(t / 20), 105 + 35 * Math.sin(t / 20)));
                    status = "Test values (no ESP32)";
                    Thread.sleep(1000);
                    continue;
                }
                UsbDevice dev = null;
                if (usb != null) for (UsbDevice d : usb.getDeviceList().values()) if (kind(d) != 0) { dev = d; break; }
                if (dev == null) {
                    status = "ESP32 not connected";
                    Thread.sleep(2000);
                    continue;
                }
                if (!usb.hasPermission(dev)) {
                    status = "Allow USB access for the ESP32";
                    if (!asked.equals(dev.getDeviceName())) {      // ask once per plug-in
                        asked = dev.getDeviceName();
                        usb.requestPermission(dev, PendingIntent.getBroadcast(ctx, 0,
                                new Intent(ACTION_PERMISSION).setPackage(ctx.getPackageName()), PendingIntent.FLAG_MUTABLE));
                    }
                    Thread.sleep(1000);
                    continue;
                }
                readFrom(usb, dev);
                asked = "";
            } catch (InterruptedException e) {
                return;
            } catch (Exception e) {
                Log.w(TAG, "sensor link", e);
                status = "ESP32 link lost, retrying";
                try { Thread.sleep(2000); } catch (InterruptedException ie) { return; }
            }
        }
    }

    private static final int CP210X = 1, CH340 = 2, CDC = 3;

    /** Which serial chip this USB device is, 0 = not a serial device we know. */
    private static int kind(UsbDevice d) {
        if (d.getVendorId() == 0x10C4) return CP210X;
        if (d.getVendorId() == 0x1A86 && (d.getProductId() == 0x7523 || d.getProductId() == 0x5523)) return CH340;
        for (int i = 0; i < d.getInterfaceCount(); i++)
            if (d.getInterface(i).getInterfaceClass() == UsbConstants.USB_CLASS_CDC_DATA) return CDC;
        return 0;
    }

    /** Opens the device, sets 115200 8N1 and reads lines until it is unplugged. */
    private void readFrom(UsbManager usb, UsbDevice dev) throws Exception {
        int kind = kind(dev);
        UsbInterface data = dev.getInterface(0);
        if (kind == CDC)
            for (int i = 0; i < dev.getInterfaceCount(); i++)
                if (dev.getInterface(i).getInterfaceClass() == UsbConstants.USB_CLASS_CDC_DATA) data = dev.getInterface(i);
        UsbEndpoint in = null;
        for (int i = 0; i < data.getEndpointCount(); i++) {
            UsbEndpoint e = data.getEndpoint(i);
            if (e.getType() == UsbConstants.USB_ENDPOINT_XFER_BULK && e.getDirection() == UsbConstants.USB_DIR_IN) in = e;
        }
        if (in == null) throw new IllegalStateException("no serial input on the USB device");
        UsbDeviceConnection c = usb.openDevice(dev);
        if (c == null) throw new IllegalStateException("could not open the USB device");
        try {
            if (kind == CDC && data.getId() != 0) c.claimInterface(dev.getInterface(0), true);   // the control interface
            c.claimInterface(data, true);
            byte[] baud = {(byte) BAUD, (byte) (BAUD >> 8), (byte) (BAUD >> 16), (byte) (BAUD >> 24)};
            if (kind == CP210X) {
                c.controlTransfer(0x41, 0x00, 0x0001, 0, null, 0, 1000);              // enable the UART
                c.controlTransfer(0x41, 0x1E, 0, 0, baud, 4, 1000);                   // baud rate
                c.controlTransfer(0x41, 0x03, 0x0800, 0, null, 0, 1000);              // 8 data bits, no parity, 1 stop
            } else if (kind == CH340) {
                c.controlTransfer(0x40, 0xA1, 0, 0, null, 0, 1000);                   // serial init
                int factor = 1532620800 / BAUD, divisor = 3;
                while (factor > 0xfff0 && divisor > 0) { factor >>= 3; divisor--; }
                factor = 0x10000 - factor;
                c.controlTransfer(0x40, 0x9A, 0x1312, (factor & 0xff00) | divisor | 0x80, null, 0, 1000);
                c.controlTransfer(0x40, 0x9A, 0x0f2c, factor & 0xff, null, 0, 1000);
                c.controlTransfer(0x40, 0x9A, 0x2518, 0x00c3, null, 0, 1000);         // RX + TX on, 8 data bits
            } else {
                byte[] coding = {baud[0], baud[1], baud[2], baud[3], 0, 0, 8};        // 115200, 1 stop, no parity, 8 bits
                c.controlTransfer(0x21, 0x20, 0, 0, coding, 7, 1000);
                c.controlTransfer(0x21, 0x22, 0x0003, 0, null, 0, 1000);              // DTR + RTS: tells a CDC device to send
            }
            status = "ESP32 connected, waiting for data";
            byte[] buf = new byte[256];
            StringBuilder line = new StringBuilder();
            long lastData = System.currentTimeMillis();
            while (!Thread.currentThread().isInterrupted()) {
                int n = c.bulkTransfer(in, buf, buf.length, 500);
                if (n > 0) {
                    lastData = System.currentTimeMillis();
                    for (int i = 0; i < n; i++) {
                        char ch = (char) (buf[i] & 0xff);
                        if (ch == '\n') { accept(line.toString()); line.setLength(0); }
                        else if (ch != '\r' && line.length() < 200) line.append(ch);
                    }
                    if (fresh() != null) status = "ESP32 connected";
                } else if (!usb.getDeviceList().containsValue(dev)) {
                    return;                                                           // unplugged
                } else if (System.currentTimeMillis() - lastData > 15_000) {
                    status = "ESP32 connected, but it sends nothing";
                }
            }
        } finally {
            try { c.releaseInterface(data); } catch (Exception ignored) { }
            c.close();
        }
    }
}
