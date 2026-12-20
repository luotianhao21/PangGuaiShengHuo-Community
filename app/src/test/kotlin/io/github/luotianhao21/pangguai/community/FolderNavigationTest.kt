package io.github.luotianhao21.pangguai.community

import io.github.luotianhao21.pangguai.community.app.navigate
import io.github.luotianhao21.pangguai.community.ui.model.PangGuaiRoute
import io.github.luotianhao21.pangguai.community.ui.model.PangGuaiTab
import io.github.luotianhao21.pangguai.community.ui.model.PangGuaiUiState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Regression for "tapping a folder card does nothing": the shell renders by `route`, the grid reads
 * `home.openFolderId`, so both must change in the same update.
 */
class FolderNavigationTest {

    private val state = PangGuaiUiState()

    @Test
    fun `opening a folder moves route and openFolderId together`() {
        val opened = state.navigate(PangGuaiRoute.Folder("f-1"))
        assertEquals(PangGuaiRoute.Folder("f-1"), opened.route)
        assertEquals("f-1", opened.home.openFolderId)
    }

    @Test
    fun `closing returns to root and clears the open folder`() {
        val closed = state.navigate(PangGuaiRoute.Folder("f-1")).navigate(PangGuaiRoute.Root)
        assertEquals(PangGuaiRoute.Root, closed.route)
        assertNull(closed.home.openFolderId)
    }

    @Test
    fun `any other destination leaves folder mode`() {
        val opened = state.navigate(PangGuaiRoute.Folder("f-1"))
        listOf(
            PangGuaiRoute.Scan,
            PangGuaiRoute.Call("d-1"),
            PangGuaiRoute.Settings,
            PangGuaiRoute.Login,
            PangGuaiRoute.Root,
        ).forEach { destination ->
            val next = opened.navigate(destination)
            assertEquals(destination, next.route)
            assertNull(next.home.openFolderId, "openFolderId must be cleared for $destination")
        }
    }

    @Test
    fun `switching to another folder replaces both halves`() {
        val switched = state.navigate(PangGuaiRoute.Folder("f-1")).navigate(PangGuaiRoute.Folder("f-2"))
        assertEquals(PangGuaiRoute.Folder("f-2"), switched.route)
        assertEquals("f-2", switched.home.openFolderId)
    }

    @Test
    fun `route and openFolderId never disagree`() {
        val destinations = listOf(
            PangGuaiRoute.Root,
            PangGuaiRoute.Folder("a"),
            PangGuaiRoute.Folder("b"),
            PangGuaiRoute.Scan,
            PangGuaiRoute.Call("d"),
            PangGuaiRoute.Settings,
            PangGuaiRoute.Login,
        )
        var current = state
        destinations.forEach { destination ->
            current = current.navigate(destination)
            val folderRoute = current.route as? PangGuaiRoute.Folder
            assertEquals(folderRoute?.folderId, current.home.openFolderId, "mismatch at $destination")
        }
    }

    @Test
    fun `tab switch after opening a folder returns to the tab root`() {
        // Mirrors `selectTab`: reset the route, and the folder id follows the route.
        val switched = state.navigate(PangGuaiRoute.Folder("f-1"))
            .copy(tab = PangGuaiTab.Profile)
            .navigate(PangGuaiRoute.Root)
        assertEquals(PangGuaiTab.Profile, switched.tab)
        assertEquals(PangGuaiRoute.Root, switched.route)
        assertNull(switched.home.openFolderId)
    }
}
