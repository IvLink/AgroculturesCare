package link.agroculturescare.rag

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import link.agroculturescare.rag.model.RetrievedDocument
import link.agroculturescare.rag.retrieval.LexicalDocument
import link.agroculturescare.rag.retrieval.LexicalRetriever
import link.agroculturescare.rag.retrieval.RELEVANCE_MAX_DISTANCE
import link.agroculturescare.rag.retrieval.fuseByRank
import link.agroculturescare.rag.retrieval.isQueryInDomain
import link.agroculturescare.rag.retrieval.keepLeadingEntry
import link.agroculturescare.rag.retrieval.keepTopEntries

private fun doc(
    id: Long,
    text: String = "текст",
    title: String? = null
) = RetrievedDocument(id = id, text = text, relevance = 1f, page = 1, section = null, title = title)

/**
 * Лексический поиск (BM25) — то, ради чего он добавлен: точное совпадение термина, которое
 * эмбеддинг «смазывает» (см. docs/rag-cross-contamination.md, замер RecallProbeTest).
 */
class LexicalRetrieverTest {

    private val corpus = listOf(
        LexicalDocument(1, "Выпревание (полегание, \"черная ножка\"). Выпревание сеянцев при заражении видами рода Pythium."),
        LexicalDocument(2, "Вершинная гниль плодов томата. Появляются вдавленные пятна на вершине плода."),
        LexicalDocument(3, "Фитофтороз пасленовых. Возбудитель Phytophthora infestans, поражает листья и плоды.")
    )

    @Test
    fun findsEntryByExactTerm() {
        val hits = LexicalRetriever(corpus).search("черная ножка томата", topN = 3)

        assertEquals(1L, hits.first().id, "Ожидали запись про черную ножку первой, получили: $hits")
    }

    /** Русские падежи: в вопросе «ножка», в документе «ножка»/«ножку» — без стеммера промах. */
    @Test
    fun matchesAcrossRussianInflection() {
        val hits = LexicalRetriever(listOf(LexicalDocument(1, "Выпревание сеянцев, известное как черную ножку")))
            .search("черная ножка", topN = 3)

        assertTrue(hits.isNotEmpty(), "Стеммер должен связать «ножка» и «ножку»")
    }

    @Test
    fun returnsNothingForUnrelatedQuery() {
        val hits = LexicalRetriever(corpus).search("настройка роутера", topN = 3)

        assertTrue(hits.isEmpty(), "Совпадений быть не должно, получили: $hits")
    }

    @Test
    fun ignoresStopwordsOnly() {
        val hits = LexicalRetriever(corpus).search("и в на что", topN = 3)

        assertTrue(hits.isEmpty())
    }

    @Test
    fun handlesEmptyCorpus() {
        assertTrue(LexicalRetriever(emptyList()).search("фитофтороз", topN = 3).isEmpty())
    }
}

/**
 * Слияние ранжирований: оценки dense и BM25 несопоставимы, поэтому объединяются места, а не
 * значения (в MiniRAG этого шага нет — там порядок задаёт reranker).
 */
class CandidateFusionTest {

    @Test
    fun ranksDocumentFoundByBothMethodsHigher() {
        val fused = fuseByRank(listOf(listOf(1L, 2L, 3L), listOf(3L, 4L)))

        assertEquals(3L, fused.first(), "Найденный обоими способами должен быть первым: $fused")
    }

    /** Главное свойство: находка только лексического поиска не теряется. */
    @Test
    fun keepsDocumentFoundOnlyByOneMethod() {
        val fused = fuseByRank(listOf(listOf(1L, 2L), listOf(99L)))

        assertTrue(99L in fused, "Находка одного из методов обязана попасть в итог: $fused")
    }

    @Test
    fun handlesEmptyLists() {
        assertEquals(listOf(1L), fuseByRank(listOf(listOf(1L), emptyList())))
        assertTrue(fuseByRank(listOf(emptyList(), emptyList())).isEmpty())
    }
}

/**
 * Проверка «вопрос вообще по теме» — теперь на уровне запроса, а не каждого фрагмента: иначе
 * фильтр по дистанции выбрасывал бы находки BM25, у которых дистанция заведомо хуже порога.
 */
class QueryDomainGateTest {

    @Test
    fun acceptsQueryWhenBestHitIsClose() {
        assertTrue(isQueryInDomain(listOf(0.1734, 0.19)), "0.1734 — худший свой вопрос на замере: «цикадка»")
    }

    @Test
    fun rejectsQueryWhenEvenBestHitIsFar() {
        assertTrue(!isQueryInDomain(listOf(0.1872, 0.2262)), "0.1872 — лучший посторонний на замере: мнемоника")
    }

    @Test
    fun rejectsEmptyResult() {
        assertTrue(!isQueryInDomain(emptyList()))
    }

    @Test
    fun acceptsExactlyAtThreshold() {
        assertTrue(isQueryInDomain(listOf(RELEVANCE_MAX_DISTANCE)))
    }
}

class TopEntriesFilterTest {

    @Test
    fun keepsOnlyDominantEntry() {
        val documents = listOf(
            doc(1, title = "Фитофтороз"),
            doc(2, title = "Фитофтороз"),
            doc(3, title = "Фитофтороз"),
            doc(4, title = "Бурая пятнистость"),
            doc(5, title = "Сухая гниль")
        )

        val kept = keepTopEntries(documents)

        assertEquals(3, kept.size)
        assertTrue(kept.all { it.title == "Фитофтороз" })
    }

    /**
     * Дословно замер по вопросу про чёрную ножку: в верхних местах чередуются три записи, но
     * нужная лидирует по количеству. Отбор по верхним МЕСТАМ оставлял все три, и модель отвечала
     * про чужую болезнь.
     */
    @Test
    fun picksEntryWithMostFragmentsNotJustTopRanks() {
        val documents = listOf(
            doc(1, title = "Опробковение корней"),
            doc(2, title = "Выпревание"),
            doc(3, title = "Сухая гниль"),
            doc(4, title = "Выпревание"),
            doc(5, title = "Выпревание")
        )

        val kept = keepTopEntries(documents)

        assertEquals(3, kept.size)
        assertTrue(kept.all { it.title == "Выпревание" }, "Получили: ${kept.map { it.title }}")
    }

    /*
     * Ничья 2:2 — ровно та, что замерена на вершинной гнили: «Серая гниль» набирала столько же и
     * занимала два слота контекста из шести, вытесняя «Меры борьбы». Вопрос в пошаговом потоке
     * относится к одной записи, поэтому побеждает та, чей фрагмент выше.
     */
    @Test
    fun breaksATieByPlace() {
        val documents = listOf(
            doc(1, title = "Выпревание"),
            doc(2, title = "Фитофтороз"),
            doc(3, title = "Выпревание"),
            doc(4, title = "Фитофтороз")
        )

        val kept = keepTopEntries(documents)

        assertEquals(2, kept.size, "Из ничьей остаётся одна запись: ${kept.map { it.title }}")
        assertTrue(kept.all { it.title == "Выпревание" }, "Побеждает та, чей фрагмент выше")
    }

    /**
     * Находка BM25 стоит ниже чужой записи в слитом порядке, но выигрывает по количеству
     * фрагментов — должна уцелеть. Это и есть причина считать доминирование по количеству, а не
     * по верхним местам: dense-поиск не поднимает «Выпревание» вовсе, её приносит только BM25.
     */
    @Test
    fun keepsLexicalFindThatLosesOnPlaces() {
        val documents = listOf(
            doc(3, title = "Сухая гниль"),
            doc(1, title = "Выпревание"),
            doc(2, title = "Выпревание")
        )

        val kept = keepTopEntries(documents)

        assertEquals(listOf(1L, 2L), kept.map { it.id })
    }

    @Test
    fun handlesEmptyInput() {
        assertTrue(keepTopEntries(emptyList()).isEmpty())
    }
}

/**
 * Отбор для пайплайна с cross-encoder'ом: по лидеру, а не по количеству. Проверяется именно тот
 * случай, на котором отбор по количеству бесполезен — у каждой записи ровно по одному фрагменту.
 */
class LeadingEntryFilterTest {

    @Test
    fun keepsOnlyTheEntryThatCameFirst() {
        val documents = listOf(
            doc(1, title = "Выпревание"),
            doc(2, title = "Вершинная гниль"),
            doc(3, title = "Мозаика томата"),
            doc(4, title = "Выпревание")
        )

        val kept = keepLeadingEntry(documents)

        assertEquals(listOf(1L, 4L), kept.map { it.id })
    }

    /**
     * Ничья один к одному: лидера по количеству нет вовсе. Раньше отбор по количеству в таком
     * раскладе не фильтровал ничего и пропускал в контекст три разные болезни; теперь оба правила
     * сходятся на записи, чей фрагмент стоит первым.
     */
    @Test
    fun filtersEvenWhenEveryEntryHasASingleChunk() {
        val documents = listOf(
            doc(1, title = "Выпревание"),
            doc(2, title = "Вершинная гниль"),
            doc(3, title = "Мозаика томата")
        )

        assertEquals(listOf(1L), keepLeadingEntry(documents).map { it.id })
        assertEquals(listOf(1L), keepTopEntries(documents).map { it.id })
    }

    @Test
    fun leavesUntitledChunksAlone() {
        val documents = listOf(doc(1), doc(2, title = "Выпревание"), doc(3))

        assertEquals(3, keepLeadingEntry(documents).size)
    }

    @Test
    fun handlesEmptyResult() {
        assertTrue(keepLeadingEntry(emptyList()).isEmpty())
    }
}
