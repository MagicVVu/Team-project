package com.example.teamapp.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.teamapp.data.*
import com.example.teamapp.ui.i18n.rememberUiStrings
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.util.UUID
import androidx.core.net.toUri

/** Shared capture, review and durable staging. No writes happen during recognition. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MediaPhotoFlow(store: InventoryStore?, cloud: CloudStore, notify:(String)->Unit, close:()->Unit,
    recognizer:PhotoRecognizer?=null, attachment:((String,JSONObject?)->Unit)?=null, initialUri:String="") {
    val context=LocalContext.current
    val s=rememberUiStrings()
    val scope=rememberCoroutineScope()
    val bound=cloud.scopeKey.ifBlank { "guest" }
    val persistence=remember(bound,attachment!=null) { MediaDrafts(context,"$bound|${if(attachment==null) "inventory" else "assistant"}") }
    val consentStore=remember(bound) {MediaDrafts(context,bound)}
    val initial=remember(bound) {persistence.load()}
    var uri by rememberSaveable(bound) {mutableStateOf(initial.optString("uri"))}
    var pendingPhotoUri by rememberSaveable(bound) {mutableStateOf("")}
    var captureRequested by remember(bound) {mutableStateOf(false)}
    var initialUriAccepted by rememberSaveable(bound,initialUri) {mutableStateOf(false)}
    var candidatesJson by rememberSaveable(bound) {mutableStateOf(initial.optJSONArray("items")?.toString() ?: "[]")}
    val candidates=remember(candidatesJson) {JSONArray(candidatesJson).objects().map(MediaCandidate::from).map {row->
        if(row.imageUri.isBlank())row.copy(imageUri=initial.optString("uri")) else row}}
    var stage by rememberSaveable(bound) {mutableStateOf(if(candidates.isNotEmpty()) "review" else "camera")}
    var selected by rememberSaveable(bound) {mutableStateOf("")}
    var labelTarget by rememberSaveable(bound) {mutableStateOf("")}
    var cloudRequest by rememberSaveable(bound) {mutableStateOf(initial.optString("cloud_request"))}
    var referenceJson by rememberSaveable(bound) {mutableStateOf(initial.optJSONObject("recognition")?.toString().orEmpty())}
    var message by remember {mutableStateOf("")}
    var consent by remember(bound) {mutableStateOf(consentStore.consent())}
    var askConsent by remember {mutableStateOf(false)}
    var cloudAvailable by remember(bound) {mutableStateOf(false)}
    var capabilityLoaded by remember(bound) {mutableStateOf(!cloud.signedIn)}
    var autoPhoto by remember(bound) {mutableStateOf<Pair<String,String>?>(null)}
    var consentPhoto by remember(bound) {mutableStateOf<Pair<String,String>?>(null)}
    var working by remember {mutableStateOf(false)}
    var activeJob by remember {mutableStateOf<Job?>(null)}
    var generation by remember {mutableIntStateOf(0)}
    var currentRecognition by remember {mutableStateOf<JSONObject?>(null)}
    val activeScope by rememberUpdatedState(cloud.scopeKey.ifBlank { "guest" })
    val flashControl=remember {mutableStateOf<(() ->Unit)?>(null)}
    val flashOn=remember {mutableStateOf(false)}
    var pickerScope by remember {mutableStateOf("")}
    val local=remember(recognizer) {recognizer ?: LocalPhotoRecognizer(context)}
    fun currentCandidates()=JSONArray(candidatesJson).objects().map(MediaCandidate::from).map {row->
        if(row.imageUri.isBlank())row.copy(imageUri=initial.optString("uri")) else row}
    fun save(rows:List<MediaCandidate>) { candidatesJson=JSONArray(rows.map {it.json()}).toString() }
    fun update(row:MediaCandidate) {save(currentCandidates().map {if(it.id==row.id) row else it})}
    fun persist() {persistence.save(JSONObject().put("uri",uri).put("items",JSONArray(candidatesJson)).put("cloud_request",cloudRequest)
        .apply {if(referenceJson.isNotBlank()) put("recognition",JSONObject(referenceJson))})}
    LaunchedEffect(uri,candidatesJson,cloudRequest,referenceJson) {persist()}
    LaunchedEffect(bound) {
        if(cloud.signedIn) cloudAvailable=runCatching {cloud.householdRequest(cloud.scopeKey) {api,home->api.householdCapabilities(home).optBoolean("photo_cloud_enhancement")}}.getOrDefault(false)
        capabilityLoaded=true
    }
    DisposableEffect(bound) {onDispose {generation++; activeJob?.cancel()}}
    fun finishLabelCapture(target: String = labelTarget) {
        selected = target
        if (labelTarget == target) labelTarget = ""
        captureRequested = false
        stage = "review"
    }
    fun acceptPhoto(value:String) {if(activeScope!=bound)return;generation++;activeJob?.cancel();working=false;autoPhoto=null;pendingPhotoUri=value;captureRequested=true;cloudRequest="";currentRecognition=null;if(labelTarget.isBlank()){referenceJson="";uri=value};stage=if(labelTarget.isBlank())"captured" else "adjust";selected="";message=""}
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { picked ->
        if(picked!=null && pickerScope==bound) scope.launch {
            try {
                val file=withContext(Dispatchers.IO) {
                    File.createTempFile("import_", ".jpg",photoDirectory(context)).also { target ->
                        try {context.contentResolver.openInputStream(picked)!!.use {input->target.outputStream().use {out->
                            val buffer=ByteArray(32768); var total=0
                            while(true) {val count=input.read(buffer); if(count<0)break; total+=count; check(total<=25*1024*1024); out.write(buffer,0,count)}
                        }}} catch(error:Exception) {target.delete();throw error}
                    }
                }
                if(activeScope==bound)acceptPhoto(photoUri(context,file).toString())
            } catch(_:Exception) {message=s.tr("无法读取照片，请换一张或重新拍摄。", "Could not read the photo. Choose another or take a new one.")}
        }
    }
    fun localRecognize(value:String) {
        generation++; val token=generation; working=true; stage="review"; message=""
        val target=labelTarget
        activeJob=scope.launch {
            try {
                val result=local.recognize(value,target.isNotBlank())
                if(token!=generation || activeScope!=bound)return@launch
                val draft=result.draft
                val incoming=MediaCandidate(name=draft.name,specification=draft.specification,category=draft.category,
                    expiry=draft.expiry,dates=draft.dateCandidates,imageUri=value)
                if(target.isNotBlank()) {
                    currentCandidates().firstOrNull {it.id==target}?.let {update(MediaMerge.supplement(it,incoming).copy(labelUri=value))}
                    finishLabelCapture(target)
                    if(draft.expiry.isBlank())message=s.tr("本地未读清有效期，可以继续核对标签或选择日期。", "The local scan could not read the expiry. Review the label or select a date.")
                } else {
                    if(currentCandidates().isEmpty()) save(listOf(incoming))
                    else save(MediaMerge.reconcile(currentCandidates(),listOf(incoming)))
                    if(draft.name.isBlank()) message=s.tr("已保留照片，可以填写名称或使用联网识物。", "Your photo is preserved. Enter a name or use online recognition.")
                }
            } catch(cancelled:CancellationException) {throw cancelled}
            catch(_:Exception) {
                if(token==generation && activeScope==bound) {
                    if(target.isNotBlank()) {
                        finishLabelCapture(target)
                        message=s.tr("本地未读清有效期，可以继续核对标签或选择日期。", "The local scan could not read the expiry. Review the label or select a date.")
                    } else {
                        if(currentCandidates().isEmpty())save(listOf(MediaCandidate()))
                        message=s.tr("本地识别未完成，可以手动填写或联网识别。", "Local recognition did not finish. Edit manually or use online recognition.")
                    }
                }
            } finally {if(token==generation){working=false;if(cloud.signedIn && activeScope==bound)autoPhoto=value to target}}
        }
    }
    LaunchedEffect(pendingPhotoUri,stage){if(captureRequested && stage=="captured" && pendingPhotoUri.isNotBlank()){captureRequested=false;localRecognize(pendingPhotoUri)}}
    LaunchedEffect(initialUri) {if(!initialUriAccepted && initialUri.isNotBlank() && candidates.isEmpty()) {initialUriAccepted=true;uri=initialUri;localRecognize(initialUri)}}
    fun enhance(photo:String=uri,target:String="") {
        if(!cloudAvailable) {
            if(!cloud.signedIn){message=s.tr("登录后可自动识物，本地结果已保留。", "Sign in for automatic item recognition. Local results are preserved.");return}
            generation++;val token=generation;working=true
            activeJob=scope.launch {
                try {
                    val available=cloud.householdRequest(bound){api,home->api.householdCapabilities(home).optBoolean("photo_cloud_enhancement")}
                    if(token!=generation || activeScope!=bound)return@launch
                    cloudAvailable=available
                    if(available){working=false;enhance(photo,target)}
                    else message=s.tr("联网识物暂不可用，本地结果已保留。", "Online recognition is unavailable. Local results are preserved.")
                } catch(cancelled:CancellationException){throw cancelled}
                catch(_:Exception){if(token==generation)message=s.tr("暂时连不上识别服务，可以稍后重试，照片已保留。", "Could not reach recognition. Retry later; your photo is preserved.")}
                finally{if(token==generation)working=false}
            }
            return
        }
        if(!consent) {consentPhoto=photo to target;askConsent=true;return}
        generation++;val token=generation;working=true;message=""
        if(cloudRequest.isBlank())cloudRequest=UUID.randomUUID().toString()
        activeJob=scope.launch {
            var file:File?=null
            try {
                file=uploadPhotoFile(context,photo)
                val response=cloud.mediaUpload(cloudRequest,file,"image",if(target.isNotBlank()) "label" else if(attachment==null) "inventory" else "assistant",expectedScope=bound) {currentRecognition=it}
                if(token!=generation || activeScope!=bound)return@launch
                if(response.optString("status")!="completed") {
                    message=response.optString("message")
                    if(response.optBoolean("can_retry"))cloudRequest=""
                    return@launch
                }
                val rows=response.getJSONObject("result").getJSONArray("items").objects().map {row->
                    MediaCandidate.fromRecognition(row,photo).withHouseholdDefaults(store?.items.orEmpty(),store?.locations.orEmpty())}
                val merged=if(target.isBlank())MediaMerge.reconcile(currentCandidates(),rows) else currentCandidates().map {old->
                    if(old.id!=target)old else rows.singleOrNull()?.let {label->
                        MediaMerge.supplement(old,label.copy(name="",quantity="",category="其他")).copy(labelUri=photo)
                    } ?: old}
                if(merged.isNotEmpty())save(merged)
                if(target.isNotBlank())cloudRequest=""
                if(target.isBlank())referenceJson=JSONObject().put("recognition_id",response.getString("id")).put("revision",response.getInt("revision"))
                    .put("candidate_ids",JSONArray(rows.map {it.id})).toString()
                if(attachment==null && target.isBlank() && rows.size==1)selected=merged.singleOrNull { !it.completed&&!it.skipped }?.id.orEmpty()
                message=if(rows.isEmpty()) s.tr("没有识别出物品，原有内容已保留。", "No items were recognized. Your existing details are preserved.")
                    else s.tr("已自动填写识别信息，请核对后确认。", "Recognized details are filled in. Review and confirm.")
            } catch(cancelled:CancellationException) {throw cancelled}
            catch(_:Exception) {if(token==generation)message=s.tr("联网识别未完成，照片和修改已保留。重试会先查询原请求。", "Online recognition did not finish. Your photo and edits are preserved. Retry checks the original request first.")}
            finally {file?.delete();if(token==generation)working=false}
        }
    }
    LaunchedEffect(autoPhoto,capabilityLoaded,working) {
        val pending=autoPhoto
        if(pending!=null && capabilityLoaded && !working){autoPhoto=null;if(cloudAvailable && (consent || !consentStore.hasConsentChoice()))enhance(pending.first,pending.second)}
    }
    fun cancelRecognition() {
        generation++;autoPhoto=null;activeJob?.cancel();working=false
        if (labelTarget.isNotBlank()) finishLabelCapture()
        currentRecognition?.let {r->scope.launch {runCatching {cloud.cancelMedia(r.getString("id"),r.getInt("revision"))}}}
        message=s.tr("已停止识别，已有内容保留。", "Recognition stopped. Existing details are preserved.")
    }
    fun navigateBack() {
        when {
            working -> cancelRecognition()
            labelTarget.isNotBlank() -> finishLabelCapture()
            selected.isNotBlank() -> selected = ""
            else -> close()
        }
    }
    BackHandler { navigateBack() }
    Surface(Modifier.fillMaxSize()) {Column(Modifier.fillMaxSize().testTag("photo-scan-flow")) {
        Row(Modifier.fillMaxWidth().padding(8.dp),verticalAlignment=Alignment.CenterVertically) {
            TextButton(onClick=::navigateBack) {Text(s.tr("返回", "Back"))}
            Text(if(attachment!=null)s.tr("拍照与附图", "Photo attachment") else s.tr("拍照识物", "Photo recognition"),modifier=Modifier.weight(1f))
            if(stage=="review") TextButton(onClick={selected="";stage="camera"},enabled=!working){Text(s.tr("补拍", "Add photo"))}
        }
        if(message.isNotBlank())Text(message,Modifier.padding(horizontal=16.dp))
        if(working)Row(Modifier.fillMaxWidth().padding(12.dp),verticalAlignment=Alignment.CenterVertically){CircularProgressIndicator(Modifier.size(20.dp));Text(s.tr("正在识别…", "Recognizing…"),Modifier.weight(1f).padding(8.dp));TextButton(onClick={cancelRecognition()},modifier=Modifier.testTag("photo-cancel-recognition")){Text(s.tr("停止", "Stop"))}}
        when(stage) {
            "camera" -> PhotoCamera(labelTarget.isNotBlank(),{pickerScope=bound;picker.launch(arrayOf("image/*"))},::acceptPhoto,{
                if (labelTarget.isNotBlank()) finishLabelCapture()
                else {
                    if(candidates.isEmpty())save(listOf(MediaCandidate()))
                    stage="review"
                }
            },flashControl,flashOn)
            "adjust" -> PhotoAdjustment(pendingPhotoUri,labelTarget.isNotBlank(),cancel={if(labelTarget.isNotBlank())finishLabelCapture() else stage="review"},apply={value->
                cloudRequest="";currentRecognition=null
                if(labelTarget.isBlank()){
                    val previous=uri
                    save(currentCandidates().map {if(it.imageUri==previous && !it.completed && !it.skipped)it.copy(imageUri=value) else it})
                    uri=value;referenceJson=""
                }
                localRecognize(value)
            })
            else -> {
                val current=candidates.firstOrNull {it.id==selected}
                if(current!=null && attachment==null && store!=null) key(current.id) {
                    MediaItemEditor(store,current,current.imageUri.ifBlank {uri},{update(it)},saved={
                        update(current.copy(completed=true));selected=candidates.firstOrNull {it.id!=current.id&&!it.completed&&!it.skipped}?.id.orEmpty();notify(s.tr("已加入库存，请核对下一项。", "Added to inventory. Review the next item."))
                    },label={labelTarget=current.id;stage="camera"})
                } else Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                    if(uri.isNotBlank())ScanPhoto(uri,Modifier.fillMaxWidth().height(180.dp))
                    Text(s.tr("${candidates.count {it.completed}} 项已完成 · ${candidates.count {!it.completed&&!it.skipped}} 项待核对", "${candidates.count {it.completed}} completed · ${candidates.count {!it.completed&&!it.skipped}} to review"))
                    candidates.filterNot {it.removed}.forEachIndexed {index,row->Card(Modifier.fillMaxWidth()) {Column(Modifier.padding(12.dp)) {
                        Text("${index+1}. ${row.name.ifBlank {s.tr("待填写物品", "Unnamed item")}}${if(row.completed) s.tr(" · 已完成", " · Done") else if(row.skipped)s.tr(" · 已跳过", " · Skipped") else ""}")
                        if(row.specification.isNotBlank())Text(row.specification)
                        if(!row.completed&&!row.skipped) {
                            OutlinedTextField(row.name,{update(row.copy(name=it,edited=row.edited+"name"))},label={Text(s.tr("名称", "Name"))},modifier=Modifier.fillMaxWidth())
                            if(attachment!=null){
                                OutlinedTextField(row.quantity,{update(row.copy(quantity=it,edited=row.edited+"quantity"))},label={Text(s.tr("数量建议，可修改或留空", "Suggested count, editable or optional"))},modifier=Modifier.fillMaxWidth())
                                OutlinedTextField(row.specification,{update(row.copy(specification=it,edited=row.edited+"specification"))},label={Text(s.tr("每件规格", "Size per item"))},modifier=Modifier.fillMaxWidth())
                            }
                            FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                                if(attachment==null)TextButton(onClick={selected=row.id},enabled=!working){Text(s.tr("核对入库", "Review and add"))}
                                TextButton(onClick={update(row.copy(skipped=true))},enabled=!working){Text(s.tr("跳过", "Skip"))}
                                TextButton(onClick={update(row.copy(skipped=true,removed=true))},enabled=!working){Text(s.tr("移除", "Remove"))}
                                if(index>0)TextButton(onClick={
                                    val previous=candidates.filterNot {it.removed}[index-1]
                                    if(previous.name.equals(row.name,true) && previous.specification==row.specification && previous.expiry==row.expiry && previous.source==row.source && !previous.completed && !previous.skipped) {
                                        val total=previous.quantity.toIntOrNull()?.let {a->row.quantity.toIntOrNull()?.let {a+it}}?.toString().orEmpty()
                                        save(candidates.filterNot {it.id==row.id}.map {if(it.id==previous.id)it.copy(quantity=total,edited=it.edited+"quantity") else it})
                                    } else message=s.tr("名称、规格和日期相同的待办才可以合并；不同批次请分别核对。", "Merge only matching pending names, sizes and dates. Review different batches separately.")
                                }){Text(s.tr("合并上项", "Merge above"))}
                            }
                        }
                    }}}
                    OutlinedButton(onClick={save(currentCandidates()+MediaCandidate(imageUri=uri))},enabled=!working){Text(s.tr("补充一个物品", "Add missing item"))}
                    if(uri.isNotBlank())OutlinedButton(onClick={
                        if(currentRecognition?.optString("status") in setOf("completed","cancelled","failed","interrupted"))cloudRequest=""
                        enhance()
                    },enabled=!working&&cloud.signedIn){Text(s.tr("重新识别并补全信息", "Recognize and fill again"))}
                    if(uri.isNotBlank())TextButton(onClick={pendingPhotoUri=uri;labelTarget="";stage="adjust"},enabled=!working){Text(s.tr("裁剪或旋转照片", "Crop or rotate photo"))}
                    if(!cloudAvailable)Text(if(cloud.signedIn)s.tr("正在连接识物能力；连接失败时可点击上方重试，照片和填写内容都会保留。", "Connecting to item recognition. If it fails, retry above; your photo and edits are preserved.") else s.tr("登录后可自动识物，游客可使用本地文字识别。", "Sign in for automatic item recognition. Guests can use local text recognition."),style=MaterialTheme.typography.bodySmall)
                    if(attachment!=null)Button(onClick={
                        val text=candidates.filter {!it.skipped&&it.name.isNotBlank()}.joinToString(if(s.english) "; " else "；") {row->
                            listOf(row.name,row.quantity.takeIf {it.isNotBlank()}?.let {s.tr("数量待核对 $it", "suggested count $it")}.orEmpty(),row.specification).filter {it.isNotBlank()}.joinToString(" ")}
                        val ref=referenceJson.takeIf {it.isNotBlank()}?.let(::JSONObject)?.let {r ->
                            val visible=candidates.filter {!it.skipped&&it.name.isNotBlank()}.map{it.recognitionCandidateId.ifBlank {it.id}}
                            val validIds=r.getJSONArray("candidate_ids").let {a->(0 until a.length()).map{a.getString(it)}.toSet()}
                            val ids=visible.filter {it in validIds}.distinct()
                            if(ids.isEmpty())null else r.put("candidate_ids",JSONArray(ids))
                        }
                        val handoff=s.tr("照片中的待核对信息：", "Photo observations to review: ")+text
                        if(handoff.length>900)message=s.tr("物品信息较多，请分组附图或删减不需要的描述，已填写内容会保留。", "There are many details. Attach a smaller group or shorten descriptions; your edits are preserved.")
                        else {attachment(handoff,ref);close()}
                    },enabled=!working&&candidates.any {!it.skipped&&it.name.isNotBlank()}){Text(s.tr("附到当前对话", "Attach to this conversation"))}
                    TextButton(onClick={persistence.clear();save(emptyList());uri="";cloudRequest="";referenceJson="";close()},enabled=!working){Text(s.tr("停止这组识别", "Stop this group"))}
                }
            }
        }
    }}
    if(askConsent)MediaConsentDialog(dismiss={consentStore.consent(false);askConsent=false;consentPhoto=null},agree={consentStore.consent(true);consent=true;askConsent=false;consentPhoto?.let {enhance(it.first,it.second)};consentPhoto=null})
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PhotoAdjustment(uri:String,dateOnly:Boolean,cancel:()->Unit,apply:(String)->Unit) {
    val context=LocalContext.current;val s=rememberUiStrings();val scope=rememberCoroutineScope()
    var bitmap by remember(uri){mutableStateOf<android.graphics.Bitmap?>(null)}
    var left by rememberSaveable(uri){mutableFloatStateOf(if(dateOnly).1f else 0f)}
    var top by rememberSaveable(uri){mutableFloatStateOf(if(dateOnly).3f else 0f)}
    var right by rememberSaveable(uri){mutableFloatStateOf(if(dateOnly).9f else 1f)}
    var bottom by rememberSaveable(uri){mutableFloatStateOf(if(dateOnly).7f else 1f)}
    var currentUri by rememberSaveable(uri){mutableStateOf(uri)}
    var busy by remember {mutableStateOf(false)}
    var error by remember{mutableStateOf("")}
    LaunchedEffect(currentUri){bitmap=withContext(Dispatchers.IO){loadPhotoBitmap(context,currentUri)}}
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Text(s.tr(if(dateOnly)"框选标签文字，只有框内区域会用于识别" else "可旋转或裁剪；保留完整物品更容易识别", if(dateOnly)"Select the label. Only the selected area is recognized." else "Rotate or crop as needed. Keep the whole item visible."))
        bitmap?.let {b->Box(Modifier.fillMaxWidth().aspectRatio(b.width.toFloat()/b.height)) {
            Image(b.asImageBitmap(),null,Modifier.fillMaxSize())
            Canvas(Modifier.fillMaxSize()){drawRect(Color(0xFF597D39),Offset(size.width*left,size.height*top),Size(size.width*(right-left),size.height*(bottom-top)),style=Stroke(4f))}
        }}
        Text(s.tr("左右边界", "Left and right edges"));RangeSlider(value=left..right,onValueChange={left=it.start.coerceAtMost(it.endInclusive-.03f);right=it.endInclusive.coerceAtLeast(left+.03f)},enabled=!busy)
        Text(s.tr("上下边界", "Top and bottom edges"));RangeSlider(value=top..bottom,onValueChange={top=it.start.coerceAtMost(it.endInclusive-.03f);bottom=it.endInclusive.coerceAtLeast(top+.03f)},enabled=!busy)
        if(error.isNotBlank())Text(error)
        FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick={busy=true;scope.launch {try {currentUri=adjustedPhoto(context,currentUri,90);left=0f;top=0f;right=1f;bottom=1f}catch(_:Exception){error=s.tr("无法旋转这张图片", "Could not rotate this image")}finally{busy=false}}},enabled=!busy){Text(s.tr("旋转", "Rotate"))}
            Button(onClick={busy=true;scope.launch {try{apply(adjustedPhoto(context,currentUri,left=left,top=top,right=right,bottom=bottom))}catch(_:Exception){error=s.tr("无法处理这张图片", "Could not process this image")}finally{busy=false}}},enabled=!busy&&bitmap!=null){Text(s.tr("识别选定区域", "Recognize selection"))}
            TextButton(onClick=cancel,enabled=!busy){Text(s.tr("返回", "Back"))}
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MediaItemEditor(store:InventoryStore,initial:MediaCandidate,image:String,change:(MediaCandidate)->Unit,saved:()->Unit,label:()->Unit) {
    val s=rememberUiStrings();val scope=rememberCoroutineScope()
    var row by remember(initial){mutableStateOf(initial)}
    var location by rememberSaveable(initial.id){mutableStateOf(initial.location.ifBlank {store.locations.firstOrNull().orEmpty()})}
    var review by remember {mutableStateOf<ProductGroupingReview?>(null)}
    var selectedMatch by remember {mutableStateOf<ProductGroupingMatch?>(null)}
    var reviewedBody by remember {mutableStateOf("")}
    var busy by remember {mutableStateOf(false)}
    var message by remember {mutableStateOf("")}
    var voice by remember {mutableStateOf(false)}
    var voiceNote by rememberSaveable(initial.id){mutableStateOf("")}
    var butlerOpen by remember{mutableStateOf(false)}
    var previewVersion by remember {mutableIntStateOf(0)}
    var recovery by remember {mutableStateOf<ProductGroupingWrite?>(if(store.cloud.signedIn) store.cloud.pendingProductGrouping() else null)}
    val handedOff=store.cloud.assistant.entries.filter {it.requestId in row.handoffRequests}
    val handoffCompleted=handedOff.any {it.state==AssistantStatus.COMMITTED && it.receipt.isNotBlank() && it.action=="ADD" && it.command.optString("name")==row.name}
    val handoffPending=row.handoffRequests.isNotEmpty() && (handedOff.size<row.handoffRequests.size || handedOff.any {
        it.state in setOf(AssistantStatus.PROCESSING,AssistantStatus.CLARIFICATION,AssistantStatus.PENDING,AssistantStatus.SUBMITTING,AssistantStatus.UNKNOWN,AssistantStatus.CONFLICT)})
    LaunchedEffect(handoffCompleted) {if(handoffCompleted)saved()}
    fun edit(field:String,value:String){
        row=when(field){"name"->row.copy(name=value);"quantity"->row.copy(quantity=value);"specification"->row.copy(specification=value);"expiry"->row.copy(expiry=value);else->row}
        row=row.copy(edited=row.edited+field);change(row);review=null;reviewedBody=""
    }
    val amount=row.quantity.toIntOrNull()
    val valid=row.name.isNotBlank()&&row.name.length<=80&&amount!=null&&amount in 1..10000&&location.isNotBlank()&&
        (row.expiry.isBlank()||runCatching{LocalDate.parse(row.expiry)}.isSuccess)&&row.category!="药品"
    val body=row.json().put("location",location).toString()
    fun item()=StockItem(id=row.itemId,name=row.name.trim(),quantity=amount!!.toDouble(),quantityExact=row.quantity,unit="件",
        category=row.category,location=location,minimum=0.0,expiry=row.expiry,image=image,specification=row.specification,purchasedAt=LocalDate.now().toString())
    LaunchedEffect(body,store.cloud.scopeKey,previewVersion) {
        review=null;reviewedBody=""
        if(valid&&store.cloud.signedIn){delay(400);try {review=store.cloud.reviewProductGrouping(item());selectedMatch=null;reviewedBody=body;message=""}
            catch(cancelled:CancellationException){throw cancelled}catch(_:Exception){message=s.tr("暂时无法核对库存，请稍后重试。", "Could not check inventory. Try again shortly.")}}
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
        Text(s.tr("核对物品后单次确认", "Review this item, then confirm once"))
        if(image.isNotBlank())ScanPhoto(image,Modifier.fillMaxWidth().height(140.dp))
        OutlinedTextField(row.name,{edit("name",it)},label={Text(s.tr("名称", "Name"))},modifier=Modifier.fillMaxWidth().testTag("photo-name"),enabled=!busy&&recovery==null)
        OutlinedTextField(row.quantity,{edit("quantity",it)},label={Text(s.tr("入库件数（待核对）", "Item count — please check"))},modifier=Modifier.fillMaxWidth().testTag("photo-quantity"),enabled=!busy&&recovery==null)
        OutlinedTextField(row.specification,{edit("specification",it)},label={Text(s.tr("每件规格，例如250ml", "Size per item, e.g. 250ml"))},modifier=Modifier.fillMaxWidth().testTag("photo-specification"),enabled=!busy&&recovery==null)
        OutlinedTextField(location,{location=it;row=row.copy(location=it,edited=row.edited+"location");change(row);review=null;reviewedBody=""},label={Text(s.tr("存放位置", "Location"))},modifier=Modifier.fillMaxWidth().testTag("photo-location"),enabled=!busy&&recovery==null)
        ExpiryDateField(
            value = row.expiry,
            onValueChange = { edit("expiry", it) },
            modifier = Modifier.testTag("photo-expiry"),
            enabled = !busy && recovery == null
        )
        if(row.productionDate.isNotBlank())Text(s.tr("生产日期：", "Production date: ")+row.productionDate)
        if(row.dates.isNotEmpty())Text(s.tr("标签日期候选：", "Label date candidates: ")+row.dates.joinToString("、")+s.tr("；请核对其含义后填写。", "; check their meaning before using."))
        if(row.labelUri.isNotBlank())ScanPhoto(row.labelUri,Modifier.fillMaxWidth().height(100.dp))
        FlowRow {TextButton(onClick=label,enabled=!busy&&recovery==null){Text(s.tr("补拍此物品标签", "Photograph this item's label"))};TextButton(onClick={voice=true},enabled=!busy&&recovery==null){Text(s.tr("语音补充", "Add by voice"))}}
        if((voiceNote.isNotBlank() || row.handoffRequests.isNotEmpty()) && store.cloud.signedIn) {
            if(voiceNote.isNotBlank())OutlinedTextField(voiceNote,{voiceNote=it},label={Text(s.tr("语音补充，可修改", "Voice note, editable"))},modifier=Modifier.fillMaxWidth())
            TextButton(onClick={butlerOpen=true}){Text(s.tr("交给管家继续核对", "Continue reviewing with Mew"))}
        }
        if(handoffPending)Text(s.tr("这项已交给管家办理，请先恢复或处理原任务。", "Mew is handling this item. Recover or resolve the original task first."))
        if(row.category!="药品")FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            listOf("食品","日用品","其他").forEach{category->FilterChip(selected=row.category==category,onClick={row=row.copy(category=category,edited=row.edited+"category");change(row);review=null;reviewedBody=""},enabled=!busy&&recovery==null,label={Text(s.label(category))})}
        }
        if(row.category=="药品")Text(s.tr("药品请使用现有受限登记流程，照片只作为待核对资料。", "Use the existing restricted medicine workflow; this photo is only an observation."))
        if(reviewedBody==body&&review!=null){
            Text(s.tr("确认后：新增 ${row.quantity} 件 ${row.name}，放在 $location。", "After confirmation: add ${row.quantity} ${row.name} items in $location."))
            TextButton(onClick={selectedMatch=null},enabled=!busy&&recovery==null){Text((if(selectedMatch==null)"✓ " else "")+s.tr("单独建立商品", "Create separate product"))}
            review!!.candidates.forEach {match->TextButton(onClick={selectedMatch=match},enabled=!busy&&recovery==null){Text((if(selectedMatch==match)"✓ " else "")+s.tr("归入：", "Group with: ")+match.name)}}
        }
        if(message.isNotBlank())Text(message)
        recovery?.let {original ->
            Text(s.tr("上次保存结果尚未核实：", "Previous save needs recovery: ")+original.name)
            Button(onClick={busy=true;scope.launch {try {
                store.cloud.replayGroupedInventory(original);recovery=null
                if(original.itemId==row.itemId) saved() else {message=s.tr("上一项已恢复，请重新核对当前物品。", "Previous item recovered. Review the current item again.");previewVersion++}
            }catch(_:Exception){message=s.tr("仍无法核对上次保存结果，请稍后重试。", "The previous save could not be recovered yet. Try again later.")}
            finally{busy=false}}},enabled=!busy){Text(s.tr("核对上次保存结果", "Recover previous save"))}
        }
        if(store.cloud.signedIn && review==null && recovery==null)TextButton(onClick={previewVersion++},enabled=!busy&&recovery==null){Text(s.tr("重新核对预览", "Refresh preview"))}
        Button(onClick={
            if(busy||handoffPending||handoffCompleted)return@Button
            val snapshot=body;val checked=review;val match=selectedMatch;busy=true
            scope.launch {try {
                if(store.cloud.signedIn){
                    require(reviewedBody==snapshot&&checked!=null)
                    val pending=store.cloud.pendingProductGrouping()
                    if(pending!=null){recovery=pending;return@launch}
                    store.cloud.createGroupedInventory(checked,match)
                } else {store.saveItemSynced(item(),null);check(store.storageError==null)}
                saved()
            }catch(cancelled:CancellationException){throw cancelled}catch(_:Exception){review=null;reviewedBody="";recovery=if(store.cloud.signedIn)store.cloud.pendingProductGrouping() else null;message=s.tr("保存结果需要核对，修改已保留。再次点击前先恢复原请求。", "Check the save result. Your edits are preserved; recover the original request before retrying.")}
            finally{busy=false}}},enabled=!busy&&!handoffPending&&!handoffCompleted&&recovery==null&&valid&&(!store.cloud.signedIn||reviewedBody==body&&review!=null),modifier=Modifier.fillMaxWidth().testTag("photo-confirm")){
            Text(if(busy)s.tr("正在保存…", "Saving…") else s.tr("确认入库", "Confirm and add"))
        }
    }
    if(butlerOpen) androidx.compose.ui.window.Dialog(onDismissRequest={butlerOpen=false},properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false)) {
        fun leaveButler() {
            butlerOpen=false
            val completed=store.cloud.assistant.entries.any {it.requestId in row.handoffRequests && it.state==AssistantStatus.COMMITTED && it.receipt.isNotBlank() && it.action=="ADD" && it.command.optString("name")==row.name}
            if(completed)saved()
        }
        CloudAssistant(store.cloud,showIntro=false,initialDraft=if(row.handoffRequests.isNotEmpty()) "" else s.tr("照片待登记信息：", "Photo details awaiting registration: ")+row.name+" "+row.quantity+s.tr("件", " items")+" "+row.specification+" "+location+"\n"+voiceNote,
            closeAssistant={leaveButler()},onRequestRecorded={id->row=row.copy(handoffRequests=(row.handoffRequests+id).distinct());change(row)},initialSource="photo")
    }
    if(voice)VoiceInputDialog(store.cloud,dismiss={voice=false},result={text->
        if(store.cloud.signedIn){voiceNote=text;message=s.tr("补充文字已保留，可以修改后交给管家继续核对。", "Your note is preserved. Edit it or continue reviewing with Mew.")}
        else {val draft=parseVoice(text).singleOrNull();if(draft!=null&&draft.quantity.isNotBlank())edit("quantity",draft.quantity);store.locations.firstOrNull{text.contains(it)}?.let{location=it}}
    })
}

