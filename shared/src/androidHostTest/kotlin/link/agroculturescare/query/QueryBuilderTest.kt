package link.agroculturescare.query

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import link.agroculturescare.rag.model.RetrievedDocument

/*
 * Тексты разделов — фрагменты справочника bolezni-tomat.md, а не выдуманные: правило проверяется на
 * том, что реально лежит в базе.
 */
private fun section(section: String, text: String) =
    RetrievedDocument(text = text, relevance = 1f, section = section, title = "запись")

class QueryBuilderTest {

    @Test
    fun asksTheReferenceBookInItsOwnWords() {
        val query = QueryBuilder.diagnosisQuery("вершинная гниль")

        assertTrue(query.startsWith("вершинная гниль"), query)
        assertTrue(query.contains("меры борьбы"), "Справочник называет лечение так: $query")
    }

    /*
     * Главное правило, портированное из MiniRAG: против вируса препарата не существует, лечится
     * борьба с переносчиком. Живой сбой, из-за которого это делается кодом, а не промптом: модель
     * искала «фунравурус крапчатость листьев томата купить».
     */
    @Test
    fun searchesForAnInsecticideAgainstTheVectorWhenOneIsKnown() {
        val documents = listOf(
            section("Возбудитель болезни", "Возбудитель болезни:\nВирус крапчатости листьев томата (ToMoV)"),
            section("Переносчик возбудителя болезни", "Переносчик возбудителя болезни:\nБелокрылка (Bemisia argentifolii)")
        )

        assertEquals("инсектицид белокрылка купить", QueryBuilder.productQuery("крапчатость листьев", documents))
    }

    /** Вирус без известного переносчика — искать нечего, и честнее так и сказать. */
    @Test
    fun findsNothingToBuyForAVirusWithoutAKnownVector() {
        val documents = listOf(
            section("Возбудитель болезни", "Возбудитель болезни:\nВирус табачной мозаики")
        )

        assertNull(QueryBuilder.productQuery("мозаика", documents))
    }

    /*
     * Вершинная гниль — не инфекция, а кальциевое голодание. Фунгицид против неё бесполезен, и
     * живой поиск по «препараты против вершинной гнили» возвращал аптечные лекарства для людей.
     */
    /*
     * Раздел «Переносчик» есть у 13 записей из 63. У остальных переносчик назван прямо в тексте:
     * «Вирус передается полуперсистентно белокрылкой тепличной» — замерено на инфекционном хлорозе,
     * где шаг 2 из-за этого честно, но зря отвечал «искать нечего».
     */
    @Test
    fun findsTheVectorMentionedInTheBodyWhenThereIsNoVectorSection() {
        val documents = listOf(
            section("Возбудитель болезни", "Возбудитель болезни:\nВирус инфекционного хлороза томата (TICV)"),
            section("Условия развития болезни", "Вирус передается полуперсистентно белокрылкой тепличной.")
        )

        assertEquals("инсектицид белокрылка купить", QueryBuilder.productQuery("хлороз", documents))
    }

    @Test
    fun searchesForFertiliserWhenTheCauseIsADeficiency() {
        val documents = listOf(
            section("Возбудитель болезни", "Возбудитель болезни:\nКальциевое голодание в дистальном конце плода.")
        )

        assertEquals(
            "кальциевое удобрение купить",
            QueryBuilder.productQuery("вершинная гниль", documents),
            "Каталогу нужен элемент, которого не хватает, а не название болезни"
        )
    }

    /*
     * Поиск возвращает несколько записей сразу: на «Phytophthora» пришли и «Фитофтороз», и
     * «Фитофторозная гниль плодов и корней». Раздел «Переносчик» соседней записи не должен
     * превращать грибную болезнь в инсектицид против белокрылки — замерено вживую, именно так и
     * вышло.
     */
    @Test
    fun ignoresSectionsOfANeighbouringEntry() {
        val documents = listOf(
            RetrievedDocument(
                text = "Возбудитель болезни:\nPhytophthora infestans.",
                relevance = 1f,
                section = "Возбудитель болезни",
                title = "Фитофтороз"
            ),
            RetrievedDocument(
                text = "Переносчик возбудителя болезни:\nБелокрылка (Bemisia tabaci)",
                relevance = 0.5f,
                section = "Переносчик возбудителя болезни",
                title = "Желтая курчавость листьев томата"
            )
        )

        assertEquals("фунгицид фитофтороз купить", QueryBuilder.productQuery("фитофтороз", documents))
    }

    @Test
    fun searchesForAFungicideWhenTheCauseIsAFungus() {
        val documents = listOf(
            section("Возбудитель болезни", "Возбудитель болезни:\nPhytophthora infestans. Описаны четыре расы.")
        )

        assertEquals("фунгицид фитофтороз купить", QueryBuilder.productQuery("фитофтороз", documents))
    }

    /** Разделов нет вовсе — поиск всё равно должен быть возможен, иначе шаг 2 недоступен зря. */
    @Test
    fun fallsBackToAFungicideWhenTheRecordHasNoCauseSection() {
        assertEquals("фунгицид антракноз купить", QueryBuilder.productQuery("антракноз", emptyList()))
    }

    /*
     * Якорь-заголовок в начале текста — форма НАШИХ данных: retrievalText() приписывает название
     * записи ради эмбеддинга. Без его пропуска запрос выходил «инсектицид желтая купить» — первое
     * слово названия вместо переносчика. Замерено на жёлтой курчавости.
     */
    @Test
    fun skipsTheTitleAnchorInsideTheSectionText() {
        val documents = listOf(
            RetrievedDocument(
                text = "Желтая курчавость листьев томата\n\nПереносчик возбудителя болезни: \nБелокрылка (Bemisia tabaci)",
                relevance = 1f,
                section = "Переносчик возбудителя болезни",
                title = "Желтая курчавость листьев томата"
            )
        )

        assertEquals("инсектицид белокрылка купить", QueryBuilder.productQuery("жёлтая курчавость", documents))
    }

    /** Латинское название в скобках товарному поиску мешает — берётся только русское слово. */
    @Test
    fun dropsTheLatinNameOfTheVector() {
        val documents = listOf(
            section("Переносчик возбудителя болезни", "Переносчик возбудителя болезни: Трипсы (Frankliniella occidentalis)")
        )

        assertEquals("инсектицид трипсы купить", QueryBuilder.productQuery("пятнистое увядание", documents))
    }
}
