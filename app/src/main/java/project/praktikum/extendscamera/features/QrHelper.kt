package project.praktikum.extendscamera.features

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage

class QrHelper {
    //konfigurasi untuk scanner hanya mendeteksi barcode saja
    private val options = BarcodeScannerOptions.Builder()
        .setBarcodeFormats(
            Barcode.FORMAT_QR_CODE,
            Barcode.FORMAT_EAN_13,
            Barcode.FORMAT_EAN_8,
            Barcode.FORMAT_UPC_A,
            Barcode.FORMAT_UPC_E,
            Barcode.FORMAT_CODE_128,
            Barcode.FORMAT_CODE_39
        )
        .build()

    //mendefinisakan client scanner berisikan konfigurasi QR code yg sebelum nya di konfigurasi
    private val scanner = BarcodeScanning.getClient(options)

    fun scanFromUri(
        context: Context,
        imageUri: Uri,
        onResult: (List<Barcode>)->Unit,
        onError: (Exception) -> Unit
    ){
        try {
            val image = InputImage.fromFilePath(context, imageUri)
            scanner.process(image)
                .addOnSuccessListener { barcodes ->
                    onResult(barcodes)
                }
                .addOnFailureListener { exception ->
                    onError(exception)
                }
        }catch(e: Exception){
            onError(e)
        }
    }

    fun openQrAction(context: Context, barcode:Barcode):Boolean{
        val rawValue = barcode.rawValue?.trim().orEmpty()
        if(rawValue.isEmpty())return false

        val targetUri = when{
            barcode.valueType == Barcode.TYPE_URL -> {
                val url = barcode.url?.url?.takeIf{it.isNotBlank()}?:rawValue
                toHttpUri(rawValue)
            }
            else -> {
                Uri.parse("https://www.google.com/search?q=${Uri.encode(rawValue)}")
            }
        }
        val intent = Intent(Intent.ACTION_VIEW, targetUri)
        val chooser = Intent.createChooser(intent, "buka hasil QR code dengan : ")
        return try{
            context.startActivity(chooser)
            true
        }catch(_: ActivityNotFoundException){
            false
        }
    }

    private fun toHttpUri(raw:String):Uri{
        val normalized = if(
            raw.startsWith("http://") ||
            raw.startsWith("https://")
        ){
            raw
        }else{
            "https://$raw"
        }
        return Uri.parse(normalized)
    }
    fun close(){
        scanner.close()
    }
}