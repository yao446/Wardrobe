package com.example.wardrobe.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.AtomicFile
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/** Accessed on AppExecutors.storage. The profile never enters the collection photo directory. */
internal class ProfileStore(context: Context) {
    data class Details(val signature: String = DEFAULT_SIGNATURE, val avatar: Bitmap? = null)

    companion object {
        const val DEFAULT_SIGNATURE = "每一件喜欢，都值得被好好记住。"
        private const val VERSION = 1
        private const val MAX_EDGE = 512
        private const val MAX_BYTES = 4 * 1024 * 1024
    }

    private val app = context.applicationContext
    private val file by lazy { AtomicFile(File(app.filesDir, "wardrobe_profile.bin")) }

    fun load(): Details {
        val source = try { file.openRead() } catch (error: FileNotFoundException) {
            if (file.baseFile.exists()) throw error
            return Details()
        }
        return source.use {
            if (source.channel.size() > MAX_BYTES) throw IOException("个人资料文件过大")
            val input = DataInputStream(source)
            if (input.readUnsignedByte() != VERSION) throw IOException("无法识别个人资料格式")
            val signature = input.readUTF()
            val avatar = if (input.readBoolean()) decodeAvatar(input.readBytes()) else null
            Details(signature, avatar)
        }
    }

    private fun decodeAvatar(bytes: ByteArray): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outMimeType != "image/png" || bounds.outWidth !in 1..MAX_EDGE || bounds.outWidth != bounds.outHeight)
            throw IOException("头像格式或尺寸异常")
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw IOException("无法读取头像")
    }

    fun save(details: Details, saveNickname: () -> Unit = {}) {
        val image = details.avatar
        if (image != null && (image.isRecycled || image.width !in 1..MAX_EDGE || image.width != image.height))
            throw IOException("请重新裁剪头像")
        val target = file.startWrite()
        try {
            val output = DataOutputStream(target)
            output.writeByte(VERSION)
            output.writeUTF(details.signature)
            output.writeBoolean(image != null)
            if (image != null && !image.compress(Bitmap.CompressFormat.PNG, 100, output))
                throw IOException("无法保存头像")
            output.flush()
            target.fd.sync()
            // Do not publish the staged profile if the existing nickname write fails.
            saveNickname()
            file.finishWrite(target)
        } catch (error: Throwable) {
            file.failWrite(target)
            if (error is OutOfMemoryError) throw IOException("头像处理内存不足，请稍后重试", error)
            throw error
        }
    }
}
