package com.example.gorilla;

import android.annotation.SuppressLint;
import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.net.wifi.WifiManager;
import android.os.SystemClock;
import android.util.Log;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Voice chat over the local Wi-Fi: every phone running the game broadcasts its voice (UDP) and plays
 * the voices of the others. No server and no setup. Voice-activated (no button needed).
 * Use headphones, otherwise the mic will pick up the speaker.
 */
public class VoiceChat {
    private static final String TAG = "VoiceChat";
    private static final int PORT = 48000;
    private static final int RATE = 16000;
    private static final int FRAME = 320;            // 20 ms
    private static final double THRESHOLD = 600;     // mic level that counts as speech
    private static final long PEER_TIMEOUT_MS = 3000;

    private static class Peer {
        AudioTrack track;
        volatile long last;
    }

    private final Context ctx;
    private final int myId = new Random().nextInt();
    private final Map<Integer, Peer> peers = new ConcurrentHashMap<>();
    private volatile boolean running;
    private DatagramSocket socket;
    private WifiManager.MulticastLock lock;

    public volatile boolean talking;     // I am speaking now
    public volatile String error;        // null = ok

    public VoiceChat(Context ctx) {
        this.ctx = ctx.getApplicationContext();
    }

    public boolean isRunning() { return running && error == null; }

    /** Number of other players heard in the last few seconds. */
    public int peerCount() {
        long now = SystemClock.uptimeMillis();
        int n = 0;
        for (Peer p : peers.values()) if (now - p.last < PEER_TIMEOUT_MS) n++;
        return n;
    }

    public synchronized void start() {
        if (running) return;
        error = null;
        try {
            WifiManager wm = (WifiManager) ctx.getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                lock = wm.createMulticastLock("gorilla-voice");
                lock.setReferenceCounted(false);
                lock.acquire();
            }
            socket = new DatagramSocket(null);
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(PORT));
            socket.setBroadcast(true);
        } catch (Exception e) {
            Log.e(TAG, "socket", e);
            error = "нет сети";
            return;
        }
        running = true;
        new Thread(this::sendLoop, "voice-send").start();
        new Thread(this::recvLoop, "voice-recv").start();
    }

    public synchronized void stop() {
        running = false;
        talking = false;
        if (socket != null) socket.close();
        for (Peer p : peers.values()) release(p);
        peers.clear();
        if (lock != null && lock.isHeld()) lock.release();
    }

    private static void release(Peer p) {
        try { p.track.stop(); } catch (Exception ignored) { }
        try { p.track.release(); } catch (Exception ignored) { }
    }

    @SuppressLint("MissingPermission")
    private void sendLoop() {
        int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioRecord rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, FRAME * 8));
        if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
            error = "нет микрофона";
            rec.release();
            return;
        }
        rec.startRecording();
        byte[] pkt = new byte[4 + FRAME * 2];
        short[] pcm = new short[FRAME];
        pkt[0] = (byte) (myId >>> 24);
        pkt[1] = (byte) (myId >>> 16);
        pkt[2] = (byte) (myId >>> 8);
        pkt[3] = (byte) myId;
        InetAddress bc;
        try { bc = InetAddress.getByName("255.255.255.255"); }
        catch (Exception e) { error = "нет сети"; rec.release(); return; }

        long hang = 0;
        while (running) {
            int n = rec.read(pcm, 0, FRAME);
            if (n <= 0) continue;
            double sum = 0;
            for (int i = 0; i < n; i++) sum += (double) pcm[i] * pcm[i];
            double rms = Math.sqrt(sum / n);
            long now = SystemClock.uptimeMillis();
            if (rms > THRESHOLD) hang = now + 400;
            boolean send = now < hang;
            talking = send;
            if (!send) continue;
            for (int i = 0; i < n; i++) {
                pkt[4 + 2 * i] = (byte) pcm[i];
                pkt[5 + 2 * i] = (byte) (pcm[i] >> 8);
            }
            try {
                socket.send(new DatagramPacket(pkt, 4 + n * 2, bc, PORT));
            } catch (IOException e) {
                if (!running) break;
            }
        }
        rec.stop();
        rec.release();
    }

    private void recvLoop() {
        byte[] buf = new byte[4 + FRAME * 2 * 4];
        DatagramPacket dp = new DatagramPacket(buf, buf.length);
        while (running) {
            try {
                dp.setLength(buf.length);
                socket.receive(dp);
            } catch (IOException e) {
                if (!running) break;
                continue;
            }
            int len = dp.getLength();
            if (len < 8) continue;
            int id = ((buf[0] & 255) << 24) | ((buf[1] & 255) << 16) | ((buf[2] & 255) << 8) | (buf[3] & 255);
            if (id == myId) continue;          // my own broadcast

            long now = SystemClock.uptimeMillis();
            Peer p = peers.get(id);
            if (p == null) {
                p = new Peer();
                p.track = newTrack();
                p.track.play();
                peers.put(id, p);
            }
            p.last = now;

            int samples = (len - 4) / 2;
            short[] out = new short[samples];
            for (int i = 0; i < samples; i++) {
                out[i] = (short) ((buf[4 + 2 * i] & 255) | (buf[5 + 2 * i] << 8));
            }
            try {
                p.track.write(out, 0, samples, AudioTrack.WRITE_NON_BLOCKING);
            } catch (Exception ignored) { }

            // drop silent peers
            for (Map.Entry<Integer, Peer> e : peers.entrySet()) {
                if (now - e.getValue().last > PEER_TIMEOUT_MS * 3) {
                    release(e.getValue());
                    peers.remove(e.getKey());
                }
            }
        }
    }

    private AudioTrack newTrack() {
        int min = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
        return new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setSampleRate(RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build())
                .setBufferSizeInBytes(Math.max(min, FRAME * 2 * 8))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build();
    }
}
