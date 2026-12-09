package ir.example.hooma.domain.editor

import ir.example.hooma.domain.model.HomeDocument

/**
 * Snapshot-based history: stable entity IDs are retained because snapshots
 * contain the same immutable document values. One user gesture should call
 * record() once, after its final geometry is known.
 */
class EditorHistory(private val capacity: Int = 100) {
    private val undoStack = java.util.ArrayDeque<HomeDocument>()
    private val redoStack = java.util.ArrayDeque<HomeDocument>()

    fun record(before: HomeDocument) {
        undoStack.addLast(before)
        while (undoStack.size > capacity) undoStack.removeFirst()
        redoStack.clear()
    }

    fun undo(current: HomeDocument): HomeDocument? {
        if (undoStack.isEmpty()) return null
        redoStack.addLast(current)
        return undoStack.removeLast()
    }

    fun redo(current: HomeDocument): HomeDocument? {
        if (redoStack.isEmpty()) return null
        undoStack.addLast(current)
        return redoStack.removeLast()
    }

    fun canUndo() = undoStack.isNotEmpty()
    fun canRedo() = redoStack.isNotEmpty()
    fun clear() { undoStack.clear(); redoStack.clear() }
}
