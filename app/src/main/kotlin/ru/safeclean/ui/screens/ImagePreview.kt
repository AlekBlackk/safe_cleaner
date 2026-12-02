package ru.safeclean.ui.screens

import android.graphics.Bitmap
import android.os.CancellationSignal
import android.os.OperationCanceledException
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.withContext
import ru.safeclean.core.InventoryEntry
import ru.safeclean.storage.AndroidAnalysisReader
import ru.safeclean.storage.LocalPreviews
import java.io.IOException

@Composable
internal fun ImagePreview(entry: InventoryEntry, dismiss: () -> Unit) {
    val context = LocalContext.current.applicationContext
    var image by remember(entry.id) { mutableStateOf<Bitmap?>(null) }
    var finished by remember(entry.id) { mutableStateOf(false) }
    val signal = remember(entry.id) { CancellationSignal() }
    DisposableEffect(signal) { onDispose { Dispatchers.IO.asExecutor().execute(signal::cancel) } }
    LaunchedEffect(entry.id) {
        image = withContext(Dispatchers.IO) {
            try {
                LocalPreviews(context).preview(entry) { AndroidAnalysisReader(context, signal).thumbnail(entry, 512) }
            } catch (_: IOException) { null }
              catch (_: SecurityException) { null }
              catch (_: OperationCanceledException) { null }
        }
        finished = true
    }
    AlertDialog(onDismissRequest = dismiss, title = { Text(entry.name) }, text = {
        val bitmap = image
        when {
            bitmap != null -> Image(bitmap.asImageBitmap(), entry.name, Modifier.fillMaxWidth())
            finished -> Text("Не удалось открыть изображение.")
            else -> CircularProgressIndicator()
        }
    }, confirmButton = { TextButton(onClick = dismiss) { Text("Закрыть") } })
}
