package com.example.gorilla;

import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.opengl.GLUtils;
import android.opengl.Matrix;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/** Stereo (VR box) renderer: the screen is split in two halves, one per eye. */
public class GameRenderer implements GLSurfaceView.Renderer {
    private static final float IPD_HALF = 0.032f;
    private static final float[] SKY = {0.55f, 0.75f, 0.95f};

    private static final String VS =
            "uniform mat4 uMVP; uniform mat4 uModel;\n" +
            "attribute vec3 aPos; attribute vec3 aNormal;\n" +
            "varying vec3 vN; varying vec3 vW;\n" +
            "void main(){ vec4 w = uModel*vec4(aPos,1.0); vW=w.xyz;\n" +
            " vN=(uModel*vec4(aNormal,0.0)).xyz; gl_Position=uMVP*vec4(aPos,1.0);}";
    private static final String FS =
            "precision mediump float;\n" +
            "uniform vec3 uColor; uniform float uChecker; uniform vec3 uEye; uniform vec3 uFog;\n" +
            "varying vec3 vN; varying vec3 vW;\n" +
            "void main(){\n" +
            " vec3 n=normalize(vN);\n" +
            " float l=0.45+0.55*max(dot(n,normalize(vec3(0.4,1.0,0.3))),0.0);\n" +
            " vec3 c=uColor;\n" +
            " if(uChecker>0.5){ float k=mod(floor(vW.x/2.0)+floor(vW.z/2.0),2.0); c=mix(uColor,uColor*0.75,k);}\n" +
            " c*=l;\n" +
            " float d=distance(vW,uEye); float f=clamp((d-25.0)/35.0,0.0,1.0);\n" +
            " gl_FragColor=vec4(mix(c,uFog,f),1.0);}";
    private static final String HVS =
            "uniform mat4 uMVP; attribute vec3 aPos; attribute vec2 aUV; varying vec2 vUV;\n" +
            "void main(){ vUV=aUV; gl_Position=uMVP*vec4(aPos,1.0);}";
    private static final String HFS =
            "precision mediump float; uniform sampler2D uTex; varying vec2 vUV;\n" +
            "void main(){ gl_FragColor=texture2D(uTex,vUV);}";

    private final Game game;
    private final HeadTracker head;
    private final HandTracker hands;
    private final Hud hud = new Hud();

    private int progMesh, progHud;
    private int aPos, aNormal, uMVP, uModel, uColor, uChecker, uEye, uFog;
    private int hPos, hUV, hMVP, hTex, hudTex;
    private FloatBuffer cubeVB, hudVB;
    private ShortBuffer cubeIB;

    private int width = 1, height = 1;
    private long lastNs = 0;
    private float hudTimer = 0;

    private final float[] proj = new float[16], view = new float[16], vp = new float[16];
    private final float[] model = new float[16], base = new float[16], mvp = new float[16];
    private final float[] fwd = {0, 0, -1}, up = {0, 1, 0};
    private final float[] eye = new float[3];
    private final float[] ptA = new float[3], ptB = new float[3];

    private final VoiceChat voice;

    public GameRenderer(Game game, HeadTracker head, HandTracker hands, VoiceChat voice) {
        this.game = game;
        this.head = head;
        this.hands = hands;
        this.voice = voice;
    }

    // ------------------------------------------------------------------ GL setup
    @Override
    public void onSurfaceCreated(GL10 gl, EGLConfig config) {
        GLES20.glClearColor(SKY[0], SKY[1], SKY[2], 1f);
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);

        progMesh = program(VS, FS);
        aPos = GLES20.glGetAttribLocation(progMesh, "aPos");
        aNormal = GLES20.glGetAttribLocation(progMesh, "aNormal");
        uMVP = GLES20.glGetUniformLocation(progMesh, "uMVP");
        uModel = GLES20.glGetUniformLocation(progMesh, "uModel");
        uColor = GLES20.glGetUniformLocation(progMesh, "uColor");
        uChecker = GLES20.glGetUniformLocation(progMesh, "uChecker");
        uEye = GLES20.glGetUniformLocation(progMesh, "uEye");
        uFog = GLES20.glGetUniformLocation(progMesh, "uFog");

        progHud = program(HVS, HFS);
        hPos = GLES20.glGetAttribLocation(progHud, "aPos");
        hUV = GLES20.glGetAttribLocation(progHud, "aUV");
        hMVP = GLES20.glGetUniformLocation(progHud, "uMVP");
        hTex = GLES20.glGetUniformLocation(progHud, "uTex");

        buildCube();
        float[] quad = {
                -0.9f, -0.45f, 0, 0, 1,
                0.9f, -0.45f, 0, 1, 1,
                -0.9f, 0.45f, 0, 0, 0,
                0.9f, 0.45f, 0, 1, 0};
        hudVB = floats(quad);

        int[] t = new int[1];
        GLES20.glGenTextures(1, t, 0);
        hudTex = t[0];
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, hudTex);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        hud.render(game, hands, head, voice);
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, hud.bmp, 0);
        lastNs = 0;
    }

    @Override
    public void onSurfaceChanged(GL10 gl, int w, int h) {
        width = w;
        height = h;
        Matrix.perspectiveM(proj, 0, 85f, (w / 2f) / h, 0.05f, 100f);
    }

    private void buildCube() {
        float[] v = new float[24 * 6];
        short[] idx = new short[36];
        int vi = 0, ii = 0, face = 0;
        for (int a = 0; a < 3; a++) {
            for (int s = -1; s <= 1; s += 2) {
                int b = (a + 1) % 3, c = (a + 2) % 3;
                float[][] corners = {{-.5f, -.5f}, {.5f, -.5f}, {.5f, .5f}, {-.5f, .5f}};
                for (float[] k : corners) {
                    float[] p = new float[3], n = new float[3];
                    p[a] = 0.5f * s;
                    p[b] = k[0];
                    p[c] = k[1];
                    n[a] = s;
                    for (int i = 0; i < 3; i++) v[vi++] = p[i];
                    for (int i = 0; i < 3; i++) v[vi++] = n[i];
                }
                int o = face * 4;
                idx[ii++] = (short) o; idx[ii++] = (short) (o + 1); idx[ii++] = (short) (o + 2);
                idx[ii++] = (short) o; idx[ii++] = (short) (o + 2); idx[ii++] = (short) (o + 3);
                face++;
            }
        }
        cubeVB = floats(v);
        cubeIB = ByteBuffer.allocateDirect(idx.length * 2).order(ByteOrder.nativeOrder()).asShortBuffer();
        cubeIB.put(idx).position(0);
    }

    private static FloatBuffer floats(float[] f) {
        FloatBuffer b = ByteBuffer.allocateDirect(f.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        b.put(f).position(0);
        return b;
    }

    private static int program(String vs, String fs) {
        int v = shader(GLES20.GL_VERTEX_SHADER, vs), f = shader(GLES20.GL_FRAGMENT_SHADER, fs);
        int p = GLES20.glCreateProgram();
        GLES20.glAttachShader(p, v);
        GLES20.glAttachShader(p, f);
        GLES20.glLinkProgram(p);
        return p;
    }

    private static int shader(int type, String src) {
        int s = GLES20.glCreateShader(type);
        GLES20.glShaderSource(s, src);
        GLES20.glCompileShader(s);
        return s;
    }

    // ------------------------------------------------------------------ frame
    @Override
    public void onDrawFrame(GL10 gl) {
        long now = System.nanoTime();
        float dt = lastNs == 0 ? 0.016f : Math.min(0.05f, (now - lastNs) / 1e9f);
        lastNs = now;

        if (game.consumeRecenter()) head.recenter();
        head.get(fwd, up);
        game.update(dt, hands, fwd[0], fwd[2]);

        hudTimer -= dt;
        if (hudTimer <= 0) {
            hudTimer = 0.1f;
            hud.render(game, hands, head, voice);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, hudTex);
            GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, hud.bmp);
        }

        GLES20.glViewport(0, 0, width, height);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);

        float rx = fwd[1] * up[2] - fwd[2] * up[1];
        float ry = fwd[2] * up[0] - fwd[0] * up[2];
        float rz = fwd[0] * up[1] - fwd[1] * up[0];
        Game.Gorilla pl = game.gs[0];

        for (int e = 0; e < 2; e++) {
            float sign = e == 0 ? -1f : 1f;
            GLES20.glViewport(e * (width / 2), 0, width / 2, height);
            eye[0] = pl.x + rx * sign * IPD_HALF;
            eye[1] = Game.EYE_H + ry * sign * IPD_HALF;
            eye[2] = pl.z + rz * sign * IPD_HALF;
            Matrix.setLookAtM(view, 0, eye[0], eye[1], eye[2],
                    eye[0] + fwd[0], eye[1] + fwd[1], eye[2] + fwd[2], up[0], up[1], up[2]);
            Matrix.multiplyMM(vp, 0, proj, 0, view, 0);
            drawScene();
            drawHud(sign * IPD_HALF);
        }
    }

    // ------------------------------------------------------------------ scene
    private void drawScene() {
        GLES20.glUseProgram(progMesh);
        GLES20.glUniform3f(uEye, eye[0], eye[1], eye[2]);
        GLES20.glUniform3f(uFog, SKY[0], SKY[1], SKY[2]);
        cubeVB.position(0);
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 24, cubeVB);
        GLES20.glEnableVertexAttribArray(aPos);
        cubeVB.position(3);
        GLES20.glVertexAttribPointer(aNormal, 3, GLES20.GL_FLOAT, false, 24, cubeVB);
        GLES20.glEnableVertexAttribArray(aNormal);

        // ground
        Matrix.setIdentityM(model, 0);
        Matrix.translateM(model, 0, 0, -0.1f, 0);
        Matrix.scaleM(model, 0, Game.ARENA_R * 2.6f, 0.2f, Game.ARENA_R * 2.6f);
        put(model, 0.35f, 0.62f, 0.30f, 1f);

        // arena posts
        for (int i = 0; i < 28; i++) {
            float a = i * 6.2832f / 28f;
            box(model, (float) Math.sin(a) * (Game.ARENA_R + 0.3f), 1.5f, (float) Math.cos(a) * (Game.ARENA_R + 0.3f),
                    0.5f, 3f, 0.5f, 0.55f, 0.4f, 0.25f);
        }
        // obstacles
        for (float[] o : Game.OBST) {
            box(model, o[0], o[4] / 2f, o[1], o[2] * 2f, o[4], o[3] * 2f, 0.55f, 0.52f, 0.5f);
        }

        // bots
        for (int i = 1; i < game.gs.length; i++) drawGorilla(game.gs[i]);

        // player's own hands and arms
        Game.Gorilla pl = game.gs[0];
        float rx = -game.hz, rz = game.hx;
        for (int i = 0; i < 2; i++) {
            if (!game.handShown[i]) continue;
            float side = i == 0 ? -0.3f : 0.3f;
            ptA[0] = pl.x + rx * side - game.hx * 0.1f;
            ptA[1] = 0.75f;
            ptA[2] = pl.z + rz * side - game.hz * 0.1f;
            float[] hp = game.handPos[i];
            float cr = 0.18f, cg = 0.16f, cb = 0.17f;
            if (game.handPinch[i]) { cr = 1f; cg = 0.85f; cb = 0.2f; }
            else if (game.handGrounded[i]) { cr = 0.35f; cg = 0.25f; cb = 0.2f; }
            beam(ptA, hp, 0.16f, 0.2f, 0.18f, 0.19f);
            box(model, hp[0], hp[1], hp[2], 0.24f, 0.24f, 0.24f, cr, cg, cb);
        }
    }

    private void drawGorilla(Game.Gorilla g) {
        float yawDeg = (float) Math.toDegrees(-g.yaw);
        Matrix.setIdentityM(base, 0);
        Matrix.translateM(base, 0, g.x, 0, g.z);
        Matrix.rotateM(base, 0, yawDeg, 0, 1, 0);

        float br, bg, bb;
        if (g.isIt) { br = 0.85f; bg = 0.15f; bb = 0.12f; } else { br = 0.25f; bg = 0.25f; bb = 0.28f; }

        part(0, 0.75f, 0, 0.85f, 0.9f, 0.55f, br, bg, bb);            // torso
        part(0, 0.30f, 0, 0.55f, 0.35f, 0.4f, br * 0.8f, bg * 0.8f, bb * 0.8f);   // lower body (no legs!)
        part(0, 1.40f, -0.12f, 0.45f, 0.42f, 0.45f, br, bg, bb);      // head
        part(0, 1.34f, -0.38f, 0.30f, 0.20f, 0.10f, 0.62f, 0.46f, 0.36f);   // muzzle
        part(-0.1f, 1.46f, -0.37f, 0.07f, 0.07f, 0.05f, 1f, 1f, 1f);  // eyes
        part(0.1f, 1.46f, -0.37f, 0.07f, 0.07f, 0.05f, 1f, 1f, 1f);

        for (int s = -1; s <= 1; s += 2) {
            float swing = (float) Math.sin(g.phase + (s > 0 ? 0 : Math.PI)) * 0.55f * Math.min(1f, g.speed / 2f);
            local(g, s * 0.55f, 1.05f, 0, ptA);
            local(g, s * 0.68f, 0.12f, -0.3f + swing, ptB);
            beam(ptA, ptB, 0.22f, br * 0.9f, bg * 0.9f, bb * 0.9f);
            box(model, ptB[0], ptB[1], ptB[2], 0.3f, 0.26f, 0.3f, br * 0.7f, bg * 0.7f, bb * 0.7f);
        }
        if (g.isIt) {   // marker above the "it" gorilla
            float t = (System.nanoTime() / 1_000_000L % 2000L) / 2000f;
            box(model, g.x, 2.3f + (float) Math.sin(t * 6.28f) * 0.1f, g.z, 0.35f, 0.35f, 0.35f, 1f, 0.9f, 0.1f);
        }
    }

    private void local(Game.Gorilla g, float lx, float ly, float mz, float[] out) {
        float c = (float) Math.cos(g.yaw), s = (float) Math.sin(g.yaw);
        out[0] = g.x + lx * c - mz * s;
        out[1] = ly;
        out[2] = g.z + lx * s + mz * c;
    }

    private void part(float lx, float ly, float lz, float sx, float sy, float sz, float r, float g, float b) {
        System.arraycopy(base, 0, model, 0, 16);
        Matrix.translateM(model, 0, lx, ly, lz);
        Matrix.scaleM(model, 0, sx, sy, sz);
        put(model, r, g, b, 0f);
    }

    private void box(float[] m, float cx, float cy, float cz, float sx, float sy, float sz,
                     float r, float g, float b) {
        Matrix.setIdentityM(m, 0);
        Matrix.translateM(m, 0, cx, cy, cz);
        Matrix.scaleM(m, 0, sx, sy, sz);
        put(m, r, g, b, 0f);
    }

    /** A stretched box between two points (an arm). */
    private void beam(float[] a, float[] b, float th, float r, float g, float bl) {
        beam(a, b, th, r, g, bl, 0);
    }

    private void beam(float[] a, float[] b, float th, float r, float g, float bl, int unused) {
        float dx = b[0] - a[0], dy = b[1] - a[1], dz = b[2] - a[2];
        float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-4f) return;
        dx /= len; dy /= len; dz /= len;
        Matrix.setIdentityM(model, 0);
        Matrix.translateM(model, 0, (a[0] + b[0]) / 2f, (a[1] + b[1]) / 2f, (a[2] + b[2]) / 2f);
        float ax = dz, az = -dx;                         // axis = cross(up, dir)
        float al = (float) Math.sqrt(ax * ax + az * az);
        if (al > 1e-4f) {
            float ang = (float) Math.toDegrees(Math.acos(Math.max(-1f, Math.min(1f, dy))));
            Matrix.rotateM(model, 0, ang, ax / al, 0, az / al);
        } else if (dy < 0) {
            Matrix.rotateM(model, 0, 180f, 1, 0, 0);
        }
        Matrix.scaleM(model, 0, th, len, th);
        put(model, r, g, bl, 0f);
    }

    private void put(float[] m, float r, float g, float b, float checker) {
        Matrix.multiplyMM(mvp, 0, vp, 0, m, 0);
        GLES20.glUniformMatrix4fv(uMVP, 1, false, mvp, 0);
        GLES20.glUniformMatrix4fv(uModel, 1, false, m, 0);
        GLES20.glUniform3f(uColor, r, g, b);
        GLES20.glUniform1f(uChecker, checker);
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, 36, GLES20.GL_UNSIGNED_SHORT, cubeIB);
    }

    // ------------------------------------------------------------------ HUD
    private void drawHud(float eyeOffset) {
        GLES20.glDisable(GLES20.GL_DEPTH_TEST);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        GLES20.glUseProgram(progHud);

        float[] m = new float[16];
        Matrix.setIdentityM(m, 0);
        Matrix.translateM(m, 0, -eyeOffset, 0, 0);
        Matrix.translateM(m, 0, 0, 0, -1.5f);
        Matrix.multiplyMM(mvp, 0, proj, 0, m, 0);
        GLES20.glUniformMatrix4fv(hMVP, 1, false, mvp, 0);

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, hudTex);
        GLES20.glUniform1i(hTex, 0);

        hudVB.position(0);
        GLES20.glVertexAttribPointer(hPos, 3, GLES20.GL_FLOAT, false, 20, hudVB);
        GLES20.glEnableVertexAttribArray(hPos);
        hudVB.position(3);
        GLES20.glVertexAttribPointer(hUV, 2, GLES20.GL_FLOAT, false, 20, hudVB);
        GLES20.glEnableVertexAttribArray(hUV);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        GLES20.glDisableVertexAttribArray(hPos);
        GLES20.glDisableVertexAttribArray(hUV);

        GLES20.glDisable(GLES20.GL_BLEND);
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
    }
}
