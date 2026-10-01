package link.agroculturescare.query

import link.agroculturescare.rag.model.RetrievedDocument

/*
 * Названия разделов справочника. Не выдуманы: это словарь, который chunker выводит из самого
 * документа по частоте (см. TextChunker.discoverSectionVocabulary), замеренный на bolezni-tomat.pdf:
 * Меры борьбы 63, Симптомы 56, Распространение 55, Условия развития 55, Возбудитель 53,
 * Переносчик 13.
 */
private const val SECTION_CAUSE = "Возбудитель болезни"
private const val SECTION_VECTOR = "Переносчик возбудителя болезни"

/** Слова, по которым в тексте раздела «Возбудитель» опознаётся вирус. */
private val VIRUS_MARKERS = listOf("вирус", "virus", "геминивирус")

/** Слова, по которым опознаётся не инфекция, а нарушение питания. */
private val DEFICIENCY_MARKERS = listOf("голодание", "недостаток", "дефицит")

/*
 * Переносчики вирусов. Список не выдуман: это ровно те записи, которые справочник описывает как
 * отдельных вредителей — chunker находит их по частоте заголовков («Тли» 1, «Белокрылки» 2,
 * «Трипсы» 2, «Цикадки» 3 против 53-63 у настоящих разделов, см. SectionVocabularyProbeTest).
 *
 * Нужен потому, что раздел «Переносчик возбудителя болезни» есть далеко не у каждой записи (13
 * вхождений на 63 болезни). У инфекционного хлороза, например, переносчик назван в «Условиях
 * развития»: «Вирус передается полуперсистентно белокрылкой тепличной» — и без этого списка шаг 2
 * честно, но зря отвечал «искать нечего».
 */
private val KNOWN_VECTORS = listOf("белокрылк", "тля", "тлё", "тли", "трипс", "цикадк")

/**
 * Строит вопросы и поисковые запросы шагов из метки болезни и найденной записи справочника.
 *
 * Почему это отдельный кусок, а не строка внутри экрана: в плане он называется Query Builder и
 * стоит между детектором и остальным конвейером. Метку даёт камера (Track B), пока её нет — поле
 * ввода. Кто позовёт построитель — пошаговый экран или агент — ему безразлично.
 *
 * Почему без обращения к модели. Запрос можно было бы попросить составить Gemma, и на десктопе так
 * и делают. На телефоне это замерено и не работает: двухмиллиардная модель составила запрос
 * «фунравурус крапчатость листьев томата купить» — выдуманное слово плюс поиск по названию вируса,
 * против которого препаратов не существует. Метаданные записи точны, а шаблон ошибиться не может.
 */
object QueryBuilder {

    /**
     * Вопрос шага 1 — для поиска по справочнику.
     *
     * Формулировка справочная, а не бытовая: документ называет лечение «мерами борьбы», и запрос
     * теми же словами попадает в нужные разделы. Бытовое «чем лечить» смещает выдачу — это ровно
     * та проблема, ради которой в MiniRAG существует декомпозиция вопроса через LLM.
     */
    fun diagnosisQuery(disease: String): String =
        "$disease: симптомы, возбудитель, условия развития и меры борьбы"

    /**
     * Товарный запрос шага 2 — или null, если подходящего средства не существует.
     *
     * Правило порядка портировано из MiniRAG (описание webSearch), но выполняется здесь
     * детерминированно, а не в надежде, что модель его вспомнит:
     *
     *  - переносчик известен -> ищем средство против НЕГО. Против вируса препарата нет, лечится
     *    борьба с насекомым, которое его переносит;
     *  - возбудитель это вирус, а переносчик неизвестен -> искать нечего, и честнее сказать об
     *    этом, чем показать случайную выдачу;
     *  - нарушение питания (кальциевое голодание при вершинной гнили) -> удобрение, не фунгицид;
     *  - иначе гриб или бактерия -> фунгицид.
     */
    fun productQuery(disease: String, allDocuments: List<RetrievedDocument>): String? {
        val documents = leadingEntry(allDocuments)
        vectorOf(documents)?.let { return "инсектицид $it купить" }

        val cause = sectionText(documents, SECTION_CAUSE)
        val lowered = cause.lowercase()
        return when {
            DEFICIENCY_MARKERS.any { it in lowered } -> "${deficientElement(documents)} удобрение купить"
            VIRUS_MARKERS.any { it in lowered } ->
                mentionedVector(documents)?.let { "инсектицид $it купить" }
            else -> "фунгицид $disease купить"
        }
    }

    /**
     * Переносчик, названный где-то в тексте записи, а не в отдельном разделе.
     *
     * Ищем только среди вредителей, которых справочник описывает сам (см. KNOWN_VECTORS): случайное
     * слово из текста в товарный запрос попасть не должно.
     */
    private fun mentionedVector(documents: List<RetrievedDocument>): String? {
        val text = documents.joinToString(" ") { it.text }.lowercase()
        return KNOWN_VECTORS.firstOrNull { it in text }?.let { stem ->
            when (stem) {
                "белокрылк" -> "белокрылка"
                "тля", "тлё", "тли" -> "тля"
                "трипс" -> "трипс"
                else -> "цикадка"
            }
        }
    }

    /**
     * Насекомое-переносчик: первое слово содержательной строки раздела «Переносчик возбудителя
     * болезни». Латинское название в скобках товарному поиску только мешает.
     */
    private fun vectorOf(documents: List<RetrievedDocument>): String? =
        firstWordOfSection(documents, SECTION_VECTOR)

    /**
     * Чего не хватает растению — первое слово раздела «Возбудитель»: справочник пишет «Кальциевое
     * голодание в дистальном конце плода».
     *
     * Иначе запрос выходит «вершинная гниль удобрение купить», и каталог отвечает случайными
     * удобрениями для черешни и голубики (замер). С названием элемента — «кальциевое удобрение
     * купить» — он отвечает тем, что действительно лечит причину.
     */
    private fun deficientElement(cause: List<RetrievedDocument>): String =
        firstWordOfSection(cause, SECTION_CAUSE) ?: "комплексное"

    /**
     * Первое слово содержательной строки раздела.
     *
     * Две строки приходится пропустить, и обе — не случайность, а форма наших же данных:
     *
     *  - ЯКОРЬ-ЗАГОЛОВОК. `DocumentChunk.retrievalText()` приписывает название записи в начало
     *    текста ради эмбеддинга. Без пропуска запрос выходил «инсектицид желтая купить» — взято
     *    первое слово названия «Желтая курчавость листьев томата» вместо белокрылки (замер).
     *  - СТРОКА САМОГО ЗАГОЛОВКА РАЗДЕЛА («Переносчик возбудителя болезни:»), которую chunker
     *    оставляет в тексте.
     */
    private fun firstWordOfSection(documents: List<RetrievedDocument>, section: String): String? {
        val document = documents.firstOrNull { it.section == section } ?: return null
        val body = document.title?.let { document.text.removePrefix("$it\n\n") } ?: document.text

        return body.lineSequence()
            .map { line -> line.trim() }
            .filter { line -> line.isNotEmpty() }
            .dropWhile { line -> line.removeSuffix(":").equals(section, ignoreCase = true) }
            .map { line -> line.substringAfter(':', line).trim() }
            .firstOrNull { line -> line.firstOrNull()?.isLetter() == true }
            ?.takeWhile { it.isLetter() || it == '-' }
            ?.takeIf { it.length >= 4 }
            ?.lowercase()
    }

    /**
     * Фрагменты ТОЛЬКО ведущей записи — той, чей фрагмент стоит первым.
     *
     * Поиск возвращает несколько записей: на «Phytophthora» пришли и «Фитофтороз», и «Фитофторозная
     * гниль плодов и корней». Без этого отсева построитель брал раздел «Переносчик» у соседней
     * записи и на грибную болезнь выдавал инсектицид против белокрылки (замерено вживую).
     *
     * То же правило, что и [link.agroculturescare.rag.retrieval.keepLeadingEntry] в retrieval, и по
     * той же причине: разделы у всех записей называются одинаково, и перепутать их легко.
     */
    private fun leadingEntry(documents: List<RetrievedDocument>): List<RetrievedDocument> {
        val leadingTitle = documents.firstOrNull()?.title ?: return documents
        return documents.filter { it.title == leadingTitle }
    }

    private fun sectionText(documents: List<RetrievedDocument>, section: String): String =
        documents.filter { it.section == section }.joinToString("\n") { it.text }
}
