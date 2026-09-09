package link.agroculturescare.rag

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import link.agroculturescare.LLM_BACKEND
import link.agroculturescare.Probe
import link.agroculturescare.document.PdfReader
import link.agroculturescare.embeddings.MultilingualE5Embedder
import link.agroculturescare.llm.GemmaEngine
import link.agroculturescare.llm.llmBackendOf
import link.agroculturescare.query.QueryBuilder
import link.agroculturescare.rag.domain.repository.RagRepository
import link.agroculturescare.rag.retrieval.RELEVANCE_MAX_DISTANCE
import link.agroculturescare.rag.retrieval.isQueryInDomain
import link.agroculturescare.vectorstore.VectorStore
import org.junit.Test
import org.junit.runner.RunWith

private val PESTS = listOf("белокрылка", "тля", "трипс", "цикадка")

/*
 * Болезни для контроля: правило выбора записи не должно сломать то, что уже работает. «Черная
 * ножка» здесь не случайно — ради неё в пул и добавлен BM25: векторный поиск её запись
 * («Выпревание (полегание, "черная ножка")») не поднимает вовсе.
 */
private val DISEASES = listOf(
    "фитофтороз",
    "вершинная гниль",
    "черная ножка",
    "желтая курчавость листьев томата",
    "бурая пятнистость пасленовых"
)

/**
 * Куда в выдаче попадает запись о вредителе, когда спрашивают именно о нём.
 *
 * Повод: после перехода на Markdown вредители стали отдельными записями, но запрос «белокрылка»
 * по-прежнему ведёт на «Инфекционный хлороз томата» — болезнь, ДЛЯ КОТОРОЙ белокрылка переносчик.
 * Запрос шага 2 из-за этого вышел «фунгицид белокрылка купить» вместо инсектицида.
 *
 * Печатается сырой порядок кандидатов до фильтров: видно, вопрос ранжирования это или вопрос
 * отсечения. Если запись о вредителе стоит в первой десятке — чинить нужно предпочтение, если
 * далеко внизу — сам поиск её не находит, и это другая правка.
 *
 * Утверждений нет намеренно: это разведка перед правкой.
 */
@Probe
@RunWith(AndroidJUnit4::class)
class PestRankingProbeTest {

    @Test
    fun showsWhereThePestEntryLandsInTheRawOrder() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val asset = File(context.cacheDir, "bolezni-tomat.md")
        context.assets.open("bolezni-tomat.md").use { input ->
            asset.outputStream().use { output -> input.copyTo(output) }
        }

        val store = VectorStore(context, dbName = "pests_${System.currentTimeMillis()}")
        val embedder = MultilingualE5Embedder.fromFiles(context)
        val repository = RagRepository(
            embedder = embedder,
            vectorStore = store,
            llm = lazy { GemmaEngine.fromFile(context, llmBackendOf(LLM_BACKEND)) },
            pdfReader = PdfReader(context),
            reranker = null
        )
        repository.indexDocument(asset.absolutePath)
        val corpus = store.all().associateBy { it.id }

        println("========== ВРЕДИТЕЛИ В ВЫДАЧЕ ==========")
        for (pest in PESTS) {
            val query = QueryBuilder.diagnosisQuery(pest)
            val pool = repository.candidatePool(query)
            println("\n--- «$pest»  (кандидатов: ${pool.size})")
            pool.take(12).forEachIndexed { place, chunk ->
                println("   ${place + 1}. ${chunk.title ?: "<без названия>"}  [${chunk.section ?: "—"}]")
            }
            val ownPlace = pool.indexOfFirst { it.title?.startsWith(pest.dropLast(1), ignoreCase = true) == true }
            println("   место записи о самом вредителе в пуле: ${if (ownPlace < 0) "НЕ НАЙДЕНА" else "${ownPlace + 1}"}")

            /*
             * Векторный поиск отдельно: от его ЛУЧШЕЙ дистанции зависит, признает ли
             * isQueryInDomain вопрос относящимся к справочнику вообще.
             */
            val dense = store.findNearest(embedder.embedQuery(query), 8)
            println("   лучшая dense-дистанция: ${dense.firstOrNull()?.distance} (порог $RELEVANCE_MAX_DISTANCE)")
            println("   в домене: ${isQueryInDomain(dense.map { it.distance })}")
            dense.take(5).forEachIndexed { place, hit ->
                println("      dense ${place + 1}. ${corpus[hit.id]?.title ?: "?"}  d=${hit.distance}")
            }
            println("   после фильтров: ${repository.search(query, maxResults = 8).mapNotNull { it.title }.distinct()}")
            /*
             * Тот же поиск, но запросом служит ГОЛАЯ метка. Проверяется гипотеза: шаблон
             * diagnosisQuery дописывает названия разделов («симптомы, возбудитель, условия
             * развития и меры борьбы»), которые есть в КАЖДОЙ записи о болезни, и лексический
             * поиск из-за них поднимает болезни над записью о самом вредителе.
             */
            println("   голой меткой:   ${repository.search(pest, maxResults = 8).mapNotNull { it.title }.distinct()}")
        }

        /*
         * Проверка правила «вопрос называет запись»: вместо слияния рангов сравниваем запрос с
         * НАЗВАНИЯМИ записей. Названий 59, их эмбеддинги считаются один раз при индексации.
         * Морфология при этом не нужна: «тля» и «Тли» близки по смыслу, хотя общего префикса у
         * них один символ и лексический поиск их не сопоставляет.
         */
        val titles = corpus.values.mapNotNull { it.title }.distinct()
        val titleVectors = titles.associateWith { embedder.embedPassage(it) }

        fun nearestTitle(text: String): Pair<String, Double> {
            val q = embedder.embedQuery(text)
            return titleVectors.map { (title, v) ->
                var dot = 0.0
                var qn = 0.0
                var vn = 0.0
                for (i in v.indices) {
                    dot += q[i] * v[i]
                    qn += q[i] * q[i]
                    vn += v[i] * v[i]
                }
                title to 1.0 - dot / (kotlin.math.sqrt(qn) * kotlin.math.sqrt(vn))
            }.minBy { it.second }
        }

        println("")
        println("--- ВЫБОР ЗАПИСИ ПО БЛИЗОСТИ К НАЗВАНИЮ")
        for (label in PESTS + DISEASES) {
            val nearest = nearestTitle(QueryBuilder.diagnosisQuery(label))
            println("   «" + label + "» -> " + nearest.first + "   d=" + nearest.second)
        }

        println("\n========================================")

        store.close()
    }
}
