package link.agroculturescare.llm

/**
 * На чём исполнять Gemma. Значение приходит из local.properties (LLM_BACKEND) — тем же путём, что
 * и RERANK_MODE: экрана настроек нет, а переключать бэкенд нужно нам при замерах.
 *
 * Почему это конфиг, а не константа в коде: [GPU] доступен не везде. LiteRT-LM считает LLM на GPU
 * через ml_drift, а тому нужен именно OpenCL (Vulkan в библиотеке есть, но не для этого пути). В
 * эмуляторе OpenCL нет вовсе, а на телефоне мало того, чтобы драйвер существовал: с Android 12
 * приложение обязано объявить `<uses-native-library android:name="libOpenCL.so">` в манифесте,
 * иначе загрузчик его не отдаёт.
 *
 * Замер на POCO F3 (Adreno 650), весь eval-набор из 10 вопросов: 391 с на GPU против 561 с на CPU,
 * пик памяти 1874 против 2042 МБ. Цена — загрузка движка 15.5 с вместо 1.9 с, и это не разовый
 * прогрев: GPU кеширует скомпилированные ядра, но не веса. Подробности в docs/gpu-backend.md.
 */
enum class LlmBackend {
    /**
     * GPU, если он доступен, иначе CPU. Умолчание приложения: выигрыш заметный, а устройств без
     * пригодного OpenCL хватает, и падать на них нельзя.
     */
    AUTO,
    CPU,

    /**
     * Только GPU, без отката. Для замеров: молчаливый откат на CPU превратил бы «зелёный прогон на
     * GPU» в ничего не значащую строчку.
     */
    GPU
}

/**
 * Что выбрать при заданном режиме и доступности OpenCL. Возвращает [LlmBackend.CPU] или
 * [LlmBackend.GPU], но никогда [LlmBackend.AUTO].
 *
 * Отдельная чистая функция — чтобы таблицу решений проверял host-тест, которому не нужны ни
 * устройство, ни 2.6 ГБ модели. Та же схема, что у `shouldRerank`.
 */
fun resolveLlmBackend(mode: LlmBackend, openClAvailable: Boolean): LlmBackend = when (mode) {
    LlmBackend.CPU -> LlmBackend.CPU
    // Явный выбор не переигрываем: пусть падает там, где GPU не работает, и падает понятно.
    LlmBackend.GPU -> LlmBackend.GPU
    LlmBackend.AUTO -> if (openClAvailable) LlmBackend.GPU else LlmBackend.CPU
}

/**
 * Разбор LLM_BACKEND из local.properties.
 *
 * Отдельная функция рядом с самим перечислением и без единого импорта LiteRT-LM: так её проверяет
 * host-тест, которому не нужны ни устройство, ни модель. Ровно та же схема, что у
 * [link.agroculturescare.rag.rerank.rerankModeOf] — и по той же причине: ошибиться проще всего в
 * local.properties, а голый `valueOf` бросает IllegalArgumentException без намёка, где искать.
 */
fun llmBackendOf(raw: String): LlmBackend =
    LlmBackend.entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) }
        ?: error(
            "LLM_BACKEND=\"$raw\" в local.properties — недопустимое значение. " +
                "Допустимые: ${LlmBackend.entries.joinToString()}"
        )
