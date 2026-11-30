package com.componentvault.android.data

import android.nfc.Tag
import android.nfc.tech.MifareClassic
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import java.util.Locale

/** A read-only spool identity decoded from supported MIFARE Classic RFID tags. */
data class FilamentRfidData(
    val brand: String,
    val material: String,
    val colorHex: String,
    val initialWeightGrams: Int,
    val diameterMm: String,
    val tagUid: String,
    val tagFamily: String,
    val displayName: String = "",
    val colorStops: List<String> = listOf(colorHex),
)

/**
 * Read-only RFID integration for Bambu Lab, Creality-compatible and Snapmaker spool tags.
 * Requires Android NFC + MIFARE Classic support in the phone hardware.
 * It never writes to a tag or modifies an existing spool record.
 */
object FilamentRfidReader {
    class MissingUid : IllegalArgumentException()
    class UnsupportedTag : IllegalArgumentException()
    class UnrecognizedFormat : IllegalArgumentException()
    private val bambuSalt = hex("9A759CF2C4F7CAFF222CB9769B41BC96")
    private val bambuInfoA = "RFID-A\u0000".toByteArray(Charsets.US_ASCII)
    private val snapSaltA = "Snapmaker_qwertyuiop[,.;]".toByteArray(Charsets.US_ASCII)
    private val snapSaltB = "Snapmaker_qwertyuiop[,.;]_1q2w3e".toByteArray(Charsets.US_ASCII)
    private val crealityDeriveKey = byteArrayOf(113, 51, 98, 117, 94, 116, 49, 110, 113, 102, 90, 40, 112, 102, 36, 49)
    private val crealityDataKey = byteArrayOf(72, 64, 67, 70, 107, 82, 110, 122, 64, 75, 65, 116, 66, 74, 112, 50)
    private val crealityWeights = mapOf("0330" to 1000, "0247" to 750, "0198" to 600, "0165" to 500, "0082" to 250)

    fun read(tag: Tag, materialCatalogJson: String? = null): FilamentRfidData {
        val uid = tag.id ?: throw MissingUid()
        val uidHex = uid.toHex()
        val mifare = MifareClassic.get(tag) ?: throw UnsupportedTag()
        try {
            mifare.connect()
            readCreality(mifare, uid, uidHex, materialCatalogJson)?.let { return it }
            readBambu(mifare, uid, uidHex)?.let { return it }
            readSnapmaker(mifare, uid, uidHex)?.let { return it }
            throw UnrecognizedFormat()
        } finally {
            runCatching { mifare.close() }
        }
    }

    private fun readBambu(mifare: MifareClassic, uid: ByteArray, uidHex: String): FilamentRfidData? {
        val keyA = deriveBambu(uid, bambuInfoA)
        // The reference implementation authenticates normal Bambu reads with Key A only.
        // Key B is reserved for tag maintenance and must not be used as a read fallback.
        pauseQuietly(40L) // Let the tag settle before the first derived-key authentication.
        val blocks = readDataBlocks(mifare, keyA, sectors = 2) ?: return null
        val baseType = blocks[2]?.ascii()?.takeIf { it.isNotBlank() } ?: return null
        val rawDetailType = blocks[4]?.ascii()?.takeIf { it.isNotBlank() }
        val knownDetailType = rawDetailType?.takeIf { candidate ->
            FilamentWarehousePreset.brands["Bambu Lab"].orEmpty().any { it.equals(candidate, ignoreCase = true) }
        }
        val data = blocks[5] ?: return null
        if (data.size < 16) return null
        val initialWeight = le16(data, 4)
        if (initialWeight !in 1..4000) return null
        val colorHex = "#" + data.copyOfRange(0, 3).toHex()
        // Bambu tags use float32 when bytes 12..15 are zero, otherwise float64.
        val diameter = if (data.copyOfRange(12, 16).all { it == 0.toByte() }) {
            ByteBuffer.wrap(data, 8, 4).order(ByteOrder.LITTLE_ENDIAN).float.toDouble()
        } else {
            ByteBuffer.wrap(data, 8, 8).order(ByteOrder.LITTLE_ENDIAN).double
        }
        val safeDiameter = if (diameter.isFinite() && diameter in 0.5..3.0) diameter else 1.75
        val material = knownDetailType ?: baseType
        return FilamentRfidData(
            brand = "Bambu Lab", material = material, colorHex = colorHex,
            initialWeightGrams = initialWeight, diameterMm = String.format(Locale.US, "%.3f", safeDiameter),
            tagUid = uidHex, tagFamily = "Bambu Lab MIFARE Classic", displayName = colorHex,
        )
    }

    private fun readCreality(
        mifare: MifareClassic,
        uid: ByteArray,
        uidHex: String,
        catalogJson: String?,
    ): FilamentRfidData? {
        if (mifare.sectorCount <= 1) return null
        if (uid.size < 4) return null
        // The reference Creality derivation repeats the first four UID bytes.
        val paddedUid = ByteArray(16) { uid[it % 4] }
        val cipher = Cipher.getInstance("AES/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(crealityDeriveKey, "AES"))
        val derived = cipher.doFinal(paddedUid).copyOfRange(0, 6)
        val ff = ByteArray(6) { 0xFF.toByte() }
        // Match the reference reader's initial settling delay and tolerate transient auth misses.
        pauseQuietly(300L)
        val authenticated = (0 until 3).any { attempt ->
            val ok = runCatching {
                mifare.authenticateSectorWithKeyA(1, derived) ||
                    mifare.authenticateSectorWithKeyB(1, derived) ||
                    mifare.authenticateSectorWithKeyA(1, ff) ||
                    mifare.authenticateSectorWithKeyB(1, ff)
            }.getOrDefault(false)
            if (!ok && attempt < 2) pauseQuietly(100L)
            ok
        }
        if (!authenticated) return null
        val block4 = readBlockWithRetry(mifare, 4) ?: return null
        val block5 = readBlockWithRetry(mifare, 5) ?: return null
        val block6 = readBlockWithRetry(mifare, 6) ?: return null
        val raw = block4 + block5 + block6
        val decrypt = Cipher.getInstance("AES/ECB/NoPadding")
        decrypt.init(Cipher.DECRYPT_MODE, SecretKeySpec(crealityDataKey, "AES"))
        val text = runCatching { String(decrypt.doFinal(raw), Charsets.UTF_8) }.getOrNull() ?: return null
        if (text.length < 48 || text.take(4).none(Char::isLetterOrDigit)) return null
        val materialId = text.substring(12, 17).trim()
        val color = text.substring(18, 24).trim().uppercase(Locale.ROOT)
        val weight = crealityWeights[text.substring(24, 28)] ?: return null
        if (!color.matches(Regex("[0-9A-F]{6}"))) return null
        val record = findCrealityMaterial(catalogJson, materialId)
        val brand = record?.optString("brand")?.takeIf(String::isNotBlank) ?: "Creality"
        val material = record?.optString("meterialType")?.takeIf(String::isNotBlank)
            ?: record?.optString("name")?.takeIf(String::isNotBlank)
            ?: "RFID-$materialId"
        val diameter = record?.optString("diameter")?.toBigDecimalOrNull()?.toDouble()?.takeIf { it in 0.5..3.0 } ?: 1.75
        return FilamentRfidData(
            brand = brand, material = material, colorHex = "#$color", initialWeightGrams = weight,
            diameterMm = String.format(Locale.US, "%.3f", diameter), tagUid = uidHex,
            tagFamily = "Creality-compatible MIFARE Classic", displayName = "#$color",
        )
    }

    private fun readSnapmaker(mifare: MifareClassic, uid: ByteArray, uidHex: String): FilamentRfidData? {
        val blocks = readSnapmakerBlocks(mifare, uid) ?: return null
        val b4 = blocks[4] ?: return null // sector 1, block 0
        val b5 = blocks[5] ?: return null // sector 1, block 1
        val b8 = blocks[8] ?: return null // sector 2, block 0
        val main = le16(b4, 2)
        val sub = le16(b4, 4)
        val mainName = mapOf(1 to "PLA", 2 to "PETG", 3 to "ABS", 4 to "TPU", 5 to "PVA")[main] ?: return null
        val subName = mapOf(1 to "Basic", 2 to "Matte", 3 to "SnapSpeed", 4 to "Silk", 5 to "Support", 6 to "HF", 7 to "95A", 8 to "95A HF")[sub]
        val weight = le16(b8, 2)
        val diameterRaw = le16(b8, 0)
        if (weight !in 1..4000 || diameterRaw !in 50..300) return null
        val colorCount = (b4[8].toInt() and 0xff).coerceIn(1, 5)
        val colorStops = (0 until colorCount).mapNotNull { index ->
            val offset = index * 3
            if (offset + 2 >= b5.size) null else "#" + b5.copyOfRange(offset, offset + 3).toHex()
        }
        if (colorStops.isEmpty()) return null
        val material = if (subName.isNullOrBlank() || subName == "Basic") mainName else "$mainName $subName"
        return FilamentRfidData(
            brand = "Snapmaker", material = material, colorHex = colorStops.first(),
            initialWeightGrams = weight, diameterMm = String.format(Locale.US, "%.2f", diameterRaw / 100.0),
            tagUid = uidHex, tagFamily = "Snapmaker MIFARE Classic", displayName = colorStops.joinToString(" / "),
            colorStops = colorStops,
        )
    }

    private fun readDataBlocks(
        mifare: MifareClassic,
        keysA: List<ByteArray>,
        sectors: Int,
    ): Map<Int, ByteArray>? {
        val blocks = mutableMapOf<Int, ByteArray>()
        for (sector in 0 until minOf(sectors, mifare.sectorCount)) {
            var authenticated = false
            // Android's MIFARE authentication can intermittently miss while the phone
            // and spool are moving. Retry the same derived key before rejecting a tag.
            repeat(3) { attempt ->
                if (!authenticated) {
                    authenticated = runCatching {
                        mifare.authenticateSectorWithKeyA(sector, keysA[sector])
                    }.getOrDefault(false)
                    if (!authenticated && attempt < 2) pauseQuietly(75L)
                }
            }
            if (!authenticated) continue
            val firstBlock = mifare.sectorToBlock(sector)
            for (offset in 0..2) {
                var content: ByteArray? = null
                repeat(2) { attempt ->
                    if (content == null) {
                        content = runCatching { mifare.readBlock(firstBlock + offset) }.getOrNull()
                        if (content == null && attempt == 0) pauseQuietly(35L)
                    }
                }
                content?.let { blocks[firstBlock + offset] = it }
            }
        }
        return if (blocks.isNotEmpty()) blocks else null
    }

    private fun readSnapmakerBlocks(mifare: MifareClassic, uid: ByteArray): Map<Int, ByteArray>? {
        val blocks = mutableMapOf<Int, ByteArray>()
        for (sector in 0 until minOf(3, mifare.sectorCount)) {
            val keyA = hkdf(uid, snapSaltA, "key_a_$sector".toByteArray(Charsets.US_ASCII), 6)
            val keyB = hkdf(uid, snapSaltB, "key_b_$sector".toByteArray(Charsets.US_ASCII), 6)
            var auth = false
            repeat(3) { attempt ->
                if (!auth) {
                    auth = runCatching {
                        mifare.authenticateSectorWithKeyA(sector, keyA) || mifare.authenticateSectorWithKeyB(sector, keyB)
                    }.getOrDefault(false)
                    if (!auth && attempt < 2) pauseQuietly(75L)
                }
            }
            if (!auth) continue
            val start = mifare.sectorToBlock(sector)
            for (offset in 0..2) {
                var content: ByteArray? = null
                repeat(2) { attempt ->
                    if (content == null) {
                        content = runCatching { mifare.readBlock(start + offset) }.getOrNull()
                        if (content == null && attempt == 0) pauseQuietly(35L)
                    }
                }
                content?.let { blocks[start + offset] = it }
            }
        }
        return if (blocks.size >= 6) blocks else null
    }

    private fun readBlockWithRetry(mifare: MifareClassic, block: Int): ByteArray? {
        var value: ByteArray? = null
        repeat(3) { attempt ->
            if (value == null) {
                value = runCatching { mifare.readBlock(block) }.getOrNull()
                if (value == null && attempt < 2) pauseQuietly(45L)
            }
        }
        return value
    }

    private fun pauseQuietly(millis: Long) {
        try {
            Thread.sleep(millis)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun deriveBambu(uid: ByteArray, info: ByteArray): List<ByteArray> {
        val prk = hmac(bambuSalt, uid)
        val okm = hkdfExpand(prk, info, 6 * 16)
        return (0 until 16).map { okm.copyOfRange(it * 6, it * 6 + 6) }
    }

    private fun hkdf(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray =
        hkdfExpand(hmac(salt, ikm), info, length)

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    private fun hkdfExpand(prk: ByteArray, info: ByteArray, length: Int): ByteArray {
        val output = ArrayList<Byte>()
        var previous = ByteArray(0)
        var counter = 1
        while (output.size < length) {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(prk, "HmacSHA256"))
            mac.update(previous); mac.update(info); mac.update(counter.toByte())
            previous = mac.doFinal()
            output.addAll(previous.toList()); counter++
        }
        return output.take(length).toByteArray()
    }

    private fun findCrealityMaterial(raw: String?, id: String): JSONObject? = runCatching {
        val list = JSONObject(raw ?: "{}").optJSONArray("materials") ?: return null
        (0 until list.length()).map { list.optJSONObject(it) }.firstOrNull { it?.optString("id") == id }
    }.getOrNull()

    private fun ByteArray.ascii(): String = String(this, Charsets.US_ASCII).trim('\u0000', '\u00ff', ' ', '\t', '\r', '\n')
    private fun le16(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset + 1].toInt() and 0xff) shl 8) or (bytes[offset].toInt() and 0xff)
    private fun hex(value: String): ByteArray = value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun ByteArray.toHex(): String = joinToString("") { "%02X".format(Locale.ROOT, it.toInt() and 0xff) }
}
