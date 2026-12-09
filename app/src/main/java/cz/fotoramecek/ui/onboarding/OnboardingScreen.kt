package cz.fotoramecek.ui.onboarding

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import cz.fotoramecek.FrameApp
import cz.fotoramecek.R
import cz.fotoramecek.system.HomeMode
import cz.fotoramecek.ui.common.rememberSourcePickers
import kotlinx.coroutines.launch

/** Průvodce prvním spuštěním; každý krok jde přeskočit. */
@Composable
fun OnboardingScreen(app: FrameApp, onFinish: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by app.settings.settings.collectAsState(initial = null)
    val library by app.photos.state.collectAsState()
    val pickers = rememberSourcePickers(app)
    val s = settings ?: return

    Scaffold { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(stringResource(R.string.onboarding_title), style = MaterialTheme.typography.headlineMedium)
                Text(stringResource(R.string.onboarding_intro), style = MaterialTheme.typography.bodyLarge)

                Step(1, R.string.onboarding_photos_title, R.string.onboarding_photos_body) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(onClick = pickers.pickFolder) { Text(stringResource(R.string.folder_add)) }
                        OutlinedButton(onClick = pickers.pickPhotos) { Text(stringResource(R.string.add_photos)) }
                    }
                    Text(
                        stringResource(R.string.onboarding_photos_status, s.folders.size, library.displayable.size),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Step(2, R.string.onboarding_clock_title, R.string.onboarding_clock_body) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Switch(checked = s.showTime, onCheckedChange = { v -> scope.launch { app.settings.update { it.copy(showTime = v) } } })
                        Text(stringResource(R.string.show_time))
                    }
                }

                Step(3, R.string.onboarding_start_title, R.string.onboarding_start_body) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = {
                            HomeMode.setEnabled(context, true)
                            HomeMode.openHomeSettings(context)
                        }) { Text(stringResource(R.string.onboarding_start_home)) }
                        FilledTonalButton(onClick = {
                            runCatching { context.startActivity(Intent(Settings.ACTION_DREAM_SETTINGS)) }
                        }) { Text(stringResource(R.string.onboarding_start_dream)) }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Switch(checked = s.autostartOnBoot, onCheckedChange = { v -> scope.launch { app.settings.update { it.copy(autostartOnBoot = v) } } })
                            Text(stringResource(R.string.autostart))
                        }
                    }
                }

                Button(
                    onClick = {
                        scope.launch {
                            app.settings.update { it.copy(onboardingDone = true) }
                            onFinish()
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.onboarding_start)) }
            }
        }
    }
}

@Composable
private fun Step(number: Int, title: Int, body: Int, content: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(20.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("$number. " + stringResource(title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(body), style = MaterialTheme.typography.bodyMedium)
            content()
        }
    }
}
