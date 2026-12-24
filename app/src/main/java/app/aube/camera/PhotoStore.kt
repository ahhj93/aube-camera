package app.aube.camera

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlin.math.max

class SavedPhoto(val uri: Uri, val name: String, val bytes: ByteArray)

class Photo(val id: Long, val uri: Uri, val name: String, val takenMs: Long, val size: Long) {
    var hasRaw = false
}

/** Données EXIF utiles à l'écran de lecture. */
class PhotoInfo(
    val speed: String?, val aperture: String?, val iso: String?, val ev: String?, val focal: String?,
    val width: Int, val height: Int,
)

/** Photos rangées dans DCIM/Aube, avec la numérotation continue IMG_0001 … IMG_9999. */
@Suppress("DEPRECATION") // DATA et getExternalStoragePublicDirectory : seuls moyens avant Android 10
object PhotoStore {
    private const val FOLDER = "Aube"
    private val scoped = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
    private val dir get() = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM), FOLDER)

    private fun name(number: Int, ext: String) = "IMG_%04d.%s".format(number, ext)

    /** Numéro suivant, en sautant les fichiers déjà présents (réinstallation, retour à 0001). */
    fun nextFree(last: Int): Int {
        var n = last
        repeat(9999) {
            n = n % 9999 + 1
            if (!File(dir, name(n, "JPG")).exists() && !File(dir, name(n, "DNG")).exists()) return n
        }
        return n
    }

    fun saveJpeg(ctx: Context, bytes: ByteArray, number: Int): SavedPhoto {
        val name = name(number, "JPG")
        val uri = write(ctx, name, "image/jpeg") { it.write(bytes) }
        return SavedPhoto(uri, name, bytes)
    }

    fun saveDng(ctx: Context, number: Int, writer: (OutputStream) -> Unit) {
        write(ctx, name(number, "DNG"), "image/x-adobe-dng", writer)
    }

    private fun write(ctx: Context, name: String, mime: String, writer: (OutputStream) -> Unit): Uri {
        val cr = ctx.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, mime)
            put(MediaStore.Images.Media.DATE_TAKEN, System.currentTimeMillis())
        }
        if (scoped) {
            values.put(MediaStore.Images.Media.RELATIVE_PATH, "DCIM/$FOLDER")
            values.put(MediaStore.Images.Media.IS_PENDING, 1)
            val uri = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: throw IOException("insert")
            try {
                (cr.openOutputStream(uri) ?: throw IOException("open")).use(writer)
                cr.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            } catch (e: Exception) {
                cr.delete(uri, null, null) // ne pas laisser d'image tronquée
                throw e
            }
            return uri
        }
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("mkdirs $dir")
        val file = File(dir, name)
        try {
            file.outputStream().buffered(1 shl 16).use(writer)
        } catch (e: Exception) {
            file.delete()
            throw e
        }
        values.put(MediaStore.Images.Media.DATA, file.path)
        values.put(MediaStore.Images.Media.SIZE, file.length())
        return cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: Uri.fromFile(file)
    }

    /** Photos de l'application, de la plus ancienne à la plus récente. */
    fun list(ctx: Context): List<Photo> {
        val m = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val cols = arrayOf(
            MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.DATE_TAKEN, MediaStore.Images.Media.SIZE, MediaStore.Images.Media.DATE_ADDED,
        )
        val (where, arg) = if (scoped) "${MediaStore.Images.Media.RELATIVE_PATH} = ?" to "DCIM/$FOLDER/"
        else "${MediaStore.Images.Media.DATA} LIKE ?" to "${dir.path}/%"
        val all = ArrayList<Photo>()
        ctx.contentResolver.query(m, cols, where, arrayOf(arg), "${MediaStore.Images.Media._ID} ASC")?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val taken = c.getLong(2).takeIf { it > 0 } ?: (c.getLong(4) * 1000)
                all += Photo(id, ContentUris.withAppendedId(m, id), c.getString(1) ?: "?", taken, c.getLong(3))
            }
        }
        val raws = all.filter { it.name.endsWith(".DNG", true) }.map { it.name.substringBeforeLast('.') }.toSet()
        return all.filter { it.name.endsWith(".JPG", true) }.onEach { it.hasRaw = it.name.substringBeforeLast('.') in raws }
    }

    /** Efface la photo et son éventuel RAW. Renvoie false si Android refuse. */
    fun delete(ctx: Context, p: Photo): Boolean = try {
        val cr = ctx.contentResolver
        val ok = cr.delete(p.uri, null, null) > 0
        if (ok && p.hasRaw) {
            val dng = p.name.substringBeforeLast('.') + ".DNG"
            val (where, args) = if (scoped)
                "${MediaStore.Images.Media.RELATIVE_PATH} = ? AND ${MediaStore.Images.Media.DISPLAY_NAME} = ?" to arrayOf("DCIM/$FOLDER/", dng)
            else "${MediaStore.Images.Media.DATA} = ?" to arrayOf("${dir.path}/$dng")
            cr.delete(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, where, args)
        }
        ok
    } catch (e: SecurityException) {
        false // photo créée par une installation précédente : Android 10+ la protège
    }

    // ------------------------------------------------------------------ décodage

    fun decode(bytes: ByteArray, maxSide: Int): Bitmap? = decode(maxSide) { ByteArrayInputStream(bytes) }

    fun decode(ctx: Context, uri: Uri, maxSide: Int): Bitmap? = try {
        decode(maxSide) { ctx.contentResolver.openInputStream(uri) ?: throw IOException("open") }
    } catch (e: Exception) {
        null
    }

    private fun decode(maxSide: Int, open: () -> InputStream): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, o) }
        if (o.outWidth <= 0) return null
        var sample = 1
        while (max(o.outWidth, o.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = open().use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
        val orientation = try {
            open().use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) }
        } catch (e: Exception) { 1 }
        val deg = when (orientation) { 3 -> 180f; 6 -> 90f; 8 -> 270f; else -> 0f }
        if (deg == 0f) return bmp
        val turned = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(deg) }, true)
        if (turned !== bmp) bmp.recycle()
        return turned
    }

    fun info(ctx: Context, uri: Uri): PhotoInfo? = try {
        ctx.contentResolver.openInputStream(uri)?.use { s ->
            val e = ExifInterface(s)
            fun d(tag: String) = e.getAttributeDouble(tag, 0.0)
            val t = d(ExifInterface.TAG_EXPOSURE_TIME)
            val f = d(ExifInterface.TAG_F_NUMBER)
            val iso = e.getAttributeInt("ISOSpeedRatings", 0)
            val focal = d(ExifInterface.TAG_FOCAL_LENGTH)
            val rotated = e.getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) in 5..8
            val w = e.getAttributeInt(ExifInterface.TAG_IMAGE_WIDTH, 0)
            val h = e.getAttributeInt(ExifInterface.TAG_IMAGE_LENGTH, 0)
            PhotoInfo(
                if (t > 0) Stops.nearestSpeed((t * 1e9).toLong()).label else null,
                if (f > 0) apertureLabel(f.toFloat()) else null,
                if (iso > 0) "$iso" else null,
                e.getAttribute(ExifInterface.TAG_EXPOSURE_BIAS_VALUE)?.let { Stops.evLabel(Math.round(d(ExifInterface.TAG_EXPOSURE_BIAS_VALUE) * 3).toInt()) },
                if (focal > 0) "%.1f mm".format(focal) else null,
                if (rotated) h else w, if (rotated) w else h,
            )
        }
    } catch (e: Exception) {
        null
    }

    fun apertureLabel(f: Float): String = if (f <= 0) "F--" else "F" + "%.1f".format(java.util.Locale.US, f).removeSuffix(".0")

    /** Estimation du nombre de vues restantes. */
    fun remaining(width: Int, height: Int, raw: Boolean): Int = try {
        val free = StatFs(Environment.getExternalStorageDirectory().path).availableBytes - 50_000_000L
        val perShot = width.toLong() * height / 3 + if (raw) width.toLong() * height * 2 else 0
        (free / perShot.coerceAtLeast(300_000)).coerceIn(0, 9999).toInt()
    } catch (e: IllegalArgumentException) {
        0
    }
}
