package com.agentos.app.ui.background

import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.agentos.app.ui.screen.IdleBackgroundTreatment
import com.agentos.app.ui.theme.AgentColors
import com.agentos.app.ui.theme.AgentShapes
import com.agentos.app.ui.theme.AgentType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val ThumbWidth = 96.dp
private val ThumbHeight = 160.dp

/** "Home background": plain, the standard photos, or one of your own (Android's photo picker,
 *  which needs no storage permission and only hands over the one photo chosen). */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun BackgroundPickerSheet(onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val current by HomeBackgroundStore.choice.collectAsState()
    val ownVersion by HomeBackgroundStore.ownVersion.collectAsState()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            if (!HomeBackgroundStore.setOwn(context, uri)) {
                Toast.makeText(context, "Couldn't open that photo. Try another one.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = AgentColors.Surface,
        shape = AgentShapes.Card,
    ) {
        com.agentos.app.ui.theme.DarkSheetSystemBars()
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Home background", style = AgentType.Headline, color = AgentColors.TextPrimary)
            Text("Text on a photo is darkened at the top and bottom so it stays readable.", style = AgentType.Body, color = AgentColors.TextMuted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Thumb("Plain", selected = current == HomeBackgroundChoice.Plain, onClick = { HomeBackgroundStore.set(context, HomeBackgroundChoice.Plain) }) {
                    IdleBackgroundTreatment(Modifier.fillMaxSize().background(AgentColors.Background))
                }
                standardBackgrounds.forEach { bg ->
                    val choice = HomeBackgroundChoice.Standard(bg.asset)
                    Thumb(bg.name, selected = current == choice, onClick = { HomeBackgroundStore.set(context, choice) }) {
                        val thumb by produceState<ImageBitmap?>(null, bg.asset) {
                            value = withContext(Dispatchers.IO) {
                                runCatching {
                                    context.assets.open("backgrounds/${bg.asset}").use {
                                        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = 8 })
                                    }?.asImageBitmap()
                                }.getOrNull()
                            }
                        }
                        thumb?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                    }
                }
                val ownExists = HomeBackgroundStore.ownFile(context).exists()
                if (ownExists) {
                    Thumb("Your photo", selected = current == HomeBackgroundChoice.Own, onClick = { HomeBackgroundStore.set(context, HomeBackgroundChoice.Own) }) {
                        val thumb by produceState<ImageBitmap?>(null, ownVersion) {
                            value = withContext(Dispatchers.IO) {
                                runCatching {
                                    BitmapFactory.decodeFile(HomeBackgroundStore.ownFile(context).path, BitmapFactory.Options().apply { inSampleSize = 8 })?.asImageBitmap()
                                }.getOrNull()
                            }
                        }
                        thumb?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                    }
                }
                Thumb(if (ownExists) "Choose another" else "Your photo…", selected = false, onClick = {
                    pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }) {
                    Box(Modifier.fillMaxSize().background(AgentColors.SurfaceLow), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.AddPhotoAlternate, contentDescription = null, tint = AgentColors.Accent, modifier = Modifier.size(28.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun Thumb(label: String, selected: Boolean, onClick: () -> Unit, content: @Composable () -> Unit) {
    Column(
        Modifier
            .width(ThumbWidth)
            .semantics { this.selected = selected }
            .clickable(role = Role.RadioButton, onClickLabel = "Use $label", onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier
                .width(ThumbWidth)
                .height(ThumbHeight)
                .clip(AgentShapes.Card)
                .border(if (selected) 2.dp else 0.5.dp, if (selected) AgentColors.Accent else AgentColors.Hairline, AgentShapes.Card),
        ) {
            content()
            if (selected) {
                Box(
                    Modifier.align(Alignment.TopEnd).padding(6.dp).size(22.dp).clip(AgentShapes.Pill).background(AgentColors.Accent),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.Check, contentDescription = null, tint = AgentColors.Background, modifier = Modifier.size(14.dp)) }
            }
        }
        Text(label, style = AgentType.Caption, color = if (selected) AgentColors.TextPrimary else AgentColors.TextMuted)
    }
}
