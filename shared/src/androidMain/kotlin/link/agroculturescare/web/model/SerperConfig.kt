package link.agroculturescare.web.model

/**
 * gl/hl — страна и язык выдачи Google (см. документацию Serper). "ua"/"ru" по умолчанию:
 * органический поиск по украинским товарным каталогам на русском языке — целевой рынок.
 * apiKey приходит из local.properties (см. androidApp/build.gradle.kts, SERPER_API_KEY) —
 * не хранится в исходниках.
 */
data class SerperConfig(
    val apiKey: String,
    val gl: String = "ua",
    val hl: String = "ru"
)
