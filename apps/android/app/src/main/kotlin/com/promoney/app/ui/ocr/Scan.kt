package com.promoney.app.ui.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.promoney.app.ui.components.ErrorMessage
import com.promoney.app.ui.components.PrimaryButton
import com.promoney.app.ui.components.ScreenScaffold
import com.promoney.app.ui.components.TextInput
import com.promoney.app.ui.theme.LocalFinanceColors
import com.promoney.core.ocr.ReceiptParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.time.LocalDate
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** On-device OCR (Google ML Kit Text Recognition v2) — the image is not uploaded for recognition. */
private suspend fun recognize(bitmap: Bitmap): String = suspendCancellableCoroutine { cont ->
    TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).process(InputImage.fromBitmap(bitmap, 0))
        .addOnSuccessListener { cont.resume(it.text) }
        .addOnFailureListener { cont.resumeWithException(it) }
}

/** Downscale to ≤ 1600 px and save as JPEG q80 (what gets attached if the user keeps the receipt). */
private suspend fun saveCompressed(c: Context, bitmap: Bitmap): File = withContext(Dispatchers.IO) {
    val scale = minOf(1f, 1600f / maxOf(bitmap.width, bitmap.height))
    val b = if (scale < 1f) Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt(), (bitmap.height * scale).toInt(), true) else bitmap
    val dir = File(c.cacheDir, "captures").apply { mkdirs() }
    File(dir, "receipt_${System.currentTimeMillis()}.jpg").also { f -> f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 80, it) } }
}

private fun decode(c: Context, uri: Uri): Bitmap? = c.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }

@Composable
fun ScanScreen(back: () -> Unit, continueToForm: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var result by remember { mutableStateOf<ReceiptParser.Result?>(null) }
    var file by remember { mutableStateOf<File?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun process(b: Bitmap) {
        bitmap = b; busy = true; error = null; result = null
        scope.launch {
            val started = System.currentTimeMillis()
            try {
                file = saveCompressed(context, b)
                val parsed = ReceiptParser.parse(recognize(b), LocalDate.now())
                // Let the scan animation play at least one full sweep so the result does not just flash in.
                kotlinx.coroutines.delay((1800 - (System.currentTimeMillis() - started)).coerceAtLeast(0))
                result = parsed
            } catch (t: Throwable) { error = "generic" } finally { busy = false }
        }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { b -> b?.let(::process) }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let { decode(context, it) }?.let(::process) }

    ScreenScaffold("Scan receipt", onBack = back) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton("Take photo", busy, { camera.launch(null) }, Modifier.weight(1f))
                OutlinedButton(onClick = { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("From gallery") }
            }
            val img = remember(bitmap) { bitmap?.asImageBitmap() }
            if (img == null) ScanIdleHero()
            else ScannerFrame(img, scanning = busy, done = !busy && result != null)
            androidx.compose.animation.AnimatedVisibility(busy, enter = androidx.compose.animation.fadeIn(), exit = androidx.compose.animation.fadeOut()) { ScanningStatus() }
            Text("Text is read on your phone. You review every field before anything is saved.", style = MaterialTheme.typography.bodySmall,
                color = LocalFinanceColors.current.muted)
            ErrorMessage(error)
            androidx.compose.animation.AnimatedVisibility(result != null && !busy,
                enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(300, delayMillis = 350)) +
                    androidx.compose.animation.slideInVertically(androidx.compose.animation.core.tween(300, delayMillis = 350)) { it / 8 }) {
                result?.let { r -> Review(r, file) { json -> continueToForm(json) } }
            }
        }
    }
}

/** OCR review: each suggested field with its confidence; low-confidence fields are highlighted. */
@Composable
private fun Review(r: ReceiptParser.Result, image: File?, next: (String) -> Unit) {
    var merchant by remember(r) { mutableStateOf(r.merchant.value ?: "") }
    var total by remember(r) { mutableStateOf(com.promoney.app.ui.components.editAmount(r.total.value)) }
    var date by remember(r) { mutableStateOf(r.date.value?.toString() ?: LocalDate.now().toString()) }
    var tax by remember(r) { mutableStateOf(com.promoney.app.ui.components.editAmount(r.tax.value)) }
    var currency by remember(r) { mutableStateOf(r.currency.value ?: "PKR") }
    var keep by remember { mutableStateOf(true) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Check the details", style = MaterialTheme.typography.titleMedium)
        Field("Merchant", merchant, { merchant = it }, r.merchant.confidence)
        Field("Total", total, { total = it }, r.total.confidence)
        Field("Date (yyyy-mm-dd)", date, { date = it }, r.date.confidence)
        Field("Tax", tax, { tax = it }, r.tax.confidence)
        Field("Currency", currency, { currency = it.uppercase().take(3) }, r.currency.confidence)
        com.promoney.app.ui.components.SwitchRow("Keep receipt photo with the transaction", keep) { keep = it }
        PrimaryButton("Continue", false, {
            next(buildJsonObject {
                put("merchant", merchant); put("total", total.replace(",", "")); put("date", date); put("currency", currency)
                if (tax.isNotBlank()) put("tax", tax)
                if (keep && image != null) put("image", image.absolutePath)
                put("confidence", buildJsonObject {
                    put("merchant", r.merchant.confidence); put("total", r.total.confidence); put("date", r.date.confidence)
                    put("tax", r.tax.confidence); put("currency", r.currency.confidence)
                })
            }.toString())
        })
    }
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit, confidence: Double) {
    val fc = LocalFinanceColors.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        androidx.compose.foundation.layout.Box(Modifier.weight(1f)) { TextInput(value, onChange, label, isError = confidence < 0.85) }
        AssistChip(onClick = {}, label = { Text(if (confidence >= 0.85) "High" else if (confidence > 0) "Check" else "Not found",
            color = if (confidence >= 0.85) fc.income else fc.warning) })
    }
}
