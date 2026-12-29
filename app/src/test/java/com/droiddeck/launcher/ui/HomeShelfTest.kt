package com.droiddeck.launcher.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.droiddeck.launcher.frontend.SteamFeatured
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w960dp-h600dp-land")
class HomeShelfTest {
    @get:Rule val compose = createRobolectricComposeRule()

    @After fun clear() {
        SteamFeatured.games = emptyList()
        com.droiddeck.launcher.frontend.SteamNews.posts = emptyList()
    }

    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
    @Test fun `both tabs are as tall`() {
        samplePosts()
        SteamFeatured.games = listOf(SteamFeatured.Game(1, "One", ""), SteamFeatured.Game(2, "Two", ""))
        lateinit var shelf: HomeShelfState
        compose.setContent {
            DroidDeckTheme {
                shelf = rememberHomeShelf()
                Column { HomeShelf(shelf, sampleGames, 160.dp, PaddingValues(0.dp), RowSnap(0f, 1f), null, Modifier.testTag("shelf")) {} }
            }
        }
        fun height(tab: ShelfTab): Int {
            compose.runOnIdle { shelf.tab = tab }
            compose.waitForIdle()
            return compose.onNodeWithTag("shelf").fetchSemanticsNode().size.height
        }
        assertEquals(height(ShelfTab.NEWS), height(ShelfTab.RECOMMENDED))
    }
}
