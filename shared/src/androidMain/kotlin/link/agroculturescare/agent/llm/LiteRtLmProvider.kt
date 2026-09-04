package link.agroculturescare.agent.llm

import ai.koog.prompt.llm.LLMCapability
import ai.koog.prompt.llm.LLMProvider
import ai.koog.prompt.llm.LLModel

/**
 * Свой провайдер, а не [LLMProvider.Ollama]/готовый провайдер Koog: Gemma 4 E2B здесь крутится
 * on-device через LiteRT-LM ([link.agroculturescare.llm.GemmaEngine]), а не через сетевой API
 * какого-то из встроенных клиентов Koog.
 */
object LiteRtLmProvider : LLMProvider("litertlm", "LiteRT-LM (on-device)")

/**
 * [LiteRtLmClient] реализует tool calling через промпт (см. класс), поэтому заявляем
 * [LLMCapability.Tools].
 *
 * [LLMCapability.Temperature] намеренно НЕ заявляем, хотя сама LiteRT-LM температуру поддерживает
 * (SamplerConfig, см. GemmaEngine): мы фиксируем её нулём на уровне движка и игнорируем значение,
 * которое Koog передаёт на конкретный запрос. Заявить capability означало бы обещать то, чего мы
 * не делаем.
 */
val gemma4E2B = LLModel(
    provider = LiteRtLmProvider,
    id = "gemma-4-E2B-it",
    capabilities = listOf(LLMCapability.Tools)
)
