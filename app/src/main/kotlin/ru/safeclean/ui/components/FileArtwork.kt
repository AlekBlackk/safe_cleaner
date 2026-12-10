package ru.safeclean.ui.components

import android.graphics.Bitmap
import android.os.Build
import android.os.CancellationSignal
import android.os.OperationCanceledException
import android.webkit.MimeTypeMap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.withContext
import ru.safeclean.core.InventoryEntry
import ru.safeclean.core.SourceKind
import ru.safeclean.core.isTachiyomiBackup
import ru.safeclean.storage.AndroidAnalysisReader
import java.util.Locale

internal enum class FileType(val groupLabel: String, val label: String) {
    PHOTO("Фотографии и изображения", "Изображение"), VIDEO("Видео", "Видео"),
    AUDIO("Музыка и аудио", "Аудио"), DOCUMENT("Документы", "Документ"),
    ARCHIVE("Архивы", "Архив"), INSTALLER("Установщики APK", "Установщик Android"),
    BACKUP("Резервные копии", "Резервная копия"), TEMPORARY("Временные файлы", "Временный файл"),
    FOLDER("Папки", "Папка"), OTHER("Прочие файлы", "Файл"),
}

internal val InventoryEntry.extensionLabel: String
    get() = name.substringAfterLast('.', "").takeIf { it.length in 1..10 }
        ?.uppercase(Locale.ROOT).orEmpty()

private val InventoryEntry.displayMimeType: String?
    get() = mimeType?.takeIf { it.isNotBlank() && it != "application/octet-stream" }
        ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(extensionLabel.lowercase(Locale.ROOT))

internal val InventoryEntry.fileType: FileType
    get() {
        val type = displayMimeType
        return when {
            isDirectory -> FileType.FOLDER
            isTachiyomiBackup || extensionLabel in setOf("BAK", "BACKUP") -> FileType.BACKUP
            extensionLabel == "APK" || type == "application/vnd.android.package-archive" -> FileType.INSTALLER
            extensionLabel in setOf("TMP", "TEMP", "PART", "CRDOWNLOAD") -> FileType.TEMPORARY
            type?.startsWith("image/") == true || id.kind == SourceKind.PREVIEW_CACHE -> FileType.PHOTO
            type?.startsWith("video/") == true -> FileType.VIDEO
            type?.startsWith("audio/") == true -> FileType.AUDIO
            extensionLabel in setOf("ZIP", "RAR", "7Z", "TAR", "GZ", "BZ2", "XZ") -> FileType.ARCHIVE
            type?.startsWith("text/") == true ||
                extensionLabel in setOf("PDF", "DOC", "DOCX", "ODT", "XLS", "XLSX", "ODS", "PPT", "PPTX", "RTF") -> FileType.DOCUMENT
            else -> FileType.OTHER
        }
    }

internal val InventoryEntry.typeLabel: String
    get() = when {
        isTachiyomiBackup -> "Резервная копия Tachiyomi"
        id.kind == SourceKind.PREVIEW_CACHE -> "Эскиз SafeClean"
        extensionLabel.isEmpty() || fileType == FileType.FOLDER -> fileType.label
        else -> "${fileType.label} · $extensionLabel"
    }

internal val InventoryEntry.supportsPreview: Boolean
    get() = fileType == FileType.PHOTO ||
        mimeType?.startsWith("video/") == true && Build.VERSION.SDK_INT >= 27

@OptIn(ExperimentalCoroutinesApi::class)
private val previewDispatcher = Dispatchers.IO.limitedParallelism(1)

@Composable
internal fun FileArtwork(entry: InventoryEntry, modifier: Modifier, large: Boolean = false) {
    val context = LocalContext.current.applicationContext
    val canPreview = entry.supportsPreview
    var bitmap by remember(entry, large) { mutableStateOf<Bitmap?>(null) }
    var finished by remember(entry, large) { mutableStateOf(false) }
    val signal = remember(entry, large) { CancellationSignal() }
    DisposableEffect(signal) { onDispose { Dispatchers.IO.asExecutor().execute(signal::cancel) } }
    LaunchedEffect(signal, canPreview) {
        if (canPreview) {
            bitmap = withContext(previewDispatcher) {
                try {
                    AndroidAnalysisReader(context, signal).preview(entry, if (large) 512 else 112, large)
                } catch (_: OperationCanceledException) {
                    null
                }
            }
        }
        finished = true
    }
    Box(modifier.clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center) {
        val image = bitmap
        if (image != null) {
            Image(image.asImageBitmap(), if (large) entry.displayName else null, Modifier.fillMaxSize(),
                contentScale = if (large) ContentScale.Fit else ContentScale.Crop)
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(4.dp)) {
                AppIcon(if (entry.isDirectory) Glyph.FOLDER else Glyph.FILE)
                if (large && canPreview) {
                    Text(if (finished) "Превью недоступно" else "Загрузка превью…",
                        style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}
