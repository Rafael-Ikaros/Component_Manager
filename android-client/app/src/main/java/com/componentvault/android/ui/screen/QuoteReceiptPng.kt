package com.componentvault.android.ui.screen

import com.componentvault.android.R

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.DashPathEffect
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.math.BigDecimal
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey

internal enum class QuoteReceiptVerificationStatus {
    VALID,
    TAMPERED,
    NOT_A_RECEIPT,
    KEY_UNAVAILABLE,
    INVALID_IMAGE,
}

internal data class QuoteReceiptVerification(
    val status: QuoteReceiptVerificationStatus,
    val quoteIds: List<String> = emptyList(),
    val projectName: String = "",
    val message: String,
    val projectId: String = "",
)

/**
 * LSB payload framing and a pixel fingerprint that deliberately ignores only the
 * three RGB least-significant bits used to carry the hidden receipt envelope.
 */
internal object QuoteReceiptStego {
    private val MAGIC = "CVQPNG01".toByteArray(StandardCharsets.US_ASCII)
    private const val HEADER_BYTES = 12
    const val MAX_PAYLOAD_BYTES = 512 * 1024

    fun embed(pixels: IntArray, payload: ByteArray, text: FeatureText? = null) {
        require(payload.isNotEmpty() && payload.size <= MAX_PAYLOAD_BYTES) { text?.get(R.string.feature_receipt_watermark_data_is_too_large_316) ?: "Receipt watermark data is too large." }
        val framed = ByteBuffer.allocate(HEADER_BYTES + payload.size)
            .order(ByteOrder.BIG_ENDIAN)
            .put(MAGIC)
            .putInt(payload.size)
            .put(payload)
            .array()
        require(framed.size.toLong() * 8L <= pixels.size.toLong() * 3L) {
            text?.get(R.string.feature_too_many_quotes_for_one_watermark_export_the_project_in_smaller_ba_317) ?: "Too many quotes for one watermark. Export the project in smaller batches."
        }
        var bitIndex = 0
        for (byte in framed) {
            for (bit in 7 downTo 0) {
                val pixelIndex = bitIndex / 3
                val channel = bitIndex % 3
                val shift = when (channel) {
                    0 -> 16
                    1 -> 8
                    else -> 0
                }
                val value = (byte.toInt() shr bit) and 1
                pixels[pixelIndex] = (pixels[pixelIndex] and (1 shl shift).inv()) or (value shl shift)
                bitIndex++
            }
        }
    }

    fun extract(pixels: IntArray): ByteArray? {
        val header = readBytes(pixels, HEADER_BYTES) ?: return null
        if (!MAGIC.contentEquals(header.copyOfRange(0, MAGIC.size))) return null
        val payloadLength = ByteBuffer.wrap(header, MAGIC.size, 4).order(ByteOrder.BIG_ENDIAN).int
        if (payloadLength !in 1..MAX_PAYLOAD_BYTES) return null
        val fullFrame = readBytes(pixels, HEADER_BYTES + payloadLength) ?: return null
        return fullFrame.copyOfRange(HEADER_BYTES, fullFrame.size)
    }

    fun fingerprint(width: Int, height: Int, pixels: IntArray): String {
        require(width > 0 && height > 0 && pixels.size == width * height)
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putInt(width).putInt(height).array())
        val row = ByteArray(width * 4)
        for (y in 0 until height) {
            var offset = 0
            val start = y * width
            for (x in 0 until width) {
                val color = pixels[start + x]
                row[offset++] = ((color ushr 24) and 0xFF).toByte()
                row[offset++] = ((color ushr 16) and 0xFE).toByte()
                row[offset++] = ((color ushr 8) and 0xFE).toByte()
                row[offset++] = (color and 0xFE).toByte()
            }
            digest.update(row)
        }
        return digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 0xFF) }
    }

    private fun readBytes(pixels: IntArray, byteCount: Int): ByteArray? {
        if (byteCount < 0 || byteCount.toLong() * 8L > pixels.size.toLong() * 3L) return null
        val result = ByteArray(byteCount)
        var bitIndex = 0
        for (byteIndex in result.indices) {
            var value = 0
            repeat(8) {
                val pixelIndex = bitIndex / 3
                val shift = when (bitIndex % 3) {
                    0 -> 16
                    1 -> 8
                    else -> 0
                }
                value = (value shl 1) or ((pixels[pixelIndex] ushr shift) and 1)
                bitIndex++
            }
            result[byteIndex] = value.toByte()
        }
        return result
    }
}

/** PNG receipt renderer, LSB payload carrier and installation-bound authenticity verifier. */
internal object QuoteReceiptPng {
    private const val KEY_ALIAS = "component-manager.quote-receipt.hmac.v1"
    private const val KEYSTORE = "AndroidKeyStore"
    private const val HMAC_ALGORITHM = "HmacSHA256"
    private const val IMAGE_WIDTH = 960
    private const val MAX_INPUT_BYTES = 32 * 1024 * 1024
    private const val MAX_IMAGE_PIXELS = 8_000_000L

    internal sealed interface Block {
        data class Paragraph(
            val text: String,
            val style: TextStyle = TextStyle.BODY,
            val centered: Boolean = false,
            val gapBefore: Int = 0,
            val gapAfter: Int = 0,
        ) : Block

        data class Row(
            val label: String,
            val value: String,
            val strong: Boolean = false,
            val gapBefore: Int = 0,
            val largeValue: Boolean = false,
        ) : Block

        data object Divider : Block
    }

    internal enum class TextStyle(val size: Float, val bold: Boolean, val color: Int, val lineHeight: Int) {
        BRAND(28f, true, Color.rgb(95, 95, 95), 40),
        TITLE(52f, true, Color.BLACK, 68),
        SUBTITLE(27f, false, Color.DKGRAY, 40),
        SECTION(34f, true, Color.BLACK, 48),
        BODY(29f, false, Color.BLACK, 42),
        IDS(27f, true, Color.BLACK, 40),
        SMALL(24f, false, Color.DKGRAY, 36),
        TOTAL(57f, true, Color.BLACK, 74),
        FOOTER(22f, false, Color.DKGRAY, 34),
    }

    fun createSigned(documentJson: String, text: FeatureText): Bitmap {
        val document = JSONObject(documentJson)
        val bitmap = renderBase(document, text)
        try {
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            for (index in pixels.indices) {
                val color = pixels[index]
                pixels[index] = Color.argb(
                    Color.alpha(color),
                    Color.red(color) and 0xFE,
                    Color.green(color) and 0xFE,
                    Color.blue(color) and 0xFE,
                )
            }
            val fingerprint = QuoteReceiptStego.fingerprint(bitmap.width, bitmap.height, pixels)
            val signatureInput = signatureInput(bitmap.width, bitmap.height, fingerprint, documentJson)
            val key = getOrCreateSigningKey()
            val signature = hmac(key, signatureInput)
            val envelope = JSONObject()
                .put("version", 1)
                .put("width", bitmap.width)
                .put("height", bitmap.height)
                .put("imageSha256", fingerprint)
                .put("body", documentJson)
                .put("signature", Base64.encodeToString(signature, Base64.NO_WRAP))
                .toString()
                .toByteArray(StandardCharsets.UTF_8)
            QuoteReceiptStego.embed(pixels, envelope, text)
            bitmap.setPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            return bitmap
        } catch (error: Throwable) {
            bitmap.recycle()
            throw error
        }
    }

    fun verifyPng(input: InputStream, text: FeatureText): QuoteReceiptVerification {
        val bytes = try {
            input.use { stream ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8 * 1024)
                var total = 0
                while (true) {
                    val read = stream.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_INPUT_BYTES) {
                        return QuoteReceiptVerification(QuoteReceiptVerificationStatus.INVALID_IMAGE, message = text.get(R.string.feature_image_exceeds_32_mb_and_was_not_read_318))
                    }
                    output.write(buffer, 0, read)
                }
                output.toByteArray()
            }
        } catch (error: Exception) {
            return QuoteReceiptVerification(QuoteReceiptVerificationStatus.INVALID_IMAGE, message = text.get(R.string.feature_cannot_read_image_value_319, error.message ?: text.get(R.string.feature_unknown_error_227)))
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val width = bounds.outWidth
        val height = bounds.outHeight
        if (width <= 0 || height <= 0 || width.toLong() * height.toLong() > MAX_IMAGE_PIXELS) {
            return QuoteReceiptVerification(QuoteReceiptVerificationStatus.INVALID_IMAGE, message = text.get(R.string.feature_invalid_or_oversized_image_import_the_original_png_receipt_320))
        }
        val bitmap = BitmapFactory.decodeByteArray(
            bytes, 0, bytes.size,
            BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888; inMutable = false },
        ) ?: return QuoteReceiptVerification(QuoteReceiptVerificationStatus.INVALID_IMAGE, message = text.get(R.string.feature_cannot_decode_image_321))

        return try {
            verifyBitmap(bitmap, text)
        } finally {
            bitmap.recycle()
        }
    }

    private fun verifyBitmap(bitmap: Bitmap, text: FeatureText): QuoteReceiptVerification {
        if (bitmap.width.toLong() * bitmap.height.toLong() > MAX_IMAGE_PIXELS) {
            return QuoteReceiptVerification(QuoteReceiptVerificationStatus.INVALID_IMAGE, message = text.get(R.string.feature_image_exceeds_the_verification_size_limit_322))
        }
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val envelopeBytes = QuoteReceiptStego.extract(pixels)
            ?: return QuoteReceiptVerification(QuoteReceiptVerificationStatus.NOT_A_RECEIPT, message = text.get(R.string.feature_no_valid_receipt_watermark_found_import_the_original_exported_png_323))
        val envelope = runCatching { JSONObject(String(envelopeBytes, StandardCharsets.UTF_8)) }.getOrElse {
            return QuoteReceiptVerification(QuoteReceiptVerificationStatus.TAMPERED, message = text.get(R.string.feature_cannot_parse_the_watermark_the_receipt_may_be_damaged_or_modified_324))
        }
        if (envelope.optInt("version") != 1 || envelope.optInt("width") != bitmap.width || envelope.optInt("height") != bitmap.height) {
            return QuoteReceiptVerification(QuoteReceiptVerificationStatus.TAMPERED, message = text.get(R.string.feature_receipt_version_or_image_dimensions_do_not_match_325))
        }
        val body = envelope.optString("body")
        val expectedFingerprint = envelope.optString("imageSha256")
        val actualFingerprint = QuoteReceiptStego.fingerprint(bitmap.width, bitmap.height, pixels)
        val document = runCatching { JSONObject(body) }.getOrElse {
            return QuoteReceiptVerification(QuoteReceiptVerificationStatus.TAMPERED, message = text.get(R.string.feature_cannot_parse_receipt_contents_326))
        }
        val ids = document.optJSONArray("quoteIds").toStringList()
        val bodyQuotes = document.optJSONArray("quotes").objects()
        val bodyIds = bodyQuotes.map { it.optString("id") }
        val projectName = document.optString("projectName")
        val projectId = document.optString("projectId")
        if (document.optInt("schema") != 1 || ids.isEmpty() || ids != bodyIds) {
            return QuoteReceiptVerification(QuoteReceiptVerificationStatus.TAMPERED, ids, projectName, text.get(R.string.feature_invalid_receipt_structure_or_quote_ids_327), projectId)
        }
        if (!expectedFingerprint.equals(actualFingerprint, ignoreCase = true)) {
            return QuoteReceiptVerification(
                QuoteReceiptVerificationStatus.TAMPERED,
                ids,
                projectName,
                text.get(R.string.feature_pixel_verification_failed_the_receipt_may_have_been_edited_cropped_328),
                projectId,
            )
        }
        val key = getExistingSigningKey() ?: return QuoteReceiptVerification(
            QuoteReceiptVerificationStatus.KEY_UNAVAILABLE,
            ids,
            projectName,
            text.get(R.string.feature_image_pixels_are_unchanged_but_this_installation_has_no_matching_s_329),
            projectId,
        )
        val suppliedSignature = runCatching { Base64.decode(envelope.optString("signature"), Base64.DEFAULT) }.getOrNull()
            ?: return QuoteReceiptVerification(QuoteReceiptVerificationStatus.TAMPERED, ids, projectName, text.get(R.string.feature_invalid_signature_field_330), projectId)
        val expectedSignature = runCatching {
            hmac(key, signatureInput(bitmap.width, bitmap.height, expectedFingerprint, body))
        }.getOrElse {
            return QuoteReceiptVerification(QuoteReceiptVerificationStatus.KEY_UNAVAILABLE, ids, projectName, text.get(R.string.feature_cannot_access_the_receipt_signing_key_value_331, it.message ?: text.get(R.string.feature_unknown_error_227)), projectId)
        }
        val validSignature = MessageDigest.isEqual(expectedSignature, suppliedSignature)
        if (!validSignature) {
            return QuoteReceiptVerification(
                QuoteReceiptVerificationStatus.TAMPERED,
                ids,
                projectName,
                text.get(R.string.feature_signature_verification_failed_the_receipt_may_be_modified_or_from__332),
                projectId,
            )
        }
        return QuoteReceiptVerification(
            QuoteReceiptVerificationStatus.VALID,
            ids,
            projectName,
            text.get(R.string.feature_receipt_verified_no_modification_detected_333),
            projectId,
        )
    }

    internal fun renderBase(document: JSONObject, text: FeatureText): Bitmap {
        val blocks = buildBlocks(document, text)
        val left = 76f
        val right = IMAGE_WIDTH - 76f
        val contentWidth = right - left
        val heights = blocks.map { block -> blockHeight(block, contentWidth) }
        val verticalPadding = 86
        val height = (verticalPadding + heights.sum() + 86).coerceAtLeast(1_600)
        require(IMAGE_WIDTH.toLong() * height.toLong() <= MAX_IMAGE_PIXELS) { text.get(R.string.feature_project_is_too_large_for_one_png_split_it_into_smaller_projects_an_334) }
        val bitmap = Bitmap.createBitmap(IMAGE_WIDTH, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        drawWatermark(canvas, document, height, text)

        var y = 68f
        blocks.forEachIndexed { index, block ->
            when (block) {
                is Block.Paragraph -> {
                    y += block.gapBefore
                    val style = block.style
                    val paint = textPaint(style)
                    val lines = wrapText(block.text, paint, contentWidth)
                    lines.forEach { line ->
                        val x = if (block.centered) (IMAGE_WIDTH - paint.measureText(line)) / 2f else left
                        canvas.drawText(line, x, y + style.size, paint)
                        y += style.lineHeight
                    }
                    y += block.gapAfter
                }
                is Block.Row -> {
                    y += block.gapBefore
                    val labelPaint = textPaint(TextStyle.BODY, boldOverride = block.strong)
                    val valueStyle = if (block.largeValue) TextStyle.TOTAL else TextStyle.BODY
                    val valuePaint = textPaint(valueStyle, boldOverride = block.strong)
                    val valueMaxWidth = (contentWidth * 0.56f).coerceAtMost(contentWidth - 180f).coerceAtLeast(150f)
                    val labelMaxWidth = (contentWidth - valueMaxWidth - 28f).coerceAtLeast(150f)
                    val labelLines = wrapText(block.label, labelPaint, labelMaxWidth)
                    val valueLines = wrapText(block.value, valuePaint, valueMaxWidth)
                    val baseline = if (block.largeValue) 58f else 29f
                    val valueLineHeight = valueStyle.lineHeight
                    val rowHeight = maxOf(
                        if (block.largeValue) 82 else 48,
                        labelLines.size * TextStyle.BODY.lineHeight + 4,
                        valueLines.size * valueLineHeight + 4,
                    )
                    labelLines.forEachIndexed { lineIndex, line ->
                        canvas.drawText(line, left, y + 29f + lineIndex * TextStyle.BODY.lineHeight, labelPaint)
                    }
                    valueLines.forEachIndexed { lineIndex, line ->
                        canvas.drawText(line, right - valuePaint.measureText(line), y + baseline + lineIndex * valueLineHeight, valuePaint)
                    }
                    y += rowHeight
                }
                Block.Divider -> {
                    y += 12f
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.rgb(100, 100, 100)
                        strokeWidth = 2f
                        pathEffect = DashPathEffect(floatArrayOf(12f, 10f), 0f)
                        style = Paint.Style.STROKE
                    }
                    canvas.drawLine(left, y, right, y, paint)
                    y += 22f
                }
            }
        }
        return bitmap
    }

    internal fun buildBlocks(document: JSONObject, text: FeatureText): List<Block> {
        val quotes = document.optJSONArray("quotes").objects()
        val ids = document.optJSONArray("quoteIds").toStringList()
        val projectName = document.optString("projectName")
        val projectId = document.optString("projectId")
        val projectNote = document.optString("projectNote")
        val generatedAt = document.optLong("generatedAt")
        val blocks = mutableListOf<Block>()
        blocks += Block.Paragraph("COMPONENT VAULT", TextStyle.BRAND, centered = true, gapAfter = 8)
        blocks += Block.Paragraph(text.get(R.string.feature_3d_print_quote_receipt_335), TextStyle.TITLE, centered = true, gapAfter = 4)
        blocks += Block.Divider
        if (projectName.isNotBlank()) {
            blocks += Block.Row(text.get(R.string.feature_project_292), projectName, strong = true)
            if (projectNote.isNotBlank()) blocks += Block.Paragraph(text.get(R.string.feature_project_note_value_336, projectNote), TextStyle.SMALL, gapAfter = 8)
        }
        if (projectId.isNotBlank()) {
            blocks += Block.Paragraph(text.get(R.string.feature_project_id_337), TextStyle.SECTION, gapBefore = 10, gapAfter = 4)
            blocks += Block.Paragraph(projectId, TextStyle.IDS, gapAfter = 8)
        } else {
            blocks += Block.Paragraph(text.get(R.string.feature_quote_id_338), TextStyle.SECTION, gapBefore = 10, gapAfter = 4)
            blocks += Block.Paragraph(ids.joinToString("  ·  "), TextStyle.IDS, gapAfter = 8)
        }
        blocks += Block.Row(text.get(R.string.feature_generated_at_339), formatTime(generatedAt, text))
        blocks += Block.Divider

        blocks += Block.Paragraph(text.get(R.string.feature_print_parameters_273), TextStyle.SECTION, gapAfter = 8)
        val materials = linkedMapOf<String, Double>()
        var totalGrams = 0.0
        var totalHours = 0.0
        var totalPlates = 0
        var multicolorCount = 0
        quotes.forEach { quote ->
            val material = quote.optString("material", text.get(R.string.feature_unspecified_340))
            val grams = quote.optString("grams").toDoubleOrNull() ?: 0.0
            materials[material] = (materials[material] ?: 0.0) + grams
            totalGrams += grams
            totalHours += quote.optString("hours").toDoubleOrNull() ?: 0.0
            totalPlates += quote.optString("plates").toIntOrNull() ?: 0
            if (quote.optBoolean("multicolor")) multicolorCount++
        }
        materials.forEach { (material, grams) -> blocks += Block.Row(text.get(R.string.feature_value_usage_341, material), "${formatNumber(grams)} g") }
        blocks += Block.Row(text.get(R.string.feature_total_filament_342), "${formatNumber(totalGrams)} g", strong = true)
        blocks += Block.Row(text.get(R.string.feature_total_print_time_276), text.get(R.string.feature_value_hours_277, formatNumber(totalHours)))
        blocks += Block.Row(text.get(R.string.feature_print_plates_238), text.get(R.string.feature_value_plates_343, totalPlates))
        blocks += Block.Row(text.get(R.string.feature_multicolor_printing_278), when {
            multicolorCount == 0 -> text.get(R.string.feature_no_280)
            multicolorCount == quotes.size -> text.get(R.string.feature_all_multicolor_344)
            else -> text.get(R.string.feature_includes_multicolor_value_value_quotes_345, multicolorCount, quotes.size)
        })
        blocks += Block.Divider

        blocks += Block.Paragraph(text.get(R.string.feature_cost_breakdown_cny_346), TextStyle.SECTION, gapAfter = 8)
        val allBreakdownsAvailable = quotes.isNotEmpty() && quotes.all { it.optBoolean("breakdownAvailable") }
        fun sum(field: String): Long = quotes.sumOf { it.optLong(field) }
        if (allBreakdownsAvailable) {
            blocks += Block.Paragraph(text.get(R.string.feature_production_costs_included_in_the_subtotal_not_charged_twice_347), TextStyle.SMALL, gapAfter = 4)
            blocks += Block.Row(text.get(R.string.feature_material_cost_282), money(sum("materialCents")))
            blocks += Block.Row(text.get(R.string.feature_electricity_283), money(sum("electricityCents")))
            blocks += Block.Row(text.get(R.string.feature_depreciation_284), money(sum("depreciationCents")))
            blocks += Block.Row(text.get(R.string.feature_multicolor_waste_and_fees_285), money(sum("multicolorCents")))
            blocks += Block.Row(text.get(R.string.feature_production_subtotal_costs_plus_markup_348), money(sum("markedUpCents")), strong = true, gapBefore = 8)
            blocks += Block.Row(text.get(R.string.feature_service_fee_287), money(sum("serviceCents")))
            // Shipping (including custom rows explicitly named 运费) is represented exactly once.
            val shippingExtrasCents = quotes.sumOf { quote ->
                quote.optJSONArray("extras").objects()
                    .filter { isReceiptShippingFee(it.optString("title")) }
                    .sumOf { extra -> runCatching { (BigDecimal(extra.optString("amount")) * BigDecimal(100)).toLong() }.getOrDefault(0L) }
            }
            val shippingTotal = sum("shippingCents") + shippingExtrasCents
            val allManualExtras = quotes.flatMap { it.optJSONArray("extras").objects() }
            val namedManualExtras = allManualExtras
                .filter { extra ->
                    val name = extra.optString("title").trim()
                    name.isNotBlank() && !isReceiptShippingFee(name)
                }
                .groupBy { it.optString("title").trim() }
                .toSortedMap()
            val manualExtrasTotal = namedManualExtras.values.sumOf { rows ->
                rows.sumOf { extra -> runCatching { (BigDecimal(extra.optString("amount")) * BigDecimal(100)).toLong() }.getOrDefault(0L) }
            }
            val unallocatedPresetFees = (sum("extraCents") - shippingExtrasCents - manualExtrasTotal).coerceAtLeast(0L)
            blocks += Block.Row(text.get(R.string.feature_shipping_214), money(shippingTotal))
            namedManualExtras.forEach { (name, rows) ->
                val amount = rows.sumOf { extra -> runCatching { (BigDecimal(extra.optString("amount")) * BigDecimal(100)).toLong() }.getOrDefault(0L) }
                blocks += Block.Row(name, money(amount))
            }
            if (unallocatedPresetFees > 0L) blocks += Block.Row(text.get(R.string.feature_preset_fees_not_itemized_349), money(unallocatedPresetFees))
            val subtotal = sum("markedUpCents") + sum("serviceCents") + shippingTotal + manualExtrasTotal + unallocatedPresetFees
            val adjustment = sum("total") - subtotal
            if (adjustment != 0L) blocks += Block.Row(text.get(R.string.feature_minimum_price_rounding_adjustment_350), money(adjustment))
        }
        blocks += Block.Divider
        blocks += Block.Row(text.get(R.string.feature_quote_total_351), money(quotes.sumOf { it.optLong("total") }), strong = true, gapBefore = 8, largeValue = true)
        blocks += Block.Paragraph(text.get(R.string.feature_note_166), TextStyle.SECTION, gapBefore = 14, gapAfter = 4)
        val notes = quotes.mapNotNull { quote ->
            quote.optString("note").trim().takeIf(String::isNotBlank)?.let { "${quote.optString("id")}: $it" }
        }
        notes.forEach { blocks += Block.Paragraph(it, TextStyle.SMALL, gapAfter = 2) }
        blocks += Block.Divider
        return blocks
    }

    private fun blockHeight(block: Block, width: Float): Int = when (block) {
        is Block.Paragraph -> block.gapBefore + wrapText(block.text, textPaint(block.style), width).size * block.style.lineHeight + block.gapAfter
        is Block.Row -> {
            val labelPaint = textPaint(TextStyle.BODY, boldOverride = block.strong)
            val valueStyle = if (block.largeValue) TextStyle.TOTAL else TextStyle.BODY
            val valuePaint = textPaint(valueStyle, boldOverride = block.strong)
            val valueWidth = (width * 0.56f).coerceAtMost(width - 180f).coerceAtLeast(150f)
            val labelWidth = (width - valueWidth - 28f).coerceAtLeast(150f)
            val labelLines = wrapText(block.label, labelPaint, labelWidth).size
            val valueLines = wrapText(block.value, valuePaint, valueWidth).size
            block.gapBefore + maxOf(
                if (block.largeValue) 82 else 48,
                labelLines * TextStyle.BODY.lineHeight + 4,
                valueLines * valueStyle.lineHeight + 4,
            )
        }
        Block.Divider -> 34
    }

    private fun textPaint(style: TextStyle, boldOverride: Boolean = style.bold) = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        color = style.color
        textSize = style.size
        typeface = if (boldOverride) android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
        else android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL)
    }

    private fun wrapText(value: String, paint: Paint, maxWidth: Float): List<String> {
        if (value.isEmpty()) return listOf("")
        val result = mutableListOf<String>()
        value.split('\n').forEach { paragraph ->
            var remaining = paragraph
            if (remaining.isEmpty()) {
                result += ""
            } else {
                while (remaining.isNotEmpty()) {
                    var count = paint.breakText(remaining, true, maxWidth, null).coerceAtLeast(1)
                    if (count < remaining.length) {
                        val wordBoundary = remaining.lastIndexOf(' ', count)
                        if (wordBoundary > count / 3) count = wordBoundary
                    }
                    if (count < remaining.length && count > 0 && remaining[count - 1].isHighSurrogate()) count--
                    if (count <= 0) count = 1
                    result += remaining.substring(0, count).trimEnd()
                    remaining = remaining.substring(count).trimStart()
                }
            }
        }
        return result
    }

    private fun drawWatermark(canvas: Canvas, document: JSONObject, height: Int, text: FeatureText) {
        val ids = document.optJSONArray("quoteIds").toStringList()
        val projectId = document.optString("projectId")
        val watermarkText = if (projectId.isNotBlank()) text.get(R.string.feature_project_id_value_352, projectId) else text.get(R.string.feature_quote_id_valuevalue_353, ids.take(4).joinToString(" · "), if (ids.size > 4) " · +${ids.size - 4}" else "")
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(42, 80, 80, 80)
            textSize = 48f
            typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
        }
        canvas.save()
        canvas.rotate(-24f, IMAGE_WIDTH / 2f, height / 2f)
        var y = -height.toFloat()
        while (y < height * 2f) {
            canvas.drawText(watermarkText, -80f, y, paint)
            y += 250f
        }
        canvas.restore()
    }

    private fun getOrCreateSigningKey(): SecretKey {
        getExistingSigningKey()?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY,
            ).setKeySize(256).setDigests(KeyProperties.DIGEST_SHA256).build(),
        )
        return generator.generateKey()
    }

    private fun getExistingSigningKey(): SecretKey? {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        return keyStore.getKey(KEY_ALIAS, null) as? SecretKey
    }

    private fun hmac(key: SecretKey, input: ByteArray): ByteArray = Mac.getInstance(HMAC_ALGORITHM).run {
        init(key)
        doFinal(input)
    }

    private fun signatureInput(width: Int, height: Int, imageHash: String, body: String): ByteArray =
        "COMPONENT_MANAGER_QUOTE_PNG_V1\n$width\n$height\n$imageHash\n$body".toByteArray(StandardCharsets.UTF_8)

    private fun JSONArray?.objects(): List<JSONObject> {
        if (this == null) return emptyList()
        return (0 until length()).mapNotNull { optJSONObject(it) }
    }

    private fun JSONArray?.toStringList(): List<String> {
        val array = this ?: return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            array.optString(index).takeIf(String::isNotBlank)
        }
    }

    private fun isReceiptShippingFee(title: String): Boolean =
        title.trim().lowercase(Locale.ROOT) in setOf("运费", "手动运费", "shipping", "manual shipping")

    private fun formatTime(timestamp: Long, text: FeatureText): String = if (timestamp <= 0L) text.get(R.string.feature_unknown_time_213) else
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date(timestamp))

    private fun formatNumber(value: Double): String = if (!value.isFinite()) "0" else
        BigDecimal.valueOf(value).setScale(2, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

    private fun money(cents: Long): String = "¥${"%.2f".format(Locale.ROOT, cents / 100.0)}"
}
