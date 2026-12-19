package com.example.gorilla;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.os.SystemClock;
import android.util.Log;

import androidx.camera.core.ImageProxy;

import com.google.mediapipe.framework.image.BitmapImageBuilder;
import com.google.mediapipe.framework.image.MPImage;
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark;
import com.google.mediapipe.tasks.core.BaseOptions;
import com.google.mediapipe.tasks.vision.core.RunningMode;
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker;
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult;

import java.util.List;

/**
 * Hand tracking through MediaPipe HandLandmarker on the camera frames.
 * Two slots: 0 = hand on the left side of the image, 1 = hand on the right side.
 */
public class HandTracker {
    private static final String TAG = "HandTracker";

    public static class Hand {
        public volatile boolean present;
        public volatile float x;        // 0..1, left -> right
        public volatile float y;        // 0..1, top -> bottom
        public volatile boolean pinch;  // thumb tip and index tip are touching
        public volatile long timeMs;    // time of the last update
    }

    public final Hand[] hands = {new Hand(), new Hand()};
    public volatile String error = null;

    private HandLandmarker landmarker;
    private long lastTs = 0;

    public HandTracker(Context ctx) {
        try {
            BaseOptions base = BaseOptions.builder()
                    .setModelAssetPath("hand_landmarker.task")
                    .build();
            HandLandmarker.HandLandmarkerOptions opts = HandLandmarker.HandLandmarkerOptions.builder()
                    .setBaseOptions(base)
                    .setRunningMode(RunningMode.LIVE_STREAM)
                    .setNumHands(2)
                    .setMinHandDetectionConfidence(0.5f)
                    .setMinHandPresenceConfidence(0.5f)
                    .setMinTrackingConfidence(0.5f)
                    .setResultListener(this::onResult)
                    .setErrorListener(e -> Log.e(TAG, "MediaPipe error", e))
                    .build();
            landmarker = HandLandmarker.createFromOptions(ctx, opts);
        } catch (Throwable t) {
            Log.e(TAG, "Cannot create HandLandmarker", t);
            error = "Нет модели hand_landmarker.task в assets";
        }
    }

    /** Called by CameraX on the analysis thread. */
    public void analyze(ImageProxy proxy) {
        try {
            if (landmarker == null) return;
            Bitmap bmp = proxy.toBitmap();
            int rot = proxy.getImageInfo().getRotationDegrees();
            if (rot != 0) {
                Matrix m = new Matrix();
                m.postRotate(rot);
                bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true);
            }
            long ts = SystemClock.uptimeMillis();
            if (ts <= lastTs) ts = lastTs + 1;
            lastTs = ts;
            landmarker.detectAsync(new BitmapImageBuilder(bmp).build(), ts);
        } catch (Throwable t) {
            Log.e(TAG, "analyze failed", t);
        } finally {
            proxy.close();
        }
    }

    private void onResult(HandLandmarkerResult res, MPImage input) {
        List<List<NormalizedLandmark>> all = res.landmarks();
        if (all == null || all.isEmpty()) {
            hands[0].present = false;
            hands[1].present = false;
            return;
        }
        int n = Math.min(2, all.size());
        float[] cx = new float[n], cy = new float[n], ratio = new float[n];
        for (int i = 0; i < n; i++) {
            List<NormalizedLandmark> lm = all.get(i);
            int[] palm = {0, 5, 9, 13, 17};
            float sx = 0, sy = 0;
            for (int k : palm) { sx += lm.get(k).x(); sy += lm.get(k).y(); }
            cx[i] = sx / palm.length;
            cy[i] = sy / palm.length;
            float size = dist(lm.get(0), lm.get(9));
            ratio[i] = dist(lm.get(4), lm.get(8)) / Math.max(size, 1e-4f);
        }
        int[] slot = new int[n];
        if (n == 2) {
            slot[0] = cx[0] <= cx[1] ? 0 : 1;
            slot[1] = 1 - slot[0];
        } else {
            slot[0] = cx[0] < 0.5f ? 0 : 1;
        }
        boolean[] used = new boolean[2];
        long now = SystemClock.uptimeMillis();
        for (int i = 0; i < n; i++) {
            Hand h = hands[slot[i]];
            boolean was = h.present && h.pinch;
            // hysteresis so the click does not flicker
            h.pinch = was ? ratio[i] < 0.55f : ratio[i] < 0.35f;
            h.x = cx[i];
            h.y = cy[i];
            h.timeMs = now;
            h.present = true;
            used[slot[i]] = true;
        }
        for (int s = 0; s < 2; s++) if (!used[s]) hands[s].present = false;
    }

    private static float dist(NormalizedLandmark a, NormalizedLandmark b) {
        float dx = a.x() - b.x(), dy = a.y() - b.y();
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    public void close() {
        if (landmarker != null) landmarker.close();
    }
}
