package com.example.teamapp.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.teamapp.data.*
import com.example.teamapp.ui.i18n.rememberUiStrings

/** Signed-in speech goes through the same butler, task preview and receipt path. */
@Composable
internal fun VoiceAddFlow(store:InventoryStore,notify:(String)->Unit,onAdded:(StockItem)->Unit,close:()->Unit) {
    val s=rememberUiStrings()
    var text by rememberSaveable(store.cloud.scopeKey){mutableStateOf("")}
    var listening by remember{mutableStateOf(true)}
    var review by rememberSaveable{mutableStateOf(false)}
    var index by rememberSaveable{mutableIntStateOf(0)}
    if(store.cloud.signedIn) CloudAssistant(store.cloud,showIntro=false,closeAssistant=close,
        initialDraft=if(text.isBlank()) "" else s.tr("请帮我登记：", "Please help me register: ")+text,initialSource="voice")
    else {
        val rows=remember(text){parseVoice(text)}
        if(review)key(index){Editor(store,null,draft=rows.getOrNull(index),notify=notify,onSaved={if(index+1<rows.size)index++ else close()},cancel={review=false},sourceText=text,onAdded=onAdded)}
        else Column(Modifier.fillMaxSize().padding(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Text(s.tr("说出想登记的物品，再核对文字", "Say what you want to register, then review the text"))
            OutlinedTextField(text,{text=it},label={Text(s.tr("识别文字，也可以直接输入", "Recognized text — you can also type"))},modifier=Modifier.fillMaxWidth(),minLines=3)
            Button(onClick={listening=true}){Text(s.tr("开始语音输入", "Start voice input"))}
            Button(onClick={review=true;index=0},enabled=text.isNotBlank()){Text(s.tr("核对物品", "Review items"))}
            TextButton(onClick=close){Text(s.tr("返回", "Back"))}
        }
    }
    if(listening)VoiceInputDialog(store.cloud,dismiss={listening=false},result={text=it})
}
