package uk.tomlowndes.pocketprinter

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import uk.tomlowndes.pocketprinter.print.PrinterInfo
import uk.tomlowndes.pocketprinter.print.PrinterLink

/** Picks the screen: printer list on first run or when changing, then the photo pick, then the preview. */
@Composable
fun PocketApp(vm: PrinterViewModel) {
    val s by vm.state.collectAsState()
    val ctx = LocalContext.current
    var allowed by remember { mutableStateOf(PrinterLink.allowed(ctx)) }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        allowed = PrinterLink.allowed(ctx)
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.pick(uri)
    }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp, vertical = 20.dp),
    ) {
        val printer = s.printer
        when {
            s.choosing || printer == null -> PrinterSetup(
                found = s.found,
                scanning = s.scanning,
                allowed = allowed,
                message = s.message,
                canCancel = printer != null,
                onAllow = { permissions.launch(PrinterLink.permissions) },
                onScan = vm::scan,
                onChoose = vm::choose,
                onCancel = vm::cancelChoosing,
            )
            s.source == null -> PickScreen(
                printer = printer,
                message = s.message,
                onChange = vm::startChoosing,
                onPick = {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
            )
            else -> PreviewScreen(
                s = s,
                printer = printer,
                onChange = vm::startChoosing,
                onSquare = vm::setSquare,
                onPrint = vm::print,
                onAnother = vm::clearPhoto,
            )
        }
    }
}

@Composable
private fun ColumnScope.PrinterSetup(
    found: List<PrinterInfo>,
    scanning: Boolean,
    allowed: Boolean,
    message: String?,
    canCancel: Boolean,
    onAllow: () -> Unit,
    onScan: () -> Unit,
    onChoose: (PrinterInfo) -> Unit,
    onCancel: () -> Unit,
) {
    Title("Find your printer")
    Body("Switch on the M02 Pro and keep it close by, then scan.")
    Spacer(Modifier.height(20.dp))

    if (!allowed) {
        Button(onClick = onAllow, modifier = Modifier.fillMaxWidth()) { Text("Allow Bluetooth") }
    } else {
        Button(onClick = onScan, enabled = !scanning, modifier = Modifier.fillMaxWidth()) {
            Text(if (scanning) "Scanning…" else "Scan for printers")
        }
        Spacer(Modifier.height(12.dp))
        LazyColumn(Modifier.weight(1f)) {
            items(found.sortedByDescending { PrinterLink.looksLikePrinter(it.name) }, key = { it.address }) { p ->
                PrinterRow(p) { onChoose(p) }
            }
        }
    }

    message?.let { Notice(it) }
    if (canCancel) {
        TextButton(onClick = onCancel) { Text("Keep current printer") }
    }
}

@Composable
private fun ColumnScope.PickScreen(printer: PrinterInfo?, message: String?, onChange: () -> Unit, onPick: () -> Unit) {
    PrinterLine(printer, onChange)
    Spacer(Modifier.weight(1f))
    Title("Pick a photo")
    Body("It's cropped, greyed and dithered to fit the paper.")
    Spacer(Modifier.height(20.dp))
    Button(onClick = onPick, modifier = Modifier.fillMaxWidth()) { Text("Choose photo") }
    message?.let { Notice(it) }
    Spacer(Modifier.weight(1f))
}

@Composable
private fun ColumnScope.PreviewScreen(
    s: UiState,
    printer: PrinterInfo?,
    onChange: () -> Unit,
    onSquare: (Boolean) -> Unit,
    onPrint: () -> Unit,
    onAnother: () -> Unit,
) {
    PrinterLine(printer, onChange)
    Spacer(Modifier.height(16.dp))

    // The paper: what comes out of the printer, at the printer's own width.
    Box(
        Modifier
            .weight(1f)
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
            .padding(16.dp),
        contentAlignment = Alignment.Center,
    ) {
        val job = s.job
        if (job != null) {
            Image(
                bitmap = job.preview.asImageBitmap(),
                contentDescription = "Preview of the printout",
                contentScale = ContentScale.Fit,
                filterQuality = FilterQuality.None,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text("Preparing…", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    Spacer(Modifier.height(16.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = !s.square, onClick = { onSquare(false) }, label = { Text("Original") })
        FilterChip(selected = s.square, onClick = { onSquare(true) }, label = { Text("Square") })
    }
    Spacer(Modifier.height(16.dp))

    val progress = s.progress
    if (progress != null) {
        LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
    }
    Button(
        onClick = onPrint,
        enabled = s.job != null && progress == null,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(if (progress != null) "Printing $progress%" else "Print")
    }
    TextButton(onClick = onAnother, modifier = Modifier.fillMaxWidth()) { Text("Choose another photo") }
    s.message?.let { Notice(it) }
}

@Composable
private fun PrinterLine(printer: PrinterInfo?, onChange: () -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            "Printing to ${printer?.name ?: "—"}",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = onChange) { Text("Change") }
    }
}

@Composable
private fun PrinterRow(printer: PrinterInfo, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 14.dp)) {
        Text(printer.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
        Text(
            printer.address,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        HorizontalDivider(Modifier.padding(top = 14.dp), color = MaterialTheme.colorScheme.outline)
    }
}

@Composable
private fun Title(text: String) {
    Text(text, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun Body(text: String) {
    Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Notice(text: String) {
    Spacer(Modifier.height(12.dp))
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
}
