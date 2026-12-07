package com.example.teamapp.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.UUID

/** Observations remain editable. IDs identify candidates, never inventory objects. */
internal data class MediaCandidate(
    val id: String = UUID.randomUUID().toString(), val name: String = "", val quantity: String = "",
    val unit: String = "件", val specification: String = "", val category: String = "其他",
    val expiry: String = "", val dates: List<String> = emptyList(), val source: String = "local_ocr",
    val edited: Set<String> = emptySet(), val completed: Boolean = false, val skipped: Boolean = false,
    val itemId: String = UUID.randomUUID().toString(), val location: String = "", val labelUri: String = "",
    val imageUri: String = "", val recognitionCandidateId: String = "",
    val handoffRequests: List<String> = emptyList(), val removed: Boolean = false,
    val productionDate: String = "", val evidence: Map<String,String> = emptyMap()
) {
    fun json() = JSONObject().put("id", id).put("name", name).put("quantity", quantity).put("unit", unit)
        .put("specification", specification).put("category", category).put("expiry", expiry)
        .put("dates", JSONArray(dates)).put("source", source).put("edited", JSONArray(edited.toList()))
        .put("completed", completed).put("skipped", skipped).put("item_id", itemId).put("location",location).put("label_uri",labelUri)
        .put("image_uri",imageUri).put("recognition_candidate_id",recognitionCandidateId).put("handoff_requests",JSONArray(handoffRequests))
        .put("removed",removed).put("production_date",productionDate).put("evidence",JSONObject(evidence))
    companion object {
        fun from(value: JSONObject) = MediaCandidate(value.optString("id", UUID.randomUUID().toString()), value.optString("name"),
            value.optString("quantity"), value.optString("unit", "件"), value.optString("specification"),
            value.optString("category", "其他"), value.optString("expiry"), strings(value.optJSONArray("dates")),
            value.optString("source", "local_ocr"), strings(value.optJSONArray("edited")).toSet(),
            value.optBoolean("completed"), value.optBoolean("skipped"), value.optString("item_id", UUID.randomUUID().toString()),value.optString("location"),value.optString("label_uri"),
            value.optString("image_uri"),value.optString("recognition_candidate_id"),strings(value.optJSONArray("handoff_requests")),value.optBoolean("removed"),
            value.optString("production_date"), value.optJSONObject("evidence")?.let {e->e.keys().asSequence().associateWith {e.optString(it)}}.orEmpty())
        fun fromRecognition(value: JSONObject, photo: String) = MediaCandidate(
            id=value.getString("candidate_id"), name=value.optString("name"), quantity=value.optString("quantity"),
            specification=value.optString("specification"), expiry=value.optString("expiry"),
            category=when(value.optString("category")){"food"->"食品";"household"->"日用品";"medicine"->"药品";else->"其他"},
            dates=strings(value.optJSONArray("date_candidates")), source="cloud_vision", imageUri=photo,
            recognitionCandidateId=value.getString("candidate_id"), productionDate=value.optString("production_date"),
            evidence=value.optJSONObject("evidence")?.let {e->e.keys().asSequence().associateWith {e.optString(it)}}.orEmpty())
        private fun strings(a: JSONArray?) = if(a == null) emptyList() else (0 until a.length()).map { a.getString(it) }
    }
}

internal object MediaMerge {
    private fun field(old:MediaCandidate, incoming:MediaCandidate, key:String, current:String, proposed:String):String {
        if(key in old.edited || proposed.isBlank())return current
        return if(current.isBlank() || incoming.source=="cloud_vision" && old.source in setOf("local_ocr","cloud_vision") && !old.completed && !old.skipped)proposed else current
    }
    /** Re-recognition is an additive proposal; explicit user edits always win. */
    fun supplement(old: MediaCandidate, incoming: MediaCandidate): MediaCandidate = old.copy(
        name = field(old,incoming,"name",old.name,incoming.name),
        quantity = field(old,incoming,"quantity",old.quantity,incoming.quantity),
        specification = field(old,incoming,"specification",old.specification,incoming.specification),
        expiry = field(old,incoming,"expiry",old.expiry,incoming.expiry),
        category = field(old,incoming,"category",old.category.takeUnless {it=="其他"}.orEmpty(),incoming.category.takeUnless {it=="其他"}.orEmpty()).ifBlank {"其他"},
        dates = (old.dates + incoming.dates).distinct(),
        productionDate = field(old,incoming,"production_date",old.productionDate,incoming.productionDate),
        evidence = old.evidence + incoming.evidence)

    /** Match only an unambiguous observation from the same photo; never merge physical counts. */
    fun reconcile(existing: List<MediaCandidate>, incoming: List<MediaCandidate>): List<MediaCandidate> {
        val replacesOcr=incoming.any {it.source=="cloud_vision"}
        val result=existing.filterNot {old -> replacesOcr && incoming.size>1 && old.source=="local_ocr" &&
            incoming.any {it.imageUri==old.imageUri} && old.edited.isEmpty() && !old.completed && !old.skipped ||
            incoming.isNotEmpty() && old.name.isBlank() && old.quantity.isBlank() &&
            old.specification.isBlank() && old.dates.isEmpty() && old.edited.isEmpty() && !old.completed && !old.skipped &&
            incoming.any {old.imageUri.isBlank() || it.imageUri==old.imageUri} }.toMutableList()
        val originalIds=result.map {it.id}.toSet()
        val used=mutableSetOf<String>()
        incoming.forEach { proposal ->
            val matches=result.filter { old -> old.id in originalIds && old.id !in used &&
                (old.imageUri.isBlank() || old.imageUri==proposal.imageUri) &&
                (old.dates.isEmpty() || proposal.dates.isEmpty() || old.dates.any {it in proposal.dates}) &&
                (old.recognitionCandidateId==proposal.recognitionCandidateId && proposal.recognitionCandidateId.isNotBlank() ||
                    old.name.trim().equals(proposal.name.trim(),true) &&
                    (old.specification.isBlank() || proposal.specification.isBlank() || old.specification==proposal.specification)) }
            val old=matches.singleOrNull() ?: result.filter { candidate ->
                candidate.id in originalIds && candidate.id !in used && incoming.size==1 &&
                    (candidate.name.isBlank() || candidate.source in setOf("local_ocr","cloud_vision") && proposal.source=="cloud_vision") && !candidate.completed && !candidate.skipped &&
                    (candidate.imageUri.isBlank() || candidate.imageUri==proposal.imageUri)
            }.singleOrNull()
            if(old==null)result.add(proposal)
            else {
                used.add(old.id)
                result[result.indexOf(old)]=supplement(old,proposal).copy(
                    recognitionCandidateId=proposal.recognitionCandidateId,source=proposal.source,
                    imageUri=old.imageUri.ifBlank {proposal.imageUri})
            }
        }
        return result
    }
}

/** Reuse only unambiguous household preferences; never copy old counts or expiry. */
internal fun MediaCandidate.withHouseholdDefaults(stock:List<StockItem>, locations:List<String>):MediaCandidate {
    val matches=stock.filter {it.activeBatch && it.name.trim().equals(name.trim(),true) &&
        (specification.isBlank() || it.specification.isBlank() || specification==it.specification)}
    val previousLocation=matches.map {it.location.trim()}.filter {it.isNotBlank()}.distinct().singleOrNull()
    val previousCategory=matches.map {it.category}.distinct().singleOrNull()
    return copy(location=if("location" in edited)location else location.ifBlank {previousLocation ?: locations.firstOrNull().orEmpty()},
        category=if("category" !in edited && category=="其他")previousCategory ?: category else category)
}

internal class MediaDrafts(context: Context, scope: String) {
    private val prefs = context.getSharedPreferences("mewstow_media_drafts_v1", Context.MODE_PRIVATE)
    private val key = MessageDigest.getInstance("SHA-256").digest(scope.toByteArray()).joinToString("") { "%02x".format(it) }
    fun load(): JSONObject = runCatching { JSONObject(prefs.getString(key, "{}")!!) }.getOrElse { JSONObject() }
    fun save(value: JSONObject) { check(prefs.edit().putString(key,value.toString()).commit()) }
    fun clear() { prefs.edit().remove(key).apply() }
    fun consent(): Boolean = prefs.getBoolean("$key|cloud_consent",false)
    fun hasConsentChoice(): Boolean = prefs.contains("$key|cloud_consent")
    fun consent(value: Boolean) { prefs.edit().putBoolean("$key|cloud_consent",value).apply() }
}

internal suspend fun adjustedPhoto(context: Context, uri: String, rotation: Int = 0,
    left: Float = 0f, top: Float = 0f, right: Float = 1f, bottom: Float = 1f): String = withContext(Dispatchers.IO) {
    val bitmap = requireNotNull(loadPhotoBitmap(context,uri))
    val rotated = if(rotation%360==0) bitmap else Bitmap.createBitmap(bitmap,0,0,bitmap.width,bitmap.height,
        Matrix().apply { postRotate(rotation.toFloat()) },true)
    val x = (left.coerceIn(0f,.95f)*rotated.width).toInt()
    val y = (top.coerceIn(0f,.95f)*rotated.height).toInt()
    val w = ((right.coerceIn(left+.02f,1f)*rotated.width).toInt()-x).coerceIn(1,rotated.width-x)
    val h = ((bottom.coerceIn(top+.02f,1f)*rotated.height).toInt()-y).coerceIn(1,rotated.height-y)
    val cropped = Bitmap.createBitmap(rotated,x,y,w,h)
    val file = File.createTempFile("adjusted_", ".jpg",photoDirectory(context))
    file.outputStream().use { check(cropped.compress(Bitmap.CompressFormat.JPEG,90,it)) }
    photoUri(context,file).toString()
}

internal suspend fun uploadPhotoFile(context: Context, uri: String): File = withContext(Dispatchers.IO) {
    val bitmap = requireNotNull(loadPhotoBitmap(context,uri))
    File.createTempFile("media_upload_", ".jpg",context.cacheDir).also { file ->
        file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG,88,it)) }
    }
}

internal suspend fun CloudStore.mediaUpload(requestId: String, file: File, kind: String, purpose: String,
    expectedScope: String, language: String = "auto", progress: (JSONObject) -> Unit = {}): JSONObject {
    val expected = expectedScope
    return householdRequest(expected) { api, home ->
        val base = "/api/v1/households/$home/recognitions"
        // Recover first. A timeout never blindly repeats a paid recognition call.
        val recovered = try { api.request("GET","$base/by-request/$requestId") }
            catch(failure: CloudFailure) { if(failure.status == 404) null else throw failure }
        var result = recovered ?: api.uploadRecognition("$base?request_id=$requestId&kind=$kind&purpose=$purpose&locale=$assistantLocale&language=$language&consent=true", file,
            if(kind=="image") "image/jpeg" else "audio/wav")
        progress(result)
        repeat(35) {
            if(result.optString("status") !in setOf("queued","running")) return@householdRequest result
            delay(800)
            result = api.request("GET","$base/${result.getString("id")}")
            progress(result)
        }
        result
    }
}

internal suspend fun CloudStore.cancelMedia(id: String, revision: Int) = householdRequest(scopeKey) { api, home ->
    api.request("POST","/api/v1/households/$home/recognitions/$id/cancel",JSONObject().put("expected_revision",revision))
}

internal suspend fun CloudStore.recoverMedia(requestId:String):JSONObject = householdRequest(scopeKey) {api,home->
    var value=api.request("GET","/api/v1/households/$home/recognitions/by-request/$requestId")
    repeat(35){
        if(value.optString("status") !in setOf("queued","running"))return@householdRequest value
        delay(800)
        value=api.request("GET","/api/v1/households/$home/recognitions/${value.getString("id")}")
    }
    value
}
