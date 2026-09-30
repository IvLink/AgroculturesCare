package link.agroculturescare.agent.data.repository

import ai.koog.agents.core.agent.AIAgent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import link.agroculturescare.agent.WebSearchCitations
import link.agroculturescare.agent.domain.repository.AgroAgentRepository
import link.agroculturescare.agent.stripInternalMarkers
import link.agroculturescare.agent.llm.LiteRtLmClient
import link.agroculturescare.llm.GemmaEngine

/**
 * Короче этого спасённый текст ответом не считается — это обрывок вроде «Сейчас поищу».
 *
 * Полный ответ по записи справочника — полторы тысячи символов и больше; преамбула перед вызовом
 * инструмента — десятки. Между ними порядок величины, так что граница не тонкая.
 */
private const val MIN_RESCUED_ANSWER_CHARS = 300

/**
 * Во сколько раз лучший ход должен быть длиннее финального, чтобы считать финал обрезанным.
 *
 * Три — с запасом: замеренная разница была почти девятикратной (1600 против 180), а нормальный
 * связный финал по длине сопоставим с лучшим ходом.
 */
private const val FULL_ANSWER_RATIO = 3

class AgroAgentRepositoryImpl(
    private val agent: AIAgent<String, String>,
    /*
     * Движок здесь не для генерации — ею занимается сам агент через LiteRtLmClient, — а РОВНО для
     * отмены: другого способа прервать уже начатый ход у нас нет, см. [ask].
     */
    private val engine: GemmaEngine,
    /*
     * Клиент — чтобы забрать текст, который модель написала, но Koog не принял (см. bestProse).
     */
    private val client: LiteRtLmClient,
    /*
     * Список найденных товаров со ссылками и ценами дописывается к ответу здесь, а не пишется
     * моделью: она переписывает данные с ошибками (см. WebSearchCitations).
     */
    private val citations: WebSearchCitations
) : AgroAgentRepository {

    /**
     * Каждый вызов — независимый запуск агента (sessionId не передаём, см. LiteRtLmClient).
     *
     * Обёртка вокруг `agent.run` существует по двум причинам.
     *
     * ОТМЕНА. Внутри агента время уходит на `Conversation.sendMessage` — БЛОКИРУЮЩИЙ нативный
     * вызов LiteRT-LM. Отмена корутины на нём не срабатывает: точек приостановки внутри нет, и
     * корутина честно досчитает свою минуту, а `coroutineScope` будет ждать её завершения.
     * Пользователь при этом уже нажал «Отмена». Поэтому отмену переводим в единственный язык,
     * который понимает рантайм: [GemmaEngine.cancel] (`cancelProcess`).
     *
     * Состояние сессии после такого обрыва не портится: LiteRtLmClient сверяет историю с тем, что
     * уже скормлено движку, и на следующем вопросе не находит совпадения — то есть сбрасывает
     * сессию и шлёт всё заново (см. continuationDelta).
     *
     * СПАСЕНИЕ ОТВЕТА. Prompted tool calling на 2B-модели ломается не только форматом: модель
     * дописывает вызов инструмента к уже написанному ответу. Koog в таком сообщении видит вызов,
     * текст выбрасывает и идёт на следующий круг — а тот может кончиться ничем. Замерено: полный
     * ответ про меры борьбы с жёлтой курчавостью существовал на втором шаге и не дошёл до
     * пользователя. Если наружу вышло пусто или исключение, отдаём то, что модель уже написала.
     */
    override suspend fun ask(query: String): String = coroutineScope {
        client.beginRun()
        citations.runStarted()
        val work = async { agent.run(query) }

        val answer = try {
            work.await()
        } catch (cancellation: CancellationException) {
            engine.cancel()
            throw cancellation
        } catch (failure: Throwable) {
            rescued() ?: throw failure
        }

        citations.apply(stripInternalMarkers(complete(answer.ifBlank { rescued().orEmpty() })))
    }

    private fun rescued(): String? = client.bestProse().takeIf { it.length >= MIN_RESCUED_ANSWER_CHARS }

    /**
     * Возвращает то, что модель уже написала, если финальный ответ растерял половину вопроса.
     *
     * Составной вопрос («чем лечить и что по стоимости») агент проходит в два хода: сначала пишет
     * подробный разбор болезни по справочнику, потом ищет товары — и в финальном ответе остаётся
     * одна фраза про товары. Разбор при этом уже существует, он просто не дошёл до пользователя.
     * Замерено: 1600 символов про меры борьбы против 180 символов финального ответа.
     *
     * Просить модель «ответить на весь вопрос целиком» пробовали — она начинала дословно
     * пересказывать контекст и упиралась в потолок вывода (см. renderDelta). Склеить два её
     * собственных ответа дешевле и надёжнее.
     *
     * Условие намеренно грубое — [FULL_ANSWER_RATIO]-кратная разница. Финал, сопоставимый по длине
     * с лучшим ходом, — это нормальный связный ответ, и трогать его незачем.
     */
    private fun complete(answer: String): String {
        val best = client.bestProse()
        if (best.length < answer.length * FULL_ANSWER_RATIO) return answer
        if (best.isBlank() || answer.isBlank() || best in answer || answer in best) return answer
        return "$best\n\n$answer"
    }
}
