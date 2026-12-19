package com.whitedns.whiteaesther.ui

import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.platform.app.InstrumentationRegistry
import com.whitedns.whiteaesther.R
import com.whitedns.whiteaesther.data.AetherProfile
import com.whitedns.whiteaesther.data.AetherProfileEntry
import com.whitedns.whiteaesther.data.AetherProfileImport
import com.whitedns.whiteaesther.data.AetherProfileLibrary
import com.whitedns.whiteaesther.data.AppSettings
import com.whitedns.whiteaesther.ui.theme.WhiteAestherTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AetherProfilesScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test fun firstSelectedRowContainsItsMenuInsideTheCard() {
        val profile = requireNotNull(AetherProfile.parse("aether://auto?protocol=masque&transport=h2#Example"))
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        var picks = 0
        compose.setContent {
            WhiteAestherTheme {
                AetherProfilesScreen(
                    settings = AppSettings(aetherProfile = profile),
                    library = AetherProfileLibrary(entries = listOf(AetherProfileEntry(profile, false))),
                    regions = emptyList(),
                    onImport = { AetherProfileImport(emptyList(), 0) },
                    onSelect = { picks++ },
                    onChange = {},
                    onBack = {},
                )
            }
        }
        val row = compose.onNodeWithTag("aether-profile-0", useUnmergedTree = true).performScrollTo()
        val card = compose.onNodeWithTag("aether-profile-list", useUnmergedTree = true)
        val menu = compose.onNodeWithContentDescription(
            context.getString(R.string.aether_profile_actions, profile.name), useUnmergedTree = true,
        )
        val cardBounds = card.fetchSemanticsNode().boundsInRoot
        val rowBounds = row.fetchSemanticsNode().boundsInRoot
        val menuBounds = menu.fetchSemanticsNode().boundsInRoot
        assertTrue(rowBounds.left > cardBounds.left && rowBounds.right < cardBounds.right)
        assertTrue(rowBounds.top > cardBounds.top && rowBounds.bottom < cardBounds.bottom)
        assertTrue(menuBounds.left >= rowBounds.left && menuBounds.right <= rowBounds.right)
        menu.performTouchInput { click() }
        compose.onNodeWithText(context.getString(R.string.aether_profile_edit)).assertExists()
        compose.runOnIdle { assertEquals(0, picks) }
    }
}
