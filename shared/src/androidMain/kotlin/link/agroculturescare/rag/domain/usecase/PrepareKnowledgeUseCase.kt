package link.agroculturescare.rag.domain.usecase

import kotlin.coroutines.CoroutineContext
import link.agroculturescare.core.error.ExceptionsResolver
import link.agroculturescare.core.usecase.BaseUseCase
import link.agroculturescare.rag.domain.KnowledgePreparationCoordinator
import link.agroculturescare.rag.domain.repository.KnowledgeIndexRepository
import link.agroculturescare.rag.domain.repository.KnowledgeSource

/**
 * Готовит базу знаний к работе: на первом запуске индексирует встроенный справочник, на всех
 * следующих не делает ничего.
 *
 * До этого справочник индексировали только инструментированные тесты, и приложение поднималось с
 * пустой базой — `searchKnowledge` честно возвращал пустоту, а агент отвечал по одному webSearch.
 *
 * Возвращает true, если индексация действительно шла: экран по этому признаку решает, показывать
 * ли «готовлю базу знаний» (минуты) или сразу пускать к вопросу.
 */
class PrepareKnowledgeUseCase(
    private val repository: KnowledgeIndexRepository,
    private val bundled: KnowledgeSource,
    private val coordinator: KnowledgePreparationCoordinator,
    context: CoroutineContext,
    resolver: ExceptionsResolver
) : BaseUseCase<Unit, Boolean>(context, resolver) {

    override suspend fun executeActual(param: Unit): Boolean = coordinator.run {
        if (bundled.isIndexed() && repository.hasIndex()) return@run false

        /*
         * Отметку снимаем ДО индексации, а не после неудачи: если процесс убьют на середине (а на
         * устройстве с 6 ГБ это штатный исход, см. RerankAvailability), в базе останется половина
         * справочника. Снятая отметка означает, что следующий запуск начнёт с чистого листа, а не
         * будет отвечать по половине книги, считая её целой.
         */
        bundled.forgetIndexed()
        repository.clearIndex()

        repository.indexMarkdown(bundled.readMarkdown())

        bundled.markIndexed()
        true
    }
}
