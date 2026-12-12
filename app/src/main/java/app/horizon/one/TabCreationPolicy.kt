package app.horizon.one

internal class TabCreationPolicy {
    companion object {
        val limits = listOf(20, 50, 100, 200)
        const val defaultLimit = 100

        fun limit(value: String?): Int = value?.toIntOrNull()?.takeIf { it in limits } ?: defaultLimit
    }

    private var previousBlankRequest: Long? = null

    fun acceptBlankRequest(now: Long): Boolean {
        val previous = previousBlankRequest
        previousBlankRequest = now
        return previous == null || now - previous >= 400
    }

    fun hasRoom(normal: Int, private: Int, limit: Int): Boolean = normal + private < limit
}
