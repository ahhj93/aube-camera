package app.aube.camera

import android.app.Activity
import android.content.Intent
import app.aube.camera.ui.AndroidImage

/** [PhotoLibrary] on top of [PhotoStore]. */
class AndroidPhotos(private val activity: Activity) : PhotoLibrary {
    override fun list() = PhotoStore.list(activity)
    override fun decode(p: Photo, maxSide: Int) = PhotoStore.decode(activity, PhotoStore.uri(p), maxSide)?.let(::AndroidImage)
    override fun info(p: Photo) = PhotoStore.info(activity, PhotoStore.uri(p))
    override fun nextFree(last: Int) = PhotoStore.nextFree(last)
    override fun remaining(size: Dim, raw: Boolean) = PhotoStore.remaining(size.width, size.height, raw)
    override fun delete(p: Photo, done: (Boolean) -> Unit) = done(PhotoStore.delete(activity, p))

    override fun histogram(p: Photo): IntArray {
        val hist = IntArray(64)
        val b = PhotoStore.decode(activity, PhotoStore.uri(p), 200) ?: return hist
        val px = IntArray(b.width * b.height)
        b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        b.recycle()
        for (v in px) hist[((v shr 16 and 255) * 54 + (v shr 8 and 255) * 183 + (v and 255) * 19) shr 10]++
        return hist
    }

    override fun share(p: Photo) {
        val send = Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, PhotoStore.uri(p))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        activity.startActivity(Intent.createChooser(send, Str.SHARE(p.name)))
    }
}
