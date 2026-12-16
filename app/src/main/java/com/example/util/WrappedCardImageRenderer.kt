package com.example.util

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import com.example.data.artwork.ArtworkUidResolver
import com.example.data.artwork.ArtworkVaultRegistry
import com.example.data.discovery.WrappedReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

enum class WrappedShareCardKind(val label: String) {
    SUMMARY_POSTER("Summary Poster"),
    TOP_SONG("Top Song Card"),
    TOP_ARTIST("Top Artist Card"),
    ARCHETYPE("Sound Persona Card")
}

/**
 * Renders 1080x1920 vertical PNG story cards for AfterLife Wrapped and shares them via
 * Android's zero-permission [FileProvider] + [Intent.ACTION_SEND] sheet.
 */
object WrappedCardImageRenderer {

    private const val CARD_WIDTH = 1080
    private const val CARD_HEIGHT = 1920
    private const val SHARE_SUBDIR = "wrapped_shares"

    suspend fun renderAndShareCard(
        context: Context,
        report: WrappedReport,
        kind: WrappedShareCardKind = WrappedShareCardKind.SUMMARY_POSTER
    ): Result<Uri> = runCatching {
        val pngFile = withContext(Dispatchers.IO) {
            val bitmap = renderCardBitmap(context, report, kind)
            try {
                writeBitmapToShareCache(context, bitmap, report.period.key, kind)
            } finally {
                bitmap.recycle()
            }
        }
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            pngFile
        )
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(
                Intent.EXTRA_TEXT,
                "My ${report.title} on AfterLife — ${report.totalMinutes} minutes • ${report.archetype.title}"
            )
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(shareIntent, "Share ${report.title}").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
        uri
    }

    fun renderCardBitmap(
        context: Context,
        report: WrappedReport,
        kind: WrappedShareCardKind = WrappedShareCardKind.SUMMARY_POSTER
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(CARD_WIDTH, CARD_HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val primaryColor = report.aura.primaryArgb.toInt()
        val secondaryColor = report.aura.secondaryArgb.toInt()
        val tertiaryColor = report.aura.tertiaryArgb.toInt()

        // 1. Rich layered aura canvas
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, CARD_WIDTH.toFloat(), CARD_HEIGHT.toFloat(),
                intArrayOf(
                    blendDark(primaryColor, 0.45f),
                    Color.rgb(10, 12, 18),
                    blendDark(tertiaryColor, 0.40f)
                ),
                floatArrayOf(0f, 0.56f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, CARD_WIDTH.toFloat(), CARD_HEIGHT.toFloat(), bgPaint)

        // Glowing organic aura orbs
        drawAuraGlow(canvas, CARD_WIDTH * 0.2f, CARD_HEIGHT * 0.18f, 640f, primaryColor, 155)
        drawAuraGlow(canvas, CARD_WIDTH * 0.86f, CARD_HEIGHT * 0.42f, 560f, secondaryColor, 130)
        drawAuraGlow(canvas, CARD_WIDTH * 0.35f, CARD_HEIGHT * 0.84f, 620f, tertiaryColor, 120)

        // Header eyebrow + Period title
        val eyebrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(215, 255, 255, 255)
            textSize = 32f
            letterSpacing = 0.22f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        canvas.drawText("AFTERLIFE WRAPPED", 84f, 138f, eyebrowPaint)

        val pillRect = RectF(CARD_WIDTH - 340f, 92f, CARD_WIDTH - 84f, 154f)
        val pillBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(48, 255, 255, 255)
        }
        canvas.drawRoundRect(pillRect, 31f, 31f, pillBg)
        val pillText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 26f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        canvas.drawText(report.period.shortLabel.uppercase(), pillRect.centerX(), pillRect.centerY() + 9f, pillText)

        when (kind) {
            WrappedShareCardKind.TOP_SONG -> drawTopSongPoster(context, canvas, report, secondaryColor)
            WrappedShareCardKind.TOP_ARTIST -> drawTopArtistPoster(context, canvas, report, secondaryColor)
            WrappedShareCardKind.ARCHETYPE -> drawArchetypePoster(canvas, report, primaryColor, secondaryColor)
            WrappedShareCardKind.SUMMARY_POSTER -> drawSummaryPoster(context, canvas, report, secondaryColor)
        }

        // Footer bar
        val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(46, 255, 255, 255)
            strokeWidth = 2f
        }
        canvas.drawLine(84f, CARD_HEIGHT - 160f, CARD_WIDTH - 84f, CARD_HEIGHT - 160f, dividerPaint)

        val brandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 34f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val tagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(185, 255, 255, 255)
            textSize = 28f
            textAlign = Paint.Align.RIGHT
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        canvas.drawText("afterlife", 84f, CARD_HEIGHT - 98f, brandPaint)
        canvas.drawText(report.aura.moodTitle, CARD_WIDTH - 84f, CARD_HEIGHT - 98f, tagPaint)

        return bitmap
    }

    private fun drawSummaryPoster(
        context: Context,
        canvas: Canvas,
        report: WrappedReport,
        accentColor: Int
    ) {
        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 78f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        drawMultilineText(canvas, report.title, titlePaint, 84f, 182f, CARD_WIDTH - 168, 2)

        // Hero cover art + minutes stat row
        val artRect = RectF(84f, 340f, 444f, 700f)
        val artPath = report.topSongs.firstOrNull()?.coverArtPath
            ?: report.topArtists.firstOrNull()?.coverArtHint
        drawRoundedArtwork(context, canvas, artPath, artRect, 44f, accentColor)

        val statLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(185, 255, 255, 255)
            textSize = 28f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val statValuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 70f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val statX = 486f
        canvas.drawText("MINUTES LISTENED", statX, 410f, statLabelPaint)
        canvas.drawText("%,d".format(report.totalMinutes), statX, 492f, statValuePaint)

        canvas.drawText("SONGS • ARTISTS", statX, 578f, statLabelPaint)
        val subStatPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 44f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        canvas.drawText("${report.uniqueSongCount}  •  ${report.uniqueArtistCount}", statX, 636f, subStatPaint)

        val genreChip = report.topGenres.firstOrNull()?.name ?: report.peakTimeSlot.label
        val chipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(215, 255, 255, 255)
            textSize = 30f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        canvas.drawText(genreChip, statX, 686f, chipPaint)

        // Glass card for Top Artists & Top Songs
        val cardRect = RectF(72f, 756f, CARD_WIDTH - 72f, 1510f)
        val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(30, 255, 255, 255)
        }
        canvas.drawRoundRect(cardRect, 44f, 44f, glassPaint)

        val colHeaderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(210, 255, 255, 255)
            textSize = 28f
            letterSpacing = 0.14f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val rankPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = lightenColor(accentColor, 0.35f)
            textSize = 36f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val itemPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 36f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val itemSubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(180, 255, 255, 255)
            textSize = 26f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }

        // Top 5 Artists section
        canvas.drawText("TOP ARTISTS", 116f, 830f, colHeaderPaint)
        var y = 892f
        report.topArtists.take(5).forEachIndexed { idx, artist ->
            canvas.drawText("${idx + 1}", 116f, y, rankPaint)
            canvas.drawText(ellipsize(artist.name, 26), 172f, y, itemPaint)
            val minsLabel = "${artist.listenMinutes}m"
            val rightPaint = Paint(itemSubPaint).apply { textAlign = Paint.Align.RIGHT }
            canvas.drawText(minsLabel, CARD_WIDTH - 116f, y, rightPaint)
            y += 58f
        }

        // Top 5 Songs section
        canvas.drawText("TOP SONGS", 116f, 1212f, colHeaderPaint)
        y = 1272f
        report.topSongs.take(5).forEachIndexed { idx, song ->
            canvas.drawText("${idx + 1}", 116f, y, rankPaint)
            canvas.drawText(ellipsize("${song.title} — ${song.artist}", 32), 172f, y, itemPaint)
            y += 48f
        }

        // Archetype badge footer card
        val personaRect = RectF(72f, 1548f, CARD_WIDTH - 72f, 1714f)
        val personaBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(46, 255, 255, 255)
        }
        canvas.drawRoundRect(personaRect, 36f, 36f, personaBg)
        canvas.drawText("LISTENING PERSONA", 116f, 1604f, colHeaderPaint)
        val personaTitle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 44f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        canvas.drawText(report.archetype.title, 116f, 1666f, personaTitle)
    }

    private fun drawTopSongPoster(
        context: Context,
        canvas: Canvas,
        report: WrappedReport,
        accentColor: Int
    ) {
        val topSong = report.topSongs.firstOrNull()
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = lightenColor(accentColor, 0.35f)
            textSize = 36f
            letterSpacing = 0.16f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        canvas.drawText("#1 SONG OF ${report.period.shortLabel.uppercase()}", 84f, 256f, labelPaint)

        val artRect = RectF(160f, 330f, 920f, 1090f)
        drawRoundedArtwork(context, canvas, topSong?.coverArtPath, artRect, 64f, accentColor)

        val songTitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 76f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        drawMultilineText(canvas, topSong?.title ?: "Your Top Track", songTitlePaint, 84f, 1160f, CARD_WIDTH - 168, 2)

        val artistPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(215, 255, 255, 255)
            textSize = 44f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        canvas.drawText(ellipsize(topSong?.artist ?: "", 30), 84f, 1390f, artistPaint)

        val statsPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 48f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val plays = topSong?.playCount ?: 0
        val mins = topSong?.listenMinutes ?: 0L
        canvas.drawText("$plays plays  •  $mins minutes on repeat", 84f, 1510f, statsPaint)
    }

    private fun drawTopArtistPoster(
        context: Context,
        canvas: Canvas,
        report: WrappedReport,
        accentColor: Int
    ) {
        val topArtist = report.topArtists.firstOrNull()
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = lightenColor(accentColor, 0.35f)
            textSize = 36f
            letterSpacing = 0.16f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        canvas.drawText("#1 ARTIST OF ${report.period.shortLabel.uppercase()}", 84f, 256f, labelPaint)

        val artRect = RectF(180f, 330f, 900f, 1050f)
        val topArtistPortrait = topArtist?.name?.let { name ->
            ArtworkVaultRegistry.store?.peekArtistPortrait(name)?.portraitUrl
        } ?: topArtist?.coverArtHint
        drawRoundedArtwork(context, canvas, topArtistPortrait, artRect, 360f, accentColor)

        val namePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 84f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        drawMultilineText(canvas, topArtist?.name ?: "Your Top Artist", namePaint, 84f, 1140f, CARD_WIDTH - 168, 2)

        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(225, 255, 255, 255)
            textSize = 44f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val share = topArtist?.sharePercent ?: 0
        val mins = topArtist?.listenMinutes ?: 0L
        canvas.drawText("$mins minutes  •  $share% of your listening", 84f, 1410f, subPaint)
    }

    private fun drawArchetypePoster(
        canvas: Canvas,
        report: WrappedReport,
        primaryColor: Int,
        secondaryColor: Int
    ) {
        // Large aura orb centerpiece
        drawAuraGlow(canvas, CARD_WIDTH / 2f, 640f, 380f, secondaryColor, 230)
        drawAuraGlow(canvas, CARD_WIDTH / 2f, 640f, 260f, primaryColor, 240)

        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(215, 255, 255, 255)
            textSize = 34f
            letterSpacing = 0.2f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        canvas.drawText("MY SOUND PERSONA", 84f, 1080f, labelPaint)

        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 86f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        drawMultilineText(canvas, report.archetype.title, titlePaint, 84f, 1130f, CARD_WIDTH - 168, 2)

        val descPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(220, 255, 255, 255)
            textSize = 40f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        drawMultilineText(canvas, report.archetype.description, descPaint, 84f, 1380f, CARD_WIDTH - 168, 4)

        val proofPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = lightenColor(secondaryColor, 0.4f)
            textSize = 34f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        canvas.drawText(ellipsize(report.archetypeProof, 44), 84f, 1650f, proofPaint)
    }

    private fun drawAuraGlow(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        color: Int,
        centerAlpha: Int
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx, cy, radius,
                intArrayOf(
                    Color.argb(centerAlpha, Color.red(color), Color.green(color), Color.blue(color)),
                    Color.argb(0, Color.red(color), Color.green(color), Color.blue(color))
                ),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, radius, paint)
    }

    private fun drawRoundedArtwork(
        context: Context,
        canvas: Canvas,
        artPath: String?,
        rect: RectF,
        cornerRadius: Float,
        fallbackColor: Int
    ) {
        val artBitmap = loadArtworkBitmap(
            context = context,
            path = artPath,
            reqWidthPx = rect.width().toInt().coerceAtLeast(128),
            reqHeightPx = rect.height().toInt().coerceAtLeast(128)
        )
        val clipPath = Path().apply { addRoundRect(rect, cornerRadius, cornerRadius, Path.Direction.CW) }
        canvas.save()
        canvas.clipPath(clipPath)
        if (artBitmap != null) {
            val src = centerCropRect(artBitmap.width, artBitmap.height, rect.width(), rect.height())
            canvas.drawBitmap(artBitmap, src, rect, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            artBitmap.recycle()
        } else {
            val fallbackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    rect.left, rect.top, rect.right, rect.bottom,
                    fallbackColor, blendDark(fallbackColor, 0.35f), Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(rect, fallbackPaint)
            val notePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(180, 255, 255, 255)
                textSize = rect.width() * 0.34f
                textAlign = Paint.Align.CENTER
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            }
            canvas.drawText("♪", rect.centerX(), rect.centerY() + rect.height() * 0.12f, notePaint)
        }
        canvas.restore()

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
            color = Color.argb(72, 255, 255, 255)
        }
        canvas.drawRoundRect(rect, cornerRadius, cornerRadius, borderPaint)
    }

    private const val MAX_ARTWORK_INPUT_BYTES = 8 * 1024 * 1024

    private fun loadArtworkBitmap(
        context: Context,
        path: String?,
        reqWidthPx: Int = 760,
        reqHeightPx: Int = 760
    ): Bitmap? {
        if (path.isNullOrBlank()) return null
        val maxW = reqWidthPx.coerceIn(64, CARD_WIDTH)
        val maxH = reqHeightPx.coerceIn(64, CARD_WIDTH)
        return runCatching {
            when {
                path.startsWith("http://", ignoreCase = true) || path.startsWith("https://", ignoreCase = true) -> {
                    // Fast zero-bandwidth Vault lookup before touching HTTP
                    val uid = ArtworkUidResolver.resolve(path)?.uid
                    val vaultFile = uid?.let { ArtworkVaultRegistry.store?.peekFile(it) }
                    if (vaultFile != null && vaultFile.exists() && vaultFile.length() in 1L..MAX_ARTWORK_INPUT_BYTES.toLong()) {
                        return@runCatching decodeSampledFile(vaultFile.absolutePath, maxW, maxH)
                    }
                    val conn = (URL(path).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 4_000
                        readTimeout = 4_000
                    }
                    try {
                        if (conn.responseCode in 200..299) {
                            val bytes = conn.inputStream.use { readBoundedBytes(it, MAX_ARTWORK_INPUT_BYTES) }
                                ?: return@runCatching null
                            decodeSampledByteArray(bytes, maxW, maxH)
                        } else null
                    } finally {
                        conn.disconnect()
                    }
                }
                path.startsWith("content://", ignoreCase = true) -> {
                    val bytes = context.contentResolver.openInputStream(Uri.parse(path))?.use {
                        readBoundedBytes(it, MAX_ARTWORK_INPUT_BYTES)
                    } ?: return@runCatching null
                    decodeSampledByteArray(bytes, maxW, maxH)
                }
                else -> {
                    val filePath = if (path.startsWith("file://", ignoreCase = true)) {
                        Uri.parse(path).path
                    } else path
                    val file = filePath?.takeIf { it.isNotBlank() }?.let(::File)
                    if (file != null && file.exists() && file.length() in 1L..MAX_ARTWORK_INPUT_BYTES.toLong()) {
                        decodeSampledFile(file.absolutePath, maxW, maxH)
                    } else null
                }
            }
        }.getOrNull()
    }

    internal fun calculateInSampleSize(srcWidth: Int, srcHeight: Int, reqWidth: Int, reqHeight: Int): Int {
        if (srcWidth <= 0 || srcHeight <= 0 || reqWidth <= 0 || reqHeight <= 0) return 1
        var inSampleSize = 1
        if (srcHeight > reqHeight || srcWidth > reqWidth) {
            val halfHeight = srcHeight / 2
            val halfWidth = srcWidth / 2
            while ((halfHeight / inSampleSize) >= reqHeight && (halfWidth / inSampleSize) >= reqWidth) {
                inSampleSize *= 2
            }
        }
        return inSampleSize.coerceAtLeast(1)
    }

    private fun decodeSampledFile(filePath: String, reqWidth: Int, reqHeight: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(filePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val opts = BitmapFactory.Options().apply {
            inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, reqWidth, reqHeight)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeFile(filePath, opts)
    }

    private fun decodeSampledByteArray(bytes: ByteArray, reqWidth: Int, reqHeight: Int): Bitmap? {
        if (bytes.isEmpty()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val opts = BitmapFactory.Options().apply {
            inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, reqWidth, reqHeight)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    private fun readBoundedBytes(stream: java.io.InputStream, maxBytes: Int): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = stream.read(buf)
            if (read == -1) break
            total += read
            if (total > maxBytes) return null
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    private fun writeBitmapToShareCache(
        context: Context,
        bitmap: Bitmap,
        periodKey: String,
        kind: WrappedShareCardKind
    ): File {
        val dir = File(context.cacheDir, SHARE_SUBDIR).apply { mkdirs() }
        // Keep cache clean (retain last 8 cards)
        dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(8)?.forEach {
            runCatching { it.delete() }
        }
        val safeKey = periodKey.replace(Regex("[^A-Za-z0-9_-]"), "_")
        val file = File(dir, "afterlife_wrapped_${safeKey}_${kind.name.lowercase()}_${System.currentTimeMillis()}.png")
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 95, out)
            out.flush()
        }
        return file
    }

    private fun drawMultilineText(
        canvas: Canvas,
        text: String,
        paint: TextPaint,
        x: Float,
        y: Float,
        width: Int,
        maxLines: Int
    ) {
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setMaxLines(maxLines)
            .build()
        canvas.save()
        canvas.translate(x, y)
        layout.draw(canvas)
        canvas.restore()
    }

    private fun centerCropRect(srcW: Int, srcH: Int, dstW: Float, dstH: Float): Rect {
        val srcAspect = srcW.toFloat() / srcH.coerceAtLeast(1)
        val dstAspect = dstW / dstH.coerceAtLeast(1f)
        return if (srcAspect > dstAspect) {
            val cropW = (srcH * dstAspect).toInt()
            val left = ((srcW - cropW) / 2).coerceAtLeast(0)
            Rect(left, 0, left + cropW, srcH)
        } else {
            val cropH = (srcW / dstAspect).toInt()
            val top = ((srcH - cropH) / 2).coerceAtLeast(0)
            Rect(0, top, srcW, top + cropH)
        }
    }

    private fun blendDark(color: Int, factor: Float): Int {
        val r = (Color.red(color) * factor).toInt().coerceIn(0, 255)
        val g = (Color.green(color) * factor).toInt().coerceIn(0, 255)
        val b = (Color.blue(color) * factor).toInt().coerceIn(0, 255)
        return Color.rgb(r, g, b)
    }

    private fun lightenColor(color: Int, fraction: Float): Int {
        val r = (Color.red(color) + (255 - Color.red(color)) * fraction).toInt().coerceIn(0, 255)
        val g = (Color.green(color) + (255 - Color.green(color)) * fraction).toInt().coerceIn(0, 255)
        val b = (Color.blue(color) + (255 - Color.blue(color)) * fraction).toInt().coerceIn(0, 255)
        return Color.rgb(r, g, b)
    }

    private fun ellipsize(text: String, maxChars: Int): String =
        if (text.length <= maxChars) text else text.take((maxChars - 1).coerceAtLeast(1)) + "…"
}
