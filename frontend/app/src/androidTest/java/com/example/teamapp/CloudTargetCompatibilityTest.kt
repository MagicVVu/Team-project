package com.example.teamapp

import com.example.teamapp.data.CloudApi
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.UUID

class CloudTargetCompatibilityTest {
    @Test fun executionCompatibilityDoesNotDependOnServerRelease() = runBlocking {
        for (release in listOf("0.9.0", "1.5.2", "2.0.0-rc.1", null)) {
            val api = object : CloudApi(BuildConfig.CLOUD_API_URL, UUID.randomUUID().toString()) {
                override suspend fun request(method: String, path: String, body: JSONObject?): JSONObject {
                    assertEquals("GET", method)
                    return when (path) {
                        "/api/v1/health" -> JSONObject()
                            .put("service", "magicvvu-backend")
                            .put("isolated_test", BuildConfig.CLOUD_EXPECT_ISOLATED)
                            .put("version", release)
                        "/api/v1/agent/execution-capabilities" -> JSONObject()
                            .put("protocol_version", "draft-execution-1")
                            .put("owner", "business_backend")
                        else -> error("Unexpected request: $path")
                    }
                }
            }
            assertEquals("draft-execution-1", api.verifiedCapabilities().getString("protocol_version"))
        }
    }
}
