package com.example.gorilla;

import android.Manifest;
import android.content.pm.PackageManager;
import android.opengl.GLSurfaceView;
import android.os.Bundle;
import android.util.Size;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Toast;

import androidx.activity.ComponentActivity;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.core.content.ContextCompat;

import com.google.common.util.concurrent.ListenableFuture;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends ComponentActivity {
    private GLSurfaceView glView;
    private Game game;
    private HeadTracker head;
    private HandTracker hands;
    private ExecutorService camExec;

    private VoiceChat voice;

    private final androidx.activity.result.ActivityResultLauncher<String[]> permLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), result -> {
                if (granted(Manifest.permission.CAMERA)) startCamera();
                else Toast.makeText(this, "Нужен доступ к камере для трекинга рук", Toast.LENGTH_LONG).show();
                if (granted(Manifest.permission.RECORD_AUDIO)) voice.start();
                else Toast.makeText(this, "Нет доступа к микрофону — войсчат выключен", Toast.LENGTH_LONG).show();
            });

    private boolean granted(String perm) {
        return ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        game = new Game();
        head = new HeadTracker(this);
        hands = new HandTracker(this);
        voice = new VoiceChat(this);
        camExec = Executors.newSingleThreadExecutor();

        glView = new GLSurfaceView(this);
        glView.setEGLContextClientVersion(2);
        glView.setPreserveEGLContextOnPause(true);
        glView.setRenderer(new GameRenderer(game, head, hands, voice));
        glView.setRenderMode(GLSurfaceView.RENDERMODE_CONTINUOUSLY);
        // tap on the screen = click (handy for testing without hands)
        glView.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) game.touchClick();
            return true;
        });
        setContentView(glView);

        if (!head.available()) {
            Toast.makeText(this, "На телефоне нет гироскопа — трекинг головы не работает", Toast.LENGTH_LONG).show();
        }

        if (granted(Manifest.permission.CAMERA) && granted(Manifest.permission.RECORD_AUDIO)) {
            startCamera();
            voice.start();
        } else {
            permLauncher.launch(new String[]{Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO});
        }
    }

    @SuppressWarnings("deprecation")
    private int displayRotation() {
        return getWindowManager().getDefaultDisplay().getRotation();
    }

    private void startCamera() {
        ListenableFuture<ProcessCameraProvider> f = ProcessCameraProvider.getInstance(this);
        f.addListener(() -> {
            try {
                ProcessCameraProvider provider = f.get();
                ImageAnalysis analysis = new ImageAnalysis.Builder()
                        .setTargetResolution(new Size(640, 480))
                        .setTargetRotation(displayRotation())
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                        .build();
                analysis.setAnalyzer(camExec, hands::analyze);
                provider.unbindAll();
                // In a VR box the back camera looks forward through the hole in the box
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, analysis);
            } catch (Exception e) {
                Toast.makeText(this, "Камера: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        }, ContextCompat.getMainExecutor(this));
    }

    @Override
    protected void onResume() {
        super.onResume();
        glView.onResume();
        head.setDisplayRotation(displayRotation());
        head.recenter();
        head.start();
        hideSystemUi();
    }

    @Override
    protected void onPause() {
        head.stop();
        glView.onPause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        voice.stop();
        hands.close();
        camExec.shutdown();
        super.onDestroy();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemUi();
    }

    @SuppressWarnings("deprecation")
    private void hideSystemUi() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }
}
