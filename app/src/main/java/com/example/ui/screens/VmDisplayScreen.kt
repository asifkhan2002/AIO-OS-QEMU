package com.example.ui.screens

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.example.R
import com.example.data.SnapshotEntity
import com.example.data.VmEntity
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusErrorBgDark
import com.example.ui.theme.StatusErrorBgLight
import com.example.ui.theme.StatusOk
import com.example.vm.VmRuntimeStatus
import com.example.vnc.RfbVncClient
import com.example.vnc.VncConnectionState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VmDisplayScreen(
    vm: VmEntity?,
    snapshots: List<SnapshotEntity>,
    runtimeStatus: VmRuntimeStatus,
    liveOutput: List<String>,
    keepScreenOn: Boolean,
    vncFit: Boolean,
    onStart: (VmEntity) -> Unit,
    onStop: () -> Unit,
    onShutdown: (VmEntity) -> Unit,
    onSaveSnapshot: (VmEntity, String) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? ComponentActivity
    val view = LocalView.current
    val configuration = LocalConfiguration.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusRequester = remember { FocusRequester() }

    var fullScreen by remember { mutableStateOf(false) }
    var keysVisible by remember { mutableStateOf(true) }
    var trackpadMode by remember { mutableStateOf(false) }
    var showSnapshotDialog by remember { mutableStateOf(false) }
    var snapshotName by remember { mutableStateOf("") }

    var ctrlHeld by remember { mutableStateOf(false) }
    var altHeld by remember { mutableStateOf(false) }
    var winHeld by remember { mutableStateOf(false) }
    var shiftHeld by remember { mutableStateOf(false) }

    val vncClient = remember { RfbVncClient() }
    var vncState by remember { mutableStateOf<VncConnectionState>(VncConnectionState.Disconnected) }
    var frameBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var kbProxyValue by remember { mutableStateOf(TextFieldValue("")) }

    val isThisVmRunning = vm != null && runtimeStatus is VmRuntimeStatus.Running && runtimeStatus.vmId == vm.id
    val thisVmError = if (vm != null && runtimeStatus is VmRuntimeStatus.Error && runtimeStatus.vmId == vm.id) {
        runtimeStatus
    } else null

    val releaseModifiers: () -> Unit = {
        if (ctrlHeld) { vncClient.sendKeyEvent(RfbVncClient.CTRL_L, false); ctrlHeld = false }
        if (altHeld) { vncClient.sendKeyEvent(RfbVncClient.ALT_L, false); altHeld = false }
        if (winHeld) { vncClient.sendKeyEvent(RfbVncClient.SUPER_L, false); winHeld = false }
        if (shiftHeld) { vncClient.sendKeyEvent(RfbVncClient.SHIFT_L, false); shiftHeld = false }
    }

    val toggleOrientation: () -> Unit = {
        val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        activity?.requestedOrientation = if (isLandscape) {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    val openSoftKeyboard: () -> Unit = {
        runCatching {
            focusRequester.requestFocus()
            keyboardController?.show()
        }
    }

    BackHandler {
        if (fullScreen) {
            fullScreen = false
        } else {
            onBack()
        }
    }

    // Keep screen on & handle immersive system bars for Full-Screen mode
    DisposableEffect(keepScreenOn, fullScreen) {
        val window = activity?.window
        if (keepScreenOn) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        if (window != null) {
            val controller = WindowCompat.getInsetsController(window, view)
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (fullScreen) {
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose {
            val w = activity?.window
            if (w != null) {
                WindowCompat.getInsetsController(w, view).show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    // Reset orientation & disconnect VNC cleanly on leaving screen
    DisposableEffect(Unit) {
        onDispose {
            releaseModifiers()
            vncClient.disconnect()
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // Auto-connect VNC when VM enters Running state
    val runningVncPort = if (isThisVmRunning) vm?.vncPort else null
    LaunchedEffect(runningVncPort) {
        if (runningVncPort != null) {
            vncClient.connectAndStream(
                port = runningVncPort,
                onState = { vncState = it },
                onFrame = { bmp -> frameBitmap = bmp }
            )
        } else {
            releaseModifiers()
            vncClient.disconnect()
            vncState = VncConnectionState.Disconnected
            frameBitmap = null
        }
    }

    // Auto-enter full-screen once the live VNC framebuffer connects
    LaunchedEffect(vncState is VncConnectionState.Connected) {
        if (vncState is VncConnectionState.Connected) {
            fullScreen = true
        }
    }

    val statusSummary = remember(vm, vncState) {
        val arch = vm?.archName ?: ""
        val nic = vm?.networkDevice?.uppercase() ?: ""
        val conn = when (val s = vncState) {
            is VncConnectionState.Connected -> "Connected (${s.width}×${s.height})"
            is VncConnectionState.Connecting -> if (s.attempt > 1) "Connecting… (${s.attempt})" else "Connecting…"
            is VncConnectionState.Failed -> "VNC error"
            else -> "Stopped"
        }
        listOf(arch, nic, conn).filter { it.isNotBlank() }.joinToString(" | ")
    }

    // Hidden focusable input proxy to forward Android soft keyboard typing over VNC
    val keyboardProxyField: @Composable () -> Unit = {
        BasicTextField(
            value = kbProxyValue,
            onValueChange = { next ->
                val oldText = kbProxyValue.text
                val newText = next.text
                when {
                    newText.length > oldText.length -> {
                        val added = newText.substring(oldText.length)
                        added.codePoints().forEach { cp -> vncClient.sendUnicodeChar(cp) }
                    }
                    newText.length < oldText.length -> {
                        repeat(oldText.length - newText.length) {
                            vncClient.sendKeyCombo(RfbVncClient.BACKSPACE)
                        }
                    }
                }
                kbProxyValue = TextFieldValue(newText.takeLast(8))
            },
            modifier = Modifier
                .size(1.dp)
                .alpha(0f)
                .focusRequester(focusRequester)
                .onKeyEvent { keyEvent ->
                    if (keyEvent.type == KeyEventType.KeyDown) {
                        when (keyEvent.key) {
                            Key.Backspace -> { vncClient.sendKeyCombo(RfbVncClient.BACKSPACE); true }
                            Key.Enter -> { vncClient.sendKeyCombo(RfbVncClient.RETURN); true }
                            Key.Tab -> { vncClient.sendKeyCombo(RfbVncClient.TAB); true }
                            Key.Escape -> { vncClient.sendKeyCombo(RfbVncClient.ESC); true }
                            else -> {
                                val uc = keyEvent.nativeKeyEvent.unicodeChar
                                if (uc > 0) {
                                    vncClient.sendUnicodeChar(uc)
                                    true
                                } else false
                            }
                        }
                    } else false
                }
        )
    }

    val framebufferSurface: @Composable (Modifier) -> Unit = { mod ->
        Box(
            modifier = mod
                .background(Color(0xFF000000))
                .onSizeChanged { canvasSize = it }
                .pointerInput(frameBitmap, canvasSize, trackpadMode) {
                    detectTapGestures { offset ->
                        val bmp = frameBitmap ?: return@detectTapGestures
                        if (trackpadMode) {
                            vncClient.clickLeftAt()
                        } else {
                            val pt = mapFitCoordinates(offset, canvasSize, bmp.width, bmp.height)
                            if (pt != null) {
                                vncClient.clickLeftAt(pt.first, pt.second)
                            }
                        }
                    }
                }
                .pointerInput(frameBitmap, canvasSize, trackpadMode) {
                    if (trackpadMode) {
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            vncClient.movePointerRelative(
                                (dragAmount.x * 1.35f).toInt(),
                                (dragAmount.y * 1.35f).toInt()
                            )
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            val bmp = frameBitmap
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "VM VNC display",
                    contentScale = if (vncFit) ContentScale.Fit else ContentScale.None,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    when {
                        thisVmError != null -> {
                            Icon(
                                Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = StatusError,
                                modifier = Modifier.size(36.dp)
                            )
                            Text(
                                text = thisVmError.title,
                                style = MaterialTheme.typography.titleMedium,
                                color = StatusError
                            )
                            Text(
                                text = "No framebuffer available because QEMU did not start.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color(0xFF94A3B8)
                            )
                        }
                        isThisVmRunning -> {
                            Text(
                                text = when (val s = vncState) {
                                    is VncConnectionState.Connecting -> if (s.attempt > 1) {
                                        "Waiting for QEMU display (${s.host}:${s.port}, retry ${s.attempt})…"
                                    } else {
                                        "Connecting to VNC ${s.host}:${s.port}…"
                                    }
                                    is VncConnectionState.Failed -> "VNC error: ${s.message}"
                                    is VncConnectionState.Connected -> "Connected (${s.width}×${s.height}), awaiting frame…"
                                    else -> "Waiting for local VNC server…"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = if (vncState is VncConnectionState.Failed) StatusError else StatusOk
                            )
                        }
                        else -> {
                            Text(
                                text = stringResource(R.string.display_no_session),
                                style = MaterialTheme.typography.titleMedium,
                                color = Color(0xFFCBD5E1)
                            )
                            if (vm != null) {
                                Text(
                                    text = "${vm.archName.lowercase()} • ${vm.ramMb} MB RAM • ${vm.diskSizeGb} GB qcow2",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFF64748B)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (fullScreen && vm != null) {
        // Immersive Full-Screen Console (Portrait or Landscape)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            keyboardProxyField()
            Column(modifier = Modifier.fillMaxSize()) {
                ConsoleOverlayTopBar(
                    statusLine = statusSummary,
                    keysVisible = keysVisible,
                    isRunning = isThisVmRunning,
                    onHome = { fullScreen = false },
                    onRotate = toggleOrientation,
                    onToggleKeys = { keysVisible = !keysVisible },
                    onStopOrStart = { if (isThisVmRunning) onStop() else onStart(vm) }
                )

                framebufferSurface(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                )

                if (keysVisible) {
                    ConsoleControlDock(
                        trackpadMode = trackpadMode,
                        ctrlHeld = ctrlHeld,
                        altHeld = altHeld,
                        winHeld = winHeld,
                        shiftHeld = shiftHeld,
                        onToggleTrackpad = { trackpadMode = !trackpadMode },
                        onLeftClick = { vncClient.clickLeftAt() },
                        onRightClick = { vncClient.clickRightAt() },
                        onWheelUp = { vncClient.scrollWheel(up = true) },
                        onWheelDown = { vncClient.scrollWheel(up = false) },
                        onOpenKeyboard = openSoftKeyboard,
                        onToggleCtrl = {
                            ctrlHeld = !ctrlHeld
                            vncClient.sendKeyEvent(RfbVncClient.CTRL_L, ctrlHeld)
                        },
                        onToggleAlt = {
                            altHeld = !altHeld
                            vncClient.sendKeyEvent(RfbVncClient.ALT_L, altHeld)
                        },
                        onToggleWin = {
                            winHeld = !winHeld
                            vncClient.sendKeyEvent(RfbVncClient.SUPER_L, winHeld)
                        },
                        onToggleShift = {
                            shiftHeld = !shiftHeld
                            vncClient.sendKeyEvent(RfbVncClient.SHIFT_L, shiftHeld)
                        },
                        onSendCombo = { keys -> vncClient.sendKeyCombo(*keys) }
                    )
                }
            }
        }
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(vm?.name ?: stringResource(R.string.display_title))
                        if (vm != null) {
                            Text(
                                text = stringResource(R.string.display_vnc_loopback, vm.vncPort),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("console_back_button")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                actions = {
                    IconButton(
                        onClick = toggleOrientation,
                        modifier = Modifier.testTag("console_rotate_button")
                    ) {
                        Icon(Icons.Rounded.ScreenRotation, contentDescription = "Rotate screen")
                    }
                    IconButton(
                        onClick = { fullScreen = true },
                        modifier = Modifier.testTag("console_fullscreen_button")
                    ) {
                        Icon(Icons.Rounded.Fullscreen, contentDescription = "Full screen")
                    }
                    IconButton(
                        onClick = openSoftKeyboard,
                        modifier = Modifier.testTag("console_keys_toggle")
                    ) {
                        Icon(
                            Icons.Rounded.Keyboard,
                            contentDescription = stringResource(R.string.display_keyboard_toggle),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { innerPadding ->
        if (vm == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center
            ) {
                Text("VM not found.")
            }
            return@Scaffold
        }

        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            keyboardProxyField()
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(4f / 3f),
                        shape = RoundedCornerShape(14.dp),
                        color = Color.Black,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        framebufferSurface(Modifier.fillMaxSize())
                    }
                }

                // Control Bar
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (isThisVmRunning) {
                            OutlinedButton(
                                onClick = { onShutdown(vm) },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Rounded.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.size(4.dp))
                                Text(stringResource(R.string.action_shutdown), maxLines = 1, softWrap = false)
                            }
                            Button(
                                onClick = onStop,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("console_stop_button")
                            ) {
                                Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.size(4.dp))
                                Text(stringResource(R.string.action_stop_vm), maxLines = 1, softWrap = false)
                            }
                        } else {
                            Button(
                                onClick = { onStart(vm) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("console_start_button")
                            ) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.size(4.dp))
                                Text(stringResource(R.string.action_start), maxLines = 1, softWrap = false)
                            }
                        }
                        OutlinedButton(
                            onClick = { showSnapshotDialog = true },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                            modifier = Modifier.testTag("console_snapshot_button")
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.size(4.dp))
                            Text(stringResource(R.string.action_snapshot), maxLines = 1, softWrap = false)
                        }
                    }
                }

                // Quick Fullscreen button
                item {
                    OutlinedButton(
                        onClick = { fullScreen = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("enter_fullscreen_button")
                    ) {
                        Icon(Icons.Rounded.Fullscreen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Open Full-Screen Console (Portrait / Landscape)", maxLines = 1, softWrap = false)
                    }
                }

                // Real Error Output Panel
                if (thisVmError != null) {
                    item {
                        val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (isDark) StatusErrorBgDark else StatusErrorBgLight,
                            border = BorderStroke(1.dp, StatusError.copy(alpha = 0.6f))
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = stringResource(R.string.display_error_banner),
                                        style = MaterialTheme.typography.titleMedium,
                                        color = StatusError,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    TextButton(
                                        onClick = {
                                            val cm = context.getSystemService(android.content.ClipboardManager::class.java)
                                            val clip = android.content.ClipData.newPlainText(
                                                "AIO OS Error",
                                                "${thisVmError.title}\n${thisVmError.detail}\n\nCommand:\n${thisVmError.commandPreview}"
                                            )
                                            cm?.setPrimaryClip(clip)
                                        },
                                        modifier = Modifier.testTag("copy_error_button")
                                    ) {
                                        Text("Copy", color = StatusError)
                                    }
                                }
                                Text(thisVmError.detail, style = MaterialTheme.typography.bodyMedium)
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = stringResource(R.string.display_command_label),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = thisVmError.commandPreview,
                                    fontFamily = JetBrainsMonoFontFamily,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }
                    }
                }

                // Live QEMU stdout/stderr
                if (liveOutput.isNotEmpty()) {
                    item {
                        Card(
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.display_qemu_output),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                liveOutput.takeLast(20).forEach { line ->
                                    Text(
                                        text = line,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    }
                }

                // Snapshots
                item {
                    Text(
                        text = stringResource(R.string.display_snapshots),
                        style = MaterialTheme.typography.titleMedium
                    )
                }
                if (snapshots.isEmpty()) {
                    item {
                        Text(
                            text = stringResource(R.string.display_no_snapshots),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    items(snapshots, key = { it.id }) { snap ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(snap.name, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    snap.description,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSnapshotDialog && vm != null) {
        AlertDialog(
            onDismissRequest = { showSnapshotDialog = false },
            title = { Text(stringResource(R.string.action_snapshot)) },
            text = {
                OutlinedTextField(
                    value = snapshotName,
                    onValueChange = { snapshotName = it },
                    label = { Text(stringResource(R.string.display_snapshot_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onSaveSnapshot(vm, snapshotName)
                        snapshotName = ""
                        showSnapshotDialog = false
                    }
                ) {
                    Text(stringResource(R.string.action_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { showSnapshotDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}

private fun mapFitCoordinates(
    offset: Offset,
    canvasSize: IntSize,
    bmpWidth: Int,
    bmpHeight: Int
): Pair<Int, Int>? {
    if (canvasSize.width <= 0 || canvasSize.height <= 0 || bmpWidth <= 0 || bmpHeight <= 0) return null
    val bmpRatio = bmpWidth.toFloat() / bmpHeight.toFloat()
    val viewRatio = canvasSize.width.toFloat() / canvasSize.height.toFloat()
    val renderW: Float
    val renderH: Float
    val offsetX: Float
    val offsetY: Float
    if (viewRatio > bmpRatio) {
        renderH = canvasSize.height.toFloat()
        renderW = renderH * bmpRatio
        offsetX = (canvasSize.width - renderW) / 2f
        offsetY = 0f
    } else {
        renderW = canvasSize.width.toFloat()
        renderH = renderW / bmpRatio
        offsetX = 0f
        offsetY = (canvasSize.height - renderH) / 2f
    }
    if (renderW <= 0f || renderH <= 0f) return null
    val vx = (((offset.x - offsetX) / renderW) * bmpWidth).toInt().coerceIn(0, bmpWidth - 1)
    val vy = (((offset.y - offsetY) / renderH) * bmpHeight).toInt().coerceIn(0, bmpHeight - 1)
    return vx to vy
}
