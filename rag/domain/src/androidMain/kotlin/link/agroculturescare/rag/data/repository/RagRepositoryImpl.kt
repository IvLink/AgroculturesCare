package link.agroculturescare.rag.data.repository

import link.agroculturescare.document.splitMarkdownIntoChunks
import link.agroculturescare.embeddings.MultilingualE5Embedder
import link.agroculturescare.llm.GemmaEngine
import link.agroculturescare.rag.domain.repository.KnowledgeAnswerRepository
import link.agroculturescare.rag.domain.repository.KnowledgeIndexRepository
import link.agroculturescare.rag.domain.repository.KnowledgeSearchRepository
import link.agroculturescare.rag.model.KnowledgeAnswer
import link.agroculturescare.rag.model.RetrievedDocument
import link.agroculturescare.rag.rerank.BgeReranker
import link.agroculturescare.rag.rerank.RELEVANCE_THRESHOLD
import link.agroculturescare.rag.rerank.RerankCandidate
import link.agroculturescare.rag.retrieval.LexicalDocument
import link.agroculturescare.rag.retrieval.LexicalRetriever
import link.agroculturescare.rag.retrieval.buildContext
import link.agroculturescare.rag.retrieval.capPerSection
import link.agroculturescare.rag.retrieval.fuseByRank
import link.agroculturescare.rag.retrieval.gateRelevant
import link.agroculturescare.rag.retrieval.isQueryInDomain
import link.agroculturescare.rag.retrieval.keepLeadingEntry
import link.agroculturescare.rag.retrieval.keepTopEntries
import link.agroculturescare.vectorstore.VectorStore
import link.agroculturescare.vectorstore.model.StoredEmbedding

/*
 * Ширина поиска у КАЖДОГО источника (minirag.config.TOP_RETRIEVAL / TOP_LEXICAL).
 *
 * Пул кандидатов заведомо шире итогового контекста, и это не запас «на всякий случай»: узкий
 * top-N здесь — это баг recall'а. Нужный фрагмент просто не попадёт в пул, и cross-encoder,
 * который прекрасно отличил бы его от чужого, никогда его не увидит.
 *
 * Было по 8, и на индексе из Markdown этого перестало хватать: у вершинной гнили фрагмент «Мер
 * борьбы» не попадал в пул вовсе, и ответ честно сообщал «не указаны в контексте», хотя раздел в
 * справочнике есть. 16 — потому что записей 59, а разделов у записи до шести: пул должен вмещать
 * ВСЕ разделы ведущей записи, иначе отбор по записи выберет её неполной. Дороже это почти ничего:
 * поиск идёт по 293 фрагментам.
 */
private const val TOP_DENSE = 16
private const val TOP_LEXICAL = 16

/**
 * Сколько фрагментов одного раздела пускать в контекст.
 *
 * Один. В записи справочника шесть разделов («Возбудитель», «Переносчик», «Распространение»,
 * «Симптомы», «Условия развития», «Меры борьбы»), а слотов в контексте [AskKnowledgeParams] тоже
 * шесть — значит на каждый раздел ровно один, и полный обход записи гарантирован.
 *
 * Было два, и на индексе из PDF это не мешало: там разделы дробились на мелкие куски, и два
 * фрагмента одного раздела редко оказывались наверху. На индексе из Markdown разделы целые и
 * длинные, «Симптомы» и «Условия развития» дают по два фрагмента — и вдвоём занимают четыре слота
 * из шести. Замерено на вершинной гнили: в ответе появилось «Меры борьбы: не указаны в контексте»,
 * хотя раздел в справочнике есть.
 *
 * Цена: у длинного раздела в контекст уходит только первый фрагмент. Это осознанный размен —
 * потерять хвост «Симптомов» лучше, чем потерять «Меры борьбы» целиком, ради которых вопрос и
 * задаётся.
 */
private const val MAX_CHUNKS_PER_SECTION = 1

class RagRepositoryImpl(
    private val embedder: MultilingualE5Embedder,
    private val vectorStore: VectorStore,
    /*
     * Lazy, а не готовый движок: LLM нужна только [answer] — шагу 1 пошагового потока. Поиску
     * (searchKnowledge, шаг 2 через QueryBuilder) она не нужна вовсе, и без lazy любой ПОИСК тянул
     * бы в память 2.6 ГБ Gemma, которые ему не требуются, — а на устройстве с 6 ГБ это разница
     * между «работает» и «убито системой».
     */
    private val llm: Lazy<GemmaEngine>,
    /*
     * null — штатный режим, а не «модель забыли положить»: cross-encoder весит 571 МБ и на
     * устройстве с 6 ГБ не уживается с Gemma (замер: lowmemorykiller убивал процесс дважды, см.
     * RerankAvailability). Кто именно решает — RerankAvailability, а не этот класс.
     */
    private val reranker: BgeReranker?,
    private val relevanceThreshold: Float = RELEVANCE_THRESHOLD
) : KnowledgeIndexRepository, KnowledgeSearchRepository, KnowledgeAnswerRepository {

    /*
     * Лексический индекс строится по всему корпусу и живёт до следующей индексации. Строить его
     * на каждый поиск накладно (токенизация всех чанков), а держать вечно нельзя — после
     * добавления документов он устареет и перестанет находить новое.
     */
    private var cachedLexicalRetriever: LexicalRetriever? = null
    private var cachedCorpus: Map<Long, StoredEmbedding>? = null

    private fun lexicalRetriever(): LexicalRetriever = cachedLexicalRetriever ?: LexicalRetriever(
        corpusById().map { (id, record) -> LexicalDocument(id = id, text = record.text) }
    ).also { cachedLexicalRetriever = it }

    private fun corpusById(): Map<Long, StoredEmbedding> =
        cachedCorpus ?: vectorStore.all().associateBy { it.id }.also { cachedCorpus = it }

    private fun invalidateCorpus() {
        cachedLexicalRetriever = null
        cachedCorpus = null
    }

    /**
     * Есть ли в базе хоть что-то. Отметка о проиндексированности справочника
     * ([link.agroculturescare.document.BundledKnowledge]) и сама база — разные файлы, и разойтись
     * они могут: базу можно потерять, а отметку оставить.
     */
    override fun hasIndex(): Boolean = vectorStore.count() > 0

    /** Стирает индекс целиком — перед перестройкой, иначе записи задвоятся. */
    override fun clearIndex() {
        vectorStore.removeAll()
        invalidateCorpus()
    }

    override fun index(text: String) {
        vectorStore.put(label = text, vector = embedder.embedPassage(text))
        invalidateCorpus()
    }

    /**
     * Разбирает Markdown по уровням заголовков и индексирует каждый чанк
     * ВМЕСТЕ с его метаданными (раздел/заголовок записи, page=0): без них retrieval не может
     * ни отделить записи друг от друга в контексте, ни ограничить выдачу по разделам.
     */
    override fun indexMarkdown(markdown: String) {
        splitMarkdownIntoChunks(markdown).forEach { chunk ->
            val text = chunk.retrievalText()
            vectorStore.put(
                label = text,
                vector = embedder.embedPassage(text),
                page = chunk.page,
                section = chunk.section,
                title = chunk.title
            )
        }
        invalidateCorpus()
    }

    /**
     * Шаги 1-2 пайплайна: два независимых источника кандидатов и объединение по id.
     *
     * Отдельный публичный метод, а не приватная часть [search], по той же причине, что и
     * `buildCandidatePool` в MiniRag: калибровка порога релевантности обязана видеть пул ровно
     * такой формы, какой его видит cross-encoder в бою, иначе она откалибрует порог на другом
     * распределении score (см. RerankerCalibrationProbeTest).
     */
    fun candidatePool(query: String): List<StoredEmbedding> {
        val corpus = corpusById()
        if (corpus.isEmpty()) return emptyList()

        val denseIds = vectorStore.findNearest(embedder.embedQuery(query), TOP_DENSE).map { it.id }
        val lexicalIds = lexicalRetriever().search(query, TOP_LEXICAL).map { it.id }

        return (denseIds + lexicalIds).distinct().mapNotNull { id -> corpus[id] }
    }

    /**
     * Порядок шагов портирован из MiniRag (minirag.agents.AgroKnowledgeTool.execute):
     *
     * 1. пул кандидатов: dense (семантика, ловит переформулировки) плюс BM25 (точное совпадение
     *    термина, которое эмбеддинг «смазывает»);
     * 2. dedup по id — и только dedup: cosine similarity и BM25 живут на разных шкалах, поэтому
     *    выбирать здесь «лучший» score или сливать их по местам значит сравнивать несравнимое;
     * 3. cross-encoder: он видит запрос и фрагмент ОДНОВРЕМЕННО и оценивает именно их
     *    соответствие — это и есть настоящее решение о релевантности, ради которого два
     *    предыдущих шага работают на recall, а не на точность;
     * 4. [gateRelevant] — отсев по откалиброванному порогу;
     * 5. [capPerSection] — лимит на пару (запись, раздел), чтобы в составном вопросе один раздел
     *    не вытеснил другой.
     */
    override fun search(query: String, maxResults: Int): List<RetrievedDocument> {
        val ordered = reranker?.let { rerankedOrder(query, it) } ?: fusedOrder(query)
        return capPerSection(ordered, maxPerSection = MAX_CHUNKS_PER_SECTION, maxTotal = maxResults)
    }

    private fun rerankedOrder(query: String, reranker: BgeReranker): List<RetrievedDocument> {
        val corpus = corpusById()
        val pool = candidatePool(query)
        if (pool.isEmpty()) return emptyList()

        val reranked = reranker.rerank(
            query = query,
            documents = pool.map { RerankCandidate(id = it.id, text = it.text) },
            threshold = relevanceThreshold
        )

        val relevant = gateRelevant(reranked).mapNotNull { result ->
            corpus[result.id]?.toDocument(result.normalizedScore)
        }

        /*
         * Порога недостаточно: он отсекает нерелевантное, но не отличает «другую болезнь из того
         * же справочника» — у соседей score выше порога (замерено: 0.44 при пороге 0.3026), а
         * лимит на раздел их не режет, потому что у них другой заголовок, то есть другой слот.
         */
        return keepLeadingEntry(relevant)
    }

    /**
     * Путь без cross-encoder'а. Три отличия, и каждое — следствие его отсутствия:
     *
     * 1. порядок задаёт слияние по МЕСТАМ ([fuseByRank]): косинусную дистанцию и BM25-скор нельзя
     *    сравнивать напрямую, а ранжировать чем-то надо;
     * 2. «вопрос вообще не по теме» решается лучшей дистанцией ([isQueryInDomain]) — у reranker'а
     *    это делал порог;
     * 3. чужие болезни отсекает доминирующая запись ([keepTopEntries]) — reranker отделял их
     *    оценкой (замерено: своя болезнь 0.830 против чужой 0.013).
     *
     * Это не эквивалент cross-encoder'а, а более дешёвое приближение: оно опирается на заголовок
     * записи и на места в двух списках, а не на совместную оценку вопроса и текста.
     */
    private fun fusedOrder(query: String): List<RetrievedDocument> {
        val corpus = corpusById()
        if (corpus.isEmpty()) return emptyList()

        val queryVector = embedder.embedQuery(query)
        val dense = vectorStore.findNearest(queryVector, TOP_DENSE)
        if (!isQueryInDomain(dense.map { it.distance })) return emptyList()

        val lexicalIds = lexicalRetriever().search(query, TOP_LEXICAL).map { it.id }
        val order = fuseByRank(listOf(dense.map { it.id }, lexicalIds))
        val ranked = order.mapIndexedNotNull { place, id ->
            /*
             * Оценка здесь — обратный ранг слияния, а не вероятность: она упорядочивает выдачу
             * одного запроса и НЕ сравнима ни между запросами, ни со score cross-encoder'а.
             */
            corpus[id]?.toDocument(relevance = 1f / (place + 1))
        }

        return keepTopEntries(ranked)
    }

    /**
     * Каждый вызов — независимый вопрос-ответ: сбрасываем сессию LLM, чтобы контекст,
     * найденный для предыдущего запроса, не примешивался к текущему.
     */
    override fun answer(query: String, maxResults: Int): KnowledgeAnswer {
        val documents = search(query, maxResults)
        llm.value.resetSession()
        return KnowledgeAnswer(
            text = llm.value.ask(buildPrompt(buildContext(documents), query)),
            documents = documents
        )
    }

    /*
     * Правило про title портировано из системного промпта MiniRag (buildSystemPrompt в
     * minirag.agents.AgentFactory): без него модель склеивает факты соседних по контексту
     * записей справочника — все они описаны одинаковыми разделами, и разделить их можно
     * только по заголовку записи.
     *
     * Требование краткости — не вкусовщина. Без него модель пересказывает найденную запись целиком
     * и упирается в потолок вывода (MAX_OUTPUT_TOKENS = 512), обрываясь на полуслове: замерено на
     * вершинной гнили, где ответ кончился словом «Следу». Поднимать потолок дороже: декодирование
     * идёт ~14 токенов в секунду, и каждые лишние 500 токенов это ещё полминуты ожидания.
     */
    private fun buildPrompt(context: String, query: String) = """
        Ответь на вопрос, используя только информацию из контекста ниже.
        Если в контексте нет ответа, так и скажи — не придумывай.

        Контекст состоит из фрагментов разных записей справочника, разделённых строкой "---".
        В шапке каждого фрагмента указан [title=...] — название записи (болезни), к которой он
        относится. Отвечая про конкретную болезнь, используй факты ТОЛЬКО из тех фрагментов, где
        title совпадает с болезнью из вопроса. Не переноси факт из фрагмента про одну болезнь на
        другую, даже если оба фрагмента оказались в контексте.

        Отвечай КОРОТКО и по делу: разделами «Симптомы», «Причина», «Меры борьбы», в каждом
        не больше четырёх пунктов, каждый одной строкой. Не пересказывай контекст целиком и не
        повторяй один и тот же пункт разными словами.

        Контекст:
        $context

        Вопрос: $query
    """.trimIndent()
}

/**
 * Отобранные фрагменты приходят уже упорядоченными cross-encoder'ом, поэтому в `relevance`
 * лежит его нормализованный score, а не косинусная дистанция: сравнивать выдачу по дистанции
 * после переоценки бессмысленно — часть кандидатов пришла из BM25 и дистанции не имеет вовсе.
 */
private fun StoredEmbedding.toDocument(relevance: Float) = RetrievedDocument(
    id = id,
    text = text,
    relevance = relevance,
    page = page,
    section = section,
    title = title
)
