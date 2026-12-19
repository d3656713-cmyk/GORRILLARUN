package com.example.gorilla;

import java.util.Random;

/** Game rules: gorillas without legs play tag for 3 minutes per round. */
public class Game {
    public enum State { MENU, COUNTDOWN, PLAYING, ENDED }

    public static final float ROUND_SECONDS = 180f;   // 3 minutes
    public static final float ARENA_R = 22f;
    public static final float EYE_H = 1.1f;
    public static final int BOTS = 5;
    public static final float GROUND_Y = 0.78f;       // hand lower than this (image y) = touching the ground

    private static final float PLAYER_MAX_SPEED = 7f;
    private static final float PUSH_GAIN = 22f;
    private static final float BOT_RUN = 3.7f;
    private static final float BOT_IT = 4.1f;
    private static final float TAG_DIST = 1.3f;
    private static final float R = 0.5f;

    /** x, z, half-width x, half-width z, height */
    public static final float[][] OBST = {
            {6, 0, 1.2f, 1.2f, 2.5f}, {-7, 4, 1.5f, 1.0f, 2.0f}, {0, -8, 1.0f, 2.5f, 2.2f},
            {10, -9, 2.0f, 1.0f, 1.8f}, {-10, -8, 1.2f, 1.2f, 3.0f}, {3, 7, 1.0f, 1.0f, 1.5f},
            {-3, -2, 1.5f, 1.5f, 1.2f}, {14, 5, 1.0f, 1.0f, 2.4f}, {-14, 2, 1.0f, 1.6f, 2.0f}
    };

    public static class Gorilla {
        public float x, z, yaw, speed, phase, tagCd, wanderAng, wanderT;
        public boolean isIt;
    }

    public final Gorilla[] gs = new Gorilla[BOTS + 1];   // 0 = player
    public State state = State.MENU;
    public float timeLeft = ROUND_SECONDS;
    public float countdown = 0f;
    public int round = 0, wins = 0;
    public boolean lastWin;
    public float safeTime;
    public String flash = "";
    public float flashT;

    // player's hands in the world
    public final float[][] handPos = new float[2][3];
    public final boolean[] handShown = new boolean[2];
    public final boolean[] handGrounded = new boolean[2];
    public final boolean[] handPinch = new boolean[2];

    public float hx = 0, hz = -1;   // horizontal heading of the head

    private final Random rnd = new Random();
    private volatile boolean touchClick;
    private boolean recenterRequest = true;
    private float clickCd = 0f;
    private final boolean[] prevPinch = new boolean[2];
    private final boolean[] prevGround = new boolean[2];
    private final float[] prevX = new float[2], prevY = new float[2];
    private final long[] lastT = new long[2];

    public Game() {
        for (int i = 0; i < gs.length; i++) gs[i] = new Gorilla();
        placeAll();
    }

    public void touchClick() { touchClick = true; }

    public boolean consumeRecenter() {
        boolean r = recenterRequest;
        recenterRequest = false;
        return r;
    }

    public boolean playerIsIt() { return gs[0].isIt; }

    private void placeAll() {
        float off = rnd.nextFloat() * 6.28f;
        gs[0].x = 0; gs[0].z = 14; gs[0].yaw = 0; gs[0].speed = 0;
        for (int i = 1; i < gs.length; i++) {
            float a = off + (i - 1) * 6.2832f / BOTS;
            gs[i].x = (float) Math.sin(a) * 12f;
            gs[i].z = -(float) Math.cos(a) * 12f - 2f;
            gs[i].speed = 0;
            gs[i].wanderT = 0;
        }
        for (Gorilla g : gs) { g.isIt = false; g.tagCd = 0; }
    }

    private void startRound() {
        round++;
        placeAll();
        if (round % 2 == 0) gs[0].isIt = true;                 // even rounds: you chase
        else gs[1 + rnd.nextInt(BOTS)].isIt = true;            // odd rounds: you run
        for (Gorilla g : gs) if (g.isIt) g.tagCd = 1.5f;
        timeLeft = ROUND_SECONDS;
        safeTime = 0;
        countdown = 3.99f;
        state = State.COUNTDOWN;
        recenterRequest = true;
    }

    private void endRound() {
        state = State.ENDED;
        lastWin = !gs[0].isIt;
        if (lastWin) wins++;
    }

    private void setFlash(String s) { flash = s; flashT = 2f; }

    public void update(float dt, HandTracker ht, float fx, float fz) {
        Gorilla pl = gs[0];
        float l = (float) Math.hypot(fx, fz);
        if (l > 0.2f) { hx = fx / l; hz = fz / l; }
        pl.yaw = (float) Math.atan2(hx, -hz);

        // ---- click: pinch of two fingers (or screen tap for debugging)
        boolean click = touchClick;
        touchClick = false;
        for (int i = 0; i < 2; i++) {
            HandTracker.Hand h = ht.hands[i];
            boolean p = h.present && h.pinch;
            handPinch[i] = p;
            if (p && !prevPinch[i]) click = true;
            prevPinch[i] = p;
        }
        clickCd -= dt;
        if (click && clickCd <= 0) {
            clickCd = 0.8f;
            if (state == State.MENU || state == State.ENDED) startRound();
        }

        handsAndLocomotion(dt, ht);

        if (state != State.COUNTDOWN) {
            pl.x += hx * pl.speed * dt;
            pl.z += hz * pl.speed * dt;
        } else {
            pl.speed = 0;
        }
        collide(pl);
        pl.phase += pl.speed * dt * 2f;
        if (flashT > 0) flashT -= dt;

        switch (state) {
            case COUNTDOWN:
                countdown -= dt;
                if (countdown <= 0) state = State.PLAYING;
                break;
            case PLAYING:
                timeLeft -= dt;
                if (!pl.isIt) safeTime += dt;
                if (pl.tagCd > 0) pl.tagCd -= dt;
                for (int i = 1; i < gs.length; i++) bot(gs[i], dt);
                checkTags();
                if (timeLeft <= 0) { timeLeft = 0; endRound(); }
                break;
            default:
                break;
        }
    }

    /** Hands touching the ground and pulling = movement of the gorilla. */
    private void handsAndLocomotion(float dt, HandTracker ht) {
        Gorilla pl = gs[0];
        float rx = -hz, rz = hx;
        for (int i = 0; i < 2; i++) {
            HandTracker.Hand h = ht.hands[i];
            handShown[i] = h.present;
            if (!h.present) {
                handGrounded[i] = false;
                prevGround[i] = false;
                continue;
            }
            float nx = h.x, ny = h.y;
            long t = h.timeMs;
            boolean gr = ny > GROUND_Y;
            handGrounded[i] = gr;
            float hy = Math.max(0.04f, EYE_H + (0.4f - ny) * 2.4f);
            float side = (nx - 0.5f) * 1.4f;
            handPos[i][0] = pl.x + rx * side + hx * 0.65f;
            handPos[i][1] = hy;
            handPos[i][2] = pl.z + rz * side + hz * 0.65f;

            if (t != lastT[i]) {                    // new camera sample
                if (gr && prevGround[i] && state != State.COUNTDOWN) {
                    float d = Math.abs(nx - prevX[i]) + Math.abs(ny - prevY[i]);
                    if (d > 0.006f) pl.speed += Math.min(d, 0.2f) * PUSH_GAIN;
                }
                prevGround[i] = gr;
                prevX[i] = nx;
                prevY[i] = ny;
                lastT[i] = t;
            }
        }
        pl.speed = Math.min(PLAYER_MAX_SPEED, pl.speed) * Math.max(0f, 1f - 2.2f * dt);
    }

    private void bot(Gorilla b, float dt) {
        if (b.tagCd > 0) b.tagCd -= dt;
        float dx = 0, dz = 0, sp = 0;
        float r = (float) Math.hypot(b.x, b.z);
        if (b.isIt) {
            if (b.tagCd <= 0) {
                Gorilla t = nearestRunner(b);
                dx = t.x - b.x;
                dz = t.z - b.z;
                sp = BOT_IT;
            }
        } else {
            Gorilla it = theIt();
            float ex = b.x - it.x, ez = b.z - it.z;
            float d = (float) Math.hypot(ex, ez);
            if (d < 10f) {
                dx = ex / Math.max(d, 0.01f);
                dz = ez / Math.max(d, 0.01f);
                float w = Math.min(1f, Math.max(0f, (r - (ARENA_R - 6f)) / 6f)) * 1.6f;
                if (r > 0.1f) { dx -= b.x / r * w; dz -= b.z / r * w; }
                // sidestep a little so bots do not run in straight lines
                dx += -ez / Math.max(d, 0.01f) * 0.35f;
                dz += ex / Math.max(d, 0.01f) * 0.35f;
                sp = d < 4f ? BOT_RUN + 0.3f : BOT_RUN;
            } else {
                b.wanderT -= dt;
                if (b.wanderT <= 0) { b.wanderAng = rnd.nextFloat() * 6.28f; b.wanderT = 1f + rnd.nextFloat() * 2f; }
                dx = (float) Math.sin(b.wanderAng);
                dz = (float) Math.cos(b.wanderAng);
                if (r > ARENA_R - 4f) { dx -= b.x / r * 1.5f; dz -= b.z / r * 1.5f; }
                sp = 1.5f;
            }
        }
        float len = (float) Math.hypot(dx, dz);
        if (len > 1e-4f && sp > 0) {
            dx /= len; dz /= len;
            b.x += dx * sp * dt;
            b.z += dz * sp * dt;
            b.yaw = (float) Math.atan2(dx, -dz);
            b.phase += sp * dt * 2f;
        }
        b.speed = len > 1e-4f ? sp : 0;
        collide(b);
    }

    private Gorilla theIt() {
        for (Gorilla g : gs) if (g.isIt) return g;
        return gs[0];
    }

    private Gorilla nearestRunner(Gorilla from) {
        Gorilla best = null;
        float bd = 1e9f;
        for (Gorilla g : gs) {
            if (g == from || g.isIt) continue;
            float d = (g.x - from.x) * (g.x - from.x) + (g.z - from.z) * (g.z - from.z);
            if (d < bd) { bd = d; best = g; }
        }
        return best != null ? best : gs[0];
    }

    private void checkTags() {
        for (Gorilla a : gs) {
            if (!a.isIt || a.tagCd > 0) continue;
            for (Gorilla b : gs) {
                if (b.isIt) continue;
                float d = (float) Math.hypot(a.x - b.x, a.z - b.z);
                if (d < TAG_DIST) {
                    a.isIt = false;
                    b.isIt = true;
                    b.tagCd = 2.5f;
                    if (b == gs[0]) setFlash("Тебя запятнали!");
                    else if (a == gs[0]) setFlash("Ты запятнал! Беги!");
                    return;
                }
            }
        }
    }

    private void collide(Gorilla g) {
        for (float[] o : OBST) {
            float cx = Math.max(o[0] - o[2], Math.min(g.x, o[0] + o[2]));
            float cz = Math.max(o[1] - o[3], Math.min(g.z, o[1] + o[3]));
            float dx = g.x - cx, dz = g.z - cz;
            float d2 = dx * dx + dz * dz;
            if (d2 < R * R) {
                if (d2 < 1e-6f) { g.x += R; }
                else {
                    float d = (float) Math.sqrt(d2);
                    g.x = cx + dx / d * R;
                    g.z = cz + dz / d * R;
                }
            }
        }
        float d = (float) Math.hypot(g.x, g.z);
        float lim = ARENA_R - 0.6f;
        if (d > lim) { g.x *= lim / d; g.z *= lim / d; }
    }
}
