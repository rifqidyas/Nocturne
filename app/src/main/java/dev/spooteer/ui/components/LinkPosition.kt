package dev.spooteer.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.spooteer.container
import dev.spooteer.data.connect.LinkPeer

/**
 * Where the other device is in its song, counted on locally between its updates (it only
 * says something when that changes), so a seek bar glides like the local one.
 */
@Composable
fun rememberPeerPosition(peer: LinkPeer?): State<Long> {
    val out = remember { mutableLongStateOf(0L) }
    LaunchedEffect(peer?.id, peer?.state, peer?.stateAt) {
        val p = peer ?: return@LaunchedEffect
        out.longValue = p.positionAt(System.currentTimeMillis())
        if (p.state?.playing != true) return@LaunchedEffect
        var last = 0L
        while (true) {
            withFrameMillis { t ->
                if (t - last >= 33) { last = t; out.longValue = p.positionAt(System.currentTimeMillis()) }
            }
        }
    }
    return out
}

/**
 * The other device whose music this one shows and controls, or null (this device plays):
 * the one chosen with "Putar di …", or, while nothing plays here, one that is playing.
 */
@Composable
fun rememberRemotePeer(localPlaying: Boolean): LinkPeer? {
    val link = LocalContext.current.container.link
    val peers by link.peers.collectAsStateWithLifecycle()
    val active by link.active.collectAsStateWithLifecycle()
    peers.firstOrNull { it.id == active && it.connected && it.state?.track != null }?.let { return it }
    if (localPlaying) return null
    return peers.firstOrNull { it.connected && it.state?.track != null && it.state.playing }
}
