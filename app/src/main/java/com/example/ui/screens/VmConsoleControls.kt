package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.vnc.RfbVncClient

@Composable
fun ConsoleOverlayTopBar(
    statusLine: String,
    keysVisible: Boolean,
    isRunning: Boolean,
    onHome: () -> Unit,
    onRotate: () -> Unit,
    onToggleKeys: () -> Unit,
    onStopOrStart: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = Color(0xE611161D),
        border = BorderStroke(1.dp, Color(0xFF28323E))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OutlinedButton(
                onClick = onHome,
                shape = RoundedCornerShape(24.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                border = BorderStroke(1.dp, Color(0xFF475569)),
                modifier = Modifier.testTag("overlay_home_button")
            ) {
                Text("Home", maxLines = 1, softWrap = false, color = Color(0xFFE2E8F0))
            }

            Text(
                text = statusLine,
                fontFamily = JetBrainsMonoFontFamily,
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFFCBD5E1),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 4.dp)
            )

            OutlinedButton(
                onClick = onRotate,
                shape = RoundedCornerShape(24.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                border = BorderStroke(1.dp, Color(0xFF475569)),
                modifier = Modifier.testTag("overlay_rotate_button")
            ) {
                Icon(
                    Icons.Rounded.ScreenRotation,
                    contentDescription = "Rotate screen",
                    tint = Color(0xFFE2E8F0),
                    modifier = Modifier.size(16.dp)
                )
            }

            OutlinedButton(
                onClick = onToggleKeys,
                shape = RoundedCornerShape(24.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                border = BorderStroke(1.dp, Color(0xFF475569)),
                modifier = Modifier.testTag("overlay_toggle_keys_button")
            ) {
                Text(
                    text = if (keysVisible) "Hide Keys" else "Keys",
                    maxLines = 1,
                    softWrap = false,
                    color = Color(0xFFE2E8F0)
                )
            }

            Button(
                onClick = onStopOrStart,
                shape = RoundedCornerShape(24.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isRunning) Color(0xFFFEE2E2) else MaterialTheme.colorScheme.primary,
                    contentColor = if (isRunning) Color(0xFF991B1B) else MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier.testTag("overlay_power_button")
            ) {
                Text(
                    text = if (isRunning) "Stop" else "Start",
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
fun ConsoleControlDock(
    trackpadMode: Boolean,
    ctrlHeld: Boolean,
    altHeld: Boolean,
    winHeld: Boolean,
    shiftHeld: Boolean,
    onToggleTrackpad: () -> Unit,
    onLeftClick: () -> Unit,
    onRightClick: () -> Unit,
    onWheelUp: () -> Unit,
    onWheelDown: () -> Unit,
    onOpenKeyboard: () -> Unit,
    onToggleCtrl: () -> Unit,
    onToggleAlt: () -> Unit,
    onToggleWin: () -> Unit,
    onToggleShift: () -> Unit,
    onSendCombo: (IntArray) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = Color(0xEE11161D),
        border = BorderStroke(1.dp, Color(0xFF28323E))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Row 1: Pointer & Keyboard controls
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                DockToggleChip(
                    label = if (trackpadMode) "Trackpad" else "Touch",
                    active = trackpadMode,
                    onClick = onToggleTrackpad,
                    tag = "dock_pointer_mode"
                )
                DockActionPill("L-Click", onLeftClick, "dock_lclick")
                DockActionPill("R-Click", onRightClick, "dock_rclick")
                DockActionPill("Wheel ↑", onWheelUp, "dock_wheel_up")
                DockActionPill("Wheel ↓", onWheelDown, "dock_wheel_down")
                Button(
                    onClick = onOpenKeyboard,
                    shape = RoundedCornerShape(24.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFE2E8F0),
                        contentColor = Color(0xFF0F172A)
                    ),
                    modifier = Modifier.testTag("dock_keyboard_button")
                ) {
                    Icon(Icons.Rounded.Keyboard, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Keyboard", maxLines = 1, softWrap = false)
                }
            }

            // Row 2: Sticky modifiers & special keys
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                DockToggleChip("Ctrl", ctrlHeld, onToggleCtrl, "dock_ctrl")
                DockToggleChip("Alt", altHeld, onToggleAlt, "dock_alt")
                DockToggleChip("Win", winHeld, onToggleWin, "dock_win")
                DockToggleChip("Shift", shiftHeld, onToggleShift, "dock_shift")
                DockActionPill("Esc", { onSendCombo(intArrayOf(RfbVncClient.ESC)) }, "dock_esc")
                DockActionPill("Tab", { onSendCombo(intArrayOf(RfbVncClient.TAB)) }, "dock_tab")
                DockActionPill("Del", { onSendCombo(intArrayOf(RfbVncClient.DELETE)) }, "dock_del")
                DockActionPill(
                    "Ctrl+Alt+Del",
                    { onSendCombo(intArrayOf(RfbVncClient.CTRL_L, RfbVncClient.ALT_L, RfbVncClient.DELETE)) },
                    "dock_cad"
                )
                DockActionPill("Enter", { onSendCombo(intArrayOf(RfbVncClient.RETURN)) }, "dock_enter")
                DockActionPill("Bksp", { onSendCombo(intArrayOf(RfbVncClient.BACKSPACE)) }, "dock_bksp")
                DockActionPill("Alt+F4", { onSendCombo(intArrayOf(RfbVncClient.ALT_L, RfbVncClient.F4)) }, "dock_alt_f4")
                DockActionPill("F1", { onSendCombo(intArrayOf(RfbVncClient.F1)) })
                DockActionPill("F2", { onSendCombo(intArrayOf(RfbVncClient.F2)) })
                DockActionPill("F3", { onSendCombo(intArrayOf(RfbVncClient.F3)) })
                DockActionPill("F4", { onSendCombo(intArrayOf(RfbVncClient.F4)) })
                DockActionPill("F5", { onSendCombo(intArrayOf(RfbVncClient.F5)) })
                DockActionPill("F6", { onSendCombo(intArrayOf(RfbVncClient.F6)) })
                DockActionPill("F7", { onSendCombo(intArrayOf(RfbVncClient.F7)) })
                DockActionPill("F8", { onSendCombo(intArrayOf(RfbVncClient.F8)) })
                DockActionPill("F9", { onSendCombo(intArrayOf(RfbVncClient.F9)) })
                DockActionPill("F10", { onSendCombo(intArrayOf(RfbVncClient.F10)) })
                DockActionPill("F11", { onSendCombo(intArrayOf(RfbVncClient.F11)) })
                DockActionPill("F12", { onSendCombo(intArrayOf(RfbVncClient.F12)) })
                DockActionPill("↑", { onSendCombo(intArrayOf(RfbVncClient.UP)) })
                DockActionPill("↓", { onSendCombo(intArrayOf(RfbVncClient.DOWN)) })
                DockActionPill("←", { onSendCombo(intArrayOf(RfbVncClient.LEFT)) })
                DockActionPill("→", { onSendCombo(intArrayOf(RfbVncClient.RIGHT)) })
            }
        }
    }
}

@Composable
private fun DockActionPill(
    label: String,
    onClick: () -> Unit,
    tag: String? = null
) {
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(24.dp),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        border = BorderStroke(1.dp, Color(0xFF475569)),
        modifier = if (tag != null) Modifier.testTag(tag) else Modifier
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = Color(0xFFE2E8F0),
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun DockToggleChip(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    tag: String
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = if (active) MaterialTheme.colorScheme.primaryContainer else Color(0xFF1A222D),
        border = BorderStroke(
            width = 1.dp,
            color = if (active) MaterialTheme.colorScheme.primary else Color(0xFF475569)
        ),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .testTag(tag)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else Color(0xFFCBD5E1),
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
        )
    }
}
