package link.agroculturescare.rag.rerank

import android.app.ActivityManager
import android.content.Context
import java.io.File

/**
 * Нижняя граница ОЗУ устройства, при которой cross-encoder вообще имеет смысл включать.
 *
 * Замерено: на POCO F3 (5.65 ГБ, Android 13) связка Gemma + reranker дважды была убита системным
 * lowmemorykiller'ом — «to free 2480224kB rss, 252772kB swap; reason: device is in direct reclaim
 * and thrashing (28%)», причём второй раз уже с готовым XNNPack-кешем, то есть дело не в разовом
 * прогреве. Одна Gemma без reranker'а на том же телефоне работает.
 *
 * 8 ГБ — следующая распространённая ступень, а не измеренное значение: что на 8 ГБ связка
 * поместится, мы НЕ проверяли. Известно ровно одно — на 5.65 ГБ она не помещается.
 */
private const val MIN_TOTAL_MEMORY_BYTES = 8L * 1024 * 1024 * 1024

/**
 * Включать ли cross-encoder. По умолчанию [AUTO] — решает объём памяти устройства.
 *
 * [ON] и [OFF] существуют для прогонов и отладки: без принудительного включения нельзя замерить
 * reranker на слабом устройстве, а без принудительного выключения — сравнить с ним и без него на
 * сильном.
 */
enum class RerankMode { AUTO, ON, OFF }

/**
 * Само решение, без Android: три входа — режим, объём памяти устройства и наличие файла модели.
 *
 * Вынесено из [RerankAvailability] отдельно, потому что проверять здесь нужно именно эту таблицу
 * решений, а она не требует ни устройства, ни 571 МБ модели на нём.
 */
fun shouldRerank(mode: RerankMode, totalMemoryBytes: Long, modelExists: Boolean): Boolean = when (mode) {
    RerankMode.OFF -> false
    RerankMode.ON -> modelExists
    RerankMode.AUTO -> modelExists && totalMemoryBytes >= MIN_TOTAL_MEMORY_BYTES
}

/**
 * Решение «работать с cross-encoder'ом или без него», принятое ОДИН раз и в одном месте.
 *
 * Режим приходит из local.properties через BuildConfig (см. ConfigModule) — экрана настроек в
 * приложении нет, а менять флаг приходится не пользователю, а нам при замерах.
 *
 * Наличие файла модели проверяется здесь же: она не едет в APK (571 МБ) и кладётся на устройство
 * руками, поэтому её отсутствие — штатная ситуация, а не ошибка сборки.
 */
class RerankAvailability(
    private val context: Context,
    private val mode: RerankMode = RerankMode.AUTO,
    private val modelFileName: String = DEFAULT_MODEL_FILE_NAME
) {

    val isEnabled: Boolean by lazy { shouldRerank(mode, totalMemoryBytes(), modelExists()) }

    /** Причина решения — печатается в пробах и логах, чтобы «почему без reranker'а» не гадалось. */
    fun explain(): String = when {
        mode == RerankMode.OFF -> "выключен: RERANK_MODE=OFF в local.properties"
        !modelExists() -> "выключен: нет файла модели ${modelFile().absolutePath}"
        mode == RerankMode.ON -> "включён: RERANK_MODE=ON в local.properties"
        isEnabled -> "включён: RERANK_MODE=AUTO, памяти ${totalMemoryBytes() / (1024 * 1024)} МБ"
        else -> "выключен: RERANK_MODE=AUTO, памяти ${totalMemoryBytes() / (1024 * 1024)} МБ, " +
            "нужно от ${MIN_TOTAL_MEMORY_BYTES / (1024 * 1024)} МБ"
    }

    private fun modelFile() = File(File(context.filesDir, RERANKER_DIRECTORY), modelFileName)

    private fun modelExists() = modelFile().exists()

    private fun totalMemoryBytes(): Long {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return 0
        val info = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        return info.totalMem
    }
}
