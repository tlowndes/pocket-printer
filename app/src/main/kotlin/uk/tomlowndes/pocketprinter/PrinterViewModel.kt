package uk.tomlowndes.pocketprinter

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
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
import uk.tomlowndes.pocketprinter.print.EscPos
import uk.tomlowndes.pocketprinter.print.PhotoJob
import uk.tomlowndes.pocketprinter.print.PhotoPrep
import uk.tomlowndes.pocketprinter.print.PrinterInfo
import uk.tomlowndes.pocketprinter.print.PrinterLink

data class UiState(
    val printer: PrinterInfo? = null,
    /** True while the printer list is showing: first run, or "Change". */
    val choosing: Boolean = false,
    val found: List<PrinterInfo> = emptyList(),
    val scanning: Boolean = false,
    /** The decoded photo, kept so the crop can change without picking again. */
    val source: Bitmap? = null,
    val square: Boolean = false,
    val job: PhotoJob? = null,
    /** 0..100 while a job is going to the printer, null otherwise. */
    val progress: Int? = null,
    val message: String? = null,
)

class PrinterViewModel(private val app: Application) : AndroidViewModel(app) {
    private val _state = MutableStateFlow(
        PrinterLink.saved(app).let { saved -> UiState(printer = saved, choosing = saved == null) },
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var prepJob: Job? = null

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

    fun pick(uri: Uri) {
        prepJob?.cancel()
        prepJob = viewModelScope.launch {
            _state.update { it.copy(source = null, job = null, square = false, message = null) }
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
        prepJob?.cancel()
        prepJob = viewModelScope.launch { makePreview() }
    }

    fun clearPhoto() {
        prepJob?.cancel()
        _state.update { it.copy(source = null, job = null, square = false, message = null) }
    }

    private suspend fun makePreview() {
        val s = _state.value
        val source = s.source ?: return
        val job = withContext(Dispatchers.Default) { PhotoPrep.prepare(source, s.square) }
        _state.update { it.copy(job = job) }
    }

    fun print() {
        val s = _state.value
        val printer = s.printer ?: return
        val job = s.job ?: return
        if (s.progress != null) return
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
            } catch (e: CancellationException) {
                _state.update { it.copy(progress = null) }
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(progress = null, message = e.message ?: "Print failed") }
            }
        }
    }
}
