package com.easymusic.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

public class EqualizerVisualizerView extends View {

    private static final int NUM_BARS = 34;
    private static final long FRAME_DELAY_MS = 32L; // ~31 FPS fluido y muy ligero en CPU para GT-I8260

    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint reflectPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint capPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint horizonPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF tempRect = new RectF();

    private final float[] currentLevels = new float[NUM_BARS];
    private final float[] peakLevels = new float[NUM_BARS];
    private final float[] peakVelocity = new float[NUM_BARS];

    private boolean isPlayingMusic = false;
    private boolean isMuted = false;
    private int playbackPosMs = 0;
    private long lastSyncRealtime = 0L;
    private int trackSeed = 1337;

    public EqualizerVisualizerView(Context context) {
        super(context);
        init();
    }

    public EqualizerVisualizerView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public EqualizerVisualizerView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        for (int i = 0; i < NUM_BARS; i++) {
            currentLevels[i] = 0.06f;
            peakLevels[i] = 0.08f;
            peakVelocity[i] = 0.0f;
        }
        capPaint.setColor(0xFFD6FFF6);
        horizonPaint.setColor(0x6600E5FF);
        horizonPaint.setStrokeWidth(2.0f);
    }

    public void updatePlaybackState(boolean playing, boolean muted, int positionMs, int seed) {
        this.isPlayingMusic = playing;
        this.isMuted = muted;
        this.playbackPosMs = positionMs;
        this.lastSyncRealtime = SystemClock.elapsedRealtime();
        this.trackSeed = (seed != 0) ? seed : 1337;
        if (getVisibility() == View.VISIBLE) {
            postInvalidate();
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w > 0 && h > 0) {
            float horizonY = h * 0.80f;
            // Degradado diagonal/vertical Cian (#00E5FF) -> Turquesa (#08E7BD) -> Esmeralda (#10E87B)
            barPaint.setShader(new LinearGradient(
                    0f, horizonY, w * 0.85f, h * 0.08f,
                    new int[]{0xFF00E5FF, 0xFF08E7BE, 0xFF10E87B},
                    new float[]{0.0f, 0.52f, 1.0f},
                    Shader.TileMode.CLAMP
            ));
            // Reflejo inferior suave tipo cristal de salpicadero
            reflectPaint.setShader(new LinearGradient(
                    0f, horizonY + 2f, 0f, h,
                    new int[]{0x4400E5FF, 0x1810E87B, 0x00060B16},
                    new float[]{0.0f, 0.55f, 1.0f},
                    Shader.TileMode.CLAMP
            ));
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);

        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        long now = SystemClock.elapsedRealtime();
        long elapsedSinceSync = (lastSyncRealtime > 0L) ? Math.max(0L, now - lastSyncRealtime) : 0L;
        double tSec = (playbackPosMs + (isPlayingMusic ? elapsedSinceSync : 0L)) / 1000.0;

        // Tempo determinista por cancion (entre 112 y 134 BPM) para pulso ritmico realista
        int absSeed = Math.abs(trackSeed);
        double bpm = 112.0 + (absSeed % 23);
        double beatPos = (tSec * bpm) / 60.0;
        double beatFrac = beatPos - Math.floor(beatPos);

        // Pulso de bombo (kick) y caja (snare)
        double kickPulse = Math.exp(-beatFrac * 5.2);
        double halfBeatFrac = (beatPos * 2.0) - Math.floor(beatPos * 2.0);
        double eighthPulse = Math.exp(-halfBeatFrac * 6.5);
        double phraseSwell = 0.72 + 0.28 * Math.sin(tSec * 0.85 + (absSeed % 17));

        boolean activeAudio = isPlayingMusic && !isMuted;
        boolean stillSettling = false;

        for (int i = 0; i < NUM_BARS; i++) {
            float target;
            if (activeAudio) {
                float normX = i / (float) (NUM_BARS - 1);
                // Perfil acustico panoramico con 4 crestas naturales estilo analizador de espectro
                double bandFreq1 = Math.sin(tSec * (5.2 + (i % 7) * 0.85) + i * 0.62);
                double bandFreq2 = Math.cos(tSec * (8.7 + (i % 5) * 1.15) - i * 0.41);
                double bandFreq3 = Math.sin(tSec * (13.4 + (i % 3) * 1.7) + i * 1.13);

                double waveMix = 0.50 + 0.25 * bandFreq1 + 0.16 * bandFreq2 + 0.09 * bandFreq3;

                double rhythmBoost;
                if (normX < 0.24f) {
                    // Graves y subgraves: golpe potente con el bombo
                    rhythmBoost = 0.42 * kickPulse + 0.12 * eighthPulse;
                } else if (normX < 0.68f) {
                    // Medios / voces / melodias
                    double centerArch = Math.sin(normX * Math.PI);
                    rhythmBoost = 0.24 * eighthPulse + 0.20 * centerArch * kickPulse;
                } else {
                    // Agudos y hi-hats: vibracion rapida y brillante
                    double hiHat = Math.abs(Math.sin(beatPos * Math.PI * 4.0 + i));
                    rhythmBoost = 0.28 * hiHat * eighthPulse + 0.12 * kickPulse;
                }

                // Contorno estetico multi-cresta para evitar bloque plano
                double contour = 0.62 + 0.38 * Math.sin(normX * Math.PI * 3.2 + 0.35);
                target = (float) ((waveMix * 0.62 + rhythmBoost) * contour * phraseSwell);
                if (target < 0.08f) target = 0.08f;
                if (target > 0.96f) target = 0.96f;
            } else {
                target = 0.045f;
            }

            float prev = currentLevels[i];
            if (target > prev) {
                // Ataque rapido al subir el golpe musical
                currentLevels[i] = prev + (target - prev) * 0.52f;
            } else {
                // Caida suave con inercia
                currentLevels[i] = prev + (target - prev) * 0.18f;
            }

            // Capsulas flotantes de pico maximo con gravedad
            if (currentLevels[i] >= peakLevels[i]) {
                peakLevels[i] = currentLevels[i];
                peakVelocity[i] = 0.0f;
            } else {
                peakVelocity[i] += 0.0032f;
                peakLevels[i] -= peakVelocity[i];
                if (peakLevels[i] < currentLevels[i]) {
                    peakLevels[i] = currentLevels[i];
                }
            }

            if (currentLevels[i] > 0.055f || peakLevels[i] > 0.065f) {
                stillSettling = true;
            }
        }

        float padX = w * 0.03f;
        float usableW = w - padX * 2f;
        float slotW = usableW / NUM_BARS;
        float barW = Math.max(4f, slotW * 0.62f);
        float radius = barW * 0.5f;

        float horizonY = h * 0.80f;
        float maxBarH = h * 0.70f;
        float maxReflectH = h * 0.17f;
        float capHeight = Math.max(3f, barW * 0.36f);

        // Linea luminosa horizontal base
        canvas.drawLine(padX, horizonY + 1f, w - padX, horizonY + 1f, horizonPaint);

        for (int i = 0; i < NUM_BARS; i++) {
            float left = padX + i * slotW + (slotW - barW) * 0.5f;
            float right = left + barW;

            float barH = Math.max(barW, currentLevels[i] * maxBarH);
            float top = horizonY - barH;

            // Barra principal redondeada
            tempRect.set(left, top, right, horizonY);
            canvas.drawRoundRect(tempRect, radius, radius, barPaint);

            // Pico flotante luminoso encima de la barra
            float peakY = horizonY - (peakLevels[i] * maxBarH) - capHeight - 3f;
            if (peakY < top - 2f) {
                if (peakY < 2f) peakY = 2f;
                tempRect.set(left, peakY, right, peakY + capHeight);
                canvas.drawRoundRect(tempRect, radius, radius, capPaint);
            }

            // Reflejo espejo debajo de la linea base
            float refH = Math.max(3f, currentLevels[i] * maxReflectH);
            tempRect.set(left, horizonY + 4f, right, horizonY + 4f + refH);
            canvas.drawRoundRect(tempRect, radius, radius, reflectPaint);
        }

        if (getVisibility() == View.VISIBLE && (activeAudio || stillSettling)) {
            postInvalidateDelayed(FRAME_DELAY_MS);
        }
    }
}
