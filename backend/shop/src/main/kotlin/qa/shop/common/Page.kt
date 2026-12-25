package qa.shop.common

data class PageResponse<T>(
    val content: List<T>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
    val totalPages: Int,
) {
    companion object {
        fun <T> of(content: List<T>, page: Int, size: Int, total: Long) =
            PageResponse(content, page, size, total, ((total + size - 1) / size).toInt())
    }
}
