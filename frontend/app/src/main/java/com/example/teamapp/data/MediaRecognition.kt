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
    val handoffRequests: List<String> = emptyList(), val removed: Boolean = false
) {
    fun json() = JSONObject().put("id", id).put("name", name).put("quantity", quantity).put("unit", unit)
        .put("specification", specification).put("category", category).put("expiry", expiry)
        .put("dates", JSONArray(dates)).put("source", source).put("edited", JSONArray(edited.toList()))
        .put("completed", completed).put("skipped", skipped).put("item_id", itemId).put("location",location).put("label_uri",labelUri)
        .put("image_uri",imageUri).put("recognition_candidate_id",recognitionCandidateId).put("handoff_requests",JSONArray(handoffRequests))
        .put("removed",removed)
    companion object {
        fun from(value: JSONObject) = MediaCandidate(value.optString("id", UUID.randomUUID().toString()), value.optString("name"),
            value.optString("quantity"), value.optString("unit", "件"), value.optString("specification"),
            value.optString("category", "其他"), value.optString("expiry"), strings(value.optJSONArray("dates")),
            value.optString("source", "local_ocr"), strings(value.optJSONArray("edited")).toSet(),
            value.optBoolean("completed"), value.optBoolean("skipped"), value.optString("item_id", UUID.randomUUID().toString()),value.optString("location"),value.optString("label_uri"),
            value.optString("image_uri"),value.optString("recognition_candidate_id"),strings(value.optJSONArray("handoff_requests")),value.optBoolean("removed"))
        private fun strings(a: JSONArray?) = if(a == null) emptyList() else (0 until a.length()).map { a.getString(it) }
    }
}

internal object MediaMerge {
    /** Re-recognition is an additive proposal; explicit user edits always win. */
    fun supplement(old: MediaCandidate, incoming: MediaCandidate): MediaCandidate = old.copy(
        name = if("name" in old.edited || old.name.isNotBlank()) old.name else incoming.name,
        quantity = if("quantity" in old.edited || old.quantity.isNotBlank()) old.quantity else incoming.quantity,
        specification = if("specification" in old.edited || old.specification.isNotBlank()) old.specification else incoming.specification,
        expiry = if("expiry" in old.edited || old.expiry.isNotBlank()) old.expiry else incoming.expiry,
        category = if("category" in old.edited || old.category != "其他") old.category else incoming.category,
        dates = (old.dates + incoming.dates).distinct())

    /** Match only an unambiguous observation from the same photo; never merge physical counts. */
    fun reconcile(existing: List<MediaCandidate>, incoming: List<MediaCandidate>): List<MediaCandidate> {
        val result=existing.filterNot {old -> incoming.isNotEmpty() && old.name.isBlank() && old.quantity.isBlank() &&
            old.specification.isBlank() && old.dates.isEmpty() && old.edited.isEmpty() && !old.completed && !old.skipped }.toMutableList()
        val originalIds=result.map {it.id}.toSet()
        val used=mutableSetOf<String>()
        incoming.forEach { proposal ->
            val matches=result.filter { old -> old.id in originalIds && old.id !in used &&
                (old.imageUri.isBlank() || old.imageUri==proposal.imageUri) &&
                (old.dates.isEmpty() || proposal.dates.isEmpty() || old.dates.any {it in proposal.dates}) &&
                (old.recognitionCandidateId==proposal.recognitionCandidateId && proposal.recognitionCandidateId.isNotBlank() ||
                    old.name.trim().equals(proposal.name.trim(),true) &&
                    (old.specification.isBlank() || proposal.specification.isBlank() || old.specification==proposal.specification)) }
            val old=matches.singleOrNull() ?: result.singleOrNull()?.takeIf { candidate ->
                incoming.size==1 && candidate.name.isBlank() && !candidate.completed && !candidate.skipped &&
                    (candidate.imageUri.isBlank() || candidate.imageUri==proposal.imageUri)
            }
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

internal class MediaDrafts(context: Context, scope: String) {
    private val prefs = context.getSharedPreferences("mewstow_media_drafts_v1", Context.MODE_PRIVATE)
    private val key = MessageDigest.getInstance("SHA-256").digest(scope.toByteArray()).joinToString("") { "%02x".format(it) }
    fun load(): JSONObject = runCatching { JSONObject(prefs.getString(key, "{}")!!) }.getOrElse { JSONObject() }
    fun save(value: JSONObject) { check(prefs.edit().putString(key,value.toString()).commit()) }
    fun clear() { prefs.edit().remove(key).apply() }
    fun consent(): Boolean = prefs.getBoolean("$key|cloud_consent",false)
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
