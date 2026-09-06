package link.agroculturescare.llm

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import link.agroculturescare.Probe
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Пускает ли устройство приложение к OpenCL.
 *
 * Нужен потому, что LiteRT-LM на POCO F3 отдаёт `FAILED_PRECONDITION: Can not find OpenCL library
 * on this device` при том, что `/vendor/lib64/libOpenCL.so` на устройстве ЕСТЬ и перечислен в
 * `/vendor/etc/public.libraries.txt`. Сообщение рантайма не различает два совершенно разных
 * случая: библиотеки нет на устройстве — и библиотека есть, но Android не отдаёт её процессу
 * приложения (vendor-библиотеки живут в отдельном namespace).
 *
 * Проба отвечает именно на этот вопрос и печатает настоящую ошибку динамического загрузчика.
 */
@Probe
@RunWith(AndroidJUnit4::class)
class OpenClAvailabilityProbeTest {

    @Test
    fun reportsWhetherTheAppCanLoadOpenCl() {
        println("========== OPENCL PROBE ==========")

        for (path in CANDIDATE_PATHS) {
            println("[файл] $path: ${if (File(path).exists()) "есть" else "нет"}")
        }

        // По имени: так библиотеку ищет динамический загрузчик приложения.
        runCatching { System.loadLibrary("OpenCL") }
            .onSuccess { println("[loadLibrary OpenCL] загрузилась") }
            .onFailure { println("[loadLibrary OpenCL] ${it::class.simpleName}: ${it.message}") }

        // По абсолютному пути: отделяет «не нашёл» от «нашёл, но не пустили».
        for (path in CANDIDATE_PATHS) {
            if (!File(path).exists()) continue
            runCatching { System.load(path) }
                .onSuccess { println("[load $path] загрузилась") }
                .onFailure { println("[load $path] ${it::class.simpleName}: ${it.message}") }
        }

        println("==================================")
    }

    private companion object {
        val CANDIDATE_PATHS = listOf(
            "/vendor/lib64/libOpenCL.so",
            "/system/lib64/libOpenCL.so",
            "/vendor/lib64/egl/libGLES_mali.so",
            "/system/vendor/lib64/libOpenCL.so"
        )
    }
}
