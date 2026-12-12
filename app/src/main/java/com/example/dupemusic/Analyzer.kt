package com.example.dupemusic

import android.content.ContentResolver
import android.content.ContentUris
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.MediaStore
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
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

data class Folder(val id: Long, val name: String, val path: String, val count: Int)

data class Photo(
    val id: Long,
    val uri: Uri,
    val name: String,
    val folder: String,
    val takenMs: Long,
    val size: Long,
    val width: Int,
    val height: Int
)

data class Analysis(
    val score: Int,
    val sharpness: Double,
    val anisotropy: Double,
    val meanLum: Double,
    val tooDark: Boolean,
    val tooBright: Boolean,
    val faces: Int,
    val closedFaces: Int,
    val hash: Long
)

class Scored(val photo: Photo, val a: Analysis)

class PhotoGroup(val items: List<Scored>)

object PhotoLibrary {

    fun listFolders(cr: ContentResolver): List<Folder> {
        val names = LinkedHashMap<Long, String>()
        val paths = HashMap<Long, String>()
        val counts = HashMap<Long, Int>()
        val proj = arrayOf(
            MediaStore.Images.Media.BUCKET_ID,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
            MediaStore.Images.Media.RELATIVE_PATH
        )
        cr.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, proj, null, null, null)?.use { c ->
            val idCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_ID)
            val nameCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
            val pathCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.RELATIVE_PATH)
            while (c.moveToNext()) {
                val id = c.getLong(idCol)
                if (!names.containsKey(id)) {
                    names[id] = c.getString(nameCol) ?: "Unknown"
                    paths[id] = c.getString(pathCol) ?: ""
                }
                counts[id] = (counts[id] ?: 0) + 1
            }
        }
        return names.map { (id, name) -> Folder(id, name, paths[id] ?: "", counts[id] ?: 0) }
            .sortedByDescending { it.count }
    }

    fun listPhotos(cr: ContentResolver, folderIds: Set<Long>): List<Photo> {
        if (folderIds.isEmpty()) return emptyList()
        val out = ArrayList<Photo>()
        val proj = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
            MediaStore.Images.Media.DATE_TAKEN,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.WIDTH,
            MediaStore.Images.Media.HEIGHT
        )
        val sel = "${MediaStore.Images.Media.BUCKET_ID} IN (${folderIds.joinToString(",")})"
        cr.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, proj, sel, null, null)?.use { c ->
            val idCol = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val nameCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
            val folderCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
            val takenCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_TAKEN)
            val addedCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
            val sizeCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)
            val wCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.WIDTH)
            val hCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.HEIGHT)
            while (c.moveToNext()) {
                val id = c.getLong(idCol)
                val size = c.getLong(sizeCol)
                if (size <= 0) continue
                var taken = c.getLong(takenCol)
                if (taken <= 0) taken = c.getLong(addedCol) * 1000
                out.add(
                    Photo(
                        id,
                        ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id),
                        c.getString(nameCol) ?: "photo",
                        c.getString(folderCol) ?: "",
                        taken,
                        size,
                        c.getInt(wCol),
                        c.getInt(hCol)
                    )
                )
            }
        }
        return out
    }
}

class Analyzer {

    private val detector: FaceDetector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
            .setMinFaceSize(0.12f)
            .build()
    )

    fun close() {
        detector.close()
    }

    private fun decode(cr: ContentResolver, uri: Uri, maxSide: Int): Bitmap? {
        return try {
            val src = ImageDecoder.createSource(cr, uri)
            ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val w = info.size.width
                val h = info.size.height
                val big = max(w, h)
                if (big > maxSide) {
                    val s = maxSide.toDouble() / big
                    decoder.setTargetSize(max(1, (w * s).toInt()), max(1, (h * s).toInt()))
                }
            }
        } catch (e: Throwable) {
            null
        }
    }

    fun analyze(cr: ContentResolver, p: Photo): Analysis? {
        val bmp = decode(cr, p.uri, 800) ?: return null
        try {
            val w = bmp.width
            val h = bmp.height
            if (w < 16 || h < 16) return null
            val px = IntArray(w * h)
            bmp.getPixels(px, 0, w, 0, 0, w, h)

            val gray = IntArray(w * h)
            var sum = 0.0
            var dark = 0
            var bright = 0
            for (i in px.indices) {
                val c = px[i]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                val y = (r * 299 + g * 587 + b * 114) / 1000
                gray[i] = y
                sum += y
                if (y < 30) dark++
                if (y > 240) bright++
            }
            val n = (w * h).toDouble()
            val mean = sum / n
            val darkFrac = dark / n
            val brightFrac = bright / n

            // Sharpness: Laplacian variance per tile, average of the best quarter of tiles
            val tiles = 4
            val tSum = DoubleArray(tiles * tiles)
            val tSq = DoubleArray(tiles * tiles)
            val tCnt = IntArray(tiles * tiles)
            var gxSum = 0.0
            var gySum = 0.0
            for (y in 1 until h - 1) {
                val ty = min(tiles - 1, y * tiles / h)
                for (x in 1 until w - 1) {
                    val i = y * w + x
                    val lap = (4 * gray[i] - gray[i - 1] - gray[i + 1] - gray[i - w] - gray[i + w]).toDouble()
                    val t = ty * tiles + min(tiles - 1, x * tiles / w)
                    tSum[t] += lap
                    tSq[t] += lap * lap
                    tCnt[t]++
                    gxSum += abs(gray[i + 1] - gray[i - 1]).toDouble()
                    gySum += abs(gray[i + w] - gray[i - w]).toDouble()
                }
            }
            val vars = DoubleArray(tiles * tiles) { t ->
                if (tCnt[t] == 0) 0.0 else {
                    val m = tSum[t] / tCnt[t]
                    tSq[t] / tCnt[t] - m * m
                }
            }.sortedDescending()
            val sharp = vars.take(4).average()
            val aniso = max(gxSum, gySum) / (min(gxSum, gySum) + 1.0)

            // Faces and eyes
            var faces = 0
            var closed = 0
            try {
                val result = Tasks.await(detector.process(InputImage.fromBitmap(bmp, 0)))
                for (f in result) {
                    faces++
                    val l = f.leftEyeOpenProbability
                    val r = f.rightEyeOpenProbability
                    if (l != null && r != null && l < 0.3f && r < 0.3f) closed++
                }
            } catch (e: Exception) {
                // face check failed for this photo: ignore
            }

            val tooDark = mean < 55 || darkFrac > 0.55
            val tooBright = mean > 200 || brightFrac > 0.25

            val sharpN = ((ln(sharp + 1.0) - ln(20.0)) / (ln(400.0) - ln(20.0))).coerceIn(0.0, 1.0)
            val expN = (1.0 - min(1.0, abs(mean - 120.0) / 100.0) * 0.6 -
                min(1.0, darkFrac + brightFrac) * 0.4).coerceIn(0.0, 1.0)
            var raw = if (faces > 0) {
                val faceN = (faces - closed).toDouble() / faces
                0.5 * sharpN + 0.25 * expN + 0.25 * faceN
            } else {
                0.65 * sharpN + 0.35 * expN
            }
            if (closed > 0) raw *= 0.7
            val score = (raw * 100).roundToInt().coerceIn(0, 100)

            return Analysis(
                score, sharp, aniso, mean, tooDark, tooBright, faces, closed,
                dHash(gray, w, h)
            )
        } finally {
            bmp.recycle()
        }
    }

    private fun dHash(gray: IntArray, w: Int, h: Int): Long {
        val cols = 9
        val rows = 8
        val cell = DoubleArray(cols * rows)
        for (ry in 0 until rows) {
            val y0 = ry * h / rows
            val y1 = max(y0 + 1, (ry + 1) * h / rows)
            for (cx in 0 until cols) {
                val x0 = cx * w / cols
                val x1 = max(x0 + 1, (cx + 1) * w / cols)
                var s = 0L
                var cnt = 0
                for (y in y0 until y1) {
                    for (x in x0 until x1) {
                        s += gray[y * w + x]
                        cnt++
                    }
                }
                cell[ry * cols + cx] = s.toDouble() / cnt
            }
        }
        var hash = 0L
        var bit = 0
        for (ry in 0 until rows) {
            for (cx in 0 until cols - 1) {
                if (cell[ry * cols + cx] > cell[ry * cols + cx + 1]) hash = hash or (1L shl bit)
                bit++
            }
        }
        return hash
    }
}

suspend fun analyzeAll(
    cr: ContentResolver,
    photos: List<Photo>,
    onProgress: (Int, Int) -> Unit
): List<Scored> = coroutineScope {
    val analyzer = Analyzer()
    val gate = Semaphore(3)
    val done = AtomicInteger(0)
    try {
        photos.map { p ->
            async(Dispatchers.Default) {
                gate.withPermit {
                    val a = analyzer.analyze(cr, p)
                    val d = done.incrementAndGet()
                    if (d % 5 == 0 || d == photos.size) onProgress(d, photos.size)
                    if (a == null) null else Scored(p, a)
                }
            }
        }.awaitAll().filterNotNull()
    } finally {
        analyzer.close()
    }
}

fun groupSimilar(items: List<Scored>): List<PhotoGroup> {
    val s = items.sortedBy { it.photo.takenMs }
    val n = s.size
    val parent = IntArray(n) { it }
    fun find(x: Int): Int {
        var a = x
        while (parent[a] != a) {
            parent[a] = parent[parent[a]]
            a = parent[a]
        }
        return a
    }
    for (i in 0 until n) {
        for (j in i + 1 until n) {
            val d = java.lang.Long.bitCount(s[i].a.hash xor s[j].a.hash)
            if (d > 10) continue
            val dt = abs(s[j].photo.takenMs - s[i].photo.takenMs)
            if (d <= 3 || dt <= 10 * 60 * 1000L) {
                val ri = find(i)
                val rj = find(j)
                if (ri != rj) parent[ri] = rj
            }
        }
    }
    val map = LinkedHashMap<Int, MutableList<Scored>>()
    for (i in 0 until n) map.getOrPut(find(i)) { mutableListOf() }.add(s[i])
    return map.values
        .filter { it.size > 1 }
        .map { g ->
            PhotoGroup(
                g.sortedWith(
                    compareByDescending<Scored> { it.a.score }.thenByDescending { it.photo.size }
                )
            )
        }
}
