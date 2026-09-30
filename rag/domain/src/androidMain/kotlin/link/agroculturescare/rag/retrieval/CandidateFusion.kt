package link.agroculturescare.rag.retrieval

/**
 * Сглаживающая константа Reciprocal Rank Fusion. 60 — общепринятое значение из исходной работы по
 * RRF; смысл в том, чтобы разница между первым и вторым местом не была подавляющей.
 */
private const val RRF_SMOOTHING = 60

/**
 * Сливает ранжирования векторного и лексического поиска в один порядок.
 *
 * **Этого нет в MiniRAG и это не порт.** Там пул кандидатов намеренно не ранжируется:
 * `mergeCandidates` просто дедуплицирует, а порядок определяет cross-encoder reranker. У нас
 * reranker'а нет, а складывать косинусную дистанцию с BM25-скором нельзя — они на разных шкалах
 * и несопоставимы.
 *
 * Поэтому используется Reciprocal Rank Fusion: он работает с МЕСТАМИ в списках, а не с их
 * оценками, поэтому шкалы неважны. Документ, найденный обоими способами, поднимается выше
 * найденного одним — что и требуется. Ключевое свойство для нас: фрагмент, который нашёл только
 * лексический поиск (как запись про «черную ножку», которую dense не поднимает вовсе), попадает
 * наверх, а не отбрасывается.
 */
fun fuseByRank(rankedIdLists: List<List<Long>>): List<Long> {
    val scores = mutableMapOf<Long, Double>()

    rankedIdLists.forEach { ids ->
        ids.forEachIndexed { index, id ->
            scores[id] = (scores[id] ?: 0.0) + 1.0 / (RRF_SMOOTHING + index + 1)
        }
    }

    return scores.entries
        .sortedWith(compareByDescending<Map.Entry<Long, Double>> { it.value }.thenBy { it.key })
        .map { it.key }
}
