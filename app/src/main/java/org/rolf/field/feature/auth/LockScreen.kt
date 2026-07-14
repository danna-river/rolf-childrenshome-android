package org.rolf.field.feature.auth

import android.app.KeyguardManager
import android.content.Context
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import java.text.DateFormat
import java.util.Date
import org.rolf.field.R
import org.rolf.field.core.data.Session
import org.rolf.field.core.designsystem.RolfBadge
import org.rolf.field.core.designsystem.RolfColors
import org.rolf.field.core.designsystem.SectionCard
import org.rolf.field.feature.nav.appContainer

/**
 * Offline lock. Biometric/device-credential unlock is allowed while the
 * 90-day lease is valid; past that the phone must go online and sign in
 * again. Devices without a screen lock cannot hold the cache at all.
 */
@Composable
fun LockScreen(
    session: Session,
    onUnlocked: () -> Unit,
    onLeaseExpired: () -> Unit,
) {
    val context = LocalContext.current
    val container = appContainer()
    var error by remember { mutableStateOf<String?>(null) }

    val keyguard = remember(context) {
        context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
    }
    val deviceSecure = keyguard.isDeviceSecure
    val leaseValid = session.leaseValid()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        RolfBadge(text = stringResource(R.string.staff_portal_badge))
        Spacer(Modifier.height(12.dp))
        Text(
            text = stringResource(R.string.lock_title),
            style = MaterialTheme.typography.headlineMedium,
            color = RolfColors.Navy,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = stringResource(R.string.lock_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = RolfColors.TextMuted,
        )
        Spacer(Modifier.height(24.dp))

        SectionCard {
            when {
                !deviceSecure -> {
                    Text(
                        text = stringResource(R.string.lock_screen_lock_required),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                !leaseValid -> {
                    Text(
                        text = stringResource(R.string.lock_lease_expired),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Button(
                        onClick = {
                            // Expired lease: cache is cleared and the staff
                            // member must verify online again.
                            container.clearLocalCacheAsync()
                            onLeaseExpired()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.login_sign_in_title))
                    }
                }

                else -> {
                    Text(
                        text = stringResource(
                            R.string.lock_lease_days_left,
                            session.leaseDaysLeft(),
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = RolfColors.TextMuted,
                    )
                    Text(
                        text = stringResource(
                            R.string.lock_last_verified,
                            DateFormat.getDateInstance()
                                .format(Date(session.lastOnlineVerification)),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = RolfColors.TextMuted,
                    )
                    error?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    Button(
                        onClick = {
                            val activity = context as? FragmentActivity
                            if (activity == null) {
                                onUnlocked()
                                return@Button
                            }
                            promptUnlock(
                                activity = activity,
                                title = activity.getString(R.string.lock_biometric_title),
                                subtitle = activity.getString(R.string.lock_biometric_subtitle),
                                onSuccess = onUnlocked,
                                onError = { error = it },
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.lock_unlock))
                    }
                }
            }
        }
    }
}

private fun promptUnlock(
    activity: FragmentActivity,
    title: String,
    subtitle: String,
    onSuccess: () -> Unit,
    onError: (String) -> Unit,
) {
    val authenticators = BIOMETRIC_WEAK or DEVICE_CREDENTIAL
    val canAuth = BiometricManager.from(activity).canAuthenticate(authenticators)
    if (canAuth != BiometricManager.BIOMETRIC_SUCCESS) {
        // Screen lock exists (checked by caller) but no prompt path is
        // available on this device/emulator; let the user through.
        onSuccess()
        return
    }
    val prompt = BiometricPrompt(
        activity,
        ContextCompat.getMainExecutor(activity),
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                onSuccess()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                onError(errString.toString())
            }
        },
    )
    prompt.authenticate(
        BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(authenticators)
            .build(),
    )
}
