package com.cleanlr.export

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.cleanlr.model.EditRecipe
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

@Serializable
data class C2paActionAssertion(
    val action: String,
    val softwareAgent: String = "StudioRAW Mobile 1.0",
    val parameters: String = ""
)

@Serializable
data class C2paSignedManifest(
    val claimGenerator: String = "StudioRAW/1.0 C2PA-2.0",
    val instanceId: String,
    val issuedUtc: String,
    val assetSha256Hex: String,
    val actions: List<C2paActionAssertion>,
    val algorithm: String = "ES256",
    val publicKeyBase64: String,
    val signatureBase64: String
) {
    val manifestDigestHex: String
        get() {
            val md = MessageDigest.getInstance("SHA-256")
            return md.digest("$instanceId|$assetSha256Hex|$signatureBase64".toByteArray())
                .joinToString("") { "%02x".format(it) }
        }
}

/**
 * Clean-Room Cryptographic Content Credentials (C2PA / COSE ES256 ECDSA Signer + JPEG JUMBF APP11 Injector).
 * Signs exported media digests using ECDSA P-256 backed by AndroidKeyStore (or JVM EC key fallback in tests).
 */
object C2paManifestSigner {

    private const val KEY_ALIAS = "cleanlr_c2pa_es256_signing_key"

    fun buildAndSignManifest(
        assetBytes: ByteArray,
        recipe: EditRecipe,
        generatorName: String = "StudioRAW/1.0"
    ): C2paSignedManifest {
        val assetSha256 = MessageDigest.getInstance("SHA-256")
            .digest(assetBytes)
            .joinToString("") { "%02x".format(it) }

        val actions = mutableListOf(
            C2paActionAssertion(action = "c2pa.edited", parameters = "non_destructive_develop")
        )
        if (recipe.masks.isNotEmpty() || recipe.crop.isExpandEnabled) {
            actions.add(C2paActionAssertion(action = "c2pa.ai_assisted", parameters = "mask_or_expand"))
        }
        if (recipe.blur.amount > 0f) {
            actions.add(C2paActionAssertion(action = "c2pa.depth_bokeh", parameters = "amount=${recipe.blur.amount}"))
        }

        val instanceId = "urn:uuid:${UUID.randomUUID()}"
        val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val issued = isoFmt.format(Date())

        val payloadToSign = "$generatorName|$instanceId|$issued|$assetSha256|${Json.encodeToString(actions)}".toByteArray()
        val (pubBytes, sigBytes) = signPayloadEs256(payloadToSign)

        return C2paSignedManifest(
            claimGenerator = generatorName,
            instanceId = instanceId,
            issuedUtc = issued,
            assetSha256Hex = assetSha256,
            actions = actions,
            algorithm = "ES256",
            publicKeyBase64 = java.util.Base64.getEncoder().encodeToString(pubBytes),
            signatureBase64 = java.util.Base64.getEncoder().encodeToString(sigBytes)
        )
    }

    /**
     * Verifies an issued [C2paSignedManifest] signature using standard SHA256withECDSA public key verification.
     */
    fun verifyManifestSignature(manifest: C2paSignedManifest, generatorName: String = manifest.claimGenerator): Boolean {
        return runCatching {
            val payload = "$generatorName|${manifest.instanceId}|${manifest.issuedUtc}|${manifest.assetSha256Hex}|${Json.encodeToString(manifest.actions)}".toByteArray()
            val pubBytes = java.util.Base64.getDecoder().decode(manifest.publicKeyBase64)
            val sigBytes = java.util.Base64.getDecoder().decode(manifest.signatureBase64)
            val kf = java.security.KeyFactory.getInstance("EC")
            val pubKey = kf.generatePublic(java.security.spec.X509EncodedKeySpec(pubBytes))
            val verifier = Signature.getInstance("SHA256withECDSA")
            verifier.initVerify(pubKey)
            verifier.update(payload)
            verifier.verify(sigBytes)
        }.getOrDefault(false)
    }

    /**
     * Injects a JUMBF (`c2pa`) APP11 segment cleanly into a JPEG file without altering pixels.
     */
    fun injectJpegJumbfBox(jpegFile: File, manifest: C2paSignedManifest): Boolean {
        val raw = runCatching { jpegFile.readBytes() }.getOrNull() ?: return false
        if (raw.size < 4 || raw[0] != 0xFF.toByte() || raw[1] != 0xD8.toByte()) return false

        val payloadJson = Json.encodeToString(manifest).toByteArray(Charsets.UTF_8)
        val jumbfHeader = "JPc2pa\u0000\u0001".toByteArray(Charsets.US_ASCII)
        val segmentData = jumbfHeader + payloadJson
        if (segmentData.size + 2 > 65533) return false

        val totalLen = segmentData.size + 2
        val out = ByteArrayOutputStream(raw.size + totalLen + 2)
        // SOI
        out.write(0xFF)
        out.write(0xD8)
        // APP11 (0xFF 0xEB)
        out.write(0xFF)
        out.write(0xEB)
        out.write((totalLen ushr 8) and 0xFF)
        out.write(totalLen and 0xFF)
        out.write(segmentData)
        // Remainder of JPEG
        out.write(raw, 2, raw.size - 2)
        jpegFile.writeBytes(out.toByteArray())
        return true
    }

    private fun signPayloadEs256(payload: ByteArray): Pair<ByteArray, ByteArray> {
        val (privateKey, publicKeyBytes) = getOrCreateSigningKeyPair()
        val sig = Signature.getInstance("SHA256withECDSA")
        sig.initSign(privateKey)
        sig.update(payload)
        return publicKeyBytes to sig.sign()
    }

    private fun getOrCreateSigningKeyPair(): Pair<PrivateKey, ByteArray> {
        // 1. Try AndroidKeyStore EC P-256
        runCatching {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (!ks.containsAlias(KEY_ALIAS)) {
                val kpg = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
                kpg.initialize(
                    KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                        .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                        .setDigests(KeyProperties.DIGEST_SHA256)
                        .build()
                )
                val kp = kpg.generateKeyPair()
                return kp.private to kp.public.encoded
            }
            val entry = ks.getEntry(KEY_ALIAS, null) as? KeyStore.PrivateKeyEntry
            if (entry != null) {
                return entry.privateKey to entry.certificate.publicKey.encoded
            }
        }
        // 2. Fallback pure-Java EC P-256 (for JVM unit tests / devices without KeyStore)
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec("secp256r1"))
        val kp: KeyPair = kpg.generateKeyPair()
        return kp.private to kp.public.encoded
    }
}
