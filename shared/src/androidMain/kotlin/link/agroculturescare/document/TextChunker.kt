package link.agroculturescare.document

import link.agroculturescare.document.model.DocumentChunk
import link.agroculturescare.document.model.DocumentPage

private const val CHUNK_SIZE = 2500
private const val OVERLAP = 300

/**
 * Универсальный chunker документов (портирован из MiniRag: minirag.text.TextChunker).
 *
 * Chunker не знает предметную область документа: он не ищет слова вроде
 * "болезни" или "меры борьбы". Вместо этого он распознаёт СТРУКТУРУ, которую
 * сам документ уже задаёт — короткие строки-заголовки вида "Заголовок:" —
 * и сохраняет эту структуру как section у каждого chunk.
 *
 * Chunker сохраняет:
 * - исходную страницу (реальную, из DocumentPage);
 * - раздел документа (section), если он определяется структурой;
 * - естественные границы текста;
 * - id chunk.
 */
fun splitIntoChunks(pages: List<DocumentPage>): List<DocumentChunk> {

    val normalizedPages = pages
        .map { it.number to normalizeText(it.text) }
        .filter { it.second.isNotBlank() }

    if (normalizedPages.isEmpty()) {
        return emptyList()
    }

    /*
     * Словарь разделов документа. Нужен потому, что строка «Заголовок:» в этом справочнике бывает
     * двух совершенно разных сортов, и структурно они неотличимы:
     *
     *   «Симптомы:», «Меры борьбы:» — разделы, они повторяются в каждой записи;
     *   «Тли:», «Трипсы:», «Цикадки:» — ИМЕНА других записей (вредителей).
     *
     * Гистограмма по реальному справочнику (SectionVocabularyProbeTest): 63, 56, 55, 55, 53, 13 у
     * настоящих разделов против 3, 2, 2, 1 у имён записей. Разрыв между ними — почти на порядок.
     *
     * Пока разница не учитывалась, «Тли» считались разделом жёлтой курчавости и уезжали в контекст
     * под её заголовком, занимая место, на котором должны были стоять «Меры борьбы».
     */
    val sectionVocabulary = discoverSectionVocabulary(normalizedPages.map { it.second })

    /*
     * Раздел, с которого в этом документе ЭМПИРИЧЕСКИ начинается любая запись — выводится из
     * самого документа, а не хардкодится (см. discoverFirstSection и её использование в
     * resolveZoneOnStrayTitle).
     */
    val firstSectionMarker = discoverFirstSection(
        normalizedPages.map { it.second },
        sectionVocabulary
    )

    val blocks = splitIntoSectionBlocks(normalizedPages, firstSectionMarker, sectionVocabulary)

    var nextChunkId = 0
    val result = mutableListOf<DocumentChunk>()

    for (block in blocks) {
        chunkText(block.text)
            .forEach { text ->

                result += DocumentChunk(
                    id = nextChunkId++,
                    page = block.page,
                    text = text,
                    section = block.section,
                    title = block.title
                )
            }
    }

    return dropTitlesOfSectionlessEntries(reattributeStrayEntryBlocks(result))
        .filterNot(::isPageFurniture)
}

/**
 * Снимает название с «записей», у которых нет ни одного раздела.
 *
 * У настоящей записи справочника разделы есть всегда — «Симптомы», «Меры борьбы» и прочие из
 * словаря, выведенного из самого документа. Если под названием не оказалось ни одного раздела,
 * значит эвристика «уехавшего заголовка» подобрала строку не из области записей:
 *
 *  - выходные данные на второй странице: «Последняя редакция в 1997» (дальше — «Руководство по
 *    болезням», «томата», и ни одного раздела);
 *  - словарь терминов в конце: «Гипокотиль см. Подсемядольное колено» (дальше такие же
 *    словарные строки).
 *
 * Обе строки структурно неотличимы от названия записи — короткие, с заглавной, после законченного
 * предложения, следующая строка тоже с заглавной. Отличает их только отсутствие разделов, и это
 * признак самого документа, а не список слов.
 *
 * Снимается название, а не выбрасывается текст: правило то же, что и в других местах chunker'а —
 * неверное, но правдоподобное название хуже отсутствующего, потому что под ним фрагмент доедет до
 * модели как факт о чужой болезни.
 */
internal fun dropTitlesOfSectionlessEntries(chunks: List<DocumentChunk>): List<DocumentChunk> {
    val titlesWithSection = chunks.mapNotNullTo(mutableSetOf()) { chunk ->
        chunk.title?.takeIf { chunk.section != null }
    }
    return chunks.map { chunk ->
        if (chunk.title != null && chunk.title !in titlesWithSection) chunk.copy(title = null) else chunk
    }
}

/**
 * Доля осмысленного текста, ниже которой блок считается страничным мусором, а не содержанием.
 *
 * Из реального справочника: колонтитул с типографскими шкалами
 * («Грибные болезни seminis.com 30 / 24 C / 57 Y 50 C / 100 Y / 7K 68C ...») даёт ~0.25, тогда
 * как обычный текст записи («Возбудитель болезни: Phytophthora infestans. Описаны четыре расы.»)
 * — около 0.95. 0.5 лежит с большим запасом между ними.
 */
private const val MIN_MEANINGFUL_CHAR_RATIO = 0.5

/**
 * Страничный мусор: колонтитулы, номера страниц, типографские цветовые шкалы CMYK.
 *
 * Смысла в индексе от них нет, а место в контексте они занимают — и это место отнимается у
 * настоящего ответа при окне 8192 (см. docs/function-calling.md).
 *
 * Признак структурный, без слов конкретного документа: в таком блоке почти нет слов длиннее двух
 * букв — одни числа и одиночные литеры («24 C», «100Y», «61K»). Проверяются только блоки без
 * раздела (section == null): текст под заголовком раздела — это содержание записи, его трогать
 * нельзя, даже если он состоит из чисел (например, дозировки).
 */
internal fun isPageFurniture(chunk: DocumentChunk): Boolean {
    if (chunk.section != null) return false

    val compactLength = chunk.text.count { !it.isWhitespace() }
    if (compactLength == 0) return true

    val meaningfulLength = chunk.text
        .split(Regex("[^\\p{L}]+"))
        .filter { it.length >= 3 }
        .sumOf { it.length }

    return meaningfulLength.toDouble() / compactLength < MIN_MEANINGFUL_CHAR_RATIO
}

/**
 * Возвращает «уехавшие» блоки подписей их собственной записи.
 *
 * Чего нет в оригинале MiniRag и почему добавлено: в этом справочнике блок подписей к фото стоит
 * на странице ПЕРЕД разделами своей записи, и chunker приписывал его следующей записи. В индексе
 * это выглядело так: чанк с `title=Фитофтороз` целиком состоял из текста про серую гниль
 * («Беловатые кольца, являющиеся признаком ботритиозной пятнистости»), а чанк, начинающийся со
 * слова «Антракноз», лежал под тем же фитофторозом. Дальше это честно уезжало в ответ как факты
 * о запрошенной болезни — см. docs/rag-cross-contamination.md.
 *
 * Признак структурный, без знания предметной области: у такого блока нет раздела (section == null),
 * а его первая строка — заголовок ДРУГОЙ записи, уже известной из этого же документа. Такой блок
 * не выбрасывается, а возвращается своей записи: текст остаётся доступным, но перестаёт
 * приписываться чужой болезни.
 */
internal fun reattributeStrayEntryBlocks(chunks: List<DocumentChunk>): List<DocumentChunk> {
    val knownTitles = chunks.mapNotNull { it.title }.toSet()
    if (knownTitles.isEmpty()) return chunks

    return chunks.map { chunk ->
        if (chunk.section != null) return@map chunk

        val firstLine = chunk.text.lineSequence().firstOrNull()?.trim()
        if (firstLine != null && firstLine != chunk.title && firstLine in knownTitles) {
            chunk.copy(title = firstLine)
        } else {
            chunk
        }
    }
}

/*
 * Порядок разделов внутри записи в этих документах ПОСТОЯНЕН (например, всегда
 * "Возбудитель болезни" -> "Распространение" -> "Симптомы" -> "Условия развития
 * болезни" -> "Меры борьбы"), но какие именно это разделы и в каком порядке —
 * знание конкретного документа, а не универсальная константа. Поэтому раздел,
 * которым запись начинается, выводится из самого документа: это первый заголовок,
 * который вообще встречается при последовательном чтении всех страниц —
 * используется дальше как сигнал "эта последовательность блоков начинается
 * с начала записи, а не с середины" (см. resolveZoneOnStrayTitle).
 */
private fun discoverFirstSection(pageTexts: List<String>, vocabulary: Set<String>): String? {
    for (text in pageTexts) {
        for (line in text.split('\n')) {
            detectSectionHeading(line)?.let { if (it in vocabulary) return it }
        }
    }
    return null
}

/**
 * Доля от самого частого заголовка, ниже которой строка «Заголовок:» разделом не считается.
 *
 * Порог относительный, а не абсолютный: он должен работать и на справочнике из 60 страниц, и на
 * документе из пяти. На нашем документе 0.1 от 63 — это 6.3, и он проходит ровно по разрыву между
 * «Переносчик возбудителя болезни» (13) и «Цикадки» (3).
 */
private const val SECTION_FREQUENCY_RATIO = 0.1

/**
 * Абсолютный минимум вхождений. Раздел схемы повторяется по определению: одно вхождение — это не
 * раздел, а разовая строка (имя записи, подпись, опечатка в названии раздела вроде «Возбудители
 * болезни:» вместо «Возбудитель болезни:»).
 *
 * Нужен вдобавок к относительному порогу, потому что тот меряет ОТРЫВ от лидера и на коротком
 * документе пропускает всё: в наборе из трёх записей 0.1 от 3 — это 0.3, и разовая строка проходит.
 */
private const val MIN_SECTION_OCCURRENCES = 2

/**
 * Заголовки, которые в документе действительно работают разделами — то есть повторяются.
 *
 * Разовый «Заголовок:» — это не раздел схемы, а что-то другое: имя записи, подпись, опечатка в
 * названии раздела. Такой заголовок не должен продлевать текущую запись, иначе чужой текст
 * наследует её название (см. splitIntoSectionBlocks).
 */
internal fun discoverSectionVocabulary(pageTexts: List<String>): Set<String> {
    val counts = pageTexts.asSequence()
        .flatMap { it.split('\n').asSequence() }
        .mapNotNull { detectSectionHeading(it) }
        .groupingBy { it }
        .eachCount()

    val mostFrequent = counts.values.maxOrNull() ?: return emptySet()
    val threshold = mostFrequent * SECTION_FREQUENCY_RATIO
    return counts.filterValues { it >= MIN_SECTION_OCCURRENCES && it >= threshold }.keys
}

private fun normalizeText(text: String): String {
    return text
        .replace("\r\n", "\n")
        .replace('\r', '\n')
        .replace(Regex("[ \t]+"), " ")
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()
}

private data class SectionBlock(
    val page: Int,
    val section: String?,
    val text: String,
    val title: String?
)

/*
 * Заголовок раздела в этих документах — это короткая самостоятельная строка,
 * заканчивающаяся двоеточием, например:
 *
 *   Возбудитель болезни:
 *   Меры борьбы:
 *   Симптомы:
 *
 * Это не привязано к конкретным словам предметной области — работает для
 * любого документа со структурой "Заголовок:".
 */
private val sectionHeadingRegex =
    Regex("""^[А-ЯЁA-Z][А-Яа-яЁёA-Za-z0-9 \-/]{1,58}:$""")

private fun detectSectionHeading(line: String): String? {

    val trimmed = line.trim()

    if (!sectionHeadingRegex.matches(trimmed)) {
        return null
    }

    return trimmed.removeSuffix(":")
        .trim()
}

private val sentenceTerminators = setOf('.', '!', '?')

/**
 * Символы, с которых начинается продолжение предыдущей строки, а не новый блок текста.
 *
 * Только скобки и кавычки: тире сюда не входит намеренно — с него начинается и продолжение, и
 * элемент списка, а измерен из них лишь случай со скобкой (страница 22, «(24–29°С) и дождливой»).
 */
private val continuationOpeners = setOf('(', '[', '«', '"')

/*
 * Многие PDF со сложной вёрсткой (текстовая колонка + колонка подписей к
 * фото/заголовок записи рядом) извлекаются PDFTextStripper НЕ в визуальном
 * порядке: заголовок записи и подписи к иллюстрациям физически лежат в
 * content stream после всей текстовой колонки и "приезжают" в конец
 * последнего распознанного раздела (обычно последнего по странице), а не
 * туда, где они на самом деле находятся на странице.
 *
 * Единственный надёжный (и не привязанный к словам конкретного документа)
 * сигнал такой "уехавшей" строки — она СТРУКТУРНО не похожа на продолжение
 * прозы:
 *
 * - идёт сразу после уже законченного предложения (иначе это вторая строка
 *   того же предложения, а не новая мысль);
 * - сама короткая и самостоятельная, без завершающей пунктуации;
 * - и, что важнее всего, СЛЕДУЮЩАЯ строка не продолжает её — не начинается
 *   со строчной буквы. Перенос предложения на новую строку (обычное дело
 *   при постраничном извлечении PDF) почти всегда продолжается строчной
 *   буквой на следующей строке; самостоятельный заголовок — нет.
 */
internal fun looksLikeStrayTitleLine(
    trimmed: String,
    nextNonBlankLine: String?
): Boolean {

    /*
     * Заголовки записей не обязаны быть многословными ("Столбур" — такой же
     * валидный заголовок, как и "Фитофтороз (фитофторозная гниль) пасленовых") —
     * защиту от случайных коротких обрывков даёт не длина или количество слов,
     * а требование "после законченного предложения" + "не продолжается следующей
     * строкой".
     */
    if (trimmed.length !in 4..70) {
        return false
    }

    if (!trimmed.first()
            .isUpperCase()
    ) {
        return false
    }

    if (trimmed.last() in sentenceTerminators) {
        return false
    }

    /*
     * Строка, начинающаяся с открывающей скобки или кавычки, — продолжение предыдущей: она
     * уточняет то, что было сказано до неё. Заголовок записи так не продолжают.
     *
     * Раньше здесь смотрели на первую БУКВУ, пропуская скобку, — и на «(24–29°С) и дождливой или
     * влажной погоды» это ломалось: первая буква «С» из «°С», она заглавная, и предложение
     * «Заражение и спороношение гриба происходят в периоды теплой» уезжало в названия записей.
     * Хуже того, ложное срабатывание рвало запись пополам: «Бурая пятнистость пасленовых»
     * оставалась без раздела «Возбудитель болезни», а в её «Симптомы» попадал чужой текст про
     * мокрую бактериальную гниль. Замерено на странице 22 справочника.
     */
    val nextFirstChar = nextNonBlankLine?.firstOrNull { !it.isWhitespace() }
    if (nextFirstChar != null && nextFirstChar in continuationOpeners) {
        return false
    }

    /*
     * Регистр первой БУКВЫ следующей строки: перенос предложения почти всегда продолжается
     * строчной буквой, самостоятельный заголовок — нет.
     */
    val nextLineFirstLetter = nextNonBlankLine?.firstOrNull { it.isLetter() }
    if (nextLineFirstLetter != null && nextLineFirstLetter.isLowerCase()) {
        return false
    }

    return true
}

/*
 * Заголовок записи в этом документе встречается в тексте в ДВУХ
 * взаимоисключающих позициях (обе — известный побочный эффект PDFTextStripper,
 * см. комментарий у looksLikeStrayTitleLine):
 *
 * - "в хвосте своей же записи" (частый случай): Возбудитель -> ... -> Меры
 *   борьбы -> заголовок записи. Заголовок нужно применить ЗАДНИМ ЧИСЛОМ ко
 *   всему, что только что накопили.
 * - "перед разделами записи" (редкий случай — например, когда на одной
 *   странице заканчивается одна запись и сразу же начинается другая):
 *   заголовок предшествует своим разделам, и относится к тому, что будет
 *   накапливаться ПОСЛЕ него, а не к обрывку предыдущей записи, который уже
 *   накоплен до него.
 *
 * Локально (по одной этой строке) эти два случая неразличимы — в обоих
 * строка структурно выглядит одинаково. Различить их можно только посмотрев,
 * с чего НАЧАЛАСЬ уже накопленная последовательность разделов (currentZone):
 * если она начинается с раздела, которым ЭМПИРИЧЕСКИ (см. discoverFirstSection)
 * начинается любая запись в этом документе — это самостоятельная, цельная
 * запись, и найденная строка — её собственный "уехавший" заголовок (первый
 * случай). Если зона начинается с чего-то другого (например, зона — это
 * всего один "хвостовой" раздел без начала) — это обрывок уже идущей записи,
 * и он остаётся под уже известным title, а найденная строка относится к тому,
 * что пойдёт ПОСЛЕ неё (второй случай).
 */
private fun splitIntoSectionBlocks(
    pages: List<Pair<Int, String>>,
    firstSectionMarker: String?,
    sectionVocabulary: Set<String>
): List<SectionBlock> {

    val blocks = mutableListOf<SectionBlock>()

    var currentSection: String? = null
    var currentTitle: String? = null

    // Состояние текущей "зоны" — блоков со времени последнего определённого
    // title, ещё не привязанных окончательно.
    var zoneStartIndex = 0
    var zoneFirstSection: String? = null
    var seenSectionsInZone = mutableSetOf<String>()

    var buffer = StringBuilder()
    var bufferHasContent = false
    var previousLineEndedSentence = false

    fun flush(page: Int) {

        val text = buffer.toString()
            .trim()

        if (text.isNotBlank()) {
            blocks += SectionBlock(
                page = page,
                section = currentSection,
                text = text,
                title = currentTitle
            )
        }

        buffer = StringBuilder()
        bufferHasContent = false
    }

    fun startNewZone(newTitle: String?) {
        currentTitle = newTitle
        zoneStartIndex = blocks.size
        zoneFirstSection = null
        seenSectionsInZone = mutableSetOf()
    }

    fun resolveZoneOnStrayTitle(newTitleLine: String) {
        val belongsToWhatCameBefore = zoneFirstSection != null && zoneFirstSection == firstSectionMarker
        if (belongsToWhatCameBefore) {
            for (i in zoneStartIndex until blocks.size) {
                blocks[i] = blocks[i].copy(title = newTitleLine)
            }
        }
        /*
         * Заголовок достаётся ЛИБО тому, что накоплено до него, ЛИБО тому, что пойдёт после, но
         * никогда обоим сразу. Раньше новая зона в любом случае наследовала это же название, и
         * следующая запись — та, чей собственный заголовок не пойман, — целиком уезжала под чужим
         * именем. Замерено на «Бурой пятнистости пасленовых»: после её полного набора разделов шёл
         * второй набор с симптомами мокрой бактериальной гнили (Erwinia carotovora) под тем же
         * названием.
         *
         * Когда название уже отдано предыдущей записи, новая зона честно остаётся без имени: под
         * чужим именем фрагмент доехал бы до модели как факт о запрошенной болезни, а безымянный
         * отсеется фильтром по ведущей записи.
         */
        startNewZone(newTitleLine.takeUnless { belongsToWhatCameBefore })
    }

    for ((page, pageText) in pages) {

        val lines = pageText.split('\n')

        for (index in lines.indices) {

            val rawLine = lines[index]
            val trimmedLine = rawLine.trim()
            val heading = detectSectionHeading(rawLine)

            /*
             * Заголовок, которого нет в словаре разделов документа, — это начало ЧЕГО-ТО ДРУГОГО,
             * а не продолжение текущей записи. Имени новой записи мы не знаем, поэтому title
             * честно уходит в null: неверное, но правдоподобное название хуже отсутствующего —
             * фильтр по доминирующей записи (keepTopEntries) отсеет безымянный фрагмент, а под
             * чужим названием он доехал бы до модели как факт о чужой болезни.
             */
            if (heading != null && heading !in sectionVocabulary) {
                flush(page)
                startNewZone(null)
                currentSection = null
                previousLineEndedSentence = false
                buffer.append(rawLine).append('\n')
                continue
            }

            if (heading != null) {
                flush(page)
                /*
                 * Раздел встречается в записи ровно один раз. Его повтор
                 * внутри одной зоны невозможен для настоящей записи — значит
                 * формально началась новая, даже если её собственный
                 * "уехавший" заголовок не пойман. Здесь у нас нет строки-
                 * кандидата на имя новой записи, поэтому title честно уходит
                 * в null, а не остаётся неверным, но правдоподобным.
                 */
                if (heading in seenSectionsInZone) {
                    startNewZone(null)
                }
                currentSection = heading
                if (zoneFirstSection == null) {
                    zoneFirstSection = heading
                }
                seenSectionsInZone += heading
                previousLineEndedSentence = false
                buffer.append(rawLine)
                    .append('\n')
                continue
            }

            if (
                bufferHasContent &&
                previousLineEndedSentence &&
                looksLikeStrayTitleLine(
                    trimmed = trimmedLine,
                    nextNonBlankLine = lines
                        .asSequence()
                        .drop(index + 1)
                        .map { it.trim() }
                        .firstOrNull { it.isNotEmpty() }
                )
            ) {
                flush(page)
                resolveZoneOnStrayTitle(trimmedLine)
                currentSection = null
            }

            buffer.append(rawLine)
                .append('\n')

            if (trimmedLine.isNotEmpty()) {
                bufferHasContent = true
                previousLineEndedSentence = trimmedLine.last() in sentenceTerminators
            }
        }

        /*
         * chunk не должен растягиваться на две разные страницы — поэтому
         * буфер закрывается на границе страницы всегда, но title-зона
         * (currentTitle/zoneStartIndex/...) продолжается и на следующей
         * странице: запись может начинаться на одной странице и
         * продолжаться на следующей.
         */
        flush(page)
    }

    return blocks
}

internal fun chunkText(text: String): List<String> {
    if (text.length <= CHUNK_SIZE) {
        return listOf(text)
    }

    val paragraphs = text
        .split(Regex("""\n\s*\n+"""))
        .map { it.trim() }
        .filter { it.isNotBlank() }

    if (paragraphs.size <= 1) {
        return chunkLongText(text)
    }

    val chunks = mutableListOf<String>()
    var current = mutableListOf<String>()
    var currentLength = 0

    fun flush() {
        if (current.isEmpty()) {
            return
        }

        val chunk = current
            .joinToString("\n\n")
            .trim()

        if (chunk.isNotBlank()) {
            chunks += chunk
        }

        current = mutableListOf()
        currentLength = 0
    }

    for (paragraph in paragraphs) {

        if (paragraph.length > CHUNK_SIZE) {
            flush()
            chunks += chunkLongText(paragraph)
            continue
        }

        if (currentLength == 0 || currentLength + paragraph.length + 2 <= CHUNK_SIZE) {

            current += paragraph
            currentLength += if (currentLength == 0) {
                paragraph.length
            } else {
                paragraph.length + 2
            }
            continue
        }

        flush()

        current += paragraph
        currentLength = paragraph.length
    }

    flush()

    return addOverlap(chunks)
}

private fun chunkLongText(
    text: String
): List<String> {

    if (text.length <= CHUNK_SIZE) {
        return listOf(text.trim())
    }

    val lines = text
        .split('\n')
        .map { it.trim() }
        .filter { it.isNotBlank() }

    if (lines.size > 1) {
        val chunks = packParts(lines)
        return addOverlap(chunks)
    }

    val sentences = text
        .split(Regex("""(?<=[.!?。！？])\s+"""))
        .map { it.trim() }
        .filter { it.isNotBlank() }

    if (sentences.size > 1) {
        val chunks = packParts(sentences)
        return addOverlap(chunks)
    }

    return splitByCharacters(text)
}

private fun packParts(
    parts: List<String>
): List<String> {

    val chunks = mutableListOf<String>()

    var current = mutableListOf<String>()
    var currentLength = 0

    fun flush() {

        if (current.isEmpty()) {
            return
        }

        chunks += current
            .joinToString("\n\n")
            .trim()

        current = mutableListOf()
        currentLength = 0
    }

    for (part in parts) {

        if (part.length > CHUNK_SIZE) {

            flush()

            chunks += splitByCharacters(part)

            continue
        }

        val separatorLength =
            if (current.isEmpty()) 0 else 2

        if (
            currentLength +
            separatorLength +
            part.length <= CHUNK_SIZE
        ) {

            current += part

            currentLength +=
                separatorLength + part.length

        } else {

            flush()

            current += part
            currentLength = part.length
        }
    }

    flush()

    return chunks
}

private fun addOverlap(
    chunks: List<String>
): List<String> {
    if (chunks.size <= 1) {
        return chunks
    }
    val result = mutableListOf<String>()

    for (index in chunks.indices) {
        val current = chunks[index]

        if (index == 0) {
            result += current
            continue
        }

        val previous = chunks[index - 1]
        val overlapSize = minOf(OVERLAP, previous.length)

        val overlap = previous
            .takeLast(overlapSize)
            .trim()

        if (overlap.isBlank()) {
            result += current
            continue
        }

        val maxOverlap = maxOf(0, CHUNK_SIZE - current.length - 1)

        val actualOverlap = overlap
            .takeLast(minOf(overlap.length, maxOverlap))
            .trim()

        result += if (actualOverlap.isBlank()) {
            current
        } else {
            "$actualOverlap\n\n$current"
        }
    }

    return result
}

private fun splitByCharacters(
    text: String
): List<String> {
    val result = mutableListOf<String>()
    var start = 0
    while (start < text.length) {
        val end = minOf(start + CHUNK_SIZE, text.length)
        result += text
            .substring(start, end)
            .trim()

        if (end == text.length) {
            break
        }

        val step = maxOf(1, CHUNK_SIZE - OVERLAP)
        start += step
    }

    return result
}
