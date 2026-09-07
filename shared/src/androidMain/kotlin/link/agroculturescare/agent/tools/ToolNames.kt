package link.agroculturescare.agent.tools

/*
 * Имена инструментов вынесены в константы, потому что на них завязан не только сам вызов модели:
 * по имени экран решает, что показать пользователю, пока агент работает, и что написать в
 * «Источниках» под ответом (см. toolStage). Литерал в двух местах рано или поздно разъезжается, и
 * разъехался бы молча — в UI, а не в тесте.
 */
const val SEARCH_KNOWLEDGE_TOOL = "searchKnowledge"
const val WEB_SEARCH_TOOL = "webSearch"
const val CALCULATE_DOSE_TOOL = "calculateDose"
