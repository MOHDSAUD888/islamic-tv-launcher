package com.gathin.friendglobe.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RotateRight
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.gathin.friendglobe.ui.theme.CardStroke
import com.gathin.friendglobe.ui.theme.OrbitBlue
import com.gathin.friendglobe.ui.theme.SnapYellow
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Built-in interactive circular face cropper:
 * drag to pan, pinch or use the slider to zoom (1x–4x), and rotate 90°.
 */
@Composable
fun AvatarCropDialog(
    source: Bitmap,
    onCancel: () -> Unit,
    onConfirm: (rotationDeg: Float, zoom: Float, offsetXNorm: Float, offsetYNorm: Float) -> Unit
) {
    val cropSizeDp = 248.dp
    val cropSizePx = with(LocalDensity.current) { cropSizeDp.toPx() }

    var zoom by remember { mutableFloatStateOf(1f) }
    var rotationDeg by remember { mutableFloatStateOf(0f) }
    var offsetX by remember { mutableFloatStateOf(0f) } // normalized fraction of viewport side
    var offsetY by remember { mutableFloatStateOf(0f) }

    val rotatedDims = remember(source, rotationDeg) {
        val quarterTurns = ((rotationDeg.roundToInt() / 90) % 4 + 4) % 4
        if (quarterTurns % 2 == 1) Pair(source.height, source.width) else Pair(source.width, source.height)
    }

    fun clampOffsets(rawX: Float, rawY: Float, z: Float): Pair<Float, Float> {
        val w = rotatedDims.first.toFloat()
        val h = rotatedDims.second.toFloat()
        val baseScale = max(1f / w, 1f / h)
        val halfDispW = w * baseScale * z * 0.5f
        val halfDispH = h * baseScale * z * 0.5f
        val maxX = max(0f, halfDispW - 0.5f)
        val maxY = max(0f, halfDispH - 0.5f)
        return rawX.coerceIn(-maxX, maxX) to rawY.coerceIn(-maxY, maxY)
    }

    val imageBitmap = remember(source) { source.asImageBitmap() }

    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = Color(0xFF0C162B),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .border(1.dp, CardStroke, RoundedCornerShape(24.dp))
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Crop Face Photo",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                Text(
                    text = "Drag to center your face · Pinch or slide to zoom",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFB5C4E0)
                )

                Box(
                    modifier = Modifier
                        .size(cropSizeDp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFF050A14))
                        .pointerInput(rotationDeg, rotatedDims) {
                            detectTransformGestures { _, pan, gestureZoom, _ ->
                                val nextZoom = (zoom * gestureZoom).coerceIn(1f, 4f)
                                val (cx, cy) = clampOffsets(
                                    offsetX + pan.x / cropSizePx,
                                    offsetY + pan.y / cropSizePx,
                                    nextZoom
                                )
                                zoom = nextZoom
                                offsetX = cx
                                offsetY = cy
                            }
                        }
                ) {
                    Canvas(modifier = Modifier.matchParentSize()) {
                        val side = size.minDimension
                        val w = rotatedDims.first.toFloat()
                        val h = rotatedDims.second.toFloat()
                        val baseScale = max(side / w, side / h)
                        val drawScale = baseScale * zoom

                        withTransform({
                            translate(
                                left = size.width * 0.5f + offsetX * side,
                                top = size.height * 0.5f + offsetY * side
                            )
                            scale(scaleX = drawScale, scaleY = drawScale, pivot = Offset.Zero)
                            rotate(degrees = rotationDeg, pivot = Offset.Zero)
                        }) {
                            drawImage(
                                image = imageBitmap,
                                dstOffset = IntOffset(-source.width / 2, -source.height / 2),
                                dstSize = IntSize(source.width, source.height)
                            )
                        }

                        // Dim outside the circular preview mask.
                        val circlePath = Path().apply {
                            addOval(
                                androidx.compose.ui.geometry.Rect(
                                    left = (size.width - side) * 0.5f,
                                    top = (size.height - side) * 0.5f,
                                    right = (size.width + side) * 0.5f,
                                    bottom = (size.height + side) * 0.5f
                                )
                            )
                        }
                        clipPath(circlePath, clipOp = ClipOp.Difference) {
                            drawRect(color = Color(0xA6030712))
                        }
                        drawCircle(
                            color = SnapYellow,
                            radius = side * 0.5f - 1.5f,
                            center = Offset(size.width * 0.5f, size.height * 0.5f),
                            style = Stroke(width = 3f)
                        )
                    }
                }

                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Zoom ${String.format("%.1f", zoom)}×",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color(0xFFD5E1FA)
                        )
                        Row {
                            TextButton(onClick = {
                                rotationDeg = (rotationDeg + 90f) % 360f
                                offsetX = 0f
                                offsetY = 0f
                            }) {
                                Icon(Icons.Rounded.RotateRight, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Rotate", color = OrbitBlue)
                            }
                            TextButton(onClick = {
                                zoom = 1f
                                rotationDeg = 0f
                                offsetX = 0f
                                offsetY = 0f
                            }) {
                                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Reset", color = Color(0xFFB5C4E0))
                            }
                        }
                    }
                    Slider(
                        value = zoom,
                        onValueChange = { next ->
                            val (cx, cy) = clampOffsets(offsetX, offsetY, next)
                            zoom = next
                            offsetX = cx
                            offsetY = cy
                        },
                        valueRange = 1f..4f,
                        colors = SliderDefaults.colors(
                            thumbColor = SnapYellow,
                            activeTrackColor = SnapYellow,
                            inactiveTrackColor = Color(0xFF283A5E)
                        )
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onCancel,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp)
                    ) {
                        Text("Cancel")
                    }
                    Button(
                        onClick = { onConfirm(rotationDeg, zoom, offsetX, offsetY) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SnapYellow,
                            contentColor = Color(0xFF0A0D14)
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp)
                    ) {
                        Text("Use Photo", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
