package com.sasyaarmetric.quest

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

/** What the control panel shows. Written by [QuestActivity] (main thread), read by the panel. */
class QuestUi {
    var models by mutableStateOf<List<ModelEntry>>(emptyList())
    var selectedId by mutableStateOf<String?>(null)
    var loading by mutableStateOf(true)
    var status by mutableStateOf("Starting…")
    var error by mutableStateOf(false)
    var scale by mutableStateOf(1.0)
    var modelYaw by mutableStateOf(0.0)
    var flip by mutableStateOf(false)
    var passthrough by mutableStateOf(true)
    var standVisible by mutableStateOf(true)
    /** model height at true size (m), from its bounds; null if unknown */
    var trueHeightM by mutableStateOf<Double?>(null)
    var splats by mutableStateOf(0)
}

/** Everything the panel can ask the activity to do. */
interface QuestActions {
    fun select(model: ModelEntry)
    fun refreshModels()
    fun setScale(s: Double)
    fun turn(deg: Double)
    fun resetTurn()
    fun raise(dy: Double)
    fun onFloor()
    fun modelInFront()
    fun setFlip(on: Boolean)
    fun setPassthrough(on: Boolean)
    fun setStandVisible(on: Boolean)
}

private val Leaf = Color(0xFF8BC34A)
private val Panel = Color(0xF0151A16)
private val Card = Color(0xFF222A24)
private val Muted = Color(0xFFB4C2B6)

@Composable
fun ControlPanel(ui: QuestUi, act: QuestActions) {
    MaterialTheme(colorScheme = darkColorScheme(primary = Leaf, onPrimary = Color(0xFF10210A), surface = Panel)) {
        Column(
            Modifier
                .fillMaxSize()
                .background(Panel, RoundedCornerShape(18.dp))
                .border(1.dp, Color(0x5598C68A), RoundedCornerShape(18.dp))
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("SasyaARmetric", color = Leaf, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(8.dp))
                Text("Quest · view", color = Muted, fontSize = 11.sp)
            }
            Text(
                ui.status,
                color = if (ui.error) Color(0xFFFF8A80) else if (ui.loading) Color(0xFFFFD54F) else Muted,
                fontSize = 11.sp,
                maxLines = 3,
            )

            Section("Model") {
                Column(Modifier.heightIn(max = 118.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (m in ui.models) {
                        val sel = m.id == ui.selectedId
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .background(if (sel) Color(0xFF2F4A27) else Card, RoundedCornerShape(8.dp))
                                .clickable(enabled = !ui.loading) { act.select(m) }
                                .padding(horizontal = 8.dp, vertical = 5.dp),
                        ) {
                            Text(m.title, fontSize = 12.sp, color = if (sel) Leaf else Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(m.detail, fontSize = 10.sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                Small("More models: copy a .ply with tools/quest_push_model.sh, then")
                SmallButton("Refresh list") { act.refreshModels() }
            }

            Section("Size") {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for ((label, s) in listOf("Life size" to 1.0, "2×" to 2.0, "5×" to 5.0, "10×" to 10.0)) {
                        Chip(label, selected = kotlin.math.abs(ui.scale - s) < 1e-3, modifier = Modifier.weight(1f)) { act.setScale(s) }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallButton("−") { act.setScale(ui.scale / 1.25) }
                    val h = ui.trueHeightM
                    Text(
                        String.format(Locale.US, "%.2f×", ui.scale) +
                            if (h != null) String.format(Locale.US, "  ·  %.0f cm tall here (true %.1f cm)", h * ui.scale * 100, h * 100) else "",
                        fontSize = 11.sp, color = Color.White, modifier = Modifier.weight(1f),
                    )
                    SmallButton("+") { act.setScale(ui.scale * 1.25) }
                }
            }

            Section("Turn and place") {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    SmallButton("⟲ 15°", Modifier.weight(1f)) { act.turn(15.0) }
                    SmallButton("⟳ 15°", Modifier.weight(1f)) { act.turn(-15.0) }
                    SmallButton("Reset turn", Modifier.weight(1.4f)) { act.resetTurn() }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    SmallButton("Down 5 cm", Modifier.weight(1f)) { act.raise(-0.05) }
                    SmallButton("Up 5 cm", Modifier.weight(1f)) { act.raise(0.05) }
                    SmallButton("On floor", Modifier.weight(1f)) { act.onFloor() }
                }
                PrimaryButton("Put the model in front of me") { act.modelInFront() }
            }

            Section("View") {
                Toggle("Room view (passthrough)", ui.passthrough) { act.setPassthrough(it) }
                Toggle("Show the stand (grab it to move the model)", ui.standVisible) { act.setStandVisible(it) }
                Toggle("Upside down? Flip the model", ui.flip) { act.setFlip(it) }
            }

            Section("Controllers") {
                Small(
                    "Grip on the stand: move the model · Right stick ↑↓: size, ←→: turn · Left stick ↑↓: up/down\n" +
                        "A: this panel in front of you · B: the model in front of you · X: life size",
                )
            }
            if (ui.splats > 150_000) Small("This model has ${ui.splats} splats; above 150 000 the headset may stutter.")
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(Color(0x22FFFFFF), RoundedCornerShape(10.dp)).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Leaf)
        content()
    }
}

@Composable
private fun Small(text: String) = Text(text, fontSize = 10.sp, color = Muted, lineHeight = 13.sp)

@Composable
private fun SmallButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.height(30.dp),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
    ) { Text(text, fontSize = 11.sp, maxLines = 1) }
}

@Composable
private fun PrimaryButton(text: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().height(32.dp),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Leaf, contentColor = Color(0xFF10210A)),
    ) { Text(text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
}

@Composable
private fun Chip(text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Text(
        text,
        fontSize = 11.sp,
        maxLines = 1,
        color = if (selected) Color(0xFF10210A) else Color.White,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        modifier = modifier
            .background(if (selected) Leaf else Card, RoundedCornerShape(15.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    )
}

@Composable
private fun Toggle(text: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(text, fontSize = 11.sp, color = Color.White, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
