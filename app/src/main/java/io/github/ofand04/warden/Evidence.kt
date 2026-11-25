package io.github.ofand04.warden

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

/** Short-lived private store for photos that have to be forwarded by hand (WhatsApp / Signal). */
object Evidence {
    private const val MAX_FILES = 10

    private fun dir(context: Context): File =
        File(context.applicationContext.filesDir, "evidence").apply { mkdirs() }

    @Synchronized
    fun save(context: Context, photos: List<ByteArray>) {
        val d = dir(context)
        val stamp = System.currentTimeMillis()
        photos.forEachIndexed { i, bytes -> File(d, "cap_${stamp}_$i.jpg").writeBytes(bytes) }
        d.listFiles()?.sortedBy { it.lastModified() }?.let { all ->
            all.take((all.size - MAX_FILES).coerceAtLeast(0)).forEach { it.delete() }
        }
    }

    @Synchronized
    fun files(context: Context): List<File> =
        dir(context).listFiles()?.sortedBy { it.lastModified() }.orEmpty()

    fun count(context: Context): Int = files(context).size

    @Synchronized
    fun clear(context: Context) {
        dir(context).listFiles()?.forEach { it.delete() }
    }

    fun uris(context: Context): List<Uri> = files(context).map {
        FileProvider.getUriForFile(context, "${context.packageName}.files", it)
    }
}

/** Opens WhatsApp or Signal with the photos attached. The final tap on "send" is the user's. */
object Share {
    private const val WHATSAPP = "com.whatsapp"
    private const val WHATSAPP_BUSINESS = "com.whatsapp.w4b"
    private const val SIGNAL = "org.thoughtcrime.securesms"

    fun launch(context: Context, channel: Channel, phone: String, uris: List<Uri>): Boolean {
        if (uris.isEmpty()) return false
        val digits = phone.filter { it.isDigit() }
        val packages = when (channel) {
            Channel.WHATSAPP -> listOf(WHATSAPP, WHATSAPP_BUSINESS)
            Channel.SIGNAL -> listOf(SIGNAL)
            Channel.TELEGRAM -> return false
        }
        for (pkg in packages) {
            val intent = build(uris).apply {
                setPackage(pkg)
                if (channel == Channel.WHATSAPP && digits.isNotEmpty()) {
                    putExtra("jid", "$digits@s.whatsapp.net")
                }
            }
            if (runCatching { context.startActivity(intent) }.isSuccess) return true
        }
        if (channel == Channel.WHATSAPP && digits.isNotEmpty()) {
            val link = Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$digits"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return runCatching { context.startActivity(link) }.isSuccess
        }
        return false
    }

    private fun build(uris: List<Uri>): Intent {
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE)
                .putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        }
        val clip = ClipData.newRawUri("photos", uris[0])
        uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
        return intent.apply {
            type = "image/jpeg"
            clipData = clip
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}
