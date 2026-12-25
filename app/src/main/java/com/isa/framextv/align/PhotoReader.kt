package com.isa.framextv.align

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import com.isa.framextv.core.align.MarkFinder
import com.isa.framextv.core.align.MarkPattern
import com.isa.framextv.core.align.Pt
import com.isa.framextv.core.align.WallFinder
import com.isa.framextv.core.align.WallPhoto
import java.io.ByteArrayInputStream

/** Turns a photo from the phone into the places of the marks. */
object PhotoReader {

    sealed class Result {
        class Ok(val photo: WallPhoto) : Result()

        /** Not a picture that can be opened. */
        data object Unreadable : Result()

        /** The photo does not say with which lens it was taken, as when it went through a chat app. */
        data object NoLens : Result()

        /** Not all marks are in the photo, or something covers one. */
        data object NoMarks : Result()
    }

    /** Pixels on the longer side that are enough to find the marks exactly. */
    private const val ENOUGH = 2000

    /** Reads [bytes]. [width] and [height] are the size of the projected picture. */
    fun read(bytes: ByteArray, width: Double, height: Double): Result {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
        if (size.outWidth <= 0 || size.outHeight <= 0) return Result.Unreadable
        val exif = try {
            ExifInterface(ByteArrayInputStream(bytes))
        } catch (e: Exception) {
            return Result.NoLens
        }
        val mm = exif.getAttributeInt(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, 0)
        if (mm !in 8..300) return Result.NoLens
        var part = 1
        while (maxOf(size.outWidth, size.outHeight) / (part * 2) >= ENOUGH) part *= 2
        val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = part })
            ?: return Result.Unreadable
        val picture = turned(raw, exif)
        val w = picture.width
        val h = picture.height
        val grey = ByteArray(w * h)
        val row = IntArray(w)
        for (y in 0 until h) {
            picture.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                val c = row[x]
                grey[y * w + x] = (((c shr 16 and 255) * 3 + (c shr 8 and 255) * 6 + (c and 255)) / 10).toByte()
            }
        }
        picture.recycle()
        val found = MarkFinder.find(grey, w, h) ?: return Result.NoMarks
        return Result.Ok(
            WallPhoto(MarkPattern.marks(width, height), found.map { Pt(it.x - w / 2.0, it.y - h / 2.0) }, WallFinder.focalPixels(mm.toDouble(), w, h)),
        )
    }

    /** The photo the right way up, as the phone noted it. */
    private fun turned(raw: Bitmap, exif: ExifInterface): Bitmap {
        val degrees = when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> return raw
        }
        val out = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, Matrix().apply { postRotate(degrees) }, false)
        if (out !== raw) raw.recycle()
        return out
    }
}
