package com.myanimeworld.app.splash;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

import java.util.Random;

/**
 * Procedural, allocation-free-per-frame background scene for SplashOverlay.
 *
 * Draws one of eight seasonal day/night landscapes (sky, sun/moon, clouds, stars,
 * layered hills, seasonal tree / winter pines, atmospheric particles, foreground
 * silhouette) with gentle parallax and continuous ambient motion. All geometry,
 * shaders, paints and particle tables are built once on size/mode change; onDraw
 * only mutates existing paints and transforms, never allocates objects.
 */
public final class SplashSceneView extends View {
    private static final float TAU = 6.2831855f;

    private SplashScene.Spec spec;
    private boolean reducedMotion = false;
    private float density = 1f;
    private int W = 0, H = 0;

    // Timing / lifecycle (main thread only)
    private boolean running = false;
    private boolean scheduled = false;
    private boolean timing = false;
    private long accumulatedMs = 0L;
    private long segmentStartNanos = 0L;

    // Paints (created once; only colors/alphas/shaders are updated outside onDraw)
    private final Paint skyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hazePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bottomFadePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint farPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint midPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint nearPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint forePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bodyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bodyHaloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bodyCorePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cloudPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint starPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint particlePaintA = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint particlePaintB = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint particlePaintC = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fireflyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint canopyPaintA = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint canopyPaintB = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint canopyPaintC = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trunkPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint branchPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint snowCapPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint snowBranchPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    // Reusable geometry (no per-frame allocation)
    private final Path farPath = new Path();
    private final Path midPath = new Path();
    private final Path nearPath = new Path();
    private final Path forePath = new Path();
    private final Path mountainSnowPath = new Path();
    private final Path pinesPath = new Path();
    private final Path pinesSnowPath = new Path();
    private final Path trunkPath = new Path();
    private final Path branchPath = new Path();
    private final Path snowBranchPath = new Path();
    private final Path leafPath = new Path();
    private final RectF rect = new RectF();

    // Scene geometry cache
    private float bodyBaseX, bodyBaseY, bodyDiscRadius, bodyHaloRadius;
    private float cloudBaseSize = 1f;
    private float treeX, treeBaseY, treeHeight, canopyUnit;
    private boolean canopyVisible = false;

    // Clouds
    private int cloudCount = 0;
    private float[] cloudX0, cloudY, cloudScale, cloudSpeed, cloudAlpha;

    // Stars
    private int starCount = 0;
    private float[] starX, starY, starR, starPhase, starSpeed, starBaseA;

    // Particles (snow / petals / leaves / fireflies)
    private int pCount = 0;
    private float[] pX0, pY0, pSize, pSpeed, pSway, pSwayFreq, pDrift, pPhase, pRot, pRotSpeed, pAlpha, pBlink;
    private int[] pColor;

    // Canopy blobs (sets of 4: dx, dy, radius, colorIndex)
    private static final float[] BLOB_DATA = {
            -1.55f, 0.25f, 0.82f, 2f,
            1.50f, 0.15f, 0.86f, 2f,
            0.00f, 0.60f, 0.98f, 2f,
            -0.85f, -0.35f, 0.92f, 0f,
            0.85f, -0.25f, 0.90f, 0f,
            0.00f, -0.05f, 1.10f, 0f,
            -1.20f, -0.95f, 0.65f, 1f,
            0.55f, -0.95f, 0.62f, 1f,
            -0.10f, -1.15f, 0.56f, 1f
    };
    private final float[] canopyDx = new float[9];
    private final float[] canopyDy = new float[9];
    private final float[] canopyR = new float[9];
    private final int[] canopyIdx = new int[9];

    private final Runnable frameRunnable = new Runnable() {
        @Override public void run() {
            scheduled = false;
            if (!running || reducedMotion) return;
            invalidate();
            scheduleNext();
        }
    };

    public SplashSceneView(Context c, SplashMode mode) {
        super(c);
        spec = SplashScene.spec(mode);
        density = c.getResources().getDisplayMetrics().density;
        setWillNotDraw(false);
        skyPaint.setStyle(Paint.Style.FILL);
        hazePaint.setStyle(Paint.Style.FILL);
        bottomFadePaint.setStyle(Paint.Style.FILL);
        farPaint.setStyle(Paint.Style.FILL);
        midPaint.setStyle(Paint.Style.FILL);
        nearPaint.setStyle(Paint.Style.FILL);
        forePaint.setStyle(Paint.Style.FILL);
        bodyPaint.setStyle(Paint.Style.FILL);
        bodyHaloPaint.setStyle(Paint.Style.FILL);
        bodyCorePaint.setStyle(Paint.Style.FILL);
        cloudPaint.setStyle(Paint.Style.FILL);
        starPaint.setStyle(Paint.Style.FILL);
        particlePaintA.setStyle(Paint.Style.FILL);
        particlePaintB.setStyle(Paint.Style.FILL);
        particlePaintC.setStyle(Paint.Style.FILL);
        fireflyPaint.setStyle(Paint.Style.FILL);
        canopyPaintA.setStyle(Paint.Style.FILL);
        canopyPaintB.setStyle(Paint.Style.FILL);
        canopyPaintC.setStyle(Paint.Style.FILL);
        snowCapPaint.setStyle(Paint.Style.FILL);
        snowBranchPaint.setStyle(Paint.Style.STROKE);
        snowBranchPaint.setStrokeCap(Paint.Cap.ROUND);
        snowBranchPaint.setStrokeJoin(Paint.Join.ROUND);
        pinePaint.setStyle(Paint.Style.FILL);
        trunkPaint.setStyle(Paint.Style.STROKE);
        trunkPaint.setStrokeCap(Paint.Cap.ROUND);
        trunkPaint.setStrokeJoin(Paint.Join.ROUND);
        branchPaint.setStyle(Paint.Style.STROKE);
        branchPaint.setStrokeCap(Paint.Cap.ROUND);
        branchPaint.setStrokeJoin(Paint.Join.ROUND);
        leafPath.moveTo(-1f, 0f);
        leafPath.cubicTo(-0.45f, -0.85f, 0.45f, -0.85f, 1f, 0f);
        leafPath.cubicTo(0.45f, 0.85f, -0.45f, 0.85f, -1f, 0f);
        leafPath.close();
    }

    /** Switches to another seasonal scene; safe to call at runtime (rebuilds precomputed data). */
    public void setMode(SplashMode mode) {
        spec = SplashScene.spec(mode);
        if (W > 0 && H > 0) {
            rebuildAll();
            invalidate();
        }
    }

    public SplashMode getMode() { return spec.mode; }

    /** When true, renders one static ambient frame and never schedules frame callbacks. */
    public void setReducedMotion(boolean reduced) {
        reducedMotion = reduced;
        if (reduced) {
            cancelTick();
            accumulatedMs = 0L;
            timing = false;
        }
    }

    /** Starts the ambient frame loop (or draws a single static frame when reduced motion is on). */
    public void start() {
        running = true;
        accumulatedMs = 0L;
        if (reducedMotion) {
            timing = false;
            invalidate();
            return;
        }
        timing = true;
        segmentStartNanos = System.nanoTime();
        scheduleNext();
    }

    /** Stops all animation work and pending frame callbacks. */
    public void stop() {
        running = false;
        timing = false;
        cancelTick();
    }

    private void cancelTick() {
        removeCallbacks(frameRunnable);
        scheduled = false;
    }

    private void scheduleNext() {
        if (!running || reducedMotion || scheduled) return;
        if (!isAttachedToWindow() || getWindowVisibility() != VISIBLE) return;
        scheduled = true;
        postOnAnimation(frameRunnable);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (running && !reducedMotion) {
            if (!timing) {
                timing = true;
                segmentStartNanos = System.nanoTime();
            }
            scheduleNext();
        } else if (running && reducedMotion) {
            invalidate();
        }
    }

    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        running = false;
        timing = false;
        cancelTick();
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == VISIBLE) {
            if (running && !reducedMotion) {
                if (!timing) {
                    timing = true;
                    segmentStartNanos = System.nanoTime();
                }
                scheduleNext();
            } else if (running && reducedMotion) {
                invalidate();
            }
        } else {
            if (timing) {
                accumulatedMs += (System.nanoTime() - segmentStartNanos) / 1000000L;
                timing = false;
            }
            cancelTick();
        }
    }

    private long elapsedMs() {
        if (reducedMotion) return 0L;
        long total = accumulatedMs;
        if (timing) total += (System.nanoTime() - segmentStartNanos) / 1000000L;
        return total > 0L ? total : 0L;
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        W = w;
        H = h;
        density = getResources().getDisplayMetrics().density;
        rebuildAll();
    }

    private float dp(float value) { return value * density; }

    private static float wrap(float value, float mod) {
        float v = value % mod;
        return v < 0f ? v + mod : v;
    }

    private static int blendColor(int a, int b, float f) {
        int ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
        int br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
        int r = (int) (ar + (br - ar) * f);
        int g = (int) (ag + (bg - ag) * f);
        int bl = (int) (ab + (bb - ab) * f);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }

    private Paint particlePaint(int idx) {
        return idx == 0 ? particlePaintA : (idx == 1 ? particlePaintB : particlePaintC);
    }

    private Paint canopyPaint(int idx) {
        return idx == 0 ? canopyPaintA : (idx == 1 ? canopyPaintB : canopyPaintC);
    }

    private void rebuildAll() {
        if (W <= 0 || H <= 0) return;
        float horizonY = H * spec.horizon;
        float s = Math.min(W, H);

        // ---- Sky, haze, bottom fade
        skyPaint.setShader(new LinearGradient(0f, 0f, 0f, horizonY,
                new int[]{spec.skyTop, spec.skyMid, spec.skyHorizon},
                new float[]{0f, 0.54f, 1f}, Shader.TileMode.CLAMP));
        int hzTransparent = spec.hazeColor & 0x00FFFFFF;
        hazePaint.setShader(new LinearGradient(0f, horizonY - H * 0.24f, 0f, horizonY + H * 0.025f,
                new int[]{hzTransparent, spec.hazeColor, hzTransparent},
                new float[]{0f, 0.80f, 1f}, Shader.TileMode.CLAMP));
        bottomFadePaint.setShader(new LinearGradient(0f, H * 0.78f, 0f, H,
                new int[]{0x000B0810, 0x880B0810, 0xCC0B0810},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));

        // ---- Sun / moon halo
        bodyBaseX = W * spec.bodyX;
        bodyBaseY = H * spec.bodyY;
        bodyDiscRadius = s * 0.052f;
        bodyHaloRadius = s * 0.36f;
        int haloRgb = spec.bodyHaloColor & 0x00FFFFFF;
        int haloA = (spec.bodyHaloColor >>> 24) & 0xFF;
        int haloMid = ((haloA * 45 / 100) << 24) | haloRgb;
        bodyHaloPaint.setShader(new RadialGradient(bodyBaseX, bodyBaseY, bodyHaloRadius,
                new int[]{(haloA << 24) | haloRgb, haloMid, haloRgb},
                new float[]{0f, 0.42f, 1f}, Shader.TileMode.CLAMP));
        bodyHaloPaint.setAlpha(255);
        bodyPaint.setColor(spec.bodyColor);
        bodyCorePaint.setColor(spec.bodyCoreColor);

        // ---- Layer paints
        farPaint.setColor(spec.farColor);
        midPaint.setColor(spec.midColor);
        nearPaint.setColor(spec.nearColor);
        forePaint.setColor(spec.foreColor);
        pinePaint.setColor(blendColor(spec.midColor, spec.foreColor, 0.62f));
        cloudPaint.setColor(spec.cloudColor);
        starPaint.setColor(spec.starColor);
        particlePaintA.setColor(spec.particleColorA);
        particlePaintB.setColor(spec.particleColorB);
        particlePaintC.setColor(spec.particleColorC);
        canopyPaintA.setColor(spec.canopyColorA);
        canopyPaintB.setColor(spec.canopyColorB);
        canopyPaintC.setColor(spec.canopyColorC);
        canopyPaintA.setAlpha(255);
        canopyPaintB.setAlpha(255);
        canopyPaintC.setAlpha(255);
        trunkPaint.setColor(spec.trunkColor);
        trunkPaint.setStrokeWidth(dp(4.4f));
        branchPaint.setColor(spec.trunkColor);
        branchPaint.setStrokeWidth(dp(2.7f));
        snowCapPaint.setColor(spec.snowCapColor);
        snowCapPaint.setAlpha(255);
        snowBranchPaint.setColor(spec.snowCapColor);
        snowBranchPaint.setStrokeWidth(dp(1.6f));

        // ---- Far ridge
        farPath.reset();
        farPath.moveTo(-W * 0.05f, horizonY + H * 0.030f);
        farPath.lineTo(-W * 0.05f, horizonY - H * 0.070f);
        farPath.cubicTo(W * 0.02f, horizonY - H * 0.090f, W * 0.10f, horizonY - H * 0.155f,
                W * 0.18f, horizonY - H * 0.135f);
        farPath.cubicTo(W * 0.26f, horizonY - H * 0.118f, W * 0.33f, horizonY - H * 0.045f,
                W * 0.45f, horizonY - H * 0.062f);
        farPath.cubicTo(W * 0.56f, horizonY - H * 0.078f, W * 0.66f, horizonY - H * 0.128f,
                W * 0.78f, horizonY - H * 0.112f);
        farPath.cubicTo(W * 0.88f, horizonY - H * 0.098f, W * 0.94f, horizonY - H * 0.075f,
                W * 1.05f, horizonY - H * 0.060f);
        farPath.lineTo(W * 1.05f, H);
        farPath.lineTo(-W * 0.05f, H);
        farPath.close();

        mountainSnowPath.reset();
        if (spec.snowCaps) {
            mountainSnowPath.moveTo(W * 0.105f, horizonY - H * 0.108f);
            mountainSnowPath.cubicTo(W * 0.14f, horizonY - H * 0.135f, W * 0.16f, horizonY - H * 0.138f,
                    W * 0.18f, horizonY - H * 0.135f);
            mountainSnowPath.cubicTo(W * 0.20f, horizonY - H * 0.133f, W * 0.225f, horizonY - H * 0.124f,
                    W * 0.25f, horizonY - H * 0.113f);
            mountainSnowPath.cubicTo(W * 0.225f, horizonY - H * 0.118f, W * 0.205f, horizonY - H * 0.108f,
                    W * 0.19f, horizonY - H * 0.112f);
            mountainSnowPath.cubicTo(W * 0.17f, horizonY - H * 0.116f, W * 0.15f, horizonY - H * 0.104f,
                    W * 0.13f, horizonY - H * 0.099f);
            mountainSnowPath.lineTo(W * 0.105f, horizonY - H * 0.108f);
            mountainSnowPath.close();
            mountainSnowPath.moveTo(W * 0.70f, horizonY - H * 0.105f);
            mountainSnowPath.cubicTo(W * 0.73f, horizonY - H * 0.121f, W * 0.76f, horizonY - H * 0.116f,
                    W * 0.78f, horizonY - H * 0.112f);
            mountainSnowPath.cubicTo(W * 0.80f, horizonY - H * 0.108f, W * 0.825f, horizonY - H * 0.100f,
                    W * 0.85f, horizonY - H * 0.090f);
            mountainSnowPath.cubicTo(W * 0.81f, horizonY - H * 0.094f, W * 0.79f, horizonY - H * 0.090f,
                    W * 0.77f, horizonY - H * 0.094f);
            mountainSnowPath.cubicTo(W * 0.745f, horizonY - H * 0.098f, W * 0.72f, horizonY - H * 0.098f,
                    W * 0.70f, horizonY - H * 0.105f);
            mountainSnowPath.close();
        }

        // ---- Mid rolling hills
        midPath.reset();
        midPath.moveTo(-W * 0.05f, horizonY + H * 0.035f);
        midPath.lineTo(-W * 0.05f, horizonY + H * 0.015f);
        midPath.cubicTo(W * 0.10f, horizonY - H * 0.015f, W * 0.24f, horizonY - H * 0.022f,
                W * 0.38f, horizonY + H * 0.005f);
        midPath.cubicTo(W * 0.52f, horizonY + H * 0.032f, W * 0.66f, horizonY + H * 0.045f,
                W * 0.80f, horizonY + H * 0.018f);
        midPath.cubicTo(W * 0.90f, horizonY + H * 0.002f, W * 0.98f, horizonY + H * 0.010f,
                W * 1.05f, horizonY + H * 0.030f);
        midPath.lineTo(W * 1.05f, H);
        midPath.lineTo(-W * 0.05f, H);
        midPath.close();

        // ---- Near hill / field
        nearPath.reset();
        nearPath.moveTo(-W * 0.05f, horizonY + H * 0.10f);
        nearPath.cubicTo(W * 0.12f, horizonY + H * 0.085f, W * 0.22f, horizonY + H * 0.065f,
                W * 0.36f, horizonY + H * 0.095f);
        nearPath.cubicTo(W * 0.52f, horizonY + H * 0.130f, W * 0.68f, horizonY + H * 0.150f,
                W * 0.82f, horizonY + H * 0.110f);
        nearPath.cubicTo(W * 0.92f, horizonY + H * 0.083f, W * 0.99f, horizonY + H * 0.090f,
                W * 1.05f, horizonY + H * 0.105f);
        nearPath.lineTo(W * 1.05f, H);
        nearPath.lineTo(-W * 0.05f, H);
        nearPath.close();

        // ---- Foreground dark banks
        forePath.reset();
        forePath.moveTo(-W * 0.05f, H * 1.02f);
        forePath.lineTo(-W * 0.05f, H * 0.890f);
        forePath.cubicTo(W * 0.08f, H * 0.875f, W * 0.16f, H * 0.885f, W * 0.25f, H * 0.915f);
        forePath.cubicTo(W * 0.36f, H * 0.950f, W * 0.46f, H * 0.975f, W * 0.54f, H * 0.972f);
        forePath.cubicTo(W * 0.64f, H * 0.965f, W * 0.73f, H * 0.930f, W * 0.83f, H * 0.900f);
        forePath.cubicTo(W * 0.91f, H * 0.878f, W * 0.98f, H * 0.875f, W * 1.05f, H * 0.890f);
        forePath.lineTo(W * 1.05f, H * 1.02f);
        forePath.close();

        // ---- Winter pines on the left midground
        pinesPath.reset();
        pinesSnowPath.reset();
        if (spec.pines) {
            float baseY = horizonY + H * 0.024f;
            addPine(W * 0.140f, baseY, H * 0.145f);
            addPine(W * 0.205f, baseY, H * 0.110f);
            addPine(W * 0.265f, baseY, H * 0.082f);
        }

        // ---- Seasonal tree on the right near hill
        treeX = W * 0.86f;
        treeBaseY = horizonY + H * 0.034f;
        treeHeight = H * 0.215f;
        canopyUnit = H * 0.0275f;
        canopyVisible = spec.mode.season != SplashMode.Season.WINTER;
        trunkPath.reset();
        trunkPath.moveTo(treeX - dp(1.5f), treeBaseY);
        trunkPath.cubicTo(treeX + dp(4f), treeBaseY - treeHeight * 0.28f,
                treeX - dp(5f), treeBaseY - treeHeight * 0.46f,
                treeX + dp(1f), treeBaseY - treeHeight * 0.68f);
        branchPath.reset();
        branchPath.moveTo(treeX - dp(1f), treeBaseY - treeHeight * 0.42f);
        branchPath.cubicTo(treeX - W * 0.035f, treeBaseY - treeHeight * 0.52f,
                treeX - W * 0.060f, treeBaseY - treeHeight * 0.60f,
                treeX - W * 0.085f, treeBaseY - treeHeight * 0.66f);
        branchPath.moveTo(treeX, treeBaseY - treeHeight * 0.50f);
        branchPath.cubicTo(treeX + W * 0.030f, treeBaseY - treeHeight * 0.58f,
                treeX + W * 0.055f, treeBaseY - treeHeight * 0.62f,
                treeX + W * 0.075f, treeBaseY - treeHeight * 0.68f);

        // Winter: a thin frost line sits on top of the bare branches.
        snowBranchPath.reset();
        snowBranchPath.moveTo(treeX - W * 0.022f, treeBaseY - treeHeight * 0.505f);
        snowBranchPath.cubicTo(treeX - W * 0.047f, treeBaseY - treeHeight * 0.578f,
                treeX - W * 0.068f, treeBaseY - treeHeight * 0.632f,
                treeX - W * 0.089f, treeBaseY - treeHeight * 0.675f);
        snowBranchPath.moveTo(treeX + W * 0.020f, treeBaseY - treeHeight * 0.562f);
        snowBranchPath.cubicTo(treeX + W * 0.042f, treeBaseY - treeHeight * 0.607f,
                treeX + W * 0.061f, treeBaseY - treeHeight * 0.650f,
                treeX + W * 0.079f, treeBaseY - treeHeight * 0.692f);

        for (int i = 0; i < canopyDx.length; i++) {
            canopyDx[i] = BLOB_DATA[i * 4] * canopyUnit;
            canopyDy[i] = BLOB_DATA[i * 4 + 1] * canopyUnit;
            canopyR[i] = BLOB_DATA[i * 4 + 2] * canopyUnit;
            canopyIdx[i] = (int) BLOB_DATA[i * 4 + 3];
        }

        rebuildClouds();
        rebuildStars(horizonY);
        rebuildParticles(horizonY);
    }

    private void addPine(float cx, float baseY, float height) {
        for (int i = 0; i < 3; i++) {
            float tierBase = baseY - height * 0.28f * i;
            float apexY = baseY - height * (0.60f + 0.20f * i);
            float halfW = height * (0.34f - 0.07f * i);
            pinesPath.moveTo(cx - halfW, tierBase);
            pinesPath.lineTo(cx, apexY);
            pinesPath.lineTo(cx + halfW, tierBase);
            pinesPath.close();
            float tierH = tierBase - apexY;
            float capBaseY = apexY + tierH * 0.34f;
            float capHalfW = halfW * 0.46f;
            pinesSnowPath.moveTo(cx, apexY);
            pinesSnowPath.lineTo(cx + capHalfW, capBaseY);
            pinesSnowPath.lineTo(cx + capHalfW * 0.45f, capBaseY - tierH * 0.05f);
            pinesSnowPath.lineTo(cx, capBaseY + tierH * 0.05f);
            pinesSnowPath.lineTo(cx - capHalfW * 0.45f, capBaseY - tierH * 0.05f);
            pinesSnowPath.lineTo(cx - capHalfW, capBaseY);
            pinesSnowPath.close();
        }
    }

    private void rebuildClouds() {
        cloudCount = spec.cloudCount;
        cloudX0 = new float[cloudCount];
        cloudY = new float[cloudCount];
        cloudScale = new float[cloudCount];
        cloudSpeed = new float[cloudCount];
        cloudAlpha = new float[cloudCount];
        Random rnd = new Random(17 + spec.mode.season.ordinal() * 31 + spec.mode.phase.ordinal() * 7);
        cloudBaseSize = Math.min(W, H) * 0.150f;
        for (int i = 0; i < cloudCount; i++) {
            cloudX0[i] = rnd.nextFloat();
            cloudY[i] = 0.085f + rnd.nextFloat() * 0.235f + H * spec.horizon * 0.0f;
            cloudScale[i] = 0.55f + rnd.nextFloat() * 0.55f;
            cloudSpeed[i] = (3.5f + rnd.nextFloat() * 6.5f) * density * spec.speedScale;
            cloudAlpha[i] = 0.40f + rnd.nextFloat() * 0.34f;
        }
    }

    private void rebuildStars(float horizonY) {
        starCount = spec.mode.phase == SplashMode.Phase.NIGHT ? spec.starCount : 0;
        if (starCount <= 0) {
            starX = starY = starR = starPhase = starSpeed = starBaseA = null;
            return;
        }
        starX = new float[starCount];
        starY = new float[starCount];
        starR = new float[starCount];
        starPhase = new float[starCount];
        starSpeed = new float[starCount];
        starBaseA = new float[starCount];
        Random rnd = new Random(101 + spec.mode.season.ordinal() * 13 + spec.mode.phase.ordinal() * 5);
        for (int i = 0; i < starCount; i++) {
            starX[i] = rnd.nextFloat() * W;
            starY[i] = (0.025f + rnd.nextFloat() * 0.64f) * horizonY;
            starR[i] = (0.55f + rnd.nextFloat() * 1.05f) * density * (rnd.nextFloat() < 0.12f ? 1.35f : 1f);
            starPhase[i] = rnd.nextFloat() * TAU;
            starSpeed[i] = 0.0007f + rnd.nextFloat() * 0.0016f;
            starBaseA[i] = 0.35f + rnd.nextFloat() * 0.60f;
        }
    }

    private void rebuildParticles(float horizonY) {
        pCount = spec.particleCount;
        pX0 = new float[pCount];
        pY0 = new float[pCount];
        pSize = new float[pCount];
        pSpeed = new float[pCount];
        pSway = new float[pCount];
        pSwayFreq = new float[pCount];
        pDrift = new float[pCount];
        pPhase = new float[pCount];
        pRot = new float[pCount];
        pRotSpeed = new float[pCount];
        pAlpha = new float[pCount];
        pBlink = new float[pCount];
        pColor = new int[pCount];
        Random rnd = new Random(503 + spec.mode.season.ordinal() * 47 + spec.mode.phase.ordinal() * 11);
        float scale = spec.particleSizeScale;
        if (spec.particles == SplashScene.ParticleKind.FIREFLIES) {
            for (int i = 0; i < pCount; i++) {
                pX0[i] = 0.08f + rnd.nextFloat() * 0.84f;
                pY0[i] = 0.40f + rnd.nextFloat() * 0.46f;
                pSize[i] = (1.6f + rnd.nextFloat() * 1.1f) * density * scale;
                pSway[i] = (18f + rnd.nextFloat() * 32f) * density;
                pSwayFreq[i] = 0.00022f + rnd.nextFloat() * 0.00028f;
                pBlink[i] = 0.0011f + rnd.nextFloat() * 0.0012f;
                pPhase[i] = rnd.nextFloat() * TAU;
                pAlpha[i] = 0.55f + rnd.nextFloat() * 0.45f;
                pColor[i] = i % 3;
            }
            return;
        }
        SplashScene.ParticleKind kind = spec.particles;
        for (int i = 0; i < pCount; i++) {
            pX0[i] = rnd.nextFloat() * 1.12f - 0.06f;
            pY0[i] = rnd.nextFloat();
            pPhase[i] = rnd.nextFloat() * TAU;
            pColor[i] = i % 3;
            if (kind == SplashScene.ParticleKind.SNOW) {
                pSpeed[i] = (18f + rnd.nextFloat() * 26f) * density * spec.speedScale;
                pSway[i] = (4f + rnd.nextFloat() * 10f) * density;
                pSwayFreq[i] = 0.0006f + rnd.nextFloat() * 0.0008f;
                pDrift[i] = (-4f + rnd.nextFloat() * 10f) * density;
                pSize[i] = (1.15f + rnd.nextFloat() * 2.15f) * density * scale;
                pRotSpeed[i] = 0f;
                pAlpha[i] = 0.40f + rnd.nextFloat() * 0.50f;
            } else if (kind == SplashScene.ParticleKind.PETALS) {
                pSpeed[i] = (16f + rnd.nextFloat() * 18f) * density * spec.speedScale;
                pSway[i] = (14f + rnd.nextFloat() * 24f) * density;
                pSwayFreq[i] = 0.0008f + rnd.nextFloat() * 0.0010f;
                pDrift[i] = (6f + rnd.nextFloat() * 14f) * density;
                pSize[i] = (3.0f + rnd.nextFloat() * 2.2f) * density * scale;
                pRot[i] = rnd.nextFloat() * 360f;
                pRotSpeed[i] = 20f + rnd.nextFloat() * 35f;
                pAlpha[i] = (spec.mode.isDay() ? 0.60f : 0.42f) + rnd.nextFloat() * 0.30f;
            } else { // LEAVES (summer green / autumn golden)
                pSpeed[i] = (15f + rnd.nextFloat() * 20f) * density * spec.speedScale;
                pSway[i] = (12f + rnd.nextFloat() * 22f) * density;
                pSwayFreq[i] = 0.0007f + rnd.nextFloat() * 0.0009f;
                pDrift[i] = (4f + rnd.nextFloat() * 12f) * density;
                pSize[i] = (3.4f + rnd.nextFloat() * 2.4f) * density * scale;
                pRot[i] = rnd.nextFloat() * 360f;
                pRotSpeed[i] = 25f + rnd.nextFloat() * 45f;
                pAlpha[i] = (spec.mode.isDay() ? 0.62f : 0.44f) + rnd.nextFloat() * 0.28f;
            }
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (W <= 0 || H <= 0) return;
        long elapsed = elapsedMs();
        float tMs = elapsed;
        float tSec = elapsed / 1000f;
        boolean still = reducedMotion;
        float farDx = still ? 0f : (float) Math.sin(tMs * 0.000045f) * dp(5f);
        float midDx = still ? 0f : (float) Math.sin(tMs * 0.000060f + 0.8f) * dp(8f);
        float nearDx = still ? 0f : (float) Math.sin(tMs * 0.000080f + 1.7f) * dp(11f);
        float foreDx = still ? 0f : (float) Math.sin(tMs * 0.000110f + 2.4f) * dp(15f);
        float horizonY = H * spec.horizon;

        canvas.drawRect(0f, 0f, W, horizonY, skyPaint);
        canvas.drawRect(0f, horizonY - H * 0.24f, W, horizonY + H * 0.025f, hazePaint);
        drawStars(canvas, tMs);
        drawBody(canvas, tMs, still);
        drawClouds(canvas, tMs, tSec);

        // Far ridge
        canvas.save();
        canvas.translate(farDx, 0f);
        canvas.drawPath(farPath, farPaint);
        if (spec.snowCaps) {
            snowCapPaint.setColor(spec.snowCapColor);
            snowCapPaint.setAlpha(185);
            canvas.drawPath(mountainSnowPath, snowCapPaint);
        }
        canvas.restore();

        // Mid hills + winter pines
        canvas.save();
        canvas.translate(midDx, 0f);
        canvas.drawPath(midPath, midPaint);
        if (spec.pines) {
            canvas.drawPath(pinesPath, pinePaint);
            snowCapPaint.setColor(spec.snowCapColor);
            snowCapPaint.setAlpha(190);
            canvas.drawPath(pinesSnowPath, snowCapPaint);
        }
        canvas.restore();

        // Near hill
        canvas.save();
        canvas.translate(nearDx, 0f);
        canvas.drawPath(nearPath, nearPaint);
        canvas.restore();

        // Seasonal tree
        drawTree(canvas, tMs, still, nearDx);

        // Atmospheric particles (behind foreground banks, in front of hills)
        drawParticles(canvas, tMs, tSec);

        // Foreground silhouette
        canvas.save();
        canvas.translate(foreDx, 0f);
        canvas.drawPath(forePath, forePaint);
        canvas.restore();

        // Bottom fade anchors the scene into the app background (#141018 family)
        canvas.drawRect(0f, H * 0.78f, W, H, bottomFadePaint);
    }

    private void drawStars(Canvas canvas, float tMs) {
        if (starCount <= 0 || starX == null) return;
        starPaint.setColor(spec.starColor);
        for (int i = 0; i < starCount; i++) {
            float tw = 0.55f + 0.45f * (float) Math.sin(tMs * starSpeed[i] + starPhase[i]);
            int a = (int) (255f * starBaseA[i] * tw);
            if (a < 0) a = 0; else if (a > 255) a = 255;
            starPaint.setAlpha(a);
            canvas.drawCircle(starX[i], starY[i], starR[i], starPaint);
        }
    }

    private void drawBody(Canvas canvas, float tMs, boolean still) {
        float bodyDy = still ? 0f : (float) Math.sin(tMs * 0.00032f + 0.4f) * dp(2.5f);
        canvas.save();
        canvas.translate(0f, bodyDy);
        float pulse = still ? 0.95f : (0.90f + 0.10f * (float) Math.sin(tMs * 0.0006f));
        int haloA = (int) (255f * pulse);
        if (haloA < 0) haloA = 0; else if (haloA > 255) haloA = 255;
        bodyHaloPaint.setAlpha(haloA);
        canvas.drawCircle(bodyBaseX, bodyBaseY, bodyHaloRadius, bodyHaloPaint);
        bodyPaint.setColor(spec.bodyColor);
        canvas.drawCircle(bodyBaseX, bodyBaseY, bodyDiscRadius, bodyPaint);
        bodyCorePaint.setColor(spec.bodyCoreColor);
        canvas.drawCircle(bodyBaseX - bodyDiscRadius * 0.28f, bodyBaseY - bodyDiscRadius * 0.28f,
                bodyDiscRadius * 0.55f, bodyCorePaint);
        if (spec.mode.phase == SplashMode.Phase.NIGHT) {
            bodyCorePaint.setColor(0x1A141018);
            canvas.drawCircle(bodyBaseX + bodyDiscRadius * 0.30f, bodyBaseY + bodyDiscRadius * 0.18f,
                    bodyDiscRadius * 0.16f, bodyCorePaint);
            canvas.drawCircle(bodyBaseX - bodyDiscRadius * 0.25f, bodyBaseY + bodyDiscRadius * 0.35f,
                    bodyDiscRadius * 0.11f, bodyCorePaint);
            canvas.drawCircle(bodyBaseX + bodyDiscRadius * 0.05f, bodyBaseY - bodyDiscRadius * 0.38f,
                    bodyDiscRadius * 0.09f, bodyCorePaint);
        }
        canvas.restore();
    }

    private void drawClouds(Canvas canvas, float tMs, float tSec) {
        for (int i = 0; i < cloudCount; i++) {
            float size = cloudBaseSize * cloudScale[i];
            float span = W + size * 4.4f;
            float x = wrap(cloudX0[i] * span + tSec * cloudSpeed[i], span) - size * 2.2f;
            float y = cloudY[i] * H;
            int baseAlpha = (spec.cloudColor >>> 24) & 0xFF;
            int a = (int) (baseAlpha * cloudAlpha[i]);
            cloudPaint.setColor(spec.cloudColor);
            drawCloudOval(canvas, x - size * 0.95f, y + size * 0.06f, size * 0.84f, size * 0.36f, a);
            drawCloudOval(canvas, x - size * 0.28f, y - size * 0.10f, size * 0.98f, size * 0.52f, a);
            drawCloudOval(canvas, x + size * 0.42f, y + size * 0.02f, size * 0.82f, size * 0.40f, a);
            drawCloudOval(canvas, x - size * 0.05f, y + size * 0.12f, size * 1.42f, size * 0.34f, a);
        }
    }

    private void drawCloudOval(Canvas canvas, float left, float top, float width, float height, int alpha) {
        cloudPaint.setAlpha(alpha);
        rect.set(left, top, left + width, top + height);
        canvas.drawOval(rect, cloudPaint);
    }

    private void drawTree(Canvas canvas, float tMs, boolean still, float nearDx) {
        float sway = still ? 0f : (float) Math.sin(tMs * 0.00075f + 0.6f) * dp(1.4f);
        canvas.save();
        canvas.translate(nearDx, 0f);
        trunkPaint.setColor(spec.trunkColor);
        canvas.drawPath(trunkPath, trunkPaint);
        branchPaint.setColor(spec.trunkColor);
        canvas.drawPath(branchPath, branchPaint);
        float cx = treeX;
        float cy = treeBaseY - treeHeight * 0.78f;
        if (canopyVisible) {
            canvas.save();
            canvas.translate(sway, 0f);
            for (int i = 0; i < canopyDx.length; i++) {
                Paint p = canopyPaint(canopyIdx[i]);
                canvas.drawCircle(cx + canopyDx[i], cy + canopyDy[i], canopyR[i], p);
            }
            canvas.restore();
        } else {
            canvas.save();
            canvas.translate(sway * 0.6f, 0f);
            snowBranchPaint.setColor(spec.snowCapColor);
            snowBranchPaint.setAlpha(205);
            canvas.drawPath(snowBranchPath, snowBranchPaint);
            canvas.restore();
        }
        canvas.restore();
    }

    private static int clampAlpha(float value) {
        int a = (int) value;
        return a < 0 ? 0 : (a > 255 ? 255 : a);
    }

    private void drawParticles(Canvas canvas, float tMs, float tSec) {
        if (pCount <= 0 || pX0 == null) return;

        if (spec.particles == SplashScene.ParticleKind.FIREFLIES) {
            for (int i = 0; i < pCount; i++) {
                float ang = tMs * pSwayFreq[i] + pPhase[i];
                float x = W * pX0[i] + (float) Math.sin(ang) * pSway[i]
                        + (float) Math.sin(ang * 0.37f + 1.3f) * pSway[i] * 0.55f;
                float y = H * pY0[i] + (float) Math.cos(ang * 0.83f + 0.5f) * pSway[i] * 0.52f;
                float glow = 0.5f + 0.5f * (float) Math.sin(tMs * pBlink[i] + pPhase[i]);
                float level = 0.15f + 0.85f * glow * glow;
                int alpha = clampAlpha(255f * pAlpha[i] * level);

                // Soft falloff built from three stacked translucent discs:
                // no per-frame RadialGradient or Matrix allocation needed.
                fireflyPaint.setColor(spec.fireflyGlowColor);
                fireflyPaint.setAlpha(clampAlpha(alpha * 0.11f));
                canvas.drawCircle(x, y, pSize[i] * 5.1f, fireflyPaint);
                fireflyPaint.setAlpha(clampAlpha(alpha * 0.19f));
                canvas.drawCircle(x, y, pSize[i] * 3.3f, fireflyPaint);
                fireflyPaint.setAlpha(clampAlpha(alpha * 0.34f));
                canvas.drawCircle(x, y, pSize[i] * 1.9f, fireflyPaint);

                Paint core = particlePaint(pColor[i]);
                core.setColor(pColor[i] == 0 ? spec.particleColorA
                        : (pColor[i] == 1 ? spec.particleColorB : spec.particleColorC));
                core.setAlpha(clampAlpha(alpha + 40f));
                canvas.drawCircle(x, y, pSize[i] * 0.9f, core);
            }
            return;
        }

        boolean snow = spec.particles == SplashScene.ParticleKind.SNOW;
        boolean petal = spec.particles == SplashScene.ParticleKind.PETALS;
        boolean leaves = spec.particles == SplashScene.ParticleKind.LEAVES;
        float margin = dp(28f);
        float spanX = W + margin * 2f;
        float spanY = H + margin * 2f;
        for (int i = 0; i < pCount; i++) {
            float y = wrap(pY0[i] * spanY + pSpeed[i] * tSec, spanY) - margin;
            float sway = (float) Math.sin(tMs * pSwayFreq[i] + pPhase[i]) * pSway[i];
            float x = wrap(pX0[i] * spanX + pDrift[i] * tSec + sway, spanX) - margin;
            float twinkle = 0.86f + 0.14f * (float) Math.sin(tMs * 0.0011f + pPhase[i]);
            int alpha = clampAlpha(255f * pAlpha[i] * twinkle);
            Paint pp = particlePaint(pColor[i]);

            if (snow) {
                pp.setColor(pColor[i] == 0 ? spec.particleColorA
                        : (pColor[i] == 1 ? spec.particleColorB : spec.particleColorC));
                pp.setAlpha(alpha);
                canvas.drawCircle(x, y, pSize[i], pp);
            } else {
                canvas.save();
                canvas.translate(x, y);
                canvas.rotate(pRot[i] + pRotSpeed[i] * tSec);
                float sx = pSize[i];
                float sy = pSize[i] * (petal ? 0.72f : (leaves ? 0.60f : 0.58f));
                canvas.scale(sx, sy);
                pp.setColor(pColor[i] == 0 ? spec.particleColorA
                        : (pColor[i] == 1 ? spec.particleColorB : spec.particleColorC));
                pp.setAlpha(alpha);
                canvas.drawPath(leafPath, pp);
                canvas.restore();
            }
        }
    }
}
