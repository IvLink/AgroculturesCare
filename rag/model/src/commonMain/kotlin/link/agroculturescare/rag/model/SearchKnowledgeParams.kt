package link.agroculturescare.rag.model

/*
 * maxResults по умолчанию — MAX_CONTEXT_CHUNKS из MiniRag (minirag.config): шесть фрагментов
 * с запасом покрывают составной вопрос («симптомы И меры борьбы») при лимите два на раздел.
 * Модели этот параметр не показывается: в MiniRag его нет в аргументах инструмента, и выбирать
 * ширину контекста — не её задача.
 */
data class SearchKnowledgeParams(val query: String, val maxResults: Int = 6)
