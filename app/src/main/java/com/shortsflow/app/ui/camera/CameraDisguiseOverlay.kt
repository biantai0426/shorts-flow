package com.shortsflow.app.ui.camera

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.BatteryManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shortsflow.app.domain.model.DisguiseConfig
import com.shortsflow.app.domain.model.DisguiseElement
import kotlinx.coroutines.delay
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Copies a picked image into app-private storage and returns its absolute path. */
fun copyDisguiseImage(context: Context, uri: Uri): String? = runCatching {
    val dir = File(context.filesDir, "disguise").apply { mkdirs() }
    val dest = File(dir, "bg_${System.currentTimeMillis()}.jpg")
    context.contentResolver.openInputStream(uri)?.use { input ->
        dest.outputStream().use { output -> input.copyTo(output) }
    } ?: return null
    dest.absolutePath
}.getOrNull()

/**
 * Full-screen camouflage ("lock-screen風") layer shown on the camera device while recording.
 * Recording keeps running underneath. In [editMode] the widgets can be dragged.
 */
@Composable
fun CameraDisguiseOverlay(
    config: DisguiseConfig,
    editMode: Boolean,
    onConfigChange: (DisguiseConfig) -> Unit,
    onPickImage: () -> Unit,
    onToggleEdit: () -> Unit,
    onDisableDisguise: () -> Unit,
    onExitToHub: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    // Local working copy so drags feel instant; positions persisted on drag end.
    var working by remember { mutableStateOf(config) }
    // Pull in externally-changed fields (image / enabled) without clobbering in-progress drags.
    LaunchedEffect(config.imagePath, config.enabled) {
        working = working.copy(imagePath = config.imagePath, enabled = config.enabled)
    }

    // Live clock
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(1000)
        }
    }
    val timeStr = remember(nowMs / 60000) { SimpleDateFormat("H:mm", Locale.getDefault()).format(Date(nowMs)) }
    val dateStr = remember(nowMs / 3600000) { SimpleDateFormat("M月d日 EEEE", Locale.JAPAN).format(Date(nowMs)) }

    // Battery
    var batteryPct by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            val i = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            if (level >= 0 && scale > 0) batteryPct = level * 100 / scale
            delay(15000)
        }
    }

    val bitmap = remember(working.imagePath) {
        working.imagePath?.let { p -> runCatching { BitmapFactory.decodeFile(p)?.asImageBitmap() }.getOrNull() }
    }

    var showMenu by remember { mutableStateOf(false) }

    fun commit(newCfg: DisguiseConfig) {
        working = newCfg
        onConfigChange(newCfg)
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize().background(Color.Black)) {
        val wPx = constraints.maxWidth.toFloat()
        val hPx = constraints.maxHeight.toFloat()

        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }

        // ----- Widgets -----
        if (working.clock.show) {
            DraggableWidget(working.clock, wPx, hPx, editMode,
                onCommit = { e -> commit(working.copy(clock = e)) }) {
                Text(timeStr, color = Color.White, fontSize = (64 * working.clock.scale).sp, fontWeight = FontWeight.Light)
            }
        }
        if (working.date.show) {
            DraggableWidget(working.date, wPx, hPx, editMode,
                onCommit = { e -> commit(working.copy(date = e)) }) {
                Text(dateStr, color = Color.White, fontSize = (18 * working.date.scale).sp)
            }
        }
        if (working.battery.show) {
            DraggableWidget(working.battery, wPx, hPx, editMode,
                onCommit = { e -> commit(working.copy(battery = e)) }) {
                Text("${batteryPct ?: 100}%", color = Color.White, fontSize = (14 * working.battery.scale).sp)
            }
        }
        if (working.dummyNotif.show) {
            DraggableWidget(working.dummyNotif, wPx, hPx, editMode,
                onCommit = { e -> commit(working.copy(dummyNotif = e)) }) {
                DummyNotificationCard(timeStr, scale = working.dummyNotif.scale)
            }
        }

        // ----- Hidden long-press menu (non-edit) -----
        if (!editMode) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures(onLongPress = { showMenu = true })
                    }
            )
        }

        if (editMode) {
            EditToolbar(
                config = working,
                onPickImage = onPickImage,
                onToggle = { commit(it) },
                onDone = onToggleEdit,
                modifier = Modifier.align(Alignment.TopCenter)
            )
        }

        if (showMenu) {
            Box(
                modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)),
                contentAlignment = Alignment.Center
            ) {
                Surface(color = Color(0xFF1C1C22), shape = RoundedCornerShape(16.dp)) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("カモフラ表示", color = Color.White, fontWeight = FontWeight.Bold)
                        Button(onClick = { showMenu = false; onToggleEdit() }, modifier = Modifier.width(220.dp)) {
                            Text("レイアウトを編集")
                        }
                        OutlinedButton(onClick = { showMenu = false; onPickImage() }, modifier = Modifier.width(220.dp)) {
                            Text("背景画像を選択", color = Color.White)
                        }
                        OutlinedButton(onClick = { showMenu = false; onDisableDisguise() }, modifier = Modifier.width(220.dp)) {
                            Text("カモフラを解除", color = Color.White)
                        }
                        OutlinedButton(onClick = { showMenu = false; onExitToHub() }, modifier = Modifier.width(220.dp)) {
                            Text("ハブへ戻る（録画は停止）", color = Color.White)
                        }
                        OutlinedButton(onClick = { showMenu = false }, modifier = Modifier.width(220.dp)) {
                            Text("閉じる", color = Color.White)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DraggableWidget(
    element: DisguiseElement,
    wPx: Float,
    hPx: Float,
    editMode: Boolean,
    onCommit: (DisguiseElement) -> Unit,
    content: @Composable () -> Unit
) {
    var size by remember { mutableStateOf(IntSize.Zero) }
    var xFrac by remember { mutableStateOf(element.xFrac) }
    var yFrac by remember { mutableStateOf(element.yFrac) }
    // Re-sync when the stored position changes externally (and no drag is in progress).
    LaunchedEffect(element.xFrac, element.yFrac) {
        xFrac = element.xFrac
        yFrac = element.yFrac
    }

    val base = Modifier
        .onSizeChanged { size = it }
        .offset {
            IntOffset(
                (xFrac * wPx - size.width / 2f).roundToInt(),
                (yFrac * hPx - size.height / 2f).roundToInt()
            )
        }
    val dragMod = if (editMode) {
        Modifier.pointerInput(wPx, hPx) {
            detectDragGestures(
                onDragEnd = { onCommit(element.copy(xFrac = xFrac, yFrac = yFrac)) }
            ) { change, dragAmount ->
                change.consume()
                xFrac = (xFrac + dragAmount.x / wPx).coerceIn(0f, 1f)
                yFrac = (yFrac + dragAmount.y / hPx).coerceIn(0f, 1f)
            }
        }
    } else {
        Modifier
    }
    val editDecoration = if (editMode) {
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color.White.copy(alpha = 0.12f))
            .padding(6.dp)
    } else {
        Modifier
    }
    Box(modifier = base.then(dragMod)) {
        Box(modifier = editDecoration) { content() }
    }
}

@Composable
private fun DummyNotificationCard(timeStr: String, scale: Float) {
    Surface(color = Color.White.copy(alpha = 0.16f), shape = RoundedCornerShape(16.dp)) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp).width((300 * scale).dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier.size((34 * scale).dp).clip(CircleShape).background(Color.White.copy(alpha = 0.25f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.Notifications, contentDescription = null, tint = Color.White, modifier = Modifier.size((20 * scale).dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("メッセージ", color = Color.White, fontSize = (13 * scale).sp, fontWeight = FontWeight.SemiBold)
                    Text(timeStr, color = Color.White.copy(alpha = 0.7f), fontSize = (12 * scale).sp)
                }
                Text("新着メッセージが2件あります", color = Color.White.copy(alpha = 0.9f), fontSize = (13 * scale).sp)
            }
        }
    }
}

@Composable
private fun EditToolbar(
    config: DisguiseConfig,
    onPickImage: () -> Unit,
    onToggle: (DisguiseConfig) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(color = Color(0xCC000000), shape = RoundedCornerShape(12.dp), modifier = modifier.padding(10.dp)) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("ドラッグで配置", color = Color.White, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ToggleChip("時計", config.clock.show) { onToggle(config.copy(clock = config.clock.copy(show = it))) }
                ToggleChip("日付", config.date.show) { onToggle(config.copy(date = config.date.copy(show = it))) }
                ToggleChip("電池", config.battery.show) { onToggle(config.copy(battery = config.battery.copy(show = it))) }
                ToggleChip("通知", config.dummyNotif.show) { onToggle(config.copy(dummyNotif = config.dummyNotif.copy(show = it))) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onPickImage) { Text("背景画像", color = Color.White) }
                Button(onClick = onDone) { Text("完了") }
            }
        }
    }
}

@Composable
private fun ToggleChip(label: String, selected: Boolean, onToggle: (Boolean) -> Unit) {
    Surface(
        color = if (selected) Color(0xFF3A6EA5) else Color.White.copy(alpha = 0.12f),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.clickable { onToggle(!selected) }
    ) {
        Text(
            label,
            color = Color.White,
            fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
        )
    }
}
