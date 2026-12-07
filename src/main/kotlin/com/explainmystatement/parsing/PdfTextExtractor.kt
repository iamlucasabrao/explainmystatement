package com.explainmystatement.parsing

import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException
import org.apache.pdfbox.text.PDFTextStripper
import java.io.IOException

class PasswordRequiredException(val wrongPassword: Boolean) : RuntimeException("PDF is password protected")
class InvalidPdfException(message: String) : RuntimeException(message)

/**
 * Extracts text from a PDF held only in memory. The original bytes are never written to disk,
 * cached or logged; callers drop the reference as soon as this returns (success or failure).
 */
object PdfTextExtractor {
    const val MAX_PAGES = 30

    fun extract(bytes: ByteArray, password: String? = null): String {
        if (bytes.size < 5 || String(bytes, 0, 5, Charsets.US_ASCII) != "%PDF-") {
            throw InvalidPdfException("File is not a PDF")
        }
        val document = try {
            Loader.loadPDF(bytes, password ?: "")
        } catch (e: InvalidPasswordException) {
            throw PasswordRequiredException(wrongPassword = !password.isNullOrEmpty())
        } catch (e: IOException) {
            throw InvalidPdfException("PDF could not be read")
        }
        document.use { doc ->
            if (doc.numberOfPages > MAX_PAGES) throw InvalidPdfException("PDF has too many pages")
            val stripper = PDFTextStripper().apply { sortByPosition = true }
            return stripper.getText(doc)
        }
    }
}
