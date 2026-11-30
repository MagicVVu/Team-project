package com.example.teamapp

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class P2AssistantTest {
    @Test fun aFullPreviewIsRequiredAndEditingInvalidatesIt() = runBlocking {
        val fixture = ResultsFixture()
        fixture.remote.inlineConfirmation = true
        val store = fixture.store()
        store.connectAndRecover()
        val id = store.activeRequestId
        store.confirm(id)
        assertTrue(fixture.remote.commits.isEmpty())
        store.validateDraft(id)
        assertTrue(store.activeEntry!!.checkedPreview.isNotBlank())
        store.edit(id, "quantity", "3")
        assertTrue(store.activeEntry!!.checkedPreview.isBlank())
        store.confirm(id)
        assertTrue(fixture.remote.commits.isEmpty())
        store.validateDraft(id)
        store.confirm(id)
        store.confirm(id)
        assertEquals(1, fixture.remote.commits.size)
    }
}
