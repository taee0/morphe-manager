package app.morphe.manager.ui.screen.settings.system

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.morphe.manager.R
import app.morphe.manager.domain.manager.ExtraSigningKeys
import app.morphe.manager.domain.repository.PatchBundleRepository
import app.morphe.manager.ui.screen.shared.*
import app.morphe.manager.util.KEYSTORE_MIME_TYPES
import app.morphe.manager.util.WILDCARD_MIMETYPE
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.Add
import com.composables.icons.materialsymbols.rounded.Key
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

@Composable
fun ExtraSigningKeysPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val keys = koinInject<ExtraSigningKeys>()
    val sources = koinInject<PatchBundleRepository>()
    val metadata by sources.appMetadata.collectAsState()
    val scope = rememberCoroutineScope()
    var revision by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf<ExtraSigningKeys.Key?>(null) }
    var importUri by remember { mutableStateOf<Uri?>(null) }
    var keyName by remember { mutableStateOf("") }
    var alias by remember { mutableStateOf("") }
    val password = rememberTextFieldState()
    val storePassword = rememberTextFieldState()
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var installed by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var profiles by remember { mutableStateOf<List<ExtraSigningKeys.Key>>(emptyList()) }
    LaunchedEffect(revision) { profiles = withContext(Dispatchers.IO) { keys.keys() } }
    LaunchedEffect(selected?.id) {
        if (selected != null) installed = withContext(Dispatchers.IO) {
            val pm = context.packageManager
            @Suppress("DEPRECATION")
            val launchable = listOf(Intent.CATEGORY_LAUNCHER, Intent.CATEGORY_LEANBACK_LAUNCHER)
                .flatMap { category ->
                    pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category), 0)
                }.map { it.activityInfo.packageName }.toSet()
            @Suppress("DEPRECATION")
            pm.getInstalledApplications(0)
                .filter { it.flags and ApplicationInfo.FLAG_SYSTEM == 0 || it.packageName in launchable }
                .mapNotNull { app ->
                    runCatching { app.packageName to pm.getApplicationLabel(app).toString() }.getOrNull()
                }.toMap()
        }
    }
    val picker = rememberAdaptiveFilePicker(
        mimeTypes = arrayOf(WILDCARD_MIMETYPE),
        customPickerMimeTypes = KEYSTORE_MIME_TYPES,
        onResult = { uri ->
            if (uri != null) {
                importUri = uri
                keyName = ""
                alias = ""
                password.clearText()
                storePassword.clearText()
                error = null
            }
        }
    )

    fun back() {
        if (selected != null) {
            selected = null
            query = ""
        } else onBack()
    }
    BackHandler(enabled = selected != null) { back() }
    SubpageScaffold(
        title = selected?.name ?: stringResource(R.string.settings_additional_signing_keys),
        onBack = { back() }
    ) {
        SettingsColumn {
            val key = selected
            if (key == null) {
                SettingsGroup {
                    profiles.forEach { profile ->
                        key(profile.id) {
                            SettingsItem(
                                onClick = { query = ""; selected = profile },
                                title = profile.name,
                                icon = MaterialSymbols.Rounded.Key,
                                subtitle = if (profile.available) {
                                    profile.id.take(16).chunked(4).joinToString(" ")
                                } else "Reimport this key to use it"
                            )
                        }
                    }
                    SettingsItem(
                        onClick = picker,
                        title = "Add key",
                        icon = MaterialSymbols.Rounded.Add,
                        subtitle = "Import a signing key"
                    )
                }
                SettingsFooter("Morphe's existing key is the default. Keep a backup of each key. Changing an app's key can prevent updates.")
            } else {
                val allApps = remember(installed, metadata) {
                    (installed + metadata.mapValues { (packageName, info) -> info.displayName ?: packageName })
                        .toList().sortedBy { it.second.lowercase() }
                }
                val filtered = remember(allApps, query) {
                    allApps.filter { (pkg, label) -> label.contains(query, true) || pkg.contains(query, true) }
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Find an app") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                SettingsGroup {
                    filtered.forEach { (pkg, label) ->
                        key(pkg) {
                            val assigned = remember(pkg, revision) { keys.assigned(pkg) }
                            SettingsSwitchItem(
                                checked = assigned == key.id,
                                onToggle = {
                                    keys.assign(pkg, if (assigned == key.id) null else key.id)
                                    revision++
                                },
                                title = label,
                                subtitle = if (assigned != null && assigned != key.id) "$pkg\nUses another key" else pkg,
                                leadingContent = {
                                    AppIcon(packageName = pkg, contentDescription = null, modifier = Modifier.size(40.dp))
                                }
                            )
                        }
                    }
                }
                SettingsFooter("Selected apps use this key. Other apps use their assigned key or the Morphe default.")
            }
        }
    }

    if (importUri != null) AlertDialog(
        onDismissRequest = { if (!busy) { importUri = null; password.clearText(); storePassword.clearText() } },
        title = { Text("Add signing key") },
        text = {
            Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = keyName, onValueChange = { keyName = it }, label = { Text("Name") }, singleLine = true)
                OutlinedTextField(value = alias, onValueChange = { alias = it }, label = { Text("Key alias") }, singleLine = true)
                OutlinedSecureTextField(state = password, label = { Text("Key password") }, modifier = Modifier.fillMaxWidth())
                OutlinedSecureTextField(state = storePassword, label = { Text("Keystore password, if different") }, modifier = Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && keyName.isNotBlank() && alias.isNotBlank(), onClick = {
                val uri = importUri ?: return@TextButton
                busy = true
                error = null
                scope.launch {
                    val result = runCatching { keys.import(uri, keyName, alias, password.text.toString(), storePassword.text.toString()) }
                    busy = false
                    result.onSuccess {
                        revision++
                        importUri = null
                        password.clearText()
                        storePassword.clearText()
                    }.onFailure { error = "Could not open this key. Check the file, alias, and password." }
                }
            }) { Text(if (busy) "Adding..." else "Add") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = { importUri = null; password.clearText(); storePassword.clearText() }) { Text("Cancel") } }
    )
}
