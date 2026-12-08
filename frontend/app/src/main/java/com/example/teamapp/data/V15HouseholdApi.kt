package com.example.teamapp.data

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.time.Instant
import java.util.UUID

internal data class V15Capabilities(
    val advice: Boolean = false,
    val reminders: Boolean = false,
    val procurement: Boolean = false
) {
    companion object {
        fun fromJson(json: JSONObject) = V15Capabilities(
            json.optBoolean("v15_advice"), json.optBoolean("v15_reminders"), json.optBoolean("v15_procurement")
        )
    }
}

internal data class V15Reminder(
    val id: String,
    val batchId: String,
    val name: String,
    val kind: String,
    val reason: String,
    val status: String,
    val createdAt: String,
    val priority: Int
) {
    companion object {
        fun fromJson(json: JSONObject) = V15Reminder(
            json.getString("id"), json.stringOrEmpty("batch_id"), json.getString("name"),
            json.getString("kind"), json.getString("reason"), json.getString("status"),
            json.getString("created_at"), json.getInt("priority")
        )
    }
}

internal data class V15ReminderPage(val items: List<V15Reminder>, val nextCursor: String) {
    companion object {
        fun fromJson(json: JSONObject) = V15ReminderPage(
            json.getJSONArray("items").objects().map(V15Reminder::fromJson), json.stringOrEmpty("next_cursor")
        )
    }
}

internal data class V15ReminderDay(val items: List<V15Reminder>, val total: Int, val unread: Int) {
    companion object {
        fun fromJson(json: JSONObject): V15ReminderDay {
            val items = json.getJSONArray("items").objects().map(V15Reminder::fromJson)
            return V15ReminderDay(items, json.optJSONObject("summary")?.optInt("total") ?: items.size,
                items.count { it.status == "unread" })
        }
    }
}

internal data class V15ReminderPreferences(
    val enabled: Boolean,
    val expiry: Boolean,
    val lowStock: Boolean,
    val missingInformation: Boolean,
    val expiryDays: Int,
    val quietStart: String,
    val quietEnd: String,
    val dailyLimit: Int,
    val version: Int
) {
    fun toJson() = JSONObject()
        .put("enabled", enabled).put("expiry", expiry).put("low_stock", lowStock)
        .put("missing_information", missingInformation).put("expiry_days", expiryDays)
        .put("quiet_start", quietStart).put("quiet_end", quietEnd).put("daily_limit", dailyLimit)
        .put("version", version)

    companion object {
        fun fromJson(json: JSONObject) = V15ReminderPreferences(
            json.getBoolean("enabled"), json.getBoolean("expiry"), json.getBoolean("low_stock"),
            json.getBoolean("missing_information"), json.getInt("expiry_days"),
            json.getString("quiet_start"), json.getString("quiet_end"), json.getInt("daily_limit"),
            json.getInt("version")
        )
    }
}

internal data class V15PurchaseSuggestion(
    val id: String,
    val name: String,
    val status: String,
    val reasons: List<String>,
    val basis: String,
    val stock: String,
    val stockUnit: String,
    val pending: String,
    val target: String,
    val suggested: String,
    val orderUnit: String,
    val checkedAt: String,
    val packSize: String,
    val usableStock: String = ""
) {
    val ready get() = status == "suggested" && basis.isNotBlank() &&
        suggested.toBigDecimalOrNull()?.signum() == 1 && orderUnit.isNotBlank()

    companion object {
        fun fromJson(json: JSONObject) = V15PurchaseSuggestion(
            json.getString("product_id"), json.getString("name"), json.getString("status"),
            json.v15Strings("reason_codes"), json.stringOrEmpty("basis_version"),
            json.stringOrEmpty("stock_quantity"), json.stringOrEmpty("stock_unit"),
            json.stringOrEmpty("pending_quantity"), json.stringOrEmpty("target_quantity"),
            json.stringOrEmpty("suggested_quantity"), json.stringOrEmpty("order_unit"),
            json.stringOrEmpty("checked_at"), json.stringOrEmpty("pack_size"), json.stringOrEmpty("usable_quantity")
        )
    }
}

internal data class V15PurchasePage(val items: List<V15PurchaseSuggestion>, val nextOffset: Int?)

internal fun JSONObject.v15Strings(key: String): List<String> =
    optJSONArray(key)?.let { values -> (0 until values.length()).mapNotNull { values.opt(it) as? String } }.orEmpty()

internal class V15HouseholdApi(private val cloud: CloudStore) {
    private data class Negotiated(val scope: String, val accountToken: String, val flags: V15Capabilities)
    private var negotiated by mutableStateOf<Negotiated?>(null)
    val flags get() = negotiated?.takeIf {
        it.scope == cloud.scopeKey && it.accountToken == cloud.account?.token && !cloud.expired
    }?.flags ?: V15Capabilities()

    suspend fun discover(scope: String) {
        val token = requireNotNull(cloud.account).token
        val found = cloud.householdRequest(scope) { api, home ->
            V15Capabilities.fromJson(api.householdCapabilities(home))
        }
        if (scope == cloud.scopeKey && token == cloud.account?.token) negotiated = Negotiated(scope, token, found)
    }

    suspend fun knowledge(scope: String, batchId: String) = cloud.householdRequest(scope) { api, home ->
        val id = UUID.fromString(batchId).toString()
        api.request("GET", "/api/v1/households/$home/inventory-items/$id/knowledge-evidence")
            .also { require(it.getString("object_id") == id) }
    }

    suspend fun today(scope: String) = cloud.householdRequest(scope) { api, home ->
        V15ReminderDay.fromJson(api.request("GET", "/api/v1/households/$home/reminders/today"))
    }

    suspend fun reminders(scope: String, cursor: String = "", limit: Int = 20) = cloud.householdRequest(scope) { api, home ->
        val suffix = if (cursor.isBlank()) "" else "&cursor=${Uri.encode(cursor)}"
        V15ReminderPage.fromJson(api.request("GET", "/api/v1/households/$home/reminders?limit=$limit$suffix"))
    }

    suspend fun changeReminder(scope: String, id: String, body: JSONObject) = cloud.householdRequest(scope) { api, home ->
        val reminder = UUID.fromString(id)
        V15Reminder.fromJson(api.request("PATCH", "/api/v1/households/$home/reminders/$reminder", body))
            .also { require(it.id == reminder.toString()) }
    }

    suspend fun reminderPreferences(scope: String) = cloud.householdRequest(scope) { api, home ->
        V15ReminderPreferences.fromJson(api.request("GET", "/api/v1/households/$home/reminders/preferences"))
    }

    suspend fun saveReminderPreferences(scope: String, preferences: V15ReminderPreferences) =
        cloud.householdRequest(scope) { api, home ->
            V15ReminderPreferences.fromJson(api.request("PUT", "/api/v1/households/$home/reminders/preferences", preferences.toJson()))
        }

    suspend fun recommendations(scope: String, productId: String, offset: Int = 0) = cloud.householdRequest(scope) { api, home ->
        require(offset >= 0)
        val filter = productId.takeIf { it.isNotBlank() }?.let { "&product_id=${UUID.fromString(it)}" }.orEmpty()
        val page = api.request("GET", "/api/v1/households/$home/purchase-suggestions?limit=30&offset=$offset$filter")
        val next = page.optInt("next_offset", -1).takeIf { it > offset }
        V15PurchasePage(page.getJSONArray("items").objects().map(V15PurchaseSuggestion::fromJson), next)
    }
}

internal fun reminderChange(action: String, until: Instant? = null) = JSONObject()
    .put("action", action).put("request_id", UUID.randomUUID().toString())
    .apply { if (until != null) put("until", until.toString()) }
