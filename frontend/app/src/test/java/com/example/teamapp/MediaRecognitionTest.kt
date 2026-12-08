package com.example.teamapp

import com.example.teamapp.data.*
import org.junit.Assert.*
import org.junit.Test
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.example.teamapp.ui.insertVoiceText

class MediaRecognitionTest {
    @Test fun cloudCorrectsOcrGuessWithoutCreatingDuplicateItem() {
        val old=MediaCandidate(name="Nutrition",quantity="",imageUri="photo-A")
        val incoming=MediaCandidate(name="牛奶",quantity="1",specification="250ml",category="食品",expiry="2026-12-20",imageUri="photo-A",source="cloud_vision")
        val result=MediaMerge.reconcile(listOf(old),listOf(incoming)).single()
        assertEquals(old.id,result.id);assertEquals("牛奶",result.name);assertEquals("1",result.quantity)
        assertEquals("250ml",result.specification);assertEquals("2026-12-20",result.expiry)
    }
    @Test fun multiObjectVisionReplacesOneUneditedOcrFragment() {
        val old=MediaCandidate(name="Fresh",imageUri="photo-A")
        val rows=listOf("苹果","牛奶").map {MediaCandidate(name=it,quantity="1",source="cloud_vision",imageUri="photo-A")}
        assertEquals(listOf("苹果","牛奶"),MediaMerge.reconcile(listOf(old),rows).map {it.name})
    }
    @Test fun recognitionCorrectsOnlyTheCurrentPhotoInAMultiPhotoDraft() {
        val first=MediaCandidate(name="Apple",quantity="1",imageUri="photo-A",source="cloud_vision")
        val second=MediaCandidate(name="Nutrition",imageUri="photo-B",edited=setOf("quantity"),quantity="2")
        val incoming=MediaCandidate(name="Milk",quantity="1",source="cloud_vision",imageUri="photo-B")
        val result=MediaMerge.reconcile(listOf(first,second),listOf(incoming))
        assertEquals(2,result.size);assertEquals(first,result[0])
        assertEquals(second.id,result[1].id);assertEquals("Milk",result[1].name);assertEquals("2",result[1].quantity)
    }
    @Test fun historyFillsPreferencesButNeverCopiesOldCountsOrExpiry() {
        val stock=StockItem(name="Milk",quantity=5.0,unit="件",location="冰箱",expiry="2026-12-01",specification="250ml")
        val value=MediaCandidate(name="Milk",quantity="1").withHouseholdDefaults(listOf(stock),listOf("厨房"))
        assertEquals("冰箱",value.location);assertEquals("",value.specification)
        assertEquals("1",value.quantity);assertEquals("",value.expiry)
        val edited=value.copy(location="柜子",specification="",edited=setOf("location","specification"))
            .withHouseholdDefaults(listOf(stock),listOf("厨房"))
        assertEquals("柜子",edited.location);assertEquals("",edited.specification)
    }
    @Test fun voiceSupplementPreservesPhotoDetailsAndNegation() {
        val before="照片中的待核对信息：牛奶，建议3盒"
        val result=insertVoiceText(TextFieldValue(before,TextRange(before.length)),"不是三盒，是两盒。不要买鸡蛋。")
        assertEquals(before+"\n不是三盒，是两盒。不要买鸡蛋。",result.text)
        assertEquals(result.text.length,result.selection.end)
    }
    @Test fun dictationReplacesOnlySelectedText() {
        val result=insertVoiceText(TextFieldValue("照片：牛奶 三盒 冰箱",TextRange(6,8)),"两盒")
        assertEquals("照片：牛奶 两盒 冰箱",result.text)
    }
    @Test fun repeatedCloudResultDoesNotDuplicateEditedCandidateOrForgetPhoto() {
        val old=MediaCandidate(name="Milk",quantity="2",specification="250ml",imageUri="photo-A",edited=setOf("quantity"))
        val incoming=MediaCandidate(name="Milk",quantity="3",specification="250ml",imageUri="photo-A",source="cloud_vision",recognitionCandidateId="server-first")
        val first=MediaMerge.reconcile(listOf(old),listOf(incoming))
        val again=MediaMerge.reconcile(first,listOf(incoming.copy(recognitionCandidateId="server-second")))
        assertEquals(1,again.size);assertEquals("2",again.single().quantity)
        assertEquals(old.id,again.single().id);assertEquals(old.itemId,again.single().itemId)
        assertEquals("server-second",again.single().recognitionCandidateId);assertEquals("photo-A",again.single().imageUri)
    }
    @Test fun sameNamedPhysicalItemsFromDifferentPhotosRemainSeparate() {
        val old=MediaCandidate(name="Milk",quantity="1",imageUri="photo-A",completed=true)
        val fresh=MediaCandidate(name="Milk",quantity="1",imageUri="photo-B",recognitionCandidateId="server-new")
        val rows=MediaMerge.reconcile(listOf(old),listOf(fresh))
        assertEquals(2,rows.size);assertTrue(rows.first().completed);assertFalse(rows.last().completed)
        assertEquals("photo-A",rows.first().imageUri);assertEquals("photo-B",rows.last().imageUri)
    }
    @Test fun ambiguousSameNameCandidatesAreNotSilentlyCollapsed() {
        val rows=MediaMerge.reconcile(listOf(MediaCandidate(name="Milk",imageUri="photo-A"),MediaCandidate(name="Milk",imageUri="photo-A")),
            listOf(MediaCandidate(name="Milk",imageUri="photo-A",recognitionCandidateId="new")))
        assertEquals(3,rows.size)
    }
    @Test fun twoNewSameNamedCandidatesStayDistinctAndEmptyPlaceholderDisappears() {
        val a=MediaCandidate(name="Milk",imageUri="photo-A",recognitionCandidateId="a")
        val b=MediaCandidate(name="Milk",imageUri="photo-A",recognitionCandidateId="b",dates=listOf("2026-12-20"))
        val rows=MediaMerge.reconcile(listOf(MediaCandidate(imageUri="photo-A")),listOf(a,b))
        assertEquals(2,rows.size);assertEquals(listOf("a","b"),rows.map {it.recognitionCandidateId})
    }
    @Test fun removedFalsePositiveDoesNotReappearOnRepeatedRecognition() {
        val old=MediaCandidate(name="Milk",imageUri="photo-A",recognitionCandidateId="a",removed=true,skipped=true)
        val rows=MediaMerge.reconcile(listOf(old),listOf(old.copy(id="fresh",removed=false,skipped=false,recognitionCandidateId="b")))
        assertEquals(1,rows.size);assertTrue(rows.single().removed);assertTrue(rows.single().skipped)
    }
    @Test fun userCorrectionsAndCompletedIdentitySurviveReRecognition() {
        val original=MediaCandidate(name="My milk",quantity="2",expiry="2026-12-20",edited=setOf("name","quantity","expiry"),completed=true)
        val incoming=MediaCandidate(name="Milk",quantity="5",expiry="2026-12-30",specification="250ml",dates=listOf("2026-12-30"))
        val merged=MediaMerge.supplement(original,incoming)
        assertEquals("My milk",merged.name);assertEquals("2",merged.quantity);assertEquals("2026-12-20",merged.expiry)
        assertEquals("250ml",merged.specification);assertEquals(original.itemId,merged.itemId);assertTrue(merged.completed)
    }
    @Test fun explicitBlankIsNotRefilledByCloudCandidate() {
        val original=MediaCandidate(name="Apple",expiry="",edited=setOf("expiry"))
        assertEquals("",MediaMerge.supplement(original,MediaCandidate(expiry="2026-12-30")).expiry)
    }
    @Test fun englishObservedProductDoesNotRequireKnownChineseDictionary() {
        val draft=PhotoDraftParser.parse(listOf(PhotoTextLine("Nutrition information",10),PhotoTextLine("Organic Whole Milk",30),PhotoTextLine("Net content 250ml",10)))
        assertEquals("Organic Whole Milk",draft.name);assertEquals("250ml",draft.specification);assertEquals("",draft.expiry)
    }
    @Test fun productionDateDoesNotBecomeExpiryWhenNameIsEnglish() {
        val draft=PhotoDraftParser.parse(listOf(PhotoTextLine("Oat Milk",30),PhotoTextLine("MFG 2026-12-01",10)))
        assertEquals("Oat Milk",draft.name);assertEquals("",draft.expiry)
    }
    @Test fun releaseNumberDoesNotReplaceExecutionProtocolCompatibility() {
        listOf("0.9.0","1.5.0","1.5.1","1.5.2","1.5.3","1.5.4","2.0.0-rc.1", "").forEach {
            TargetPolicy.health(false,"magicvvu-backend",it,false)
        }
        TargetPolicy.capabilities("draft-execution-1","business_backend")
        assertTrue(runCatching{TargetPolicy.health(false,"other-backend","1.5.3",false)}.isFailure)
        assertTrue(runCatching{TargetPolicy.capabilities("unsupported","business_backend")}.isFailure)
    }
}
