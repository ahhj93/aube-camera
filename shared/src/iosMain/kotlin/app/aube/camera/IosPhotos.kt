@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package app.aube.camera

import app.aube.camera.ui.Image
import app.aube.camera.ui.IosImage
import app.aube.camera.ui.pixelsOf
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import platform.CoreFoundation.CFDataCreateMutable
import platform.CoreFoundation.CFDataRef
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFRetain
import platform.CoreFoundation.CFStringRef
import platform.CoreGraphics.CGImageCreateWithImageInRect
import platform.CoreGraphics.CGImageGetHeight
import platform.CoreGraphics.CGImageGetWidth
import platform.CoreGraphics.CGImageRelease
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGSizeMake
import platform.Foundation.*
import platform.ImageIO.*
import platform.Photos.*
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIImage
import platform.UIKit.UIViewController
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_global_queue
import platform.darwin.dispatch_get_main_queue
import kotlin.math.abs
import kotlin.math.max

/**
 * Photos taken by the app, stored in the iPhone's photo library. Their identifiers are kept in the preferences:
 * this works even when the user only allows access to some photos.
 */
class IosPhotos(private val owner: () -> UIViewController) : PhotoLibrary {
    private val prefs = NSUserDefaults.standardUserDefaults

    /** "identifier|name|bytes|1 if RAW", oldest first. */
    private var records: List<String>
        get() = prefs.stringArrayForKey(KEY).orEmpty().map { it as String }
        set(v) = prefs.setObject(v, KEY)

    // ------------------------------------------------------------------ writing

    /**
     * Saves a photo, shaped to [size] if needed. Passes it on, or null if it failed, with what the user should know
     * if something went wrong. Any thread.
     */
    fun save(number: Int, jpeg: NSData, raw: NSData?, size: Dim, done: (SavedPhoto?, String?) -> Unit) {
        dispatch_async(dispatch_get_global_queue(0, 0u)) {
            val name = "IMG_${number.toString().padStart(4, '0')}"
            val data = shape(jpeg, size) ?: jpeg
            fun saved(id: String, withRaw: Boolean, problem: String?) {
                records = records + "$id|$name.JPG|${data.length + (if (withRaw) raw!!.length else 0u)}|${if (withRaw) 1 else 0}"
                done(SavedPhoto("$name.JPG") { UIImage.imageWithData(data)?.let(::small) }, problem)
            }
            create(name, data, raw) { id, error ->
                if (id != null) saved(id, raw != null, null)
                // Rather a JPEG than nothing.
                else if (raw != null) create(name, data, null) { alone, last ->
                    if (alone != null) saved(alone, false, Str.RAW_NOT_SAVED(code(error))) else done(null, reason(last))
                } else done(null, reason(error))
            }
        }
    }

    /** Creates one item from a JPEG and its RAW file, if any. Passes on its identifier, or the error, on the main thread. */
    private fun create(name: String, jpeg: NSData, raw: NSData?, done: (String?, NSError?) -> Unit) {
        // The library refuses the whole photo if the RAW comes from memory: it has to be a file.
        val file = raw?.let { NSURL.fileURLWithPath(NSTemporaryDirectory() + "$name.DNG") }
        if (file != null) raw.writeToURL(file, true)
        var id: String? = null
        PHPhotoLibrary.sharedPhotoLibrary().performChanges({
            val request = PHAssetCreationRequest.creationRequestForAsset()
            request.addResourceWithType(PHAssetResourceTypePhoto, jpeg, named("$name.JPG"))
            if (file != null) request.addResourceWithType(PHAssetResourceTypeAlternatePhoto, file, named("$name.DNG").apply { shouldMoveFile = true })
            id = request.placeholderForCreatedAsset?.localIdentifier
        }) { ok, error ->
            if (!ok) NSLog("Aube: saving $name failed, RAW=${raw != null}: ${error?.description?.replace("%", "")}")
            if (file != null) NSFileManager.defaultManager.removeItemAtURL(file, null) // still there after a failure
            dispatch_async(dispatch_get_main_queue()) { done(id.takeIf { ok }, error) }
        }
    }

    private fun named(name: String) = PHAssetResourceCreationOptions().apply { originalFilename = name }

    private fun code(e: NSError?) = if (e == null) "?" else "${e.domain?.removeSuffix("ErrorDomain")} ${e.code}"
    private fun reason(e: NSError?) = if (e?.code == PHPhotosErrorNotEnoughSpace) Str.ERROR_SAVE() else Str.ERROR_SAVE_REFUSED(code(e))

    /** Decoded and upright, no larger than needed for the screen. */
    private fun small(image: UIImage): Image {
        val side = image.size.useContents { max(width, height) }
        val k = minOf(1.0, 1280 / side)
        val size = image.size.useContents { CGSizeMake(width * k, height * k) }
        return IosImage(image.imageByPreparingThumbnailOfSize(size) ?: image)
    }

    /** Crops and reduces a JPEG around its center, keeping its EXIF data. Returns null if there is nothing to do. */
    private fun shape(jpeg: NSData, size: Dim): NSData? {
        val source = lend<CFDataRef, _>(jpeg) { CGImageSourceCreateWithData(it, null) } ?: return null
        try {
            val image = CGImageSourceCreateImageAtIndex(source, 0u, null) ?: return null
            val w = CGImageGetWidth(image).toInt(); val h = CGImageGetHeight(image).toInt()
            // The file is stored the way the sensor sees it, in landscape.
            if (abs(w - size.width) < 4 && abs(h - size.height) < 4) { CGImageRelease(image); return null }
            val (l, t, r, b) = Geometry.centerCrop(w, h, size.ratio)
            val part = CGImageCreateWithImageInRect(image, CGRectMake(l.toDouble(), t.toDouble(), (r - l).toDouble(), (b - t).toDouble()))
            CGImageRelease(image)
            val out = CFDataCreateMutable(null, 0) ?: return null
            val target = lend<CFStringRef, _>("public.jpeg") { CGImageDestinationCreateWithData(out, it, 1u, null) } ?: return null
            val properties = metadata(source).toMutableMap()
            properties[text(kCGImageDestinationLossyCompressionQuality)] = 0.95
            properties[text(kCGImageDestinationImageMaxPixelSize)] = max(size.width, size.height)
            for (k in listOf(kCGImagePropertyPixelWidth, kCGImagePropertyPixelHeight)) properties.remove(text(k))
            lend<CFDictionaryRef, _>(properties) { CGImageDestinationAddImage(target, part, it) }
            val ok = CGImageDestinationFinalize(target)
            CGImageRelease(part)
            CFRelease(target)
            val data = CFBridgingRelease(out) as NSData
            return data.takeIf { ok }
        } finally {
            CFRelease(source)
        }
    }

    private fun metadata(source: CGImageSourceRef?): Map<Any?, *> =
        @Suppress("UNCHECKED_CAST") (CFBridgingRelease(CGImageSourceCopyPropertiesAtIndex(source, 0u, null)) as? Map<Any?, *>) ?: emptyMap<Any?, Any?>()

    // ------------------------------------------------------------------ reading

    private fun assets(ids: List<String>): Map<String, PHAsset> {
        val found = PHAsset.fetchAssetsWithLocalIdentifiers(ids, null)
        return (0uL until found.count).associate { i -> (found.objectAtIndex(i) as PHAsset).let { it.localIdentifier to it } }
    }

    override fun list(): List<Photo> {
        val all = records.map { it.split('|') }.filter { it.size == 4 }
        val known = assets(all.map { it[0] })
        return all.mapNotNull { (id, name, bytes, raw) ->
            val asset = known[id] ?: return@mapNotNull null // deleted from the Photos app
            Photo(id, name, ((asset.creationDate?.timeIntervalSince1970 ?: 0.0) * 1000).toLong(), bytes.toLongOrNull() ?: 0, raw == "1")
        }
    }

    override fun decode(p: Photo, maxSide: Int): Image? {
        val asset = assets(listOf(p.id))[p.id] ?: return null
        val options = PHImageRequestOptions().apply {
            synchronous = true
            networkAccessAllowed = true
            resizeMode = PHImageRequestOptionsResizeModeExact
            deliveryMode = PHImageRequestOptionsDeliveryModeHighQualityFormat
        }
        var image: UIImage? = null
        PHImageManager.defaultManager().requestImageForAsset(asset, CGSizeMake(maxSide.toDouble(), maxSide.toDouble()), PHImageContentModeAspectFit, options) { i, _ -> image = i }
        return image?.let(::IosImage)
    }

    private fun data(p: Photo): NSData? {
        val asset = assets(listOf(p.id))[p.id] ?: return null
        var data: NSData? = null
        PHImageManager.defaultManager().requestImageDataAndOrientationForAsset(asset, PHImageRequestOptions().apply { synchronous = true; networkAccessAllowed = true }) { d, _, _, _ -> data = d }
        return data
    }

    override fun info(p: Photo): PhotoInfo? {
        val source = lend<CFDataRef, _>(data(p) ?: return null) { CGImageSourceCreateWithData(it, null) } ?: return null
        val all = metadata(source)
        CFRelease(source)
        val exif = all[text(kCGImagePropertyExifDictionary)] as? Map<*, *> ?: emptyMap<Any?, Any?>()
        fun number(key: CFStringRef?) = (exif[text(key)] as? NSNumber)?.doubleValue ?: (exif[text(key)] as? Number)?.toDouble()
        fun size(key: CFStringRef?) = (all[text(key)] as? Number)?.toInt() ?: 0
        val turned = size(kCGImagePropertyOrientation) in 5..8
        val w = size(kCGImagePropertyPixelWidth); val h = size(kCGImagePropertyPixelHeight)
        return PhotoInfo(
            number(kCGImagePropertyExifExposureTime)?.takeIf { it > 0 }?.let { Stops.nearestSpeed((it * 1e9).toLong()).label },
            number(kCGImagePropertyExifFNumber)?.let { apertureLabel(it.toFloat()) },
            ((exif[text(kCGImagePropertyExifISOSpeedRatings)] as? List<*>)?.firstOrNull() as? Number)?.toInt()?.toString(),
            number(kCGImagePropertyExifExposureBiasValue)?.let { Stops.evLabel(kotlin.math.round(it * 3).toInt()) },
            number(kCGImagePropertyExifFocalLength)?.let { "${decimal(it)} mm" },
            if (turned) h else w, if (turned) w else h,
        )
    }

    override fun histogram(p: Photo): IntArray {
        val hist = IntArray(64)
        val image = (decode(p, 200) as? IosImage)?.image ?: return hist
        for (v in pixelsOf(image, 160, 120)) hist[((v shr 16 and 255) * 54 + (v shr 8 and 255) * 183 + (v and 255) * 19) shr 10]++
        return hist
    }

    override fun nextFree(last: Int) = last % 9999 + 1

    override fun remaining(size: Dim, raw: Boolean): Int {
        val free = (NSFileManager.defaultManager.attributesOfFileSystemForPath(NSHomeDirectory(), null)?.get(NSFileSystemFreeSize) as? Number)?.toLong() ?: return 0
        val perShot = size.area / 3 + if (raw) size.area * 2 else 0
        return ((free - 200_000_000) / perShot.coerceAtLeast(300_000)).coerceIn(0, 9999).toInt()
    }

    /** iOS asks the user to confirm every deletion. */
    override fun delete(p: Photo, done: (Boolean) -> Unit) {
        val asset = PHAsset.fetchAssetsWithLocalIdentifiers(listOf(p.id), null)
        PHPhotoLibrary.sharedPhotoLibrary().performChanges({ PHAssetChangeRequest.deleteAssets(asset) }) { ok, _ ->
            dispatch_async(dispatch_get_main_queue()) {
                if (ok) records = records.filterNot { it.startsWith("${p.id}|") }
                done(ok)
            }
        }
    }

    override fun share(p: Photo) {
        val data = data(p) ?: return
        val file = NSURL.fileURLWithPath(NSTemporaryDirectory() + p.name)
        if (!data.writeToURL(file, true)) return
        owner().presentViewController(UIActivityViewController(listOf(file), null), true, null)
    }

    private companion object { const val KEY = "photos" }
}

/** Lends a Foundation object to a Core Foundation function, which the garbage collector knows nothing about. */
private inline fun <reified T, R> lend(o: Any, block: (T) -> R): R {
    val ref = CFBridgingRetain(o)
    try { return block(ref as T) } finally { CFRelease(ref) }
}

private fun text(s: CFStringRef?): Any? = CFBridgingRelease(CFRetain(s))
