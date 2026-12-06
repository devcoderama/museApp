package com.devcoderama.museapp

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.devcoderama.museapp.ui.AccountsViewModel
import com.devcoderama.museapp.ui.ChatViewModel
import com.devcoderama.museapp.ui.screens.AccountsScreen
import com.devcoderama.museapp.ui.screens.ChatListScreen
import com.devcoderama.museapp.ui.screens.ChatScreen
import com.devcoderama.museapp.ui.screens.CreateGroupScreen
import com.devcoderama.museapp.ui.screens.GroupChatScreen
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

/**
 * Navigasi ala Telegram (bukan tab bawah lagi):
 *   chats            -> daftar obrolan: satu baris per akun Muse + grup
 *   chat/{accountId} -> chat 1:1 dengan akun itu (ketuk profil di daftar)
 *   group/{groupId}  -> chat grup antar Muse
 *   create_group     -> buat grup, tambah anggota satu per satu
 *   accounts         -> kelola akun (tambah / tes / token / hapus)
 */
@Composable
private fun MainNav(chatVm: ChatViewModel, accountsVm: AccountsViewModel, app: MuseApp) {
    val nav = rememberNavController()
    NavHost(navController = nav, startDestination = "chats") {
        composable("chats") {
            ChatListScreen(
                chatVm = chatVm,
                accountsVm = accountsVm,
                onOpenAccountChat = { accountId ->
                    chatVm.openAccountChat(accountId)
                    nav.navigate("chat/$accountId")
                },
                onOpenGroup = { groupId ->
                    chatVm.openGroup(groupId)
                    nav.navigate("group/$groupId")
                },
                onCreateGroup = { nav.navigate("create_group") },
                onOpenAccounts = { nav.navigate("accounts") },
            )
        }
        composable(
            route = "chat/{accountId}",
            arguments = listOf(navArgument("accountId") { type = NavType.StringType }),
        ) { backStack ->
            val accountId = backStack.arguments?.getString("accountId")
            ChatScreen(
                chatVm = chatVm,
                accountsVm = accountsVm,
                repo = app.chatRepository,
                accountId = accountId,
                onBack = { nav.popBackStack() },
            )
        }
        composable(
            route = "group/{groupId}",
            arguments = listOf(navArgument("groupId") { type = NavType.StringType }),
        ) { backStack ->
            val groupId = backStack.arguments?.getString("groupId") ?: return@composable
            GroupChatScreen(
                groupId = groupId,
                chatVm = chatVm,
                accountsVm = accountsVm,
                onBack = { nav.popBackStack() },
            )
        }
        composable("create_group") {
            CreateGroupScreen(
                accountsVm = accountsVm,
                onCreate = { title, memberIds ->
                    chatVm.createGroup(title, memberIds)
                    nav.popBackStack()
                },
                onCancel = { nav.popBackStack() },
            )
        }
        composable("accounts") {
            AccountsScreen(vm = accountsVm)
        }
    }
}
