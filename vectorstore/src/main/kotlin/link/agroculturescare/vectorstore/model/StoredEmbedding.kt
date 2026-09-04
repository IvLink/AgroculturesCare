package link.agroculturescare.vectorstore.model

/**
 * Запись целиком, вместе с вектором и идентификатором.
 *
 * Нужна лексическому поиску (BM25): ему требуется весь корпус, чтобы построить свой индекс, а
 * вектор — чтобы посчитать косинусную дистанцию для фрагмента, который нашёлся лексически и
 * потому не пришёл из векторного поиска.
 */
data class StoredEmbedding(
    val id: Long,
    val text: String,
    val vector: FloatArray,
    val page: Int = 0,
    val section: String? = null,
    val title: String? = null
) {
    /*
     * FloatArray сравнивается по ссылке, поэтому сгенерированные equals/hashCode для data class
     * с ним ведут себя неожиданно. Записи различаем по id — он и есть их идентичность.
     */
    override fun equals(other: Any?): Boolean = other is StoredEmbedding && other.id == id

    override fun hashCode(): Int = id.hashCode()
}
