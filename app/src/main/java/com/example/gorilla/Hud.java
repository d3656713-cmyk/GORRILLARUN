package com.example.gorilla;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;

/** Draws the HUD into a bitmap; the renderer shows it as a quad in front of each eye. */
public class Hud {
    public static final int W = 1024, H = 512;
    public final Bitmap bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
    private final Canvas c = new Canvas(bmp);
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

    public Hud() {
        p.setTypeface(Typeface.DEFAULT_BOLD);
        p.setTextAlign(Paint.Align.CENTER);
    }

    private void text(String s, float y, float size, int color) {
        p.setTextSize(size);
        p.setColor(color);
        p.setShadowLayer(8f, 0, 0, Color.BLACK);
        c.drawText(s, W / 2f, y, p);
    }

    private void textAt(String s, float x, float y, float size, int color) {
        p.setTextSize(size);
        p.setColor(color);
        p.setShadowLayer(8f, 0, 0, Color.BLACK);
        c.drawText(s, x, y, p);
    }

    private void statusLine(HeadTracker head, VoiceChat voice) {
        int gs = head.status();
        String gt = gs == 2 ? "Гироскоп: ВКЛ" : gs == 1 ? "Гироскоп: нет данных" : "Гироскоп: НЕТ";
        textAt(gt, 290, 505, 26, gs == 2 ? Color.rgb(120, 255, 120) : Color.rgb(255, 90, 90));

        String vt;
        int vc;
        if (voice.error != null) { vt = "Голос: " + voice.error; vc = Color.rgb(255, 90, 90); }
        else if (!voice.isRunning()) { vt = "Голос: выкл"; vc = Color.LTGRAY; }
        else {
            vt = "Голос: ВКЛ, игроков " + voice.peerCount() + (voice.talking ? " (ты говоришь)" : "");
            vc = voice.talking ? Color.rgb(255, 220, 80) : Color.rgb(120, 255, 120);
        }
        textAt(vt, 730, 505, 26, vc);
    }

    public void render(Game g, HandTracker ht, HeadTracker head, VoiceChat voice) {
        bmp.eraseColor(Color.TRANSPARENT);
        boolean anyHand = ht.hands[0].present || ht.hands[1].present;

        switch (g.state) {
            case MENU:
                text("ГОРИЛЛА-ДОГОНЯЛКИ", 170, 70, Color.rgb(255, 220, 80));
                text("Сожми два пальца — старт", 270, 46, Color.WHITE);
                text("Коснись руками земли и тяни — идёшь", 340, 34, Color.LTGRAY);
                text("Иди туда, куда смотришь", 385, 34, Color.LTGRAY);
                break;
            case COUNTDOWN:
                text(String.valueOf((int) Math.ceil(g.countdown)), 300, 160, Color.WHITE);
                text(g.playerIsIt() ? "Ты водишь!" : "Беги!", 400, 50,
                        g.playerIsIt() ? Color.rgb(255, 90, 90) : Color.rgb(120, 255, 120));
                break;
            case PLAYING: {
                int t = (int) Math.ceil(g.timeLeft);
                text(String.format("%d:%02d", t / 60, t % 60), 70, 62, Color.WHITE);
                text(g.playerIsIt() ? "ТЫ ВОДИШЬ — догони!" : "БЕГИ!", 125, 40,
                        g.playerIsIt() ? Color.rgb(255, 90, 90) : Color.rgb(120, 255, 120));
                if (g.flashT > 0) text(g.flash, 290, 56, Color.rgb(255, 220, 80));
                break;
            }
            case ENDED:
                text(g.lastWin ? "ПОБЕДА!" : "ПРОИГРЫШ", 190, 100,
                        g.lastWin ? Color.rgb(120, 255, 120) : Color.rgb(255, 90, 90));
                text(g.lastWin ? "Ты не был водящим в конце" : "Ты остался водящим",
                        260, 38, Color.WHITE);
                text("Раунд " + g.round + "  •  Побед: " + g.wins + "  •  Свободен: "
                        + (int) g.safeTime + " с", 320, 34, Color.LTGRAY);
                text("Сожми два пальца — следующий раунд", 400, 42, Color.rgb(255, 220, 80));
                break;
        }

        if (ht.error != null) {
            text(ht.error, 460, 30, Color.rgb(255, 120, 120));
        } else if (!anyHand) {
            text("руки не видны камере", 460, 30, Color.rgb(255, 200, 120));
        }
        statusLine(head, voice);
    }
}
