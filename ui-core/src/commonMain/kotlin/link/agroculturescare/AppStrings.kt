package link.agroculturescare

/**
 * Централизованные строки UI. Вынесены из composables для локализации и единообразия.
 */
object AppStrings {
    // Model download
    const val appName = "AgroAI"
    const val modelPrepTitle = "Подготовка моделей"
    const val modelDownloadHint = "Нажмите для загрузки моделей"
    const val modelDownloadButton = "ЗАГРУЗИТЬ МОДЕЛИ"
    const val modelChecking = "Проверяю наличие моделей…"
    fun modelVerifying(fileName: String) = "Проверяю $fileName…"
    const val modelError = "Ошибка"
    const val modelRetry = "ПОВТОРИТЬ"
    const val modelReady = "Модели готовы"
    const val modelContinue = "ПРОДОЛЖИТЬ"

    // Scan
    const val scanCaptureButton = "ОПРЕДЕЛИТЬ ПО КАМЕРЕ"
    const val scanRecommendButton = "ПОЛУЧИТЬ РЕКОМЕНДАЦИИ"
    const val scanRetryButton = "ПОВТОРИТЬ"
    const val scanCameraPermission = "Разрешить камеру"
    const val cameraUnavailable = "Камера недоступна"
    const val scanHistorySaved = "Сохранено в историю"
    const val scanHistorySaveFailed = "Результат получен, но сохранить наблюдение не удалось. Проверьте свободное место на телефоне."

    // Agent
    const val agentQuestionLabel = "Вопрос про болезнь, лечение или препараты"
    const val agentAskButton = "Спросить"
    const val agentCancelButton = "Отмена"
    const val agentNewQuestion = "НОВЫЙ ВОПРОС"
    const val agentRetry = "ЕЩЁ РАЗ"

    // Diagnosis
    const val diagnosisRestart = "НАЧАТЬ ЗАНОВО"
    const val diagnosisInputLabel = "Болезнь или симптом"
    const val diagnosisConfirm = "ОПРЕДЕЛИТЬ"
    const val diagnosisDoseTitle = "Расчёт количества препарата"
    const val diagnosisAreaLabel = "Площадь"
    const val diagnosisRateLabel = "Норма расхода на гектар"
    const val diagnosisCalculate = "ПОСЧИТАТЬ"
    const val diagnosisOffersTitle = "Найденные предложения"

    // Monitor
    const val monitorTitle = "История"
    const val monitorDemo = "Тестовая лента. Снимки с телефона пока не сохраняются."
    const val monitorLoading = "Загрузка обнаружений…"
    const val monitorEmpty = "Обнаружений пока нет"
    const val monitorRefresh = "Обновить"
    const val monitorError = "Ошибка загрузки"
}
