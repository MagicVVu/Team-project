package com.example.teamapp.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.teamapp.data.CloudStore
import com.example.teamapp.data.MediaDrafts
import com.example.teamapp.ui.i18n.rememberUiStrings

@Composable
internal fun MediaSettings(cloud:CloudStore) {
    val s=rememberUiStrings();val context=LocalContext.current
    val key=cloud.scopeKey.ifBlank {"guest"}
    val prefs=remember(key){MediaDrafts(context,key)}
    var enabled by remember(key){mutableStateOf(prefs.consent())}
    var dialog by remember{mutableStateOf(false)}
    Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Text(s.tr("拍照与语音联网增强", "Online photo and voice recognition"),Modifier.weight(1f))
            Switch(checked=enabled,onCheckedChange={value->if(value)dialog=true else {prefs.consent(false);enabled=false}},enabled=cloud.signedIn)
        }
        Text(s.tr("优先使用本机识别。联网时只发送所选照片或本次录音，识别后仍需核对和确认。", "Local recognition is preferred. Only your selected photo or recording is sent online; inventory still requires review and confirmation."),style=MaterialTheme.typography.bodySmall)
    }
    if(dialog)MediaConsentDialog(dismiss={dialog=false},agree={prefs.consent(true);enabled=true;dialog=false})
}
