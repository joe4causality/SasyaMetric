package com.plantsplat.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * Privacy texts. ARCORE_NOTICE is the disclosure Google requires from every app that uses Google Play Services for
 * AR (developers.google.com/ar/develop/privacy-requirements); it is shown on first start and on the About tab.
 * POLICY must match docs/play/privacy_policy.md (the copy posted on the web for the Play Store listing).
 */
object Privacy {
    const val ARCORE_NOTICE = "This application runs on Google Play Services for AR (ARCore), which is provided by " +
        "Google and governed by the Google Privacy Policy."
    const val GOOGLE_PRIVACY_URL = "https://policies.google.com/privacy"
    const val ARCORE_DATA_URL = "https://support.google.com/ar?p=how-google-play-services-for-ar-handles-your-data"
    const val POLICY_DATE = "27 November 2026"

    /** Short summary for the About tab and the first-start notice. */
    val SUMMARY = "${AppInfo.NAME} itself collects nothing: it has no internet permission, no accounts, no ads " +
        "and no analytics. Your photos, 3D models and measurements stay in the app's private storage on this phone " +
        "and leave it only when you share or export them yourself. Deleting a scan or uninstalling the app deletes them; " +
        "3D models you save to the Download folder (Save 3D model) stay until you delete them."

    val POLICY: List<Pair<String, String>> = listOf(
        "Who we are" to "${AppInfo.NAME} is research software for measuring plants in 3D on an Android phone, developed " +
            "by ${AppInfo.DEVELOPER}, ${AppInfo.AFFILIATION}. Contact: ${AppInfo.EMAIL}.",
        "What ${AppInfo.NAME} collects" to "Nothing. The app has no internet permission, no user accounts, no " +
            "advertising and no analytics. It does not send, sell or share any personal or sensitive data.",
        "Camera, sensors and your scans" to "The app uses the camera and motion sensors to record a scan of a plant. " +
            "The photos, camera positions, 3D models, segments and measurements are processed and stored only in the " +
            "app's private storage on your phone. They leave the phone only when you choose to share or export them " +
            "(Share ZIP, Share results), and then only to the app or person you pick. Save 3D model copies the " +
            "cropped, scaled 3D model to the phone's Download folder (Download/PLY_${AppInfo.NAME}), where other apps " +
            "on the phone can open it.",
        "Google Play Services for AR (ARCore)" to "$ARCORE_NOTICE ARCore is a separate Google service on your phone. " +
            "Google collects some data through it, such as device identifiers, diagnostics and how ARCore is used, " +
            "to provide and improve AR. See $ARCORE_DATA_URL and $GOOGLE_PRIVACY_URL.",
        "Notifications" to "Used only to show the progress of 3D training and to let you cancel it.",
        "Keeping and deleting data" to "Your data stays on your phone until you delete it. Deleting a scan removes " +
            "it and its models; uninstalling the app removes all of its data, except 3D models you saved to the " +
            "Download folder, which you can delete with any file manager. The developer holds no copy.",
        "Children" to "${AppInfo.NAME} is not directed at children.",
        "Changes" to "If this policy changes, the new version will be posted with a new date, in the app and on the " +
            "Google Play listing.",
    )
}

private const val PREFS = "sasyametric"
private const val NOTICE_KEY = "privacy_notice_v1"

/** Shown once, at first start: what stays on the phone, and the ARCore disclosure. */
@Composable
fun FirstRunNotice() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    var show by remember { mutableStateOf(!prefs.getBoolean(NOTICE_KEY, false)) }
    if (!show) return
    AlertDialog(
        onDismissRequest = {}, // must be confirmed
        title = { Text("Welcome to ${AppInfo.NAME}") },
        text = {
            Column(
                Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(Privacy.SUMMARY, style = MaterialTheme.typography.bodyMedium)
                Text(Privacy.ARCORE_NOTICE, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                TextButton(onClick = { openUrl(context, Privacy.ARCORE_DATA_URL) }) { Text("How ARCore handles your data") }
                TextButton(onClick = { openUrl(context, Privacy.GOOGLE_PRIVACY_URL) }) { Text("Google Privacy Policy") }
                Text("The full privacy policy is on the About tab.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                prefs.edit().putBoolean(NOTICE_KEY, true).apply()
                show = false
            }) { Text("OK") }
        },
    )
}

/** The full privacy policy, readable without internet. */
@Composable
fun PrivacyPolicyDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Privacy policy") },
        text = {
            Column(
                Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Effective ${Privacy.POLICY_DATE}", style = MaterialTheme.typography.bodySmall)
                Privacy.POLICY.forEach { (title, body) ->
                    Text(title, style = MaterialTheme.typography.titleSmall)
                    Text(body, style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

internal fun openUrl(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, "No web browser found. $url", Toast.LENGTH_LONG).show()
    }
}
