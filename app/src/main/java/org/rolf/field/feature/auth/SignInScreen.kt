package org.rolf.field.feature.auth

import android.os.Build
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import kotlinx.coroutines.launch
import org.rolf.field.R
import org.rolf.field.core.designsystem.RolfBadge
import org.rolf.field.core.designsystem.RolfColors
import org.rolf.field.core.designsystem.SectionCard
import org.rolf.field.core.sync.SyncResult
import org.rolf.field.feature.nav.appContainer

/**
 * Online sign-in + device enrollment. The mock API accepts any credentials;
 * the real implementation exchanges them for a Supabase session first. The
 * first successful bootstrap enrolls the phone and fills the offline cache.
 */
@Composable
fun SignInScreen(onSignedIn: () -> Unit) {
    val container = appContainer()
    val scope = rememberCoroutineScope()

    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val genericError = stringResource(R.string.login_error_generic)
    val offlineError = stringResource(R.string.login_offline_required)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        RolfBadge(text = stringResource(R.string.staff_portal_badge))
        Spacer(Modifier.height(12.dp))
        Text(
            text = stringResource(R.string.brand_name),
            style = MaterialTheme.typography.headlineMedium,
            color = RolfColors.Navy,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = stringResource(R.string.login_sign_in_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = RolfColors.TextMuted,
        )
        Spacer(Modifier.height(24.dp))

        SectionCard(title = stringResource(R.string.login_sign_in_title)) {
            OutlinedTextField(
                value = email,
                onValueChange = { email = it },
                label = { Text(stringResource(R.string.login_email)) },
                placeholder = { Text(stringResource(R.string.login_email_placeholder)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text(stringResource(R.string.login_password)) },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            error?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Text(
                text = stringResource(R.string.login_offline_required),
                style = MaterialTheme.typography.bodySmall,
                color = RolfColors.TextMuted,
            )
            Button(
                onClick = {
                    if (busy) return@Button
                    if (email.isBlank() || password.isBlank()) {
                        error = genericError
                        return@Button
                    }
                    busy = true
                    error = null
                    scope.launch {
                        val result = runCatching {
                            if (container.usesRealApi) {
                                container.authRepository.signIn(email.trim(), password)
                            }
                            container.syncEngine.runSync(
                                deviceLabel = "${Build.MANUFACTURER} ${Build.MODEL}",
                                appVersion = container.appVersionName,
                            )
                        }.getOrElse {
                            busy = false
                            error = it.message ?: genericError
                            return@launch
                        }
                        busy = false
                        when (result) {
                            is SyncResult.Success -> onSignedIn()
                            is SyncResult.Revoked -> error = genericError
                            is SyncResult.Unavailable -> error = offlineError
                        }
                    }
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    if (busy) stringResource(R.string.login_signing_in)
                    else stringResource(R.string.login_submit),
                )
            }
        }

        Spacer(Modifier.height(20.dp))
        LanguageToggle()
    }
}

/** EN/FR switcher; chrome-only, stored child content is never translated. */
@Composable
fun LanguageToggle() {
    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = {
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("en"))
        }) {
            Text(stringResource(R.string.language_english))
        }
        Text("·", color = RolfColors.TextMuted)
        TextButton(onClick = {
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("fr"))
        }) {
            Text(stringResource(R.string.language_french))
        }
    }
}
