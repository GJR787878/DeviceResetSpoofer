package com.gjr.glassbutton;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Outline;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewOutlineProvider;
import android.view.ViewTreeObserver;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * 液态玻璃导航栏：在 {@link GlassNavBar} 的玻璃胶囊之上，加一层「会滑动的液态选中胶囊」。
 *
 * 设计取自 AppMarket 的液态玻璃底部导航（原实现为 Compose + AGSL 折射 shader），
 * 这里按本项目「纯 Java + Android framework」的约束重做，保留可迁移的视觉与交互特征：
 *
 *   1. 连续选中胶囊：选中态是一个独立浮层，切换时以弹性动画滑到目标项，而不是整块跳变；
 *   2. 可拖动指示器：在导航栏上横向（竖排时纵向）拖动，胶囊跟随手指，越界带橡皮筋阻尼，
 *      松手吸附到最近的导航项——与常见「液态玻璃」导航的拖动手感一致；
 *   3. 双层玻璃：底板一层分层玻璃，指示器是第二层更亮的小玻璃（顶部高光 + 底部内阴影 +
 *      渐变描边 + 两端镜面收口），叠出厚度与折射感；
 *   4. 颜色渐变过渡：图标与文字在强调色/白色之间插值过渡，而非硬切；
 *   5. 选中放大：选中项图标轻微放大，给出「浮起」的暗示。
 *
 * 与 {@link GlassNavBar} 的关系：
 *   - 继承自 GlassNavBar，公开 API 完全一致（addItem / setSelected / setOrientation /
 *     setCornerRadius / setHeightDp / setSideWidthDp / setOnItemSelectedListener），可原地替换；
 *   - 平板规则一致：竖排时同样走左侧悬浮胶囊，指示器沿纵向滑动。
 *
 * 性能与稳定性：
 *   - 不使用 setBackgroundBlurRadius（会闪退）、不采样屏幕内容、不使用 RenderEffect，
 *     全部是 Canvas 分层绘制，任意 Android 版本行为一致；
 *   - 动画只在选中变化/拖动时跑，静止时零重绘。
 *
 * 用法（纯代码，与 GlassNavBar 相同）：
 * <pre>
 *   GlassLiquidNavBar nav = new GlassLiquidNavBar(context);
 *   nav.addItem(icon1, "主页");
 *   nav.addItem(icon2, "配置");
 *   nav.setSelected(0);
 *   nav.setOnItemSelectedListener(index -> { ... });
 *
 *   // 平板：改竖排侧栏，指示器自动改为纵向滑动
 *   nav.setOrientation(LinearLayout.VERTICAL);
 *   nav.setSideWidthDp(72f);
 * </pre>
 */
public class GlassLiquidNavBar extends GlassNavBar {

    private static final int MOVE_DURATION_MS = 260;
    private static final int TINT_DURATION_MS = 170;
    private static final int SCALE_DURATION_MS = 200;
    private static final float SELECTED_ICON_SCALE = 1.16f;

    private GlassLiquidSurfaceDrawable mPlateDrawable;
    private GlassLiquidSurfaceDrawable mIndicatorDrawable;
    private View mIndicatorView;

    /** 指示器中心在导航轴上的绝对坐标（px）；-1 表示待布局归位。 */
    private float mIndicatorCenter = -1f;
    private ValueAnimator mMoveAnim;

    private final Map<Integer, ValueAnimator> mTintAnims = new HashMap<>();
    private int[] mTintColors = new int[0];

    private boolean mDragEnabled = true;
    private boolean mDragging;
    private float mDownX;
    private float mDownY;
    private int mTouchSlop;
    private float mIndicatorInsetDp = 5f;
    private float mTranslucency = 1f;
    private float mShadowElevationDp = 10f;
    private boolean mHapticEnabled = true;

    /** 需要被模糊透出的背后内容容器（可空，空则退化为渐变玻璃）。 */
    private View mBackdropSource;
    private float mBlurDp = 18f;
    private float mBackdropSaturation = 1.5f;
    private int mGlassTint = 0x40FFFFFF;
    private final ViewTreeObserver.OnScrollChangedListener mScrollListener = new ViewTreeObserver.OnScrollChangedListener() {
        @Override
        public void onScrollChanged() {
            // 内容滚动后背景变了，必须重新采样
            invalidate();
        }
    };

    public GlassLiquidNavBar(Context context) {
        this(context, null);
    }

    public GlassLiquidNavBar(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public GlassLiquidNavBar(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        mTouchSlop = ViewConfiguration.get(context).getScaledTouchSlop();

        mIndicatorDrawable = new GlassLiquidSurfaceDrawable(dp(mCornerRadiusDp) / 2f,
                GlassLiquidSurfaceDrawable.STYLE_INDICATOR);
        mIndicatorDrawable.setAccentColor(GlassButtonStyle.getAccentColor());

        mIndicatorView = new View(context);
        mIndicatorView.setBackground(mIndicatorDrawable);
        mIndicatorView.setClickable(false);
        mIndicatorView.setFocusable(false);
        // 索引 0：垫在导航项容器下面，指示器从文字背后透出
        addView(mIndicatorView, 0, new FrameLayout.LayoutParams(0, 0));

        setClipChildren(false);
        setClipToOutline(false);
        getInner().setClipChildren(false);
        applyShadow();
        applyGlassBackground();
    }

    // ==================== 公开 API（与 GlassNavBar 对齐） ====================

    @Override
    public void addItem(Drawable icon, String label) {
        super.addItem(icon, label);
        if (mTintColors.length < getItemCount()) {
            int old = mTintColors.length;
            mTintColors = Arrays.copyOf(mTintColors, getItemCount());
            for (int i = old; i < mTintColors.length; i++) {
                mTintColors[i] = GlassButtonStyle.COLOR_WHITE;
            }
        }
        // 父类 addItem 可能已选中首项，这里把记录色同步成实际显示色，避免下次过渡从错误颜色起步
        if (mSelectedIndex >= 0 && mSelectedIndex < mTintColors.length) {
            mTintColors[mSelectedIndex] = GlassButtonStyle.getAccentColor();
        }
        mIndicatorCenter = -1f;
        requestLayout();
    }

    @Override
    public void setSelected(int index) {
        if (index < 0 || index >= getItemCount()) return;
        int old = mSelectedIndex;
        super.setSelected(index);
        if (mSelectedIndex == old) return;
        if (!isLaidOut() || getWidth() == 0) {
            mIndicatorCenter = -1f;   // 尚未布局，等 onLayout 归位
            return;
        }
        animateIndicatorTo(centerOf(index));
        if (mHapticEnabled) {
            try {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    public void setOrientation(int orientation) {
        super.setOrientation(orientation);
        if (mPlateDrawable != null) {
            mPlateDrawable.setVertical(orientation == LinearLayout.VERTICAL);
        }
        mIndicatorCenter = -1f;
        requestLayout();
    }

    @Override
    public void setCornerRadius(float cornerRadiusDp) {
        super.setCornerRadius(cornerRadiusDp);
        requestLayout();
    }

    /** 通透度：1 = 通透玻璃（默认），0 = 接近实心；对应「液态玻璃」开关关闭后的回退样式。 */
    public void setTranslucency(float translucency) {
        mTranslucency = Math.max(0f, Math.min(1f, translucency));
        if (mPlateDrawable != null) {
            mPlateDrawable.setTranslucency(mTranslucency);
        }
    }

    public float getTranslucency() {
        return mTranslucency;
    }

    /** 是否允许在导航栏上拖动指示器（默认开启）。 */
    public void setDragEnabled(boolean enabled) {
        mDragEnabled = enabled;
        if (!enabled && mDragging) {
            mDragging = false;
            animateIndicatorTo(centerOf(getSelectedIndex()));
        }
    }

    public boolean isDragEnabled() {
        return mDragEnabled;
    }

    /** 指示器相对导航栏边缘的内缩（dp），默认 5dp。 */
    public void setIndicatorInsetDp(float insetDp) {
        mIndicatorInsetDp = Math.max(0f, insetDp);
        requestLayout();
    }

    /** 悬浮阴影高度（dp）：0 表示完全关闭。 */
    public void setShadowElevationDp(float elevationDp) {
        mShadowElevationDp = Math.max(0f, elevationDp);
        applyShadow();
    }

    /** 是否在切换时触发轻微触感反馈（默认开启）。 */
    public void setHapticEnabled(boolean enabled) {
        mHapticEnabled = enabled;
    }

    /** 直接指定选中项并跳过指示器动画（如首屏初始化）。 */
    public void setSelectedImmediate(int index) {
        if (index < 0 || index >= getItemCount()) return;
        super.setSelected(index);
        mIndicatorCenter = -1f;
        requestLayout();
    }

    // ==================== 玻璃底板 ====================

    /**
     * 指定导航栏背后要「透」出来的内容容器（例如页面内容的根布局）。
     *
     * <p>液态玻璃之所以是这个样子，是因为它把背后内容模糊后透出来。传入源视图后，
     * 库会在绘制时把该视图画进 RenderNode，套上「提饱和 + 高斯模糊」的 RenderEffect，
     * 再裁切成胶囊形状——这才是原版那种随内容变色的玻璃质感。</p>
     *
     * <p>约束：源视图必须是导航栏的兄弟或更外层节点，<b>不能包含导航栏自身</b>，
     * 否则会自我递归绘制；需要 API 31+，低版本自动退化为渐变玻璃。</p>
     *
     * @param source 背后的内容容器；传 null 关闭采样
     */
    public void setBackdropSource(View source) {
        if (mBackdropSource == source) return;
        if (mBackdropSource != null) {
            ViewTreeObserver observer = mBackdropSource.getViewTreeObserver();
            if (observer.isAlive()) observer.removeOnScrollChangedListener(mScrollListener);
        }
        mBackdropSource = source;
        if (source != null) {
            source.getViewTreeObserver().addOnScrollChangedListener(mScrollListener);
        }
        if (mPlateDrawable != null) {
            mPlateDrawable.setBackdrop(this, source);
        }
        if (mIndicatorDrawable != null) {
            mIndicatorDrawable.setBackdrop(mIndicatorView, source);
        }
        invalidate();
    }

    public View getBackdropSource() {
        return mBackdropSource;
    }

    /** 背景模糊半径（dp），默认 18dp。 */
    public void setBlurDp(float blurDp) {
        mBlurDp = Math.max(0f, blurDp);
        if (mPlateDrawable != null) mPlateDrawable.setBlurDp(mBlurDp);
    }

    /** 背景饱和度增益，默认 1.5（对应原实现的 vibrancy）。 */
    public void setBackdropSaturation(float saturation) {
        mBackdropSaturation = Math.max(0f, saturation);
        if (mPlateDrawable != null) mPlateDrawable.setSaturation(mBackdropSaturation);
    }

    /** 玻璃色覆盖层（ARGB），默认 35% 白；深色页面可传白色低透明度、浅色页面传黑色低透明度。 */
    public void setGlassTint(int color) {
        mGlassTint = color;
        if (mPlateDrawable != null) mPlateDrawable.setTintColor(mGlassTint);
    }

    @Override
    protected void applyGlassBackground() {
        float density = getResources().getDisplayMetrics().density;
        if (mPlateDrawable == null) {
            // 父类构造期就会调用一次，此时子类字段尚未初始化
            mPlateDrawable = new GlassLiquidSurfaceDrawable(Math.round(mCornerRadiusDp * density));
        }
        mPlateDrawable.setRadiusPx(Math.round(mCornerRadiusDp * density));
        mPlateDrawable.setVertical(mOrientation == LinearLayout.VERTICAL);
        mPlateDrawable.setGradientColors(mBgGradient[0], mBgGradient[1]);
        mPlateDrawable.setAccentColor(GlassButtonStyle.getAccentColor());
        mPlateDrawable.setTranslucency(mTranslucency);
        mPlateDrawable.setBlurDp(mBlurDp);
        mPlateDrawable.setSaturation(mBackdropSaturation);
        mPlateDrawable.setTintColor(mGlassTint);
        mPlateDrawable.setBackdrop(this, mBackdropSource);
        if (mIndicatorDrawable != null) {
            mIndicatorDrawable.setAccentColor(GlassButtonStyle.getAccentColor());
            mIndicatorDrawable.setBackdrop(mIndicatorView, mBackdropSource);
            // 原版指示器：refractionHeight 10dp / amount 14dp / depthEffect / 色散 0.5
            mIndicatorDrawable.setRefraction(10f, 14f, true, 0.5f);
        }
        setBackground(mPlateDrawable);
    }

    private void applyShadow() {
        if (mShadowElevationDp <= 0f) {
            setElevation(0f);
            setOutlineProvider(null);
            return;
        }
        setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                float radius = mCornerRadiusDp * view.getResources().getDisplayMetrics().density;
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
            }
        });
        setElevation(dp(mShadowElevationDp));
    }

    // ==================== 选中项着色 ====================

    @Override
    protected void updateItemStyle(int index, boolean selected) {
        tintItem(index, selected, true);
        ImageView icon = mIcons.get(index);
        float target = selected ? SELECTED_ICON_SCALE : 1f;
        icon.animate().scaleX(target).scaleY(target)
                .setDuration(SCALE_DURATION_MS)
                .setInterpolator(new DecelerateInterpolator())
                .start();
    }

    private void tintItem(final int index, boolean selected, boolean animate) {
        if (index < 0 || index >= mIcons.size()) return;
        final ImageView icon = mIcons.get(index);
        final TextView label = mLabels.get(index);
        final int target = selected ? GlassButtonStyle.getAccentColor() : GlassButtonStyle.COLOR_WHITE;
        int from = index < mTintColors.length ? mTintColors[index] : GlassButtonStyle.COLOR_WHITE;

        ValueAnimator running = mTintAnims.remove(index);
        if (running != null) running.cancel();

        if (!animate || from == target) {
            applyTint(icon, label, target);
            setTintColor(index, target);
            return;
        }

        final int start = from;
        final ArgbEvaluator evaluator = new ArgbEvaluator();
        ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(TINT_DURATION_MS);
        anim.setInterpolator(new DecelerateInterpolator());
        anim.addUpdateListener(a -> {
            float fraction = (Float) a.getAnimatedValue();
            applyTint(icon, label, (Integer) evaluator.evaluate(fraction, start, target));
        });
        anim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                applyTint(icon, label, target);
                setTintColor(index, target);
                mTintAnims.remove(index);
            }
        });
        mTintAnims.put(index, anim);
        anim.start();
    }

    private void applyTint(ImageView icon, TextView label, int color) {
        icon.setColorFilter(color, android.graphics.PorterDuff.Mode.SRC_IN);
        label.setTextColor(color);
    }

    private void setTintColor(int index, int color) {
        if (index >= 0 && index < mTintColors.length) {
            mTintColors[index] = color;
        }
    }

    // ==================== 指示器定位 ====================

    private boolean isVertical() {
        return mOrientation == LinearLayout.VERTICAL;
    }

    private float centerOf(int index) {
        if (index < 0 || index >= getItemCount()) return 0f;
        View item = getInner().getChildAt(index);
        if (item == null) return 0f;
        if (isVertical()) {
            return item.getTop() + item.getHeight() / 2f + getInner().getTop();
        }
        return item.getLeft() + item.getWidth() / 2f + getInner().getLeft();
    }

    private void layoutIndicator(float center) {
        if (mIndicatorView == null || getItemCount() == 0) return;
        View first = getInner().getChildAt(0);
        if (first == null) return;
        int inset = dp(mIndicatorInsetDp);
        if (isVertical()) {
            int width = getWidth() - inset * 2;
            int height = first.getHeight() - inset * 2;
            if (width <= 0 || height <= 0) return;
            int top = Math.round(center - height / 2f);
            mIndicatorView.layout(inset, top, inset + width, top + height);
            mIndicatorDrawable.setRadiusPx(height / 2f);
        } else {
            int width = first.getWidth() - inset * 2;
            int height = getHeight() - inset * 2;
            if (width <= 0 || height <= 0) return;
            int left = Math.round(center - width / 2f);
            mIndicatorView.layout(left, inset, left + width, inset + height);
            mIndicatorDrawable.setRadiusPx(height / 2f);
        }
    }

    private void animateIndicatorTo(float target) {
        if (mMoveAnim != null) mMoveAnim.cancel();
        if (mIndicatorCenter < 0f) {
            mIndicatorCenter = target;
            layoutIndicator(target);
            return;
        }
        mMoveAnim = ValueAnimator.ofFloat(mIndicatorCenter, target);
        mMoveAnim.setDuration(MOVE_DURATION_MS);
        mMoveAnim.setInterpolator(new OvershootInterpolator(1.05f));
        mMoveAnim.addUpdateListener(a -> {
            mIndicatorCenter = (Float) a.getAnimatedValue();
            layoutIndicator(mIndicatorCenter);
        });
        mMoveAnim.start();
    }

    private int nearestIndex(float center) {
        int best = 0;
        float bestDistance = Float.MAX_VALUE;
        for (int i = 0; i < getItemCount(); i++) {
            float distance = Math.abs(centerOf(i) - center);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = i;
            }
        }
        return best;
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (getItemCount() == 0) {
            return;
        }
        if (mIndicatorCenter < 0f) {
            mIndicatorCenter = centerOf(Math.max(0, mSelectedIndex));
        }
        float min = centerOf(0);
        float max = centerOf(getItemCount() - 1);
        float rubber = dp(6);
        if (mIndicatorCenter < min - rubber) mIndicatorCenter = min - rubber;
        if (mIndicatorCenter > max + rubber) mIndicatorCenter = max + rubber;
        layoutIndicator(mIndicatorCenter);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        mIndicatorCenter = -1f;
    }

    // ==================== 拖动交互 ====================

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (!mDragEnabled || getItemCount() < 2) {
            return false;
        }
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                mDownX = ev.getX();
                mDownY = ev.getY();
                mDragging = false;
                break;
            case MotionEvent.ACTION_MOVE:
                float delta = isVertical() ? ev.getY() - mDownY : ev.getX() - mDownX;
                if (Math.abs(delta) > mTouchSlop) {
                    mDragging = true;
                    if (mMoveAnim != null) mMoveAnim.cancel();
                    if (getParent() != null) {
                        getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    return true;
                }
                break;
            default:
                break;
        }
        return false;
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (!mDragEnabled || getItemCount() == 0) {
            return super.onTouchEvent(ev);
        }
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_MOVE: {
                float position = isVertical() ? ev.getY() : ev.getX();
                float min = centerOf(0);
                float max = centerOf(getItemCount() - 1);
                float center = position;
                if (center < min) {
                    center = min - (min - center) * 0.35f;
                } else if (center > max) {
                    center = max + (center - max) * 0.35f;
                }
                mIndicatorCenter = center;
                layoutIndicator(center);
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                boolean wasDragging = mDragging;
                mDragging = false;
                int index = nearestIndex(mIndicatorCenter);
                if (wasDragging && index != getSelectedIndex()) {
                    setSelected(index);
                } else {
                    animateIndicatorTo(centerOf(getSelectedIndex()));
                }
                return true;
            }
            default:
                return true;
        }
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
