package link.agroculturescare.rerank

/**
 * Включать ли cross-encoder. По умолчанию [OFF] — везде, включая умолчание в build-скриптах.
 *
 * [AUTO] (по объёму памяти устройства) и [ON] существуют для замеров: без них нельзя ни сравнить
 * выдачу с cross-encoder'ом и без него, ни перепроверить решение на другом устройстве.
 */
enum class RerankMode { AUTO, ON, OFF }

/**
 * Разбор значения RERANK_MODE из local.properties.
 *
 * Отдельная функция рядом с самим перечислением, а не `valueOf` по месту в ConfigModule: там она
 * была приватной и читала BuildConfig, то есть проверить её было нечем. А проверять есть что —
 * голый `valueOf` бросает IllegalArgumentException без единого намёка на то, где искать причину,
 * тогда как ошибиться проще всего именно в local.properties.
 *
 * Регистр и пробелы по краям прощаются: `rerank_mode = off` — это опечатка форматирования, а не
 * намерение, и падать на ней незачем.
 */
fun rerankModeOf(raw: String): RerankMode =
    RerankMode.entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) }
        ?: error(
            "RERANK_MODE=\"$raw\" в local.properties — недопустимое значение. " +
                "Допустимые: ${RerankMode.entries.joinToString()}"
        )
