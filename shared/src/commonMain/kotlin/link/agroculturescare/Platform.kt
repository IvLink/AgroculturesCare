package link.agroculturescare

interface Platform {
    val name: String
}

expect fun getPlatform(): Platform