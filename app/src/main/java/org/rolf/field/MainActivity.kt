package org.rolf.field

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import org.rolf.field.core.designsystem.RolfFieldTheme
import org.rolf.field.feature.nav.RolfApp

/**
 * AppCompatActivity (not ComponentActivity) so per-app EN/FR locale switching
 * via AppCompatDelegate.setApplicationLocales persists on Android 10–12.
 */
class MainActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            RolfFieldTheme {
                RolfApp()
            }
        }
    }
}
