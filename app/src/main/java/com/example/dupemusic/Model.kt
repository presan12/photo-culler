package com.example.dupemusic

import android.content.ContentResolver
import android.content.ContentUris
import android.net.Uri
import android.provider.MediaStore

class Folder(val id: Long, val name: String, val path: String, val count: Int)

class Photo(
    val id: Long,
    val uri: Uri,
    val name: String,
    val size: Long,
    val width: Int,
    val height: Int,
    val takenMs: Long
)

class Analysis(
    val score: Int,
    val sharpness: Double,
    val faceSharp: Double,
    val anisotropy: Double,
    val meanLum: Double,
    val exposure: Double,
    val tooDark: Boolean,
    val tooBright: Boolean,
    val faces: Int,
    val closedFaces: Int,
    val eyesOpen: Double,
    val smile: Double,
    val hash: Long,
    val thumb: FloatArray,
    val avgR: Double,
    val avgG: Double,
    val avgB: Double,
    val aspect: Double
)

class Scored(val photo: Photo, val a: Analysis)

class PhotoGroup(val items: List<Scored>, val reason: String)

object PhotoLibrary {
    private val base: Uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI

    fun listFolders(cr: ContentResolver): List<Folder> {
        val names = HashMap<Long, String>()
        val paths = HashMap<Long, String>()
        val counts = HashMap<Long, Int>()
        val proj = arrayOf(
            MediaStore.Images.Media.BUCKET_ID,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
            MediaStore.Images.Media.RELATIVE_PATH
        )
        cr.query(base, proj, null, null, null)?.use { c ->
            val iId = c.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_ID)
            val iName = c.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
            val iPath = c.getColumnIndexOrThrow(MediaStore.Images.Media.RELATIVE_PATH)
            while (c.moveToNext()) {
                val id = c.getLong(iId)
                counts[id] = (counts[id] ?: 0) + 1
                if (!names.containsKey(id)) {
                    names[id] = c.getString(iName) ?: "Unknown"
                    paths[id] = c.getString(iPath) ?: ""
                }
            }
        }
        return counts.keys
            .map { Folder(it, names[it] ?: "Unknown", paths[it] ?: "", counts[it] ?: 0) }
            .sortedByDescending { it.count }
    }

    fun listPhotos(cr: ContentResolver, folderIds: List<Long>): List<Photo> {
        if (folderIds.isEmpty()) return emptyList()
        val out = ArrayList<Photo>()
        val proj = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.WIDTH,
            MediaStore.Images.Media.HEIGHT,
            MediaStore.Images.Media.DATE_TAKEN,
            MediaStore.Images.Media.DATE_ADDED
        )
        val sel = MediaStore.Images.Media.BUCKET_ID + " IN (" + folderIds.joinToString(",") + ")"
        cr.query(base, proj, sel, null, null)?.use { c ->
            val iId = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val iName = c.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
            val iSize = c.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)
            val iW = c.getColumnIndexOrThrow(MediaStore.Images.Media.WIDTH)
            val iH = c.getColumnIndexOrThrow(MediaStore.Images.Media.HEIGHT)
            val iTaken = c.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_TAKEN)
            val iAdded = c.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
            while (c.moveToNext()) {
                val id = c.getLong(iId)
                var t = c.getLong(iTaken)
                if (t <= 0L) t = c.getLong(iAdded) * 1000L
                out.add(
                    Photo(
                        id = id,
                        uri = ContentUris.withAppendedId(base, id),
                        name = c.getString(iName) ?: "photo",
                        size = c.getLong(iSize),
                        width = c.getInt(iW),
                        height = c.getInt(iH),
                        takenMs = t
                    )
                )
            }
        }
        return out
    }
}

// end of Model.kt
