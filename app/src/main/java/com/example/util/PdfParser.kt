package com.example.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import com.example.data.MenuItem
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

class NoTextFoundException(message: String) : Exception(message)

object PdfParser {

    private const val MAX_OCR_DIMENSION = 2048

    private val flatPricePattern = Regex(
        """(?:^|[\s.\-,]+)(?:Rs\.?|₹|INR|\$)?\s*((?:\d{1,3}(?:,\d{2,3})+|\d+)(?:\.\d{1,2})?)\s*$""",
        RegexOption.IGNORE_CASE
    )

    suspend fun parseMenuPdf(context: Context, uri: Uri): List<MenuItem> = withContext(Dispatchers.IO) {
        val tempFile = File(context.cacheDir, "temp_pdf_${System.currentTimeMillis()}.pdf")
        var pfd: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val allItems = mutableListOf<MenuItem>()

        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw Exception("Could not open the selected PDF file.")
            input.use { inStream ->
                FileOutputStream(tempFile).use { output ->
                    inStream.copyTo(output)
                }
            }

            pfd = ParcelFileDescriptor.open(tempFile, ParcelFileDescriptor.MODE_READ_ONLY)
            renderer = PdfRenderer(pfd)
            if (renderer.pageCount == 0) {
                throw Exception("The selected PDF has no pages.")
            }

            for (i in 0 until renderer.pageCount) {
                var bitmap: Bitmap? = null
                val page = renderer.openPage(i)
                try {
                    if (page.width <= 0 || page.height <= 0) continue
                    val targetScale = minOf(
                        2f,
                        MAX_OCR_DIMENSION.toFloat() / max(page.width, page.height).toFloat()
                    ).coerceAtLeast(0.5f)
                    val bmpWidth = (page.width * targetScale).roundToInt().coerceAtLeast(1)
                    val bmpHeight = (page.height * targetScale).roundToInt().coerceAtLeast(1)

                    bitmap = Bitmap.createBitmap(bmpWidth, bmpHeight, Bitmap.Config.ARGB_8888)
                    bitmap.eraseColor(android.graphics.Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                } finally {
                    page.close()
                }

                if (bitmap != null) {
                    try {
                        val image = InputImage.fromBitmap(bitmap, 0)
                        val result = recognizer.process(image).await()
                        allItems.addAll(parsePageResult(result, bitmap.width))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        e.printStackTrace()
                    } finally {
                        bitmap.recycle()
                    }
                }
            }
        } finally {
            try {
                recognizer.close()
            } catch (_: Exception) {
            }
            try {
                renderer?.close()
            } catch (_: Exception) {
            }
            try {
                pfd?.close()
            } catch (_: Exception) {
            }
            tempFile.delete()
        }

        if (allItems.isEmpty()) {
            throw NoTextFoundException("No menu items with valid prices were detected in the selected PDF, image or camera scan.\n\nPlease make sure the menu is clearly visible and that prices are included.")
        }

        allItems
    }

    suspend fun parseMenuImages(context: Context, uris: List<Uri>): List<MenuItem> = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) throw Exception("No images could be processed.")

        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val allItems = mutableListOf<MenuItem>()

        try {
            for (uri in uris) {
                var bitmap: Bitmap? = null
                try {
                    bitmap = decodeScaledBitmap(context, uri)
                    if (bitmap != null) {
                        val image = InputImage.fromBitmap(bitmap, 0)
                        val result = recognizer.process(image).await()
                        allItems.addAll(parsePageResult(result, bitmap.width))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    e.printStackTrace()
                } finally {
                    bitmap?.recycle()
                }
            }
        } finally {
            try {
                recognizer.close()
            } catch (_: Exception) {
            }
        }

        if (allItems.isEmpty()) {
            throw NoTextFoundException("No menu items with valid prices were detected in the selected PDF, image or camera scan.\n\nPlease make sure the menu is clearly visible and that prices are included.")
        }

        allItems
    }

    private fun decodeScaledBitmap(context: Context, uri: Uri): Bitmap? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = true
                val maxDim = max(info.size.width, info.size.height)
                if (maxDim > MAX_OCR_DIMENSION) {
                    val ratio = MAX_OCR_DIMENSION.toFloat() / maxDim.toFloat()
                    decoder.setTargetSize(
                        (info.size.width * ratio).roundToInt().coerceAtLeast(1),
                        (info.size.height * ratio).roundToInt().coerceAtLeast(1)
                    )
                }
            }
        } else {
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, boundsOpts)
            }
            var sampleSize = 1
            val maxDim = max(boundsOpts.outWidth, boundsOpts.outHeight)
            while (maxDim / sampleSize > MAX_OCR_DIMENSION) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val decoded = context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, decodeOpts)
            } ?: return null

            val rotationDegrees = context.contentResolver.openInputStream(uri)?.use { stream ->
                val exif = ExifInterface(stream)
                when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f

            if (rotationDegrees != 0f) {
                val matrix = Matrix().apply { postRotate(rotationDegrees) }
                val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
                if (rotated !== decoded) decoded.recycle()
                rotated
            } else {
                decoded
            }
        }
    }

    private fun parsePageResult(result: Text, pageWidth: Int): List<MenuItem> {
        val parsedItems = RowSegmentMenuParser.parse(result, pageWidth)
        if (parsedItems.isNotEmpty()) {
            return parsedItems.map { parsed ->
                MenuItem(
                    id = 0,
                    name = parsed.name,
                    price = parsed.price,
                    category = parsed.category,
                    description = "",
                    imageUrl = "",
                    isActive = true
                )
            }
        }
        val textBlocksStr = result.textBlocks.joinToString("\n") { it.text }
        return parseTextLocallyFlat(textBlocksStr)
    }

    private fun parseTextLocallyFlat(text: String, initialCategory: String = "Uncategorized"): List<MenuItem> {
        val items = mutableListOf<MenuItem>()
        var currentCategory = initialCategory

        val lines = text.split('\n').map { it.trim() }.filter { it.isNotEmpty() }

        for (line in lines) {
            if (line.lastOrNull()?.isDigit() == true) {
                val matchResult = flatPricePattern.find(line)
                if (matchResult != null) {
                    val itemName = line.substring(0, matchResult.range.first)
                        .trim()
                        .replace(Regex("""[.\-\s,:;]+$"""), "")
                        .trim()
                    val price = matchResult.groupValues[1].replace(",", "").toDoubleOrNull()

                    if (itemName.isNotBlank() && price != null && price > 0) {
                        items.add(
                            MenuItem(
                                id = 0,
                                name = itemName,
                                price = price,
                                category = currentCategory,
                                description = "",
                                imageUrl = "",
                                isActive = true
                            )
                        )
                    }
                    continue
                }
            }
            if (line.length in 3..30 && !line.contains(Regex("""\d"""))) {
                currentCategory = line.split(" ").joinToString(" ") {
                    it.replaceFirstChar { char ->
                        if (char.isLowerCase()) char.titlecase(java.util.Locale.getDefault()) else char.toString()
                    }
                }
            }
        }

        return items
    }
}
