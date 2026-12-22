package com.gathin.friendglobe.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gathin.friendglobe.data.EmojiCatalog
import com.gathin.friendglobe.util.AvatarPhotoEncoder
import com.gathin.friendglobe.ui.theme.CardStroke
import com.gathin.friendglobe.ui.theme.DeepSpace
import com.gathin.friendglobe.ui.theme.OrbitBlue
import com.gathin.friendglobe.ui.theme.SnapYellow

private val VEHICLES = listOf(
    "auto" to "Auto",
    "bike" to "\uD83C\uDFCD Bike",
    "scooter" to "\uD83D\uDEF5 Scooter",
    "car" to "\uD83D\uDE97 Car",
    "cycle" to "\uD83D\uDEB2 Cycle"
)

@Composable
fun OnboardingScreen(
    initialName: String = "",
    initialEmoji: String = "\uD83D\uDE0E",
    initialVehicle: String = "auto",
    initialPhotoData: String = "",
    isEditing: Boolean = false,
    isLoading: Boolean,
    errorMessage: String?,
    onSave: (name: String, emoji: String, vehiclePref: String, photoData: String) -> Unit,
    onCancelEdit: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val allEmojis = remember(context) { EmojiCatalog.load(context) }

    var displayName by remember { mutableStateOf(initialName) }
    var selectedEmoji by remember { mutableStateOf(initialEmoji.ifEmpty { "\uD83D\uDE0E" }) }
    var selectedVehicle by remember { mutableStateOf(initialVehicle.ifEmpty { "auto" }) }
    val scope = rememberCoroutineScope()
    var selectedPhotoData by remember { mutableStateOf(initialPhotoData) }
    var photoHint by remember { mutableStateOf<String?>(null) }
    var loadingPhoto by remember { mutableStateOf(false) }
    var cropSource by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    val previewBmp = remember(selectedPhotoData) { AvatarPhotoEncoder.decodeDataUrl(selectedPhotoData) }
    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            loadingPhoto = true
            photoHint = null
            scope.launch {
                val res = AvatarPhotoEncoder.loadPreviewBitmap(context, uri)
                loadingPhoto = false
                res.onSuccess { bmp ->
                    cropSource = bmp
                }.onFailure { err ->
                    photoHint = err.message ?: "Could not load photo — try another image."
                }
            }
        }
    }

    val pendingCrop = cropSource
    if (pendingCrop != null) {
        AvatarCropDialog(
            source = pendingCrop,
            onCancel = { cropSource = null },
            onConfirm = { rotDeg, zoom, ox, oy ->
                cropSource = null
                loadingPhoto = true
                scope.launch {
                    val encoded = withContext(Dispatchers.Default) {
                        AvatarPhotoEncoder.cropAndEncode(pendingCrop, rotDeg, zoom, ox, oy)
                    }
                    loadingPhoto = false
                    if (encoded != null) {
                        selectedPhotoData = encoded
                        photoHint = null
                    } else {
                        photoHint = "Could not compress cropped photo — try another image."
                    }
                }
            }
        )
    }
    var activeCategory by remember { mutableStateOf("All") }
    var searchQuery by remember { mutableStateOf("") }

    val filtered = remember(allEmojis, activeCategory, searchQuery) {
        val q = searchQuery.trim().lowercase()
        allEmojis.filter { e ->
            val catOk = activeCategory == "All" || e.category == activeCategory
            val qOk = q.isEmpty() || e.glyph.contains(q) || e.name.lowercase().contains(q)
            catOk && qOk
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF02040B), DeepSpace, Color(0xFF0A1530))))
            .padding(horizontal = 18.dp, vertical = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(62.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF142240))
                    .border(2.dp, OrbitBlue, CircleShape)
                    .clickable {
                        photoPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                if (loadingPhoto) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp, color = SnapYellow)
                } else if (previewBmp != null) {
                    Image(
                        bitmap = previewBmp.asImageBitmap(),
                        contentDescription = "Face Photo",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Text(text = selectedEmoji, fontSize = 32.sp)
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (isEditing) "Edit Profile" else "Friend Globe",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = {
                            photoPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        }
                    ) {
                        Text(
                            if (previewBmp != null) "Change Photo" else "Add Face Photo",
                            color = SnapYellow,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    if (previewBmp != null) {
                        TextButton(onClick = { selectedPhotoData = "" }) {
                            Text("Use Emoji", color = OrbitBlue)
                        }
                    }
                }
            }
            if (isEditing && onCancelEdit != null) {
                TextButton(onClick = onCancelEdit) { Text("Cancel") }
            }
        }

        OutlinedTextField(
            value = displayName,
            onValueChange = { displayName = it.take(64) },
            label = { Text("Your Name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            VEHICLES.forEach { (key, label) ->
                FilterChip(
                    selected = selectedVehicle == key,
                    onClick = { selectedVehicle = key },
                    label = { Text(label) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = SnapYellow,
                        selectedLabelColor = Color(0xFF0A0D14)
                    )
                )
            }
        }

        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            label = { Text("Search ${allEmojis.size} emoji faces…") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            EmojiCatalog.CATEGORIES.forEach { cat ->
                FilterChip(
                    selected = activeCategory == cat,
                    onClick = { activeCategory = cat },
                    label = { Text(cat) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = OrbitBlue,
                        selectedLabelColor = Color(0xFF05111E)
                    )
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xFF080F1F))
                .border(1.dp, CardStroke, RoundedCornerShape(16.dp))
                .padding(6.dp)
        ) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(7),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(filtered) { item ->
                    val isSel = selectedPhotoData.isEmpty() && item.glyph == selectedEmoji
                    Box(
                        modifier = Modifier
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (isSel) SnapYellow.copy(alpha = 0.25f) else Color.Transparent)
                            .border(
                                width = if (isSel) 1.5.dp else 0.dp,
                                color = if (isSel) SnapYellow else Color.Transparent,
                                shape = RoundedCornerShape(10.dp)
                            )
                            .clickable {
                                selectedEmoji = item.glyph
                                selectedPhotoData = ""
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(text = item.glyph, fontSize = 24.sp)
                    }
                }
            }
        }

        if (!photoHint.isNullOrBlank()) {
            Text(
                text = photoHint!!,
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFFFF7A7A)
            )
        }

        if (!errorMessage.isNullOrBlank()) {
            Text(
                text = errorMessage,
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFFFF7A7A)
            )
        }

        Button(
            onClick = { onSave(displayName.trim(), selectedEmoji, selectedVehicle, selectedPhotoData) },
            enabled = !isLoading && displayName.trim().isNotEmpty(),
            colors = ButtonDefaults.buttonColors(
                containerColor = SnapYellow,
                contentColor = Color(0xFF0A0D14)
            ),
            shape = RoundedCornerShape(28.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
        ) {
            if (isLoading) {
                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp, color = Color(0xFF0A0D14))
            } else {
                Text(
                    text = if (isEditing) "Save Changes" else "Save & Start Sharing",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}
