package link.agroculturescare.domain

interface PushRegistrationIdProvider {
    suspend fun registrationId(): String
    fun setAutoInit(enabled: Boolean)
}
