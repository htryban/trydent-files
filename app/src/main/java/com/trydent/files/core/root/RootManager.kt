package com.trydent.files.core.root

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.util.Log
import com.topjohnwu.superuser.CallbackList
import com.topjohnwu.superuser.Shell
import com.topjohnwu.superuser.ipc.RootService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

sealed interface RootState {
    /** Haven't asked su yet this session. */
    data object Unknown : RootState
    data object Checking : RootState
    data class Granted(val provider: String, val version: String?) : RootState
    /**
     * No root shell. With KernelSU and APatch the app has to be allowed in the manager first
     * (they don't show a prompt); [RootAccess] finds the manager.
     */
    data class NotGranted(val suPresent: Boolean) : RootState
}

/** Root detection, the su request, and the connection to the root file service. */
class RootManager(private val context: Context) {
    private val _state = MutableStateFlow<RootState>(RootState.Unknown)
    val state: StateFlow<RootState> = _state.asStateFlow()
    val isGranted: Boolean get() = _state.value is RootState.Granted

    init {
        Shell.enableVerboseLogging = false
        Shell.setDefaultBuilder(
            Shell.Builder.create()
                .setFlags(Shell.FLAG_MOUNT_MASTER)
                .setTimeout(20),
        )
    }

    private fun suOnPath(): Boolean =
        listOf("/system/bin/su", "/system/xbin/su", "/sbin/su", "/debug_ramdisk/su", "/system_ext/bin/su")
            .any { File(it).exists() }

    /**
     * Ask for a root shell. Magisk shows its grant dialog; KernelSU and APatch answer straight
     * away from their allow list. Safe to call again after the user changes the grant.
     */
    suspend fun request(): RootState = withContext(Dispatchers.IO) {
        _state.value = RootState.Checking
        Shell.getCachedShell()?.let { if (!it.isRoot) it.close() }
        val shell = runCatching { Shell.getShell() }.getOrNull()
        val result = if (shell?.isRoot == true) {
            val v = Shell.cmd("su -v").exec().out.firstOrNull()?.trim().orEmpty()
            parseProvider(v)
        } else {
            RootState.NotGranted(suOnPath())
        }
        _state.value = result
        result
    }

    /** Look around without prompting: is a root manager or su binary present? */
    fun probe() {
        if (_state.value is RootState.Unknown) {
            _state.value = RootState.NotGranted(suOnPath())
        }
    }

    private fun parseProvider(suVersion: String): RootState.Granted {
        // su -v prints "<version>:<implementation>", e.g. "27.0:MAGISK:R", "3.4.2:KernelSU".
        val parts = suVersion.split(':')
        val impl = parts.getOrNull(1).orEmpty()
        val provider = when {
            impl.contains("MAGISK", true) -> "Magisk"
            impl.contains("KernelSU-Next", true) || impl.contains("KSUN", true) -> "KernelSU Next"
            impl.contains("SukiSU", true) -> "SukiSU"
            // KernelSU forks all answer "KernelSU" here; ksud's banner tells them apart.
            impl.contains("KernelSU", true) -> {
                val banner = Shell.cmd("/data/adb/ksud -h 2>/dev/null | head -n 1").exec().out.firstOrNull().orEmpty()
                when {
                    banner.contains("Next", true) -> "KernelSU Next"
                    banner.contains("SukiSU", true) -> "SukiSU"
                    else -> "KernelSU"
                }
            }
            impl.contains("APatch", true) -> "APatch"
            impl.isNotEmpty() -> impl
            else -> "su"
        }
        return RootState.Granted(provider, parts.getOrNull(0)?.takeIf { it.isNotBlank() })
    }

    /** Magisk records its (possibly hidden) app's package as the "requester". Needs root. */
    suspend fun magiskRequester(): String? = withContext(Dispatchers.IO) {
        if (!isGranted) return@withContext null
        Shell.cmd("magisk --sqlite \"SELECT value FROM strings WHERE key='requester'\" 2>/dev/null")
            .exec().out.firstOrNull()?.substringAfter("value=", "")?.trim()?.takeIf { it.isNotEmpty() }
    }

    /** Runs a root shell command; returns stdout lines, or throws with stderr. */
    suspend fun exec(cmd: String): List<String> = withContext(Dispatchers.IO) {
        check(isGranted) { "Root access isn't granted" }
        val r = Shell.cmd(cmd).exec()
        if (!r.isSuccess && r.out.isEmpty()) throw IllegalStateException(r.err.joinToString("\n").ifBlank { "Command failed" })
        r.out
    }

    /**
     * Runs [cmd] in a throwaway root shell, killed if the caller is cancelled: for slow commands
     * (du over a large tree) that shouldn't hold up the shared shell.
     */
    suspend fun execIsolated(cmd: String): List<String> {
        check(isGranted) { "Root access isn't granted" }
        val shell = withContext(Dispatchers.IO) { Shell.Builder.create().setFlags(Shell.FLAG_MOUNT_MASTER).build() }
        return try {
            suspendCancellableCoroutine { cont ->
                cont.invokeOnCancellation { runCatching { shell.close() } }
                // newJob() (unlike Shell.cmd) collects no output unless given a list.
                shell.newJob().add(cmd).to(ArrayList()).submit(Dispatchers.IO.asExecutor()) { r ->
                    if (cont.isActive) cont.resume(r.out)
                }
            }
        } finally {
            runCatching { shell.close() }
        }
    }

    /**
     * Runs [cmd], one simple command, in a throwaway root shell: for long work (cp -a of a big
     * tree) that mustn't hold up the shared shell. Cancelling kills the command itself; closing
     * the shell alone would leave it running on its own. Returns the command's own result.
     */
    suspend fun runIsolated(cmd: String): Shell.Result {
        check(isGranted) { "Root access isn't granted" }
        val shell = withContext(Dispatchers.IO) { Shell.Builder.create().setFlags(Shell.FLAG_MOUNT_MASTER).build() }
        // The command runs in the background so the shell can say its pid first.
        val pid = AtomicInteger(0)
        val out = object : CallbackList<String>(Runnable::run, ArrayList()) {
            override fun onAddElement(e: String) { pid.compareAndSet(0, e.trim().toIntOrNull() ?: -1) }
        }
        val err = ArrayList<String>()
        return try {
            suspendCancellableCoroutine { cont ->
                cont.invokeOnCancellation {
                    pid.get().takeIf { it > 0 }?.let { Shell.cmd("kill $it 2>/dev/null").submit() }
                    runCatching { shell.close() }
                }
                shell.newJob().add("$cmd & echo \$!; wait \$!").to(out, err).submit(Dispatchers.IO.asExecutor()) { r ->
                    if (cont.isActive) cont.resume(r)
                }
            }
        } finally {
            runCatching { shell.close() }
        }
    }

    // ---- Root file service ----

    private val connectLock = Mutex()
    @Volatile private var client: RootFsClient? = null
    private var connection: ServiceConnection? = null

    /** Connects to the root process (starting it if needed). Throws if root isn't granted. */
    suspend fun fs(): RootFsClient {
        client?.takeIf { it.isAlive }?.let { return it }
        return connectLock.withLock {
            client?.takeIf { it.isAlive }?.let { return@withLock it }
            if (!isGranted) request()
            check(isGranted) { "Root access isn't granted" }
            val ready = CompletableDeferred<IBinder>()
            val conn = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName, service: IBinder) {
                    ready.complete(service)
                }
                override fun onServiceDisconnected(name: ComponentName) {
                    Log.w(TAG, "root service disconnected")
                    client = null
                }
            }
            withContext(Dispatchers.Main) {
                connection?.let { runCatching { RootService.unbind(it) } }
                connection = conn
                RootService.bind(Intent(context, RootFsService::class.java), conn)
            }
            val binder = withTimeout(20_000) { ready.await() }
            withContext(Dispatchers.IO) { RootFsClient(binder) }.also { client = it }
        }
    }

    companion object {
        private const val TAG = "RootManager"
    }
}
