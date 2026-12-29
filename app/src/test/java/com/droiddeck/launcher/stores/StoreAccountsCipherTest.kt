package com.droiddeck.launcher.stores

import android.app.Application
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.security.SecureRandom
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class StoreAccountsCipherTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private fun newKey(): SecretKey = SecretKeySpec(ByteArray(32).also { SecureRandom().nextBytes(it) }, "AES")
    private val key = newKey()
    private val fake = CredentialCipher.KeyProvider { key }
    private val broken = CredentialCipher.KeyProvider { throw java.security.KeyStoreException("no keystore") }

    private val creds = JSONObject().put("access_token", "AT-secret-123456").put("refresh_token", "RT-secret-654321")
        .put("account_id", "acct-1").put("display_name", "Someone").put("expires_at", 1_900_000_000_000L)

    private fun file(store: Store) = StoreAccounts.credentialsFile(app, store)

    @Before fun setUp() { StoreAccounts.keys = fake; StoreAccounts.keystoreFailed = false }
    @After fun tearDown() {
        StoreAccounts.keys = CredentialCipher.Keystore; StoreAccounts.keystoreFailed = false
        for (store in Store.entries) StoreAccounts.clear(app, store)
    }

    @Test fun envelopeRoundTrips() {
        val envelope = CredentialCipher.seal(creds.toString(), fake)
        assertEquals(1, envelope.getInt("v"))
        assertEquals("AES/GCM", envelope.getString("alg"))
        assertFalse(envelope.toString().contains("secret"))
        assertEquals(creds.toString(), CredentialCipher.open(envelope, fake))
        assertFalse(envelope.getString("iv") == CredentialCipher.seal(creds.toString(), fake).getString("iv"))
    }

    @Test fun writtenCredentialsAreSealedOnDisk() {
        StoreAccounts.write(app, Store.STEAM, creds)
        val text = file(Store.STEAM).readText()
        assertFalse(text.contains("AT-secret") || text.contains("RT-secret") || text.contains("Someone"))
        assertTrue(CredentialCipher.isEnvelope(JSONObject(text)))
        assertEquals(creds.toString(), StoreAccounts.read(app, Store.STEAM).toString())
        assertEquals("Someone", StoreAccounts.signedInAs(app, Store.STEAM))
        assertFalse(File(file(Store.STEAM).path + ".tmp").exists())
    }

    @Test fun aPlainFileFromAnEarlierBuildIsSealedAndStaysSignedIn() {
        for (store in Store.entries) file(store).writeText(creds.toString())
        File(file(Store.STEAM).path + ".tmp").writeText(creds.toString())

        StoreAccounts.encryptAll(app)

        for (store in Store.entries) {
            val text = file(store).readText()
            assertTrue(store.id, CredentialCipher.isEnvelope(JSONObject(text)))
            assertFalse(store.id, text.contains("secret"))
            assertEquals(store.id, creds.toString(), StoreAccounts.read(app, store).toString())
        }
        assertFalse(File(file(Store.STEAM).path + ".tmp").exists())
    }

    @Test fun aTamperedFileReadsAsSignedOutAndIsDeleted() {
        StoreAccounts.write(app, Store.STEAM, creds)
        val envelope = JSONObject(file(Store.STEAM).readText())
        val ct = android.util.Base64.decode(envelope.getString("ct"), android.util.Base64.NO_WRAP)
        ct[0] = (ct[0].toInt() xor 1).toByte()
        file(Store.STEAM).writeText(envelope.put("ct", android.util.Base64.encodeToString(ct, android.util.Base64.NO_WRAP)).toString())

        assertNull(StoreAccounts.read(app, Store.STEAM))
        assertNull(StoreAccounts.signedInAs(app, Store.STEAM))
        assertFalse(file(Store.STEAM).exists())
    }

    @Test fun aFileSealedUnderALostKeyReadsAsSignedOutAndIsDeleted() {
        StoreAccounts.write(app, Store.STEAM, creds)
        val other = newKey()
        StoreAccounts.keys = CredentialCipher.KeyProvider { other }
        assertNull(StoreAccounts.read(app, Store.STEAM))
        assertFalse(file(Store.STEAM).exists())
    }

    @Test fun garbageReadsAsSignedOut() {
        file(Store.STEAM).writeText("{\"v\":1,\"alg\":\"AES/GCM\",\"iv\":\"!!\",\"ct\":\"??\"}")
        assertNull(StoreAccounts.read(app, Store.STEAM))
        file(Store.STEAM).writeText("not json")
        assertNull(StoreAccounts.read(app, Store.STEAM))
    }

    @Test fun withoutAKeystoreCredentialsStayPlainAndTheNextStartSealsThem() {
        StoreAccounts.keys = broken
        StoreAccounts.write(app, Store.STEAM, creds)
        assertEquals(creds.toString(), file(Store.STEAM).readText())
        assertEquals(creds.toString(), StoreAccounts.read(app, Store.STEAM).toString())
        assertTrue(StoreAccounts.keystoreFailed)

        StoreAccounts.keys = fake
        StoreAccounts.keystoreFailed = false
        StoreAccounts.encryptAll(app)
        assertTrue(CredentialCipher.isEnvelope(JSONObject(file(Store.STEAM).readText())))
        assertEquals(creds.toString(), StoreAccounts.read(app, Store.STEAM).toString())
    }

    @Test fun anAccountNameWithoutAMailIsMaskedToo() {
        assertEquals("p•••@example.test", StoreAccounts.maskEmail("player@example.test"))
        assertEquals("n•••", StoreAccounts.maskEmail("nickname"))
    }

    @Test fun signOutRemovesTheFile() {
        StoreAccounts.write(app, Store.STEAM, creds)
        StoreAccounts.clear(app, Store.STEAM)
        assertFalse(file(Store.STEAM).exists())
        assertNull(StoreAccounts.read(app, Store.STEAM))
    }

    private class Flaky(private val key: SecretKey, var failures: Int, private val error: () -> Exception) : CredentialCipher.KeyProvider {
        override fun key(): SecretKey = key
        override fun existing(): SecretKey { if (failures > 0) { failures--; throw error() }; return key }
    }

    @Test fun aTransientKeystoreFailureKeepsTheFileAndALaterReadSucceeds() {
        StoreAccounts.write(app, Store.STEAM, creds)
        val sealed = file(Store.STEAM).readText()
        for (error in listOf<() -> Exception>(
            { java.security.ProviderException("busy") },
            { java.security.KeyStoreException("keystore down") },
            { java.security.InvalidKeyException("not now") },
            { java.io.IOException("read") },
        )) {
            StoreAccounts.keys = Flaky(key, 1, error)
            assertNull(StoreAccounts.read(app, Store.STEAM))
            assertTrue(StoreAccounts.isUnavailable(Store.STEAM))
            assertEquals(sealed, file(Store.STEAM).readText())
            assertEquals("Steam sign-in could not be read: try again.", StoresState.notSignedInLine(Store.STEAM))

            assertEquals(creds.toString(), StoreAccounts.read(app, Store.STEAM).toString())
            assertFalse(StoreAccounts.isUnavailable(Store.STEAM))
            assertEquals("Someone", StoreAccounts.signedInAs(app, Store.STEAM))
            assertEquals("Steam session expired: sign in again.", StoresState.notSignedInLine(Store.STEAM))
        }
    }

    @Test fun signedInAsKeepsTheStoreWhileItsSignInIsUnavailable() {
        StoreAccounts.write(app, Store.STEAM, creds)
        StoreAccounts.keys = Flaky(key, 5) { java.security.ProviderException("busy") }
        assertEquals("Steam", StoreAccounts.signedInAs(app, Store.STEAM))
        assertTrue(file(Store.STEAM).exists())
    }

    @Test fun aKeyGoneFromTheKeystoreReadsAsSignedOutAndIsDeleted() {
        StoreAccounts.write(app, Store.STEAM, creds)
        StoreAccounts.keys = object : CredentialCipher.KeyProvider {
            override fun key(): SecretKey = newKey()
            override fun existing(): SecretKey = throw CredentialCipher.KeyMissing()
        }
        assertNull(StoreAccounts.read(app, Store.STEAM))
        assertFalse(StoreAccounts.isUnavailable(Store.STEAM))
        assertFalse(file(Store.STEAM).exists())
    }

    @Test
    fun teeEnvelopesUseTheCurrentKeyAndOlderOnesTheLegacyKey() {
        val legacy = SecretKeySpec(ByteArray(32) { 7 }, "AES")
        val keys = object : CredentialCipher.KeyProvider {
            override fun key(): SecretKey = key
            override fun legacy(): SecretKey = legacy
            override val version: Int get() = CredentialCipher.VERSION_TEE
        }
        val old = CredentialCipher.seal("old", CredentialCipher.KeyProvider { legacy })
        assertEquals(CredentialCipher.VERSION, old.getInt("v"))
        assertEquals("old", CredentialCipher.open(old, keys))
        val new = CredentialCipher.seal("new", keys)
        assertEquals(CredentialCipher.VERSION_TEE, new.getInt("v"))
        assertEquals("new", CredentialCipher.open(new, keys))
    }
}
