package io.github.luotianhao21.pangguai.community.app

import io.github.luotianhao21.pangguai.community.ui.model.PangGuaiRoute
import io.github.luotianhao21.pangguai.community.ui.model.PangGuaiUiState

/**
 * Navigation rule shared by the ViewModel and the tests.
 *
 * `route` and `home.openFolderId` describe the same place from two angles: the app shell renders
 * by [PangGuaiUiState.route], while the home grid reads `home.openFolderId` to show the folder's
 * contents. They must move together — updating only one of them makes a folder tap look dead
 * (route stays `Root`, so the shell keeps rendering the home screen).
 */
fun PangGuaiUiState.navigate(route: PangGuaiRoute): PangGuaiUiState {
    // Deriving the folder id from the route keeps the pair consistent by construction:
    // entering a folder sets it, every other destination clears it.
    val openFolderId = (route as? PangGuaiRoute.Folder)?.folderId
    return if (home.openFolderId == openFolderId) {
        copy(route = route)
    } else {
        copy(route = route, home = home.copy(openFolderId = openFolderId))
    }
}
