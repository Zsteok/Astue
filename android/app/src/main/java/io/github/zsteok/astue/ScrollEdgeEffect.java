package io.github.zsteok.astue;

import android.annotation.TargetApi;
import android.graphics.BlendMode;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RecordingCanvas;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.os.Build;

/** Blends the content at each scroll edge without filtering the full scroll surface. */
final class ScrollEdgeEffect {
    interface Content { void draw(Canvas canvas); }

    private final int topDepth, bottomDepth;
    private final EdgeBlur optics;
    private final Content content;

    ScrollEdgeEffect(AstueLook look, int surface, Content content) {
        topDepth = look.dp(48);
        bottomDepth = look.dp(36);
        optics = Build.VERSION.SDK_INT >= 31 ? new EdgeBlur(look.dp(5), look.dp(4), surface) : null;
        this.content = content;
    }

    boolean requiresNativeFade(Canvas canvas) {
        return optics == null || !canvas.isHardwareAccelerated();
    }

    void draw(Canvas canvas, int left, int top, int right, int bottom, int above, int below) {
        if (requiresNativeFade(canvas)) return;
        int available = (bottom - top) / 4;
        int topHeight = Math.min(topDepth, available);
        int bottomHeight = Math.min(bottomDepth, available);
        int width = right - left;
        if (available < 2 || width < 2) return;
        drawEdge(canvas, optics.top, left, top, width, topHeight, amount(above, topHeight));
        drawEdge(canvas, optics.bottom, left, bottom - bottomHeight, width, bottomHeight, amount(below, bottomHeight));
    }

    private static float amount(int distance, int depth) {
        return Math.max(0f, Math.min(1f, (distance - 1f) / Math.max(1f, depth * .67f)));
    }

    @TargetApi(31)
    private void drawEdge(Canvas canvas, Strip strip, int left, int top, int width, int height, float amount) {
        if (amount == 0f) return;
        RecordingCanvas recording = strip.begin(left, top, width, height);
        try {
            content.draw(recording);
        } finally {
            strip.node.endRecording();
        }
        strip.draw(canvas, left, top, amount);
    }

    @TargetApi(31)
    private static final class EdgeBlur {
        private final Strip top, bottom;

        EdgeBlur(int topRadius, int bottomRadius, int surface) {
            top = new Strip(topRadius, surface, true);
            bottom = new Strip(bottomRadius, surface, false);
        }
    }

    @TargetApi(31)
    private static final class Strip {
        private final RenderNode node = new RenderNode("Glass scroll edge");
        private final Paint veil = new Paint(Paint.ANTI_ALIAS_FLAG), mask = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int inset, surface;
        private final boolean topEdge;
        private int width, height;

        Strip(int radius, int surface, boolean topEdge) {
            inset = radius * 2;
            this.surface = surface & 0x00ffffff;
            this.topEdge = topEdge;
            node.setRenderEffect(RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP));
            mask.setBlendMode(BlendMode.DST_IN);
        }

        RecordingCanvas begin(int left, int top, int width, int height) {
            if (this.width != width || this.height != height) {
                this.width = width;
                this.height = height;
                node.setPosition(-inset, -inset, width + inset, height + inset);
                int outside = topEdge ? 0 : height, inside = topEdge ? height : 0;
                veil.setShader(new LinearGradient(0, outside, 0, inside,
                        topEdge
                                ? new int[]{surface | 0xfd000000, surface | 0xe7000000, surface | 0x99000000,
                                surface | 0x43000000, surface | 0x11000000, surface}
                                : new int[]{surface | 0xe9000000, surface | 0x78000000, surface},
                        topEdge ? new float[]{0f, .15f, .38f, .62f, .84f, 1f}
                                : new float[]{0f, .30f, 1f}, Shader.TileMode.CLAMP));
                mask.setShader(new LinearGradient(0, outside, 0, inside,
                        topEdge ? new int[]{0x26ffffff, 0xa4ffffff, 0x75ffffff, 0x24ffffff, 0x00ffffff}
                                : new int[]{0x32ffffff, 0xa6ffffff, 0x00ffffff},
                        topEdge ? new float[]{0f, .28f, .50f, .76f, 1f}
                                : new float[]{0f, .25f, 1f}, Shader.TileMode.CLAMP));
            }
            RecordingCanvas recording = node.beginRecording(width + 2 * inset, height + 2 * inset);
            recording.translate(inset - left, inset - top);
            return recording;
        }

        void draw(Canvas canvas, int left, int top, float amount) {
            canvas.save();
            canvas.translate(left, top);
            canvas.clipRect(0, 0, width, height);
            veil.setAlpha(Math.round(amount * 255));
            canvas.drawRect(0, 0, width, height, veil);
            canvas.saveLayer(0, 0, width, height, null);
            canvas.drawRenderNode(node);
            mask.setAlpha(Math.round(amount * 255));
            canvas.drawRect(0, 0, width, height, mask);
            canvas.restore();
            canvas.restore();
        }
    }
}
