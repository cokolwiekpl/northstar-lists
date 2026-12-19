package pl.northstar.lists

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import pl.northstar.lists.ui.HistoryScreen
import pl.northstar.lists.ui.ListScreen
import pl.northstar.lists.ui.ListsScreen
import pl.northstar.lists.ui.LoginScreen
import pl.northstar.lists.ui.NorthstarTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // The title bar uses the background colour, so status bar icons follow the system light or dark theme.
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val container = (application as App).container
        setContent {
            NorthstarTheme { Root(container) }
        }
    }
}

@Composable
private fun Root(container: AppContainer) {
    // null = settings are still loading; only the background shows, without a flash of the sign-in screen.
    val loggedIn by produceState<Boolean?>(initialValue = null) {
        container.settings.session.collect { value = it != null }
    }
    var openListId by rememberSaveable { mutableStateOf<String?>(null) }
    var showHistory by rememberSaveable { mutableStateOf(false) }

    // After signing out, forget the open screen: signing in again starts from the lists overview.
    LaunchedEffect(loggedIn) {
        if (loggedIn == false) {
            openListId = null
            showHistory = false
        }
    }

    when (loggedIn) {
        null -> Unit
        false -> LoginScreen(container)
        true -> {
            val id = openListId
            if (showHistory) {
                BackHandler { showHistory = false }
                HistoryScreen(container, onBack = { showHistory = false })
            } else if (id == null) {
                ListsScreen(container, onOpen = { openListId = it }, onHistory = { showHistory = true })
            } else {
                BackHandler { openListId = null }
                ListScreen(container, id, onBack = { openListId = null })
            }
        }
    }
}
