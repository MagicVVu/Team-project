package com.example.teamapp

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.teamapp.data.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** JSONObject is Android runtime code; this contract must run on a device. */
@RunWith(AndroidJUnit4::class)
class MediaRecognitionContractTest {
    @Test fun extractionFieldsSurvivePersistenceAndUserDateClearWins() {
        val value=JSONObject().put("candidate_id","candidate").put("name","Milk").put("quantity","1")
            .put("expiry","2026-12-20").put("production_date","2026-12-01").put("category","food")
            .put("evidence",JSONObject().put("expiry","EXP 2026-12-20"))
        val candidate=MediaCandidate.from(MediaCandidate.fromRecognition(value,"photo-A").json())
        assertEquals("2026-12-20",candidate.expiry);assertEquals("2026-12-01",candidate.productionDate)
        assertEquals("EXP 2026-12-20",candidate.evidence["expiry"])
        assertEquals("",MediaMerge.supplement(candidate.copy(expiry="",edited=setOf("expiry")),candidate).expiry)
    }
}
