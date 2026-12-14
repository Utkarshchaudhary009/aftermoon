package com.example.playback

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.net.Uri
import kotlin.math.abs

/**
 * Generates deterministic, Spotify-editorial atmospheric gradient artwork bitmaps whenever a
 * track has no embedded/remote cover art or an online cover request fails. Ensures the Android
 * 13+ MediaStyle notification card always displays a full-bleed colorized backdrop with rich
 * Material You dynamic accent tinting instead of an empty gray container.
 */
object NotificationArtworkFallback {

    const val SCHEME = "afterlife-art"
    const val HOST_FALLBACK = "fallback"
    private const val PARAM_SEED = "seed"

    private data class AtmosphericPalette(
        val topLeft: Int,
        val bottomRight: Int,
        val glowAccent: Int,
        val ridgeTint: Int
    )

    // Curated deep-cinematic palettes balanced for Android SystemUI's Material You color extractor
    // and crisp white title/transport legibility.
    private val palettes = listOf(
        // Coastal slate-teal & mist (inspired by moody indie photography)
        AtmosphericPalette(
            topLeft = Color.parseColor("#3E5B6B"),
            bottomRight = Color.parseColor("#18242C"),
            glowAccent = Color.parseColor("#7FB3CC"),
            ridgeTint = Color.parseColor("#2A414E")
        ),
        // Twilight violet & lavender dusk (echoing AfterLife's app icon)
        AtmosphericPalette(
            topLeft = Color.parseColor("#54437A"),
            bottomRight = Color.parseColor("#1B162B"),
            glowAccent = Color.parseColor("#B58CF0"),
            ridgeTint = Color.parseColor("#342852")
        ),
        // Warm terracotta & midnight umber
        AtmosphericPalette(
            topLeft = Color.parseColor("#7C4B3B"),
            bottomRight = Color.parseColor("#231614"),
            glowAccent = Color.parseColor("#E08E6D"),
            ridgeTint = Color.parseColor("#4D2D24")
        ),
        // Deep emerald pine & misty sage
        AtmosphericPalette(
            topLeft = Color.parseColor("#2F5C52"),
            bottomRight = Color.parseColor("#122421"),
            glowAccent = Color.parseColor("#6AC2AE"),
            ridgeTint = Color.parseColor("#1F3F38")
        ),
        // Cobalt dusk & steel indigo
        AtmosphericPalette(
            topLeft = Color.parseColor("#354C7C"),
            bottomRight = Color.parseColor("#141C30"),
            glowAccent = Color.parseColor("#7EA3F2"),
            ridgeTint = Color.parseColor("#233357")
        ),
        // Dusty rose & plum velvet
        AtmosphericPalette(
            topLeft = Color.parseColor("#6E3D58"),
            bottomRight = Color.parseColor("#22141E"),
            glowAccent = Color.parseColor("#D982B0"),
            ridgeTint = Color.parseColor("#47263A")
        ),
        // Golden amber & charcoal espresso
        AtmosphericPalette(
            topLeft = Color.parseColor("#735733"),
            bottomRight = Color.parseColor("#211A12"),
            glowAccent = Color.parseColor("#E0B36E"),
            ridgeTint = Color.parseColor("#4A3820")
        )
    )

    fun buildFallbackUri(title: String, artist: String): Uri {
        val seed = "${title.trim().lowercase()}|${artist.trim().lowercase()}"
        return Uri.Builder()
            .scheme(SCHEME)
            .authority(HOST_FALLBACK)
            .appendQueryParameter(PARAM_SEED, seed)
            .build()
    }

    fun isFallbackUri(uri: Uri): Boolean {
        return uri.scheme.equals(SCHEME, ignoreCase = true)
    }

    fun renderAtmosphericBackdrop(
        seed: String,
        sizePx: Int,
        config: Bitmap.Config
    ): Bitmap {
        val dim = sizePx.coerceIn(192, 512)
        val safeConfig = if (config == Bitmap.Config.HARDWARE) Bitmap.Config.ARGB_8888 else config
        val bitmap = Bitmap.createBitmap(dim, dim, safeConfig)
        val canvas = Canvas(bitmap)
        val hash = abs(seed.hashCode())
        val palette = palettes[hash % palettes.size]
        val w = dim.toFloat()
        val h = dim.toFloat()

        // 1. Base diagonal atmospheric gradient
        val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w, h,
                palette.topLeft,
                palette.bottomRight,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, basePaint)

        // 2. Soft upper-right luminous bloom (feeds Material You dynamic accent)
        val bloomOffsetX = w * (0.64f + ((hash / 7) % 14) * 0.01f)
        val bloomOffsetY = h * (0.24f + ((hash / 13) % 12) * 0.01f)
        val bloomPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                bloomOffsetX,
                bloomOffsetY,
                w * 0.65f,
                intArrayOf(
                    applyAlpha(palette.glowAccent, 140),
                    applyAlpha(palette.glowAccent, 42),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, bloomPaint)

        // 3. Layered organic horizon waves echoing AfterLife's brand icon silhouette
        val waveBackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = applyAlpha(palette.ridgeTint, 155)
            style = Paint.Style.FILL
        }
        val waveBack = Path().apply {
            moveTo(0f, h * 0.62f)
            cubicTo(w * 0.28f, h * 0.46f, w * 0.56f, h * 0.72f, w, h * 0.50f)
            lineTo(w, h)
            lineTo(0f, h)
            close()
        }
        canvas.drawPath(waveBack, waveBackPaint)

        val waveFrontPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = applyAlpha(palette.bottomRight, 185)
            style = Paint.Style.FILL
        }
        val waveFront = Path().apply {
            moveTo(0f, h * 0.74f)
            cubicTo(w * 0.34f, h * 0.60f, w * 0.68f, h * 0.86f, w, h * 0.70f)
            lineTo(w, h)
            lineTo(0f, h)
            close()
        }
        canvas.drawPath(waveFront, waveFrontPaint)

        // 4. Subtle vignette along left edge to maximize white title/artist contrast
        val leftScrim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w * 0.55f, 0f,
                Color.argb(72, 0, 0, 0),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, leftScrim)

        return bitmap
    }

    private fun applyAlpha(color: Int, alpha: Int): Int {
        return Color.argb(
            alpha.coerceIn(0, 255),
            Color.red(color),
            Color.green(color),
            Color.blue(color)
        )
    }
}
