package link.agroculturescare.dose

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import link.agroculturescare.core.di.coreModule
import link.agroculturescare.dose.di.doseModule
import link.agroculturescare.dose.domain.usecase.CalculateDoseUseCase
import link.agroculturescare.dose.model.CalculateDoseParams
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.dsl.koinApplication

/** Отдельный KMP-модуль дозы разрешается и считает на эмуляторе без остальных фич. */
@RunWith(AndroidJUnit4::class)
class DoseModuleDeviceTest {
    @Test
    fun resolvesAndCalculatesDoseThroughItsOwnKoinModule() = runBlocking {
        val graph = koinApplication { modules(coreModule, doseModule) }.koin
        val result = graph.get<CalculateDoseUseCase>().execute(
            CalculateDoseParams(
                areaValue = 50.0,
                areaUnit = "m2",
                doseRatePerHa = 4.0,
                doseUnit = "l",
                workingSolutionRatePerHaL = 200.0
            )
        ).getOrThrow()

        assertEquals(0.005, result.areaHa, 1e-9)
        assertEquals(0.02, result.productNeeded, 1e-9)
        assertEquals(1.0, result.solutionNeeded)
    }
}
