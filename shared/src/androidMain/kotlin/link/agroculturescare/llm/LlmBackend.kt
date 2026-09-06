package link.agroculturescare.llm

/**
 * На чём исполнять Gemma. Значение приходит из local.properties (LLM_BACKEND) — тем же путём, что
 * и RERANK_MODE: экрана настроек нет, а переключать бэкенд нужно нам при замерах.
 *
 * Почему это конфиг, а не константа в коде: [GPU] доступен не везде. LiteRT-LM исполняет модель на
 * GPU через ml_drift, а тому нужен OpenCL или Vulkan — на реальном телефоне драйвер есть, в
 * эмуляторе Android его в гостевой системе нет. То есть выбор бэкенда зависит от устройства, а
 * значит обязан быть входом, а не решением, зашитым в сборку.
 *
 * Умолчание — [CPU], пока GPU не измерен на самом устройстве. Список сознательно ограничен двумя
 * значениями: у LiteRT-LM есть ещё NPU и GOOGLE_TENSOR, но железа под них в проекте нет, а
 * непроверяемый вариант в конфиге — это приглашение выбрать то, что молча не работает.
 */
enum class LlmBackend { CPU, GPU }

/**
 * Разбор LLM_BACKEND из local.properties.
 *
 * Отдельная функция рядом с самим перечислением и без единого импорта LiteRT-LM: так её проверяет
 * host-тест, которому не нужны ни устройство, ни 2.6 ГБ модели. Ровно та же схема, что у
 * [link.agroculturescare.rag.rerank.rerankModeOf] — и по той же причине: ошибиться проще всего в
 * local.properties, а голый `valueOf` бросает IllegalArgumentException без намёка, где искать.
 */
fun llmBackendOf(raw: String): LlmBackend =
    LlmBackend.entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) }
        ?: error(
            "LLM_BACKEND=\"$raw\" в local.properties — недопустимое значение. " +
                "Допустимые: ${LlmBackend.entries.joinToString()}"
        )

/**
 * Файл модели под этот бэкенд. Их два, и это не наша прихоть: litert-community публикует
 * `gemma-4-E2B-it.litertlm` (2.59 ГБ) и отдельно `gemma-4-E2B-it-gpu.litertlm` (2.01 ГБ) —
 * веса под GPU упакованы иначе и весят на 580 МБ меньше.
 *
 * Поэтому переключение бэкенда — это ещё и другой файл на устройстве, а не только другой
 * `EngineConfig`. Связка держится здесь, а не в вызывающем коде, чтобы нельзя было выбрать GPU и
 * молча уехать на CPU-весах: у LiteRT-LM `Engine.initialize()` такую пару принимает без
 * возражений, а расходится всё только на первом инференсе.
 */
val LlmBackend.modelFileName: String
    get() = when (this) {
        LlmBackend.CPU -> "gemma-4-E2B-it.litertlm"
        LlmBackend.GPU -> "gemma-4-E2B-it-gpu.litertlm"
    }
