package link.agroculturescare.llm

/**
 * На чём исполнять Gemma. Значение приходит из local.properties (LLM_BACKEND) — тем же путём, что
 * и RERANK_MODE: экрана настроек нет, а переключать бэкенд нужно нам при замерах.
 *
 * Почему это конфиг, а не константа в коде: [GPU] доступен не везде. LiteRT-LM считает LLM на GPU
 * через ml_drift, а тому нужен именно OpenCL (Vulkan в библиотеке есть, но не для этого пути). В
 * эмуляторе OpenCL нет вовсе, а на телефоне мало того, чтобы драйвер существовал: с Android 12
 * приложение обязано объявить `<uses-native-library android:name="libOpenCL.so">` в манифесте,
 * иначе загрузчик его не отдаёт. То есть доступность зависит от устройства, а значит выбор обязан
 * быть входом, а не решением, зашитым в сборку.
 *
 * Умолчание — [CPU]. Не потому, что GPU не проверен: на POCO F3 он вдвое быстрее на префилле и
 * экономит ~170 МБ, но грузит движок на 13 секунд дольше, и это не разовый прогрев. Размен зависит
 * от того, сколько вопросов в реальной сессии, а это пока неизвестно — см. docs/gpu-backend.md.
 *
 * Список сознательно ограничен двумя значениями: у LiteRT-LM есть ещё NPU и GOOGLE_TENSOR, но
 * железа под них в проекте нет, а непроверяемый вариант в конфиге — это приглашение выбрать то,
 * что молча не работает.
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
