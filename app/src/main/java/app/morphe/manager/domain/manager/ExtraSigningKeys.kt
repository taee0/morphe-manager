package app.morphe.manager.domain.manager

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import app.morphe.manager.util.JksKeyStoreParser
import app.morphe.manager.util.sha256Fingerprint
import app.morphe.patcher.apk.ApkSigner
import app.morphe.patcher.apk.ApkUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.ByteArrayOutputStream
import java.security.MessageDigest

/** Additional keys never replace the manager's original signing key. */
class ExtraSigningKeys private constructor(context: Context, private val testSecrets: SharedPreferences?) {
    constructor(context: Context) : this(context, null)
    private val app = context.applicationContext
    private val dir = app.getDir("signing", Context.MODE_PRIVATE).resolve("extra").apply { mkdirs() }
    private val state = app.getSharedPreferences("extra_signing_keys", Context.MODE_PRIVATE)
    private val secrets by lazy {
        testSecrets ?: run {
        val master = MasterKey.Builder(app).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(
            app, "extra_signing_secrets", master,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
        }
    }

    data class Key(val id: String, val name: String, val available: Boolean)
    data class ImportResult(val id: String, val fingerprint: String)

    fun keys(): List<Key> = state.all.entries.asSequence()
        .filter { it.key.startsWith("key_") && it.value is String }
        .map { (key, value) ->
            val id = key.removePrefix("key_")
            Key(id, value as String, file(id).isFile && runCatching { secrets.contains("alias_$id") && secrets.contains("pass_$id") }.getOrDefault(false))
        }.sortedBy { it.name.lowercase() }.toList()

    fun assigned(packageName: String): String? = state.getString("app_$packageName", null)

    fun assign(packageName: String, id: String?) {
        require(packageName.isNotBlank())
        if (id != null) require(state.contains("key_$id"))
        state.edit().apply {
            if (id == null) remove("app_$packageName") else putString("app_$packageName", id)
        }.commit().also { check(it) { "Could not save the app's signing key" } }
    }

    suspend fun import(uri: Uri, name: String, alias: String, pass: String, storePass: String = ""): ImportResult = lock.withLock {
        withContext(Dispatchers.IO) {
            require(name.isNotBlank() && alias.isNotBlank()) { "Enter a name and key alias" }
            val data = app.contentResolver.openInputStream(uri)?.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    require(out.size() + count <= 2 * 1024 * 1024) { "Key file is too large" }
                    out.write(buffer, 0, count)
                }
                out.toByteArray()
            } ?: error("Could not open the key file")
            val isJks = ApkSigner.KeyStoreType.of(data) == ApkSigner.KeyStoreType.JKS
            val converted = if (isJks) JksKeyStoreParser.toPkcs12(data, pass) else data
            val actualStorePass = if (isJks) "" else storePass
            val temp = File.createTempFile("key-", ".tmp", dir)
            try {
                temp.writeBytes(converted)
                val store = ApkUtils.readKeyStore(ApkUtils.KeyStoreDetails(temp, keyStorePassword = actualStorePass.ifEmpty { null }, alias = alias, password = pass))
                val resolved = if (store.containsAlias(alias)) alias
                    else store.aliases().asSequence().firstOrNull { it.equals(alias, ignoreCase = true) }
                        ?: error("Key alias not found")
                ApkSigner.readPrivateKeyCertificatePair(store, resolved, pass)
                val cert = requireNotNull(store.getCertificate(resolved))
                val id = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
                    .joinToString("") { "%02x".format(it.toInt() and 255) }
                val destination = file(id)
                check(temp.renameTo(destination)) { "Could not save the key file" }
                check(secrets.edit().putString("alias_$id", resolved).putString("pass_$id", pass)
                    .putString("store_$id", actualStorePass).commit())
                check(state.edit().putString("key_$id", name.trim()).commit())
                ImportResult(id, id.chunked(2).joinToString(":"))
            } finally {
                temp.delete()
            }
        }
    }

    suspend fun signIfAssigned(apk: File, packageName: String): Boolean = signWithKey(apk, assigned(packageName))

    suspend fun signWithKey(apk: File, selectedId: String?): Boolean = lock.withLock {
        withContext(Dispatchers.IO) {
            val id = selectedId ?: return@withContext false
            check(state.contains("key_$id")) { "The assigned signing key is missing. Reimport it before patching." }
            val file = file(id)
            check(file.isFile) { "The assigned signing key is unavailable. Reimport it before patching." }
            val alias = secrets.getString("alias_$id", null)
            val pass = secrets.getString("pass_$id", null)
            check(file.isFile && alias != null && pass != null) {
                "The assigned signing key is unavailable. Reimport it before patching."
            }
            val storePass = secrets.getString("store_$id", "").orEmpty()
            val details = ApkUtils.KeyStoreDetails(file, keyStorePassword = storePass.ifEmpty { null }, alias = alias, password = pass)
            val store = ApkUtils.readKeyStore(details)
            val pair = ApkSigner.readPrivateKeyCertificatePair(store, alias, pass)
            check(pair.certificate.encoded.sha256Fingerprint() == id) { "The signing key does not match its saved identity." }
            val signer = ApkSigner.newApkSigner(alias, pair)
            signer.signApk(apk, apk, Build.VERSION.SDK_INT)
            true
        }
    }

    private fun file(id: String): File {
        require(id.matches(Regex("[0-9a-f]{64}")))
        return dir.resolve("$id.p12")
    }

    companion object {
        internal fun forTest(context: Context, secrets: SharedPreferences) = ExtraSigningKeys(context, secrets)
        private val lock = Mutex()
    }
}
