package app.prismo.imagefx

/** A bounded undo/redo stack of immutable states. */
class History<T>(initial: T, private val limit: Int = 100) {
    private val past = ArrayDeque<T>()
    private val future = ArrayDeque<T>()

    var current: T = initial
        private set

    val canUndo: Boolean get() = past.isNotEmpty()
    val canRedo: Boolean get() = future.isNotEmpty()

    /** Records [state] as a new step. Returns false when it equals the current state. */
    fun push(state: T): Boolean {
        if (state == current) return false
        past.addLast(current)
        if (past.size > limit) past.removeFirst()
        current = state
        future.clear()
        return true
    }

    fun undo(): T? {
        val previous = past.removeLastOrNull() ?: return null
        future.addLast(current)
        current = previous
        return previous
    }

    fun redo(): T? {
        val next = future.removeLastOrNull() ?: return null
        past.addLast(current)
        current = next
        return next
    }

    /** Forgets every step and starts again from [state]. */
    fun reset(state: T) {
        past.clear()
        future.clear()
        current = state
    }
}
