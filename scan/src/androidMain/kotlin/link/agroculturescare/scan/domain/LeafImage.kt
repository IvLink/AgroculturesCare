package link.agroculturescare.scan.domain

/**
 * Абстракция над изображением не привязывает domain-контракт к CameraX или Android Bitmap.
 * Реализация сама выбирает размер model input, а platform adapter выполняет преобразование.
 */
fun interface LeafImage {
    fun centerCropArgb(size: Int): IntArray
}
