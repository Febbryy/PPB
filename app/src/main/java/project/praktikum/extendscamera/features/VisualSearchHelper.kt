package project.praktikum.extendscamera.features

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

object VisualSearchHelper {

    fun searchWithGoogleLens(context: Context, imageFile: File): Boolean {
        val contentUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            imageFile
        )

        val baseIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/jpeg"
            putExtra(Intent.EXTRA_STREAM, contentUri)
            clipData = ClipData.newRawUri("Foto", contentUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        val lensIntent = Intent(baseIntent).apply {
            setPackage("com.google.ar.lens")
        }

        val targetIntent = if (lensIntent.resolveActivity(context.packageManager) != null) {
            lensIntent
        } else {
            Intent.createChooser(baseIntent, "Cari kecocokan gambar di Google")
        }

        return try {
            context.startActivity(targetIntent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }
}