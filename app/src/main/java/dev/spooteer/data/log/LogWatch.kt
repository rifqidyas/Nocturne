package dev.spooteer.data.log

import dev.spooteer.AppContainer
import dev.spooteer.data.account.AccountState
import dev.spooteer.data.account.SyncStatus
import dev.spooteer.data.connect.LinkProblem
import dev.spooteer.data.update.UpdateState
import dev.spooteer.i18n.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Writes down what changes in the account, the sync, the link with the other device and updates. */
object LogWatch {
    fun start(c: AppContainer, scope: CoroutineScope) {
        scope.launch {
            var before: AccountState? = null
            c.account.state.collect { s ->
                if (before != null && (s is AccountState.SignedIn) != (before is AccountState.SignedIn)) AppLog.info(
                    LogArea.ACCOUNT, if (s is AccountState.SignedIn) tr("Masuk ke akun Nocturne", "Signed in to Nocturne") else tr("Keluar dari akun Nocturne", "Signed out of Nocturne"),
                )
                before = s
            }
        }
        scope.launch {
            // Only when it changes between working and not: a sync runs every few minutes.
            var before = ""
            c.sync.status.collect { s ->
                val (now, write) = when (s) {
                    SyncStatus.Off -> "" to {}
                    SyncStatus.Syncing -> return@collect
                    is SyncStatus.Synced -> "ok" to { AppLog.info(LogArea.ACCOUNT, tr("Akun tersinkron", "Account synced")) }
                    SyncStatus.Offline -> "offline" to { AppLog.warn(LogArea.ACCOUNT, tr("Sinkronisasi menunggu internet", "Sync is waiting for internet")) }
                    is SyncStatus.Failed -> "x" + s.message to { AppLog.error(LogArea.ACCOUNT, tr("Sinkronisasi gagal: ", "Sync failed: ") + s.message) }
                }
                if (now != before) write()
                before = now
            }
        }
        scope.launch {
            var before = emptyMap<String, Boolean>()
            c.link.peers.collect { peers ->
                for (p in peers) if (p.connected != (before[p.id] ?: false)) AppLog.info(
                    LogArea.LINK, if (p.connected) tr("Tersambung ke ${p.name}", "Connected to ${p.name}") else tr("Sambungan ke ${p.name} terputus", "Disconnected from ${p.name}"),
                )
                before = peers.associate { it.id to it.connected }
            }
        }
        scope.launch {
            c.link.problems.collect { p ->
                AppLog.warn(
                    LogArea.LINK,
                    when (p.kind) {
                        LinkProblem.Kind.NO_ANSWER -> tr("${p.deviceName} tidak menjawab", "${p.deviceName} didn't answer")
                        LinkProblem.Kind.STAYS_HERE -> tr("Lagu tidak bisa dipindah ke ${p.deviceName}", "Couldn't move the song to ${p.deviceName}")
                        LinkProblem.Kind.PLAYS_HERE -> tr("Lagu diputar di sini karena ${p.deviceName} tidak menjawab", "The song plays here because ${p.deviceName} didn't answer")
                    },
                )
            }
        }
        scope.launch {
            var before: String? = null
            c.updater.state.collect { s ->
                val text = when (s) {
                    is UpdateState.Available -> tr("Update tersedia: ", "Update available: ") + s.release.version
                    is UpdateState.Ready -> tr("Update selesai diunduh: ", "Update downloaded: ") + s.release.version
                    is UpdateState.Failed -> if (s.reason == UpdateState.Reason.NETWORK) tr("Update gagal: koneksi bermasalah", "Update failed: connection problem") else tr("Update gagal: file tidak sah", "Update failed: the file isn't valid")
                    else -> return@collect
                }
                if (text != before) { if (s is UpdateState.Failed) AppLog.error(LogArea.UPDATE, text) else AppLog.info(LogArea.UPDATE, text) }
                before = text
            }
        }
    }
}
