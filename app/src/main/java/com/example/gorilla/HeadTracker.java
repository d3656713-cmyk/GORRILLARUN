package com.example.gorilla;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.view.Surface;

/**
 * Head tracking from the phone gyroscope (rotation-vector sensor).
 * Output: look direction and up vector in game space (x = right, y = up, z = back).
 */
public class HeadTracker implements SensorEventListener {
    private final SensorManager sm;
    private final Sensor sensor;
    private final float[] r9 = new float[9];
    private final float[] rr = new float[9];
    private final float[] vec = new float[4];
    private final Object lock = new Object();

    private volatile int displayRotation = Surface.ROTATION_90;
    private volatile boolean recenter = true;
    private float yaw0 = 0f;
    private float fx = 0, fy = 0, fz = -1, ux = 0, uy = 1, uz = 0;

    public HeadTracker(Context c) {
        sm = (SensorManager) c.getSystemService(Context.SENSOR_SERVICE);
        Sensor s = sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR);
        if (s == null) s = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
        sensor = s;
    }

    public boolean available() { return sensor != null; }

    private volatile long lastEventMs = 0;

    /** 0 = no gyroscope on this phone, 1 = present but no data yet, 2 = working. */
    public int status() {
        if (sensor == null) return 0;
        return (android.os.SystemClock.uptimeMillis() - lastEventMs < 500) ? 2 : 1;
    }

    public void setDisplayRotation(int rot) { displayRotation = rot; }

    public void start() {
        if (sensor != null) sm.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME);
    }

    public void stop() { sm.unregisterListener(this); }

    /** Treat the current look direction as "straight ahead". */
    public void recenter() { recenter = true; }

    @Override
    public void onSensorChanged(SensorEvent e) {
        lastEventMs = android.os.SystemClock.uptimeMillis();
        int n = Math.min(4, e.values.length);
        System.arraycopy(e.values, 0, vec, 0, n);
        float[] v = (n >= 4) ? vec : new float[]{vec[0], vec[1], vec[2]};
        SensorManager.getRotationMatrixFromVector(r9, v);

        int ax, ay;
        if (displayRotation == Surface.ROTATION_270) {
            ax = SensorManager.AXIS_MINUS_Y;
            ay = SensorManager.AXIS_X;
        } else {
            ax = SensorManager.AXIS_Y;
            ay = SensorManager.AXIS_MINUS_X;
        }
        SensorManager.remapCoordinateSystem(r9, ax, ay, rr);

        // Forward = -column 2, up = column 1 (world ENU: x east, y north, z up)
        float fe = -rr[2], fn = -rr[5], fu = -rr[8];
        float ue = rr[1], un = rr[4], uu = rr[7];
        // ENU -> game space (x = east, y = up, z = -north)
        float gfx = fe, gfy = fu, gfz = -fn;
        float gux = ue, guy = uu, guz = -un;

        if (recenter) {
            yaw0 = (float) Math.atan2(gfx, -gfz);
            recenter = false;
        }
        float c = (float) Math.cos(yaw0), s = (float) Math.sin(yaw0);
        float nfx = gfx * c + gfz * s, nfz = -gfx * s + gfz * c;
        float nux = gux * c + guz * s, nuz = -gux * s + guz * c;

        synchronized (lock) {
            fx = nfx; fy = gfy; fz = nfz;
            ux = nux; uy = guy; uz = nuz;
        }
    }

    public void get(float[] fwd, float[] up) {
        synchronized (lock) {
            fwd[0] = fx; fwd[1] = fy; fwd[2] = fz;
            up[0] = ux; up[1] = uy; up[2] = uz;
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) { }
}
