package org.rolf.field.feature.media

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.webkit.MimeTypeMap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File
import kotlinx.coroutines.launch
import org.rolf.field.R

/*
 * Shared camera/gallery capture plumbing for every screen that attaches media
 * (profile edit, media library extras, intake form answers). Captures land in
 * the app-private capture cache and flow through MediaRepository's
 * encrypt-and-queue path.
 */

/**
 * Runs [action] immediately if CAMERA is already granted; otherwise requests
 * it first and runs [action] only on grant. Camera intents are declared in
 * the manifest but are a dangerous permission on API 23+ — launching them
 * without this gate throws a SecurityException back into the caller on most
 * devices, which is what crashed Take Photo/Record Video.
 *
 * On denial a snackbar offers a shortcut to app settings: once the user has
 * denied twice the system stops showing the dialog, so without it the camera
 * buttons would silently do nothing.
 */
@Composable
fun rememberCameraGate(snackbarHostState: SnackbarHostState): (() -> Unit) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val deniedMessage = stringResource(R.string.media_camera_permission_denied)
    val settingsLabel = stringResource(R.string.media_open_settings)
    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            pendingAction?.invoke()
        } else {
            scope.launch {
                val result = snackbarHostState.showSnackbar(
                    message = deniedMessage,
                    actionLabel = settingsLabel,
                )
                if (result == SnackbarResult.ActionPerformed) {
                    context.startActivity(
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null),
                        ),
                    )
                }
            }
        }
        pendingAction = null
    }
    return { action ->
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) {
            action()
        } else {
            pendingAction = action
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }
}

/** Creates an empty capture-cache file plus the FileProvider uri camera apps write to. */
fun newCaptureFile(context: Context, prefix: String, extension: String): Pair<File, Uri> {
    val dir = File(context.cacheDir, "capture").apply { mkdirs() }
    val file = File(dir, "$prefix-${System.currentTimeMillis()}.$extension")
    val uri = FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        file,
    )
    return file to uri
}

/** Copies a gallery pick into the app's private capture cache so it can flow through the same encrypt-and-queue path as a camera capture. */
fun copyUriToCacheFile(context: Context, uri: Uri, prefix: String, fallbackExtension: String): File? {
    val mimeType = context.contentResolver.getType(uri)
    val extension = mimeType?.let(MimeTypeMap.getSingleton()::getExtensionFromMimeType) ?: fallbackExtension
    val dir = File(context.cacheDir, "capture").apply { mkdirs() }
    val file = File(dir, "$prefix-${System.currentTimeMillis()}.$extension")
    return runCatching {
        val input = context.contentResolver.openInputStream(uri) ?: return null
        input.use { source -> file.outputStream().use { output -> source.copyTo(output) } }
        file
    }.getOrNull()
}
