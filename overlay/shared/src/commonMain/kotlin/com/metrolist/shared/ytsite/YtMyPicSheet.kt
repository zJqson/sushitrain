package com.metrolist.shared.ytsite

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Full MyPic editor bottom sheet (board 544):
 * - 16:9 thumbnail preview + draggable placement box
 * - 7 spots, Size slider, Start time (+ "From here"), Stays seconds, Loop, Sound, On/Off
 * - Pick photo / video (PHPicker), Pick file (UIDocumentPicker), Save/Upload, Remove
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun YtMyPicSheet(
    video: YtVideo,
    client: YtMyPicClient,
    existing: YtMyPicSpec?,
    currentPositionMs: () -> Long,
    onChanged: (YtMyPicSpec?) -> Unit,
    onDismiss: () -> Unit,
) {
    val picker = rememberYtMediaPicker()
    val scope = rememberCoroutineScope()

    var where by remember(existing) { mutableStateOf(existing?.where ?: "top-right") }
    var size by remember(existing) { mutableFloatStateOf(existing?.size ?: 0.35f) }
    var startSec by remember(existing) { mutableDoubleStateOf(existing?.startSeconds ?: 0.0) }
    var staySec by remember(existing) { mutableDoubleStateOf(existing?.staySeconds ?: 0.0) }
    var loop by remember(existing) { mutableStateOf(existing?.loop ?: true) }
    var sound by remember(existing) { mutableStateOf(existing?.sound ?: false) }
    var enabled by remember(existing) { mutableStateOf(existing?.enabled ?: true) }
    var picked by remember { mutableStateOf<YtPickedMedia?>(null) }
    var dragRect by remember(existing, where, size) {
        mutableStateOf(YtMyPicRules.place(where, size, existing?.width ?: 16, existing?.height ?: 9, 16f / 9f))
    }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var confirmRemove by remember { mutableStateOf(false) }

    val readonly = existing?.readonly == true && picked == null

    YtSheet(onDismiss) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 580.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("My picture or video", color = YtWhite, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                if (existing != null && !existing.readonly) {
                    TextButton(
                        enabled = !busy,
                        onClick = {
                            if (!confirmRemove) {
                                confirmRemove = true
                            } else {
                                busy = true
                                scope.launch {
                                    client
                                        .delete(video.id)
                                        .onSuccess {
                                            onChanged(null)
                                            onDismiss()
                                        }.onFailure { status = plainError(it.message) }
                                    busy = false
                                }
                            }
                        },
                    ) {
                        Text(if (confirmRemove) "Confirm remove" else "Remove", color = YtRed)
                    }
                }
            }
            if (readonly) {
                Text(
                    "Showing S10 custom copy (read-only). Pick a new file to replace it.",
                    color = YtGrey,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }

            // 16:9 thumbnail preview with draggable box
            BoxWithConstraints(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF1A1A1A)),
            ) {
                val density = LocalDensity.current
                val pw = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
                val ph = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
                val context = LocalPlatformContext.current
                val req =
                    remember(context, video.id, video.thumbnail) {
                        ImageRequest.Builder(context).data(wideThumbnailUrl(video.id, video.thumbnail)).build()
                    }
                AsyncImage(model = req, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                val bx = (dragRect.x * pw).roundToInt()
                val by = (dragRect.y * ph).roundToInt()
                val bw = with(density) { (dragRect.w * pw).toDp() }
                val bh = with(density) { (dragRect.h * ph).toDp() }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier =
                        Modifier
                            .offset { IntOffset(bx, by) }
                            .size(bw, bh)
                            .background(Color(0x553EA6FF), RoundedCornerShape(4.dp))
                            .border(2.dp, YtBlue, RoundedCornerShape(4.dp))
                            .pointerInput(where, size) {
                                detectDragGestures(
                                    onDragEnd = { where = YtMyPicRules.nearestSpot(dragRect) },
                                ) { change, dragAmount ->
                                    change.consume()
                                    dragRect = YtMyPicRules.drag(dragRect, dragAmount.x / pw, dragAmount.y / ph)
                                }
                            },
                ) {
                    Text(
                        picked?.name ?: existing?.name ?: "Drag me",
                        color = Color.White,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(4.dp),
                    )
                }
            }

            // Pickers
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    enabled = !busy && picker != null,
                    onClick = {
                        picker?.pickGallery(
                            { p ->
                                picked?.cleanup?.invoke()
                                picked = p
                                if (p != null) status = "Ready: ${p.name}"
                            },
                            { status = it },
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = YtChip, contentColor = YtWhite),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(if (existing == null) "Pick photo/video" else "Change media", maxLines = 1, fontSize = 13.sp)
                }
                Button(
                    enabled = !busy && picker != null,
                    onClick = {
                        picker?.pickFile(
                            { p ->
                                picked?.cleanup?.invoke()
                                picked = p
                                if (p != null) status = "Ready: ${p.name}"
                            },
                            { status = it },
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = YtChip, contentColor = YtWhite),
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Pick file", maxLines = 1, fontSize = 13.sp)
                }
            }

            // 7 spots
            Spacer(Modifier.height(12.dp))
            Text("Place", color = YtWhite, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                YtMyPicRules.PLACES.forEachIndexed { idx, p ->
                    val sel = where == p
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (sel) YtWhite else YtChip)
                            .clickable {
                                where = p
                                dragRect = YtMyPicRules.place(p, size, existing?.width ?: 16, existing?.height ?: 9, 16f / 9f)
                            }.padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text(YtMyPicRules.PLACE_LABELS[idx], color = if (sel) YtBlack else YtWhite, fontSize = 12.sp)
                    }
                }
            }

            // Size
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Size", color = YtWhite, fontSize = 14.sp)
                Spacer(Modifier.weight(1f))
                Text("${(size * 100).roundToInt()}%", color = YtGrey, fontSize = 13.sp)
            }
            Slider(
                value = size,
                onValueChange = {
                    size = it
                    dragRect = YtMyPicRules.resize(dragRect, it, existing?.width ?: 16, existing?.height ?: 9, 16f / 9f)
                },
                valueRange = YtMyPicRules.MIN_SIZE..1f,
            )

            // Start & Stay timing
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("Starts: ${YtMyPicRules.formatSeconds(startSec)}", color = YtWhite, fontSize = 14.sp)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { startSec = (currentPositionMs() / 1000.0).coerceAtLeast(0.0) }) {
                    Text("From here", color = YtBlue)
                }
                TextButton(onClick = { startSec = 0.0 }) {
                    Text("0:00", color = YtGrey)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(
                    if (staySec <= 0.0) "Stays: whole video" else "Stays: ${staySec.roundToInt()} s",
                    color = YtWhite,
                    fontSize = 14.sp,
                )
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { staySec = (staySec - 5.0).coerceAtLeast(0.0) }) { Text("-5s", color = YtBlue) }
                TextButton(onClick = { staySec += 5.0 }) { Text("+5s", color = YtBlue) }
                TextButton(onClick = { staySec = 0.0 }) { Text("All", color = YtGrey) }
            }

            // Toggles
            ToggleLine("Show overlay", enabled) { enabled = it }
            ToggleLine("Loop video", loop) { loop = it }
            ToggleLine("Play overlay sound", sound) { sound = it }

            if (status.isNotEmpty()) {
                Text(status, color = YtGrey, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
            }

            Spacer(Modifier.height(10.dp))
            Button(
                enabled = !busy && (picked != null || (existing != null && !existing.readonly)),
                onClick = {
                    val chosen = picked
                    busy = true
                    status = if (chosen != null) "Uploading..." else "Saving..."
                    scope.launch {
                        if (chosen != null) {
                            try {
                                val data = chosen.readBytes()
                                client
                                    .upload(video.id, chosen.name, data, where, size, startSec, staySec, loop, sound, enabled)
                                    .onSuccess {
                                        onChanged(it)
                                        onDismiss()
                                    }.onFailure { status = plainError(it.message) }
                            } catch (e: Throwable) {
                                status = plainError(e.message)
                            } finally {
                                chosen.cleanup()
                                picked = null
                            }
                        } else {
                            client
                                .updateSpec(video.id, where, size, startSec, staySec, loop, sound, enabled)
                                .onSuccess {
                                    onChanged(it)
                                    onDismiss()
                                }.onFailure { status = plainError(it.message) }
                        }
                        busy = false
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = YtBlack),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (picked != null) "Upload & Save" else "Save")
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun ToggleLine(
    label: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 2.dp),
    ) {
        Text(label, color = YtWhite, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
