package app.morphe.manager.domain.manager

import android.app.Application
import android.content.Context
import android.net.Uri
import com.android.apksig.ApkVerifier
import com.reandroid.arsc.chunk.xml.AndroidManifestBlock
import app.morphe.patcher.apk.ApkSigner
import java.util.Date
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ExtraSigningKeysTest {
    private val context = RuntimeEnvironment.getApplication()
    private val prefs = context.getSharedPreferences("extra_signing_keys", Context.MODE_PRIVATE)
    private val secretPrefs = context.getSharedPreferences("test_extra_secrets", Context.MODE_PRIVATE)
    private val keys = ExtraSigningKeys.forTest(context, secretPrefs)
    private val id = "a".repeat(64)

    @Before
    fun reset() { prefs.edit().clear().commit(); secretPrefs.edit().clear().commit() }

    @Test
    fun `unassigned apps use the existing signer`() = runBlocking {
        assertFalse(keys.signIfAssigned(File(context.cacheDir, "unused.apk"), "com.example.app"))
    }

    @Test
    fun `assignments are isolated by app and can return to default`() {
        prefs.edit().putString("key_$id", "Work").commit()
        keys.assign("com.example.one", id)
        assertEquals(id, keys.assigned("com.example.one"))
        assertNull(keys.assigned("com.example.two"))
        keys.assign("com.example.one", null)
        assertNull(keys.assigned("com.example.one"))
    }

    @Test
    fun `missing assigned key stops signing instead of falling back`() = runBlocking {
        prefs.edit().putString("key_$id", "Work").putString("app_com.example.one", id).commit()
        val result = runCatching { keys.signIfAssigned(File(context.cacheDir, "unused.apk"), "com.example.one") }
        assertTrue(result.isFailure)
        assertContains(result.exceptionOrNull()?.message.orEmpty(), "Reimport")
    }

    @Test
    fun `unknown keys cannot be assigned`() {
        assertFailsWith<IllegalArgumentException> { keys.assign("com.example.one", id) }
    }
    @Test
    fun `two imported keys sign their assigned apps with distinct certificates`() = runBlocking {
        fun testKey(name: String): Pair<ApkSigner.PrivateKeyCertificatePair, File> {
            val pair = ApkSigner.newPrivateKeyCertificatePair(name, Date(System.currentTimeMillis() + 86400000L))
            val file = File.createTempFile("test-key", ".p12", context.cacheDir)
            file.outputStream().use { ApkSigner.writeKeyStore(it, "testpass", mapOf("test" to pair)) }
            return pair to file
        }
        fun apk(packageName: String): File = File.createTempFile("test-app", ".apk", context.cacheDir).apply {
            val manifest = AndroidManifestBlock.empty().run {
                this.packageName = packageName
                setVersionCode(1)
                minSdkVersion = 26
                getOrCreateApplicationElement()
                refreshFull()
                bytes
            }
            ZipOutputStream(outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("AndroidManifest.xml"))
                zip.write(manifest)
                zip.closeEntry()
            }
        }
        val (firstPair, firstFile) = testKey("First test")
        val (secondPair, secondFile) = testKey("Second test")
        val first = keys.import(Uri.fromFile(firstFile), "First", "test", "testpass")
        val second = keys.import(Uri.fromFile(secondFile), "Second", "test", "testpass")
        assertNotEquals(first.id, second.id)
        keys.assign("com.example.first", first.id)
        keys.assign("com.example.second", second.id)
        val firstApk = apk("com.example.first")
        val secondApk = apk("com.example.second")
        assertTrue(keys.signIfAssigned(firstApk, "com.example.first"))
        assertTrue(keys.signIfAssigned(secondApk, "com.example.second"))
        val firstResult = ApkVerifier.Builder(firstApk).setMinCheckedPlatformVersion(26).build().verify()
        val secondResult = ApkVerifier.Builder(secondApk).setMinCheckedPlatformVersion(26).build().verify()
        assertTrue(firstResult.isVerified, firstResult.errors.toString())
        assertTrue(secondResult.isVerified, secondResult.errors.toString())
        assertContentEquals(firstPair.certificate.encoded, firstResult.signerCertificates.single().encoded)
        assertContentEquals(secondPair.certificate.encoded, secondResult.signerCertificates.single().encoded)

        // The choice made at the start of a run remains fixed if an assignment changes later.
        keys.assign("com.example.first", second.id)
        val pinnedApk = apk("com.example.first")
        assertTrue(keys.signWithKey(pinnedApk, first.id))
        val pinned = ApkVerifier.Builder(pinnedApk).setMinCheckedPlatformVersion(26).build().verify()
        assertTrue(pinned.isVerified)
        assertContentEquals(firstPair.certificate.encoded, pinned.signerCertificates.single().encoded)

        // A replaced or corrupted key file cannot silently sign under another identity.
        val stored = context.getDir("signing", Context.MODE_PRIVATE).resolve("extra/${first.id}.p12")
        secondFile.copyTo(stored, overwrite = true)
        val mismatch = runCatching { keys.signWithKey(apk("com.example.first"), first.id) }
        assertTrue(mismatch.isFailure)
        assertContains(mismatch.exceptionOrNull()?.message.orEmpty(), "does not match")
    }

}
