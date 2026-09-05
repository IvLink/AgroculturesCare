package link.agroculturescare.rag

import androidx.test.ext.junit.runners.AndroidJUnit4
import link.agroculturescare.Probe
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.system.measureTimeMillis
import kotlin.test.assertTrue
import link.agroculturescare.rag.rerank.BgeReranker
import link.agroculturescare.rag.rerank.RerankCandidate
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Проверяет сам cross-encoder в изоляции — до пайплайна, до агента.
 *
 * Смысл: порт reranker'а можно сломать так, что он продолжит выдавать правдоподобные числа
 * (перепутанный шаблон пары, лишний паддинг в счёте, не тот выход графа). Такую поломку не видно
 * ни по ответам, ни по логам, только по проверке на парах с заведомо известным ответом.
 *
 * Фрагменты взяты не из индекса, а заданы здесь: тест отвечает на вопрос «правильно ли считает
 * модель», а не «что нашёл поиск».
 */
/*
 * Cross-encoder в продукт не идёт: RERANK_MODE=OFF по умолчанию везде. Поэтому проверка живёт
 * под @Probe — гонять её в обычном прогоне значит создавать видимость покрытия выключенной
 * функции. Утверждения здесь настоящие и понадобятся, если решим включать.
 */
@Probe
@RunWith(AndroidJUnit4::class)
class RerankerProbeTest {

    private val query = "Какие симптомы у черной ножки томата?"

    private val relevant = RerankCandidate(
        id = 1,
        text = "Выпревание (полегание, \"черная ножка\")\n\nСимптомы: у основания стебля появляется " +
            "тёмная перетяжка, ткань размягчается, растение полегает и погибает."
    )

    private val sameDocumentOtherDisease = RerankCandidate(
        id = 2,
        text = "Вершинная гниль\n\nСимптомы: на вершине плода появляется плоское или вдавленное " +
            "бурое пятно с подсохшей тканью."
    )

    private val unrelated = RerankCandidate(
        id = 3,
        text = "Настройка роутера: откройте веб-интерфейс по адресу 192.168.0.1 и введите логин " +
            "и пароль администратора."
    )

    @Test
    fun scoresRelevantPassageAboveForeignOnes() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext

        val reranker: BgeReranker
        val loadMs = measureTimeMillis { reranker = BgeReranker.fromFiles(context) }
        println("========== RERANKER PROBE ==========")
        println("загрузка модели: ${loadMs}мс")

        val results: List<link.agroculturescare.rag.rerank.RerankResult>
        val scoreMs = measureTimeMillis {
            results = reranker.rerank(
                query = query,
                documents = listOf(relevant, sameDocumentOtherDisease, unrelated),
                threshold = 0.5f
            )
        }
        println("оценка 3 кандидатов: ${scoreMs}мс")
        println("ВОПРОС: $query")
        results.forEach { result ->
            println(
                "  id=${result.id} raw=%.4f normalized=%.4f %s"
                    .format(result.rawScore, result.normalizedScore, if (result.accepted) "ACCEPT" else "REJECT")
            )
        }
        println("====================================")

        val byId = results.associateBy { it.id }
        val relevantScore = byId.getValue(1L).normalizedScore
        val otherDiseaseScore = byId.getValue(2L).normalizedScore
        val unrelatedScore = byId.getValue(3L).normalizedScore

        assertTrue(
            relevantScore > otherDiseaseScore,
            "нужная болезнь должна быть выше чужой: $relevantScore vs $otherDiseaseScore"
        )
        assertTrue(
            otherDiseaseScore > unrelatedScore,
            "фрагмент из того же справочника должен быть выше постороннего текста: " +
                "$otherDiseaseScore vs $unrelatedScore"
        )
        /*
         * Разделение должно быть именно РАЗДЕЛЕНИЕМ, а не третьим знаком после запятой: порог
         * принятия имеет смысл только если между «своим» и «чужим» есть зазор.
         */
        assertTrue(
            relevantScore - unrelatedScore > 0.5f,
            "разрыв между релевантным и посторонним слишком мал: " +
                "$relevantScore vs $unrelatedScore"
        )

        reranker.close()
    }
}
