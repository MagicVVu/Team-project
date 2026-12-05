package com.example.teamapp.ui

import android.graphics.Bitmap
import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import com.example.teamapp.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun PhotoScanFlow(store: InventoryStore, notify: (String) -> Unit, close: () -> Unit,
    recognizer: PhotoRecognizer? = null, initialUri: String = "") {
    MediaPhotoFlow(store, store.cloud, notify, close, recognizer, initialUri=initialUri)
}

@Composable
internal fun ScanPhoto(uri: String, modifier: Modifier = Modifier, onUnavailable: (@Composable () -> Unit)? = null) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(null, uri) { value = null; value = withContext(Dispatchers.IO) { loadPhotoBitmap(context, uri, 1024) } }
    val value = bitmap
    val appearance by animateFloatAsState(if(value != null) 1f else 0f, tween(320, easing = FastOutSlowInEasing), label = "photo-reveal")
    Box(modifier, contentAlignment = Alignment.Center) {
        if (value != null) Image(value.asImageBitmap(), contentDescription = null, Modifier.fillMaxSize().graphicsLayer {
            alpha = appearance; scaleX = .94f + .06f * appearance; scaleY = scaleX; translationY = (1f - appearance) * 16.dp.toPx()
        }, contentScale = ContentScale.Fit)
        else onUnavailable?.invoke()
    }
}
