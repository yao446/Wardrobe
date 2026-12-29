package com.example.wardrobe.data

import android.content.Context
import android.content.ContentValues
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.util.Locale
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import com.example.wardrobe.domain.ImageCropGeometry
import kotlin.math.floor
import kotlin.math.ceil
import android.graphics.Color
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.util.LruCache
import androidx.core.graphics.createBitmap
import kotlin.math.roundToInt
import android.widget.ImageView
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import java.util.WeakHashMap
import java.util.ArrayDeque

// A weak key may disappear after a size check. Iterate even for a single target.
internal fun snapshotTargets(views: Set<ImageView>): List<ImageView> = buildList {
    for (view in views) add(view)
}

class ImageStore(context: Context) {
    private val appContext = context.applicationContext
    private val directory by lazy { File(appContext.filesDir, "wardrobe_images") }
    private val thumbnailDirectory by lazy { File(appContext.cacheDir, "wardrobe_thumbnails_v1") }

    fun importImage(uri: Uri): String = writeImage { output ->
        val input = appContext.contentResolver.openInputStream(uri) ?: throw IOException("无法读取所选照片")
        input.use { source -> source.copyTo(output) }
    }

    fun importCapture(bitmap: Bitmap): String = importCapture(bitmap, "${UUID.randomUUID()}.img")

    internal fun importCapture(bitmap: Bitmap, name: String): String {
        require(capturePattern.matches(name)) { "相机照片文件名无效" }
        return writeImage(name) { output ->
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 92, output)) throw IOException("相机照片保存失败")
        }
    }

    private fun writeImage(captureName: String? = null, write: (FileOutputStream) -> Unit): String {
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) throw IOException("无法创建照片目录")
        var target: File
        if (captureName == null) {
            do { target = File(directory, UUID.randomUUID().toString() + ".img") } while (!target.createNewFile())
        } else {
            // Reserve the name while writing. A restored form must never see a partial capture.
            target = File(directory, "$captureName.part")
            if (!target.createNewFile()) throw IOException("相机照片保存失败")
        }
        try {
            FileOutputStream(target).use(write)
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(target.absolutePath, options)
            if (options.outWidth <= 0 || options.outHeight <= 0) throw IOException("这张照片暂时无法读取，请换一张图片")
            if (captureName == null) return target.name
            val destination = File(directory, captureName)
            if (destination.exists() || !target.renameTo(destination)) throw IOException("相机照片保存失败")
            return captureName
        } catch (error: Throwable) {
            runCatching { target.delete() }
            if (error is OutOfMemoryError) throw IOException("图片处理内存不足，请稍后重试", error)
            throw error
        }
    }

    fun file(name: String): File? = try {
        if (name.isBlank() || name.contains('/') || name.contains('\\')) null
        else File(directory, name).canonicalFile.takeIf { it.parentFile == directory.canonicalFile && it.isFile }
    } catch (_: Exception) { null }

    fun loadInto(name: String?, view: ImageView) {
        bind(name, view, 0)
    }

    fun loadThumbnail(name: String?, view: ImageView, edgePx: Int) {
        bind(name, view, edgePx.coerceIn(1, 640))
    }

    private data class ImageKey(val owner: Context, val name: String, val edge: Int) {
        val memory get() = if (edge == 0) previews else thumbnails
    }

    // Only the main thread owns bindings, weak targets and the pending request queue.
    private fun bind(name: String?, view: ImageView, edge: Int) {
        val key = name?.takeIf { it.isNotBlank() }?.let { ImageKey(appContext, it, edge) }
        val old = bindings[view]
        if (key != null && old == key && view.tag == name && view.drawable != null) return
        release(view)
        view.tag = name
        view.setBackgroundColor(Color.parseColor("#FCE6ED"))
        view.scaleType = ImageView.ScaleType.CENTER_CROP
        if (key != null) {
            bindings[view] = key
            key.memory.get(key)?.let { view.setImageBitmap(it); return }
        }
        view.setImageResource(android.R.drawable.ic_menu_gallery)
        if (key == null) return
        val request = pending.getOrPut(key) {
            Load(key).also { waiting.addFirst(it) }
        }
        request.targets[view] = Unit
        dispatchLoads()
    }

    internal fun clear(view: ImageView) {
        release(view)
        view.tag = null
        view.setImageDrawable(null)
    }

    private fun release(view: ImageView) {
        val old = bindings.remove(view) ?: return
        val request = pending[old] ?: return
        request.targets.remove(view)
        if (request.targets.isEmpty() && waiting.remove(request)) pending.remove(old)
    }

    private inner class Load(val key: ImageKey) : Runnable {
        val targets = WeakHashMap<ImageView, Unit>()

        override fun run() {
            repeat(2) {
                try {
                    val source = file(key.name) ?: throw IOException("图片不存在或无法读取")
                    val disk = if (key.edge == 0) null else runCatching {
                        val id = UUID.nameUUIDFromBytes("${source.name}:${source.length()}:${source.lastModified()}".toByteArray())
                        File(thumbnailDirectory, "$id-${key.edge}.thumb")
                    }.getOrNull()
                    val hit = disk?.let { readThumbnail(it, key.edge) }
                    val bitmap = hit ?: if (key.edge == 0) decode(source) else makeThumbnail(source, key.edge)
                    AppExecutors.main.execute { deliver(bitmap) }
                    if (disk != null && hit == null) {
                        AppExecutors.thumbnailWrites.execute { runCatching { saveThumbnail(disk, bitmap) } }
                    }
                    return
                } catch (_: OutOfMemoryError) {
                    AppExecutors.main.execute { deliver(null) }
                    return
                } catch (_: Exception) {
                    // Retry a transient read failure once.
                }
            }
            AppExecutors.main.execute { deliver(null) }
        }

        private fun deliver(bitmap: Bitmap?) {
            if (pending[key] !== this) return
            pending.remove(key)
            activeLoads--
            dispatchLoads()
            if (bitmap != null) key.memory.put(key, bitmap)
            for (view in snapshotTargets(targets.keys)) {
                if (bindings[view] != key || view.tag != key.name) continue
                if (bitmap != null) view.setImageBitmap(bitmap)
                else {
                    bindings.remove(view)
                    view.tag = null
                    view.setImageResource(android.R.drawable.stat_notify_error)
                }
            }
        }
    }

    private fun makeThumbnail(source: File, edge: Int): Bitmap {
        val sampled = decode(source, edge * 2 - 1)
        val longest = maxOf(sampled.width, sampled.height)
        if (longest <= edge) return sampled
        return try {
            Bitmap.createScaledBitmap(sampled, (sampled.width * edge / longest).coerceAtLeast(1),
                (sampled.height * edge / longest).coerceAtLeast(1), true)
        } finally { sampled.recycle() }
    }

    private fun readThumbnail(file: File, edge: Int): Bitmap? = try {
        if (file.isFile) decode(file, edge).also { file.setLastModified(System.currentTimeMillis()) } else null
    } catch (_: Exception) { null }

    // Only the single cache writer touches staging files or evicts thumbnails.
    private fun saveThumbnail(file: File, bitmap: Bitmap) {
        if (!thumbnailDirectory.isDirectory && !thumbnailDirectory.mkdirs()) return
        val staging = File(thumbnailDirectory, file.name + ".part")
        try {
            FileOutputStream(staging).use { output ->
                val format = if (bitmap.hasAlpha()) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                if (!bitmap.compress(format, 88, output)) return
            }
            if (!staging.renameTo(file)) return
        } finally { if (staging.exists()) staging.delete() }
        // Batch scans during bursts. Never delay decoding to compress or trim the cache.
        if (++writesSinceTrim < 8 && AppExecutors.thumbnailWrites.queue.isNotEmpty()) return
        writesSinceTrim = 0
        // Only disposable, generated thumbnails under cacheDir are eligible for eviction.
        val files = thumbnailDirectory.listFiles { entry -> thumbnailPattern.matches(entry.name) && entry.isFile }
            ?: return
        var bytes = 0L
        files.map { it to it.lastModified() }.sortedByDescending { it.second }.forEachIndexed { index, (entry, _) ->
            bytes += entry.length()
            if (index >= 256 || bytes > 32L * 1024 * 1024) entry.delete()
        }
    }

    private fun decode(source: File, maxEdge: Int = 1200): Bitmap {
        require(maxEdge > 0)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(source.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IOException("无法读取图片尺寸")
        var sample = 1
        while ((bounds.outWidth.toLong() + sample - 1) / sample > maxEdge ||
            (bounds.outHeight.toLong() + sample - 1) / sample > maxEdge) sample *= 2
        val bitmap = BitmapFactory.decodeFile(source.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample }) ?: throw IOException("无法解码图片")
        val orientation = try {
            ExifInterface(source.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } catch (_: Exception) { ExifInterface.ORIENTATION_NORMAL }
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.setRotate(90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.setRotate(270f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(270f)
            else -> return bitmap
        }
        return try {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true).also {
                if (it !== bitmap) bitmap.recycle()
            }
        } catch (error: Throwable) { bitmap.recycle(); throw error }
    }

    // Avatar sources are temporary. The editor only receives the cropped bitmap.
    internal fun loadAvatarPreview(uri: Uri): Bitmap {
        val cache = appContext.cacheDir
        if (!cache.isDirectory && !cache.mkdirs() && !cache.isDirectory) throw IOException("无法创建头像缓存")
        val temp = File.createTempFile("avatar-", ".tmp", cache)
        try {
            val input = appContext.contentResolver.openInputStream(uri) ?: throw IOException("无法读取所选照片")
            input.use { source -> temp.outputStream().use { source.copyTo(it) } }
            return decode(temp)
        } catch (error: OutOfMemoryError) {
            throw IOException("图片处理内存不足，请稍后重试", error)
        } finally {
            temp.delete()
        }
    }

    internal fun cropAvatar(image: Bitmap, quarterTurns: Int, rect: ImageCropGeometry.Rect): Bitmap {
        val turns = ((quarterTurns % 4) + 4) % 4
        val width = if (turns % 2 == 0) image.width else image.height
        val height = if (turns % 2 == 0) image.height else image.width
        val selection = ImageCropGeometry.fitAspect(rect, 1f, width, height)
        val side = minOf(selection.width * width, selection.height * height)
        val edge = side.roundToInt().coerceIn(1, 512)
        return try {
            val result = createBitmap(edge, edge)
            result.density = image.density
            // Apply the preview's rotation around the image centre directly to the small output.
            val canvas = Canvas(result)
            canvas.translate(edge / 2f, edge / 2f)
            canvas.scale(edge / side, edge / side)
            canvas.translate((0.5f - selection.centerX) * width, (0.5f - selection.centerY) * height)
            canvas.rotate(turns * 90f)
            canvas.drawBitmap(image, -image.width / 2f, -image.height / 2f, Paint(Paint.FILTER_BITMAP_FLAG))
            result
        } catch (error: OutOfMemoryError) {
            throw IOException("图片处理内存不足，请稍后重试", error)
        }
    }

    fun loadCropPreview(name: String): Bitmap = try {
        decode(file(name) ?: throw IOException("图片不存在或无法读取"))
    } catch (error: OutOfMemoryError) {
        throw IOException("图片处理内存不足，请稍后重试", error)
    }

    fun cropImage(name: String, quarterTurns: Int, rect: ImageCropGeometry.Rect): String {
        val source = file(name) ?: throw IOException("图片不存在或无法读取")
        val selection = ImageCropGeometry.constrained(rect)
        val turns = ((quarterTurns % 4) + 4) % 4
        var decoded: Bitmap? = null
        var cropped: Bitmap? = null
        try {
            val image = decode(source, 2048)
            decoded = image
            val rotatedWidth = if (turns % 2 == 0) image.width else image.height
            val rotatedHeight = if (turns % 2 == 0) image.height else image.width
            val left = floor(selection.left.toDouble() * rotatedWidth).toInt().coerceIn(0, rotatedWidth - 1)
            val top = floor(selection.top.toDouble() * rotatedHeight).toInt().coerceIn(0, rotatedHeight - 1)
            val right = ceil(selection.right.toDouble() * rotatedWidth).toInt().coerceIn(left + 1, rotatedWidth)
            val bottom = ceil(selection.bottom.toDouble() * rotatedHeight).toInt().coerceIn(top + 1, rotatedHeight)
            val result = Bitmap.createBitmap(right - left, bottom - top, Bitmap.Config.ARGB_8888)
            cropped = result
            result.setHasAlpha(image.hasAlpha())
            val canvas = Canvas(result)
            canvas.translate(-left.toFloat(), -top.toFloat())
            when (turns) {
                1 -> { canvas.translate(image.height.toFloat(), 0f); canvas.rotate(90f) }
                2 -> { canvas.translate(image.width.toFloat(), image.height.toFloat()); canvas.rotate(180f) }
                3 -> { canvas.translate(0f, image.width.toFloat()); canvas.rotate(270f) }
            }
            canvas.drawBitmap(image, 0f, 0f, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            return writeNewCropFile(source, result)
        } catch (error: OutOfMemoryError) {
            throw IOException("图片处理内存不足，请稍后重试", error)
        } finally {
            cropped?.recycle()
            decoded?.recycle()
        }
    }

    private fun writeNewCropFile(source: File, bitmap: Bitmap): String {
        val directory = source.parentFile ?: throw IOException("图片目录不可用")
        var target: File
        do { target = File(directory, UUID.randomUUID().toString() + ".img") } while (!target.createNewFile())
        try {
            FileOutputStream(target).use { output ->
                val format = if (bitmap.hasAlpha()) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                if (!bitmap.compress(format, 95, output)) throw IOException("裁剪图片保存失败")
                output.fd.sync()
            }
            return target.name
        } catch (error: Throwable) {
            // Only this unpublished new file belongs to this failed save.
            runCatching { target.delete() }
            throw error
        }
    }

    data class ExportInfo(val mimeType: String, val fileName: String)

    fun exportInfo(name: String): ExportInfo {
        val source = file(name) ?: throw IOException("图片文件不存在")
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(source.absolutePath, options)
        val format = when (options.outMimeType?.lowercase(Locale.ROOT)) {
            "image/jpeg", "image/jpg" -> "image/jpeg" to "jpg"
            "image/png" -> "image/png" to "png"
            "image/webp" -> "image/webp" to "webp"
            "image/gif" -> "image/gif" to "gif"
            "image/heic" -> "image/heic" to "heic"
            "image/heif" -> "image/heif" to "heif"
            else -> throw IOException("无法识别图片格式")
        }
        return ExportInfo(format.first, "wardrobe_" + UUID.randomUUID() + "." + format.second)
    }

    fun saveToGallery(name: String): Uri {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) throw IOException("请通过系统保存窗口保存图片")
        val info = exportInfo(name)
        val resolver = appContext.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, info.fileName)
            put(MediaStore.Images.Media.MIME_TYPE, info.mimeType)
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Wardrobe")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val destination = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("无法创建相册图片")
        try {
            copyToDocument(name, destination)
            val published = resolver.update(destination,
                ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            if (published != 1) throw IOException("无法完成相册图片保存")
            return destination
        } catch (error: Throwable) {
            try { resolver.delete(destination, null, null) } catch (cleanup: Throwable) { error.addSuppressed(cleanup) }
            throw error
        }
    }

    fun copyToDocument(name: String, destination: Uri) {
        val source = file(name) ?: throw IOException("图片文件不存在")
        source.inputStream().use { input ->
            val output = appContext.contentResolver.openOutputStream(destination, "wt")
                ?: throw IOException("无法打开保存位置")
            output.use { input.copyTo(it) }
        }
    }

    private class BitmapCache(limit: Int) : LruCache<ImageKey, Bitmap>(limit) {
        override fun sizeOf(key: ImageKey, value: Bitmap): Int = value.allocationByteCount
    }

    companion object {
        private val capturePattern = Regex("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}[.]img")
        private val waiting = ArrayDeque<Load>()
        private var activeLoads = 0
        private var writesSinceTrim = 0

        // Newest bindings first. Keep a slot occupied until delivery so a busy UI cannot
        // accumulate an unbounded backlog of decoded bitmaps awaiting the main thread.
        private fun dispatchLoads() {
            while (activeLoads < AppExecutors.PHOTO_PARALLELISM) {
                val request = waiting.pollFirst() ?: return
                if (request.targets.isEmpty()) {
                    pending.remove(request.key)
                    continue
                }
                activeLoads++
                AppExecutors.photoDecode.execute(request)
            }
        }

        private val previews = BitmapCache(8 * 1024 * 1024)
        private val thumbnails = BitmapCache((Runtime.getRuntime().maxMemory() / 10)
            .coerceIn(4L * 1024 * 1024, 16L * 1024 * 1024).toInt())
        private val bindings = WeakHashMap<ImageView, ImageKey>()
        private val pending = mutableMapOf<ImageKey, Load>()
        private val thumbnailPattern = Regex("[a-f0-9-]{36}-[0-9]{1,3}[.]thumb([.]part)?")
    }
}
