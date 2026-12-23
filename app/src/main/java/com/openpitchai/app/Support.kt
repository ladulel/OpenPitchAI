package com.openpitchai.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.openpitchai.app.ui.theme.LocalStudio
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

/**
 * "Support Future Stars": the same words as the web app (the `support` entry of docs/help-content.json). The defaults
 * below are that copy, so the app still reads right if the entry is missing. OpenPitchAI stays free and nothing is gated.
 */
@Serializable
data class SupportCopy(
    val title: String = "Support Future Stars",
    val about: String = "OpenPitchAI is free and open source, made by Future Stars, a youth football charity in Juba, South Sudan.",
    val aboutLink: String = "Support Future Stars",
    val note: String = "OpenPitchAI is free, made by Future Stars, a youth football charity in Juba. If it helps your team, consider supporting us.",
    val supportButton: String = "Support",
    val notNowButton: String = "Not now",
    val dontShowAgain: String = "Don't show again",
    val firstUseGraceDays: Int = 3,
    val minDaysBetweenNotes: Int = 30
)

/** When the gentle note may appear. Pure, so it is unit tested. */
object SupportGate {
    const val DAY_MS = 24L * 60 * 60 * 1000

    /** Everything about the donation link is hidden when no link is configured. */
    fun enabled(donateUrl: String) = donateUrl.isNotBlank()

    /**
     * The note shows after a share, export or print, at most once every [SupportCopy.minDaysBetweenNotes] days, never in
     * the first [SupportCopy.firstUseGraceDays] days after first use, never after "Don't show again", never in a Try it sample.
     * [firstUseAt] 0 means first use is not recorded yet.
     */
    fun shouldShow(
        donateUrl: String, firstUseAt: Long, lastShownAt: Long, dontShowAgain: Boolean, nowMs: Long,
        inSample: Boolean = false, copy: SupportCopy = SupportCopy()
    ): Boolean {
        if (!enabled(donateUrl) || dontShowAgain || inSample) return false
        if (firstUseAt <= 0L || nowMs - firstUseAt < copy.firstUseGraceDays * DAY_MS) return false
        if (lastShownAt > 0L && nowMs - lastShownAt < copy.minDaysBetweenNotes * DAY_MS) return false
        return true
    }
}

/** Remembers that something was just shared or exported, so the note can appear when the coach is back in the app. */
object SupportNote {
    @Volatile private var armed = false
    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready

    /** Called by every share, export and print path (see StorageAndExport). */
    fun arm() { armed = true }
    /** Called when the activity resumes: the share sheet is gone, the coach is looking at the app again. */
    fun onResume() { if (armed) { armed = false; _ready.value = true } }
    fun consume() { _ready.value = false }
}

/** The inline card shown after a share. Never a dialog; Support opens the charity's page in the browser. */
@Composable
fun SupportNoteCard(copy: SupportCopy, onSupport: () -> Unit, onNotNow: () -> Unit, onNever: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(DesignTokens.Chrome.CARD_RADIUS.dp), color = MaterialTheme.colorScheme.surface, shadowElevation = 6.dp,
        border = BorderStroke(1.dp, LocalStudio.current.hairline),
        modifier = modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(copy.note, style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onSupport, modifier = Modifier.heightIn(min = 48.dp)) { Text(copy.supportButton) }
                OutlinedButton(onClick = onNotNow, modifier = Modifier.heightIn(min = 48.dp)) { Text(copy.notNowButton) }
            }
            TextButton(onClick = onNever, modifier = Modifier.heightIn(min = 48.dp)) { Text(copy.dontShowAgain) }
        }
    }
}
