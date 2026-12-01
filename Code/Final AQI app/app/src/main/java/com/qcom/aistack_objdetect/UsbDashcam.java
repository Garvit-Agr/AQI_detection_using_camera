package com.qcom.aistack_objdetect;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.SurfaceTexture;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.util.Log;

import com.serenegiant.usb.Size;
import com.serenegiant.usb.USBMonitor;
import com.serenegiant.usb.UVCCamera;

import org.opencv.core.CvType;
import org.opencv.core.Mat;
import org.opencv.imgproc.Imgproc;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.Locale;

/**
 * A dashcam on the QIDK's USB port, as a live camera. Most dashcams offer a "PC camera" (UVC webcam) mode on USB, and
 * a dashcam with AV / HDMI out works through a USB capture dongle (also UVC). The QIDK's Android has no built-in support
 * for USB cameras (only its own camera connector shows up as a camera), so the frames are read with libuvc
 * (AndroidUSBCamera). USB permission is asked here, as for the ESP32 (SensorLink): the library's own monitor does not
 * work on Android 14.
 *
 * Each frame (NV21) becomes an upright RGBA Mat, the same as a frame of the QIDK camera, and goes to the sink.
 * If the dashcam is unplugged, it waits and opens it again when it comes back.
 */
public class UsbDashcam {

    private static final String TAG = "UsbDashcam";
    private static final String ACTION_PERMISSION = "com.qcom.aistack_objdetect.USB_CAMERA_PERMISSION";

    public interface Sink { void frame(Mat rgba); }

    private volatile String status = "Looking for a USB camera";
    private volatile String deviceName = "";
    private volatile boolean streaming;
    private volatile int width, height;
    private Thread thread;

    public String status() { return status; }
    public String deviceName() { return deviceName; }
    public boolean streaming() { return streaming; }

    public void start(Context ctx, Sink sink) {
        if (thread != null) return;
        Context app = ctx.getApplicationContext();
        thread = new Thread(() -> run(app, sink), "usb-dashcam");
        thread.start();
    }

    public void stop() {
        if (thread != null) thread.interrupt();
        thread = null;
    }

    /** A USB video (UVC) device: one of its interfaces is of the video class. */
    static boolean isCamera(UsbDevice d) {
        if (d.getDeviceClass() == UsbConstants.USB_CLASS_VIDEO) return true;
        for (int i = 0; i < d.getInterfaceCount(); i++)
            if (d.getInterface(i).getInterfaceClass() == UsbConstants.USB_CLASS_VIDEO) return true;
        return false;
    }

    private void run(Context ctx, Sink sink) {
        UsbManager usb = (UsbManager) ctx.getSystemService(Context.USB_SERVICE);
        String asked = "";
        while (!Thread.currentThread().isInterrupted()) {
            try {
                UsbDevice dev = null;
                if (usb != null) for (UsbDevice d : usb.getDeviceList().values()) if (isCamera(d)) { dev = d; break; }
                if (dev == null) {
                    status = "No USB camera found. Set the dashcam to PC camera (UVC) mode and connect it to the QIDK's USB port.";
                    deviceName = "";
                    Thread.sleep(2000);
                    continue;
                }
                deviceName = dev.getProductName() != null ? dev.getProductName() : String.format(Locale.US, "USB camera %04x:%04x", dev.getVendorId(), dev.getProductId());
                if (!usb.hasPermission(dev)) {
                    status = "Tap Allow on the QIDK screen to use " + deviceName;
                    if (!asked.equals(dev.getDeviceName())) {          // ask once per plug-in
                        asked = dev.getDeviceName();
                        usb.requestPermission(dev, PendingIntent.getBroadcast(ctx, 0,
                                new Intent(ACTION_PERMISSION).setPackage(ctx.getPackageName()), PendingIntent.FLAG_MUTABLE));
                    }
                    Thread.sleep(1000);
                    continue;
                }
                stream(ctx, usb, dev, sink);
                asked = "";
            } catch (InterruptedException e) {
                return;
            } catch (Throwable e) {
                Log.w(TAG, "usb camera", e);
                status = "The USB camera did not start (" + e.getClass().getSimpleName() + "), retrying";
                streaming = false;
                try { Thread.sleep(2000); } catch (InterruptedException ie) { return; }
            }
        }
    }

    /** Opens the camera, streams until it is unplugged or the page closes. */
    private void stream(Context ctx, UsbManager usb, UsbDevice dev, Sink sink) throws Exception {
        USBMonitor monitor = new USBMonitor(ctx, new USBMonitor.OnDeviceConnectListener() {   // used only to open the device
            @Override public void onAttach(UsbDevice d) { }
            @Override public void onDetach(UsbDevice d) { }
            @Override public void onConnect(UsbDevice d, USBMonitor.UsbControlBlock b, boolean n) { }
            @Override public void onDisconnect(UsbDevice d, USBMonitor.UsbControlBlock b) { }
            @Override public void onCancel(UsbDevice d) { }
        });
        USBMonitor.UsbControlBlock block = null;
        UVCCamera cam = null;
        SurfaceTexture surface = null;
        try {
            block = monitor.openDevice(dev);
            cam = new UVCCamera();
            cam.open(block);
            int[] size = pickSize(cam);
            boolean ok = false;
            for (int format : new int[]{UVCCamera.FRAME_FORMAT_MJPEG, UVCCamera.FRAME_FORMAT_YUYV}) {
                try { cam.setPreviewSize(size[0], size[1], format); ok = true; break; } catch (Exception e) { Log.i(TAG, "format " + format + " not offered at " + size[0] + "x" + size[1]); }
            }
            if (!ok) { size = new int[]{640, 480}; cam.setPreviewSize(640, 480, UVCCamera.FRAME_FORMAT_YUYV); }
            width = size[0];
            height = size[1];
            surface = new SurfaceTexture(false);                 // the camera needs a preview target; frames come from the callback
            surface.setDefaultBufferSize(width, height);
            cam.setPreviewTexture(surface);
            final byte[] nv21 = new byte[width * height * 3 / 2];
            final int w = width, h = height;
            cam.setFrameCallback((ByteBuffer frame) -> {
                try {
                    frame.clear();
                    int n = Math.min(nv21.length, frame.remaining());
                    frame.get(nv21, 0, n);
                    Mat yuv = new Mat(h * 3 / 2, w, CvType.CV_8UC1);
                    yuv.put(0, 0, nv21);
                    Mat rgba = new Mat();
                    Imgproc.cvtColor(yuv, rgba, Imgproc.COLOR_YUV2RGBA_NV21);
                    yuv.release();
                    sink.frame(rgba);
                } catch (Exception e) {
                    Log.w(TAG, "frame", e);
                }
            }, UVCCamera.PIXEL_FORMAT_NV21);
            cam.startPreview();
            streaming = true;
            status = String.format(Locale.US, "USB dashcam: %s, %d × %d", deviceName, width, height);
            Log.i(TAG, status);
            while (!Thread.currentThread().isInterrupted() && usb.getDeviceList().containsValue(dev)) Thread.sleep(1000);
            if (!Thread.currentThread().isInterrupted()) status = deviceName + " was unplugged; waiting for it";
        } finally {
            streaming = false;
            try { if (cam != null) { cam.stopPreview(); cam.destroy(); } } catch (Throwable ignored) { }
            try { if (block != null) block.close(); } catch (Throwable ignored) { }
            try { monitor.destroy(); } catch (Throwable ignored) { }
            if (surface != null) surface.release();
        }
    }

    /** 1280 × 720 like the TRAQID dashcams when offered, else 640 × 480, else the largest size up to 1920 wide. */
    private static int[] pickSize(UVCCamera cam) {
        int[] best = {640, 480};
        try {
            List<Size> sizes = cam.getSupportedSizeList();
            int bestScore = -1;
            if (sizes != null) for (Size s : sizes) {
                int score = s.width == 1280 && s.height == 720 ? 1_000_000 : s.width == 640 && s.height == 480 ? 500_000
                        : s.width <= 1920 ? s.width * s.height / 10 : 0;
                if (score > bestScore) { bestScore = score; best = new int[]{s.width, s.height}; }
            }
        } catch (Exception e) {
            Log.w(TAG, "sizes", e);
        }
        return best;
    }
}
