package uk.tomlowndes.pocketprinter

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import uk.tomlowndes.pocketprinter.print.BoothStrip
import uk.tomlowndes.pocketprinter.print.Filter
import uk.tomlowndes.pocketprinter.print.PrinterInfo
import uk.tomlowndes.pocketprinter.print.PrinterLink

/** Picks the screen: printer list on first run or when changing, then queue, booth, pick, and preview. */
@Composable
fun PocketApp(vm: PrinterViewModel) {
    val s by vm.state.collectAsState()
    val ctx = LocalContext.current
    var allowed by remember { mutableStateOf(PrinterLink.allowed(ctx)) }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        allowed = PrinterLink.allowed(ctx)
    }
    val photoRequest = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.pick(uri)
    }
    val boothPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(BoothStrip.FRAMES),
    ) { uris -> if (uris.isNotEmpty()) vm.boothFromGallery(uris) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (ok) vm.boothShotTaken() else vm.boothShotCancelled()
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp, vertical = 20.dp)) {
        val printer = s.printer
        when {
            s.choosing -> PrinterSetup(
                found = s.found,
                scanning = s.scanning,
                allowed = allowed,
                message = s.message,
                canCancel = true,
                cancelLabel = if (printer == null) "Not now" else "Keep current printer",
                onAllow = { permissions.launch(PrinterLink.permissions) },
                onScan = vm::scan,
                onChoose = vm::choose,
                onCancel = vm::cancelChoosing,
            )
            s.queueOpen -> QueueScreen(
                s = s,
                printer = printer,
                onChange = vm::startChoosing,
                onBack = { vm.openQueue(false) },
                onAdd = {
                    vm.openQueue(false)
                    picker.launch(photoRequest)
                },
                onNext = vm::printNextFromQueue,
                onClear = vm::clearQueue,
            )
            s.inBooth -> BoothScreen(
                shots = s.boothShots,
                message = s.message,
                onShoot = { camera.launch(vm.takeBoothShot()) },
                onGallery = { boothPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                onCancel = vm::cancelBooth,
            )
            s.source == null -> PickScreen(
                printer = printer,
                message = s.message,
                queued = s.queue.count { !it.printed },
                onChange = vm::startChoosing,
                onPick = { picker.launch(photoRequest) },
                onBooth = vm::startBooth,
                onQueue = { vm.openQueue(true) },
            )
            else -> PreviewScreen(
                s = s,
                printer = printer,
                onChange = vm::startChoosing,
                onSquare = vm::setSquare,
                onFilter = vm::setFilter,
                onPrint = vm::printPreview,
                onQueue = vm::addToQueue,
                onShare = vm::share,
                onSave = vm::saveToGallery,
                onAnother = vm::clearPhoto,
                onQueueOpen = { vm.openQueue(true) },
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
    cancelLabel: String,
    onAllow: () -> Unit,
    onScan: () -> Unit,
    onChoose: (PrinterInfo) -> Unit,
    onCancel: () -> Unit,
) {
    Title("Connect your printer")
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
        TextButton(onClick = onCancel) { Text(cancelLabel) }
    }
}

@Composable
private fun ColumnScope.PickScreen(
    printer: PrinterInfo?,
    message: String?,
    queued: Int,
    onChange: () -> Unit,
    onPick: () -> Unit,
    onBooth: () -> Unit,
    onQueue: () -> Unit,
) {
    PrinterLine(printer, onChange)
    Spacer(Modifier.weight(1f))
    Title("Pick a photo")
    Body("It's cropped, toned, greyed and dithered to fit the paper.")
    Spacer(Modifier.height(20.dp))
    Button(onClick = onPick, modifier = Modifier.fillMaxWidth()) { Text("Choose photo") }
    Spacer(Modifier.height(8.dp))
    OutlinedButton(onClick = onBooth, modifier = Modifier.fillMaxWidth()) { Text("Photo booth: four photos") }
    TextButton(onClick = onQueue, modifier = Modifier.fillMaxWidth()) {
        Text(if (queued > 0) "Print queue ($queued waiting)" else "Print queue")
    }
    message?.let { Notice(it) }
    Spacer(Modifier.weight(1f))
}

@Composable
private fun ColumnScope.BoothScreen(
    shots: Int,
    message: String?,
    onShoot: () -> Unit,
    onGallery: () -> Unit,
    onCancel: () -> Unit,
) {
    var started by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var count by remember { mutableIntStateOf(3) }

    // Each shot: a 3-2-1 countdown, then the camera. A new shot starts when the count goes up or Try again is tapped.
    LaunchedEffect(started, shots, attempt) {
        if (!started) return@LaunchedEffect
        count = 3
        while (count > 0) {
            delay(1_000)
            count--
        }
        onShoot()
    }

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text(
            if (started) "Photo booth · ${minOf(shots + 1, BoothStrip.FRAMES)} of ${BoothStrip.FRAMES}" else "Photo booth",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = onCancel) { Text("Cancel") }
    }
    Spacer(Modifier.weight(1f))

    if (!started) {
        Title("Four photos, one strip")
        Body("Each shot has a 3-2-1 countdown. The four come out as one print.")
        Spacer(Modifier.height(20.dp))
        Button(onClick = { started = true }, modifier = Modifier.fillMaxWidth()) { Text("Start with camera") }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = onGallery, modifier = Modifier.fillMaxWidth()) { Text("Pick four from gallery") }
    } else {
        Text(
            if (count > 0) "$count" else "Smile",
            style = MaterialTheme.typography.displayLarge,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        LinearProgressIndicator(
            progress = { shots / BoothStrip.FRAMES.toFloat() },
            modifier = Modifier.fillMaxWidth(),
        )
        message?.let { Notice(it) }
        if (message != null) {
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = { attempt++ }, modifier = Modifier.fillMaxWidth()) { Text("Try again") }
        }
    }
    Spacer(Modifier.weight(1f))
}

@Composable
private fun ColumnScope.QueueScreen(
    s: UiState,
    printer: PrinterInfo?,
    onChange: () -> Unit,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onNext: () -> Unit,
    onClear: () -> Unit,
) {
    PrinterLine(printer, onChange)
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Title("Print queue")
        TextButton(onClick = onBack) { Text("Back") }
    }
    val waiting = s.queue.count { !it.printed }
    val printed = s.queue.size - waiting

    if (s.queue.isEmpty()) {
        Body("Nothing queued. Add a photo or strip, and it waits here until you tap Next.")
    } else {
        LazyColumn(Modifier.weight(1f)) {
            items(s.queue, key = { it.id }) { item ->
                Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Image(
                        bitmap = item.job.preview.asImageBitmap(),
                        contentDescription = item.label,
                        contentScale = ContentScale.Crop,
                        filterQuality = FilterQuality.None,
                        modifier = Modifier.size(56.dp).background(MaterialTheme.colorScheme.surfaceVariant),
                    )
                    Column(Modifier.padding(start = 14.dp).weight(1f)) {
                        Text(item.label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        Text(
                            if (item.printed) "Printed" else "Waiting",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            }
        }
    }

    s.progress?.let { pc ->
        Spacer(Modifier.height(12.dp))
        LinearProgressIndicator(progress = { pc / 100f }, modifier = Modifier.fillMaxWidth())
    }
    Spacer(Modifier.height(12.dp))
    if (s.queue.isNotEmpty()) {
        Text(
            "Printed $printed of ${s.queue.size}. Tap Next when you're ready.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))
    }
    Button(
        onClick = onNext,
        enabled = waiting > 0 && s.progress == null,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(if (s.progress != null) "Printing ${s.progress}%" else "Next")
    }
    Spacer(Modifier.height(8.dp))
    OutlinedButton(onClick = onAdd, modifier = Modifier.fillMaxWidth()) { Text("Add photo") }
    if (s.queue.isNotEmpty()) {
        TextButton(onClick = onClear, modifier = Modifier.fillMaxWidth()) { Text("Clear queue") }
    }
    s.message?.let { Notice(it) }
}

@Composable
private fun ColumnScope.PreviewScreen(
    s: UiState,
    printer: PrinterInfo?,
    onChange: () -> Unit,
    onSquare: (Boolean) -> Unit,
    onFilter: (Filter) -> Unit,
    onPrint: () -> Unit,
    onQueue: () -> Unit,
    onShare: () -> Unit,
    onSave: () -> Unit,
    onAnother: () -> Unit,
    onQueueOpen: () -> Unit,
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

    Spacer(Modifier.height(14.dp))
    if (!s.isStrip) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !s.square, onClick = { onSquare(false) }, label = { Text("Original") })
            FilterChip(selected = s.square, onClick = { onSquare(true) }, label = { Text("Square") })
        }
        Spacer(Modifier.height(8.dp))
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Filter.entries.forEach { f ->
            FilterChip(selected = s.filter == f, onClick = { onFilter(f) }, label = { Text(f.label) })
        }
    }
    Spacer(Modifier.height(14.dp))

    s.progress?.let { pc ->
        LinearProgressIndicator(progress = { pc / 100f }, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
    }
    Button(
        onClick = onPrint,
        enabled = s.job != null && s.progress == null,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            when {
                s.progress != null -> "Printing ${s.progress}%"
                s.isStrip -> "Print strip"
                else -> "Print"
            },
        )
    }
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(onClick = onQueue, enabled = s.job != null, modifier = Modifier.weight(1f)) { Text("Add to queue") }
        OutlinedButton(onClick = onShare, enabled = s.job != null, modifier = Modifier.weight(1f)) { Text("Share") }
        OutlinedButton(onClick = onSave, enabled = s.job != null, modifier = Modifier.weight(1f)) { Text("Save") }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        TextButton(onClick = onAnother) { Text(if (s.isStrip) "Start over" else "Choose another photo") }
        TextButton(onClick = onQueueOpen) { Text("Queue (${s.queue.count { !it.printed }})") }
    }
    s.message?.let { Notice(it) }
}

@Composable
private fun ColumnScope.PrinterLine(printer: PrinterInfo?, onChange: () -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            if (printer == null) "No printer connected" else "Printing to ${printer.name}",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = onChange) { Text(if (printer == null) "Connect" else "Change") }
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
