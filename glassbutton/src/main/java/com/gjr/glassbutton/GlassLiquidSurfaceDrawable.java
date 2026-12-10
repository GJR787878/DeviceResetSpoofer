package com.gjr.glassbutton;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.View;

/**
 * 液态玻璃底板 Drawable（GlassLiquidNavBar 专用）。
 *
 * <p>真正的液态玻璃不是「画得很像的渐变」，而是<b>把背后的内容模糊后透出来</b>。
 * 原版那种随内容变化的亮灰底、透出内容颜色的小色块、边缘一圈被挤亮的亮边，
 * 全部来自背景采样。所以这里提供两条渲染路径：</p>
 *
 * <ul>
 *   <li><b>采样路径</b>（API 31+，且宿主通过 {@link GlassLiquidNavBar#setBackdropSource(View)}
 *       指定了背后的内容容器）：把内容画进 {@link RenderNode}，套上
 *       「提饱和 + 高斯模糊」的 {@link RenderEffect}，按胶囊形状裁切绘制，
 *       再叠玻璃色、顶部高光、底部内阴影；</li>
 *   <li><b>兜底路径</b>（低版本 / 未指定内容容器）：分层渐变玻璃，观感接近但不会随内容变化。</li>
 * </ul>
 *
 * <p>不使用 setBackgroundBlurRadius()（会闪退），也不截屏；采样只覆盖导航栏自身大小的区域。</p>
 */
public class GlassLiquidSurfaceDrawable extends Drawable {

    /** 导航栏底板 */
    public static final int STYLE_SURFACE = 0;
    /** 选中指示器 */
    public static final int STYLE_INDICATOR = 1;

    private final Paint mFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mTintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mGlintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mShadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mEdgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mCapPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Path mPath = new Path();
    private final RectF mRect = new RectF();

    private float mRadiusPx;
    private int mStyle = STYLE_SURFACE;
    private boolean mVertical = false;
    /** 1 = 通透玻璃（默认），0 = 接近不透明的实心底板。 */
    private float mTranslucency = 1f;
    private int mColorOuter = 0xF06A6A72;
    private int mColorInner = 0x882C2C2E;
    private int mAccent = 0xFF0A84FF;

    // ---- 背景采样（API 31+） ----
    private View mHost;
    private View mSource;
    private float mBlurDp = 18f;
    private float mSaturation = 1.5f;
    private int mTintColor = 0x59FFFFFF;
    private RenderNode mNode;
    private RenderEffect mEffect;
    private float mEffectBlurPx = -1f;
    private float mEffectSaturation = -1f;

    // ---- 折射着色器（AGSL，API 33+） ----
    private boolean mLensEnabled = true;
    private float mRefractionHeightDp = 24f;
    private float mRefractionAmountDp = 24f;
    private float mChromaticAberration = 0f;
    private boolean mDepthEffect = false;
    private GlassLensShader mLens;
    private float mLensChroma = -1f;
    private RenderNode mLensNode;
    private RenderEffect mLensEffect;

    public GlassLiquidSurfaceDrawable(float radiusPx) {
        this(radiusPx, STYLE_SURFACE);
    }

    public GlassLiquidSurfaceDrawable(float radiusPx, int style) {
        mRadiusPx = radiusPx;
        mStyle = style;
        mRingPaint.setStyle(Paint.Style.STROKE);
        mEdgePaint.setStyle(Paint.Style.STROKE);
        mGlowPaint.setStyle(Paint.Style.STROKE);
    }

    // ==================== 配置 ====================

    public void setRadiusPx(float radiusPx) {
        if (mRadiusPx != radiusPx) {
            mRadiusPx = radiusPx;
            invalidateSelf();
        }
    }

    public void setVertical(boolean vertical) {
        if (mVertical != vertical) {
            mVertical = vertical;
            invalidateSelf();
        }
    }

    public void setTranslucency(float translucency) {
        float t = Math.max(0f, Math.min(1f, translucency));
        if (mTranslucency != t) {
            mTranslucency = t;
            invalidateSelf();
        }
    }

    public float getTranslucency() {
        return mTranslucency;
    }

    public void setGradientColors(int outer, int inner) {
        mColorOuter = outer;
        mColorInner = inner;
        invalidateSelf();
    }

    public void setAccentColor(int accent) {
        mAccent = accent;
        invalidateSelf();
    }

    public void setIndicatorStyle(boolean indicator) {
        mStyle = indicator ? STYLE_INDICATOR : STYLE_SURFACE;
        invalidateSelf();
    }

    /** 采样窗口：宿主导航栏（换算坐标用）与背后的内容容器。传 null 关闭采样。 */
    public void setBackdrop(View host, View source) {
        mHost = host;
        mSource = source;
        invalidateSelf();
    }

    /** 模糊半径（dp），默认 18dp；越大越「毛玻璃」。 */
    public void setBlurDp(float blurDp) {
        mBlurDp = Math.max(0f, blurDp);
        mEffect = null;
        invalidateSelf();
    }

    /** 饱和度增益，默认 1.5，对应原实现的 vibrancy。 */
    public void setSaturation(float saturation) {
        mSaturation = saturation;
        mEffect = null;
        invalidateSelf();
    }

    /** 关闭/开启边缘折射（默认开启，API 33+ 生效）。 */
    public void setLensEnabled(boolean enabled) {
        mLensEnabled = enabled;
        invalidateSelf();
    }

    /**
     * 边缘折射参数，对应原版 lens(refractionHeight, refractionAmount, depthEffect, chromaticAberration)。
     *
     * @param heightDp 折射影响高度（越大边缘越厚）
     * @param amountDp 折射位移量（越大弯折越强）
     * @param depth    是否叠加向心深度折射
     * @param chroma   色散强度，>0 时边缘出现彩虹色边
     */
    public void setRefraction(float heightDp, float amountDp, boolean depth, float chroma) {
        mRefractionHeightDp = heightDp;
        mRefractionAmountDp = amountDp;
        mDepthEffect = depth;
        mChromaticAberration = Math.max(0f, chroma);
        invalidateSelf();
    }

    /** 玻璃色覆盖层（ARGB），默认 35% 白。 */
    public void setTintColor(int tintColor) {
        mTintColor = tintColor;
        invalidateSelf();
    }

    // ==================== 绘制 ====================

    @Override
    public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        if (bounds.isEmpty()) return;
        mRect.set(bounds);

        mPath.reset();
        float radius = Math.min(mRadiusPx, Math.min(mRect.width(), mRect.height()) / 2f);
        mPath.addRoundRect(mRect, radius, radius, Path.Direction.CW);

        boolean sampled = drawBackdrop(canvas);
        if (sampled) {
            int save = canvas.save();
            canvas.clipPath(mPath);
            mTintPaint.setShader(null);
            mTintPaint.setColor(mStyle == STYLE_INDICATOR
                    ? withAlpha(0xFFFFFFFF, 0.10f)   // 指示器：只压 10% 白，保持透镜通透
                    : applyTintAlpha(mTintColor));
            canvas.drawRect(mRect, mTintPaint);
            drawTopGlint(canvas);
            drawInnerShadow(canvas);
            canvas.restoreToCount(save);
        } else {
            int save = canvas.save();
            canvas.clipPath(mPath);
            drawGradientFill(canvas);
            if (mStyle == STYLE_INDICATOR) {
                drawAccentLayer(canvas);
            }
            drawTopGlint(canvas);
            drawInnerShadow(canvas);
            drawSideCaps(canvas);
            canvas.restoreToCount(save);
        }

        drawRing(canvas, radius);
    }

    /**
     * 采样背后内容：把源视图画进 RenderNode → 提饱和 + 模糊 → 按胶囊裁切。
     *
     * @return true 表示已绘制，调用方不要再画渐变兜底
     */
    private boolean drawBackdrop(Canvas canvas) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false;
        if (mHost == null || mSource == null) return false;
        if (!mHost.isShown() || !mSource.isShown()) return false;
        int width = getBounds().width();
        int height = getBounds().height();
        if (width <= 0 || height <= 0) return false;
        try {
            if (mNode == null) {
                mNode = new RenderNode("glass-plate");
            }
            mNode.setPosition(0, 0, width, height);

            int[] hostLocation = new int[2];
            int[] sourceLocation = new int[2];
            mHost.getLocationInWindow(hostLocation);
            mSource.getLocationInWindow(sourceLocation);
            float dx = sourceLocation[0] - hostLocation[0] - getBounds().left;
            float dy = sourceLocation[1] - hostLocation[1] - getBounds().top;

            android.graphics.RecordingCanvas record = mNode.beginRecording(width, height);
            record.translate(-dx, -dy);
            mSource.draw(record);
            mNode.endRecording();
            mNode.setRenderEffect(buildEffect());

            RenderNode output = mLensEnabled
                    ? applyLens(width, height)
                    : null;
            if (output == null) output = mNode;

            int save = canvas.save();
            canvas.clipPath(mPath);
            canvas.drawRenderNode(output);
            canvas.restoreToCount(save);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 在模糊结果上再套一层 AGSL 折射：把「模糊节点」录进第二张 RenderNode，
     * 用圆角矩形折射着色器采样，得到被压弯的透镜边缘（原版镜头感的来源）。
     *
     * @return 带折射效果的第二张节点；当前系统不支持时返回 null
     */
    private RenderNode applyLens(int width, int height) {
        if (!GlassLensShader.isSupported()) return null;
        if (mLens == null || mLensChroma != mChromaticAberration) {
            mLens = GlassLensShader.create(mChromaticAberration);
            mLensChroma = mChromaticAberration;
            mLensEffect = null;
            if (mLens == null) return null;
        }
        float density = mHost.getResources().getDisplayMetrics().density;
        float radius = Math.min(mRadiusPx, Math.min(width, height) / 2f);
        if (mLensNode == null) mLensNode = new RenderNode("glass-lens");
        mLensNode.setPosition(0, 0, width, height);
        android.graphics.RecordingCanvas record = mLensNode.beginRecording(width, height);
        record.drawRenderNode(mNode);
        mLensNode.endRecording();
        mLens.setUniforms(width, height, radius,
                Math.max(0.001f, mRefractionHeightDp * density),
                mRefractionAmountDp * density,
                mDepthEffect, mChromaticAberration);
        if (mLensEffect == null) mLensEffect = mLens.createEffect();
        mLensNode.setRenderEffect(mLensEffect);
        return mLensNode;
    }

    private RenderEffect buildEffect() {
        float density = mHost.getResources().getDisplayMetrics().density;
        float blurPx = Math.max(0.1f, mBlurDp * density);
        if (mEffect == null || blurPx != mEffectBlurPx || mSaturation != mEffectSaturation) {
            ColorMatrix matrix = new ColorMatrix();
            matrix.setSaturation(mSaturation);
            RenderEffect color = RenderEffect.createColorFilterEffect(new ColorMatrixColorFilter(matrix));
            mEffect = RenderEffect.createBlurEffect(blurPx, blurPx, color, Shader.TileMode.CLAMP);
            mEffectBlurPx = blurPx;
            mEffectSaturation = mSaturation;
        }
        return mEffect;
    }

    /** 兜底：双色渐变玻璃底。 */
    private void drawGradientFill(Canvas canvas) {
        boolean indicator = mStyle == STYLE_INDICATOR;
        int outer = indicator ? 0x2EFFFFFF : stretchAlpha(mColorOuter, mTranslucency, 0.92f);
        int inner = indicator ? 0x12FFFFFF : stretchAlpha(mColorInner, mTranslucency, 0.72f);
        mFillPaint.setShader(gradient(outer, inner));
        canvas.drawRect(mRect, mFillPaint);
    }

    /** 指示器的主题色薄层（采样路径下不用，保留给兜底）。 */
    private void drawAccentLayer(Canvas canvas) {
        mTintPaint.setShader(new LinearGradient(
                0, mRect.top, 0, mRect.bottom,
                withAlpha(mAccent, 0.16f), withAlpha(mAccent, 0.04f),
                Shader.TileMode.CLAMP));
        canvas.drawRect(mRect, mTintPaint);
    }

    /** 顶部受光：指示器亮得多，形成「凸起透镜」的顶面反光。 */
    private void drawTopGlint(Canvas canvas) {
        float height = mRect.height() * (mStyle == STYLE_INDICATOR ? 0.65f : 0.46f);
        int top = mStyle == STYLE_INDICATOR ? 0x99FFFFFF : 0x40FFFFFF;
        mGlintPaint.setShader(new LinearGradient(
                0, mRect.top, 0, mRect.top + height,
                top, 0x00FFFFFF, Shader.TileMode.CLAMP));
        canvas.drawRect(mRect.left, mRect.top, mRect.right, mRect.top + height, mGlintPaint);
    }

    /** 底部内阴影：玻璃厚度。 */
    private void drawInnerShadow(Canvas canvas) {
        float height = mRect.height() * 0.52f;
        int bottom = mStyle == STYLE_INDICATOR ? 0x38000000 : 0x4A000000;
        mShadowPaint.setShader(new LinearGradient(
                0, mRect.bottom - height, 0, mRect.bottom,
                0x00000000, bottom, Shader.TileMode.CLAMP));
        canvas.drawRect(mRect.left, mRect.bottom - height, mRect.right, mRect.bottom, mShadowPaint);
    }

    /** 两端镜面收口。 */
    private void drawSideCaps(Canvas canvas) {
        float cap = Math.min(mRect.width(), mRect.height()) * 0.5f;
        if (mVertical) {
            mCapPaint.setShader(new LinearGradient(
                    0, mRect.top, 0, mRect.top + cap,
                    0x1F000000, 0x00000000, Shader.TileMode.CLAMP));
            canvas.drawRect(mRect.left, mRect.top, mRect.right, mRect.top + cap, mCapPaint);
            mCapPaint.setShader(new LinearGradient(
                    0, mRect.bottom, 0, mRect.bottom - cap,
                    0x1F000000, 0x00000000, Shader.TileMode.CLAMP));
            canvas.drawRect(mRect.left, mRect.bottom - cap, mRect.right, mRect.bottom, mCapPaint);
            return;
        }
        mCapPaint.setShader(new LinearGradient(
                mRect.left, 0, mRect.left + cap, 0,
                0x1F000000, 0x00000000, Shader.TileMode.CLAMP));
        canvas.drawRect(mRect.left, mRect.top, mRect.left + cap, mRect.bottom, mCapPaint);
        mCapPaint.setShader(new LinearGradient(
                mRect.right, 0, mRect.right - cap, 0,
                0x1F000000, 0x00000000, Shader.TileMode.CLAMP));
        canvas.drawRect(mRect.right - cap, mRect.top, mRect.right, mRect.bottom, mCapPaint);
    }

    /** 边缘环：斜向高光（上左亮、下右暗）。液态玻璃最显眼的一圈亮边。 */
    private void drawRing(Canvas canvas, float radius) {
        boolean indicator = mStyle == STYLE_INDICATOR;
        float stroke = Math.max(1.4f, mRect.height() * (indicator ? 0.02f : 0.013f));
        float half = stroke / 2f;

        if (indicator) {
            // 外发光：让指示器像一块浮在玻璃上的凸透镜
            mGlowPaint.setStrokeWidth(stroke * 3.4f);
            mGlowPaint.setShader(new LinearGradient(
                    mRect.left, mRect.top, mRect.right, mRect.bottom,
                    0x59FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
            canvas.drawPath(mPath, mGlowPaint);
        }

        mRingPaint.setStrokeWidth(stroke);
        mRingPaint.setShader(new LinearGradient(
                mRect.left, mRect.top, mRect.right, mRect.bottom,
                indicator ? 0xF5FFFFFF : 0xD9FFFFFF,
                indicator ? 0x4DFFFFFF : 0x24FFFFFF,
                Shader.TileMode.CLAMP));
        canvas.drawPath(mPath, mRingPaint);

        // 上沿一线反光
        mEdgePaint.setStrokeWidth(Math.max(1f, stroke * 0.55f));
        mEdgePaint.setShader(new LinearGradient(
                mRect.left, 0, mRect.right, 0,
                0x00FFFFFF, 0xD9FFFFFF, Shader.TileMode.CLAMP));
        canvas.drawLine(
                mRect.left + radius * 0.7f, mRect.top + half,
                (mRect.left + mRect.right) / 2f, mRect.top + half,
                mEdgePaint);
    }

    private Shader gradient(int outer, int inner) {
        if (mVertical) {
            return new LinearGradient(mRect.left, 0, mRect.right, 0, outer, inner, Shader.TileMode.CLAMP);
        }
        return new LinearGradient(0, mRect.top, 0, mRect.bottom, outer, inner, Shader.TileMode.CLAMP);
    }

    private int applyTintAlpha(int color) {
        float alpha = android.graphics.Color.alpha(color) / 255f;
        alpha *= 0.30f + 0.70f * mTranslucency;
        return withAlpha(color, alpha);
    }

    private static int withAlpha(int color, float alpha) {
        int a = Math.round(255 * Math.max(0f, Math.min(1f, alpha)));
        return (color & 0x00FFFFFF) | (a << 24);
    }

    /** 通透度插值：1 → 原色，0 → 更实。 */
    private static int stretchAlpha(int color, float translucency, float solidAlpha) {
        int a = android.graphics.Color.alpha(color);
        float t = Math.max(0f, Math.min(1f, translucency));
        float alpha = (a / 255f) * (0.55f + 0.45f * t);
        float floor = solidAlpha * (1f - t);
        return withAlpha(color, Math.min(1f, Math.max(alpha, floor)));
    }

    @Override
    public void setAlpha(int alpha) {
        // 深浅由颜色自身 alpha 控制
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        // 不使用外部滤镜
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
