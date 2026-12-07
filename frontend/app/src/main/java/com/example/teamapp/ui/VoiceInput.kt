package com.example.teamapp.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.teamapp.data.*
import com.example.teamapp.ui.i18n.rememberUiStrings
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/** App-owned short recording. Never pretends SpeechRecognizer supplied reusable audio. */
private class WavCapture(context: Context) {
    val file = File.createTempFile("speech_", ".wav", context.cacheDir)
    private val running = AtomicBoolean(false)
    private var recorder: AudioRecord? = null
    private var job: Job? = null
    @android.annotation.SuppressLint("MissingPermission")
    fun start(scope: CoroutineScope, level: (Float) -> Unit) {
        val size = maxOf(4096, AudioRecord.getMinBufferSize(16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT))
        val audio = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,size)
        check(audio.state == AudioRecord.STATE_INITIALIZED)
        recorder = audio; running.set(true); audio.startRecording()
        job = scope.launch(Dispatchers.IO) {
            RandomAccessFile(file,"rw").use { output ->
                output.write(ByteArray(44))
                val buffer = ShortArray(size/2)
                var total = 0
                while(running.get() && total < 16000*60) {
                    val count = audio.read(buffer,0,minOf(buffer.size,16000*60-total))
                    if(count <= 0) break
                    val bytes = ByteBuffer.allocate(count*2).order(ByteOrder.LITTLE_ENDIAN)
                    repeat(count) { bytes.putShort(buffer[it]) }
                    output.write(bytes.array()); total += count
                    val volume = buffer.take(count).maxOfOrNull { abs(it.toInt()) }?.div(32768f) ?: 0f
                    withContext(Dispatchers.Main) { level(volume) }
                }
                val length = total*2
                val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
                header.put("RIFF".toByteArray()).putInt(36+length).put("WAVEfmt ".toByteArray()).putInt(16)
                    .putShort(1).putShort(1).putInt(16000).putInt(32000).putShort(2).putShort(16)
                    .put("data".toByteArray()).putInt(length)
                output.seek(0); output.write(header.array())
            }
        }
    }
    suspend fun stop(): File {
        running.set(false); runCatching { recorder?.stop() }; job?.join()
        recorder?.release(); recorder=null
        check(file.length()>44)
        return file
    }
    fun abort() {
        running.set(false); runCatching { recorder?.stop() }; recorder?.release(); recorder=null
        job?.cancel(); file.delete()
    }
}

/** One recorder/transcriber for assistant, voice add, and photo supplements. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VoiceInputDialog(cloud: CloudStore?, dismiss: () -> Unit, result: (String) -> Unit) {
    val context=LocalContext.current
    val lifecycle=LocalLifecycleOwner.current.lifecycle
    val strings=rememberUiStrings()
    val scope=rememberCoroutineScope()
    val scopeKey=cloud?.scopeKey.orEmpty()
    val drafts=remember(scopeKey) { MediaDrafts(context,scopeKey.ifBlank { "guest" }) }
    val voiceMemory=remember(scopeKey){MediaDrafts(context,"${scopeKey.ifBlank {"guest"}}|voice")}
    val remembered=remember(scopeKey){voiceMemory.load()}
    var language by rememberSaveable { mutableStateOf(if(strings.english) "en" else "zh") }
    var state by remember { mutableStateOf("ready") }
    var transcript by rememberSaveable { mutableStateOf(remembered.optString("transcript")) }
    var notice by remember { mutableStateOf("") }
    var amplitude by remember { mutableFloatStateOf(0f) }
    var recognizer by remember { mutableStateOf<SpeechRecognizer?>(null) }
    var capture by remember { mutableStateOf<WavCapture?>(null) }
    var recordedFile by remember { mutableStateOf<File?>(remembered.optString("file").takeIf{it.isNotBlank()}?.let(::File)?.takeIf{it.exists()&&it.parentFile==context.cacheDir}) }
    var consent by remember(scopeKey) { mutableStateOf(drafts.consent()) }
    var askConsent by remember { mutableStateOf(false) }
    var online by remember { mutableStateOf(false) }
    var localAllowed by remember { mutableStateOf(false) }
    var requestId by rememberSaveable { mutableStateOf(remembered.optString("request_id").ifBlank{UUID.randomUUID().toString()}) }
    var pendingRecovery by remember {mutableStateOf(remembered.optBoolean("pending"))}
    var freshRetry by remember {mutableStateOf(false)}
    var delivered by remember {mutableStateOf(false)}
    var job by remember { mutableStateOf<Job?>(null) }
    var recognition by remember { mutableStateOf<JSONObject?>(null) }
    var generation by remember { mutableIntStateOf(0) }
    val activeScope by rememberUpdatedState(cloud?.scopeKey.orEmpty())
    val onResult by rememberUpdatedState(result)
    val onDismiss by rememberUpdatedState(dismiss)
    var systemPending by remember {mutableStateOf<Int?>(null)}
    val deviceSpeech=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { response ->
        val pending=systemPending;systemPending=null
        if(pending!=null && pending==generation && activeScope==scopeKey) {
            state="ready"
            val text=response.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
            if(response.resultCode==android.app.Activity.RESULT_OK && text.isNotBlank()){onResult(text);onDismiss()}
            else notice=strings.tr("设备语音已取消或未识别成功，可以重试或输入。", "Device speech was cancelled or did not finish. Retry or type instead.")
        }
    }
    fun interrupt() {
        generation++; recognizer?.cancel(); capture?.abort(); capture=null; job?.cancel(); job=null
        state="ready"; amplitude=0f
    }
    DisposableEffect(lifecycle,scopeKey) {
        val observer=LifecycleEventObserver { _,event -> if(event==Lifecycle.Event.ON_STOP && state!="device_service") {
            interrupt(); notice=strings.tr("录音已停止，已有文字已保留。", "Recording stopped. Existing text is preserved.")
        } }
        lifecycle.addObserver(observer)
        onDispose { interrupt(); recognizer?.destroy(); if(!pendingRecovery)recordedFile?.delete(); lifecycle.removeObserver(observer) }
    }
    fun deliver(text:String, token:Int) {
        if(token!=generation || activeScope!=scopeKey) return
        delivered=true;transcript=text; state="ready";pendingRecovery=false;voiceMemory.clear()
        if(text.isNotBlank()) { onResult(text); onDismiss() }
    }
    fun transcribe(file:File) {
        if(cloud==null || !cloud.signedIn || !consent) return
        val token=generation
        state="transcribing"; notice=""; pendingRecovery=true
        if(freshRetry){requestId=UUID.randomUUID().toString();freshRetry=false}
        voiceMemory.save(JSONObject().put("transcript",transcript).put("request_id",requestId).put("pending",true).put("file",file.absolutePath))
        job=scope.launch {
            try {
                val response=cloud.mediaUpload(requestId,file,"audio","assistant",expectedScope=scopeKey,language=language) { recognition=it }
                if(token!=generation || activeScope!=scopeKey) return@launch
                if(response.optString("status")=="completed") deliver(response.getJSONObject("result").optString("transcript"),token)
                else { state="ready"; notice=response.optString("message"); freshRetry=response.optBoolean("can_retry") }
            } catch(cancelled:CancellationException) { throw cancelled }
            catch(_:Exception) { if(token==generation) { state="ready"; notice=strings.tr("转写未完成，录音还在，可以重试或输入。", "Transcription did not finish. Retry the recording or type instead.") } }
        }
    }
    fun startCloud() {
        if(!online) { notice=strings.tr("此设备暂不能离线识别，可以直接输入。", "Offline recognition is unavailable on this device. You can type instead."); return }
        if(!consent) { askConsent=true; return }
        generation++; notice=""; recordedFile?.delete(); recordedFile=null
        requestId=UUID.randomUUID().toString()
        try { capture=WavCapture(context).also { it.start(scope) { amplitude=it } }; state="recording_cloud" }
        catch(_:Exception) { capture?.abort(); capture=null; notice=strings.tr("无法使用麦克风，请检查权限或直接输入。", "Microphone unavailable. Check permission or type instead.") }
    }
    fun startLocal() {
        generation++; val token=generation; notice=""
        val sr=recognizer ?: return
        sr.setRecognitionListener(object:RecognitionListener {
            override fun onReadyForSpeech(params:Bundle?) { if(token==generation) state="recording_local" }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB:Float) { if(token==generation) amplitude=(rmsdB/12).coerceIn(0f,1f) }
            override fun onBufferReceived(buffer:ByteArray?) {}
            override fun onEndOfSpeech() { if(token==generation) state="finishing" }
            override fun onError(error:Int) { if(token==generation) {
                state="ready"; notice=strings.tr("本机没有听清楚，可以重说、使用联网识别或输入。", "On-device recognition did not finish. Try again, use online recognition, or type.")
            } }
            override fun onResults(results:Bundle?) { deliver(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty(),token) }
            override fun onPartialResults(partialResults:Bundle?) { if(token==generation) transcript=partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty() }
            override fun onEvent(eventType:Int,params:Bundle?) {}
        })
        try {
            state="recording_local"
            sr.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE,if(language=="en") "en-US" else "zh-CN")
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS,true))
        } catch(_:Exception) { state="ready"; localAllowed=false; notice=strings.tr("本机识别不可用，可以使用联网识别或输入。", "On-device recognition is unavailable. Use online recognition or type.") }
    }
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if(granted) { if(localAllowed) startLocal() else startCloud() }
        else notice=strings.tr("未获得麦克风权限，可以直接输入。", "Microphone permission was not granted. You can type instead.")
    }
    fun start() {
        if(!localAllowed && !online) {
            generation++;systemPending=generation;state="device_service"
            val intent=Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            if(language!="auto")intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE,if(language=="en")"en-US" else "zh-CN")
            try{deviceSpeech.launch(intent)}catch(_:Exception){state="ready";systemPending=null;notice=strings.tr("设备没有可用的语音服务，可以直接输入。", "No device speech service is available. You can type instead.")}
        } else if(ContextCompat.checkSelfPermission(context,Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED) permission.launch(Manifest.permission.RECORD_AUDIO)
        else if(localAllowed) startLocal() else startCloud()
    }
    LaunchedEffect(scopeKey,language) {
        interrupt(); recognizer?.destroy(); recognizer=null; localAllowed=false
        if(cloud?.signedIn==true) online=runCatching { cloud.householdRequest(scopeKey) { api,home -> api.householdCapabilities(home).optBoolean("voice_cloud_transcription") } }.getOrDefault(false)
        if(language!="auto" && Build.VERSION.SDK_INT>=31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
            val sr=SpeechRecognizer.createOnDeviceSpeechRecognizer(context); recognizer=sr
            val supportToken=generation;val expectedLanguage=language
            if(Build.VERSION.SDK_INT>=33) sr.checkRecognitionSupport(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE,if(language=="en") "en-US" else "zh-CN"),ContextCompat.getMainExecutor(context),object:RecognitionSupportCallback {
                override fun onSupportResult(support:RecognitionSupport) {
                    if(activeScope==scopeKey && supportToken==generation && language==expectedLanguage) localAllowed=support.installedOnDeviceLanguages.any { it.startsWith(expectedLanguage) }
                }
                override fun onError(error:Int) { if(supportToken==generation)localAllowed=false }
            }) else localAllowed=true // Availability proven; language failures are handled honestly above.
        }
    }
    LaunchedEffect(transcript) {
        if(!delivered && transcript.isNotBlank())voiceMemory.save(voiceMemory.load().put("transcript",transcript))
    }
    LaunchedEffect(state) {
        if(state.startsWith("recording")) {
            delay(60_000)
            if(state=="recording_local") recognizer?.stopListening()
            else if(state=="recording_cloud") {
                val file=capture?.stop(); capture=null; recordedFile=file
                if(file!=null) transcribe(file)
            }
        }
    }
    AlertDialog(onDismissRequest={ interrupt(); dismiss() },title={ Text(strings.tr("语音输入", "Voice input")) },text={
        Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
            FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                listOf("zh" to "中文", "en" to "English", "auto" to strings.tr("中英混说", "Mixed")).forEach { (key,label) ->
                    FilterChip(selected=language==key,onClick={ language=key },enabled=state=="ready",label={ Text(label) })
                }
            }
            Text(when(state) {
                "recording_cloud","recording_local" -> strings.tr("正在听，点击停止结束录音", "Listening. Tap stop when finished.")
                "transcribing","finishing" -> strings.tr("正在转成文字…", "Transcribing…")
                else -> if(localAllowed) strings.tr("本机离线识别", "On-device recognition") else if(online) strings.tr("联网识别，录音仅用于本次转写", "Online recognition; recording is used for this transcription")
                    else strings.tr("使用手机提供的语音服务，可能联网；也可以直接输入。", "Use your phone's speech service, which may go online, or type instead.")
            })
            if(state.startsWith("recording")) LinearProgressIndicator(progress={ amplitude },modifier=Modifier.fillMaxWidth())
            if(transcript.isNotBlank()) OutlinedTextField(transcript,{transcript=it},enabled=state=="ready",label={Text(strings.tr("已识别文字", "Recognized text"))},modifier=Modifier.fillMaxWidth())
            if(notice.isNotBlank()) Text(notice)
            if(state=="ready" && online && localAllowed) TextButton(onClick={ localAllowed=false; start() }) { Text(strings.tr("使用联网识别", "Use online recognition")) }
            if(state=="ready") TextButton(onClick={
                generation++;systemPending=generation;state="device_service"
                val intent=Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                if(language!="auto")intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE,if(language=="en")"en-US" else "zh-CN")
                try{deviceSpeech.launch(intent)}catch(_:Exception){state="ready";systemPending=null;notice=strings.tr("设备没有可用的语音服务，可以直接输入。", "No device speech service is available. You can type instead.")}
            }){Text(strings.tr("使用设备语音服务（可能联网）", "Use device speech service (may go online)"))}
            if(state=="ready" && pendingRecovery && cloud?.signedIn==true) TextButton(onClick={
                val token=generation;state="transcribing"
                job=scope.launch{try{
                    val recovered=cloud.recoverMedia(requestId);recognition=recovered
                    if(token==generation&&activeScope==scopeKey){
                        if(recovered.optString("status")=="completed")deliver(recovered.getJSONObject("result").optString("transcript"),token)
                        else{state="ready";notice=recovered.optString("message");freshRetry=recovered.optBoolean("can_retry")}
                    }
                }catch(_:Exception){if(token==generation){state="ready";notice=strings.tr("暂时无法核对原转写，请稍后重试。", "Could not recover the original transcription. Try again later.")}}}
            }){Text(strings.tr("查看上次转写结果", "Recover previous transcription"))}
            if(state=="ready" && recordedFile?.exists()==true) TextButton(onClick={transcribe(recordedFile!!)}) {Text(strings.tr("重试这段录音", "Retry this recording"))}
        }
    },confirmButton={
        Button(onClick={ when(state) {
            "recording_local" -> { recognizer?.stopListening(); state="finishing" }
            "recording_cloud" -> { state="finishing"; job=scope.launch { try { val file=capture!!.stop(); capture=null; recordedFile=file; transcribe(file) } catch(_:Exception) { state="ready"; notice=strings.tr("未录到声音，请重试。", "No audio recorded. Try again.") } } }
            else -> start()
        } },enabled=state in setOf("ready","recording_local","recording_cloud"),modifier=Modifier.testTag("voice-record-toggle")) {
            Text(if(state.startsWith("recording")) strings.tr("停止", "Stop") else strings.tr("开始录音", "Start recording"))
        }
    },dismissButton={ Row {
        if(transcript.isNotBlank()) TextButton(onClick={ interrupt(); delivered=true;pendingRecovery=false;voiceMemory.clear();recordedFile?.delete();result(transcript); dismiss() }) {Text(strings.tr("使用文字", "Use text"))}
        TextButton(onClick={
            interrupt();pendingRecovery=false;voiceMemory.clear();recordedFile?.delete()
            recognition?.let { r -> cloud?.let { c ->
                scope.launch { runCatching { c.cancelMedia(r.getString("id"),r.getInt("revision")) } }
            } }
            dismiss()
        }) {Text(strings.tr("取消", "Cancel"))}
    } })
    if(askConsent) MediaConsentDialog(dismiss={askConsent=false},agree={drafts.consent(true); consent=true; askConsent=false; start()})
}

@Composable
internal fun MediaConsentDialog(dismiss:()->Unit,agree:()->Unit) {
    val s=rememberUiStrings()
    AlertDialog(onDismissRequest=dismiss,title={Text(s.tr("启用联网识别", "Enable online recognition"))},
        text={Text(s.tr("本机无法完成时，将所选照片或本次录音通过服务器交给阿里云百炼识别。媒体仅临时处理，不会自动加入库存；可在设置中关闭。", "When local recognition is insufficient, your selected photo or recording is sent through the server to Alibaba Cloud for temporary processing. Recognition never adds inventory automatically. You can turn this off in settings."))},
        confirmButton={TextButton(onClick=agree){Text(s.tr("同意并继续", "Agree and continue"))}},
        dismissButton={TextButton(onClick=dismiss){Text(s.tr("继续本地使用", "Stay local"))}})
}
