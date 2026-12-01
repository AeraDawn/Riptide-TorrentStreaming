package io.github.aeradawn.riptide.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState

/**
 * "Back" on desktop: Esc, the mouse's back button, Alt+Left and the title bar's back arrow.
 * Screens register handlers like Android's BackHandler; the most recent enabled one wins,
 * otherwise navigation pops a screen.
 */
object BackDispatcher {
    class Entry(var enabled: Boolean, var onBack: () -> Unit)
    private val entries = mutableListOf<Entry>()
    var fallback: (() -> Boolean)? = null

    fun add(e: Entry) { entries += e }
    fun remove(e: Entry) { entries -= e }

    /** Returns true if something handled it. */
    fun back(): Boolean {
        entries.lastOrNull { it.enabled }?.let { it.onBack(); return true }
        return fallback?.invoke() ?: false
    }
}

@Composable
fun BackHandler(enabled: Boolean = true, onBack: () -> Unit) {
    val current = rememberUpdatedState(onBack)
    val entry = remember { BackDispatcher.Entry(enabled) { current.value() } }
    SideEffect { entry.enabled = enabled }
    DisposableEffect(Unit) {
        BackDispatcher.add(entry)
        onDispose { BackDispatcher.remove(entry) }
    }
}
