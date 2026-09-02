package link.agroculturescare.document

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import link.agroculturescare.document.model.DocumentPage

/**
 * Извлекает текст постранично. getText(document) целиком не гарантирует form-feed
 * между страницами у всех PDF, поэтому страницы читаются по одной через
 * startPage/endPage — так page у DocumentChunk соответствует реальному номеру
 * страницы в PDF (см. minirag.pdf.PdfReader, откуда портирован этот подход).
 */
class PdfReader(context: Context) {

    init {
        PDFBoxResourceLoader.init(context.applicationContext)
    }

    fun readPages(file: File): List<DocumentPage> {
        val document = PDDocument.load(file)
        return document.use { doc ->
            val stripper = PDFTextStripper()
            (1..doc.numberOfPages).map { pageNumber ->
                stripper.startPage = pageNumber
                stripper.endPage = pageNumber
                DocumentPage(number = pageNumber, text = stripper.getText(doc))
            }
        }
    }
}
