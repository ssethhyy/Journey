/*
 * Feature Module: UI Components
 * File: LiquidRipple.kt
 * Description: A liquid ripple that runs through a container's content: the "it worked" moment when a myki is read
 * or a trip is logged.
 *
 * An AGSL shader moves the content's pixels along a wave spreading out from a point (with a fainter wave trailing it
 * and a slight shine on the crests), rather than drawing a circle on top. From the android-common liquid ripple guide.
 * Shaders need Android 13; on older phones, and with animations turned off, nothing happens.
 */

package com.ssethhyy.journey.ui.components

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity

private const val RIPPLE_SHADER = """
uniform shader inputShader;
uniform float2 uResolution;
uniform float2 uOrigin;
uniform float uTime;
uniform float uAmplitude;
uniform float uFrequency;
uniform float uDecay;
uniform float uSpeed;

half4 main(float2 fragCoord) {
    float2 pos = fragCoord;
    float distance = length(pos - uOrigin);
    float time = max(0.0, uTime - distance / uSpeed);
    float wave1 = uAmplitude * sin(uFrequency * time) * exp(-uDecay * time);
    float subTime = max(0.0, time - 0.22);
    float wave2 = (uAmplitude * 0.55) * sin(uFrequency * 1.15 * subTime) * exp(-(uDecay * 0.8) * subTime);
    float totalWave = wave1 + wave2;
    float2 n = distance > 0.0 ? (pos - uOrigin) / distance : float2(0.0, 0.0);
    float highlight = 0.16 * (totalWave / max(1.0, uAmplitude));
    return inputShader.eval(pos + totalWave * n) + half4(highlight, highlight, highlight, 0.0);
}
"""

/** How long one ripple runs, in seconds. */
private const val RIPPLE_SECONDS = 2.4f

/**
 * Runs [content] with a liquid ripple each time [trigger] goes up (start it at 0). The ripple spreads from [origin]
 * (in this container's coordinates), or from the middle of the top edge when it's [Offset.Unspecified].
 */
@Composable
fun LiquidRipple(trigger: Int, modifier: Modifier = Modifier, origin: Offset = Offset.Unspecified, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val time = remember { Animatable(0f) }
    // With animations turned off in the system settings, there's no ripple.
    val animationsOn = remember {
        runCatching { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) }.getOrDefault(1f) > 0f
    }
    val shader = remember { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) runCatching { RuntimeShader(RIPPLE_SHADER) }.getOrNull() else null }

    LaunchedEffect(trigger) {
        if (trigger > 0 && animationsOn && shader != null) {
            time.snapTo(0f)
            time.animateTo(RIPPLE_SECONDS, tween((RIPPLE_SECONDS * 1000).toInt(), easing = LinearEasing))
            time.snapTo(0f)
        }
    }

    Box(
        modifier.graphicsLayer {
            val t = time.value
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && shader != null && t > 0f && t < RIPPLE_SECONDS) {
                val o = if (origin == Offset.Unspecified) Offset(size.width / 2f, 0f) else origin
                shader.setFloatUniform("uResolution", size.width, size.height)
                shader.setFloatUniform("uOrigin", o.x, o.y)
                shader.setFloatUniform("uTime", t)
                shader.setFloatUniform("uAmplitude", 26f * density)
                shader.setFloatUniform("uFrequency", 12f)
                shader.setFloatUniform("uDecay", 4.5f)
                shader.setFloatUniform("uSpeed", 1400f * density)
                renderEffect = RenderEffect.createRuntimeShaderEffect(shader, "inputShader").asComposeRenderEffect()
            } else {
                renderEffect = null
            }
        },
    ) { content() }
}
