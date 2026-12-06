package com.devcoderama.museapp

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowCompat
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
import com.devcoderama.museapp.ui.i18n.LanguageStore
import com.devcoderama.museapp.ui.i18n.LocalStrings
import com.devcoderama.museapp.ui.i18n.stringsFor
import com.devcoderama.museapp.ui.screens.AccountsScreen
import com.devcoderama.museapp.ui.screens.ChatListScreen
import com.devcoderama.museapp.ui.screens.ChatScreen
import com.devcoderama.museapp.ui.screens.CreateGroupScreen
import com.devcoderama.museapp.ui.screens.GroupChatScreen
import com.devcoderama.museapp.ui.screens.LanguageSettingsScreen
import com.devcoderama.museapp.ui.screens.LoginWebViewScreen
import com.devcoderama.museapp.ui.screens.SettingsScreen
import com.devcoderama.museapp.ui.theme.MuseAppTheme

class MainActivity : ComponentActivity() {

    @Suppress("UNCHECKED_CAST")
    private fun <T : ViewModel> factory(create: () -> T) = object : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T = create() as T
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Edge-to-edge (wajib di targetSdk 35): konten menggambar sampai tepi
        // layar. Ikon status bar & navigasi dibuat TERANG karena tema kaca
        // gelap — dan tiap layar menambahkan statusBarsPadding() sendiri
        // supaya judul/tombol tidak tertutup jam status bar (bug di v0.3).
        enableEdgeToEdge()
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        val app = application as MuseApp
        // Bahasa aplikasi (Pengaturan): Indonesia / English, tersimpan lokal.
        val languageStore = LanguageStore(applicationContext)
        setContent {
            val language by languageStore.language.collectAsState()
            CompositionLocalProvider(LocalStrings provides stringsFor(language)) {
                MuseAppTheme {
                    val chatVm: ChatViewModel = viewModel(
                        factory = factory { ChatViewModel(app.chatRepository, app.accountStore, app.db) },
                    )
                    val accountsVm: AccountsViewModel = viewModel(
                        factory = factory { AccountsViewModel(app.accountStore, app.chatRepository) },
                    )
                    MainNav(chatVm, accountsVm, app, languageStore)
                }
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
 *   login_webview/{label} -> login muse.ai layar penuh, cookie diambil otomatis
 *   settings         -> pengaturan (menu Bahasa -> halaman bahasa)
 *   language         -> pilihan bahasa aplikasi
 */
@Composable
private fun MainNav(chatVm: ChatViewModel, accountsVm: AccountsViewModel, app: MuseApp, languageStore: LanguageStore) {
    val nav = rememberNavController()
    // Transisi layar modern: geser + fade, ala aplikasi chat masa kini.
    NavHost(
        navController = nav,
        startDestination = "chats",
        enterTransition = { slideInHorizontally(initialOffsetX = { it }) + fadeIn() },
        exitTransition = { slideOutHorizontally(targetOffsetX = { -it / 3 }) + fadeOut() },
        popEnterTransition = { slideInHorizontally(initialOffsetX = { -it / 3 }) + fadeIn() },
        popExitTransition = { slideOutHorizontally(targetOffsetX = { it }) + fadeOut() },
    ) {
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
                onOpenSettings = { nav.navigate("settings") },
            )
        }
        composable("settings") {
            SettingsScreen(
                languageStore = languageStore,
                onBack = { nav.popBackStack() },
                onOpenLanguage = { nav.navigate("language") },
            )
        }
        composable("language") {
            LanguageSettingsScreen(
                languageStore = languageStore,
                onBack = { nav.popBackStack() },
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
            val context = LocalContext.current
            CreateGroupScreen(
                accountsVm = accountsVm,
                onCreate = { title, memberIds ->
                    // P2-3: createGroup() mengembalikan false kalau validasi
                    // gagal (kurang dari 2 anggota) — jangan navigasi pergi,
                    // tampilkan pesannya supaya user tahu kenapa grup tidak dibuat.
                    if (chatVm.createGroup(title, memberIds)) {
                        nav.popBackStack()
                    } else {
                        Toast.makeText(
                            context,
                            chatVm.error.value ?: "Grup butuh minimal 2 anggota.",
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                },
                onCancel = { nav.popBackStack() },
            )
        }
        composable("accounts") {
            AccountsScreen(
                vm = accountsVm,
                onOpenLogin = { label ->
                    nav.navigate("login_webview/${android.net.Uri.encode(label)}")
                },
            )
        }
        composable(
            route = "login_webview/{label}",
            arguments = listOf(navArgument("label") { type = NavType.StringType }),
        ) { backStack ->
            val label = backStack.arguments?.getString("label") ?: ""
            LoginWebViewScreen(
                label = label,
                vm = accountsVm,
                onDone = { nav.popBackStack() },
            )
        }
    }
}
