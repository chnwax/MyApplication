package com.example.animelist

import android.view.ContextThemeWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OpinionNoteDialogTest {

    @Test
    fun createsTextFieldWithoutLayoutParamsCrash() {
        val targetContext = InstrumentationRegistry.getInstrumentation().targetContext
        val themedContext = ContextThemeWrapper(targetContext, R.style.Theme_AnimeApp)
        val item = AnimeItem(
            title = "Death Note",
            position = 1,
            listType = ListType.GENERAL,
            opinionNote = "Testowe wyjaśnienie",
        )

        val content = OpinionNoteDialog.createContent(themedContext, item)

        assertNotNull(content.input.parent)
        assertNotNull(content.field.editText)
    }
}
