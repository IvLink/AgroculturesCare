package link.agroculturescare.agent.domain.repository

import ai.koog.agents.core.agent.AIAgent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import link.agroculturescare.agent.llm.LiteRtLmClient
import link.agroculturescare.llm.GemmaEngine

/**
 * Короче этого спасённый текст ответом не считается — это обрывок вроде «Сейчас поищу».
 *
 * Полный ответ по записи справочника — полторы тысячи символов и больше; преамбула перед вызовом
 * инструмента — десятки. Между ними порядок величины, так что граница не тонкая.
 */
private const val MIN_RESCUED_ANSWER_CHARS = 300

class AgroAgentRepository(
    private val agent: AIAgent<String, String>,
    /*
     * Движок здесь не для генерации — ею занимается сам агент через LiteRtLmClient, — а РОВНО для
     * отмены: другого способа прервать уже начатый ход у нас нет, см. [ask].
     */
    private val engine: GemmaEngine,
    /*
     * Клиент — чтобы забрать текст, который модель написала, но Koog не принял (см. bestProse).
     */
    private val client: LiteRtLmClient
) {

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
    suspend fun ask(query: String): String = coroutineScope {
        client.beginRun()
        val work = async { agent.run(query) }

        val answer = try {
            work.await()
        } catch (cancellation: CancellationException) {
            engine.cancel()
            throw cancellation
        } catch (failure: Throwable) {
            rescued() ?: throw failure
        }

        answer.ifBlank { rescued().orEmpty() }
    }

    private fun rescued(): String? = client.bestProse().takeIf { it.length >= MIN_RESCUED_ANSWER_CHARS }
}
