package link.agroculturescare.agent.domain.repository

import ai.koog.agents.core.agent.AIAgent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import link.agroculturescare.llm.GemmaEngine

class AgroAgentRepository(
    private val agent: AIAgent<String, String>,
    /*
     * Движок здесь не для генерации — ею занимается сам агент через LiteRtLmClient, — а РОВНО для
     * отмены: другого способа прервать уже начатый ход у нас нет, см. [ask].
     */
    private val engine: GemmaEngine
) {

    /**
     * Каждый вызов — независимый запуск агента (sessionId не передаём, см. LiteRtLmClient).
     *
     * Обёртка вокруг `agent.run` существует ради отмены. Внутри агента время уходит на
     * `Conversation.sendMessage` — БЛОКИРУЮЩИЙ нативный вызов LiteRT-LM. Отмена корутины на нём не
     * срабатывает: точек приостановки внутри нет, и корутина честно досчитает свою минуту, а
     * `coroutineScope` будет ждать её завершения. Пользователь при этом уже нажал «Отмена» и ждёт.
     *
     * Поэтому отмену переводим в единственный язык, который понимает рантайм:
     * [GemmaEngine.cancel] (`cancelProcess`). После него нативный вызов возвращается сам, и
     * дочерняя корутина завершается.
     *
     * Состояние сессии после такого обрыва не портится: LiteRtLmClient сверяет историю с тем, что
     * уже скормлено движку, и на следующем вопросе не находит совпадения — то есть сбрасывает
     * сессию и шлёт всё заново (см. continuationDelta).
     */
    suspend fun ask(query: String): String = coroutineScope {
        val work = async { agent.run(query) }
        try {
            work.await()
        } catch (cancellation: CancellationException) {
            engine.cancel()
            throw cancellation
        }
    }
}
