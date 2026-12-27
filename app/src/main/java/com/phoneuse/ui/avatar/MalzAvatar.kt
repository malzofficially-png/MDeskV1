package com.phoneuse.ui.avatar

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.phoneuse.live.LivePrefs
import com.phoneuse.overlay.AvatarMotion
import com.phoneuse.overlay.AvatarReaction

/**
 * Decoded reaction faces shared by the Compose and View surfaces. Bitmaps are cached once so the
 * avatar never decodes a PNG per frame (or per tap); a missing reaction falls back to idle.png.
 */
object AvatarBitmaps {
    private const val CACHE_KB = 16 * 1024

    private val cache = object : LruCache<String, Bitmap>(CACHE_KB) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    @Synchronized
    fun load(context: Context, reaction: AvatarReaction): Bitmap? {
        val app = context.applicationContext ?: context
        val key = reaction.asset
        cache.get(key)?.let { return it }
        val bitmap = decode(app, key) ?: decode(app, AvatarReaction.FALLBACK_ASSET)
        if (bitmap != null) cache.put(key, bitmap)
        return bitmap
    }

    private fun decode(context: Context, asset: String): Bitmap? = try {
        context.assets.open("reactions/$asset.png").use { BitmapFactory.decodeStream(it) }
    } catch (_: Exception) {
        null
    }
}

/**
 * MALZ's transparent animated reaction face. The bitmap crossfades in 200ms when [reaction] changes;
 * a slow breathing/floating loop and a small per-mood movement (head sway, happy bounce, error shake)
 * keep it alive without touching the surrounding layout.
 */
@Composable
fun MalzAvatar(
    reaction: AvatarReaction,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
) {
    val context = LocalContext.current
    // The Live settings' reduced-motion switch keeps the face static for people who turn motion off.
    val reduced = remember(context) { LivePrefs(context).reduced }
    if (reduced) {
        val described = if (contentDescription != null) {
            Modifier.semantics { this.contentDescription = contentDescription }
        } else {
            Modifier
        }
        StaticFace(reaction, context, modifier.then(described))
        return
    }
    val motion = reaction.motion
    val transition = rememberInfiniteTransition(label = "malzAvatar")
    val breath by transition.animateFloat(
        initialValue = 1f,
        targetValue = 1.024f,
        animationSpec = infiniteRepeatable(tween(1700, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "breath",
    )
    val float by transition.animateFloat(
        initialValue = -2f,
        targetValue = 2f,
        animationSpec = infiniteRepeatable(
            tween(if (motion == AvatarMotion.HAPPY) 600 else 2600, easing = FastOutSlowInEasing),
            RepeatMode.Reverse,
        ),
        label = "float",
    )
    val sway by transition.animateFloat(
        initialValue = -3.5f,
        targetValue = 3.5f,
        animationSpec = infiniteRepeatable(tween(1500, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "sway",
    )
    val shake by transition.animateFloat(
        initialValue = -2.2f,
        targetValue = 2.2f,
        animationSpec = infiniteRepeatable(tween(95, easing = LinearEasing), RepeatMode.Reverse),
        label = "shake",
    )
    val described = if (contentDescription != null) {
        Modifier.semantics { this.contentDescription = contentDescription }
    } else {
        Modifier
    }
    Box(
        modifier
            .graphicsLayer {
                scaleX = breath
                scaleY = breath
                translationY = when (motion) {
                    // The float pendulum maps onto a gentle 0..-4dp bounce for happy faces.
                    AvatarMotion.HAPPY -> -4.dp.toPx() * ((float + 2f) / 4f)
                    else -> float.dp.toPx()
                }
                translationX = if (motion == AvatarMotion.ERROR) shake.dp.toPx() else 0f
                rotationZ = if (motion == AvatarMotion.THINKING) sway else 0f
            }
            .then(described),
        contentAlignment = Alignment.Center,
    ) {
        Crossfade(targetState = reaction, animationSpec = tween(200), label = "avatarCrossfade") { shown ->
            FaceImage(shown, context, Modifier.fillMaxSize())
        }
    }
}

/** The face without any motion; still crossfades so a reaction change is not a hard cut. */
@Composable
private fun StaticFace(reaction: AvatarReaction, context: Context, modifier: Modifier) {
    Crossfade(targetState = reaction, animationSpec = tween(200), label = "avatarCrossfade", modifier = modifier) { shown ->
        FaceImage(shown, context, Modifier.fillMaxSize())
    }
}

@Composable
private fun FaceImage(reaction: AvatarReaction, context: Context, modifier: Modifier) {
    val bitmap = remember(reaction) { AvatarBitmaps.load(context, reaction) }
    if (bitmap != null) {
        val image = remember(bitmap) { bitmap.asImageBitmap() }
        Image(
            bitmap = image,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = modifier,
        )
    }
}
