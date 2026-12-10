package com.gjr.glassbutton;

import android.graphics.RenderEffect;
import android.graphics.RuntimeShader;
import android.os.Build;

/**
 * 液态玻璃的圆角矩形折射着色器（AGSL）。
 *
 * <p>着色器源码取自 Kyant0/AndroidLiquidGlass（Apache-2.0），经由 AppMarket 的
 * {@code ui/component/liquid/Lens.kt} 移植：把「圆角矩形 SDF + 圆形映射」折射后的采样坐标
 * 喂回给内容，于是边缘附近的内容被「压弯」，形成液态玻璃最标志性的透镜边缘；
 * 带色散版本还会把 RGB 分别按不同强度采样，产生边缘彩虹色边。</p>
 *
 * <p>原版是 Compose 的 {@code runtimeShaderEffect}；这里用 Android framework 自带的
 * {@link RuntimeShader} + {@link RenderEffect#createRuntimeShaderEffect(RuntimeShader, String)}
 * 实现，不依赖 Compose / COUI，纯 framework API（需 API 33+）。</p>
 */
final class GlassLensShader {

    /** 圆角矩形 SDF 公共片段（原样移植自 Lens.kt 的 ROUNDED_RECT_SDF）。 */
    private static final String ROUNDED_RECT_SDF = ""
            + "float radiusAt(float2 coord, float4 radii) {\n"
            + "    if (coord.x >= 0.0) {\n"
            + "        if (coord.y <= 0.0) return radii.y;\n"
            + "        else return radii.z;\n"
            + "    } else {\n"
            + "        if (coord.y <= 0.0) return radii.x;\n"
            + "        else return radii.w;\n"
            + "    }\n"
            + "}\n"
            + "float sdRoundedRect(float2 coord, float2 halfSize, float radius) {\n"
            + "    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));\n"
            + "    float outside = length(max(cornerCoord, 0.0)) - radius;\n"
            + "    float inside = min(max(cornerCoord.x, cornerCoord.y), 0.0);\n"
            + "    return outside + inside;\n"
            + "}\n"
            + "float2 gradSdRoundedRect(float2 coord, float2 halfSize, float radius) {\n"
            + "    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));\n"
            + "    if (cornerCoord.x >= 0.0 || cornerCoord.y >= 0.0) {\n"
            + "        return sign(coord) * normalize(max(cornerCoord, 0.0));\n"
            + "    } else {\n"
            + "        float gradX = step(cornerCoord.y, cornerCoord.x);\n"
            + "        return sign(coord) * float2(gradX, 1.0 - gradX);\n"
            + "    }\n"
            + "}\n";

    private static final String REFRACTION_SHADER = ""
            + "uniform shader content;\n"
            + "uniform float2 size;\n"
            + "uniform float2 offset;\n"
            + "uniform float4 cornerRadii;\n"
            + "uniform float refractionHeight;\n"
            + "uniform float refractionAmount;\n"
            + "uniform float depthEffect;\n"
            + ROUNDED_RECT_SDF
            + "float circleMap(float x) {\n"
            + "    return 1.0 - sqrt(1.0 - x * x);\n"
            + "}\n"
            + "half4 main(float2 coord) {\n"
            + "    float2 halfSize = size * 0.5;\n"
            + "    float2 centeredCoord = (coord + offset) - halfSize;\n"
            + "    float radius = radiusAt(centeredCoord, cornerRadii);\n"
            + "    float sd = sdRoundedRect(centeredCoord, halfSize, radius);\n"
            + "    if (-sd >= refractionHeight) return content.eval(coord);\n"
            + "    sd = min(sd, 0.0);\n"
            + "    float d = circleMap(1.0 - -sd / refractionHeight) * refractionAmount;\n"
            + "    float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));\n"
            + "    float2 grad = normalize(gradSdRoundedRect(centeredCoord, halfSize, gradRadius)"
            + " + depthEffect * normalize(centeredCoord));\n"
            + "    return content.eval(coord + d * grad);\n"
            + "}\n";

    private static final String DISPERSION_SHADER = ""
            + "uniform shader content;\n"
            + "uniform float2 size;\n"
            + "uniform float2 offset;\n"
            + "uniform float4 cornerRadii;\n"
            + "uniform float refractionHeight;\n"
            + "uniform float refractionAmount;\n"
            + "uniform float depthEffect;\n"
            + "uniform float chromaticAberration;\n"
            + ROUNDED_RECT_SDF
            + "float circleMap(float x) {\n"
            + "    return 1.0 - sqrt(1.0 - x * x);\n"
            + "}\n"
            + "half4 main(float2 coord) {\n"
            + "    float2 halfSize = size * 0.5;\n"
            + "    float2 centeredCoord = (coord + offset) - halfSize;\n"
            + "    float radius = radiusAt(centeredCoord, cornerRadii);\n"
            + "    float sd = sdRoundedRect(centeredCoord, halfSize, radius);\n"
            + "    if (-sd >= refractionHeight) return content.eval(coord);\n"
            + "    sd = min(sd, 0.0);\n"
            + "    float d = circleMap(1.0 - -sd / refractionHeight) * refractionAmount;\n"
            + "    float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));\n"
            + "    float2 grad = normalize(gradSdRoundedRect(centeredCoord, halfSize, gradRadius)"
            + " + depthEffect * normalize(centeredCoord));\n"
            + "    float2 refractedCoord = coord + d * grad;\n"
            + "    float dispersionIntensity = chromaticAberration *"
            + " ((centeredCoord.x * centeredCoord.y) / (halfSize.x * halfSize.y));\n"
            + "    float2 dispersedCoord = d * grad * dispersionIntensity;\n"
            + "    half4 color = half4(0.0);\n"
            + "    half4 red = content.eval(refractedCoord + dispersedCoord);\n"
            + "    color.r += red.r / 3.5;\n"
            + "    color.a += red.a / 7.0;\n"
            + "    half4 orange = content.eval(refractedCoord + dispersedCoord * (2.0 / 3.0));\n"
            + "    color.r += orange.r / 3.5;\n"
            + "    color.g += orange.g / 7.0;\n"
            + "    color.a += orange.a / 7.0;\n"
            + "    half4 yellow = content.eval(refractedCoord + dispersedCoord * (1.0 / 3.0));\n"
            + "    color.r += yellow.r / 3.5;\n"
            + "    color.g += yellow.g / 3.5;\n"
            + "    color.a += yellow.a / 7.0;\n"
            + "    half4 green = content.eval(refractedCoord);\n"
            + "    color.g += green.g / 3.5;\n"
            + "    color.a += green.a / 7.0;\n"
            + "    half4 cyan = content.eval(refractedCoord - dispersedCoord * (1.0 / 3.0));\n"
            + "    color.g += cyan.g / 3.5;\n"
            + "    color.b += cyan.b / 3.0;\n"
            + "    color.a += cyan.a / 7.0;\n"
            + "    half4 blue = content.eval(refractedCoord - dispersedCoord * (2.0 / 3.0));\n"
            + "    color.b += blue.b / 3.0;\n"
            + "    color.a += blue.a / 7.0;\n"
            + "    half4 purple = content.eval(refractedCoord - dispersedCoord);\n"
            + "    color.r += purple.r / 7.0;\n"
            + "    color.b += purple.b / 3.0;\n"
            + "    color.a += purple.a / 7.0;\n"
            + "    return color;\n"
            + "}\n";

    private final RuntimeShader mShader;
    private final boolean mDispersion;

    private GlassLensShader(RuntimeShader shader, boolean dispersion) {
        mShader = shader;
        mDispersion = dispersion;
    }

    static boolean isSupported() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU;
    }

    /** @param chromaticAberration >0 时启用色散版本（边缘彩边） */
    static GlassLensShader create(float chromaticAberration) {
        if (!isSupported()) return null;
        try {
            boolean dispersion = chromaticAberration > 0f;
            return new GlassLensShader(
                    new RuntimeShader(dispersion ? DISPERSION_SHADER : REFRACTION_SHADER), dispersion);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * 每帧更新 uniform。
     *
     * @param width  形状宽（px）
     * @param height 形状高（px）
     * @param radius 圆角半径（px），四角相同
     * @param refractionHeight 折射影响的高度（px），越大边缘越「厚」
     * @param refractionAmount 折射位移量（px），越大弯折越强
     * @param depthEffect     是否叠加向心的深度折射
     */
    void setUniforms(float width, float height, float radius,
                     float refractionHeight, float refractionAmount,
                     boolean depthEffect, float chromaticAberration) {
        float cx = Math.min(radius, Math.min(width, height) / 2f);
        mShader.setFloatUniform("size", width, height);
        mShader.setFloatUniform("offset", 0f, 0f);
        mShader.setFloatUniform("cornerRadii", cx, cx, cx, cx);
        mShader.setFloatUniform("refractionHeight", Math.max(0.001f, refractionHeight));
        mShader.setFloatUniform("refractionAmount", -Math.abs(refractionAmount));
        mShader.setFloatUniform("depthEffect", depthEffect ? 1f : 0f);
        if (mDispersion) {
            mShader.setFloatUniform("chromaticAberration", chromaticAberration);
        }
    }

    RenderEffect createEffect() {
        return RenderEffect.createRuntimeShaderEffect(mShader, "content");
    }
}
