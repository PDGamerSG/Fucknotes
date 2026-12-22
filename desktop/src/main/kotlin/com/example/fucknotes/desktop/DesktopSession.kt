package com.example.fucknotes.desktop

import com.example.fucknotes.desktop.library.Library
import com.example.fucknotes.sync.DeviceInfo
import com.example.fucknotes.sync.DriveRemote
import com.example.fucknotes.sync.RemoteStore
import com.example.fucknotes.sync.SyncEngine
import com.example.fucknotes.sync.sha256
import com.github.javakeyring.Keyring
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.net.InetAddress
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.AclEntry
import java.nio.file.attribute.AclEntryFlag
import java.nio.file.attribute.AclEntryPermission
import java.nio.file.attribute.AclEntryType
import java.nio.file.attribute.AclFileAttributeView
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.PosixFilePermissions
import java.util.UUID

internal const val APP_VERSION = "1.4.0"

internal val platform = System.getProperty("os.name").lowercase().let {
    when {
        it.startsWith("mac") -> "macos"
        it.startsWith("windows") -> "windows"
        else -> "linux"
    }
}

internal fun dataDirectory(): Path {
    if (rehearsing) return rehearsalData
    System.getenv("FUCKNOTES_DATA_DIR")?.takeIf { it.isNotBlank() }?.let { return Path.of(it).toAbsolutePath() }
    val home = Path.of(System.getProperty("user.home"))
    return when (platform) {
        "macos" -> home.resolve("Library/Application Support/Fucknotes")
        "windows" -> (System.getenv("APPDATA")?.let { Path.of(it) } ?: home.resolve("AppData/Roaming")).resolve("Fucknotes")
        else -> (System.getenv("XDG_DATA_HOME")?.let { Path.of(it) }?.takeIf { it.isAbsolute }
            ?: home.resolve(".local/share")).resolve("fucknotes")
    }
}

@Serializable
internal data class SavedAccount(val email: String, val name: String, val inKeyring: Boolean)

internal data class DesktopSession(
    val account: RemoteStore.Account,
    val device: DeviceInfo,
    val store: FileLocalStore,
    /** Null for the library of somebody who has not signed in. */
    val engine: SyncEngine?,
    val cache: Path,
    val saved: SavedAccount? = null,
    val tokens: GoogleTokens? = null,
) {
    val library = Library(store)
}

internal class DesktopSessions(
    private val root: Path,
    val client: GoogleClient?,
    private val oauth: GoogleOAuth? = client?.let { GoogleOAuth(it) },
    private val driveAccount: suspend (DriveRemote.Tokens) -> RemoteStore.Account = { DriveRemote(it).account() },
    env: (String) -> String? = System::getenv,
) {
    private val fakeUrl = env("FUCKNOTES_SYNC_URL")?.takeIf { it.isNotBlank() }
    private val fakeToken = env("FUCKNOTES_SYNC_TOKEN")?.takeIf { it.isNotBlank() }
    private val accountPath = root.resolve("account.json")
    /** Notes made before signing in. They join the first account that does. */
    private val localLibrary = root.resolve("libraries").resolve("local")
    val testMode = fakeUrl != null && fakeToken != null

    suspend fun restore(): DesktopSession? = withContext(Dispatchers.IO) {
        if (testMode) {
            val remote = DriveRemote(DriveRemote.Tokens { checkNotNull(fakeToken) }, checkNotNull(fakeUrl))
            return@withContext open(RemoteStore.Account("", "Test Drive"), remote, "test-" + sha256(fakeUrl + fakeToken))
                .also { joinLocal(it) }
        }
        val saved = savedAccount() ?: return@withContext if (Files.isDirectory(localLibrary)) openLocal() else null
        val vault = RefreshVault(root, saved.email)
        val refresh = if (oauth != null) try {
            vault.read(saved.inKeyring)?.takeIf { it.isNotBlank() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } catch (_: LinkageError) {
            null
        } else null
        val tokens = tokens(saved, refresh)
        open(RemoteStore.Account(saved.email, saved.name), DriveRemote(tokens), accountKey(saved.email), saved, tokens)
            .also { joinLocal(it) }
    }

    /** Works on this computer alone, with an empty library the first time. */
    suspend fun openLocal(): DesktopSession = withContext(Dispatchers.IO) {
        Files.createDirectories(localLibrary)
        DesktopSession(RemoteStore.Account("", "This computer"), device(), FileLocalStore(localLibrary), null, localLibrary)
    }

    /**
     * Brings the notes of the local library into the account's. Every note keeps its uid, so doing
     * this again after a crash halfway adds nothing twice, and the local copy goes only at the end.
     */
    private suspend fun joinLocal(session: DesktopSession) {
        if (!Files.isDirectory(localLibrary)) return
        FileLocalStore(localLibrary).use { session.store.adopt(it) }
        deleteTree(localLibrary)
    }

    /** [beforeJoin] runs once Google has agreed, and has to let go of the local library if it is open. */
    suspend fun signIn(beforeJoin: suspend () -> Unit = {}): DesktopSession = withContext(Dispatchers.IO) {
        val previous = savedAccount()
        val (account, grant) = consent(previous?.email)
        val refresh = requireRefresh(grant)
        val vault = RefreshVault(root, account.email)
        val inKeyring = previous?.inKeyring?.also { vault.update(it, refresh) } ?: vault.save(refresh)
        val saved = SavedAccount(account.email, account.name, inKeyring)
        val tokens = tokens(saved, refresh, grant)
        val session = open(account, DriveRemote(tokens), accountKey(account.email), saved, tokens)
        writeAtomically(accountPath, desktopJson.encodeToString(saved))
        beforeJoin()
        joinLocal(session)
        session
    }

    suspend fun reconnect(session: DesktopSession) {
        val tokens = checkNotNull(session.tokens)
        val (_, grant) = consent(session.account.email)
        tokens.resume(grant)
    }

    private fun savedAccount(): SavedAccount? =
        runCatching { desktopJson.decodeFromString<SavedAccount>(Files.readString(accountPath)) }.getOrNull()

    private suspend fun consent(expectedEmail: String?): Pair<RemoteStore.Account, GoogleToken> {
        val grant = checkNotNull(oauth).signIn(expectedEmail)
        val account = driveAccount(DriveRemote.Tokens { grant.access })
        require(account.email.isNotBlank()) { "Google did not identify the Drive account." }
        if (expectedEmail != null && accountKey(account.email) != accountKey(expectedEmail)) {
            throw RemoteStore.SignInRequired(
                "$expectedEmail is connected. You signed in as ${account.email}. Sign in again with $expectedEmail to resume sync.",
            )
        }
        return account to grant
    }

    private fun tokens(saved: SavedAccount, refresh: String?, grant: GoogleToken? = null) =
        GoogleTokens({ checkNotNull(oauth).refresh(it) }, refresh, grant) {
            RefreshVault(root, saved.email).update(saved.inKeyring, it)
        }

    suspend fun signOut(session: DesktopSession) = withContext(Dispatchers.IO) {
        session.saved?.let {
            val vault = RefreshVault(root, it.email)
            vault.remove(it.inKeyring)
            // An unavailable OS vault can leave an old copy behind after a fallback sign-in.
            runCatching { vault.remove(!it.inKeyring) }
        }
        Files.deleteIfExists(accountPath)
    }

    suspend fun removeCopies(session: DesktopSession) = withContext(Dispatchers.IO) {
        deleteTree(session.cache)
    }

    private fun deleteTree(folder: Path) {
        if (!Files.exists(folder)) return
        // walkFileTree does not follow symlinks out of the folder.
        Files.walkFileTree(folder, object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                Files.delete(file)
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(dir: Path, exc: java.io.IOException?): FileVisitResult {
                if (exc != null) throw exc
                Files.delete(dir)
                return FileVisitResult.CONTINUE
            }
        })
    }

    private fun open(
        account: RemoteStore.Account,
        remote: DriveRemote,
        key: String,
        saved: SavedAccount? = null,
        tokens: GoogleTokens? = null,
    ): DesktopSession {
        val device = device()
        val cache = root.resolve("libraries").resolve(key)
        val store = FileLocalStore(cache)
        return DesktopSession(account, device, store, SyncEngine(store, remote, device), cache, saved, tokens)
    }

    private fun device(): DeviceInfo {
        Files.createDirectories(root)
        val idPath = root.resolve("device-id")
        val id = if (Files.isRegularFile(idPath)) Files.readString(idPath).trim() else UUID.randomUUID().toString().also {
            writeAtomically(idPath, it)
        }
        val name = System.getenv("COMPUTERNAME") ?: System.getenv("HOSTNAME")
            ?: runCatching { InetAddress.getLocalHost().hostName.substringBefore('.') }.getOrDefault("Desktop")
        return DeviceInfo(id, name, platform, appVersion = APP_VERSION)
    }

    private fun accountKey(email: String) = sha256(email.trim().lowercase())
}

/** The fallback uses owner-only Unix permissions or their Windows ACL equivalent. */
private class RefreshVault(root: Path, email: String) {
    private val directory = root.resolve("credentials")
    private val key = sha256(root.toAbsolutePath().normalize().toString() + "\n" + email.trim().lowercase())
    private val file = directory.resolve("refresh-$key")
    private val permissions = PosixFilePermissions.fromString("rw-------")
    private val service = "com.example.fucknotes.desktop"

    fun read(inKeyring: Boolean): String? = if (inKeyring) {
        Keyring.create().use { it.getPassword(service, key) }
    } else {
        if (Files.isRegularFile(file)) {
            restrictFallback()
            Files.readString(file)
        } else null
    }

    fun save(token: String): Boolean {
        val stored = try {
            Keyring.create().use { it.setPassword(service, key, token) }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        } catch (_: LinkageError) {
            false
        }
        if (!stored) writeFallback(token)
        return stored
    }

    fun update(inKeyring: Boolean, token: String) {
        if (inKeyring) Keyring.create().use { it.setPassword(service, key, token) }
        else writeFallback(token)
    }

    fun remove(inKeyring: Boolean) {
        if (inKeyring) Keyring.create().use { it.deletePassword(service, key) }
        else Files.deleteIfExists(file)
    }

    private fun writeFallback(token: String) {
        if (platform == "windows") {
            Files.createDirectories(directory)
            restrictFallback()
            writeAtomically(file, token)
            restrictFallback()
        } else {
            Files.createDirectories(directory, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")))
            restrictFallback()
            writeAtomically(file, token, permissions)
        }
    }

    private fun restrictFallback() {
        if (platform == "windows") {
            for (path in listOf(directory, file).filter(Files::exists)) {
                val view = checkNotNull(Files.getFileAttributeView(path, AclFileAttributeView::class.java))
                val acl = AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(view.owner)
                    .setPermissions(AclEntryPermission.entries.toSet())
                if (path == directory) acl.setFlags(AclEntryFlag.FILE_INHERIT, AclEntryFlag.DIRECTORY_INHERIT)
                view.acl = listOf(acl.build())
            }
        } else {
            Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("rwx------"))
            if (Files.exists(file)) Files.setPosixFilePermissions(file, permissions)
        }
    }
}
