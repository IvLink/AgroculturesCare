package link.agroculturescare.rag

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import link.agroculturescare.LLM_BACKEND
import link.agroculturescare.Probe
import link.agroculturescare.RERANK_MODE
import link.agroculturescare.SERPER_API_KEY
import link.agroculturescare.core.di.coreModule
import link.agroculturescare.llm.llmBackendOf
import link.agroculturescare.query.QueryBuilder
import link.agroculturescare.rag.di.ragModule
import link.agroculturescare.rag.domain.repository.KnowledgeSearchRepository
import link.agroculturescare.rag.domain.usecase.PrepareKnowledgeUseCase
import link.agroculturescare.rag.rerank.rerankModeOf
import link.agroculturescare.vectorstore.VectorStore
import link.agroculturescare.web.model.SerperConfig
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.dsl.koinApplication
import org.koin.dsl.module

/*
 * Классы томатов из PlantVillage — все десять, как они называются в датасете, и русские варианты
 * названия, которыми та же болезнь может быть записана в справочнике. Варианты не выдуманы под
 * ответ: это принятые в русской фитопатологии синонимы (альтернариоз = макроспориоз = ранняя
 * пятнистость и т.д.), и проба как раз показывает, какой из них справочник знает.
 */
private val PLANT_VILLAGE_TOMATO = listOf(
    "Tomato___Bacterial_spot" to listOf("бактериальная пятнистость", "бактериальная крапчатость"),
    "Tomato___Early_blight" to listOf("альтернариоз", "макроспориоз", "ранняя пятнистость"),
    "Tomato___Late_blight" to listOf("фитофтороз"),
    "Tomato___Leaf_Mold" to listOf("кладоспориоз", "бурая пятнистость листьев"),
    "Tomato___Septoria_leaf_spot" to listOf("септориоз", "белая пятнистость листьев"),
    "Tomato___Spider_mites" to listOf("паутинный клещ"),
    "Tomato___Target_Spot" to listOf("коринеспороз", "целевая пятнистость"),
    "Tomato___Tomato_Yellow_Leaf_Curl_Virus" to listOf("желтая курчавость листьев томата"),
    "Tomato___Tomato_mosaic_virus" to listOf("мозаика томата", "вирус табачной мозаики"),
    "Tomato___healthy" to listOf("здоровое растение")
)

private const val TOP_N = 3

/**
 * Знает ли справочник те болезни, которые умеет называть детектор.
 *
 * Зачем это раньше обучения. Детектор отдаёт `DetectedDisease(name, confidence)`, и `name` уходит
 * прямо в [QueryBuilder.diagnosisQuery], то есть в поиск по справочнику. Справочник русский
 * (bolezni-tomat.md), классы датасета английские. Если метку не с чем сопоставить,
 * шаг 1 отвечает выдумкой — замерено вживую на «Botrytis»: записи нет, и модель написала
 * «Возбудитель болезни: гербициды и инсектициды».
 *
 * Обучать модель классам, которых справочник не знает, бессмысленно, а узнать это можно без
 * единого кадра и без единой эпохи: прогнать названия через уже готовый индекс.
 *
 * Модель здесь не участвует — только `KnowledgeSearchRepository`, поэтому проба быстрая.
 * Печатаются top-3 записи с релевантностью: видно не только «нашлось», но и насколько уверенно и
 * не подтягивается ли соседняя болезнь.
 *
 * Утверждений нет намеренно: это разведка, её результат читают глазами и превращают в словарь
 * «класс детектора -> название записи».
 *
 * ИСТОРИЧЕСКИЙ РЕЗУЛЬТАТ (08.09.2026, PDF-индекс из 53 записей). Из десяти классов PlantVillage восемь
 * ложатся на записи справочника, один вредитель отсутствует, один класс записи не требует:
 *
 *     Bacterial_spot                  -> Бактериальная пятнистость
 *     Early_blight                    -> Бурая пятнистость пасленовых
 *     Late_blight                     -> Фитофтороз (фитофторозная гниль) пасленовых
 *     Leaf_Mold                       -> Бурая пятнистость листьев томата (синоним: кладоспориоз)
 *     Septoria_leaf_spot              -> Септориозная пятнистость листьев
 *     Spider_mites                    -> ЗАПИСИ НЕТ
 *     Target_Spot                     -> Мишенеобразная пятнистость
 *     Tomato_Yellow_Leaf_Curl_Virus   -> Желтая курчавость листьев томата
 *     Tomato_mosaic_virus             -> Мозаика томата (синоним: табачная мозаика)
 *     healthy                         -> запись не нужна, шаг 1 звать нельзя
 *
 * Догадки, которые проба опровергла, — ровно то, ради чего она и писалась:
 *
 *  - «коринеспороз» не находит ничего похожего (Антракноз, Столбур). Справочник называет Target
 *    Spot «мишенеобразной пятнистостью», и это подтверждено возбудителем: Corynespora cassiicola;
 *  - «альтернариоз» ведёт на «Альтернариозный рак стеблей», а это ДРУГАЯ болезнь — возбудитель
 *    Alternaria alternata f. sp. lycopersici, тогда как Early blight это Alternaria solani;
 *  - паутинного клеща в справочнике нет вообще: ноль фрагментов на «клещ» и на «паутинн».
 *
 * Для первого классификатора выбраны восемь поддерживаемых болезней плюс отдельный `healthy` —
 * девять классов. `healthy` НЕ запускает шаг 1. Проба по-прежнему проверяет все десять исходных
 * классов, включая исключённого клеща, уже на текущем Markdown-индексе.
 *
 * ТОГДА ВСКРЫЛИСЬ ДВА ДЕФЕКТА PDF-РАЗБИЕНИЯ — оба были исправлены в прежнем TextChunker.
 * Сейчас структура задаётся Markdown-заголовками (см. MarkdownChunkerTest):
 *
 *  1. Три «записи» оказались не болезнями, а строками текста, которые chunker принял за
 *     заголовки: «Заражение и спороношение гриба происходят в периоды теплой», «Последняя
 *     редакция в 1997», «Гипокотиль см. Подсемядольное колено». Записей стало 49 вместо 53.
 *  2. «Бурая пятнистость пасленовых» — та самая запись, на которую ложится Early blight — была
 *     разобрана неверно: без раздела «Возбудитель болезни», зато с чужими симптомами мокрой
 *     бактериальной гнили (Erwinia carotovora). После правки у неё Alternaria solani и свои
 *     симптомы, чем сопоставление Early blight -> эта запись и подтверждается.
 *
 * adb shell "am instrument -w -e class link.agroculturescare.rag.DetectorLabelProbeTest \
 *   link.agroculturescare.shared.test/androidx.test.runner.AndroidJUnitRunner"
 */
@Probe
@RunWith(AndroidJUnit4::class)
class DetectorLabelProbeTest {

    @Test
    fun looksUpEveryDetectorClassInTheReferenceBook() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val configModule = module {
            single<Context> { context }
            single { SerperConfig(apiKey = SERPER_API_KEY) }
            single { rerankModeOf(RERANK_MODE) }
            single { llmBackendOf(LLM_BACKEND) }
        }
        val koin = koinApplication { modules(configModule, coreModule, ragModule) }.koin
        koin.get<PrepareKnowledgeUseCase>().execute(Unit).getOrThrow()
        val repository = koin.get<KnowledgeSearchRepository>()

        println("========== МЕТКИ ДЕТЕКТОРА В СПРАВОЧНИКЕ ==========")
        for ((className, candidates) in PLANT_VILLAGE_TOMATO) {
            println("--- $className")
            for (candidate in candidates) {
                val found = repository.search(QueryBuilder.diagnosisQuery(candidate), maxResults = 8)
                val entries = found.mapNotNull { it.title }.distinct().take(TOP_N)
                val best = found.firstOrNull()
                println(
                    "    «$candidate» -> " + when {
                        entries.isEmpty() -> "НИЧЕГО"
                        else -> entries.joinToString(" | ") + "   (лучший score ${best?.relevance})"
                    }
                )
            }
        }

        /*
         * Полный список записей — чтобы сопоставление «класс -> запись» делалось по факту, а не по
         * догадке о том, как справочник называет болезнь. На первом прогоне это сразу окупилось:
         * Target Spot ищется не по «коринеспорозу», а по «мишенеобразной пятнистости».
         */
        val titles = koin.get<VectorStore>().all().mapNotNull { it.title }.distinct().sorted()
        println("--- ВСЕ ЗАПИСИ СПРАВОЧНИКА (${titles.size})")
        titles.forEach { println("    $it") }

        /*
         * Два класса первый прогон не закрыл: Early blight (какая из альтернариозных записей — та
         * самая?) и Spider mites (записи нет вовсе). Оба решаются чтением справочника, а не
         * догадкой: у болезни смотрим раздел «Возбудитель», у вредителя — просто ищем слово по
         * всему тексту.
         */
        val chunks = koin.get<VectorStore>().all()
        println("--- ВОЗБУДИТЕЛИ СПОРНЫХ ЗАПИСЕЙ")
        for (entry in listOf("Альтернариозный рак стеблей", "Бурая пятнистость пасленовых", "Мишенеобразная пятнистость")) {
            val cause = chunks.firstOrNull { it.title == entry && it.section == "Возбудитель болезни" }
            val text = cause?.text?.lineSequence()?.joinToString(" ")?.take(160)
            println("    $entry -> " + (text ?: "раздела нет"))
        }
        println("--- УПОМИНАНИЯ ВРЕДИТЕЛЯ")
        for (word in listOf("клещ", "паутинн", "solani")) {
            val hits = chunks.filter { it.text.contains(word, ignoreCase = true) }
            println("    «$word»: ${hits.size} фрагментов, записи: ${hits.mapNotNull { it.title }.distinct()}")
        }
        println("--- ЗАПИСЬ БЕЗ РАЗДЕЛА «ВОЗБУДИТЕЛЬ»")
        chunks.filter { it.title == "Бурая пятнистость пасленовых" }.forEach { chunk ->
            println("    [${chunk.section}] " + chunk.text.lineSequence().joinToString(" ").take(200))
        }
        println("==================================================")

        koin.get<VectorStore>().close()
    }
}
