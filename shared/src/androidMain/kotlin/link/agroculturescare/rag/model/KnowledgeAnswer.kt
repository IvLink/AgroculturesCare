package link.agroculturescare.rag.model

/**
 * Ответ по справочнику вместе с фрагментами, из которых он собран.
 *
 * Фрагменты нужны не для показа, а для следующего шага: по разделам записи («Возбудитель»,
 * «Переносчик») строится товарный запрос — см. QueryBuilder. Раньше [text] возвращался один, и
 * запрос пришлось бы строить из прозы модели, а она коверкает слова.
 */
data class KnowledgeAnswer(
    val text: String,
    val documents: List<RetrievedDocument>
)
