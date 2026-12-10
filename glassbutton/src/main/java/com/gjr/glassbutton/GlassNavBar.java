package com.gjr.glassbutton;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.PorterDuff;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * 玻璃拟态导航栏（底部横排 / 左侧竖排侧栏）。
 *
 * 整体为玻璃胶囊容器（半透明深色底 + 渐变描边），内部排列导航项。
 * 默认横向（底部导航，固定高度 76dp）；可 setOrientation(LinearLayout.VERTICAL)
 * 切换为左侧竖排侧栏（固定宽度 72dp，高度交由外部控制，如屏高一半）。
 * 选中项：淡白高亮底（0x2EFFFFFF，全圆角）+ 蓝色图标文字（0xFF0A84FF）
 * 未选中项：透明底 + 白色图标文字
 *
 * 用法（纯代码）：
 *   GlassNavBar nav = new GlassNavBar(context);
 *   nav.addItem(icon1, "主页");
 *   nav.addItem(icon2, "配置");
 *   nav.setSelected(0);
 *   nav.setOnItemSelectedListener(index -> { ... });
 *
 *   // 平板左侧悬浮胶囊（sw600dp+，垂直居中、约半屏高、不铺满）：
 *   nav.setOrientation(LinearLayout.VERTICAL);
 *   nav.setSideWidthDp(72f);
 */
public class GlassNavBar extends FrameLayout {

    protected final List<View> mItemViews = new ArrayList<>();
    protected final List<ImageView> mIcons = new ArrayList<>();
    protected final List<TextView> mLabels = new ArrayList<>();
    protected int mSelectedIndex = -1;
    private OnItemSelectedListener mListener;

    protected float mCornerRadiusDp = 28f;
    protected float mHeightDp = 76f;
    protected float mSideWidthDp = 72f;
    protected float mLabelTextSizeSp = 12f;
    protected float mIconSizeDp = 24f;
    protected int mOrientation = LinearLayout.HORIZONTAL;
    /** 背景渐变：[靠屏幕外缘色, 靠内容侧色] */
    protected int[] mBgGradient = {0xF06A6A72, 0x882C2C2E};

    public interface OnItemSelectedListener {
        void onItemSelected(int index);
    }

    public GlassNavBar(Context context) {
        this(context, null);
    }

    public GlassNavBar(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public GlassNavBar(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        float density = context.getResources().getDisplayMetrics().density;
        mCornerRadiusDp = 28f;
        mHeightDp = 76f;
        mSideWidthDp = 72f;
        init();
    }

    private void init() {
        applyGlassBackground();

        LinearLayout inner = new LinearLayout(getContext());
        inner.setOrientation(mOrientation);
        inner.setGravity(Gravity.CENTER);
        inner.setId(View.generateViewId());
        inner.setTag("glass_nav_inner");
        FrameLayout.LayoutParams innerParams = new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);
        addView(inner, innerParams);
    }

    protected LinearLayout getInner() {
        return (LinearLayout) findViewWithTag("glass_nav_inner");
    }

    /**
     * 添加一个导航项。
     *
     * @param icon  图标 Drawable（会被着色，建议用纯色矢量图）
     * @param label 文字标签
     */
    public void addItem(Drawable icon, String label) {
        Context ctx = getContext();
        float density = ctx.getResources().getDisplayMetrics().density;

        LinearLayout item = new LinearLayout(ctx);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER);
        item.setPadding(Math.round(4 * density), Math.round(4 * density),
                Math.round(4 * density), Math.round(4 * density));

        ImageView iconView = new ImageView(ctx);
        iconView.setImageDrawable(icon);
        iconView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(
                Math.round(mIconSizeDp * density), Math.round(mIconSizeDp * density));
        iconParams.gravity = Gravity.CENTER;
        item.addView(iconView, iconParams);

        TextView labelView = new TextView(ctx);
        labelView.setText(label);
        labelView.setTextSize(mLabelTextSizeSp);
        labelView.setGravity(Gravity.CENTER);
        labelView.setPadding(0, Math.round(2 * density), 0, 0);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        labelParams.gravity = Gravity.CENTER;
        item.addView(labelView, labelParams);

        final int index = mItemViews.size();
        item.setOnClickListener(v -> setSelected(index));

        getInner().addView(item, makeItemParams());

        mItemViews.add(item);
        mIcons.add(iconView);
        mLabels.add(labelView);

        if (mSelectedIndex == -1) {
            setSelected(0);
        } else {
            updateItemStyle(index, false);
        }
    }

    /**
     * 设置选中项。
     */
    public void setSelected(int index) {
        if (index < 0 || index >= mItemViews.size()) return;
        if (mSelectedIndex == index) return;
        mSelectedIndex = index;
        for (int i = 0; i < mItemViews.size(); i++) {
            updateItemStyle(i, i == index);
        }
        if (mListener != null) {
            mListener.onItemSelected(index);
        }
    }

    /** 当前导航项数量。 */
    public int getItemCount() {
        return mItemViews.size();
    }

    public int getSelectedIndex() {
        return mSelectedIndex;
    }

    public void setOnItemSelectedListener(OnItemSelectedListener listener) {
        mListener = listener;
    }

    protected void updateItemStyle(int index, boolean selected) {
        View item = mItemViews.get(index);
        ImageView icon = mIcons.get(index);
        TextView label = mLabels.get(index);
        if (selected) {
            // 选中项高亮背景，半透明
            float density = getResources().getDisplayMetrics().density;
            float radius = Math.round(mCornerRadiusDp * density);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(GlassButtonStyle.getSelectedBgColor());
            bg.setCornerRadius(radius);
            item.setBackground(bg);
            icon.setColorFilter(GlassButtonStyle.getAccentColor(), PorterDuff.Mode.SRC_IN);
            label.setTextColor(GlassButtonStyle.getAccentColor());
        } else {
            item.setBackground(null);
            icon.setColorFilter(GlassButtonStyle.COLOR_WHITE, PorterDuff.Mode.SRC_IN);
            label.setTextColor(GlassButtonStyle.COLOR_WHITE);
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        float density = getResources().getDisplayMetrics().density;
        if (mOrientation == LinearLayout.VERTICAL) {
            // 竖排侧栏：固定宽度，高度交由外部控制（如屏高一半 / wrap）
            int widthPx = Math.round(mSideWidthDp * density);
            int wSpec = MeasureSpec.makeMeasureSpec(widthPx, MeasureSpec.EXACTLY);
            super.onMeasure(wSpec, heightMeasureSpec);
        } else {
            // 横向底部导航：固定高度
            int heightPx = Math.round(mHeightDp * density);
            int hSpec = MeasureSpec.makeMeasureSpec(heightPx, MeasureSpec.EXACTLY);
            super.onMeasure(widthMeasureSpec, hSpec);
        }
    }

    // ==================== 竖排侧栏 / 外观配置 ====================

    /**
     * 设置排列方向：LinearLayout.HORIZONTAL（底部导航）或 LinearLayout.VERTICAL（左侧竖排侧栏）。
     * 可在 addItem 之后调用，会同步更新已有导航项的布局参数。
     */
    public void setOrientation(int orientation) {
        if (orientation != LinearLayout.HORIZONTAL && orientation != LinearLayout.VERTICAL) {
            return;
        }
        mOrientation = orientation;
        getInner().setOrientation(orientation);
        for (int i = 0; i < mItemViews.size(); i++) {
            getInner().updateViewLayout(mItemViews.get(i), makeItemParams());
        }
        applyGlassBackground(); // 渐变方向随导航方向改变
        requestLayout();
    }

    public int getOrientation() {
        return mOrientation;
    }

    /** 设置圆角半径（dp），DRS 用 24f、RSB 用 28f。 */
    public void setCornerRadius(float cornerRadiusDp) {
        mCornerRadiusDp = cornerRadiusDp;
        applyGlassBackground();
        requestLayout();
    }

    public float getCornerRadius() {
        return mCornerRadiusDp;
    }

    /** 设置底部导航固定高度（dp）。 */
    public void setHeightDp(float heightDp) {
        mHeightDp = heightDp;
        requestLayout();
    }

    /** 设置竖排侧栏固定宽度（dp），平板左侧胶囊常用 72f。 */
    public void setSideWidthDp(float sideWidthDp) {
        mSideWidthDp = sideWidthDp;
        requestLayout();
    }

    protected LinearLayout.LayoutParams makeItemParams() {
        LinearLayout.LayoutParams lp;
        if (mOrientation == LinearLayout.VERTICAL) {
            // 竖排侧栏：导航项等高均分容器高度
            lp = new LinearLayout.LayoutParams(
                    LayoutParams.MATCH_PARENT, 0, 1f);
        } else {
            // 横向底部导航：导航项等宽均分容器宽度
            lp = new LinearLayout.LayoutParams(
                    0, LayoutParams.MATCH_PARENT, 1f);
        }
        lp.gravity = Gravity.CENTER;
        return lp;
    }

    // ==================== 外观配置 setter ====================

    /** 设置导航项文字大小（sp）。 */
    public void setLabelTextSize(float textSizeSp) {
        mLabelTextSizeSp = textSizeSp;
        for (TextView tv : mLabels) tv.setTextSize(mLabelTextSizeSp);
    }

    /** 设置导航项图标大小（dp）。 */
    public void setIconSizeDp(float iconSizeDp) {
        mIconSizeDp = iconSizeDp;
        float density = getResources().getDisplayMetrics().density;
        for (ImageView iv : mIcons) {
            ViewGroup.LayoutParams lp = iv.getLayoutParams();
            lp.width = Math.round(mIconSizeDp * density);
            lp.height = Math.round(mIconSizeDp * density);
            iv.setLayoutParams(lp);
        }
    }

    /** 设置背景渐变色（[靠屏幕外缘色, 靠内容侧色]）。 */
    public void setBgGradient(int[] colors) {
        if (colors != null && colors.length == 2) {
            mBgGradient = colors;
            applyGlassBackground();
        }
    }

    protected void applyGlassBackground() {
        float density = getResources().getDisplayMetrics().density;
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(Math.round(mCornerRadiusDp * density));
        // 磨砂配色：靠屏幕边缘一侧更实更白，靠内容一侧更透
        bg.setColors(mBgGradient);
        if (mOrientation == LinearLayout.VERTICAL) {
            // 左侧竖排侧栏：左（屏幕外缘）更实 → 右（内容侧）更透
            bg.setOrientation(GradientDrawable.Orientation.LEFT_RIGHT);
        } else {
            // 底部横排导航：上（屏幕外缘）更实 → 下（内容侧）更透
            bg.setOrientation(GradientDrawable.Orientation.TOP_BOTTOM);
        }
        // 1dp 淡白描边
        bg.setStroke(Math.round(1 * density), 0x55FFFFFF);
        setBackground(bg);
    }
}

