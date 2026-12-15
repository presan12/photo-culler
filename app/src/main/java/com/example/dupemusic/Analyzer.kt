package com.example.dupemusic

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

class Analyzer(private val maxSide: Int) {
    private val detector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
            .setMinFaceSize(0.10f)
            .build()
    )

    fun close() {
        detector.close()
    }

    private fun decode(cr: ContentResolver, uri: Uri): Bitmap? {
        return try {
            val src = ImageDecoder.createSource(cr, uri)
            ImageDecoder.decodeBitmap(src) { d, info, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val w = info.size.width
                val h = info.size.height
                val big = max(w, h)
                if (big > maxSide) {
                    val s = maxSide.toDouble() / big
                    d.setTargetSize(max(1, (w * s).toInt()), max(1, (h * s).toInt()))
                }
            }
        } catch (e: Throwable) {
            null
        }
    }

    private fun lapVar(g: FloatArray, w: Int, h: Int, x0: Int, y0: Int, x1: Int, y1: Int): Double {
        val xa = max(1, x0)
        val xb = min(w - 1, x1)
        val ya = max(1, y0)
        val yb = min(h - 1, y1)
        var n = 0
        var s = 0.0
        var s2 = 0.0
        for (y in ya until yb) {
            val r = y * w
            for (x in xa until xb) {
                val i = r + x
                val l = (4f * g[i] - g[i - 1] - g[i + 1] - g[i - w] - g[i + w]).toDouble()
                s += l
                s2 += l * l
                n++
            }
        }
        if (n == 0) return 0.0
        val m = s / n
        return s2 / n - m * m
    }

    private fun small(bmp: Bitmap, tw: Int, th: Int): IntArray {
        val mid = Bitmap.createScaledBitmap(bmp, 96, 96, true)
        val s = Bitmap.createScaledBitmap(mid, tw, th, true)
        val p = IntArray(tw * th)
        s.getPixels(p, 0, tw, 0, 0, tw, th)
        if (mid !== bmp) mid.recycle()
        if (s !== mid && s !== bmp) s.recycle()
        return p
    }

    private fun gray(p: Int): Float {
        val r = (p shr 16) and 255
        val g = (p shr 8) and 255
        val b = p and 255
        return 0.299f * r + 0.587f * g + 0.114f * b
    }

    fun analyze(cr: ContentResolver, photo: Photo): Analysis? {
        val bmp = decode(cr, photo.uri) ?: return null
        try {
            return compute(bmp)
        } catch (e: Throwable) {
            return null
        } finally {
            bmp.recycle()
        }
    }

    private fun compute(bmp: Bitmap): Analysis {
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        val g = FloatArray(w * h)
        var sum = 0.0
        var dark = 0
        var bright = 0
        for (i in px.indices) {
            val v = gray(px[i])
            g[i] = v
            sum += v
            if (v < 35f) dark++
            if (v > 245f) bright++
        }
        val total = (w * h).toDouble()
        val meanLum = sum / total
        val darkFrac = dark / total
        val brightFrac = bright / total

        var gx2 = 0.0
        var gy2 = 0.0
        for (y in 1 until h - 1) {
            val r = y * w
            for (x in 1 until w - 1) {
                val i = r + x
                val dx = (g[i + 1] - g[i - 1]).toDouble()
                val dy = (g[i + w] - g[i - w]).toDouble()
                gx2 += dx * dx
                gy2 += dy * dy
            }
        }
        val anis = (max(gx2, gy2) + 1.0) / (min(gx2, gy2) + 1.0)

        val tiles = ArrayList<Double>()
        for (ty in 0 until 4) {
            for (tx in 0 until 4) {
                tiles.add(lapVar(g, w, h, tx * w / 4, ty * h / 4, (tx + 1) * w / 4, (ty + 1) * h / 4))
            }
        }
        tiles.sortDescending()
        val sharp = tiles.take(4).average()

        val faces: List<Face> = try {
            Tasks.await(detector.process(InputImage.fromBitmap(bmp, 0)))
        } catch (e: Exception) {
            emptyList()
        }
        var closed = 0
        var faceSharpSum = 0.0
        var smileSum = 0.0
        var smileN = 0
        for (f in faces) {
            val b = f.boundingBox
            faceSharpSum += lapVar(g, w, h, b.left, b.top, b.right, b.bottom)
            val l = f.leftEyeOpenProbability
            val r = f.rightEyeOpenProbability
            if (l != null && r != null && l < 0.3f && r < 0.3f) closed++
            val sm = f.smilingProbability
            if (sm != null) {
                smileSum += sm
                smileN++
            }
        }
        val nf = faces.size
        val faceSharp = if (nf > 0) faceSharpSum / nf else 0.0
        val eyesOpen = if (nf > 0) (nf - closed).toDouble() / nf else 1.0
        val smile = if (smileN > 0) smileSum / smileN else -1.0

        val tooDark = meanLum < 55 || darkFrac > 0.55
        val tooBright = meanLum > 200 || brightFrac > 0.25
        var exposure = (1.0 - abs(meanLum - 125.0) / 140.0).coerceIn(0.0, 1.0)
        exposure *= (1.0 - min(0.5, brightFrac))

        val sharpN = ((ln(max(sharp, 1.0)) - ln(25.0)) / (ln(500.0) - ln(25.0))).coerceIn(0.0, 1.0)
        var score = if (nf > 0) {
            val faceN = 0.7 * eyesOpen + 0.3 * max(smile, 0.0)
            0.45 * sharpN + 0.20 * exposure + 0.35 * faceN
        } else {
            0.65 * sharpN + 0.35 * exposure
        }
        if (closed > 0) score *= 0.75

        val p24 = small(bmp, 24, 24)
        var mean = 0.0
        var ar = 0.0
        var ag = 0.0
        var ab = 0.0
        val tg = FloatArray(p24.size)
        for (i in p24.indices) {
            tg[i] = gray(p24[i])
            mean += tg[i]
            ar += (p24[i] shr 16) and 255
            ag += (p24[i] shr 8) and 255
            ab += p24[i] and 255
        }
        val n = p24.size.toDouble()
        mean /= n
        var vr = 0.0
        for (v in tg) vr += (v - mean) * (v - mean)
        val sd = sqrt(vr / n)
        val thumb = FloatArray(tg.size)
        if (sd > 1e-3) {
            for (i in tg.indices) thumb[i] = ((tg[i] - mean) / sd).toFloat()
        }

        val p9 = small(bmp, 9, 8)
        var hash = 0L
        for (y in 0 until 8) {
            for (x in 0 until 8) {
                hash = hash shl 1
                if (gray(p9[y * 9 + x]) > gray(p9[y * 9 + x + 1])) hash = hash or 1L
            }
        }

        return Analysis(
            score = (score * 100).roundToInt().coerceIn(0, 100),
            sharpness = sharp,
            faceSharp = faceSharp,
            anisotropy = anis,
            meanLum = meanLum,
            exposure = exposure,
            tooDark = tooDark,
            tooBright = tooBright,
            faces = nf,
            closedFaces = closed,
            eyesOpen = eyesOpen,
            smile = smile,
            hash = hash,
            thumb = thumb,
            avgR = ar / n,
            avgG = ag / n,
            avgB = ab / n,
            aspect = w.toDouble() / h
        )
    }
}

suspend fun analyzeAll(
    cr: ContentResolver,
    photos: List<Photo>,
    accurate: Boolean,
    onProgress: (Int, Int) -> Unit
): List<Scored> = coroutineScope {
    val an = Analyzer(if (accurate) 1280 else 800)
    val sem = Semaphore(3)
    val done = AtomicInteger(0)
    val res = photos.map { p ->
        async(Dispatchers.Default) {
            sem.withPermit {
                val a = an.analyze(cr, p)
                onProgress(done.incrementAndGet(), photos.size)
                if (a != null) Scored(p, a) else null
            }
        }
    }.awaitAll().filterNotNull()
    an.close()
    res
}

// end of Analyzer.kt
