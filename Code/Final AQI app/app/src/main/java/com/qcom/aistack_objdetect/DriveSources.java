package com.qcom.aistack_objdetect;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageFormat;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.media.Image;
import android.media.ImageReader;
import android.media.MediaMetadataRetriever;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;

import org.opencv.android.Utils;
import org.opencv.core.Core;
import org.opencv.core.CvType;
import org.opencv.core.Mat;
import org.opencv.imgproc.Imgproc;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Where drive mode gets its frames from. Both look the same to the engine:
 *   VIDEO   a pre-recorded drive: front.mp4 + rear.mp4 + drive.csv (made by demo/make_drive_video.py from one
 *           continuous TRAQID stretch). The CSV gives each photo's weather, true AQI and the vehicle speed.
 *   CAMERA  the live pipeline: camera feed -> last 5 frames -> NPU; weather from the ESP32 sensor node on USB
 *           (else looked up on the internet), speed from GPS / motion sensor; can save a dataset while it runs.
 * A frame is addressed by a "key": the frame number in the video or the newest camera frame. For the video, the
 * NPU is given the raw TRAQID photo that frame shows (the zooming is only on screen).
 */
public class DriveSources {

    /** One frame, ready for the model. */
    public static class Frame {
        public Mat front, rear;
        public float[] weather;
        public int truth6 = -1;          // true AQI class, -1 = unknown
        public boolean scored;           // count it in the accuracy (only test-split photos)
        public String time = "";
        public Double speedKmh;          // vehicle speed recorded with this frame, null = not known
        public long key;
        public int photo = -1;           // pre-recorded drive: which photo the frame shows

        void release() {
            if (front != null) front.release();
            if (rear != null && rear != front) rear.release();
        }
    }

    public interface Source {
        /** Opens the source; returns null when ready, or a message saying what is missing. */
        String open(Context ctx) throws Exception;
        String label();
        /** Frames per second the source delivers (measured, not assumed). */
        double fps();
        /** 0 for a live source; otherwise the length of one pass in ms (it loops). */
        long durationMs();
        /** Key of the frame on screen at this moment (ms since the drive started). */
        long keyAt(long elapsedMs);
        /** True if frames can be prepared ahead of time (not for a live camera). */
        boolean canPrefetch();
        /** Prepares a frame. Called from loader threads, several at once. */
        Frame load(long key);
        /** Speed recorded with the frame on screen, or null. */
        Double speedAt(long key);
        /** Just the rear frame (RGBA), for reading the dashcam's speed overlay; null if not available. */
        Mat rearForOverlay(long key);
        void close();
    }

    static float[] weather(double tempC, double humidity, String season, boolean night) {
        float s = season.equalsIgnoreCase("Summer") ? 0f : season.equalsIgnoreCase("Winter") ? 1f : 2f;
        return new float[]{(float) ((tempC - 30.99) / 5.61), (float) ((humidity - 38.61) / 13.62), s, night ? 1f : 0f};
    }

    static int classOf(String cat) {
        for (int k = 0; k < 6; k++) if (BenchmarkPipeline.CATEGORIES[k].equalsIgnoreCase(cat.trim())) return k;
        return -1;
    }

    // =============================================================================================
    // VIDEO: pre-recorded drive
    // =============================================================================================
    public static class Video implements Source {
        public final File dir;
        private final List<String[]> rows = new ArrayList<>();
        private int iVideoMs, iHold, iTime, iTemp, iHum, iSeason, iDay, iCat, iTest, iSpeed, iImage;
        private String photoFront, photoRear;      // the raw TRAQID photos in the app's files (as for the benchmark)
        private long[] starts, holds;                // where each photo starts in the video and how long it lasts
        private long duration;
        private final ThreadLocal<MediaMetadataRetriever[]> retrievers = new ThreadLocal<>();
        private final List<MediaMetadataRetriever> all = Collections.synchronizedList(new ArrayList<>());

        public Video(File dir) { this.dir = dir; }

        public File front() { return new File(dir, "front.mp4"); }
        public File rear() { return new File(dir, "rear.mp4"); }

        @Override public String open(Context ctx) throws Exception {
            File csv = new File(dir, "drive.csv");
            if (!front().exists() || !rear().exists() || !csv.exists())
                return "No pre-recorded drive found. Push front.mp4, rear.mp4 and drive.csv to " + dir.getAbsolutePath();
            try (BufferedReader br = new BufferedReader(new FileReader(csv))) {
                String[] head = br.readLine().split(",");
                List<String> h = new ArrayList<>();
                for (String s : head) h.add(s.trim());
                iVideoMs = h.indexOf("video_ms"); iHold = h.indexOf("hold_ms"); iTime = h.indexOf("created_at");
                iTemp = h.indexOf("temperature"); iHum = h.indexOf("humidity"); iSeason = h.indexOf("season");
                iDay = h.indexOf("day_or_night"); iCat = h.indexOf("aqi_cat"); iTest = h.indexOf("in_test"); iSpeed = h.indexOf("speed_kmh");
                iImage = h.indexOf("image");
                String line;
                while ((line = br.readLine()) != null) if (!line.trim().isEmpty()) rows.add(line.split(",", -1));
            }
            if (rows.isEmpty()) return "drive.csv is empty.";
            photoFront = ctx.getFilesDir().getAbsolutePath() + "/New_front/";
            photoRear = ctx.getFilesDir().getAbsolutePath() + "/New_rear/";
            // photos can last different times (real-time drives keep the real gaps of the dashcam clock)
            starts = new long[rows.size()];
            holds = new long[rows.size()];
            long t = 0;
            for (int k = 0; k < rows.size(); k++) {
                long hold = iHold >= 0 ? Long.parseLong(rows.get(k)[iHold].trim()) : 1000;
                starts[k] = iVideoMs >= 0 ? Long.parseLong(rows.get(k)[iVideoMs].trim()) : t;
                holds[k] = hold;
                t = starts[k] + hold;
            }
            duration = t;
            // frame rate written in the video file: frame count / length
            MediaMetadataRetriever m = new MediaMetadataRetriever();
            try {
                m.setDataSource(front().getAbsolutePath());
                String n = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT);
                String ms = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                if (n != null && ms != null && Long.parseLong(ms) > 0) fileFps = Long.parseLong(n) * 1000.0 / Long.parseLong(ms);
            } catch (Exception ignored) {
            } finally {
                m.release();
            }
            return null;
        }

        @Override public String label() { return "Pre-recorded drive · " + rows.size() + " photos, front + rear video"; }
        /** Where photo number `photo` starts in the video (ms). */
        public long startMs(long photo) { return starts[(int) (photo % rows.size())]; }
        private double fileFps = 30;
        @Override public double fps() { return fileFps; }
        @Override public long durationMs() { return duration; }
        /** The frame on screen: its number in the video. */
        @Override public long keyAt(long elapsedMs) { return (long) ((elapsedMs % duration) * fileFps / 1000.0); }

        /** The photo that frame `key` shows. */
        public int photoOf(long key) {
            long pos = (long) (key * 1000.0 / fileFps);
            int i = java.util.Arrays.binarySearch(starts, pos);
            return i >= 0 ? i : Math.max(0, -i - 2);         // the photo whose start is the last one <= pos
        }

        private long frameUs(long key) {                     // middle of frame `key`
            return (long) ((key + 0.5) * 1e6 / fileFps);
        }
        @Override public boolean canPrefetch() { return true; }

        @Override public Double speedAt(long key) {
            if (iSpeed < 0) return null;
            try { return Double.parseDouble(rows.get(photoOf(key))[iSpeed].trim()); } catch (Exception e) { return null; }
        }

        private MediaMetadataRetriever[] decoders() {
            MediaMetadataRetriever[] mm = retrievers.get();
            if (mm == null) {                       // one pair of decoders per loader thread
                mm = new MediaMetadataRetriever[]{new MediaMetadataRetriever(), new MediaMetadataRetriever()};
                mm[0].setDataSource(front().getAbsolutePath());
                mm[1].setDataSource(rear().getAbsolutePath());
                all.add(mm[0]);
                all.add(mm[1]);
                retrievers.set(mm);
            }
            return mm;
        }

        @Override public Mat rearForOverlay(long key) {
            Bitmap b = decoders()[1].getFrameAtTime(frameUs(key), MediaMetadataRetriever.OPTION_CLOSEST);
            return b == null ? null : toMat(b);
        }

        @Override public Frame load(long key) {
            int photo = photoOf(key);
            String[] r = rows.get(photo);
            // The video only shows the drive (zooming in and out). The model gets the raw TRAQID photo behind the
            // frame on screen, not the zoomed, blurred, compressed video frame.
            Bitmap fb = null, rb = null;
            if (iImage >= 0) {
                fb = BitmapFactory.decodeFile(photoFront + r[iImage].trim() + ".png");
                rb = BitmapFactory.decodeFile(photoRear + r[iImage].trim() + ".png");
            }
            if (fb == null || rb == null) {                  // raw photo not on the device: fall back to the video frame
                MediaMetadataRetriever[] mm = decoders();
                long us = frameUs(key);
                fb = mm[0].getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST);
                rb = mm[1].getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST);
            }
            if (fb == null || rb == null) return null;
            Frame f = new Frame();
            f.front = toMat(fb);
            f.rear = toMat(rb);
            f.weather = weather(num(r[iTemp], 28), num(r[iHum], 50), r[iSeason], r[iDay].trim().equalsIgnoreCase("Night"));
            f.truth6 = classOf(r[iCat]);
            f.scored = iTest >= 0 && r[iTest].trim().equals("1");
            f.time = r[iTime].trim();
            f.speedKmh = speedAt(key);
            f.key = key;
            f.photo = photo;
            return f;
        }

        @Override public void close() {
            synchronized (all) { for (MediaMetadataRetriever m : all) try { m.release(); } catch (Exception ignored) { } }
        }
    }

    // =============================================================================================
    // CAMERA: the live pipeline
    //   camera feed -> last 5 frames (FrameRing; older frames are discarded) -> the NPU takes the newest when a look
    //   is due. Weather comes from the ESP32 sensor node on USB (SensorLink), else from the internet (LiveWeather).
    //   With a PM sensor on the ESP32 the frame also carries the true AQI category, so the page can compare.
    //   Dataset collection (DriveRecorder) saves one frame pair + one row of readings every second while it is on.
    // Two cameras: the first is the front view, the second the rear view. One camera: its frame is used for both.
    // testDir != null: no camera needed, the recorded drive videos are fed in as if they were the cameras.
    // A car's dashcam can be the camera instead: live on USB in PC-camera (UVC) mode (UsbDashcam), or as a USB drive,
    // playing its newest recorded clips about one clip late (DashcamClips).
    // =============================================================================================
    public static class Camera implements Source {
        public static final int KEEP = 5;                       // frames kept; everything older is discarded
        public final FrameRing ring = new FrameRing(KEEP);
        public final SensorLink sensorLink = new SensorLink();
        public final DriveRecorder recorder = new DriveRecorder();
        public DriveSensors sensors;                             // GPS position and speed for the dataset rows
        public volatile int turns;                               // extra quarter turns (0..3) for how the QIDK is mounted
        public volatile int predCat = -1;                        // the page's current answer, saved with each row
        public volatile double predConf;

        private final File testDir;
        private final CameraDevice[] devices = new CameraDevice[2];
        private final CameraCaptureSession[] sessions = new CameraCaptureSession[2];
        private final ImageReader[] readers = new ImageReader[2];
        private final int[] rotation = new int[2];
        private HandlerThread thread;
        private volatile int cameras;
        private final Object rearLock = new Object();
        private Mat rearLatest;
        private long lastFrameNs;
        private volatile double measuredFps;
        private volatile LiveWeather.Result weather;
        private Thread weatherThread, recordThread, feedThread;
        private volatile String error;
        private Context app;

        /** Where the frames come from. */
        public enum Kind { CAMERA, USB_DASHCAM, DASHCAM_CLIPS, TEST }
        public final Kind kind;
        private UsbDashcam usb;
        private DashcamClips clips;
        private final android.net.Uri clipsFolder;

        public Camera() { this(null); }
        public Camera(File testDir) { this(testDir == null ? Kind.CAMERA : Kind.TEST, testDir, null); }
        private Camera(Kind kind, File testDir, android.net.Uri clipsFolder) { this.kind = kind; this.testDir = testDir; this.clipsFolder = clipsFolder; }

        /** A dashcam on the USB port in PC-camera (UVC) mode, live. */
        public static Camera usbDashcam() { return new Camera(Kind.USB_DASHCAM, null, null); }
        /** A dashcam as a USB drive: its newest clips, from the folder picked with the file picker. */
        public static Camera dashcamClips(android.net.Uri folder) { return new Camera(Kind.DASHCAM_CLIPS, null, folder); }

        public int cameras() { return cameras; }
        public boolean isTest() { return testDir != null; }

        /** What a dashcam source is doing ("" for the QIDK camera and the test feed). */
        public String sourceStatus() {
            if (usb != null) return usb.status();
            if (clips != null) return clips.status();
            return "";
        }

        /** How many cameras Android reports on this device. */
        public static int available(Context ctx) {
            try { return ((CameraManager) ctx.getSystemService(Context.CAMERA_SERVICE)).getCameraIdList().length; } catch (Exception e) { return 0; }
        }

        @SuppressLint("MissingPermission")
        @Override public String open(Context ctx) throws Exception {
            app = ctx.getApplicationContext();
            if (kind == Kind.USB_DASHCAM) {
                usb = new UsbDashcam();
                cameras = 1;                                         // one view: used for front and rear
                usb.start(app, m -> push(turned(m), null));
            } else if (kind == Kind.DASHCAM_CLIPS) {
                if (clipsFolder == null) return "Pick the dashcam's video folder first.";
                clips = new DashcamClips(clipsFolder);
                cameras = 1;
                clips.start(app, (f, r) -> { Mat ft = turned(f); push(ft, r == f ? null : turned(r)); });
            } else if (testDir != null) {
                if (!new File(testDir, "front.mp4").exists() || !new File(testDir, "rear.mp4").exists())
                    return "Test feed: front.mp4 and rear.mp4 not found in " + testDir.getAbsolutePath();
                cameras = 2;
                feedThread = new Thread(this::feedFromVideo, "drive-test-feed");
                feedThread.start();
            } else {
                if (ctx.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
                    return "Camera permission is needed for the live camera.";
                CameraManager cm = (CameraManager) ctx.getSystemService(Context.CAMERA_SERVICE);
                String[] ids = cm.getCameraIdList();
                if (ids.length == 0) return "No camera found. Connect a camera to the QIDK and open Live camera again.";
                String first = ids[0];
                for (String c : ids) {
                    Integer f = cm.getCameraCharacteristics(c).get(CameraCharacteristics.LENS_FACING);
                    if (f != null && f == CameraCharacteristics.LENS_FACING_BACK) { first = c; break; }
                }
                String second = null;
                for (String c : ids) if (!c.equals(first)) { second = c; break; }
                thread = new HandlerThread("drive-camera");
                thread.start();
                Handler h = new Handler(thread.getLooper());
                if (!openOne(cm, first, 0, h)) return error != null ? error : "The camera did not open.";
                cameras = 1;
                // the rear view: a second camera, if the device can run two at once
                if (second != null && openOne(cm, second, 1, h)) cameras = 2;
                else error = null;
            }
            sensorLink.start(app);
            boolean location = ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
            weatherThread = new Thread(() -> {
                LiveWeather lw = new LiveWeather(app);
                while (!Thread.currentThread().isInterrupted()) {
                    try { weather = lw.fetch(location); } catch (Exception e) { Log.w("DriveCamera", "weather lookup failed", e); }
                    try { Thread.sleep(weather == null ? 30_000 : 10 * 60_000); } catch (InterruptedException e) { return; }
                }
            }, "drive-weather");
            weatherThread.start();
            recordThread = new Thread(this::recordLoop, "drive-recorder");
            recordThread.start();
            return null;
        }

        @SuppressLint("MissingPermission")
        private boolean openOne(CameraManager cm, String id, int which, Handler h) {
            try {
                CameraCharacteristics ch = cm.getCameraCharacteristics(id);
                Integer rot = ch.get(CameraCharacteristics.SENSOR_ORIENTATION);
                rotation[which] = rot != null ? rot : 0;
                android.util.Size size = pickSize(ch);
                readers[which] = ImageReader.newInstance(size.getWidth(), size.getHeight(), ImageFormat.YUV_420_888, 2);
                readers[which].setOnImageAvailableListener(r -> onFrame(r, which), h);
                final Object opened = new Object();
                cm.openCamera(id, new CameraDevice.StateCallback() {
                    @Override public void onOpened(CameraDevice d) { devices[which] = d; startSession(which, h); synchronized (opened) { opened.notifyAll(); } }
                    @Override public void onDisconnected(CameraDevice d) { d.close(); devices[which] = null; }
                    @Override public void onError(CameraDevice d, int e) { d.close(); devices[which] = null; error = "Camera error " + e; synchronized (opened) { opened.notifyAll(); } }
                }, h);
                synchronized (opened) { if (devices[which] == null && error == null) opened.wait(5000); }
                return devices[which] != null;
            } catch (Exception e) {
                Log.w("DriveCamera", "camera " + id + " did not open", e);
                return false;
            }
        }

        /** 1280 x 720 like a dashcam when the camera offers it, else 640 x 480, else its largest size up to 1280 wide. */
        private static android.util.Size pickSize(CameraCharacteristics ch) {
            android.hardware.camera2.params.StreamConfigurationMap map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            android.util.Size[] sizes = map == null ? null : map.getOutputSizes(ImageFormat.YUV_420_888);
            android.util.Size best = new android.util.Size(640, 480);
            if (sizes == null) return best;
            int bestScore = -1;
            for (android.util.Size s : sizes) {
                int score = s.getWidth() == 1280 && s.getHeight() == 720 ? 3 : s.getWidth() == 640 && s.getHeight() == 480 ? 2
                        : s.getWidth() <= 1280 ? 1 : 0;
                if (score > bestScore || (score == 1 && bestScore == 1 && s.getWidth() > best.getWidth())) { best = s; bestScore = score; }
            }
            return best;
        }

        private void startSession(int which, Handler h) {
            try {
                CaptureRequest.Builder req = devices[which].createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                req.addTarget(readers[which].getSurface());
                devices[which].createCaptureSession(java.util.Collections.singletonList(readers[which].getSurface()), new CameraCaptureSession.StateCallback() {
                    @Override public void onConfigured(CameraCaptureSession s) {
                        sessions[which] = s;
                        try { s.setRepeatingRequest(req.build(), null, h); } catch (Exception e) { Log.e("DriveCamera", "repeat", e); }
                    }
                    @Override public void onConfigureFailed(CameraCaptureSession s) { error = "Camera setup failed."; }
                }, h);
            } catch (Exception e) {
                Log.e("DriveCamera", "session", e);
            }
        }

        /** Every camera frame goes into the ring; the ring discards the oldest. The rear camera only updates its newest frame. */
        private void onFrame(ImageReader r, int which) {
            Image img = r.acquireLatestImage();
            if (img == null) return;
            try {
                Mat m = toUprightRgba(img, (rotation[which] + 90 * turns) % 360);
                if (which == 1) {
                    synchronized (rearLock) { if (rearLatest != null) rearLatest.release(); rearLatest = m; }
                    return;
                }
                Mat rear = null;
                if (cameras == 2) synchronized (rearLock) { if (rearLatest != null) rear = rearLatest.clone(); }
                push(m, rear == null ? m : rear);
            } catch (Exception ignored) {
            } finally {
                img.close();
            }
        }

        /** Size of the frames going into the store, e.g. "1280 × 720". */
        public volatile String frameSize = "";

        /** A frame turned by the extra quarter turns set on the page (for a dashcam mounted on its side). */
        private Mat turned(Mat m) {
            int t = turns % 4;
            if (t == 0) return m;
            Mat out = new Mat();
            org.opencv.core.Core.rotate(m, out, t == 1 ? org.opencv.core.Core.ROTATE_90_CLOCKWISE : t == 2 ? org.opencv.core.Core.ROTATE_180 : org.opencv.core.Core.ROTATE_90_COUNTERCLOCKWISE);
            m.release();
            return out;
        }

        private void push(Mat front, Mat rear) {
            if (rear != null && rear != front) cameras = 2;
            if (rear == null) rear = front;
            frameSize = front.cols() + " × " + front.rows();
            ring.push(front, rear);
            long t = System.nanoTime();                       // measured frame rate (a camera may give less than asked)
            if (lastFrameNs > 0) { double f = 1e9 / Math.max(1, t - lastFrameNs); measuredFps = measuredFps == 0 ? f : 0.9 * measuredFps + 0.1 * f; }
            lastFrameNs = t;
        }

        /** Test feed: the recorded drive's two videos, decoded in real time and pushed like camera frames. */
        private void feedFromVideo() {
            MediaMetadataRetriever f = new MediaMetadataRetriever(), r = new MediaMetadataRetriever();
            try {
                f.setDataSource(new File(testDir, "front.mp4").getAbsolutePath());
                r.setDataSource(new File(testDir, "rear.mp4").getAbsolutePath());
                long lengthMs = Long.parseLong(f.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
                long t0 = System.currentTimeMillis();
                while (!Thread.currentThread().isInterrupted()) {
                    long us = ((System.currentTimeMillis() - t0) % lengthMs) * 1000;
                    Bitmap fb = f.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST);
                    Bitmap rb = r.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST);
                    if (fb != null && rb != null) push(toMat(fb), toMat(rb));
                }
            } catch (Exception e) {
                Log.w("DriveCamera", "test feed stopped", e);
            } finally {
                try { f.release(); r.release(); } catch (Exception ignored) { }
            }
        }

        // ---- weather: the ESP32 sensors first, then the internet, then a default ----

        public static class Weather {
            public double tempC, humPct;
            public String season, source;
            public boolean night;
        }

        public Weather weatherNow() {
            Weather w = new Weather();
            java.util.Calendar c = java.util.Calendar.getInstance();
            int hour = c.get(java.util.Calendar.HOUR_OF_DAY);
            w.season = LiveWeather.seasonFor(c.get(java.util.Calendar.MONTH) + 1);
            w.night = hour < 6 || hour >= 18;
            SensorLink.Reading s = sensorLink.fresh();
            LiveWeather.Result net = weather;
            if (net != null) { w.night = net.night; w.season = net.season; }
            if (s != null && !Double.isNaN(s.tempC) && !Double.isNaN(s.humPct)) {      // the node may report PM without T/RH
                w.tempC = s.tempC; w.humPct = s.humPct; w.source = sensorLink.isTestValues() ? "test" : "esp32";
            } else if (net != null) {
                w.tempC = net.temperatureC; w.humPct = net.humidityPct; w.source = "internet";
            } else {
                w.tempC = 28; w.humPct = 50; w.source = "default";
            }
            return w;
        }

        // ---- dataset collection: once a second, the newest frame pair + everything known right now ----

        private void recordLoop() {
            while (!Thread.currentThread().isInterrupted()) {
                long t0 = System.currentTimeMillis();
                if (recorder.isOn()) {
                    FrameRing.Slot s = ring.newest();
                    if (s != null) {
                        try {
                            DriveRecorder.Row row = new DriveRecorder.Row();
                            Weather w = weatherNow();
                            row.tempC = w.tempC; row.humPct = w.humPct; row.weatherSource = w.source;
                            SensorLink.Reading p = sensorLink.fresh();
                            if (p != null && p.hasPm()) { row.pm25 = p.pm25; row.pm10 = p.pm10; row.aqi = p.aqi(); row.aqiCat = p.category(); }
                            if (sensors != null) {
                                double[] fix = sensors.gpsFix();                     // lat, lon, km/h; null without a fresh fix
                                if (fix != null) { row.lat = fix[0]; row.lon = fix[1]; row.speedKmh = fix[2]; }
                            }
                            row.predCat = predCat;
                            row.predConf = predConf;
                            recorder.save(s.front, cameras == 2 ? s.rear : null, row);
                        } finally {
                            s.release();
                        }
                    }
                }
                try { Thread.sleep(Math.max(50, 1000 - (System.currentTimeMillis() - t0))); } catch (InterruptedException e) { return; }
            }
        }

        /** Small copies of the newest front and rear frames for the page ([1] is null with one camera). */
        public Bitmap[] previews(int width) {
            FrameRing.Slot s = ring.newest();
            if (s == null) return null;
            try {
                Bitmap[] out = new Bitmap[2];
                out[0] = small(s.front, width);
                if (cameras == 2 && s.rear != s.front) out[1] = small(s.rear, width);
                return out;
            } finally {
                s.release();
            }
        }

        private static Bitmap small(Mat rgba, int width) {
            Mat m = new Mat();
            Imgproc.resize(rgba, m, new org.opencv.core.Size(width, Math.max(1, Math.round(width * (float) rgba.rows() / rgba.cols()))));
            Bitmap b = Bitmap.createBitmap(m.cols(), m.rows(), Bitmap.Config.ARGB_8888);
            Utils.matToBitmap(m, b);
            m.release();
            return b;
        }

        @Override public String label() { return testDir != null ? "Test feed (recorded video as the cameras)" : cameras == 2 ? "Live camera · front + rear" : "Live camera · one camera"; }
        @Override public double fps() { return measuredFps > 0 ? measuredFps : 30; }
        @Override public long durationMs() { return 0; }
        @Override public long keyAt(long elapsedMs) { return ring.received(); }
        @Override public boolean canPrefetch() { return false; }
        @Override public Double speedAt(long key) { return null; }
        @Override public Mat rearForOverlay(long key) { return null; }        // no dashcam text on a live frame

        /** The newest frame in the ring, with the weather (and the true category, if a PM sensor is connected). */
        @Override public Frame load(long key) {
            FrameRing.Slot s = ring.newest();
            return s == null ? null : frameOf(s);
        }

        /**
         * The best of the frames in the ring: the sharpest one that is not washed out by glare or black. One frame in
         * five is often blurred by a bump or blinded by a headlight; its neighbours a few 1/30 s away show the same air.
         */
        /** The last frame picking, for the screen: frame numbers and quality of each candidate, and the one chosen. */
        public static class Pick {
            public long[] numbers;
            public double[] quality;
            public long chosen;
            public long atMs;
        }
        public volatile Pick lastPick;

        public Frame loadBest() {
            List<FrameRing.Slot> slots = ring.newest(KEEP);
            if (slots.isEmpty()) return null;
            int best = 0;
            double bestScore = -1;
            Pick pick = new Pick();
            pick.numbers = new long[slots.size()];
            pick.quality = new double[slots.size()];
            for (int i = 0; i < slots.size(); i++) {
                double q = quality(slots.get(i).front) + (slots.get(i).rear != slots.get(i).front ? quality(slots.get(i).rear) : 0);
                pick.numbers[i] = slots.get(i).number;
                pick.quality[i] = q;
                if (q > bestScore) { bestScore = q; best = i; }
            }
            pick.chosen = slots.get(best).number;
            pick.atMs = System.currentTimeMillis();
            lastPick = pick;
            for (int i = 0; i < slots.size(); i++) if (i != best) slots.get(i).release();
            return frameOf(slots.get(best));
        }

        /** Sharpness (variance of the Laplacian on a 160-wide grey copy), cut down by glare; 0 for a black frame. */
        static double quality(Mat rgba) {
            Mat small = new Mat(), gray = new Mat(), lap = new Mat(), bright = new Mat();
            org.opencv.core.MatOfDouble mean = new org.opencv.core.MatOfDouble(), std = new org.opencv.core.MatOfDouble();
            try {
                Imgproc.resize(rgba, small, new org.opencv.core.Size(160, Math.max(1, 160 * rgba.rows() / rgba.cols())), 0, 0, Imgproc.INTER_AREA);
                Imgproc.cvtColor(small, gray, Imgproc.COLOR_RGBA2GRAY);
                if (Core.mean(gray).val[0] < 8) return 0;                                  // nothing to see
                Imgproc.Laplacian(gray, lap, CvType.CV_32F);
                Core.meanStdDev(lap, mean, std);
                double sharp = std.get(0, 0)[0] * std.get(0, 0)[0];
                Imgproc.threshold(gray, bright, 250, 1, Imgproc.THRESH_BINARY);
                double glare = Core.sumElems(bright).val[0] / (gray.rows() * gray.cols());   // share of blown-out pixels
                return sharp * Math.max(0, 1 - 4 * glare);
            } finally {
                for (Mat m : new Mat[]{small, gray, lap, bright, mean, std}) m.release();
            }
        }

        private Frame frameOf(FrameRing.Slot s) {
            Frame f = new Frame();
            f.front = s.front;
            f.rear = s.rear;
            f.key = s.number;
            Weather w = weatherNow();
            f.weather = weather(w.tempC, w.humPct, w.season, w.night);
            SensorLink.Reading p = sensorLink.fresh();
            if (p != null && p.hasPm()) { f.truth6 = p.category(); f.scored = true; }
            f.time = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(new java.util.Date());
            return f;
        }

        @Override public void close() {
            for (Thread t : new Thread[]{weatherThread, recordThread, feedThread}) if (t != null) t.interrupt();
            if (usb != null) usb.stop();
            if (clips != null) clips.stop();
            recorder.stop();
            sensorLink.stop();
            for (int i = 0; i < 2; i++) {
                try { if (sessions[i] != null) sessions[i].close(); } catch (Exception ignored) { }
                if (devices[i] != null) devices[i].close();
                if (readers[i] != null) readers[i].close();
            }
            if (thread != null) thread.quitSafely();
            synchronized (rearLock) { if (rearLatest != null) rearLatest.release(); rearLatest = null; }
            ring.clear();
        }
    }

    // ---------------------------------------------------------------------------------------------

    private static double num(String s, double fallback) {
        try { return Double.parseDouble(s.trim()); } catch (Exception e) { return fallback; }
    }

    private static Mat toMat(Bitmap b) {
        Mat m = new Mat();
        Utils.bitmapToMat(b, m);
        b.recycle();
        return m;
    }

    /** YUV camera image -> upright RGBA Mat (the format the model code expects). */
    static Mat toUprightRgba(Image img, int rotation) {
        int w = img.getWidth(), h = img.getHeight();
        Image.Plane[] p = img.getPlanes();
        byte[] nv21 = new byte[w * h * 3 / 2];
        ByteBuffer y = p[0].getBuffer();
        int pos = 0;
        if (p[0].getRowStride() == w) {                      // rows are packed: one copy
            y.position(0);
            y.get(nv21, 0, Math.min(w * h, y.remaining()));
            pos = w * h;
        } else {
            for (int row = 0; row < h; row++) {
                y.position(row * p[0].getRowStride());
                y.get(nv21, pos, w);
                pos += w;
            }
        }
        ByteBuffer u = p[1].getBuffer(), v = p[2].getBuffer();
        int uvRow = p[1].getRowStride(), uvPix = p[1].getPixelStride();
        if (uvPix == 2 && uvRow == w) {                      // V and U already interleaved (V,U,V,U...): one copy
            v.position(0);
            int n = Math.min(w * h / 2, v.remaining());
            v.get(nv21, pos, n);
            if (n < w * h / 2) nv21[pos + w * h / 2 - 1] = u.get(u.limit() - 1);    // the very last U byte
        } else {
            for (int row = 0; row < h / 2; row++) {
                for (int col = 0; col < w / 2; col++) {
                    int i = row * uvRow + col * uvPix;
                    nv21[pos++] = v.get(i);
                    nv21[pos++] = u.get(i);
                }
            }
        }
        Mat yuv = new Mat(h + h / 2, w, CvType.CV_8UC1);
        yuv.put(0, 0, nv21);
        Mat rgba = new Mat();
        Imgproc.cvtColor(yuv, rgba, Imgproc.COLOR_YUV2RGBA_NV21);
        yuv.release();
        if (rotation == 90 || rotation == 180 || rotation == 270) {
            Mat up = new Mat();
            Core.rotate(rgba, up, rotation == 90 ? Core.ROTATE_90_CLOCKWISE : rotation == 180 ? Core.ROTATE_180 : Core.ROTATE_90_COUNTERCLOCKWISE);
            rgba.release();
            return up;
        }
        return rgba;
    }
}
