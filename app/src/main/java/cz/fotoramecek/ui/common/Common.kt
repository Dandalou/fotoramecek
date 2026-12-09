package cz.fotoramecek.ui.common

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import cz.fotoramecek.FrameApp
import cz.fotoramecek.R
import cz.fotoramecek.core.PinAttemptLimiter
import cz.fotoramecek.core.PinHasher
import cz.fotoramecek.data.FolderConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Systémový vzhled Material 3; na Androidu 12+ barvy podle tapety. */
@Composable
fun FrameTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

/** Výběr složky (SAF) a fotek (Photo Picker) sdílený nastavením, průvodcem a knihovnou. */
class SourcePickers(val pickFolder: () -> Unit, val pickPhotos: () -> Unit)

@Composable
fun rememberSourcePickers(app: FrameApp, onChanged: () -> Unit = {}): SourcePickers {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val folderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
        runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
        val name = folderName(context.contentResolver, uri)
        scope.launch {
            app.settings.update { s ->
                if (s.folders.any { it.treeUri == uri.toString() }) {
                    s
                } else {
                    s.copy(folders = s.folders + FolderConfig(treeUri = uri.toString(), name = name))
                }
            }
            app.photos.scan()
            onChanged()
        }
    }

    val photoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        Toast.makeText(context, context.getString(R.string.import_running, uris.size), Toast.LENGTH_SHORT).show()
        scope.launch {
            val result = app.photos.importToLibrary(uris)
            Toast.makeText(context, importMessage(context, result), Toast.LENGTH_LONG).show()
            onChanged()
        }
    }

    return remember(folderLauncher, photoLauncher) {
        SourcePickers(
            pickFolder = { folderLauncher.launch(PICTURES_INITIAL_URI) },
            pickPhotos = {
                photoLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
        )
    }
}

fun importMessage(context: android.content.Context, r: cz.fotoramecek.data.ImportResult): String = buildString {
    append(context.getString(R.string.import_done, r.imported))
    if (r.unsupported > 0) append(" ").append(context.getString(R.string.import_unsupported, r.unsupported))
    if (r.failed > 0) append(" ").append(context.getString(R.string.import_failed, r.failed))
    if (r.noSpace) append(" ").append(context.getString(R.string.import_no_space))
}

/** Složka Obrázky jako výchozí místo výběru (EXTRA_INITIAL_URI, Android 8+). */
private val PICTURES_INITIAL_URI: Uri =
    DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Pictures")

private fun folderName(resolver: android.content.ContentResolver, tree: Uri): String = runCatching {
    val doc = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
    resolver.query(doc, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }
}.getOrNull() ?: tree.lastPathSegment?.substringAfterLast(':').orEmpty()

/** Omezovač pokusů žije po celou dobu běhu procesu. */
private val pinLimiter = PinAttemptLimiter()

/**
 * Dialog pro zadání PINu. [onSuccess] se zavolá po správném PINu.
 * Po 5 chybných pokusech následuje minuta čekání.
 */
@Composable
fun PinDialog(storedHash: String, onSuccess: () -> Unit, onDismiss: () -> Unit) {
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var lockLeft by remember { mutableLongStateOf(pinLimiter.remainingLockMillis(System.currentTimeMillis())) }
    var checking by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val wrong = stringResource(R.string.pin_wrong)

    LaunchedEffect(lockLeft > 0) {
        while (lockLeft > 0) {
            delay(1000)
            lockLeft = pinLimiter.remainingLockMillis(System.currentTimeMillis())
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pin_enter_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = pin,
                    onValueChange = { v -> pin = v.filter { it.isDigit() }.take(6); error = null },
                    singleLine = true,
                    enabled = lockLeft == 0L && !checking,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    label = { Text(stringResource(R.string.pin_label)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                when {
                    lockLeft > 0 -> Text(
                        stringResource(R.string.pin_locked, (lockLeft / 1000).toInt() + 1),
                        color = MaterialTheme.colorScheme.error,
                    )
                    error != null -> Text(error!!, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = pin.length >= 4 && lockLeft == 0L && !checking,
                onClick = {
                    checking = true
                    scope.launch {
                        val ok = withContext(Dispatchers.Default) { PinHasher.verify(pin, storedHash) }
                        checking = false
                        if (ok) {
                            pinLimiter.onSuccess()
                            onSuccess()
                        } else {
                            val now = System.currentTimeMillis()
                            pinLimiter.onFailure(now)
                            lockLeft = pinLimiter.remainingLockMillis(now)
                            error = wrong
                            pin = ""
                        }
                    }
                },
            ) { Text(stringResource(R.string.action_ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** Dialog pro nastavení nového PINu (dvakrát zadat). */
@Composable
fun SetPinDialog(onSet: (String) -> Unit, onDismiss: () -> Unit) {
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    val valid = PinHasher.isValidPin(first) && first == second
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pin_set_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.pin_set_body), style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = first, onValueChange = { v -> first = v.filter { it.isDigit() }.take(6) },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    label = { Text(stringResource(R.string.pin_label)) }, modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = second, onValueChange = { v -> second = v.filter { it.isDigit() }.take(6) },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    label = { Text(stringResource(R.string.pin_repeat)) }, modifier = Modifier.fillMaxWidth(),
                    isError = second.isNotEmpty() && second != first,
                )
            }
        },
        confirmButton = { TextButton(enabled = valid, onClick = { onSet(first) }) { Text(stringResource(R.string.action_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** Dialog s výběrem jedné možnosti (radio). */
@Composable
fun <T> ChoiceDialog(
    title: String,
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                options.forEach { option ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .selectable(selected = option == selected, role = Role.RadioButton, onClick = { onSelect(option) })
                            .padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        RadioButton(selected = option == selected, onClick = null)
                        Text(label(option), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } },
    )
}
