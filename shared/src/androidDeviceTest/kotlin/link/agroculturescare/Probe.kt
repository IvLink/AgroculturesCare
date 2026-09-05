package link.agroculturescare

/**
 * Диагностический инструмент, а не регрессия: запускается руками, когда нужно разобраться, и
 * исключается из общего прогона.
 *
 * Причина не в эстетике, а в двух воспроизведённых падениях: весь набор instrumentation-тестов
 * идёт в ОДНОМ процессе, и тяжёлые пробы его убивают — `lowmemorykiller` снял процесс на 6.4 ГБ,
 * а после починки течей на 4.6 ГБ. Хуже того, `am instrument` в обоих случаях вернул код 0, то
 * есть прогон отрапортовал успехом, молча не выполнив 11 и 1 тест соответственно.
 *
 * Общий прогон:
 *
 *     adb shell am instrument -w -e notAnnotation link.agroculturescare.Probe \
 *       link.agroculturescare.shared.test/androidx.test.runner.AndroidJUnitRunner
 *
 * Отдельная проба:
 *
 *     adb shell am instrument -w -e class link.agroculturescare.rag.PipelineStageProbeTest \
 *       link.agroculturescare.shared.test/androidx.test.runner.AndroidJUnitRunner
 */
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
annotation class Probe
