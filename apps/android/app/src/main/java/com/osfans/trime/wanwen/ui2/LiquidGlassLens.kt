/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2

import android.content.Context
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import android.view.View

/**
 * Android 13+（API 33+）纯 GPU AGSL `RuntimeShader` 液态玻璃透镜（HyperOS 高可读雾面底 + Kyant0 球面穹顶水滴）：
 * - 基于圆角胶囊有向距离场（SDF）计算曲面法线，实时折射底部模糊背景与图标文字；
 * - 边缘 1–2px 微弱 RGB 色散（Chromatic Dispersion）；
 * - 菲涅尔高光环（左上主高光 + 右下柔反光 + 极淡光学收边）；
 * - 零第三方依赖，静止态（intensity <= 0.005f）自动卸载 `RenderEffect` 保持零待机功耗；
 * - Android 12 及以下或着色器编译失败时自动安全降级为 2D `LiquidGlassPillDrawable`。
 */
class LiquidGlassLens(
    context: Context,
) {
    private val density = context.resources.displayMetrics.density
    private val shader: RuntimeShader? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { RuntimeShader(AGSL_SOURCE) }.getOrNull()
        } else {
            null
        }
    private var effectAttached = false
    private var lastW = 0
    private var lastH = 0
    private var lastCx = -1f
    private var lastCy = -1f
    private var lastHalfW = -1f
    private var lastHalfH = -1f
    private var lastRadius = -1f
    private var lastIntensity = -1f

    val isSupported: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && shader != null

    fun applyTo(
        target: View,
        cx: Float,
        cy: Float,
        halfW: Float,
        halfH: Float,
        radius: Float,
        intensity: Float,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val s = shader ?: return
        val clamped = intensity.coerceIn(0f, 1f)
        if (clamped <= 0.005f || target.width <= 0 || target.height <= 0 || halfW <= 1f || halfH <= 1f) {
            clear(target)
            return
        }
        val tw = target.width
        val th = target.height
        val safeR = radius.coerceIn(1f, minOf(halfW, halfH))
        if (effectAttached &&
            tw == lastW &&
            th == lastH &&
            kotlin.math.abs(cx - lastCx) < 0.25f &&
            kotlin.math.abs(cy - lastCy) < 0.25f &&
            kotlin.math.abs(halfW - lastHalfW) < 0.25f &&
            kotlin.math.abs(halfH - lastHalfH) < 0.25f &&
            kotlin.math.abs(safeR - lastRadius) < 0.25f &&
            kotlin.math.abs(clamped - lastIntensity) < 0.01f
        ) {
            return
        }
        lastW = tw
        lastH = th
        lastCx = cx
        lastCy = cy
        lastHalfW = halfW
        lastHalfH = halfH
        lastRadius = safeR
        lastIntensity = clamped
        runCatching {
            s.setFloatUniform("uResolution", tw.toFloat(), th.toFloat())
            s.setFloatUniform("uCenter", cx, cy)
            s.setFloatUniform("uHalfSize", halfW, halfH)
            s.setFloatUniform("uRadius", safeR)
            s.setFloatUniform("uIntensity", clamped)
            s.setFloatUniform("uDensity", density)
            target.setRenderEffect(RenderEffect.createRuntimeShaderEffect(s, "content"))
            effectAttached = true
        }.onFailure {
            clear(target)
        }
    }

    fun clear(target: View) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && effectAttached) {
            target.setRenderEffect(null)
            effectAttached = false
            lastIntensity = -1f
        }
    }

    private companion object {
        const val AGSL_SOURCE = """
uniform shader content;
uniform float2 uResolution;
uniform float2 uCenter;
uniform float2 uHalfSize;
uniform float uRadius;
uniform float uIntensity;
uniform float uDensity;

float sdRoundBox(float2 p, float2 b, float r) {
    float2 q = abs(p) - (b - float2(r));
    return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
}

half3 sampleStraight(float2 uv) {
    half4 s = content.eval(uv);
    half a = clamp(s.a, half(0.0), half(1.0));
    half3 unpremul = a > half(0.001) ? clamp(s.rgb / a, half3(0.0), half3(1.0)) : half3(0.0);
    half3 backdropFill = half3(0.96, 0.97, 0.99);
    return mix(backdropFill, unpremul, a);
}

half4 main(float2 coord) {
    float2 p = coord - uCenter;
    float sd = sdRoundBox(p, uHalfSize, uRadius);
    float shadowRange = 4.5 * uDensity;
    half4 orig = content.eval(coord);
    if (sd > shadowRange) {
        return orig;
    }

    half4 base = orig;
    if (sd > 0.0) {
        float shA = exp(-sd / (2.0 * uDensity)) * 0.13 * uIntensity;
        half hShA = half(clamp(shA, 0.0, 1.0));
        base = half4(orig.rgb * (half(1.0) - hShA), orig.a + hShA * (half(1.0) - orig.a));
    }

    float mask = (1.0 - smoothstep(-1.0, 1.0, sd)) * uIntensity;
    if (mask <= 0.001) {
        return base;
    }

    float eps = 1.0;
    float dx = sdRoundBox(p + float2(eps, 0.0), uHalfSize, uRadius)
             - sdRoundBox(p - float2(eps, 0.0), uHalfSize, uRadius);
    float dy = sdRoundBox(p + float2(0.0, eps), uHalfSize, uRadius)
             - sdRoundBox(p - float2(0.0, eps), uHalfSize, uRadius);
    float2 normal = normalize(float2(dx, dy) + float2(1e-5, 0.0));

    // Kyant0 球面穹顶曲线（circleMap）：克制圆润的小米水晶滴，边缘微弯不扯字
    float refractionHeight = 10.0 * uDensity;
    float refractionAmount = 8.5 * uDensity;
    float t = 1.0 - clamp(-sd / refractionHeight, 0.0, 1.0);
    float dome = 1.0 - sqrt(max(0.0, 1.0 - t * t));

    float2 magnify = -p * (0.03 * (1.0 - t) * uIntensity);
    float2 refractOffset = -normal * (dome * refractionAmount * uIntensity) + magnify;

    // 边缘微弱 RGB 棱镜色散
    float disp = dome * 1.0 * uDensity * uIntensity;
    float2 uvMax = max(uResolution - float2(1.0), float2(1.0));
    float2 uvR = clamp(coord + refractOffset + normal * disp, float2(0.0), uvMax);
    float2 uvG = clamp(coord + refractOffset, float2(0.0), uvMax);
    float2 uvB = clamp(coord + refractOffset - normal * disp, float2(0.0), uvMax);

    half3 refracted = half3(sampleStraight(uvR).r, sampleStraight(uvG).g, sampleStraight(uvB).b);

    // 轻度鲜活度提亮，保持清透水晶质感
    half luma = dot(refracted, half3(0.2126, 0.7152, 0.0722));
    refracted = clamp(mix(half3(luma), refracted, half(1.12)), half3(0.0), half3(1.0));

    // 双侧菲涅尔镜面高光 + 极细 1.2dp 水晶收边 + 顶部柔光光泽
    float fresnel = smoothstep(0.35, 1.0, t);
    float specTopLeft = pow(max(dot(normal, normalize(float2(-0.55, -0.83))), 0.0), 3.0) * fresnel;
    float specBotRight = pow(max(dot(normal, normalize(float2(0.55, 0.83))), 0.0), 4.0) * fresnel;
    float edgeLine = (1.0 - smoothstep(0.0, 1.2 * uDensity, abs(sd + 0.6 * uDensity))) * uIntensity;
    float sheen = (1.0 - smoothstep(-1.0, 1.0, p.y / max(uHalfSize.y, 1.0))) * 0.08 * uIntensity;

    half3 highlight = half3(1.0) * half(specTopLeft * 0.68 + specBotRight * 0.36 + edgeLine * 0.38 + sheen);
    half3 shaded = clamp(refracted + highlight, half3(0.0), half3(1.0));

    return mix(base, half4(shaded, half(1.0)), half(mask));
}
"""
    }
}
