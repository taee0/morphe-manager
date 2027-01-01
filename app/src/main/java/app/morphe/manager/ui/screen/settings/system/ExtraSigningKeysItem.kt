package app.morphe.manager.ui.screen.settings.system

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.morphe.manager.domain.manager.ExtraSigningKeys
import app.morphe.manager.domain.repository.PatchBundleRepository
import app.morphe.manager.ui.screen.shared.SettingsItem
import app.morphe.manager.ui.screen.shared.ThemedIcon
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.rounded.Key
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

@Composable
fun ExtraSigningKeysItem() {
    val context = LocalContext.current
    val keys = koinInject<ExtraSigningKeys>()
    val sources = koinInject<PatchBundleRepository>()
    val metadata by sources.appMetadata.collectAsState()
    val scope = rememberCoroutineScope()
    var revision by remember { mutableIntStateOf(0) }
    var showKeys by remember { mutableStateOf(false) }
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
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            importUri = uri
            keyName = ""
            alias = ""
            password.clearText()
            storePassword.clearText()
            error = null
        }
    }

    SettingsItem(
        title = "Additional signing keys",
        subtitle = "Choose a key for each app",
        leadingContent = { ThemedIcon(icon = MaterialSymbols.Rounded.Key) },
        onClick = { showKeys = true }
    )

    if (showKeys) AlertDialog(
        onDismissRequest = { showKeys = false },
        title = { Text("Signing keys") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text("Morphe's existing key is the default. Choose another key for specific apps.")
                Spacer(Modifier.height(12.dp))
                profiles.forEach { key ->
                    Column(Modifier.fillMaxWidth().clickable {
                        query = ""
                        selected = key
                        showKeys = false
                    }.padding(vertical = 10.dp)) {
                        Text(key.name, style = MaterialTheme.typography.titleMedium)
                        Text(key.id.take(16).chunked(4).joinToString(" "), style = MaterialTheme.typography.bodySmall)
                        if (!key.available) Text("Reimport this key to use it", color = MaterialTheme.colorScheme.error)
                    }
                }
                if (profiles.isEmpty()) Text("No additional keys yet.")
                Spacer(Modifier.height(12.dp))
                Text("Keep a backup of each key. Changing an app's key can prevent updates.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = { picker.launch(arrayOf("*/*")) }) { Text("Add key") } },
        dismissButton = { TextButton(onClick = { showKeys = false }) { Text("Done") } }
    )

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

    selected?.let { key ->
        LaunchedEffect(key.id) {
            installed = withContext(Dispatchers.IO) {
                val pm = context.packageManager
                @Suppress("DEPRECATION")
                pm.getInstalledApplications(0).mapNotNull { app ->
                    runCatching { app.packageName to pm.getApplicationLabel(app).toString() }.getOrNull()
                }.toMap()
            }
        }
        val allApps = remember(installed, metadata) {
            (installed + metadata.mapValues { (packageName, info) -> info.displayName ?: packageName })
                .toList().sortedBy { it.second.lowercase() }
        }
        AlertDialog(
            onDismissRequest = { selected = null; showKeys = true },
            title = { Text(key.name) },
            text = {
                Column {
                    Text("Select the apps that use this key. Other apps use their assigned key or the Morphe default.")
                    OutlinedTextField(value = query, onValueChange = { query = it }, label = { Text("Find an app") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    val filtered = remember(allApps, query) {
                        allApps.filter { (pkg, label) -> label.contains(query, true) || pkg.contains(query, true) }
                    }
                    LazyColumn(Modifier.heightIn(max = 400.dp)) {
                        items(filtered, key = { it.first }) { (pkg, label) ->
                                val assigned = remember(pkg, revision) { keys.assigned(pkg) }
                                Row(Modifier.fillMaxWidth().clickable {
                                    keys.assign(pkg, if (assigned == key.id) null else key.id)
                                    revision++
                                }.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Checkbox(checked = assigned == key.id, onCheckedChange = {
                                        keys.assign(pkg, if (it) key.id else null)
                                        revision++
                                    })
                                    Column(Modifier.weight(1f)) {
                                        Text(label)
                                        if (assigned != null && assigned != key.id) Text("Uses another key", style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { selected = null; showKeys = true }) { Text("Done") } }
        )
    }
}
