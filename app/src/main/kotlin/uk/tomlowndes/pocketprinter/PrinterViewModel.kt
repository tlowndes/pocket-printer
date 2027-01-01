package uk.tomlowndes.pocketprinter

import android.app.Application
import android.content.ClipData
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uk.tomlowndes.pocketprinter.print.BoothStrip
import uk.tomlowndes.pocketprinter.print.EscPos
import uk.tomlowndes.pocketprinter.print.Filter
import uk.tomlowndes.pocketprinter.print.PhotoJob
import uk.tomlowndes.pocketprinter.print.PhotoPrep
import uk.tomlowndes.pocketprinter.print.PrinterInfo
import uk.tomlowndes.pocketprinter.print.PrinterLink
import java.io.File
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/** A print waiting in the queue. It prints when you tap Next, one at a time. */
data class QueueItem(val id: Long, val label: String, val job: PhotoJob, val printed: Boolean = false)

data class UiState(
    val printer: PrinterInfo? = null,
    /** True while the printer list is showing: first run, or "Change". */
    val choosing: Boolean = false,
    val found: List<PrinterInfo> = emptyList(),
    val scanning: Boolean = false,
    /** The decoded photo, or the composed booth strip. Kept so the crop and filter can change without picking again. */
    val source: Bitmap? = null,
    val isStrip: Boolean = false,
    val square: Boolean = false,
    val filter: Filter = Filter.NORMAL,
    val job: PhotoJob? = null,
    /** 0..100 while a job is going to the printer, null otherwise. */
    val progress: Int? = null,
    val message: String? = null,
    val inBooth: Boolean = false,
    /** Shots taken so far in the booth, out of [BoothStrip.FRAMES]. */
    val boothShots: Int = 0,
    val queue: List<QueueItem> = emptyList(),
    val queueOpen: Boolean = false,
)

class PrinterViewModel(private val app: Application) : AndroidViewModel(app) {
    // The app opens on the photo screens, even with no printer: the printer is only asked for when printing.
    private val _state = MutableStateFlow(UiState(printer = PrinterLink.saved(app)))
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var prepJob: Job? = null
    private val frames = mutableListOf<Bitmap>()
    private var pendingShot: Uri? = null
    private var nextId = 0L

    // Printer

    fun scan() {
        if (_state.value.scanning) return
        _state.update { it.copy(scanning = true, found = emptyList(), message = null) }
        viewModelScope.launch {
            try {
                PrinterLink.scan(app) { p -> _state.update { s -> s.copy(found = s.found + p) } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(message = e.message ?: "Scan failed") }
            } finally {
                _state.update { it.copy(scanning = false) }
            }
        }
    }

    fun choose(printer: PrinterInfo) {
        PrinterLink.save(app, printer)
        _state.update { it.copy(printer = printer, choosing = false, found = emptyList(), message = null) }
    }

    fun startChoosing() = _state.update { it.copy(choosing = true, found = emptyList(), message = null) }

    fun cancelChoosing() = _state.update { it.copy(choosing = false, found = emptyList(), message = null) }

    // Single photo

    fun pick(uri: Uri) {
        prepJob?.cancel()
        prepJob = viewModelScope.launch {
            _state.update { it.copy(source = null, job = null, square = false, isStrip = false, message = null) }
            try {
                val bitmap = withContext(Dispatchers.IO) { PhotoPrep.decode(app, uri) }
                _state.update { it.copy(source = bitmap) }
                makePreview()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(source = null, message = "Couldn't open that photo") }
            }
        }
    }

    fun setSquare(square: Boolean) {
        if (square == _state.value.square) return
        _state.update { it.copy(square = square) }
        rebuildPreview()
    }

    fun setFilter(filter: Filter) {
        if (filter == _state.value.filter) return
        _state.update { it.copy(filter = filter) }
        rebuildPreview()
    }

    fun clearPhoto() {
        prepJob?.cancel()
        _state.update { it.copy(source = null, job = null, square = false, isStrip = false, message = null) }
    }

    private fun rebuildPreview() {
        prepJob?.cancel()
        prepJob = viewModelScope.launch { makePreview() }
    }

    private suspend fun makePreview() {
        val s = _state.value
        val source = s.source ?: return
        val job = withContext(Dispatchers.Default) {
            if (s.isStrip) PhotoPrep.toJob(source, s.filter) else PhotoPrep.prepare(source, s.square, s.filter)
        }
        _state.update { it.copy(job = job) }
    }

    // Booth

    fun startBooth() {
        frames.clear()
        prepJob?.cancel()
        _state.update {
            it.copy(inBooth = true, boothShots = 0, source = null, job = null, isStrip = false, message = null)
        }
    }

    fun cancelBooth() {
        frames.clear()
        pendingShot = null
        _state.update { it.copy(inBooth = false, boothShots = 0, message = null) }
    }

    /** A new file for the camera to write the next shot into. */
    fun takeBoothShot(): Uri {
        val dir = File(app.cacheDir, "booth").apply { mkdirs() }
        val file = File(dir, "shot-${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", file)
        pendingShot = uri
        _state.update { it.copy(message = null) }
        return uri
    }

    fun boothShotTaken() {
        val uri = pendingShot ?: return
        pendingShot = null
        viewModelScope.launch {
            try {
                val bitmap = withContext(Dispatchers.IO) { PhotoPrep.decode(app, uri) }
                frames.add(bitmap)
                _state.update { it.copy(boothShots = frames.size) }
                if (frames.size >= BoothStrip.FRAMES) finishBooth()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(message = "Couldn't read that shot. Try again.") }
            }
        }
    }

    fun boothShotCancelled() {
        pendingShot = null
        _state.update { it.copy(message = "Shot cancelled. Try again.") }
    }

    fun boothFromGallery(uris: List<Uri>) {
        if (uris.size < BoothStrip.FRAMES) {
            _state.update { it.copy(message = "Pick ${BoothStrip.FRAMES} photos") }
            return
        }
        viewModelScope.launch {
            try {
                val bitmaps = withContext(Dispatchers.IO) {
                    uris.take(BoothStrip.FRAMES).map { PhotoPrep.decode(app, it) }
                }
                frames.clear()
                frames.addAll(bitmaps)
                _state.update { it.copy(boothShots = frames.size) }
                finishBooth()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(message = "Couldn't open those photos") }
            }
        }
    }

    private suspend fun finishBooth() {
        val shots = frames.toList()
        frames.clear()
        val strip = withContext(Dispatchers.Default) { BoothStrip.compose(shots) }
        prepJob?.cancel()
        _state.update {
            it.copy(
                inBooth = false, boothShots = 0, source = strip, isStrip = true,
                square = false, job = null, message = null,
            )
        }
        makePreview()
    }

    // Queue

    fun openQueue(open: Boolean) = _state.update { it.copy(queueOpen = open, message = null) }

    fun addToQueue() {
        val s = _state.value
        val job = s.job ?: return
        val label = (if (s.isStrip) "Strip" else "Photo") + " · " + LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
        _state.update {
            it.copy(
                queue = it.queue + QueueItem(nextId++, label, job),
                queueOpen = true,
                source = null, job = null, isStrip = false, square = false, message = null,
            )
        }
    }

    fun printNextFromQueue() {
        val item = _state.value.queue.firstOrNull { !it.printed } ?: return
        send(item.job) { markPrinted(item.id) }
    }

    private fun markPrinted(id: Long) {
        _state.update { s -> s.copy(queue = s.queue.map { if (it.id == id) it.copy(printed = true) else it }) }
    }

    fun clearQueue() = _state.update { it.copy(queue = emptyList(), message = null) }

    // Print

    fun printPreview() {
        val job = _state.value.job ?: return
        send(job) {}
    }

    private fun send(job: PhotoJob, onDone: () -> Unit) {
        val s = _state.value
        if (s.progress != null) return
        val printer = s.printer
        if (printer == null) {
            // No printer yet: open the connect screen. The photo and queue stay put.
            _state.update { it.copy(choosing = true, found = emptyList(), message = "Connect a printer to print. Your photo stays here.") }
            return
        }
        if (!PrinterLink.allowed(app)) {
            _state.update { it.copy(message = "Allow Bluetooth first") }
            return
        }
        _state.update { it.copy(progress = 0, message = null) }
        viewModelScope.launch {
            try {
                val bytes = withContext(Dispatchers.Default) { EscPos.job(job.bits, job.bytesPerRow, job.height) }
                PrinterLink.print(app, printer, bytes) { pc -> _state.update { it.copy(progress = pc) } }
                _state.update { it.copy(progress = null, message = "Printed") }
                onDone()
            } catch (e: CancellationException) {
                _state.update { it.copy(progress = null) }
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(progress = null, message = e.message ?: "Print failed") }
            }
        }
    }

    // Export

    /** Opens the system share sheet with the printout as a PNG, so it can go to any app. */
    fun share() {
        val job = _state.value.job ?: return
        viewModelScope.launch {
            try {
                val uri = withContext(Dispatchers.IO) { writeExport(job) }
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "image/png"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    clipData = ClipData.newRawUri(null, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                app.startActivity(Intent.createChooser(intent, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(message = "Couldn't share that") }
            }
        }
    }

    /** Saves the printout as a PNG to Pictures/Pocket Printer in the gallery. */
    fun saveToGallery() {
        val job = _state.value.job ?: return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val resolver = app.contentResolver
                    val name = "pocket-${System.currentTimeMillis()}.png"
                    val values = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, name)
                        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Pocket Printer")
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    }
                    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                        ?: error("Couldn't create the file")
                    resolver.openOutputStream(uri)?.use { job.preview.compress(Bitmap.CompressFormat.PNG, 100, it) }
                        ?: error("Couldn't write the file")
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                }
                _state.update { it.copy(message = "Saved to Pictures/Pocket Printer") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(message = e.message ?: "Couldn't save that") }
            }
        }
    }

    private fun writeExport(job: PhotoJob): Uri {
        val dir = File(app.cacheDir, "export").apply { mkdirs() }
        val file = File(dir, "pocket-print.png")
        file.outputStream().use { job.preview.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return FileProvider.getUriForFile(app, "${app.packageName}.files", file)
    }
}
