package com.devcoderama.museapp

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.devcoderama.museapp.ui.AccountsViewModel
import com.devcoderama.museapp.ui.ChatViewModel
import com.devcoderama.museapp.ui.screens.AccountsScreen
import com.devcoderama.museapp.ui.screens.ChatScreen
import com.devcoderama.museapp.ui.theme.MuseAppTheme

class MainActivity : ComponentActivity() {

    @Suppress("UNCHECKED_CAST")
    private fun <T : ViewModel> factory(create: () -> T) = object : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T = create() as T
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as MuseApp
        setContent {
            MuseAppTheme {
                val chatVm: ChatViewModel = viewModel(
                    factory = factory { ChatViewModel(app.chatRepository, app.accountStore, app.db) },
                )
                val accountsVm: AccountsViewModel = viewModel(
                    factory = factory { AccountsViewModel(app.accountStore, app.chatRepository) },
                )
                MainNav(chatVm, accountsVm, app)
            }
        }
    }
}

@Composable
private fun MainNav(chatVm: ChatViewModel, accountsVm: AccountsViewModel, app: MuseApp) {
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route ?: "chat"
    val items = listOf(
        "chat" to ("Chat" to Icons.Default.Chat),
        "accounts" to ("Akun" to Icons.Default.AccountCircle),
    )
    Scaffold(
        bottomBar = {
            NavigationBar {
                items.forEach { (r, labelIcon) ->
                    NavigationBarItem(
                        selected = route == r,
                        onClick = { nav.navigate(r) { launchSingleTop = true } },
                        icon = { Icon(labelIcon.second, contentDescription = labelIcon.first) },
                        label = { Text(labelIcon.first) },
                    )
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = nav,
            startDestination = "chat",
            modifier = Modifier.padding(padding),
        ) {
            composable("chat") { ChatScreen(chatVm, accountsVm, app.chatRepository) }
            composable("accounts") { AccountsScreen(accountsVm) }
        }
    }
}
