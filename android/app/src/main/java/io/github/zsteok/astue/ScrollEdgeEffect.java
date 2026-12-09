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

    private final int depth;
    private final EdgeBlur optics;
    private final Content content;

    ScrollEdgeEffect(AstueLook look, int surface, Content content) {
        depth = look.dp(36);
        optics = Build.VERSION.SDK_INT >= 31 ? new EdgeBlur(look.dp(4), surface) : null;
        this.content = content;
    }

    boolean requiresNativeFade(Canvas canvas) {
        return optics == null || !canvas.isHardwareAccelerated();
    }

    void draw(Canvas canvas, int left, int top, int right, int bottom, int above, int below) {
        if (requiresNativeFade(canvas)) return;
        int height = Math.min(depth, (bottom - top) / 4);
        int width = right - left;
        if (height < 2 || width < 2) return;
        drawEdge(canvas, optics.top, left, top, width, height, amount(above, height));
        drawEdge(canvas, optics.bottom, left, bottom - height, width, height, amount(below, height));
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

        EdgeBlur(int radius, int surface) {
            RenderEffect blur = RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP);
            top = new Strip(blur, radius * 2, surface, true);
            bottom = new Strip(blur, radius * 2, surface, false);
        }
    }

    @TargetApi(31)
    private static final class Strip {
        private final RenderNode node = new RenderNode("Glass scroll edge");
        private final Paint veil = new Paint(Paint.ANTI_ALIAS_FLAG), mask = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int inset, surface;
        private final boolean topEdge;
        private int width, height;

        Strip(RenderEffect blur, int inset, int surface, boolean topEdge) {
            this.inset = inset;
            this.surface = surface & 0x00ffffff;
            this.topEdge = topEdge;
            node.setRenderEffect(blur);
            mask.setBlendMode(BlendMode.DST_IN);
        }

        RecordingCanvas begin(int left, int top, int width, int height) {
            if (this.width != width || this.height != height) {
                this.width = width;
                this.height = height;
                node.setPosition(-inset, -inset, width + inset, height + inset);
                int outside = topEdge ? 0 : height, inside = topEdge ? height : 0;
                veil.setShader(new LinearGradient(0, outside, 0, inside,
                        new int[]{surface | 0xe9000000, surface | 0x78000000, surface},
                        new float[]{0f, .30f, 1f}, Shader.TileMode.CLAMP));
                mask.setShader(new LinearGradient(0, outside, 0, inside,
                        new int[]{0x32ffffff, 0xa6ffffff, 0x00ffffff},
                        new float[]{0f, .25f, 1f}, Shader.TileMode.CLAMP));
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
