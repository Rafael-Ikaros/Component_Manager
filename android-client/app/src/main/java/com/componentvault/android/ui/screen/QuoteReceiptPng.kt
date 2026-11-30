package com.componentvault.android.ui.screen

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
)

/**
 * LSB payload framing and a pixel fingerprint that deliberately ignores only the
 * three RGB least-significant bits used to carry the hidden receipt envelope.
 */
internal object QuoteReceiptStego {
    private val MAGIC = "CVQPNG01".toByteArray(StandardCharsets.US_ASCII)
    private const val HEADER_BYTES = 12
    const val MAX_PAYLOAD_BYTES = 512 * 1024

    fun embed(pixels: IntArray, payload: ByteArray) {
        require(payload.isNotEmpty() && payload.size <= MAX_PAYLOAD_BYTES) { "报价凭证隐写数据过大。" }
        val framed = ByteBuffer.allocate(HEADER_BYTES + payload.size)
            .order(ByteOrder.BIG_ENDIAN)
            .put(MAGIC)
            .putInt(payload.size)
            .put(payload)
            .array()
        require(framed.size.toLong() * 8L <= pixels.size.toLong() * 3L) {
            "报价单内容过多，无法完整写入隐写水印。请减少项目集中的报价单数量后分批导出。"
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

    private sealed interface Block {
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

    private enum class TextStyle(val size: Float, val bold: Boolean, val color: Int, val lineHeight: Int) {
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

    fun createSigned(documentJson: String): Bitmap {
        val document = JSONObject(documentJson)
        val bitmap = renderBase(document)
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
            QuoteReceiptStego.embed(pixels, envelope)
            bitmap.setPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            return bitmap
        } catch (error: Throwable) {
            bitmap.recycle()
            throw error
        }
    }

    fun verifyPng(input: InputStream): QuoteReceiptVerification {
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
                        return QuoteReceiptVerification(QuoteReceiptVerificationStatus.INVALID_IMAGE, message = "图片文件超过 32 MB，已拒绝读取。")
                    }
                    output.write(buffer, 0, read)
                }
                output.toByteArray()
            }
        } catch (error: Exception) {
            return QuoteReceiptVerification(QuoteReceiptVerificationStatus.INVALID_IMAGE, message = "无法读取图片：${error.message ?: "未知错误"}")
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val width = bounds.outWidth
        val height = bounds.outHeight
        if (width <= 0 || height <= 0 || width.toLong() * height.toLong() > MAX_IMAGE_PIXELS) {
            return QuoteReceiptVerification(QuoteReceiptVerificationStatus.INVALID_IMAGE, message = "图片格式无效或尺寸过大。请导入原始 PNG 报价凭证。")
        }
        val bitmap = BitmapFactory.decodeByteArray(
            bytes, 0, bytes.size,
            BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888; inMutable = false },
        ) ?: return QuoteReceiptVerification(QuoteReceiptVerificationStatus.INVALID_IMAGE, message = "图片无法解码。")

        return try {
            verifyBitmap(bitmap)
        } finally {
            bitmap.recycle()
        }
    }

    private fun verifyBitmap(bitmap: Bitmap): QuoteReceiptVerification {
        if (bitmap.width.toLong() * bitmap.height.toLong() > MAX_IMAGE_PIXELS) {
            return QuoteReceiptVerification(QuoteReceiptVerificationStatus.INVALID_IMAGE, message = "图片尺寸超过校验上限。")
        }
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val envelopeBytes = QuoteReceiptStego.extract(pixels)
            ?: return QuoteReceiptVerification(QuoteReceiptVerificationStatus.NOT_A_RECEIPT, message = "未发现有效的报价单隐写水印。请导入软件导出的原始 PNG 文件。")
        val envelope = runCatching { JSONObject(String(envelopeBytes, StandardCharsets.UTF_8)) }.getOrElse {
            return QuoteReceiptVerification(QuoteReceiptVerificationStatus.TAMPERED, message = "报价凭证的隐写数据无法解析，文件可能已损坏或被修改。")
        }
        if (envelope.optInt("version") != 1 || envelope.optInt("width") != bitmap.width || envelope.optInt("height") != bitmap.height) {
            return QuoteReceiptVerification(QuoteReceiptVerificationStatus.TAMPERED, message = "报价凭证版本或图像尺寸不匹配。")
        }
        val body = envelope.optString("body")
        val expectedFingerprint = envelope.optString("imageSha256")
        val actualFingerprint = QuoteReceiptStego.fingerprint(bitmap.width, bitmap.height, pixels)
        val document = runCatching { JSONObject(body) }.getOrElse {
            return QuoteReceiptVerification(QuoteReceiptVerificationStatus.TAMPERED, message = "报价凭证内容无法解析。")
        }
        val ids = document.optJSONArray("quoteIds").toStringList()
        val bodyQuotes = document.optJSONArray("quotes").objects()
        val bodyIds = bodyQuotes.map { it.optString("id") }
        val projectName = document.optString("projectName")
        if (document.optInt("schema") != 1 || ids.isEmpty() || ids != bodyIds) {
            return QuoteReceiptVerification(QuoteReceiptVerificationStatus.TAMPERED, ids, projectName, "报价单隐写数据的结构或编号列表无效。")
        }
        if (!expectedFingerprint.equals(actualFingerprint, ignoreCase = true)) {
            return QuoteReceiptVerification(
                QuoteReceiptVerificationStatus.TAMPERED,
                ids,
                projectName,
                "图像像素校验失败：凭证画面与导出时不一致，文件内容可能已被编辑、裁剪、缩放或转换。",
            )
        }
        val key = getExistingSigningKey() ?: return QuoteReceiptVerification(
            QuoteReceiptVerificationStatus.KEY_UNAVAILABLE,
            ids,
            projectName,
            "图像像素未发生变化，但本机没有对应的签名密钥。凭证可能由其他设备/安装实例生成，或原应用密钥已丢失。",
        )
        val suppliedSignature = runCatching { Base64.decode(envelope.optString("signature"), Base64.DEFAULT) }.getOrNull()
            ?: return QuoteReceiptVerification(QuoteReceiptVerificationStatus.TAMPERED, ids, projectName, "签名字段无效。")
        val expectedSignature = runCatching {
            hmac(key, signatureInput(bitmap.width, bitmap.height, expectedFingerprint, body))
        }.getOrElse {
            return QuoteReceiptVerification(QuoteReceiptVerificationStatus.KEY_UNAVAILABLE, ids, projectName, "无法访问本机报价凭证密钥：${it.message ?: "未知错误"}")
        }
        val validSignature = MessageDigest.isEqual(expectedSignature, suppliedSignature)
        if (!validSignature) {
            return QuoteReceiptVerification(
                QuoteReceiptVerificationStatus.TAMPERED,
                ids,
                projectName,
                "签名校验失败：内容可能被篡改，也可能由另一台设备或另一安装实例生成。",
            )
        }
        return QuoteReceiptVerification(
            QuoteReceiptVerificationStatus.VALID,
            ids,
            projectName,
            "隐写报价单号、完整图像像素摘要和本机签名均验证通过，未发现篡改。",
        )
    }

    private fun renderBase(document: JSONObject): Bitmap {
        val blocks = buildBlocks(document)
        val left = 76f
        val right = IMAGE_WIDTH - 76f
        val contentWidth = right - left
        val heights = blocks.map { block -> blockHeight(block, contentWidth) }
        val verticalPadding = 86
        val height = (verticalPadding + heights.sum() + 86).coerceAtLeast(1_600)
        require(IMAGE_WIDTH.toLong() * height.toLong() <= MAX_IMAGE_PIXELS) { "项目内容太多，单张 PNG 报价凭证超过尺寸限制；请拆分项目集后分别导出。" }
        val bitmap = Bitmap.createBitmap(IMAGE_WIDTH, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        drawWatermark(canvas, document, height)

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
        val footerPaint = textPaint(TextStyle.FOOTER)
        val footer = "本图为带隐写签名的报价凭证 · 请保留原始 PNG 文件进行校验"
        canvas.drawText(footer, (IMAGE_WIDTH - footerPaint.measureText(footer)) / 2f, height - 42f, footerPaint)
        return bitmap
    }

    private fun buildBlocks(document: JSONObject): List<Block> {
        val quotes = document.optJSONArray("quotes").objects()
        val ids = document.optJSONArray("quoteIds").toStringList()
        val projectName = document.optString("projectName")
        val projectNote = document.optString("projectNote")
        val generatedAt = document.optLong("generatedAt")
        val blocks = mutableListOf<Block>()
        blocks += Block.Paragraph("COMPONENT VAULT", TextStyle.BRAND, centered = true, gapAfter = 8)
        blocks += Block.Paragraph("3D 打印报价凭证", TextStyle.TITLE, centered = true, gapAfter = 4)
        blocks += Block.Paragraph("正式凭证 / PNG · 数字隐写签名", TextStyle.SUBTITLE, centered = true, gapAfter = 18)
        blocks += Block.Divider
        if (projectName.isNotBlank()) {
            blocks += Block.Row("项目集", projectName, strong = true)
            if (projectNote.isNotBlank()) blocks += Block.Paragraph("项目备注：$projectNote", TextStyle.SMALL, gapAfter = 8)
        }
        blocks += Block.Paragraph("报价单号", TextStyle.SECTION, gapBefore = 10, gapAfter = 4)
        blocks += Block.Paragraph(ids.joinToString("  ·  ").ifBlank { "编号缺失" }, TextStyle.IDS, gapAfter = 8)
        blocks += Block.Row("报价单数量", "${quotes.size} 单")
        blocks += Block.Row("生成时间", formatTime(generatedAt))
        val statuses = quotes.map { if (it.optString("status") == "final") "只读" else "草稿" }.distinct()
        blocks += Block.Row("报价状态", statuses.singleOrNull() ?: "包含草稿与只读报价")
        blocks += Block.Divider

        blocks += Block.Paragraph("打印参数", TextStyle.SECTION, gapAfter = 8)
        val materials = linkedMapOf<String, Double>()
        var totalGrams = 0.0
        var totalHours = 0.0
        var totalPlates = 0
        var multicolorCount = 0
        quotes.forEach { quote ->
            val material = quote.optString("material", "未注明")
            val grams = quote.optString("grams").toDoubleOrNull() ?: 0.0
            materials[material] = (materials[material] ?: 0.0) + grams
            totalGrams += grams
            totalHours += quote.optString("hours").toDoubleOrNull() ?: 0.0
            totalPlates += quote.optString("plates").toIntOrNull() ?: 0
            if (quote.optBoolean("multicolor")) multicolorCount++
        }
        materials.forEach { (material, grams) -> blocks += Block.Row("$material 用量", "${formatNumber(grams)} g") }
        blocks += Block.Row("耗材总量", "${formatNumber(totalGrams)} g", strong = true)
        blocks += Block.Row("总打印时间", "${formatNumber(totalHours)} 小时")
        blocks += Block.Row("打印盘数", "$totalPlates 盘")
        val printerGroups = quotes.groupBy { it.optString("printerModel").ifBlank { "未记录" } }
        printerGroups.forEach { (printer, rows) -> blocks += Block.Row("打印机型号", "$printer × ${rows.size} 单") }
        val nozzleFactors = quotes.map { it.optString("nozzleMultiplier").ifBlank { "未记录" } }.distinct()
        val timeFactors = quotes.map { it.optString("timeMultiplier").ifBlank { "未记录" } }.distinct()
        blocks += Block.Row("喷嘴倍率", nozzleFactors.joinToString(" / "))
        blocks += Block.Row("时间倍率", timeFactors.joinToString(" / "))
        blocks += Block.Row("多色打印", when {
            multicolorCount == 0 -> "否"
            multicolorCount == quotes.size -> "全部为多色"
            else -> "包含多色（$multicolorCount/${quotes.size} 单）"
        })
        blocks += Block.Divider

        blocks += Block.Paragraph("费用明细（人民币）", TextStyle.SECTION, gapAfter = 8)
        val allBreakdownsAvailable = quotes.isNotEmpty() && quotes.all { it.optBoolean("breakdownAvailable") }
        fun sum(field: String): Long = quotes.sumOf { it.optLong(field) }
        if (allBreakdownsAvailable) {
            blocks += Block.Paragraph("生产成本构成（已计入生产费用小计，不重复计价）", TextStyle.SMALL, gapAfter = 4)
            blocks += Block.Row("材料成本", money(sum("materialCents")))
            blocks += Block.Row("电费", money(sum("electricityCents")))
            blocks += Block.Row("设备折旧", money(sum("depreciationCents")))
            blocks += Block.Row("多色损耗及附加", money(sum("multicolorCents")))
            blocks += Block.Row("生产费用小计（含上述成本与加价）", money(sum("markedUpCents")), strong = true, gapBefore = 8)
            blocks += Block.Row("服务费", money(sum("serviceCents")))
            // Shipping (including custom rows explicitly named 运费) is represented exactly once.
            val shippingExtrasCents = quotes.sumOf { quote ->
                quote.optJSONArray("extras").objects()
                    .filter { it.optString("title").trim().equals("运费", true) || it.optString("title").trim().equals("手动运费", true) }
                    .sumOf { extra -> runCatching { (BigDecimal(extra.optString("amount")) * BigDecimal(100)).toLong() }.getOrDefault(0L) }
            }
            val shippingTotal = sum("shippingCents") + shippingExtrasCents
            val allManualExtras = quotes.flatMap { it.optJSONArray("extras").objects() }
            val namedManualExtras = allManualExtras
                .filter { extra ->
                    val name = extra.optString("title").trim()
                    name.isNotBlank() && !name.equals("运费", true) && !name.equals("手动运费", true)
                }
                .groupBy { it.optString("title").trim() }
                .toSortedMap()
            val manualExtrasTotal = namedManualExtras.values.sumOf { rows ->
                rows.sumOf { extra -> runCatching { (BigDecimal(extra.optString("amount")) * BigDecimal(100)).toLong() }.getOrDefault(0L) }
            }
            val unallocatedPresetFees = (sum("extraCents") - shippingExtrasCents - manualExtrasTotal).coerceAtLeast(0L)
            blocks += Block.Row("运费", money(shippingTotal))
            namedManualExtras.forEach { (name, rows) ->
                val amount = rows.sumOf { extra -> runCatching { (BigDecimal(extra.optString("amount")) * BigDecimal(100)).toLong() }.getOrDefault(0L) }
                blocks += Block.Row(name, money(amount))
            }
            if (unallocatedPresetFees > 0L) blocks += Block.Row("预设附加费用（未拆分）", money(unallocatedPresetFees))
            val subtotal = sum("markedUpCents") + sum("serviceCents") + shippingTotal + manualExtrasTotal + unallocatedPresetFees
            val adjustment = sum("total") - subtotal
            if (adjustment != 0L) blocks += Block.Row("最低价 / 取整调整", money(adjustment))
        } else {
            blocks += Block.Paragraph("部分历史报价没有保存费用拆分数据，无法可靠还原分项；下方合计仍按原报价单金额累计。", TextStyle.SMALL)
        }
        blocks += Block.Divider
        blocks += Block.Row("报价单合计", money(quotes.sumOf { it.optLong("total") }), strong = true, gapBefore = 8, largeValue = true)
        blocks += Block.Paragraph("备注", TextStyle.SECTION, gapBefore = 14, gapAfter = 4)
        val notes = quotes.mapNotNull { quote ->
            quote.optString("note").trim().takeIf(String::isNotBlank)?.let { "${quote.optString("id")}: $it" }
        }
        if (notes.isEmpty()) blocks += Block.Paragraph("无报价备注", TextStyle.SMALL)
        else notes.forEach { blocks += Block.Paragraph(it, TextStyle.SMALL, gapAfter = 2) }
        blocks += Block.Divider
        blocks += Block.Paragraph("凭证校验：隐写报价单号 + 图像像素摘要 + 本机密钥签名", TextStyle.SMALL, centered = true, gapAfter = 6)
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
                    if (count < remaining.length && count > 0 && remaining[count - 1].isHighSurrogate()) count--
                    if (count <= 0) count = 1
                    result += remaining.substring(0, count).trimEnd()
                    remaining = remaining.substring(count).trimStart()
                }
            }
        }
        return result
    }

    private fun drawWatermark(canvas: Canvas, document: JSONObject, height: Int) {
        val ids = document.optJSONArray("quoteIds").toStringList()
        val watermarkText = "报价单号 ${ids.take(4).joinToString(" · ")}${if (ids.size > 4) " · +${ids.size - 4}" else ""}"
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

    private fun formatTime(timestamp: Long): String = if (timestamp <= 0L) "时间未知" else
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date(timestamp))

    private fun formatNumber(value: Double): String = if (!value.isFinite()) "0" else
        BigDecimal.valueOf(value).setScale(2, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

    private fun money(cents: Long): String = "¥${"%.2f".format(Locale.ROOT, cents / 100.0)}"
}
