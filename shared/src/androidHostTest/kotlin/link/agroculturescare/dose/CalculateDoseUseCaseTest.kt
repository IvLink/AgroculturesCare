package link.agroculturescare.dose

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import link.agroculturescare.core.error.DefaultExceptionsResolver
import link.agroculturescare.dose.domain.usecase.CalculateDoseUseCase
import link.agroculturescare.dose.model.CalculateDoseParams

class CalculateDoseUseCaseTest {

    private val useCase = CalculateDoseUseCase(
        context = kotlinx.coroutines.Dispatchers.Unconfined,
        resolver = DefaultExceptionsResolver()
    )

    @Test
    fun calculatesProductAndSolutionForSotka() = runBlocking {
        val result = useCase.execute(
            CalculateDoseParams(
                areaValue = 10.0,
                areaUnit = "sotka",
                doseRatePerHa = 2.0,
                doseUnit = "l",
                workingSolutionRatePerHaL = 300.0
            )
        ).getOrThrow()

        assertEquals(0.1, result.areaHa)
        assertEquals(0.2, result.productNeeded, absoluteTolerance = 1e-9)
        assertEquals("l", result.productUnit)
        assertEquals(30.0, result.solutionNeeded)
    }

    @Test
    fun convertsSquareMetersToHectares() = runBlocking {
        val result = useCase.execute(
            CalculateDoseParams(areaValue = 5000.0, areaUnit = "m2", doseRatePerHa = 1.0, doseUnit = "kg")
        ).getOrThrow()

        assertEquals(0.5, result.areaHa)
    }

    @Test
    fun passesThroughHectaresUnchanged() = runBlocking {
        val result = useCase.execute(
            CalculateDoseParams(areaValue = 2.0, areaUnit = "ha", doseRatePerHa = 1.5, doseUnit = "l")
        ).getOrThrow()

        assertEquals(2.0, result.areaHa)
        assertEquals(3.0, result.productNeeded)
    }

    @Test
    fun omitsSolutionWhenNotProvided() = runBlocking {
        val result = useCase.execute(
            CalculateDoseParams(areaValue = 1.0, areaUnit = "ha", doseRatePerHa = 1.0, doseUnit = "l")
        ).getOrThrow()

        assertNull(result.solutionNeeded)
    }

    @Test
    fun omitsSolutionWhenNonPositive() = runBlocking {
        val result = useCase.execute(
            CalculateDoseParams(
                areaValue = 1.0,
                areaUnit = "ha",
                doseRatePerHa = 1.0,
                doseUnit = "l",
                workingSolutionRatePerHaL = 0.0
            )
        ).getOrThrow()

        assertNull(result.solutionNeeded)
    }

    @Test
    fun failsOnUnknownAreaUnit() = runBlocking {
        val result = useCase.execute(
            CalculateDoseParams(areaValue = 1.0, areaUnit = "acres", doseRatePerHa = 1.0, doseUnit = "l")
        )

        assertTrue(result.isFailure)
    }

    @Test
    fun failsOnNonPositiveArea() = runBlocking {
        val result = useCase.execute(
            CalculateDoseParams(areaValue = 0.0, areaUnit = "ha", doseRatePerHa = 1.0, doseUnit = "l")
        )

        assertTrue(result.isFailure)
    }

    @Test
    fun failsOnNonPositiveDoseRate() = runBlocking {
        val result = useCase.execute(
            CalculateDoseParams(areaValue = 1.0, areaUnit = "ha", doseRatePerHa = -1.0, doseUnit = "l")
        )

        assertTrue(result.isFailure)
    }
}
