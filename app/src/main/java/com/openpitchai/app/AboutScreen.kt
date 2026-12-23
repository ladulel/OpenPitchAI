package com.openpitchai.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.calculateEndPadding
import com.openpitchai.app.ui.theme.LocalStudio
import kotlinx.coroutines.launch

/** Opens [url] in the browser; never downloads anything itself. */
fun openLink(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) { }
}

/** UI state of the "Check for updates" button. */
sealed interface UpdateUi {
    data object Idle : UpdateUi
    data object Checking : UpdateUi
    data class Done(val result: UpdateResult) : UpdateUi
}

/**
 * About: version, update check (manual, plus an opt-in daily check), license and source, the signing fingerprint
 * coaches can compare with the download page, the privacy policy and the web app.
 */
@Composable
fun AboutScreen(
    prefs: AppPrefs,
    initial: UpdateResult?,
    onResult: (UpdateResult) -> Unit,
    onBack: () -> Unit,
    support: SupportCopy = SupportCopy()
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var ui by remember { mutableStateOf<UpdateUi>(initial?.let { UpdateUi.Done(it) } ?: UpdateUi.Idle) }
    var auto by remember { mutableStateOf(prefs.autoUpdateCheck) }
    val fingerprint = remember { UpdateChecker.signingSha256(context) }
    val updateHost = remember { Uri.parse(BuildConfig.UPDATE_URL).host ?: BuildConfig.UPDATE_URL }
    val insets = WindowInsets.safeDrawing.asPaddingValues()
    val dir = LocalLayoutDirection.current

    fun check() {
        ui = UpdateUi.Checking
        scope.launch {
            val r = UpdateChecker.check()
            prefs.lastUpdateCheck = System.currentTimeMillis()
            ui = UpdateUi.Done(r); onResult(r)
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(start = insets.calculateStartPadding(dir), end = insets.calculateEndPadding(dir), top = insets.calculateTopPadding(), bottom = insets.calculateBottomPadding() + 24.dp)
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back") }
            Text("About", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
        }
        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(R.drawable.ic_brand_tile), null, Modifier.size(64.dp).clip(RoundedCornerShape(16.dp)))
                Column(Modifier.padding(start = 14.dp)) {
                    Text("OpenPitchAI", style = MaterialTheme.typography.titleLarge)
                    Text("Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                }
            }

            if (SupportGate.enabled(BuildConfig.DONATE_URL)) AboutCard(support.title) {
                Text(support.about, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                OutlinedButton(onClick = { openLink(context, BuildConfig.DONATE_URL) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Icon(Icons.Rounded.Favorite, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(support.aboutLink)
                }
            }

            AboutCard("Updates") {
                Text(
                    "OpenPitchAI is installed from its website, not an app store, so updates don't arrive by themselves. " +
                        "Check here; the app never downloads or installs anything on its own.",
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant
                )
                Button(onClick = ::check, enabled = ui != UpdateUi.Checking, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    if (ui == UpdateUi.Checking) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = cs.onPrimary)
                    else Icon(Icons.Rounded.SystemUpdate, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (ui == UpdateUi.Checking) "Checking…" else "Check for updates")
                }
                (ui as? UpdateUi.Done)?.let { UpdateOutcome(it.result) { url -> openLink(context, url) } }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Check automatically", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Once a day when the app opens. It only fetches a small file from $updateHost and sends no identifiers.",
                            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant
                        )
                    }
                    Switch(checked = auto, onCheckedChange = { auto = it; prefs.autoUpdateCheck = it },
                        modifier = Modifier.semantics { contentDescription = "Check for updates automatically" })
                }
            }

            AboutCard("Free software") {
                Text(
                    "OpenPitchAI is free and open source under the GNU General Public License v3.0. You may use, study, share " +
                        "and change it. The file format (schema) is MIT-licensed so any tool can read and write it.",
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant
                )
                LinkRow("Source code", BuildConfig.SOURCE_URL) { openLink(context, it) }
                LinkRow("GNU GPL v3.0 text", "https://www.gnu.org/licenses/gpl-3.0.html") { openLink(context, it) }
            }

            AboutCard("Is this the real app?") {
                Text(
                    "This copy is signed with the certificate below (SHA-256). It must match the fingerprint published on the " +
                        "download page. Updates only install over this copy if they carry the same signature.",
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant
                )
                SelectionContainer {
                    Text(
                        fingerprint?.chunked(8)?.joinToString(" ") ?: "Unavailable",
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium)
                    )
                }
                if (fingerprint != null) TextButton(onClick = { clipboard.setText(AnnotatedString(fingerprint)) }) {
                    Icon(Icons.Rounded.ContentCopy, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Copy fingerprint")
                }
            }

            AboutCard("Privacy") {
                Text(
                    "No accounts, no ads, no analytics. Your drills stay on this phone unless you share them, sync them with your " +
                        "team (end-to-end encrypted) or send a prompt to an AI provider you connected yourself.",
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant
                )
                LinkRow("Privacy policy", BuildConfig.PRIVACY_URL) { openLink(context, it) }
            }

            AboutCard("On iPhone or a computer?") {
                Text("Use the web app: same drills, same file format.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                LinkRow("Open the web app", BuildConfig.WEB_APP_URL) { openLink(context, it) }
            }
        }
    }
}

@Composable
private fun UpdateOutcome(result: UpdateResult, open: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    when (result) {
        is UpdateResult.UpToDate -> Text("You have the latest version.", style = MaterialTheme.typography.bodyMedium, color = cs.primary)
        is UpdateResult.Failed -> Text(result.message, style = MaterialTheme.typography.bodyMedium, color = cs.error)
        is UpdateResult.NeedsNewerAndroid -> Text(
            "Version ${result.info.versionName} is out, but it needs a newer Android than this phone has.",
            style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant
        )
        is UpdateResult.Available -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Version ${result.info.versionName} is available", style = MaterialTheme.typography.titleSmall)
            result.info.released?.let { Text("Released $it", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant) }
            result.info.changelog.take(12).forEach { line ->
                Row { Text("•  ", style = MaterialTheme.typography.bodySmall); Text(line, style = MaterialTheme.typography.bodySmall) }
            }
            OutlinedButton(onClick = { open(result.page) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text("Open the download page"); Spacer(Modifier.width(8.dp)); Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, Modifier.size(16.dp))
            }
            Text(
                "Download the APK there and open it. It installs over this version and keeps your drills.",
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun AboutCard(title: String, content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(DesignTokens.Chrome.CARD_RADIUS.dp), color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, LocalStudio.current.hairline), modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            content()
        }
    }
}

@Composable
private fun LinkRow(label: String, url: String, open: (String) -> Unit) {
    TextButton(onClick = { open(url) }, modifier = Modifier.heightIn(min = 48.dp)) {
        Text(label); Spacer(Modifier.width(6.dp)); Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, Modifier.size(16.dp))
    }
}
